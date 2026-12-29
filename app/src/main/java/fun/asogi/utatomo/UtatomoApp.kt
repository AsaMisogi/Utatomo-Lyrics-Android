package `fun`.asogi.utatomo

import android.app.Application
import android.app.ActivityManager
import android.content.pm.ApplicationInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import `fun`.asogi.utatomo.update.Offer
import `fun`.asogi.utatomo.update.UpdateManager
import android.content.Context
import android.net.Uri
import android.os.Build
import `fun`.asogi.utatomo.update.code
import `fun`.asogi.utatomo.data.AndroidSql
import `fun`.asogi.utatomo.data.remote.*
import `fun`.asogi.utatomo.data.storage.*
import `fun`.asogi.utatomo.diagnostics.DiagnosticsManager
import `fun`.asogi.utatomo.media.coordinator.PlaybackCoordinator
import `fun`.asogi.utatomo.media.local.AudioFiles
import kotlinx.coroutines.*
import java.io.File

// 每个进程只有一套曲库、偏好、时钟和播放状态，页面重建不重置播放。
class UtatomoApp: Application() {
    val io=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val diagnostics by lazy { DiagnosticsManager(filesDir) }
    val cache by lazy { DiskCache(File(cacheDir,"remote")) }
    val remote by lazy { RemoteServices(cache) }
    val audio by lazy { AudioFiles(this) }
    val library by lazy { LibraryRepository(File(filesDir,"library.sqlite3"),AndroidSql,audio::readable) }
    val settings by lazy { SettingsRepository(this,library,cache,io) }
    val updates by lazy { UpdateManager(this) }
    val playback by lazy { PlaybackCoordinator(this) }

    private val pending=MutableStateFlow<Offer?>(null)
    val availableUpdate=pending.asStateFlow()
    private var checked=false

    // 只从首次打开界面的主线程触发，系统唤醒通知监听服务时不联网。
    fun checkOnLaunch() {
        if (checked || !checkAtStartup(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE!=0,
                ActivityManager.isUserAMonkey() || (Build.VERSION.SDK_INT>=29 && ActivityManager.isRunningInUserTestHarness()))) return
        checked=true
        io.launch {
            try { pending.value=checkForUpdates() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* 离线、签名不符、没有新版均不打扰练唱。 */ }
        }
    }
    fun dismissUpdate() { pending.value=null }

    // 由 OpenDocument / OpenDocumentTree / CreateDocument 回调直接调用。
    suspend fun relocate(key: String,uri: Uri) = withContext(Dispatchers.IO) {
        val file=audio.pick(uri)
        library.relink(key,file.track.path)
    }
    suspend fun addDirectory(tree: Uri,playlist: String="") = withContext(Dispatchers.IO) {
        val audioFiles=audio.directory(tree)
        library.add(audioFiles.map { it.track },playlist)
        audioFiles
    }
    suspend fun exportDiagnostics(target: Uri) = withContext(Dispatchers.IO) {
        val text=diagnostics.report(Build.VERSION.SDK_INT,packageManager.getPackageInfo(packageName,0).code(),cache.size())
        requireNotNull(contentResolver.openOutputStream(target,"wt")).bufferedWriter().use { it.write(text) }
    }
    suspend fun checkForUpdates() = withContext(Dispatchers.IO) {
        settings.profile()
        updates.check(settings.settings.value.source)
    }
}
val Context.utatomo get()=applicationContext as UtatomoApp

internal fun checkAtStartup(debug: Boolean,automated: Boolean)=!debug && !automated
