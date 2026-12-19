package ly.anoma.hex.handwriting

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.roundToInt

/**
 * Renders strokes into the white-paper/black-ink grayscale image the Handwritten model expects: the pad's
 * long side scaled to 360 px (the training/demo pipeline's size). Stroke width is 5% of the character's own
 * longest side (the demo's 18 px on a 360 px canvas), not of the whole pad, so a character written small or
 * beside others is not flattened into thick blobs once the preprocessing crops and scales it to 56 px.
 * The C preprocessing then crops the ink, scales the long side to 56 and centres it in 64x64.
 */
internal object InkRaster {
    private const val TARGET = 720
    private const val STROKE_SHARE = 0.06f
    private const val MIN_STROKE_PX = 1.2f

    internal data class Gray(val pixels: ByteArray, val width: Int, val height: Int)

    fun render(strokes: List<InkStroke>, viewWidth: Int, viewHeight: Int): Gray {
        val w = viewWidth.coerceAtLeast(1)
        val h = viewHeight.coerceAtLeast(1)
        val scale = TARGET.toFloat() / maxOf(w, h)
        val dstW = (w * scale).roundToInt().coerceAtLeast(1)
        val dstH = (h * scale).roundToInt().coerceAtLeast(1)
        val ink = if (strokes.isEmpty()) InkBounds(0f, 0f, 0f, 0f) else InkBounds.unionOf(strokes)
        val inkExtent = maxOf(ink.width, ink.height).coerceAtLeast(1f)
        val strokeWidth = maxOf(MIN_STROKE_PX / scale, inkExtent * STROKE_SHARE)
        val bitmap = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.scale(scale, scale)
        val pen = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            isAntiAlias = true
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.strokeWidth = strokeWidth
        }
        val dot = Paint(pen).apply { style = Paint.Style.FILL }
        for (stroke in strokes) {
            val points = stroke.points
            if (points.isEmpty()) continue
            if (points.size == 1) {
                canvas.drawCircle(points[0].x, points[0].y, strokeWidth / 2f, dot)
                continue
            }
            // Smooth centreline (quadratic midpoint curves), matching the drawn ink and the model's training data.
            val path = Path()
            path.moveTo(points[0].x, points[0].y)
            if (points.size == 2) path.lineTo(points[1].x, points[1].y)
            else for (i in 1 until points.size - 1) {
                val p = points[i]
                val next = points[i + 1]
                path.quadTo(p.x, p.y, (p.x + next.x) / 2f, (p.y + next.y) / 2f)
            }
            if (points.size > 2) path.lineTo(points.last().x, points.last().y)
            canvas.drawPath(path, pen)
        }
        val argb = IntArray(dstW * dstH)
        bitmap.getPixels(argb, 0, dstW, 0, 0, dstW, dstH)
        bitmap.recycle()
        val gray = ByteArray(argb.size)
        for (i in argb.indices) {
            val c = argb[i]
            val r = (c shr 16) and 0xff
            val g = (c shr 8) and 0xff
            val b = c and 0xff
            gray[i] = ((299 * r + 587 * g + 114 * b) / 1000).toByte()
        }
        return Gray(gray, dstW, dstH)
    }
}
