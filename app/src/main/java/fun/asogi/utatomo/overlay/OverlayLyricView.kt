package `fun`.asogi.utatomo.overlay

import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.data.AndroidPainter
import `fun`.asogi.utatomo.data.storage.OverlayStyle
import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.ceil

// 每次换句、字号或宽度改变才重排。阴影先在静态位图栅格化，逐帧只裁切重绘高亮。
class OverlayLyricView(context: Context): View(context) {
    private data class Run(val text: String,val x: Float,val top: Float,val pen: Paint,val start: Int=-1,val stop: Int=-1)
    private val ink=mutableListOf<Run>()
    private var line: Line?=null
    private var style=OverlayStyle()
    private var position=0L
    private var until=0L
    private var layoutWidth=-1
    private var heightPx=1
    private var shadow: Bitmap?=null
    private var highlight=0
    private val paper=Paint()
    private val dp=resources.displayMetrics.density
    var selectedLine=-1
        private set

    fun show(lines: List<Line>,ms: Long,duration: Long,options: OverlayStyle,manualIndex: Int=0) {
        position=ms
        var i=if (lines.firstOrNull()?.start==null) manualIndex.coerceIn(0,lines.lastIndex.coerceAtLeast(0)) else activeLine(lines,ms)
        while (i>=0 && lines.getOrNull(i)?.text.isNullOrBlank()) i--
        val next=lines.getOrNull(i)
        selectedLine=i
        until=next?.end ?: duration.takeIf { it>0 } ?: ((next?.start ?: 0)+5000)
        if (line!==next || style!=options) {
            line=next; style=options; layoutWidth=-1
            contentDescription=next?.text
            requestLayout()
        }
        invalidate()
    }
    override fun onMeasure(w: Int,h: Int) {
        val width=MeasureSpec.getSize(w).coerceAtLeast(1)
        if (layoutWidth!=width) arrange(width)
        setMeasuredDimension(width,resolveSize(heightPx,h))
    }
    private fun arrange(width: Int) {
        ink.clear()
        layoutWidth=width
        shadow=null
        val px=style.size*dp
        val pad=8*dp
        val area=(width-2*pad).coerceAtLeast(1f)
        paper.color=Color.parseColor(style.paper)
        paper.alpha=style.opacity*255/100
        highlight=Color.parseColor(style.highlight)
        fun paint(scale: Float,color: String)=AndroidPainter.pen(px*scale).apply { this.color=Color.parseColor(color) }
        val base=paint(1f,style.ink)
        val note=paint(.52f,style.note)
        val trans=paint(.6f,style.trans)
        val current=line ?: run { heightPx=(px+2*pad).toInt(); return }
        var top=pad
        fun align(w: Float)=pad+when(style.align) { "left" -> 0f; "right" -> area-w; else -> (area-w)/2 }
        fun row(cells: List<Ruby>,read: Boolean,original: Boolean,other: Paint?=null) {
            val p=other ?: base
            val rise=if (read && cells.any { it.reading.isNotBlank() }) note.fontSpacing else 0f
            val step=rise+if (original) p.fontSpacing else 0f
            if (step==0f) return
            var x=0f
            var cp=0
            var first=ink.size
            fun flush() {
                val offset=align((x-dp).coerceAtLeast(0f))
                for (i in first until ink.size) ink[i]=ink[i].copy(x=ink[i].x+offset)
                first=ink.size; top+=step; x=0f
            }
            for (cell in cells) {
                val text=cell.text
                val reading=if (read) cell.reading else ""
                val a=if (original) p.measureText(text) else 0f
                val b=note.measureText(reading)
                val w=maxOf(a,b).coerceAtMost(area)
                if (x>0 && x+w>area) flush()
                // 超宽单词在自己的格内横向压缩；分段标记不消耗音轨字符。
                fun fit(paint: Paint,raw: Float)=if (raw<=w) paint else Paint(paint).apply { textScaleX=w/raw }
                val stop=cp+if (other==null && current.breaks.isNotEmpty()) text.replace("/","").sizeCp else text.sizeCp
                if (reading.isNotBlank()) ink+=Run(reading,x+(w-minOf(w,b))/2,top,fit(note,b),cp,stop)
                if (original) ink+=Run(text,x+(w-minOf(a,w))/2,top+rise,fit(p,a),if(other==null) cp else -1,stop)
                if (w>0) x+=w+dp
                cp=stop
            }
            if (first<ink.size) flush()
        }
        fun plain(text: String,p: Paint) {
            if (text.isBlank()) return
            val chunks=mutableListOf<Ruby>()
            var part=""
            for (g in text.glyphs()) {
                if (part.isNotEmpty() && p.measureText(part+g)>area) { chunks+=Ruby(part,""); part="" }
                part+=g
            }
            chunks+=Ruby(part,"")
            row(chunks,false,true,p)
        }
        if (style.roman && style.reading) {
            val roman=lyricCells(current,true)
            row(roman.cells,true,false); plain(roman.unaligned,note)
        }
        if (style.original || style.reading || style.roman) {
            val cells=lyricCells(current,style.roman && !style.reading)
            row(cells.cells,style.reading || style.roman,style.original)
            if (style.reading || style.roman) plain(cells.unaligned,note)
        }
        if (style.translation) plain((if (current.machineTranslation) "机译 · " else "")+current.translation,trans)
        heightPx=ceil(top+pad).toInt().coerceAtLeast(1)
        if (style.shadow && ink.isNotEmpty()) {
            val height=heightPx.coerceAtMost(resources.displayMetrics.heightPixels.coerceAtLeast(1))
            if (width.toLong()*height<=5_000_000L) {
                val image=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                val canvas=Canvas(image)
                for (r in ink) {
                    val p=Paint(r.pen).apply { color=Color.BLACK; setShadowLayer(4*dp,0f,dp,Color.BLACK) }
                    canvas.drawText(r.text,r.x,AndroidPainter.baseline(p,r.top),p)
                }
                shadow=image
            }
        }
    }
    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(0f,0f,width.toFloat(),height.toFloat(),10*dp,10*dp,paper)
        val current=line ?: return
        shadow?.let { canvas.drawBitmap(it,0f,0f,null) }
        val ranges=sungRanges(current,position,until)
        for (r in ink) {
            val p=r.pen
            val y=AndroidPainter.baseline(p,r.top)
            val color=p.color
            if (style.stroke) {
                p.style=Paint.Style.STROKE; p.strokeWidth=dp*1.6f; p.color=Color.BLACK
                canvas.drawText(r.text,r.x,y,p)
                p.style=Paint.Style.FILL; p.color=color
            }
            canvas.drawText(r.text,r.x,y,p)
            if (r.start<0) continue
            val part=fillPercent(ranges,r.start,r.stop).toFloat()/100
            if (part<=0) continue
            canvas.save()
            canvas.clipRect(r.x,r.top,r.x+p.measureText(r.text)*part,r.top+p.fontSpacing)
            p.color=highlight
            canvas.drawText(r.text,r.x,y,p)
            p.color=color
            canvas.restore()
        }
    }
}
