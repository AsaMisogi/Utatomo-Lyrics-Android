package `fun`.asogi.utatomo.data

import `fun`.asogi.utatomo.core.export.*
import android.graphics.*
import java.io.ByteArrayOutputStream

class AndroidPainter : PagePainter {
    companion object {
        // 导出和悬浮窗统一用同一画笔测量文字，top 表示行框顶端而不是基线。
        fun pen(px: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize=px }
        fun baseline(paint: Paint,top: Float) = top-paint.ascent()
    }
    private val paints = Ink.entries.associateWith { ink ->
        pen(ink.px.toFloat()).apply {
            color = ink.rgb or Color.BLACK
            isFakeBoldText = ink == Ink.TITLE
        }
    }
    override fun width(text: String, ink: Ink) = paints.getValue(ink).measureText(text)
    override fun png(width: Int, height: Int, runs: List<Run>): ByteArray {
        val bitmap = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(0xfffaf8f4.toInt())
            for (run in runs) {
                val paint = paints.getValue(run.ink)
                canvas.drawText(run.text,54f,baseline(paint,run.top.toFloat()),paint)
            }
            val output = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG,100,output)) { "无法生成 PNG 图片" }
            return output.toByteArray()
        } finally { bitmap.recycle() }
    }
}
