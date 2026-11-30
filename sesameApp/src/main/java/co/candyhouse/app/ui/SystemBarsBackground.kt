package co.candyhouse.app.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** Fills the area around the page: the page's top color, and its bottom color under the bottom inset. */
class SystemBarsBackground : Drawable() {
    private val paint = Paint()
    private var top = Color.WHITE
    private var bottom = Color.WHITE
    private var bottomHeight = 0

    fun setColors(top: Int, bottom: Int) {
        this.top = top
        this.bottom = bottom
        invalidateSelf()
    }

    fun setBottomHeight(height: Int) {
        bottomHeight = height
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(top)
        paint.color = bottom
        canvas.drawRect(bounds.left.toFloat(), (bounds.bottom - bottomHeight).toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), paint)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
