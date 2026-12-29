package `fun`.asogi.utatomo.ui

import android.content.*
import android.net.Uri
import android.view.KeyEvent
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import `fun`.asogi.utatomo.R
import `fun`.asogi.utatomo.UtatomoApp
import `fun`.asogi.utatomo.core.backup.Track
import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.data.storage.*
import `fun`.asogi.utatomo.media.coordinator.*
import `fun`.asogi.utatomo.media.external.*
import `fun`.asogi.utatomo.media.local.SAMPLE
import kotlinx.coroutines.*
import kotlin.math.roundToInt

enum class Panel {
    Local,Sources,Versions,Search,Import,Paste,Tools,Lookup,LineMenu,Editor,Dictionary,Library,Lists,Export,
    Settings,Reading,Colors,Overlay,Backup,About,Guide,Support,Channel,Licenses
}
fun step(ms: Int,fine: Boolean)=if (fine) (ms/10.0).roundToInt().coerceAtLeast(1) else ms
fun nextLine(lines: List<Line>,from: Int,delta: Int): Int? =
    generateSequence(from+delta) { it+delta }.takeWhile { it in lines.indices }.firstOrNull { lines[it].text.isNotBlank() }
val Playback.playerName get()=connections.sources.find { it.key==source }?.appName ?: "手机音乐"
fun Playback.label(): String = when {
    track==null -> "未连接"
    mode==Mode.SAMPLE -> "体验示例"
    mode==Mode.LOCAL -> "本地音频"
    mode==Mode.MANUAL -> "手动时钟"
    else -> playerName+
        if(accuracy==Accuracy.SYNCED) " · 同步中" else " · 估算"
}
fun Candidate.label()=if(romaji.isBlank()) reading else "$reading · $romaji"
fun Line.visible(d: Display)=withCantonese(d.cantonese)

@Stable class Studio(val activity: MainActivity,val app: UtatomoApp) {
    val player=app.playback
    val now get()=player.state.value
    val display get()=player.preferences.value.display
    var guide by mutableStateOf<Access?>(null)
    var panel by mutableStateOf<Panel?>(null)
    var resume by mutableIntStateOf(0)
    var revision by mutableIntStateOf(0)
    var expanded by mutableStateOf(false)
    var drawer by mutableStateOf(false)
    var popup by mutableStateOf(false)
    var noteTip by mutableStateOf<Int?>(null)
    var fine by mutableStateOf(false)
    var a by mutableStateOf<Long?>(null)
    var line by mutableIntStateOf(0)
    var word by mutableIntStateOf(0)
    var tab by mutableIntStateOf(0)
    var recent=false
    var target: Track?=null
    var query=""
    var calibrating by mutableStateOf(false)
    private var origin: Playback?=null
    fun open(dest: Panel) { origin=now; panel=dest }
    fun close() { panel=null; origin=null }
    fun valid(): Boolean = origin?.let { now.accepts(it,false) && now.selected==it.selected }==true
    fun edit(index: Int,which: Int=0,token: Int=0) {
        line=index; word=token; tab=which; open(Panel.Editor)
    }
    fun notice(s: String)=activity.notice(s)
    fun haptic() { activity.window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
    fun launch(error: String="操作失败，请重试",work: suspend ()->Unit): Job = activity.lifecycleScope.launch {
        try { work() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { notice(e.message?.takeIf { it.any { c -> c in '一'..'龥' } } ?: error) }
    }
    fun prefs(change: Preferences.()->Preferences) {
        launch("偏好未保存") { app.settings.update { it.change() } }
    }
    fun offset(delta: Int?) {
        val key=now.offsetKey // 捕获点击时的来源，避免切歌后写错播放器。
        display { adjustOffset(key,delta) }
        haptic()
    }
    fun display(change: Display.()->Display) = prefs { copy(display=display.change()) }
    fun copy(value: String) {
        activity.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.app_name),value))
        notice("已复制")
    }
    fun visit(url: String) { launch("没有可打开的应用") { activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) } }
    fun importText(text: String,label: String,translation: String="") {
        if (text.isBlank()) { notice("请先填写歌词"); return }
        if (now.track==null) player.manual(track(label.ifBlank { "手动练唱" }),emptyList())
        player.importLyrics(text,label,translation)
        close()
    }
    fun favorite(track: Track,loved: Boolean) {
        launch("收藏未保存") {
            withContext(Dispatchers.IO) {
                if (loved) app.library.add(listOf(track))
                app.library.favorite(track.key,loved)
            }
            revision++
            haptic()
        }
    }
    fun play(t: Track) {
        when {
            t.path==SAMPLE -> player.sample(true)
            t.source=="local" -> player.reopen(t)
            neteaseId(t.songId).isNotBlank() -> {
                player.manual(t,emptyList())
                player.online(Song(t.songId,t.title,t.artist,t.album,t.duration))
                if(!activity.openNetease(t.songId)) notice("未找到网易云，使用手动时钟")
            }
            else -> {
                val src=now.connections.sources.find { it.meta.title==t.title && it.meta.artist==t.artist && t.key.startsWith("external:"+it.pkg+":") }
                if(src==null) { query=t.title; open(Panel.Search); return }
                player.external(src.key,true); player.play()
            }
        }
        close()
    }
    fun current(): Int = if(now.lines.firstOrNull()?.start==null) player.currentManualLine
        else activeLine(now.lines,player.lyricPosition)
    fun skip(delta: Int) {
        val i=nextLine(now.lines,current(),delta)
        if(i!=null) player.pointLine(i,false) else notice(if(delta>0) "已是最后一句" else "已是第一句")
    }
    fun point(i: Int) {
        if(calibrating && now.mode==Mode.EXTERNAL) {
            now.lines[i].start?.let { player.calibrate(display.audioTime(it)) }
            calibrating=false
        } else player.pointLine(i)
    }
    fun repeat(i: Int=current(),toggle: Boolean=true) {
        if(toggle && now.loop!=null) { clearLoop(); return }
        if(now.lines.getOrNull(i)?.start==null) { notice("这句没有时间标签"); return }
        a=null; player.repeatLine(i); haptic()
    }
    fun markA() { player.setLoop(null); a=player.position.coerceAtLeast(0); haptic(); notice("A  "+stamp(a!!,true)) }
    fun markB() {
        val start=a ?: now.loop?.a ?: return notice("请先设 A 点")
        val end=player.position.coerceAtMost(now.anchor.duration.takeIf { it>0 } ?: Long.MAX_VALUE)
        if(end-start<100) return notice("B 点至少要比 A 点晚 0.1 秒")
        player.setLoop(Loop(start,end)); a=null; haptic()
    }
    fun clearLoop() { a=null; player.setLoop(null) }
    fun nudge(direction: Int,precise: Boolean=fine)=player.seek(player.position+direction*step(display.nudgeMs,precise))
    fun shortcut(e: KeyEvent): Boolean {
        if(panel!=null || drawer || popup || noteTip!=null || e.isAltPressed || e.isMetaPressed) return false
        val code=e.keyCode
        val chime=e.isCtrlPressed && e.isShiftPressed && code==KeyEvent.KEYCODE_M
        if(!chime && (e.isCtrlPressed || now.track==null)) return false
        val action: ()->Unit=when(code) {
            KeyEvent.KEYCODE_SPACE -> player::toggle
            KeyEvent.KEYCODE_DPAD_UP -> { { skip(-1) } }
            KeyEvent.KEYCODE_DPAD_DOWN -> { { skip(1) } }
            KeyEvent.KEYCODE_DPAD_LEFT -> { { nudge(-1,e.isShiftPressed) } }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { { nudge(1,e.isShiftPressed) } }
            KeyEvent.KEYCODE_L -> { { repeat() } }
            KeyEvent.KEYCODE_LEFT_BRACKET -> ::markA
            KeyEvent.KEYCODE_RIGHT_BRACKET -> ::markB
            KeyEvent.KEYCODE_M -> if(chime) activity::chime else return false
            else -> return false
        }
        if(e.action==KeyEvent.ACTION_DOWN && (e.repeatCount==0 || code in 19..22)) action()
        return true
    }
}
