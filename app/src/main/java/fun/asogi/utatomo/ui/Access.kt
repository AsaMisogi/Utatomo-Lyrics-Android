package `fun`.asogi.utatomo.ui

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import `fun`.asogi.utatomo.R
import androidx.compose.ui.unit.*
import `fun`.asogi.utatomo.media.external.*

enum class Access { SYNC, OVERLAY, NOTIFICATIONS }

internal fun needsNotificationPrompt(goal: Access,missing: Boolean,listener: Boolean)=
    missing && (goal!=Access.SYNC || !listener)

@Composable internal fun listenerAccess(s: Studio)=remember(s.resume) { s.activity.listenerEnabled() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun AccessGuide(s: Studio,goal: Access,connections: Connections,foreground: Boolean) {
    val sync=goal==Access.SYNC
    val granted=if(sync) listenerAccess(s) else remember(s.resume) { Settings.canDrawOverlays(s.activity) }
    val playing=nowPlaying(connections.sources,SystemClock.elapsedRealtime())
    fun dismiss() { s.guide=null }
    LaunchedEffect(goal,foreground,granted,playing?.key) {
        if (!foreground || !granted) return@LaunchedEffect
        if (!sync) {
            dismiss()
            s.activity.openOverlay()
        } else if (playing!=null) {
            dismiss()
            s.close()
            s.player.external(playing.key)
        }
    }
    if(granted && (!sync || playing!=null)) return
    ModalBottomSheet(::dismiss,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
        containerColor=ink.page,dragHandle={ BottomSheetDefaults.DragHandle(color=ink.rule) }) {
        Column(Modifier.fillMaxWidth().paperScroll().padding(start=22.dp,end=22.dp,bottom=20.dp),
            Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Brand(s,42)
                Label(if(sync)"开启音乐同步" else "开启悬浮歌词",size=23,bold=true)
            }
            if (granted) {
                Label("通知使用权已开启",color=ink.accent,bold=true)
                Text("去音乐应用播放一首歌，再回来就能跟唱。",lineHeight=25.sp)
                if(!connections.connected) Hint("正在连接系统播放器…")
                connections.sources.forEach { src ->
                    Cell(src.meta.title.ifBlank { "当前曲目" },src.appName,Icons.Rounded.Headphones) {
                        dismiss();s.close();s.player.external(src.key)
                    }
                }
            } else {
                val appName=stringResource(R.string.app_name)
                Hint(if(sync)"$appName 通过音乐通知识别歌名和进度，不读取聊天内容。允许发送通知和读取播放进度是两项不同的权限。"
                    else "开启后，切到其他应用也能看歌词。")
                Block {
                    Text(if(sync)"第 1 步 · 选择 $appName" else "第 1 步 · 允许显示在其他应用上层",fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold)
                    Button({
                        if(sync) s.activity.systemSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        else s.activity.systemSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,true)
                    },Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                        Text(if(sync)"去开启通知使用权" else "去开启悬浮窗权限")
                    }
                    Hint(if(sync)"第 2 步 · 打开开关，播放音乐后返回这里。" else "第 2 步 · 打开开关，返回后自动显示歌词。")
                }
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Label("开关是灰色的？",color=ink.accent,bold=true)
                    Hint("如果系统列表里「$appName」的开关是灰色的，请点下方「前往应用信息」→ 右上角 ⋮ →「允许受限设置」，再回来打开开关。")
                    OutlinedButton({s.activity.systemSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,true)},
                        Modifier.fillMaxWidth().heightIn(min=46.dp)) { Text("前往应用信息") }
                }
            }
            TextButton(::dismiss,Modifier.align(Alignment.CenterHorizontally)) { Text("稍后再说") }
        }
    }
}
