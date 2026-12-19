package ly.anoma.hex.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import ly.anoma.hex.R

/** 苹果风的半透明玻璃材质：上亮下暗的纵向渐变，加上上强下弱的边缘高光。 */
internal class GlassDrawable(
    private val corner: Float,
    private val top: Int,
    private val bottom: Int,
    private val rimTop: Int,
    private val rimBottom: Int,
    private val stroke: Float,
) : Drawable() {
    private val bounds = RectF()
    private val rimRect = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
    }

    override fun onBoundsChange(bounds: Rect) {
        this.bounds.set(bounds)
        val inset = stroke / 2f
        rimRect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
        fill.shader = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        rim.shader = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(), rimTop, rimBottom, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val radius = corner.coerceAtMost(minOf(bounds.width(), bounds.height()) / 2f)
        canvas.drawRoundRect(bounds, radius, radius, fill)
        if (stroke > 0f && rimRect.width() > 0f) canvas.drawRoundRect(rimRect, radius, radius, rim)
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha; rim.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter; rim.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal enum class GlassTone(val top: Int, val bottom: Int) {
    Key(R.color.glass_key_top, R.color.glass_key_bottom),
    KeyPressed(R.color.glass_key_press_top, R.color.glass_key_press_bottom),
    Modifier(R.color.glass_modifier_top, R.color.glass_modifier_bottom),
    ModifierPressed(R.color.glass_modifier_press_top, R.color.glass_modifier_press_bottom),
    Sheet(R.color.glass_sheet_top, R.color.glass_sheet_bottom),
    Pad(R.color.glass_pad_top, R.color.glass_pad_bottom),
}

internal fun glassDrawable(context: Context, tone: GlassTone, corner: Float): GlassDrawable =
    GlassDrawable(corner, context.getColor(tone.top), context.getColor(tone.bottom),
        context.getColor(R.color.glass_rim_top), context.getColor(R.color.glass_rim_bottom),
        context.resources.displayMetrics.density)
