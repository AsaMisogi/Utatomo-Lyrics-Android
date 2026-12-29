package `fun`.asogi.utatomo.update

import `fun`.asogi.utatomo.diagnostics.Area
import `fun`.asogi.utatomo.utatomo
import android.app.*
import android.content.*
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.*
import java.security.MessageDigest

sealed interface InstallState {
    data object Idle: InstallState
    data class Authorize(val settings: Intent): InstallState
    data class Submitted(val session: Int): InstallState
    data class Confirm(val system: Intent): InstallState
    data object Cancelled: InstallState
    data object Installed: InstallState
    data class Failed(val status: Int): InstallState
}

internal fun installVerified(c: Context, ready: Offer.Ready): InstallState {
    val pm=c.packageManager
    if (!pm.canRequestPackageInstalls()) return InstallState.Authorize(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+c.packageName)))
    c.validate(ready.apk,ready.release)
    val installer=pm.packageInstaller
    val params=PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(c.packageName)
        setSize(ready.release.apk.size)
        if (Build.VERSION.SDK_INT>=31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
    }
    val id=installer.createSession(params)
    try {
        installer.openSession(id).use { session ->
            val hash=MessageDigest.getInstance("SHA-256")
            session.openWrite("base.apk",0,ready.release.apk.size).use { dst ->
                ready.apk.inputStream().use { src ->
                    val buffer=ByteArray(65536)
                    while (true) {
                        val count=src.read(buffer)
                        if (count<0) break
                        hash.update(buffer,0,count)
                        dst.write(buffer,0,count)
                    }
                }
                require(hash.digest().hex()==ready.release.apk.sha256)
                session.fsync(dst)
            }
            // API 35+ 的 Session 要向回执填入状态，必须可变；同时用显式非导出组件限制目标。
            val intent=Intent(c,InstallReceiver::class.java).setAction("utatomo.INSTALL.$id")
            val flags=PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT>=31) PendingIntent.FLAG_MUTABLE else 0
            val sender=PendingIntent.getBroadcast(c,id,intent,flags).intentSender
            InstallReceiver.set(InstallState.Submitted(id))
            session.commit(sender)
        }
    } catch (e: Exception) {
        runCatching { installer.abandonSession(id) }
        c.utatomo.diagnostics.record(Area.INSTALL,e)
        InstallReceiver.set(InstallState.Failed(PackageInstaller.STATUS_FAILURE))
        throw e
    }
    return InstallReceiver.state.value
}

class InstallReceiver: BroadcastReceiver() {
    companion object {
        private val mutable=MutableStateFlow<InstallState>(InstallState.Idle)
        val state=mutable.asStateFlow()
        internal fun set(value: InstallState) { mutable.value=value }
        fun launchIfNeeded(activity: Activity) {
            val state=mutable.value as? InstallState.Confirm ?: return
            if (mutable.compareAndSet(state,InstallState.Idle)) {
                try { activity.startActivity(state.system) }
                catch (_: RuntimeException) { set(InstallState.Failed(PackageInstaller.STATUS_FAILURE_BLOCKED)) }
            }
        }
    }
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context,intent: Intent) {
        val id=intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,-1)
        if (id<0 || intent.action!="utatomo.INSTALL.$id") return
        val status=intent.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE)
        val prefs=context.getSharedPreferences("install",Context.MODE_PRIVATE)
        prefs.edit().putInt("status",status).apply()
        set(when(status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // 只让前台 Activity 触发系统确认，后台广播不强行拉起页面。
                val next=if (Build.VERSION.SDK_INT>=33) intent.getParcelableExtra(Intent.EXTRA_INTENT,Intent::class.java)
                    else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                next?.let { InstallState.Confirm(it) } ?: InstallState.Failed(status)
            }
            PackageInstaller.STATUS_SUCCESS -> InstallState.Installed
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallState.Cancelled
            else -> InstallState.Failed(status)
        })
    }
}
