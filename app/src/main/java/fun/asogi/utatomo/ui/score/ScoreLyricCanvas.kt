package `fun`.asogi.utatomo.ui.score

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import `fun`.asogi.utatomo.ui.*
import kotlinx.coroutines.*
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.lazy.*
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.data.storage.Display
import `fun`.asogi.utatomo.media.coordinator.Playback
import kotlin.math.*

private data class Run(val span: ScoreSpan,val word: Int,val x: Float,val y: Float,val width: Float,val baseWidth: Float) {
    val origin get()=x+(width-baseWidth)/2
}
private data class Mark(val span: ScoreSpan,val x: Float,val baseline: Float,val width: Float,val scale: Float,
                        val tracking: Float)
private data class Layout(val runs: List<Run>,val marks: List<Mark>,val height: Float,val row: Float,val top: Float,
                          val base: Paint,val note: Paint,val loose: List<String>)

// 换气符不占时间。按码点保存区间；只有实际测量 Android 字形时才使用 UTF-16。
private fun arrange(line: Line,d: Display,width: Float,em: Float,font: Typeface?): Layout {
    val base=Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize=em; typeface=font }
    val note=Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize=em*.435f }
    val kana=lyricCells(line)
    val roman=lyricCells(line,true)
    val tokens=line.displayTokens
    val cells=if(!d.ruby && d.romaji) roman else kana
    val showTop=d.ruby || d.romaji || (d.cantonese && line.cantoneseTokens!=null)
    val upper=if(showTop) cells.readings(line.breaks) else emptyList()
    val wordOffsets=tokens.runningFold(0) { n,t->n+t.text.sizeCp }
    val lower=if(d.ruby && d.romaji) roman.readings(line.breaks).filter { span ->
        line.segments.roman.isNotEmpty() || tokens.getOrNull(wordOffsets.binarySearch(span.start))?.language=="ja"
    } else emptyList()
    val top=if(upper.isNotEmpty()) em*.56f else 0f
    val row=top+em*1.26f+if(lower.isNotEmpty()) em*.59f else 0f
    val runs=mutableListOf<Run>()
    var x=0f
    var y=0f
    var rowStart=0
    fun alignRow() {
        val space=(width-x).coerceAtLeast(0f)
        val dx=when(d.align) { "left"->0f; "right"->space;else->space/2 }
        for(i in rowStart until runs.size) runs[i]=runs[i].copy(x=runs[i].x+dx)
        rowStart=runs.size
    }
    var tokenIndex=0
    var tokenEnd=tokens.firstOrNull()?.text?.sizeCp ?: 0
    val cuts=line.breaks.toSet()
    fun place(at: Int,end: Int,reading: ScoreSpan?) {
        while(at>=tokenEnd && tokenIndex<tokens.lastIndex) { tokenIndex++;tokenEnd+=tokens[tokenIndex].text.sizeCp }
        val text=line.text.sliceCp(at,end)
        val bw=base.measureText(text)
        val measure=reading?.let { note.measureText(it.intersect(at,end).text) } ?: 0f
        // 三拍假名优先向旁边无注音的字借位，而不是把汉字两侧撑开。
        val span=maxOf(bw,measure*.76f,measure-em*.34f)
        if(span>width && end-at>1) {
            val mid=(at+end)/2
            place(at,mid,reading)
            place(mid,end,reading)
            return
        }
        val gap=if(at in cuts) em*.7f else 0f
        if(x>0 && x+gap+span>width) { alignRow();y+=row;x=0f }
        if(x>0) x+=gap
        val w=span.coerceAtMost(width)
        runs+=Run(ScoreSpan(text,at,end),tokenIndex,x,y,w,bw)
        x+=w
    }
    val length=line.text.sizeCp
    val boundaries=sortedSetOf(0,length)
    boundaries.addAll(cuts)
    boundaries.addAll(wordOffsets)
    for(span in upper+lower) { boundaries+=span.start;boundaries+=span.end }
    var hint=0
    for((a,b) in boundaries.zipWithNext()) {
        if(b>length)break
        while(hint<upper.size && upper[hint].end<=a)hint++
        place(a,b,upper.getOrNull(hint)?.takeIf { it.start<=a })
    }
    alignRow()
    // Ruby 可以只覆盖汉字，罗马音则跨过整个词（含送假名）。两者各自投影到同一组原文坐标。
    val marks=mutableListOf<Mark>()
    fun project(layer: List<ScoreSpan>,below: Boolean) {
        var first=0
        for((index,span) in layer.withIndex()) {
            while(first<runs.size && runs[first].span.end<=span.start)first++
            var j=first
            while(j<runs.size && runs[j].span.start<span.end) {
                val left=runs[j]
                var right=left
                j++
                while(j<runs.size && runs[j].span.start<span.end && runs[j].y==left.y &&
                    runs[j].span.start !in cuts)right=runs[j++]
                val part=span.intersect(left.span.start,right.span.end)
                if(part.text.isBlank())continue
                // 不挪动整词中心。把较短的拉丁读音在词内略微疏排，缩小日文相邻词素的断层。
                note.letterSpacing=0f
                val natural=note.measureText(part.text).coerceAtLeast(1f)
                val end=right.origin+right.baseWidth
                val romanWord=(below || (!d.ruby && d.romaji)) && tokens.getOrNull(left.word)?.language=="ja"
                val tracking=if(romanWord && part.text.length>1)
                    ((end-left.origin-natural)/(part.text.length*note.textSize)).coerceIn(0f,.075f) else 0f
                note.letterSpacing=tracking
                val measured=if(tracking>0f) note.measureText(part.text).coerceAtLeast(1f) else natural
                val before=if(layer.getOrNull(index-1)?.end==part.start) left.origin-left.x else left.origin
                val after=if(layer.getOrNull(index+1)?.start==part.end) right.x+right.width-end else width-end
                val fit=fitReading(left.origin,end,measured,em,before,after)
                val baseline=left.y+if(below)top+em*1.65f else em*.44f
                marks+=Mark(part,fit.left,baseline,fit.width,fit.width/measured,tracking)
            }
        }
    }
    project(upper,false)
    project(lower,true)
    return Layout(runs,marks,y+row,row,top,base,note,listOfNotNull(kana.unaligned.takeIf { d.ruby && it.isNotBlank() },
        roman.unaligned.takeIf { d.romaji && it.isNotBlank() }))
}

@Composable fun ScoreLyricCanvas(line: Line,d: Display,active: Boolean,time: LongState,duration: Long,
                                font: Typeface?,selected: Int?,tap: (Int?)->Unit,hold: ()->Unit,compact: Boolean=false) {
    val density=LocalDensity.current
    val colors=ink
    val body by animateColorAsState(if(active) colors.text else colors.page.mix(colors.text,.74f),tween(220))
    val note by animateColorAsState(if(active) colors.page.mix(colors.text,.83f) else colors.muted,tween(220))
    val onTap by rememberUpdatedState(tap)
    val onHold by rememberUpdatedState(hold)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 桌面字号换算为手机谱面字号，保留系统文字缩放。
        val factor=when { compact->.71f;maxWidth>520.dp->1f;else->.8f }
        val em=with(density) { (d.size*factor).sp.toPx() }
        val width=constraints.maxWidth
        // 短英文尾词不孤行；只压缩接近一行的句子，长句仍按词换行。
        val size=remember(line,em,font,width) {
            val length=Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize=em;typeface=font }.measureText(line.text)
            if(length>width && length<width*1.15f && line.text.any { it in 'a'..'z' })
                em*width/length*.985f else em
        }
        val layout=remember(line,d,width,size,font) { arrange(line,d,width.coerceAtLeast(1).toFloat(),size,font) }
        Column {
            Canvas(Modifier.fillMaxWidth().height(with(density) { layout.height.toDp() })
                .semantics {
                    contentDescription=line.text
                    onClick("定位本句"){ onTap(null); true }
                    onLongClick("本句操作"){ onHold();true }
                }.pointerInput(layout) {
                    detectTapGestures(onLongPress={ onHold() },onTap={ pt ->
                        onTap(layout.runs.find { pt.x in it.x..it.x+it.width && pt.y in it.y..it.y+layout.row }?.word)
                    })
                }) {
                val ranges=if(active) sungRanges(line,time.longValue-d.lyricOffset,
                    line.end ?: (duration-d.lyricOffset).takeIf { it>0 } ?: ((line.start ?: 0)+5000)) else emptyList()
                drawIntoCanvas { canvas ->
                    val native=canvas.nativeCanvas
                    val pen=layout.base
                    val ruby=layout.note
                    pen.isFakeBoldText=active
                    fun drawSpan(span: ScoreSpan,x: Float,y: Float,width: Float,paint: Paint,unsung: Color) {
                        val fill=if(active)span.fill(ranges) else 0f
                        paint.color=if(fill==1f)colors.accent.toArgb() else unsung.toArgb()
                        native.drawText(span.text,x,y,paint)
                        if(fill>0f && fill<1f) {
                            native.save()
                            native.clipRect(0f,0f,x+width*fill,layout.height)
                            paint.color=colors.accent.toArgb()
                            native.drawText(span.text,x,y,paint)
                            native.restore()
                        }
                    }
                    for(g in layout.runs) {
                        val baseline=g.y+layout.top+pen.textSize
                        if(selected==g.word) native.drawRoundRect(g.x,g.y,g.x+g.width,g.y+layout.row,10f,10f,
                            pen.apply { color=colors.wash.toArgb() })
                        drawSpan(g.span,g.origin,baseline,g.baseWidth,pen,body)
                    }
                    for(mark in layout.marks) {
                        ruby.letterSpacing=mark.tracking
                        ruby.textScaleX=mark.scale
                        drawSpan(mark.span,mark.x,mark.baseline,mark.width,ruby,note)
                    }
                }
            }
            for(noteLine in layout.loose) Hint(noteLine,color=note)
        }
    }
}

@Composable fun Score(s: Studio,p: Playback,d: Display,time: LongState,motion: Boolean,compact: Boolean) {
    val list=rememberLazyListState()
    val detached by s.player.detached.collectAsState()
    val dragging by list.interactionSource.collectIsDraggedAsState()
    val manual by s.player.manualLine.collectAsState()
    val font by produceState<Typeface?>(null,d.lyricFont) { value=s.app.settings.font(d.lyricFont) }
    val current by remember(p.lines,d.lyricOffset,manual) {
        derivedStateOf { if(p.lines.first().start==null) manual else activeLine(p.lines,time.longValue-d.lyricOffset) }
    }
    LaunchedEffect(dragging,list.isScrollInProgress,detached) {
        if(dragging && !detached) s.player.browse()
        else if(detached && !list.isScrollInProgress) s.player.browse()
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val center=d.followMode=="center"
        val margin=if(center) maxHeight/2 else if(compact) 12.dp else 8.dp
        val h=constraints.maxHeight
        LaunchedEffect(current,detached,dragging,center,d.follow,h,p.generation,d.size,d.romaji,d.ruby,s.panel) {
            if(detached || dragging || !d.follow || current<0 || s.panel!=null) return@LaunchedEffect
            val index=current.coerceAtMost(p.lines.lastIndex)
            val visible=list.layoutInfo.visibleItemsInfo.find { it.index==index }
            if(visible==null) list.scrollToItem(index)
            val info=list.layoutInfo.visibleItemsInfo.find { it.index==index } ?: return@LaunchedEffect
            val room=(h-info.size-list.layoutInfo.beforeContentPadding*2).coerceAtLeast(0)
            val target=when {
                center->-min(h,info.size)/2
                compact->room/2
                else->min(h/3,room)
            }
            if(motion) list.animateScrollBy((info.offset-target).toFloat(),spring(stiffness=95f))
            else list.scrollBy((info.offset-target).toFloat())
        }
        LazyColumn(Modifier.fillMaxSize().fadingEdges(list,ink.page,
            top=if(compact) 15.dp else 39.dp,bottom=if(compact) 18.dp else 64.dp),
            state=list,contentPadding=PaddingValues(vertical=margin,horizontal=10.dp)) {
            itemsIndexed(p.lines) { i,raw ->
                val line=remember(raw,d.cantonese) { raw.visible(d) }
                val on=current==i
                fun hold() { s.line=i;s.open(Panel.LineMenu) }
                val tint by animateColorAsState(if(on) ink.page.mix(ink.accent,.085f) else ink.page,tween(300))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(tint)
                    .combinedClickable(onClick={ s.point(i) },onLongClick=::hold).padding(vertical=if(compact)5.dp else 16.dp)) {
                    if(on) Wave(motion && p.playing,Modifier.align(Alignment.CenterStart).padding(start=8.dp))
                    Column(Modifier.fillMaxWidth().padding(horizontal=32.dp),
                        horizontalAlignment=when(d.align) { "left"->Alignment.Start;"right"->Alignment.End;else->Alignment.CenterHorizontally }) {
                        val tags=line.segments.notes.orEmpty()
                        @Composable fun Notes() {
                            if(tags.isEmpty()) return
                            if(d.compactNotes) {
                                DisposableEffect(i) { onDispose { if(s.noteTip==i)s.noteTip=null } }
                                Glyph(Icons.AutoMirrored.Rounded.StickyNote2,"查看笔记",Modifier.size(32.dp),ink.accent,19) { s.noteTip=i }
                                DropdownMenu(s.noteTip==i,{s.noteTip=null}) {
                                    tags.forEach { DropdownMenuItem({Text(it)},{ s.noteTip=null;s.edit(i,2) }) }
                                }
                            } else FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                tags.forEach { Text(it,Modifier.padding(vertical=3.dp).clip(RoundedCornerShape(9.dp))
                                    .background(ink.wash).clickable { s.edit(i,2) }.padding(horizontal=9.dp,vertical=4.dp),
                                    ink.accent,fontSize=13.sp) }
                            }
                        }
                        if(d.notePosition=="above") Notes()
                        if(line.text.isBlank()) Hint("间奏") else ScoreLyricCanvas(line,d,on,time,p.anchor.duration,font,
                            s.word.takeIf { s.panel==Panel.Lookup && s.line==i },{ word ->
                                val token=word?.let { line.displayTokens.getOrNull(it) }
                                if(d.dict && word!=null && token!=null && token.text.isNotBlank() && !s.calibrating) {
                                    s.line=i;s.word=word
                                    s.player.lookup(token.text.take(128),if(token.language=="en") "en" else "ja")
                                    s.open(Panel.Lookup)
                                } else s.point(i)
                            },::hold,compact)
                        if(d.translation && line.translation.isNotEmpty()) Text(
                            (if(line.machineTranslation) "机译 · " else "")+line.translation,
                            Modifier.padding(top=if(compact)2.dp else 5.dp),if(on) ink.text else ink.muted,
                            fontSize=if(compact)14.sp else 15.sp,lineHeight=if(compact)18.sp else 22.sp,
                            textAlign=when(d.align) { "left"->TextAlign.Start;"right"->TextAlign.End;else->TextAlign.Center })
                        if(d.notePosition=="below") Notes()
                    }
                    if(on) Glyph(Icons.Rounded.Edit,"编辑本句",Modifier.align(Alignment.CenterEnd).size(35.dp),ink.accent,17) { s.edit(i) }
                }
            }
        }
        AnimatedVisibility(detached || s.calibrating,Modifier.align(Alignment.BottomCenter).padding(10.dp),
            enter=scaleIn(spring(dampingRatio=.68f))+fadeIn(),exit=fadeOut()+scaleOut()) {
            Button({s.calibrating=false;s.player.followNow();if(!d.follow)s.display { copy(follow=true) }}) {
                Icon(Icons.Rounded.MyLocation,null,Modifier.size(18.dp))
                Text(if(s.calibrating)"  点一句校时 · 取消" else "  回到当前歌词")
            }
        }
    }
}
@Composable private fun Wave(running: Boolean,modifier: Modifier) {
    val t=if(running) rememberInfiniteTransition().animateFloat(0f,6.283f,
        infiniteRepeatable(tween(940,easing=LinearEasing))) else null
    val color=ink.accent
    Canvas(modifier.size(15.dp,25.dp)) {
        repeat(3) { i ->
            val h=size.height*(if(t==null) listOf(.42f,.85f,.59f)[i] else .59f+.3f*sin(t.value+2*i))
            drawRoundRect(color,androidx.compose.ui.geometry.Offset(i*size.width/3,(size.height-h)/2),
                androidx.compose.ui.geometry.Size(size.width/5,h),androidx.compose.ui.geometry.CornerRadius(6f))
        }
    }
}
