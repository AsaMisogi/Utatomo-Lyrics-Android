package `fun`.asogi.utatomo.media.coordinator

import `fun`.asogi.utatomo.UtatomoApp
import `fun`.asogi.utatomo.core.backup.*
import `fun`.asogi.utatomo.core.editing.edit
import `fun`.asogi.utatomo.core.kanji.Page
import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.data.*
import `fun`.asogi.utatomo.data.remote.*
import `fun`.asogi.utatomo.data.storage.*
import `fun`.asogi.utatomo.diagnostics.Area
import `fun`.asogi.utatomo.media.external.*
import `fun`.asogi.utatomo.media.local.*
import android.content.*
import android.media.AudioManager
import android.os.*
import androidx.annotation.MainThread
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal const val SAMPLE_TITLE="Utatomo · 体验示例"

// 只有网易云的有效 MEDIA_ID 能直达。不把搜索命中的 ID 回填为播放身份。
internal suspend fun RemoteServices.externalVersions(t: Track,onMatch: (String)->Unit): List<Version> {
    val ranked=if (t.songId.isEmpty()) search(t.title,t.artist,t.album,t.duration) else emptyList()
    val song=if (t.songId.isNotEmpty()) Song(t.songId,t.title,t.artist,t.album,t.duration) else
        ranked.firstOrNull { trustedMatch(t.title,t.artist,t.duration,it) } ?: return emptyList()
    onMatch(song.id)
    return versions(song,ranked)
}

internal fun embeddedVersion(text: String)=lyricVersions(mapOf("lrc" to text)).firstOrNull()?.let {
    it.copy(id="embedded",source="播放器内嵌",label="播放器 · "+it.label)
}

enum class Mode { LOCAL, SAMPLE, EXTERNAL, MANUAL }
data class Playback(
    val mode: Mode=Mode.SAMPLE, val track: Track?=null, val connected: Boolean=false,
    val connections: Connections=Connections(), val source: String?=null, val locked: String?=null,
    val capabilities: Capabilities=Capabilities(), val versions: List<Version> = emptyList(),
    val selected: String="", val lines: List<Line> = emptyList(), val cover: String=SLEEVE,
    val anchor: Anchor=Anchor(0,0,false), val accuracy: Accuracy=Accuracy.UNTIMED,
    val loop: Loop?=null, val volume: Int=80, val dictionary: Page?=null, val online: Definition?=null,
    val error: String?=null, val tip: String?=null, val generation: Long=0, val sourceEpoch: Long=0,
    val automaticMiss: Boolean=false,
    val scoreRevision: Long=0, val wantsPlay: Boolean=false, val offsetKey: String?=null,
) {
    val scope get()=track?.let { if (it.songId.isNotBlank()) "netease:"+it.songId else it.key }.orEmpty()
    val local get()=mode==Mode.LOCAL || mode==Mode.SAMPLE
    val playing get()=anchor.playing
    fun accepts(old: Playback, score: Boolean=true) = sourceEpoch==old.sourceEpoch &&
        generation==old.generation && (!score || scoreRevision==old.scoreRevision)
}

// 唯一写入者是主线程。耗时任务捕获不可变快照，返回后再按所依赖的代次提交。
// 歌词版本不能改变曲库播放身份；封面只依赖来源和歌曲，不依赖读音修订号。
@MainThread class PlaybackCoordinator(private val app: UtatomoApp) {
    private val main=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val mutable=MutableStateFlow(Playback())
    val state=mutable.asStateFlow()
    private var s: Playback
        get()=mutable.value
        set(value) { mutable.value=value }
    private val clock=PlaybackClock()
    private var externalId=""
    private var service: UtatomoMediaService?=null
    private var binding=false
    private var pendingSeek: Long?=null
    private var rate=1f
    private var historyGeneration=-1L
    private val history=Dispatchers.IO.limitedParallelism(1)
    private var scoreTask: Job?=null
    private var coverTask: Job?=null
    private var lookupTask: Job?=null
    private var loopTask: Job?=null
    private var manualTask: Job?=null
    private var loadTask: Job?=null
    private var embeddedTask: Job?=null
    private var embeddedText=""
    private var stored=Preferences()
    private val prefs=MutableStateFlow(stored)
    private fun refreshDisplay() {
        val d=stored.display
        prefs.value=stored.copy(display=d.copy(lyricOffset=d.offsetFor(s.offsetKey)))
    }
    val preferences=prefs.asStateFlow()
    val lyricPosition get()=prefs.value.display.lyricTime(position)
    private var browseTask: Job?=null
    private val browsing=MutableStateFlow(false)
    val detached=browsing.asStateFlow()
    fun browse() {
        browsing.value=true
        browseTask?.cancel()
        if (prefs.value.display.resumeAfterBrowse) browseTask=main.launch {
            delay(Display.RETURN_MS)
            browsing.value=false
        }
    }
    fun followNow() { browseTask?.cancel(); browsing.value=false }
    fun showRoman(enabled: Boolean) {
        task(Area.STORAGE,"罗马音设置未保存",false) {
            app.settings.update { it.copy(display=it.display.copy(romaji=enabled)) }
        }
    }
    private val manualSelection=MutableStateFlow(0)
    val manualLine=manualSelection.asStateFlow()
    private var manualIndex: Int
        get()=manualSelection.value
        set(value) { manualSelection.value=value }
    val position get()=clock.read()
    val playing get()=s.playing
    val currentManualLine get()=manualIndex

    init {
        main.launch {
            try {
                val repo=withContext(Dispatchers.IO) { app.settings.also { it.profile() } }
                repo.settings.collect { stored=it; refreshDisplay() }
            } catch (e: Exception) { fail(Area.STORAGE,e,"未能载入偏好设置") }
        }
        main.launch { ExternalSessions.state.collect { connections ->
            s=s.copy(connections=connections)
            if (s.mode==Mode.EXTERNAL) follow(choose(connections.sources,s.locked,SystemClock.elapsedRealtime()))
        } }
    }
    private fun fail(area: Area,e: Exception,message: String) {
        app.io.launch { app.diagnostics.record(area,e) }
        s=s.copy(error=message)
    }
    fun clearNotice() { s=s.copy(error=null,tip=null) }
    private fun task(area: Area, message: String, score: Boolean=true, work: suspend (Playback)->Unit): Job {
        val origin=s
        return main.launch {
            try { work(origin) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (s.accepts(origin,score)) fail(area,e,message) }
        }
    }
    private fun change(mode: Mode,t: Track?,source: String?=null) {
        scoreTask?.cancel(); coverTask?.cancel(); lookupTask?.cancel(); loadTask?.cancel()
        embeddedTask?.cancel(); embeddedText=""
        loopTask?.cancel(); manualTask?.cancel()
        if (s.local && mode!=Mode.LOCAL && mode!=Mode.SAMPLE) disconnect()
        val epoch=s.sourceEpoch+if (s.mode!=mode || source!=s.source) 1 else 0
        followNow()
        coverId=""
        clock.reset(); pendingSeek=null; manualIndex=0
        s=Playback(mode,t,connections=s.connections,source=source,locked=s.locked,volume=s.volume,
            generation=s.generation+1,sourceEpoch=epoch,scoreRevision=s.scoreRevision+1,
            offsetKey=when(mode) {
                Mode.EXTERNAL -> s.connections.sources.find { it.key==source }?.pkg
                Mode.SAMPLE -> "sample"
                Mode.MANUAL -> "manual"
                Mode.LOCAL -> null
            })
        refreshDisplay()
    }
    private fun anchor(a: Anchor,wants: Boolean=a.playing,force: Boolean=false) {
        clock.update(s.generation.toString(),a,force)
        s=s.copy(anchor=a,accuracy=clock.accuracy,wantsPlay=wants)
        val t=s.track ?: return
        if (a.playing && s.generation!=historyGeneration && s.mode in setOf(Mode.LOCAL,Mode.EXTERNAL) && t.title.isNotBlank()) {
            historyGeneration=s.generation
            val g=s.generation
            main.launch {
                try { withContext(history) { app.library.played(t.copy(duration=a.duration)) } }
                catch (e: Exception) { if (s.generation==g) fail(Area.STORAGE,e,"播放记录未保存") }
            }
        }
    }

    private val connection=object: ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (!binding || !s.local) return
            service=(binder as UtatomoMediaService.LocalBinder).service
            service!!.observer=::localUpdate
            prepare()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            service=null
            if (s.local) {
                pendingSeek=position
                anchor(s.anchor.copy(position=position,playing=false))
                s=s.copy(connected=false,error="本地播放服务已断开")
            }
        }
        override fun onBindingDied(name: ComponentName) { disconnect() }
    }
    private fun disconnect() {
        service?.observer=null; service?.clear(); service=null
        if (binding) { app.unbindService(connection); binding=false }
    }
    fun reopen(t: Track,play: Boolean=true) {
        // 异步枚举同目录文件时若已切源，不能让旧的打开动作抢回播放。
        loadTask?.cancel()
        loadTask=task(Area.STORAGE,"文件授权失效，请重新定位",false) { start ->
            val file=app.audio.reopen(t)
            if (s.accepts(start,false)) local(file,play)
        }
    }
    private fun prepare() {
        val t=s.track ?: return
        val engine=service
        if (engine==null) {
            if (!binding) {
                binding=app.bindService(Intent(app,UtatomoMediaService::class.java).setAction(BIND_PLAYER),
                    connection,Context.BIND_AUTO_CREATE)
                if (!binding) s=s.copy(error="无法连接本地播放器")
            }
            return
        }
        val target=pendingSeek
        val play=s.wantsPlay
        engine.setVolume(s.volume)
        engine.speed(rate)
        engine.load(s.generation,t.path,t.title,t.artist,play)
        target?.let(engine::seek)
        pendingSeek=null
    }
    private fun localUpdate(snapshot: LocalSnapshot) {
        if (!s.local || snapshot.generation!=s.generation) return
        val a=snapshot.anchor
        s=s.copy(connected=true,loop=snapshot.loop,
            track=s.track?.let { if (a.duration>0 && it.duration!=a.duration) it.copy(duration=a.duration) else it })
        anchor(a,snapshot.playWhenReady && !snapshot.ended && snapshot.failure==null,
            snapshot.discontinuity || snapshot.ended || !a.playing || a.position<position-80)
        snapshot.failure?.let { fail(Area.MEDIA,it,"音频不可读，请检查格式或重新授权") }
    }
    fun sample(play: Boolean=false) = local(AudioFile(track(SAMPLE_TITLE,"Utatomo",duration=40000,uri=SAMPLE)),play)
    fun local(file: AudioFile,play: Boolean=true) {
        val sample=file.track.path==SAMPLE
        require(sample || file.track.path.startsWith("content://"))
        change(if (sample) Mode.SAMPLE else Mode.LOCAL,file.track)
        s=s.copy(wantsPlay=play,capabilities=Capabilities(true,true,seek=true,speed=true))
        prepare()
        loadTask=task(Area.LYRICS,"本地歌词加载失败",false) { start ->
            val meta=withContext(Dispatchers.IO) {
                if (sample) file.track else runCatching { app.audio.metadata(file) }.getOrDefault(file.track)
            }
            if (!s.accepts(start,false)) return@task
            s=s.copy(track=meta.copy(duration=meta.duration.takeIf { it>0 } ?: s.anchor.duration))
            val versions=withContext(Dispatchers.IO) { app.settings.profile().imports(start.scope)+app.audio.versions(file) }
            if (s.accepts(start)) options(versions)
        }
    }

    fun external(key: String?=null, lock: Boolean=false) {
        val selected=key?.let { k -> s.connections.sources.firstOrNull { it.key==k } }
        s=s.copy(locked=if (lock) key else null)
        follow(selected ?: choose(s.connections.sources,s.locked,SystemClock.elapsedRealtime()))
    }
    private fun follow(src: Source?) {
        if (src==null) {
            if (s.mode!=Mode.EXTERNAL || s.connected) change(Mode.EXTERNAL,null)
            externalId=""
            s=s.copy(tip=if (s.connections.connected) "等待播放器" else "请启用通知使用权")
            return
        }
        val m=src.meta
        val t=track(m.title,m.artist,m.album,m.duration,id=if (src.pkg==NETEASE) m.mediaId else "",externalPackage=src.pkg)
        if (s.mode!=Mode.EXTERNAL || externalId!=src.identity || (s.track?.title.isNullOrEmpty() && m.title.isNotBlank())) {
            change(Mode.EXTERNAL,t,src.key)
            externalId=src.identity
            if (t.title.isNotBlank() || t.songId.isNotEmpty()) fetch()
        }
        if (m.lyric.isNotBlank() && m.lyric!=embeddedText) receiveEmbedded(m.lyric)
        s=s.copy(connected=true,capabilities=src.capabilities,track=t)
        anchor(src.anchor)
    }
    // I0 可晚于首个元数据回调。只补一个候选，不重置时钟、不再搜索、不抢用户已选的版本。
    private fun receiveEmbedded(text: String) {
        embeddedText=text
        embeddedTask?.cancel()
        embeddedTask=task(Area.LYRICS,"播放器歌词不可用",false) { start ->
            val v=withContext(Dispatchers.Default) { embeddedVersion(text) } ?: return@task
            if (!s.accepts(start,false) || s.selected==v.id) return@task
            s=s.copy(versions=s.versions.filterNot { it.id==v.id }+v)
            // 用户可能刚点了搜索结果或正在保存粘贴稿，此时 selected 还可能为空。
            if (loadTask?.isActive!=true && scoreTask?.isActive!=true && s.selected.isEmpty() && s.accepts(start))
                options(s.versions)
        }
    }
    private fun fetch() {
        val t=s.track ?: return
        loadTask=task(Area.NETWORK,"未取得在线歌词，可手动导入") { start ->
            val imports=withContext(Dispatchers.IO) { app.settings.profile().imports(start.scope) }
            if (!s.accepts(start)) return@task
            if (imports.isNotEmpty()) {
                if (t.songId.isNotEmpty()) loadCover(t.songId)
                options(imports+s.versions)
                return@task
            }
            val remote=try {
                app.remote.externalVersions(t) { id -> if (s.accepts(start)) loadCover(id) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                embeddedTask?.join()
                if (s.versions.isEmpty()) throw e
                emptyList()
            }
            embeddedTask?.join()
            if (!s.accepts(start)) return@task
            val embedded=s.versions.find { it.id=="embedded" }
            val versions=if (embedded==null) remote else withContext(Dispatchers.Default) {
                upgradeEmbedded(embedded,remote)
            }
            if (!s.accepts(start)) return@task
            if (versions.isEmpty()) s=s.copy(automaticMiss=true) else options(versions)
        }
    }
    private var coverId=""
    private fun loadCover(id: String) {
        coverId=id
        coverTask?.cancel()
        coverTask=task(Area.NETWORK,"封面不可用",false) { start ->
            val cover=try { app.remote.cover(app.remote.detail(id).cover) }
                catch (e: CancellationException) { throw e } catch (_: Exception) { SLEEVE }
            if (s.accepts(start,false) && id==coverId) s=s.copy(cover=cover)
        }
    }
    fun online(song: Song,candidates: List<Song> = emptyList()) {
        s=s.copy(scoreRevision=s.scoreRevision+1,cover=SLEEVE,automaticMiss=false)
        scoreTask?.cancel()
        loadCover(s.track?.songId?.takeIf { it.isNotEmpty() } ?: song.id)
        scoreTask=task(Area.NETWORK,"无法获取歌词，可切换版本或导入") { start ->
            val versions=app.remote.versions(song,candidates)
            if (s.accepts(start)) options(versions+s.versions.filter { it.sourceSongId.isBlank() })
        }
    }
    private fun options(versions: List<Version>) {
        s=s.copy(versions=versions.distinctBy { it.id },automaticMiss=false)
        versions.firstOrNull()?.let { select(it.id) }
    }
    fun select(id: String) {
        val v=s.versions.first { it.id==id }
        if (id!=s.selected) manualIndex=0
        if (v.sourceSongId.isNotEmpty() && s.track?.songId.isNullOrEmpty() && v.sourceSongId!=coverId) {
            s=s.copy(cover=SLEEVE)
            loadCover(v.sourceSongId)
        }
        scoreTask?.cancel(); lookupTask?.cancel()
        s=s.copy(selected=id,scoreRevision=s.scoreRevision+1,dictionary=null,online=null,error=null,lines=emptyList())
        scoreTask=task(Area.LYRICS,"练唱谱加载失败") { start ->
            val lines=withContext(Dispatchers.IO) {
                val profile=app.settings.profile()
                app.dictionary().use { dict ->
                    val engine=app.annotator(dict,profile.readings())
                    val enriched=engine.enrich(v.lines(),start.scope)
                    enriched.mapIndexed { i,line ->
                        ensureActive()
                        profile.segment(start.scope,line,i)?.let { engine.edit(line,it,start.scope) } ?: line
                    }
                }
            }
            if (s.accepts(start)) s=s.copy(lines=lines)
        }
    }
    fun importLyrics(text: String,label: String,translation: String="") {
        require(s.track!=null)
        scoreTask?.cancel()
        s=s.copy(scoreRevision=s.scoreRevision+1)
        scoreTask=task(Area.STORAGE,"歌词导入失败") { start ->
            val p=app.settings.modify { it.importLyrics(start.scope,text,label,translation) }
            val imports=withContext(Dispatchers.Default) { p.imports(start.scope) }
            if (s.accepts(start)) options(imports+s.versions)
        }
    }
    // 在同一事务里验证、排版并落盘。只提交一行，不清空谱面、重选版本或重置时钟。
    fun edit(index: Int,fields: Edit,done: (Boolean)->Unit = {}) {
        val line=s.lines[index]
        val source=line.editSource ?: line.copy(segments=Edit(),breaks=emptyList())
        val input=fields.copy(notes=fields.notes ?: line.segments.notes.orEmpty())
        val previous=lastWrite
        lastWrite=task(Area.STORAGE,"练唱稿未保存，请检查输入") { start ->
            var saved=false
            try {
                previous?.join()
                lateinit var next: Line
                app.settings.modify { p ->
                    app.dictionary().use { d ->
                        next=app.annotator(d,p.readings()).edit(source,input,start.scope)
                    }
                    p.withSegment(start.scope,source,index,input)
                }
                if (s.accepts(start,false) && s.selected==start.selected && s.lines.size==start.lines.size) {
                    val old=s.lines[index]
                    val updated=next.copy(translation=old.translation,machineTranslation=old.machineTranslation)
                    s=s.copy(lines=s.lines.toMutableList().apply { set(index,updated) },scoreRevision=s.scoreRevision+1)
                }
                saved=true
            } finally { done(saved) }
        }
    }
    fun correct(token: Token,reading: String) {
        saveRevision { p,_ ->
            app.dictionary().use { d ->
                val a=app.annotator(d,p.readings())
                a.correct(token,reading)
                p.withReadings(a.overrides)
            }
        }
    }
    // 连续编辑按点击顺序提交；最后一次落盘后重排，不能在前一个结果上丢掉后一个修改。
    private var lastWrite: Job?=null
    private fun saveRevision(edit: (Profile,String)->Profile) {
        val previous=lastWrite
        lastWrite=task(Area.STORAGE,"练唱稿或读音修正未保存") { start ->
            previous?.join()
            app.settings.modify { edit(it,start.scope) }
            if (s.accepts(start,false) && s.selected==start.selected && start.selected.isNotEmpty()) select(start.selected)
        }
    }
    fun translate() {
        if (s.lines.isEmpty()) return
        scoreTask?.cancel()
        scoreTask=task(Area.NETWORK,"机译暂不可用") { start ->
            val result=app.remote.supplement(start.lines)
            if (s.accepts(start)) s=s.copy(lines=result,scoreRevision=s.scoreRevision+1)
        }
    }
    fun lookup(word: String,language: String?=null) {
        lookupTask?.cancel()
        s=s.copy(dictionary=null,online=null)
        lookupTask=task(Area.DICTIONARY,"未查到释义") { start ->
            val page=withContext(Dispatchers.IO) { app.dictionary().use { it.search(word) } }
            if (s.accepts(start)) s=s.copy(dictionary=page)
            if (language!=null) {
                val result=app.remote.dictionary(word,language)
                if (s.accepts(start)) s=s.copy(online=result)
            }
        }
    }

    fun manual(t: Track,versions: List<Version>,startMs: Long=0) {
        change(Mode.MANUAL,t)
        s=s.copy(connected=true,capabilities=Capabilities(true,true,seek=true,speed=true))
        options(versions)
        timer(startMs,true)
    }
    private fun timer(ms: Long,run: Boolean) {
        anchor(Anchor(ms,SystemClock.elapsedRealtime(),run,rate,s.track?.duration ?: 0),run,true)
        manualTask?.cancel()
        if (run) manualTask=main.launch {
            while (isActive) {
                delay(20)
                val loop=s.loop
                if (loop!=null && position>=loop.b) timer(loop.a,true)
                else if (s.anchor.duration>0 && position>=s.anchor.duration) timer(position,false)
            }
        }
    }
    fun calibrate(ms: Long) {
        require(s.mode==Mode.EXTERNAL)
        clock.calibrate(ms)
        s=s.copy(accuracy=clock.accuracy,tip="已按选中句估算进度")
    }
    fun pointLine(index: Int,play: Boolean=prefs.value.display.playOnLyricSeek) {
        followNow()
        val line=s.lines.getOrNull(index) ?: return
        manualIndex=index
        val ms=prefs.value.display.audioTime(line.start ?: return)
        if (s.loop?.let { ms !in it.a until it.b }==true && s.mode==Mode.EXTERNAL &&
            (!s.capabilities.seek || s.accuracy==Accuracy.UNTIMED)) setLoop(null)
        when {
            s.mode==Mode.EXTERNAL && (!s.capabilities.seek || s.accuracy==Accuracy.UNTIMED) -> calibrate(ms)
            play -> seekAndPlay(ms)
            else -> seek(ms)
        }
    }
    private fun send(cmd: Command,value: Long=0): Boolean {
        val done=s.source?.let { ExternalSessions.send(it,cmd,value) }==true
        if (!done) s=s.copy(tip="当前播放器不支持此操作")
        return done
    }
    fun previous()=send(Command.PREVIOUS)
    fun next()=send(Command.NEXT)
    fun toggle() { if (s.wantsPlay) pause() else play() }
    fun play() {
        when(s.mode) {
            Mode.EXTERNAL -> send(Command.PLAY)
            Mode.MANUAL -> timer(if (position==s.anchor.duration) 0 else position,true)
            else -> { s=s.copy(wantsPlay=true); service?.play() ?: prepare() }
        }
    }
    fun pause() {
        when(s.mode) {
            Mode.EXTERNAL -> send(Command.PAUSE)
            Mode.MANUAL -> timer(position,false)
            else -> { s=s.copy(wantsPlay=false); service?.pause() }
        }
    }
    fun seek(ms: Long) = move(ms,false)
    fun seekAndPlay(ms: Long) = move(ms,true)
    private fun move(ms: Long,play: Boolean) {
        val x=ms.coerceIn(0,s.anchor.duration.takeIf { it>0 } ?: Long.MAX_VALUE)
        if (s.loop?.let { x !in it.a until it.b }==true) setLoop(null)
        when(s.mode) {
            Mode.EXTERNAL -> if (send(Command.SEEK,x) && play && !s.playing) send(Command.PLAY)
            Mode.MANUAL -> timer(x,play || playing)
            else -> {
                val p=service
                if (p==null) { pendingSeek=x; if (play) this.play() }
                else if (play) p.seekAndPlay(x) else p.seek(x)
            }
        }
    }
    fun speed(value: Float) {
        require(value in .5f..1.5f)
        if (s.mode==Mode.EXTERNAL) { send(Command.SPEED,(value*1000).toLong()); return }
        rate=value
        if (s.local) service?.speed(rate) else timer(position,playing)
    }
    fun volume(percent: Int) {
        require(percent in 0..100)
        if (s.local) { s=s.copy(volume=percent); service?.setVolume(percent) }
        else if (s.mode==Mode.EXTERNAL) {
            s=s.copy(tip="调整的是系统媒体流音量，影响当前路由的所有应用")
            val audio=app.getSystemService(AudioManager::class.java)!!
            val stream=AudioManager.STREAM_MUSIC
            try { audio.setStreamVolume(stream,audio.getStreamMaxVolume(stream)*percent/100,AudioManager.FLAG_SHOW_UI) }
            catch (e: SecurityException) { fail(Area.MEDIA,e,"请用系统音量键调节") }
        }
    }
    fun repeatLine(i: Int) {
        val line=s.lines[i]
        val display=prefs.value.display
        val start=display.audioTime(requireNotNull(line.start))
        val duration=s.anchor.duration
        val end=(line.end?.let(display::audioTime) ?: duration).let { if (duration>0) minOf(it,duration) else it }
        if (end-start<100) { s=s.copy(tip="本句没有足够的可循环时长"); return }
        setLoop(Loop(start,end),restart=true)
    }
    fun setLoop(value: Loop?,restart: Boolean=false) {
        require(value==null || s.anchor.duration<=0 || value.b<=s.anchor.duration)
        if (s.local) {
            if (service==null) s=s.copy(tip="本地播放服务尚未就绪") else service?.setLoop(value,restart)
            return
        }
        if (value!=null && s.mode==Mode.EXTERNAL && (!s.capabilities.seek || s.accuracy==Accuracy.UNTIMED)) {
            s=s.copy(tip="播放器需要可用进度和定位能力"); return
        }
        loopTask?.cancel()
        s=s.copy(loop=value)
        if (value==null) return
        if (restart) seekAndPlay(value.a) else if (position !in value.a until value.b) seek(value.a)
        if (s.mode!=Mode.EXTERNAL) return
        loopTask=main.launch {
            val guard=ExternalLoop()
            while (isActive) {
                delay(30)
                when(guard.tick(value,s.anchor,position,SystemClock.elapsedRealtime())) {
                    ExternalLoop.Decision.SEEK -> send(Command.SEEK,value.a)
                    ExternalLoop.Decision.CANCEL -> { s=s.copy(loop=null,tip="连续三次未确认定位，循环已取消"); break }
                    else -> Unit
                }
            }
        }
    }
}
