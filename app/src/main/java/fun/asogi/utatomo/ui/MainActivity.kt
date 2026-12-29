package `fun`.asogi.utatomo.ui

import android.content.*
import android.app.NotificationManager
import androidx.core.app.NotificationManagerCompat
import `fun`.asogi.utatomo.media.external.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.*
import `fun`.asogi.utatomo.R
import `fun`.asogi.utatomo.utatomo
import `fun`.asogi.utatomo.media.local.ChimePlayer
import `fun`.asogi.utatomo.overlay.*
import `fun`.asogi.utatomo.update.InstallReceiver
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private var requesting: Access?=null
    private val permission=registerForActivityResult(RequestPermission()) { granted ->
        val goal=requesting ?: return@registerForActivityResult
        requesting=null
        if (goal==Access.NOTIFICATIONS) {
            if (!granted) notificationSettings()
        } else continueAccess(goal)
    }

    fun listenerEnabled(): Boolean = if(Build.VERSION.SDK_INT>=27)
        getSystemService(NotificationManager::class.java)!!.isNotificationListenerAccessGranted(
            ComponentName(this,UtatomoNotificationListenerService::class.java))
        else packageName in NotificationManagerCompat.getEnabledListenerPackages(this)

    fun followMusic() = requestAccess(Access.SYNC)
    fun overlay() = requestAccess(Access.OVERLAY)
    fun notificationSettings() = systemSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    fun systemSettings(action: String,appDetails: Boolean=false) {
        studio.launch("请打开系统设置，搜索 ${getString(R.string.app_name)} 并管理权限") {
            val data=if(appDetails) Uri.parse("package:$packageName") else null
            startActivity(Intent(action,data).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
        }
    }
    fun requestAccess(goal: Access) {
        if (requesting!=null) return
        val missing=Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=0
        if (needsNotificationPrompt(goal,missing,listenerEnabled())) {
            requesting=goal
            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else continueAccess(goal)
    }
    private fun continueAccess(goal: Access) {
        when(goal) {
            Access.NOTIFICATIONS -> notificationSettings()
            Access.OVERLAY -> if (Settings.canDrawOverlays(this)) openOverlay() else studio.guide=goal
            Access.SYNC -> studio.guide=goal
        }
    }
    fun openOverlay() {
        if (!Overlay.send(this,OverlayAction.UNLOCK)) notice("请从应用内重新打开悬浮歌词")
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("access",requesting?.name)
        outState.putString("guide",studio.guide?.name)
        super.onSaveInstanceState(outState)
    }
    private var sound: ChimePlayer?=null
    fun chime() { (sound ?: ChimePlayer(this).also { sound=it }).play() }
    private lateinit var studio: Studio
    fun notice(text: String) { Toast.makeText(this,text,Toast.LENGTH_SHORT).show() }
    override fun onDestroy() { sound?.close(); super.onDestroy() }
    override fun onResume() {
        super.onResume()
        studio.resume++
        if (Overlay.requestedByTile) { Overlay.requestedByTile=false; overlay() }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT>=29) window.isNavigationBarContrastEnforced=false
        studio=Studio(this,utatomo)
        requesting=savedInstanceState?.getString("access")?.let(Access::valueOf)
        studio.guide=savedInstanceState?.getString("guide")?.let(Access::valueOf)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch { InstallReceiver.state.collect { InstallReceiver.launchIfNeeded(this@MainActivity) } }
                launch { utatomo.playback.state.collect {
                    (it.error ?: it.tip)?.let { msg -> notice(msg); utatomo.playback.clearNotice() }
                } }
            }
        }
        setContent { PracticeRoom(studio) }
        utatomo.checkOnLaunch()
        if (savedInstanceState==null) receive(intent)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent) }
    private fun receive(intent: Intent) {
        if (intent.action!=Intent.ACTION_VIEW) return
        val uri=intent.data?.takeIf { it.scheme=="content" && it.authority!="$packageName.exports" } ?: return
        if (checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION)!=0) {
            notice("请从文件管理器授予读取权限"); return
        }
        studio.launch("文件不可读，请从来源页重新选择") {
            val name=withContext(Dispatchers.IO) { DocumentFile.fromSingleUri(this@MainActivity,uri)?.name.orEmpty() }
            val ext=name.substringAfterLast('.').lowercase()
            if (ext in setOf("txt","lrc","yrc") || intent.type?.startsWith("text/")==true) {
                studio.importText(withContext(Dispatchers.IO) { utatomo.audio.text(uri) },name)
            } else {
                val persist=intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION!=0
                val file=utatomo.audio.pick(uri,persist)
                studio.close()
                utatomo.playback.local(file)
            }
        }
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::studio.isInitialized && studio.shortcut(event)) return true
        return super.dispatchKeyEvent(event)
    }
}
