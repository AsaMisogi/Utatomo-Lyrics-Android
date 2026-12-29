package `fun`.asogi.utatomo.ui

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import `fun`.asogi.utatomo.data.storage.*
import kotlin.math.pow

val palettes = linkedMapOf(
    "studio" to Palettes(),
    "tide" to Palettes(listOf("#141C23","#EDF4FA","#92CEF0"),listOf("#F3F7FA","#21313D","#28658A")),
    "amber" to Palettes(listOf("#201D1B","#F7F1E8","#EFBD81"),listOf("#FAF6EF","#332D25","#92551C"))
)
fun Theme.colors(scheme: String=id): List<String> {
    val p=palettes[scheme] ?: custom
    return if (mode=="dark") p.dark else p.light
}
fun Theme.withColor(index: Int, hex: String): Theme {
    val next=colors().toMutableList().apply { set(index,hex) }
    return copy(id="custom",custom=if (mode=="dark") custom.copy(dark=next) else custom.copy(light=next))
}
fun contrast(a: String,b: String): Double {
    fun luminance(hex: String): Double {
        fun channel(i: Int): Double {
            val n=hex.substring(i,i+2).toInt(16)/255.0
            return if (n<=.04045) n/12.92 else ((n+.055)/1.055).pow(2.4)
        }
        return .2126*channel(1)+.7152*channel(3)+.0722*channel(5)
    }
    val x=luminance(a)+.05
    val y=luminance(b)+.05
    return maxOf(x,y)/minOf(x,y)
}
fun swatch(hex: String)=Color(hex.drop(1).toLong(16) or 0xff000000)
fun Color.mix(other: Color, amount: Float)=lerp(this,other,amount)

@Immutable
data class Ink(val page: Color,val text: Color,val accent: Color) {
    val muted=page.mix(text,.69f)
    val sheet=page.mix(text,.055f)
    val soft=page.mix(text,.09f)
    val rule=page.mix(text,.13f)
    val wash=page.mix(accent,.15f)
}
private val LocalInk=staticCompositionLocalOf<Ink> { error("Paper is missing") }
val ink @Composable get()=LocalInk.current

@Composable fun Paper(theme: Theme,content: @Composable ()->Unit) {
    val colors=theme.colors()
    @Composable fun tone(i: Int)=animateColorAsState(swatch(colors[i]),tween(340),label="paper-$i").value
    val p=Ink(tone(0),tone(1),tone(2))
    val dark=theme.mode=="dark"
    val view=LocalView.current
    SideEffect {
        val w=(view.context as MainActivity).window
        WindowCompat.getInsetsController(w,view).apply {
            isAppearanceLightStatusBars=!dark
            isAppearanceLightNavigationBars=!dark
        }
    }
    val base=if(dark) darkColorScheme() else lightColorScheme()
    val scheme=base.copy(primary=p.accent,onPrimary=p.page,secondary=p.accent,onSecondary=p.page,
        secondaryContainer=p.wash,onSecondaryContainer=p.accent,primaryContainer=p.wash,onPrimaryContainer=p.accent,
        surface=p.page,onSurface=p.text,surfaceVariant=p.soft,onSurfaceVariant=p.muted,outline=p.muted,
        outlineVariant=p.rule,background=p.page,onBackground=p.text,surfaceContainer=p.sheet,
        surfaceContainerHigh=p.sheet,surfaceContainerHighest=p.soft,surfaceContainerLow=p.sheet,
        surfaceContainerLowest=p.page,surfaceTint=p.accent,inverseSurface=p.text,inverseOnSurface=p.page)
    CompositionLocalProvider(LocalInk provides p) {
        MaterialTheme(colorScheme=scheme) { Surface(Modifier.fillMaxSize(),color=p.page,content=content) }
    }
}

@Composable fun Glyph(icon: ImageVector,name: String,modifier: Modifier=Modifier,
                      tint: Color=ink.text,size: Int=23,enabled: Boolean=true,act: ()->Unit) {
    IconButton(onClick=act,enabled=enabled,modifier=modifier) {
        Icon(icon,name,Modifier.size(size.dp),tint=if(enabled)tint else ink.muted.copy(alpha=.45f))
    }
}
@Composable fun Label(text: String,modifier: Modifier=Modifier,color: Color=ink.text,
                      size: Int=16,bold: Boolean=false) {
    Text(text,modifier,color,fontSize=size.sp,fontWeight=if(bold) FontWeight.SemiBold else FontWeight.Normal,
        maxLines=1,overflow=TextOverflow.Ellipsis)
}
@Composable fun Hint(text: String,modifier: Modifier=Modifier,color: Color=ink.muted) {
    Text(text,modifier,color,fontSize=14.sp,lineHeight=21.sp)
}
@Composable fun Sub(text: String) {
    Text(text,Modifier.padding(top=12.dp,bottom=3.dp),ink.accent,fontSize=14.sp,fontWeight=FontWeight.SemiBold)
}
@Composable fun Strip(gap: Dp=7.dp,end: Dp=0.dp,content: @Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(end=end),
        Arrangement.spacedBy(gap),Alignment.CenterVertically,content)
}
@Composable fun Chip(label: String,active: Boolean=false,icon: ImageVector?=null,pad: Dp=13.dp,act: ()->Unit) {
    val color=if(active) ink.accent else ink.muted
    Row(Modifier.clip(CircleShape).background(if(active) ink.wash else ink.soft)
        .semantics { selected=active }.clickable(onClick=act).padding(horizontal=pad,vertical=8.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        icon?.let { Icon(it,null,Modifier.size(17.dp),color) }
        Label(label,color=color,size=14,bold=active)
    }
}
@Composable fun Choice(options: Map<String,String>,value: String,select: (String)->Unit) {
    Strip { options.forEach { (k,v)-> Chip(v,value==k) { select(k) } } }
}
@Composable fun Cell(title: String,subtitle: String="",icon: ImageVector?=null,
                     tail: @Composable ()->Unit={ Icon(Icons.Rounded.ChevronRight,null,tint=ink.muted) },
                     act: ()->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick=act)
        .heightIn(min=52.dp).padding(horizontal=6.dp,vertical=9.dp),Arrangement.spacedBy(13.dp),Alignment.CenterVertically) {
        icon?.let { Icon(it,null,Modifier.size(23.dp),ink.accent) }
        Column(Modifier.weight(1f),Arrangement.spacedBy(2.dp)) {
            Label(title)
            if(subtitle.isNotBlank()) Hint(subtitle)
        }
        tail()
    }
}
@Composable fun Toggle(title: String,on: Boolean,subtitle: String="",set: (Boolean)->Unit) {
    Cell(title,subtitle,tail={ Switch(on,null) }) { set(!on) }
}
@Composable fun Block(content: @Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(ink.sheet).padding(15.dp),
        Arrangement.spacedBy(7.dp),content=content)
}
@Composable fun fieldColors()=TextFieldDefaults.colors(
    focusedContainerColor=ink.page.mix(ink.accent,.10f),unfocusedContainerColor=ink.sheet,
    focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,
    unfocusedLabelColor=ink.muted,unfocusedPlaceholderColor=ink.muted)
@Composable fun SearchField(value: String,placeholder: String,change: (String)->Unit) {
    TextField(value,change,Modifier.fillMaxWidth(),singleLine=true,colors=fieldColors(),
        shape=RoundedCornerShape(18.dp),placeholder={ Text(placeholder) },
        leadingIcon={Icon(Icons.Rounded.Search,null)},trailingIcon={
            if(value.isNotEmpty())Glyph(Icons.Rounded.Close,"清空搜索"){change("")}
        })
}
@Composable fun Field(label: String,value: String,modifier: Modifier=Modifier,lines: Int=1,change: (String)->Unit) {
    TextField(value,change,modifier.fillMaxWidth(),label={Text(label)},singleLine=lines==1,colors=fieldColors(),
        minLines=lines,maxLines=if(lines==1) 1 else 10,shape=RoundedCornerShape(16.dp))
}
@Composable fun Primary(text: String,modifier: Modifier=Modifier,enabled: Boolean=true,act: ()->Unit) {
    Button(act,modifier.heightIn(min=48.dp),enabled=enabled) { Text(text,fontSize=16.sp) }
}
@Composable fun Confirm(title: String,body: String,close: ()->Unit,ok: String="确认",act: ()->Unit) {
    AlertDialog(close,title={Text(title)},text={Text(body)},confirmButton={TextButton(act){Text(ok)}},
        dismissButton={TextButton(close){Text("取消")}})
}
@Composable fun LoadMore(loading: Boolean,load: ()->Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical=10.dp),Alignment.Center) {
        TextButton(load,enabled=!loading) {
            Text(if(loading)"正在加载…" else "加载更多")
            if(!loading) Icon(Icons.Rounded.ExpandMore,null,Modifier.size(18.dp))
        }
    }
}

// 只在视口外还有内容的一侧渐隐。画笔按尺寸和纸色缓存，不创建离屏图层。
fun Modifier.fadingEdges(state: ScrollableState,paper: Color,top: Dp=26.dp,bottom: Dp=50.dp)=drawWithCache {
    val head=top.toPx().coerceAtMost(size.height*.22f)
    val foot=bottom.toPx().coerceAtMost(size.height*.27f)
    val clear=paper.copy(alpha=0f)
    val start=Brush.verticalGradient(0f to paper,.18f to paper,.60f to paper.copy(alpha=.46f),1f to clear,
        endY=head)
    val end=Brush.verticalGradient(0f to clear,.46f to paper.copy(alpha=.59f),.77f to paper,1f to paper,
        startY=size.height-foot,endY=size.height)
    onDrawWithContent {
        drawContent()
        if(state.canScrollBackward) drawRect(start,size=Size(size.width,head))
        if(state.canScrollForward) drawRect(end,Offset(0f,size.height-foot),Size(size.width,foot))
    }
}

@Composable fun Modifier.paperScroll(paper: Color=ink.page,bottom: Dp=50.dp): Modifier {
    val state=rememberScrollState()
    return fadingEdges(state,paper,bottom=bottom).verticalScroll(state)
}
@Composable fun Screen(title: String,back: ()->Unit,action: @Composable RowScope.()->Unit={},
                       content: @Composable ColumnScope.()->Unit) {
    Surface(Modifier.fillMaxSize(),color=ink.page) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
        horizontalAlignment=Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max=720.dp).fillMaxWidth().padding(6.dp),verticalAlignment=Alignment.CenterVertically) {
            Glyph(Icons.AutoMirrored.Rounded.ArrowBack,"返回",act=back)
            Label(title,Modifier.weight(1f),size=21,bold=true)
            action()
        }
        Column(Modifier.widthIn(max=720.dp).fillMaxSize().padding(horizontal=19.dp),Arrangement.spacedBy(10.dp),content=content)
    }
    }
}
@Composable fun Scroll(content: @Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxWidth().paperScroll(bottom=68.dp).padding(bottom=40.dp),
        Arrangement.spacedBy(10.dp),content=content)
}
fun stamp(ms: Long,precise: Boolean=false): String {
    val t=ms.coerceAtLeast(0)
    return "%d:%02d".format(java.util.Locale.ROOT,t/60000,t/1000%60)+
        if (precise) "."+(t%1000).toString().padStart(3,'0') else ""
}
val alignments=linkedMapOf("left" to "靠左","center" to "居中","right" to "靠右")
