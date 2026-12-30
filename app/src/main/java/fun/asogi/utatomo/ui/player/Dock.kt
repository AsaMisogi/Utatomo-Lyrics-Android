package `fun`.asogi.utatomo.ui.player

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import `fun`.asogi.utatomo.ui.*
import kotlinx.coroutines.*
import android.graphics.BitmapFactory
import android.graphics.drawable.PictureDrawable
import android.media.AudioManager
import android.net.Uri
import android.widget.ImageView
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.viewinterop.AndroidView
import com.caverock.androidsvg.SVG
import `fun`.asogi.utatomo.data.remote.SLEEVE
import `fun`.asogi.utatomo.data.storage.Display
import `fun`.asogi.utatomo.media.coordinator.*
import `fun`.asogi.utatomo.media.external.Accuracy
import `fun`.asogi.utatomo.overlay.*
import kotlin.math.roundToInt

@Composable fun Cover(s: Studio,path: String,modifier: Modifier,artwork: android.graphics.Bitmap?=null) {
    val image by produceState<ImageBitmap?>(null,path) {
        value=null
        if(path!=SLEEVE) value=withContext(Dispatchers.IO) {
            val file=Uri.parse(path).path ?: return@withContext null
            val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeFile(file,opts)
            opts.inJustDecodeBounds=false
            opts.inSampleSize=maxOf(1,maxOf(opts.outHeight,opts.outWidth)/256)
            BitmapFactory.decodeFile(file,opts)?.asImageBitmap()
        }
    }
    val cover=image ?: artwork?.takeUnless { it.isRecycled }?.asImageBitmap()
    if(cover!=null) Image(cover,null,modifier)
    else AndroidView({ context ->
        ImageView(context).apply {
            setLayerType(android.view.View.LAYER_TYPE_SOFTWARE,null)
            setImageDrawable(PictureDrawable(SVG.getFromAsset(context.assets,"sleeve.svg").renderToPicture(180,180)))
        }
    },modifier)
}
@Composable fun Heart(s: Studio,t: `fun`.asogi.utatomo.core.backup.Track,loved: Boolean) {
    val scale=remember { Animatable(1f) }
    val scope=rememberCoroutineScope()
    Glyph(if(loved)Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        if(loved)"取消最爱" else "加入最爱",Modifier.graphicsLayer { scaleX=scale.value;scaleY=scale.value },
        if(loved)Color(0xffe66178) else ink.text,25) {
        scope.launch { scale.snapTo(.73f);scale.animateTo(1f,spring(.36f,480f)) }
        s.favorite(t,!loved)
    }
}
@Composable fun Dock(s: Studio,p: Playback,d: Display,time: LongState,wide: Boolean,short: Boolean,motion: Boolean) {
    val t=p.track ?: return
    val saved by produceState(false,t.key,s.revision) {
        value=withContext(Dispatchers.IO) { runCatching { s.app.library.get(t.key).favorite }.getOrDefault(false) }
    }
    val expanded=s.expanded
    val compact=wide || short
    val outline=if(wide) RectangleShape else RoundedCornerShape(topStart=26.dp,topEnd=26.dp)
    Column(Modifier.fillMaxWidth().clip(outline).background(ink.sheet)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal+WindowInsetsSides.Bottom))
        .padding(horizontal=19.dp,vertical=if(short)5.dp else 8.dp),
        horizontalAlignment=Alignment.CenterHorizontally) {
        AnimatedVisibility(expanded,enter=expandVertically(spring(.86f,330f))+fadeIn(),exit=shrinkVertically()+fadeOut()) {
            Column {
                if(short) Row(Modifier.horizontalScroll(rememberScrollState()),Arrangement.spacedBy(20.dp),Alignment.CenterVertically) {
                    Column(Modifier.width(336.dp)) { Region(s,p);OverlayActions(s) }
                    Column(Modifier.width(342.dp)) { Timing(s,d) }
                    Column(Modifier.width(450.dp)) { Speed(s,p);Volume(s,p) }
                } else Column(Modifier.widthIn(max=700.dp).heightIn(max=358.dp)
                    .paperScroll(ink.sheet,32.dp),Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(),Arrangement.SpaceBetween,Alignment.CenterVertically) {
                        Label("分段练唱",size=19,bold=true)
                        OverlayActions(s,compact=true)
                    }
                    Region(s,p)
                    Timing(s,d)
                    Speed(s,p)
                    Volume(s,p)
                }
                HorizontalDivider(Modifier.padding(top=5.dp,bottom=if(short)4.dp else 10.dp),color=ink.rule)
            }
        }
        @Composable fun Meta(modifier: Modifier) {
            Row(modifier,verticalAlignment=Alignment.CenterVertically) {
                Cover(s,p.cover,Modifier.size(if(short)40.dp else 46.dp).clip(RoundedCornerShape(12.dp)),
                    p.connections.sources.firstOrNull { it.key==p.source }?.artwork)
                Column(Modifier.weight(1f).clickable { s.open(Panel.Versions) }.padding(horizontal=12.dp)) {
                    Label(t.title.ifBlank { "未知曲目" },size=16,bold=true)
                    Label(t.artist.ifBlank { p.label() },color=ink.muted,size=13)
                }
                Heart(s,t,saved)
                Glyph(Icons.Rounded.AddCircleOutline,"加入歌单",size=25) { s.target=t;s.open(Panel.Lists) }
            }
        }
        if(!compact) Meta(Modifier.fillMaxWidth())
        if(!wide) Scrubber(s,p,time)
        Row(Modifier.fillMaxWidth(),Arrangement.SpaceEvenly,Alignment.CenterVertically) {
            if(wide) {
                Meta(Modifier.weight(.96f))
                Box(Modifier.weight(1.12f).padding(horizontal=16.dp)) { Scrubber(s,p,time) }
            } else if(compact) Meta(Modifier.weight(1f))
            val loop=p.loop!=null
            val turn by animateFloatAsState(if(loop)360f else 0f,tween(480,easing=FastOutSlowInEasing))
            Glyph(Icons.Rounded.RepeatOne,if(loop)"清除循环" else "单句循环",
                Modifier.graphicsLayer { rotationZ=if(motion)turn else 0f }.background(if(loop) ink.wash else Color.Transparent,CircleShape),
                if(loop)ink.accent else ink.muted,25) { s.repeat() }
            Glyph(Icons.Rounded.SkipPrevious,"上一句",size=34) { s.skip(-1) }
            FilledIconButton(s.player::toggle,Modifier.size(if(short)48.dp else 56.dp)) {
                Icon(if(p.wantsPlay) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if(p.wantsPlay)"暂停" else "播放",Modifier.size(35.dp))
            }
            Glyph(Icons.Rounded.SkipNext,"下一句",size=34) { s.skip(1) }
            val angle by animateFloatAsState(if(expanded)180f else 0f)
            Glyph(Icons.Rounded.KeyboardArrowUp,if(expanded)"收起练唱工具" else "展开练唱工具",
                Modifier.graphicsLayer { rotationZ=angle }.background(ink.soft,CircleShape),ink.text,27) { s.expanded=!expanded }
        }
    }
}
private fun DrawScope.rail(color: Ink,x: Float,dragging: Boolean=false,region: (DrawScope.()->Unit)?=null) {
    drawLine(color.rule,Offset(0f,center.y),Offset(size.width,center.y),4.dp.toPx(),StrokeCap.Round)
    region?.invoke(this)
    drawLine(color.accent,Offset(0f,center.y),Offset(x,center.y),4.dp.toPx(),StrokeCap.Round)
    drawCircle(color.accent,(if(dragging)8 else 5).dp.toPx(),Offset(x,center.y))
}
@Composable private fun Scrubber(s: Studio,p: Playback,time: LongState) {
    val duration=p.anchor.duration
    val seconds by remember { derivedStateOf { time.longValue/1000 } }
    val color=ink
    var scrub by remember(p.generation) { mutableStateOf<Float?>(null) }
    Row(Modifier.fillMaxWidth().height(35.dp),Arrangement.spacedBy(10.dp),Alignment.CenterVertically) {
        Label(stamp(scrub?.let { (duration*it).toLong() } ?: seconds*1000),color=ink.muted,size=12)
        val canSeek=duration>0 && p.capabilities.seek
        if(p.mode==Mode.EXTERNAL && p.accuracy!=Accuracy.SYNCED) {
            Label("点句校时",Modifier.clickable { s.calibrating=!s.calibrating },ink.accent,13)
        }
        Canvas(Modifier.weight(1f).fillMaxHeight().semantics {
            contentDescription="播放进度"
            if(canSeek) setProgress { s.player.seek((it*duration).toLong());true }
        }.pointerInput(duration,canSeek) {
            if(canSeek) detectTapGestures { s.player.seek((it.x/size.width*duration).toLong()) }
        }.pointerInput(duration,canSeek) {
            if(canSeek) detectHorizontalDragGestures(onDragCancel={scrub=null},onDragEnd={
                scrub?.let { s.player.seek((duration*it).toLong()) };scrub=null
            }) { change,_->scrub=(change.position.x/size.width).coerceIn(0f,1f) }
        }) {
            val max=duration.coerceAtLeast(1)
            val x=size.width*(scrub ?: (time.longValue/max.toFloat()).coerceIn(0f,1f))
            rail(color,x,scrub!=null) {
                p.loop?.let {
                    drawLine(color.accent.copy(alpha=.52f),Offset(it.a*size.width/max,center.y),
                        Offset(it.b*size.width/max,center.y),11.dp.toPx(),StrokeCap.Round)
                }
            }
            s.a?.let { drawCircle(color.accent,5.dp.toPx(),Offset(it*size.width/max,center.y)) }
        }
        Label(if(duration>0)stamp(duration) else "–:––",color=ink.muted,size=12)
    }
}
@Composable private fun Stepper(label: String,value: Int,minus: String,plus: String,adjust: (Int)->Unit,
                                extra: @Composable ()->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f),Arrangement.SpaceBetween,Alignment.CenterVertically) {
            Glyph(Icons.Rounded.Remove,minus,Modifier.size(42.dp),ink.accent) { adjust(-1) }
            Text("$label  $value ms",fontSize=14.sp,lineHeight=18.sp)
            Glyph(Icons.Rounded.Add,plus,Modifier.size(42.dp),ink.accent) { adjust(1) }
        }
        Box(Modifier.width(106.dp),Alignment.CenterEnd) { extra() }
    }
}
internal fun offsetLabel(ms: Int)=when {
    ms<0 -> "提前 "+(-ms)+" ms"
    ms>0 -> "延后 $ms ms"
    else -> "0 ms"
}
@Composable fun OffsetControl(s: Studio,d: Display) {
    val playback by s.player.state.collectAsState()
    val source=when(playback.offsetKey) {
        "sample" -> "体验示例"
        "manual" -> "手动时钟"
        null -> "本地音频"
        else -> playback.playerName
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ink.wash)
        .padding(horizontal=10.dp,vertical=5.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),Arrangement.spacedBy(8.dp),Alignment.CenterVertically) {
            Label("歌词偏移 · $source",Modifier.weight(1f),ink.muted,13)
            Label(offsetLabel(d.lyricOffset),color=ink.accent,size=15,bold=true)
        }
        Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(5.dp),Alignment.CenterVertically) {
            @Composable fun adjust(ms: Int?) {
                val name=ms?.let(::offsetLabel) ?: "偏移归零"
                Button({s.offset(ms)},Modifier.weight(1f).height(44.dp).semantics { contentDescription=name },
                    colors=ButtonDefaults.buttonColors(containerColor=ink.accent.copy(alpha=.15f),contentColor=ink.accent),
                    contentPadding=PaddingValues(0.dp)) {
                    Text(ms?.let { kotlin.math.abs(it).toString() } ?: "归零",fontSize=14.sp,maxLines=1)
                }
            }
            Label("提前",color=ink.text,size=13)
            adjust(-100);adjust(-50);adjust(null);adjust(50);adjust(100)
            Label("延后",color=ink.text,size=13)
        }
    }
}
@Composable fun OverlayActions(s: Studio,compact: Boolean=false) {
    val w by Overlay.state.collectAsState()
    Row(Modifier.horizontalScroll(rememberScrollState()),Arrangement.spacedBy(8.dp),Alignment.CenterVertically) {
        Chip("悬浮歌词",w.open,Icons.Rounded.Subtitles) {
            if(w.open) Overlay.send(s.activity,OverlayAction.CLOSE) else s.activity.overlay()
        }
        if(w.open) {
            val lock=if(w.locked)Icons.Rounded.Lock else Icons.Rounded.LockOpen
            val label=if(w.locked)"解锁" else "穿透锁定"
            fun toggle() {
                s.haptic();Overlay.send(s.activity,if(w.locked) OverlayAction.UNLOCK else OverlayAction.LOCK)
            }
            val show=if(w.hidden)"显示" else "隐藏"
            fun visible() { Overlay.send(s.activity,if(w.hidden) OverlayAction.SHOW else OverlayAction.HIDE) }
            if(compact) {
                Glyph(lock,label,Modifier.size(36.dp),if(w.locked)ink.accent else ink.muted,act=::toggle)
                Glyph(if(w.hidden)Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,show,Modifier.size(36.dp),act=::visible)
            } else {
                Chip(label,w.locked,lock,act=::toggle)
                Chip(show,act=::visible)
            }
        }
    }
}
@Composable private fun Region(s: Studio,p: Playback) {
    Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(8.dp),Alignment.CenterVertically) {
        val start=s.a ?: p.loop?.a
        Box(Modifier.weight(1f)) {
            Strip(gap=10.dp) {
                Chip("A  "+(start?.let { stamp(it,true) } ?: "设起点"),start!=null,act=s::markA)
                Chip("B  "+(p.loop?.let { stamp(it.b,true) } ?: "设终点"),p.loop!=null,act=s::markB)
            }
        }
        TextButton(s::clearLoop,enabled=p.loop!=null || s.a!=null) { Text("清除循环") }
    }
}
@Composable private fun Timing(s: Studio,d: Display) {
    Stepper("微调步长",step(d.nudgeMs,s.fine),"后退","前进",{ s.nudge(it) }) {
        Chip("1/10 精调",s.fine) { s.fine=!s.fine }
    }
    OffsetControl(s,d)
}
@Composable private fun Speed(s: Studio,p: Playback) {
    if(p.capabilities.speed) Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(15.dp),Alignment.CenterVertically) {
        Hint("倍速")
        Strip(gap=12.dp,end=12.dp) {
            listOf(.5f,.75f,.9f,1f,1.25f,1.5f).forEach { v ->
                Chip("$v×",p.anchor.speed==v,pad=12.dp) { s.player.speed(v) }
            }
        }
    } else Hint("当前播放器未开放倍速")
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun FineSlider(value: Float,change: (Float)->Unit,modifier: Modifier,
                                   label: String,range: ClosedFloatingPointRange<Float>,finish: ()->Unit) {
    val color=ink
    Slider(value,change,modifier.semantics { contentDescription=label },
        valueRange=range,onValueChangeFinished=finish,
        thumb={Spacer(Modifier.size(10.dp))},
        track={state->Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            rail(color,size.width*(state.value-range.start)/(range.endInclusive-range.start))
        }})
}

@Composable private fun Volume(s: Studio,p: Playback) {
    if(p.mode!=Mode.MANUAL) {
        val system=p.mode==Mode.EXTERNAL
        val audio=s.activity.getSystemService(AudioManager::class.java)!!
        val stream=AudioManager.STREAM_MUSIC
        var volume by remember(p.generation,s.resume) { mutableFloatStateOf(if(system)
            100f*audio.getStreamVolume(stream)/audio.getStreamMaxVolume(stream).coerceAtLeast(1) else p.volume.toFloat()) }
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            val label=if(system)"系统媒体音量" else "本地音量"
            Hint(label)
            FineSlider(volume,{volume=it},Modifier.weight(1f),label,0f..100f) { s.player.volume(volume.roundToInt()) }
            Label("${volume.roundToInt()}%",Modifier.width(38.dp),size=13)
        }
    }
}
