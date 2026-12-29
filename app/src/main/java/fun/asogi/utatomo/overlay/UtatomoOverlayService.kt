package `fun`.asogi.utatomo.overlay

import `fun`.asogi.utatomo.core.lyrics.withCantonese
import `fun`.asogi.utatomo.utatomo
import `fun`.asogi.utatomo.data.storage.OverlayStyle
import `fun`.asogi.utatomo.diagnostics.Area
import `fun`.asogi.utatomo.ui.MainActivity
import android.app.*
import android.content.*
import android.content.res.Configuration
import android.graphics.*
import android.hardware.input.InputManager
import android.os.*
import android.provider.Settings
import android.service.quicksettings.*
import android.view.*
import android.view.WindowManager.LayoutParams as Params
import android.widget.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class WindowState(val open: Boolean=false,val locked: Boolean=false,val hidden: Boolean=false)
enum class OverlayAction { SHOW, HIDE, LOCK, UNLOCK, CLOSE }
private const val CHANNEL="lyrics"
private const val ID=867
object Overlay {
    internal var requestedByTile=false
    internal val status=MutableStateFlow(WindowState())
    val state=status.asStateFlow()
    fun intent(c: Context,a: OverlayAction)=Intent(c,UtatomoOverlayService::class.java).setAction(a.name)
    fun send(c: Context,a: OverlayAction): Boolean {
        if (!Settings.canDrawOverlays(c) && a!=OverlayAction.CLOSE) return false
        if (a==OverlayAction.CLOSE && !status.value.open) return true
        return try {
            c.startForegroundService(intent(c,a)); true
        } catch (e: RuntimeException) {
            c.utatomo.io.launch { c.utatomo.diagnostics.record(Area.OVERLAY,e) }
            false
        }
    }
}

class UtatomoOverlayService: Service() {
    private val main=CoroutineScope(Dispatchers.Main.immediate+SupervisorJob())
    private val wm by lazy { getSystemService(WindowManager::class.java)!! }
    private val nm by lazy { getSystemService(NotificationManager::class.java)!! }
    private lateinit var root: LinearLayout
    private lateinit var bar: LinearLayout
    private lateinit var lyrics: OverlayLyricView
    private val dp get()=resources.displayMetrics.density
    private val params=Params(1,Params.WRAP_CONTENT,Params.TYPE_APPLICATION_OVERLAY,
        Params.FLAG_NOT_FOCUSABLE or Params.FLAG_HARDWARE_ACCELERATED,PixelFormat.TRANSLUCENT).apply {
        gravity=Gravity.TOP or Gravity.LEFT
    }
    private var style=OverlayStyle()
    private var offset=0
    private var cantonese=false
    private var added=false
    private val status get()=Overlay.status.value
    override fun onBind(intent: Intent?)=null
    private fun notification(): Notification {
        val b=Notification.Builder(this,CHANNEL).setSmallIcon(`fun`.asogi.utatomo.R.drawable.ic_stat_utatomo)
            .setContentTitle("Utatomo · 悬浮歌词")
            .setContentText(if (status.hidden) "已隐藏" else if (status.locked) "已锁定，可触摸下方应用" else "可拖动位置和宽度")
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE))
        fun action(text: String,a: OverlayAction) {
            val pending=PendingIntent.getForegroundService(this,a.ordinal,Overlay.intent(this,a),PendingIntent.FLAG_IMMUTABLE)
            b.addAction(Notification.Action.Builder(null,text,pending).build())
        }
        if (status.locked) action("解锁",OverlayAction.UNLOCK) else action("锁定",OverlayAction.LOCK)
        if (status.hidden) action("显示",OverlayAction.SHOW) else action("隐藏",OverlayAction.HIDE)
        action("关闭",OverlayAction.CLOSE)
        return b.build()
    }
    override fun onCreate() {
        super.onCreate()
        nm.createNotificationChannel(NotificationChannel(CHANNEL,"悬浮歌词控制",NotificationManager.IMPORTANCE_LOW))
        startForeground(ID,notification())
        root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        lyrics=OverlayLyricView(this)
        bar=LinearLayout(this).apply {
            gravity=Gravity.CENTER
            background=android.graphics.drawable.GradientDrawable().apply {
                cornerRadius=24*dp
                setColor(0xf3262632.toInt())
                setStroke(dp.toInt(),0x35ded3ff)
            }
            clipToOutline=true
        }
        root.gravity=Gravity.CENTER_HORIZONTAL
        root.addView(bar,Params.WRAP_CONTENT,(44*dp).toInt())
        root.addView(lyrics,Params.MATCH_PARENT,Params.WRAP_CONTENT)
        fun button(label: String,action: ()->Unit) = TextView(this).apply {
            text=label; gravity=Gravity.CENTER; textSize=14f; setTextColor(0xffe1d9fc.toInt())
            background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x32c4afff),null,null)
            minWidth=(54*dp).toInt()
            setOnClickListener { action() }
            bar.addView(this,LinearLayout.LayoutParams(Params.WRAP_CONTENT,Params.MATCH_PARENT,1f))
        }
        button("−") { resize(-2) }
        button("+") { resize(2) }
        button("锁定") { apply(OverlayAction.LOCK) }
        button("关闭") { apply(OverlayAction.CLOSE) }
        button("↔") {}.apply { contentDescription="拖动改变宽度"; setOnTouchListener(drag(true)) }
        lyrics.setOnTouchListener(drag(false))
        root.addOnLayoutChangeListener { _,_,_,_,b,_,_,_,old -> if (b!=old) layout() }
        main.launch {
            try {
                utatomo.playback.preferences.collect {
                    style=it.overlay; offset=it.display.lyricOffset; cantonese=it.display.cantonese
                    layout()
                }
            } catch (e: Exception) { if (isActive) report(e) }
        }
        main.launch {
            val playback=utatomo.playback
            var previous: Any?=null
            var yue=false
            var lines=playback.state.value.lines
            while (isActive) {
                val s=playback.state.value
                if (previous!==s.lines || yue!=cantonese) {
                    previous=s.lines; yue=cantonese
                    lines=if (yue) s.lines else s.lines.map { it.withCantonese(false) }
                }
                if (!status.hidden) lyrics.show(lines,playback.lyricPosition,(s.anchor.duration-offset).coerceAtLeast(0),style,playback.currentManualLine)
                delay(if (s.playing && !status.hidden) 16 else 120)
            }
        }
    }
    private fun report(e: Exception) { utatomo.io.launch { utatomo.diagnostics.record(Area.OVERLAY,e) } }
    private fun persist() {
        val next=style
        utatomo.io.launch {
            try { utatomo.settings.update { it.copy(overlay=next) } }
            catch (e: Exception) { report(e) }
        }
    }
    private fun resize(change: Int) {
        style=style.copy(size=(style.size+change).coerceIn(18,56)); persist()
    }
    private fun drag(width: Boolean): View.OnTouchListener {
        var x=0f; var y=0f; var left=0; var top=0; var w=0
        return View.OnTouchListener { _,event ->
            when(event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x=event.rawX; y=event.rawY; left=params.x; top=params.y; w=params.width
                }
                MotionEvent.ACTION_MOVE -> {
                    val safe=available()
                    val dx=event.rawX-x
                    val ratio=if (width) ((w+dx)/safe.width()).coerceIn(.25f,1f) else style.widthRatio
                    val spaceX=(safe.width()*(1-ratio)).coerceAtLeast(1f)
                    val spaceY=(safe.height()-root.height).coerceAtLeast(1)
                    style=style.copy(widthRatio=ratio,xRatio=((left+if (width) 0f else dx)/spaceX).coerceIn(0f,1f),
                        yRatio=if (width) style.yRatio else ((top+event.rawY-y)/spaceY).coerceIn(0f,1f))
                    layout()
                }
                MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> persist()
            }
            true
        }
    }
    @Suppress("DEPRECATION")
    private fun available(): Rect {
        // 非全屏窗口由 WMS 以安全内容区左上角为原点；只扣除一次系统栏与刘海。
        if (Build.VERSION.SDK_INT>=30) {
            val metrics=wm.currentWindowMetrics
            val i=metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return Rect(0,0,(metrics.bounds.width()-i.left-i.right).coerceAtLeast(1),
                (metrics.bounds.height()-i.top-i.bottom).coerceAtLeast(1))
        }
        val p=Point()
        wm.defaultDisplay.getSize(p)
        return Rect(0,0,p.x,p.y)
    }
    private fun layout() {
        if (!status.open) return
        val safe=available()
        params.width=(style.widthRatio*safe.width()).toInt().coerceIn(minOf(safe.width(),(200*dp).toInt()),safe.width())
        params.x=((safe.width()-params.width)*style.xRatio).toInt()
        params.y=((safe.height()-root.height).coerceAtLeast(0)*style.yRatio).toInt()
        params.flags=Params.FLAG_NOT_FOCUSABLE or Params.FLAG_HARDWARE_ACCELERATED or
            if(status.locked) Params.FLAG_NOT_TOUCHABLE else 0
        params.alpha=if (status.locked && Build.VERSION.SDK_INT>=31)
            getSystemService(InputManager::class.java)!!.maximumObscuringOpacityForTouch.coerceIn(0f,1f) else 1f
        bar.visibility=if (status.locked) View.GONE else View.VISIBLE
        root.visibility=if (status.hidden) View.GONE else View.VISIBLE
        try {
            when {
                !Settings.canDrawOverlays(this) -> stopSelf()
                added -> wm.updateViewLayout(root,params)
                else -> { wm.addView(root,params); added=true }
            }
        } catch (e: RuntimeException) { report(e); stopSelf() }
    }
    private fun apply(a: OverlayAction) {
        val next=when(a) {
            OverlayAction.CLOSE -> { stopSelf(); return }
            OverlayAction.LOCK -> status.copy(locked=true)
            OverlayAction.UNLOCK -> status.copy(locked=false,hidden=false)
            OverlayAction.SHOW -> status.copy(hidden=false)
            OverlayAction.HIDE -> status.copy(hidden=true)
        }
        Overlay.status.value=next.copy(open=true)
        layout()
        nm.notify(ID,notification())
    }
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        apply(OverlayAction.entries.firstOrNull { it.name==intent?.action } ?: OverlayAction.CLOSE)
        return START_NOT_STICKY
    }
    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); layout() }
    override fun onDestroy() {
        main.cancel()
        Overlay.status.value=WindowState()
        if (added) runCatching { wm.removeViewImmediate(root) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}

class UtatomoOverlayTileService: TileService() {
    private var watch: Job?=null
    override fun onStartListening() {
        super.onStartListening()
        watch?.cancel()
        watch=CoroutineScope(Dispatchers.Main).launch {
            Overlay.state.collect { state ->
                qsTile?.apply {
                    icon=android.graphics.drawable.Icon.createWithResource(this@UtatomoOverlayTileService,`fun`.asogi.utatomo.R.drawable.ic_stat_utatomo)
                    label=if (state.locked || state.hidden) "找回歌词" else "悬浮歌词"
                    this.state=if (state.open && !state.hidden) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    updateTile()
                }
            }
        }
    }
    override fun onStopListening() { watch?.cancel(); super.onStopListening() }
    @Suppress("DEPRECATION")
    override fun onClick() {
        val state=Overlay.state.value
        if (state.open && Overlay.send(this,if(state.locked || state.hidden) OverlayAction.UNLOCK else OverlayAction.LOCK)) return
        Overlay.requestedByTile=true
        val i=Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT>=34) startActivityAndCollapse(PendingIntent.getActivity(this,11,i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        else startActivityAndCollapse(i)
    }
}
