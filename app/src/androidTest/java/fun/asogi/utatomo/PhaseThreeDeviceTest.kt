package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.backup.*
import `fun`.asogi.utatomo.data.storage.*
import `fun`.asogi.utatomo.data.AndroidSql
import `fun`.asogi.utatomo.media.external.*
import android.media.MediaMetadata
import `fun`.asogi.utatomo.overlay.OverlayLyricView
import `fun`.asogi.utatomo.ui.MainActivity
import `fun`.asogi.utatomo.update.*
import android.content.Intent
import android.content.res.Configuration
import android.graphics.*
import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonObject
import kotlinx.coroutines.*
import `fun`.asogi.utatomo.data.remote.DiskCache
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PhaseThreeDeviceTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val app get()=inst.targetContext.utatomo
    private fun ui(action: ()->Unit)=inst.runOnMainSync(action)
    private fun await(condition: ()->Boolean) {
        val end=SystemClock.elapsedRealtime()+15000
        while (SystemClock.elapsedRealtime()<end) {
            var done=false
            ui { done=condition() }
            if (done) return
            SystemClock.sleep(25)
        }
        fail("等待播放器超时: "+app.playback.state.value.let { "ready=${it.connected}, anchor=${it.anchor}, error=${it.error}" })
    }

    @Test fun mediaServiceSamplePlaybackSeekAndLoop() {
        val activity=inst.startActivitySync(Intent(app,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val engine=app.playback
        try {
            ui { engine.sample(false) }
            await { engine.state.value.let { it.connected && it.lines.size==8 && it.anchor.duration==40000L } }
            assertEquals("Utatomo · 体验示例",engine.state.value.track?.title)
            ui { engine.seek(1300) }
            await { !engine.playing && engine.position in 1290..1310 }
            // 句中暂停时点单句循环，也要从句首立刻起播；跨出 A–B 自动解除。
            ui { engine.repeatLine(0) }
            await { engine.playing && engine.position in 0..900 && engine.state.value.loop!=null }
            ui { engine.pointLine(1,false) }
            await { engine.position in 4900..5800 && engine.state.value.loop==null }
            ui { engine.speed(1.25f); engine.volume(60); engine.setLoop(Loop(1300,2100)); engine.seekAndPlay(1300) }
            await { engine.playing && engine.position in 1640..2040 }
            await { engine.playing && engine.position in 1300..1530 }
            ui { engine.pause() }
            await { !engine.playing }
            val frozen=engine.position
            SystemClock.sleep(150)
            assertEquals(frozen,engine.position)
            ui { engine.setLoop(Loop(39400,40000)); engine.play() }
            await { engine.playing && engine.position in 39700..39990 }
            await { engine.playing && engine.position in 39400..39650 }
            ui { engine.sample(false) }
            await { engine.state.value.loop==null && !engine.playing && engine.position<100 }
        } finally { ui { engine.pause(); activity.finish() } }
    }
    @Test fun vendorFieldsAreIndependentAndSessionCoverStaysInMemory() {
        val cover=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888)
        val lrc="[00:01]朝\n[00:05]光"
        val wrapped=JsonObject().apply {
            addProperty("lyric",lrc); addProperty("songName","朝の光"); addProperty("artist","テスト")
        }.toString()
        val builder=MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE,"正在唱的句子")
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE,"朝の光")
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,"テスト")
            .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON,cover)
            .putString("android.media.metadata.LYRIC","/storage/lyrics/42")
            .putString("lyricInfo",wrapped)
        val snapshot=builder.build()
        val meta=snapshot.sessionMeta(NETEASE,null,null)
        assertEquals("朝の光",meta.title)
        assertEquals("テスト",meta.artist)
        assertEquals("",meta.mediaId)
        assertEquals(lrc,meta.lyric)
        assertEquals(48,snapshot.sessionArtwork()?.width)
        val tooLong=builder.putString("lyricInfo",wrapped+"坏".repeat(65536)).build()
        assertTrue(tooLong.sessionMeta(NETEASE,null,null).lyric.isEmpty())
        val other=builder.putString("android.media.metadata.LYRIC",lrc).build()
        assertEquals(lrc,other.sessionMeta(NETEASE,null,null).lyric)
        assertTrue(other.sessionMeta("com.spotify.music",null,null).lyric.isEmpty())
    }

    @Test fun cachedOnlineLrcWinsAndLateEmbeddedCanBeSelectedWithoutResettingClock() {
        val id="9876543210123456789"
        val lyric=app.cache.file("netease",id)
        val detail=app.cache.file("detail",id)
        val engine=app.playback
        val before=ExternalSessions.state.value
        val source=Source("test-session",NETEASE,Metadata(),
            Anchor(5000,SystemClock.elapsedRealtime(),false,duration=120000),Capabilities(),false,1,"网易云音乐")
        val raw="""{"t":0,"c":[{"tx":"作词: "},{"tx":"ケリー","li":"http://invalid","or":"orpheus://artist"}]}
            |[00:01]朝の光
            |[00:05]海の色
            |[00:10]白い雲
            |[00:15]遠い空""".trimMargin()
        fun post(text: String) {
            val info=JsonObject().apply {
                addProperty("songName","月夜見海月")
                addProperty("artist","テスト")
                if (text.isNotEmpty()) addProperty("lyric",text)
            }
            val m=MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_MEDIA_ID,id)
                .putString(MediaMetadata.METADATA_KEY_TITLE,"当前句")
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE,"月夜見海月")
                .putString(MediaMetadata.METADATA_KEY_ARTIST,"テスト")
                .putString("lyricInfo",info.toString()).build()
            val current=source.copy(meta=m.sessionMeta(NETEASE,null,null))
            ExternalSessions.changes.value=Connections(true,listOf(current))
        }
        check(!lyric.exists() && !detail.exists())
        try {
            val cache=app.cache
            cache.put(detail,"""{"id":"$id","name":"月夜見海月","al":{}}""".toByteArray(),cache.epoch)
            cache.put(lyric,"""{"lrc":{"lyric":"[00:01]朝の光\n[00:05]海の色\n[00:10]白い雲\n[00:15]遠い空"},"tlyric":{"lyric":"[00:05]海的颜色"},"romalrc":{"lyric":"[00:05]umi no iro"}}""".toByteArray(),cache.epoch)
            ui { post(""); engine.external(source.key) }
            await { engine.state.value.let { it.selected=="lrc" && it.lines.getOrNull(1)?.translation=="海的颜色" } }
            val state=engine.state.value
            assertEquals("umi no iro",state.lines[1].pronunciation)
            ui { post(raw) }
            await { engine.state.value.versions.map { it.id }==listOf("lrc","embedded") }
            assertTrue(engine.state.value.accepts(state))
            ui { engine.select("embedded") }
            await { engine.state.value.lines.size==5 }
            assertEquals(listOf("作词: ケリー","朝の光","海の色","白い雲","遠い空"),engine.state.value.lines.map { it.text })
            if (InstrumentationRegistry.getArguments().getString("captureFollow")=="true") {
                val activity=inst.startActivitySync(Intent(app,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                try {
                    inst.waitForIdleSync()
                    SystemClock.sleep(1200)
                    File(app.cacheDir,"follow.png").outputStream().use {
                        check(inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it))
                    }
                } finally { ui { activity.finish() } }
            }
            ui { post("$raw\n[00:20]別") }
            assertEquals("embedded",engine.state.value.selected)
            assertEquals(5000L,engine.position)
            // 同一曲目重新进入，接口只返回空时间锚时必须自动兜底。
            cache.put(lyric,"""{"lrc":{"lyric":"[00:00]"}}""".toByteArray(),cache.epoch)
            ui { engine.manual(track("测试"),emptyList()); engine.external(source.key) }
            await { engine.state.value.let { it.selected=="embedded" && it.lines.size==6 } }
        } finally {
            ui { engine.manual(track("测试"),emptyList()); engine.pause(); ExternalSessions.changes.value=before }
            lyric.delete(); detail.delete()
        }
    }

    @Test fun launcherNameIsConsistentAcrossLocales() {
        val launcher=app.packageManager.getLaunchIntentForPackage(app.packageName)!!
        val activity=app.packageManager.getActivityInfo(launcher.component!!,0)
        assertEquals("Utatomo",activity.loadLabel(app.packageManager).toString())
        val launcherLabel=activity.labelRes.takeIf { it!=0 } ?: app.applicationInfo.labelRes
        for (locale in listOf(java.util.Locale.US,java.util.Locale.SIMPLIFIED_CHINESE)) {
            val config=Configuration(app.resources.configuration).apply { setLocale(locale) }
            val localized=app.createConfigurationContext(config)
            assertEquals("Utatomo",localized.getString(app.applicationInfo.labelRes))
            assertEquals("Utatomo",localized.getString(launcherLabel))
        }
    }
    @Test fun adaptiveIconIsOpaqueBehindTheSafeZoneAndHasThemedArt() {
        val icon=app.getDrawable(R.mipmap.ic_launcher) as android.graphics.drawable.AdaptiveIconDrawable
        fun render(layer: android.graphics.drawable.Drawable): Bitmap {
            val bitmap=Bitmap.createBitmap(432,432,Bitmap.Config.ARGB_8888)
            layer.setBounds(0,0,432,432)
            layer.draw(Canvas(bitmap))
            return bitmap
        }
        val bg=render(icon.background)
        val fg=render(icon.foreground)
        var pixels=0
        for(y in 0..431) for(x in 0..431) {
            assertEquals(255,Color.alpha(bg.getPixel(x,y)))
            if(Color.alpha(fg.getPixel(x,y))>127) {
                assertTrue((x-215.5)*(x-215.5)+(y-215.5)*(y-215.5)<132*132)
                pixels++
            }
        }
        assertTrue(pixels>10000)
        if(android.os.Build.VERSION.SDK_INT>=33) assertNotNull(icon.monochrome)
        assertTrue(app.getDrawable(R.mipmap.ic_launcher_round) is android.graphics.drawable.AdaptiveIconDrawable)
        assertNotNull(app.getDrawable(R.drawable.ic_stat_utatomo))
    }

    @Test fun manualTextSelectionReachesOverlay() {
        val engine=app.playback
        val plain=`fun`.asogi.utatomo.core.lyrics.lyricVersions(mapOf("lrc" to "First\nSecond"))
        ui { engine.manual(track("纯文本测试"),plain) }
        try {
            await { engine.state.value.lines.size==2 }
            ui {
                engine.pause()
                engine.pointLine(1)
                val overlay=OverlayLyricView(app)
                overlay.show(engine.state.value.lines,engine.lyricPosition,0,OverlayStyle(),engine.currentManualLine)
                assertEquals(1,overlay.selectedLine)
                assertEquals("Second",overlay.contentDescription)
            }
        } finally { ui { engine.pause() } }
    }
    @Test fun overlayDrawsTimedInkAndKeepsPreviousLine() {
        ui {
            val view=OverlayLyricView(app)
            val lines=listOf(Line("朝日",0,1000,words=listOf(Word(0,500,"朝"),Word(500,1000,"日")),
                translation="早晨",tokens=listOf(Token("朝日","あさひ"))),Line("",1000,1600))
            fun render(ms: Long): Int {
                val style=OverlayStyle(roman=true)
                view.show(lines,ms,2000,style)
                view.measure(View.MeasureSpec.makeMeasureSpec(920,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1400,View.MeasureSpec.AT_MOST))
                view.layout(0,0,920,view.measuredHeight)
                val bitmap=Bitmap.createBitmap(920,view.height,Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                val pixels=IntArray(bitmap.width*bitmap.height)
                bitmap.getPixels(pixels,0,920,0,0,920,view.height)
                bitmap.recycle()
                return pixels.count { it==Color.parseColor(style.highlight) }
            }
            val start=render(0)
            val mid=render(500)
            val gap=render(1300)
            assertTrue(start==0 && mid>100 && gap>mid)
            assertEquals(0,view.selectedLine)
        }
    }
    @Test fun patchInstalledApkAndVerifyTarget() {
        val assets=inst.context.assets
        val base=File(app.applicationInfo.sourceDir)
        val info=assets.open("device.target").bufferedReader().use { it.readLines() }
        val patch=File(app.cacheDir,"device.patch")
        val out=File(app.cacheDir,"rebuilt.apk")
        try {
            assets.open("device.patch").use { input -> patch.outputStream().use { input.copyTo(it) } }
            val runtime=Runtime.getRuntime()
            fun used()=runtime.totalMemory()-runtime.freeMemory()
            val begin=used()
            var peak=begin
            BinaryPatcher.apply(base,patch,out,info[0].toLong(),info[1]) { peak=maxOf(peak,used()) }
            assertEquals(info[0].toLong(),out.length())
            assertEquals(info[1],out.sha256())
            val old=app.packageManager.getPackageInfo(app.packageName,certFlags)
            val rebuilt=app.packageManager.getPackageArchiveInfo(out.path,certFlags)!!
            assertEquals(old.packageName,rebuilt.packageName)
            assertEquals(old.cert(),rebuilt.cert())
            assertTrue(rebuilt.code()>old.code())
            Log.i("UtatomoPatch","base=${base.length()}, delta=${patch.length()}, target=${out.length()}, sha256=${info[1]}, sampledHeapDelta=${peak-begin}")
            assertTrue(peak-begin<16L*1024*1024)
        } finally { out.delete(); patch.delete() }
    }
    @Test fun dataStoreZipAndNativeLibraryRoundTrip() {
        // 在测试子目录中独立打开 SQLite，不接触用户曲库。
        val db=File.createTempFile("library-",".db",app.cacheDir)
        val archive=File.createTempFile("library-",".zip",app.cacheDir)
        try {
            LibraryRepository(db,AndroidSql,{ true }).use { r ->
                val id=r.createPlaylist("Ｓtraße")
                assertThrows(IllegalArgumentException::class.java) { r.createPlaylist("strasse") }
                val t=track("朝日",id="42")
                r.add(listOf(t),id); r.favorite(t.key,true); r.played(t)
                val data=Profile(JsonObject(),r.snapshot()).importLyrics("netease:42","[00:00]朝日","手动")
                val backup=Backup(AndroidSql,app.cacheDir)
                backup.write(archive,data)
                assertEquals(data,backup.read(archive))
                val scope=CoroutineScope(Dispatchers.IO+SupervisorJob())
                val folder=java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(),"profile-test").toFile()
                try {
                    val repo=SettingsRepository(app,r,DiskCache(folder.resolve("cache")),scope,folder.resolve("settings.json"))
                    runBlocking {
                        repo.importZip(Uri.fromFile(archive))
                        repo.update { it.copy(source="github",display=it.display.copy(lyricOffset=500)) }
                        repo.exportZip(Uri.fromFile(archive))
                        repo.update { it.copy(source="mirror") }
                        r.deletePlaylist(id)
                        repo.importZip(Uri.fromFile(archive))
                        assertEquals(data.library,r.snapshot())
                        assertEquals("github",repo.settings.value.source)
                        assertEquals(500,repo.settings.value.display.lyricOffset)
                        assertEquals(data.practice,repo.profile().practice)
                    }
                } finally { runBlocking { scope.coroutineContext.job.cancelAndJoin() }; folder.deleteRecursively() }
            }
        } finally { db.delete(); archive.delete() }
    }
}
