package org.microg.locationtest

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.widget.FrameLayout

/** Keeps its content at 3:4, the shape of the saved photo, and draws rule-of-thirds lines over it. */
class ViewfinderLayout(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    private val linePaint = Paint().apply {
        color = Color.parseColor("#99FFFFFF")
        strokeWidth = resources.displayMetrics.density / 2
    }

    var showGrid = true
        set(value) {
            field = value
            invalidate()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = minOf(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec) * 3 / 4)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(width * 4 / 3, MeasureSpec.EXACTLY)
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!showGrid) return
        for (i in 1..2) {
            val x = width * i / 3f
            val y = height * i / 3f
            canvas.drawLine(x, 0f, x, height.toFloat(), linePaint)
            canvas.drawLine(0f, y, width.toFloat(), y, linePaint)
        }
    }
}
