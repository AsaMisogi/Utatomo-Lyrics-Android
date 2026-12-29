package `fun`.asogi.utatomo.ui.settings

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import `fun`.asogi.utatomo.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import `fun`.asogi.utatomo.ui.*
import kotlinx.coroutines.*
import android.content.Intent
import android.content.ClipData
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.NotificationManagerCompat
import `fun`.asogi.utatomo.data.storage.Preferences
import `fun`.asogi.utatomo.ui.sources.NotificationAccess
import `fun`.asogi.utatomo.update.*

@Composable fun About(s: Studio,p: Preferences) {
    val version=remember { s.app.packageManager.getPackageInfo(s.app.packageName,0).versionName }
    val report=rememberLauncherForActivityResult(CreateDocument("application/json")) { target->
        if(target!=null)s.launch("诊断报告未保存") { s.app.exportDiagnostics(target);s.notice("已导出诊断报告") }
    }
    Row(Modifier.fillMaxWidth().padding(vertical=14.dp),Arrangement.spacedBy(14.dp),Alignment.CenterVertically) {
        Brand(s,64)
        Column {
            Label(stringResource(R.string.app_name),size=22,bold=true)
            Hint("Android $version · 朝禊ASOGI")
        }
    }
    Sub("下载源")
    Choice(mapOf("auto" to "自动","mirror" to "国内加速","github" to "GitHub 直连"),p.source) { s.prefs { copy(source=it) } }
    Updates(s)
    Sub("权限体检")
    NotificationAccess(s)
    val notifications=remember(s.resume) { NotificationManagerCompat.from(s.activity).areNotificationsEnabled() }
    val granted=remember(s.resume) { Settings.canDrawOverlays(s.activity) }
    val install=remember(s.resume) { s.app.packageManager.canRequestPackageInstalls() }
    Cell("播放与浮窗通知",if(notifications)"已开启" else "未开启 · 通知栏无法控制浮窗",Icons.Rounded.NotificationsNone) {
        s.activity.requestAccess(Access.NOTIFICATIONS)
    }
    Cell("悬浮歌词",if(granted)"已授权" else "未授权",Icons.Rounded.Subtitles) {
        if(granted) s.activity.systemSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,true) else s.activity.overlay()
    }
    Cell("安装更新",if(install)"允许安装" else "仅安装正式版更新时需要",Icons.Rounded.SystemUpdate) {
        s.activity.systemSettings(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,true)
    }
    Sub("诊断与支持")
    Cell("导出脱敏诊断报告","不含歌名、歌词或文件路径",Icons.Rounded.BugReport) { report.launch("Utatomo-diagnostics.json") }
    Cell("赞赏作者","朝禊ASOGI · 微信赞赏码",Icons.Rounded.CardGiftcard){s.open(Panel.Support)}
    Cell("QQ 频道","AsaMisogi01",Icons.Rounded.Forum){s.open(Panel.Channel)}
    Sub("关于")
    Cell("使用指南",icon=Icons.Rounded.AutoStories){s.open(Panel.Guide)}
    Cell("第三方开源许可",icon=Icons.Rounded.Description){s.open(Panel.Licenses)}
}
@Composable private fun Updates(s: Studio) {
    val updates=s.app.updates
    val pending by s.app.availableUpdate.collectAsState()
    var offer by remember { mutableStateOf<Offer?>(pending) }
    LaunchedEffect(pending) { if(offer==null) offer=pending }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(-1f) }
    val state by InstallReceiver.state.collectAsState()
    val scope=rememberCoroutineScope()
    fun run(action: suspend ()->Unit) {
        scope.launch {
            busy=true
            try {action()} catch(e: CancellationException) {throw e}
            catch(e: Exception) {
                message=when {
                    updates.development->"暂未取得正式版标签，可前往发布页查看。"
                    e.message=="版本不是更高版本"->"已是最新版本"
                    else->"更新未完成，请检查网络或切换下载源重试。"
                }
            } finally { busy=false;progress=-1f }
        }
    }
    fun download(item: Offer,full: Long?=null) {
        run {
            message="下载中";progress=0f
            offer=updates.download(item,full){ progress=it }
            message=if(offer is Offer.Ready)"安装包已通过校验" else ""
        }
    }
    fun size(value: Long)="%.2f MiB".format(java.util.Locale.ROOT,value/1048576.0)
    Block {
        if(updates.development)Hint("当前为开发调试版",color=ink.accent)
        Row(Modifier.fillMaxWidth(),Arrangement.SpaceBetween,Alignment.CenterVertically) {
            Primary("检查更新",enabled=!busy) {
                run {
                    s.app.dismissUpdate()
                    offer=null
                    message="正在检查…"
                    if(updates.development)message="最新正式版 · "+updates.latestTag()
                    else {offer=s.app.checkForUpdates();message=""}
                }
            }
            TextButton({ s.visit(RELEASES) }) { Text("前往发布页") }
        }
        if(message.isNotBlank())Hint(if(progress>=1f)"正在合成并校验…" else message)
        if(busy) {
            if(progress<0f || progress>=1f)LinearProgressIndicator(Modifier.fillMaxWidth())
            else { LinearProgressIndicator({progress},Modifier.fillMaxWidth());Hint("${(progress*100).toInt()}%") }
        } else offer?.let { item->
            Label("版本 "+item.release.name,bold=true)
            when(item) {
                is Offer.Patch -> Primary("下载增量补丁 · "+size(item.bytes)) { download(item) }
                is Offer.ConfirmFull -> {
                    Hint(item.reason)
                    Primary("确认下载完整包 · "+size(item.bytes)) {download(item,item.bytes)}
                }
                is Offer.Ready -> {
                    Primary("安装更新") { run {
                        val result=updates.install(item)
                        if(result is InstallState.Authorize) {
                            message="请授权后返回，再点安装更新。"
                            s.activity.startActivity(result.settings)
                        }
                    } }
                    when(state) {
                        is InstallState.Submitted,is InstallState.Confirm->Hint("请在系统安装器中确认")
                        is InstallState.Failed->Hint("安装失败，可重试")
                        InstallState.Cancelled->Hint("已取消安装")
                        InstallState.Installed->Hint("安装完成")
                        else->Unit
                    }
                }
            }
        }
    }
}
@Composable fun Information(s: Studio,dest: Panel) {
    when(dest) {
        Panel.Support,Panel.Channel -> {
            val qq=dest==Panel.Channel
            val file=if(qq)"qq-channel.jpg" else "wechat-appreciation.png"
            val code by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null) {
                value=withContext(Dispatchers.IO) {
                    val image=s.app.assets.open(file).use { BitmapFactory.decodeStream(it) }
                    // 赞赏图的装饰框和角点延伸到第 39 像素。只裁展示副本，保存与分享仍用原图。
                    val shown=if(qq) image else {
                        val inset=42
                        Bitmap.createBitmap(image,inset,inset,image.width-2*inset,image.height-2*inset)
                    }
                    shown.asImageBitmap()
                }
            }
            Column(Modifier.fillMaxWidth(),Arrangement.spacedBy(8.dp),Alignment.CenterHorizontally) {
                code?.let { Image(it,if(qq)"QQ 频道二维码" else "微信赞赏码",Modifier.widthIn(max=340.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))) }
                Label(if(qq)"AsaMisogi01" else "朝禊ASOGI",size=20,bold=true)
                if(qq) {
                    Primary("前往 QQ 频道") { s.visit("https://pd.qq.com/s/1f4zzlvva9?b=5") }
                    TextButton({s.copy("AsaMisogi01")}) { Text("复制频道号") }
                } else Hint("用微信扫一扫，赞赏作者")
                ImageActions(s,file,if(qq)"image/jpeg" else "image/png")
            }
        }
        Panel.Licenses -> Licenses(s)
        else -> {
            listOf("从一首歌开始" to "首页可跟随手机音乐、打开本地歌曲或试唱示例。进入谱面后点左上角切换来源。跟随手机音乐需要通知使用权；没有进度时可点正在唱的句子校时。",
                "配对本地歌词" to "选择音频目录，把同名 .lrc 或 .yrc 和 .zh.lrc 或 .trans.lrc 放在音频旁边。也可从右上角导入，或粘贴 光（ひかり） 这样的注音。",
                "跟唱与循环" to "点一句跳转，手动滚动会暂停跟随。底栏左侧可循环本句，右侧展开后依次设 A、B 两点。歌词慢了点「提前」，快了点「延后」，不同播放器分别记忆。",
                "查词与练唱稿" to "打开查词后点词查看释义。长按一句可改词、插入换气点或写笔记。改稿只影响当前曲目；导出默认不含笔记。",
                "悬浮歌词" to "拖动歌词移动位置，拖动右侧把手调宽度。锁定后触摸穿透，可从通知、磁贴或控制坞找回。",
                "外接键盘" to "空格 播放或暂停；↑ / ↓ 切句；← / → 微调，按住 Shift 精调；L 单句循环；[ 和 ] 设置 A、B 点。双击品牌音符或按 Ctrl+Shift+M 听提示音。"
            ).forEach { (heading,body)-> Sub(heading); Text(body,fontSize=16.sp,lineHeight=26.sp) }
        }
    }
}
@Composable private fun Licenses(s: Studio) {
    val choices=listOf("CMUdict.txt","ToJyutping.txt","additional/EDRDG/EDRDG-LICENCE.txt",
        "additional/EDRDG/CC-BY-SA-4.0.txt","additional/EDRDG/JMdict_e.txt","additional/EDRDG/kanjidic2.xml.txt",
        "desktop-GPL-3.0.txt","desktop-sources.md")
    var file by remember { mutableStateOf("") }
    if(file.isEmpty()) {
        Hint("日语词库 · © James William Breen 与 EDRDG，CC BY-SA 4.0。基于 KANJIDIC2 / JMdict 摘编并改为 SQLite 索引。")
        Hint("AndroidX、Compose、Material Icons、Media3、Kotlin、Kuromoji、OkHttp、Gson、AndroidSVG · Apache License 2.0")
        Cell("Apache License 2.0",icon=Icons.AutoMirrored.Rounded.OpenInNew) {s.visit("https://www.apache.org/licenses/LICENSE-2.0")}
        choices.forEach { path -> Cell(path.substringAfterLast('/')) {file=path} }
    } else {
        BackHandler {file=""}
        val content by produceState("",file) {
            value=withContext(Dispatchers.IO) { s.app.assets.open("THIRD-PARTY-LICENSES/"+file).bufferedReader().use { it.readText() } }
        }
        TextButton({file=""}) {Text("返回许可列表")}
        Text(content,fontSize=14.sp,lineHeight=21.sp)
    }
}

@Composable private fun ImageActions(s: Studio,file: String,mime: String) {
    val resolver=s.activity.contentResolver
    fun copyTo(uri: Uri) {
        requireNotNull(resolver.openOutputStream(uri,"wt")).use { out ->
            s.app.assets.open(file).use { it.copyTo(out) }
        }
    }
    val save=rememberLauncherForActivityResult(CreateDocument(mime)) { uri ->
        if(uri!=null) s.launch("图片未保存") {
            withContext(Dispatchers.IO) { copyTo(uri) }
            s.notice("已保存图片")
        }
    }
    Row(Modifier.fillMaxWidth(),Arrangement.SpaceEvenly) {
        OutlinedButton({
            if(Build.VERSION.SDK_INT<29) save.launch(file)
            else s.launch("图片未保存") {
                withContext(Dispatchers.IO) {
                    val values=ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME,file)
                        put(MediaStore.Images.Media.MIME_TYPE,mime)
                        put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/Utatomo")
                        put(MediaStore.Images.Media.IS_PENDING,1)
                    }
                    val uri=requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values))
                    try {
                        copyTo(uri)
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING,0)
                        check(resolver.update(uri,values,null,null)==1)
                    } catch(e: Exception) { resolver.delete(uri,null,null);throw e }
                }
                s.notice("已保存到相册 · Utatomo")
            }
        }) { Text("保存图片") }
        OutlinedButton({
            s.launch("没有可分享的应用") {
                val uri=withContext(Dispatchers.IO) {
                    val dir=File(s.app.cacheDir,"codes").apply { mkdirs() }
                    val output=File(dir,file)
                    s.app.assets.open(file).use { input -> output.outputStream().use { input.copyTo(it) } }
                    FileProvider.getUriForFile(s.activity,s.app.packageName+".exports",output)
                }
                val intent=Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM,uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                intent.clipData=ClipData.newRawUri(file,uri)
                s.activity.startActivity(Intent.createChooser(intent,"分享图片"))
            }
        }) { Text("分享") }
    }
}
