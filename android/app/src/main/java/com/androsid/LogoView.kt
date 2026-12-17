package com.androsid

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

class LogoView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    companion object {
        private const val SIZE = 1024f
        private const val RADIUS = 116f
        private const val MID = 512f
        private val CENTERS = listOf(120f, MID, 904f)
    }

    private val head = context.getDrawable(R.drawable.android_head)!!
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var color: Int
        get() = paint.color
        set(value) {
            paint.color = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val w = width - paddingLeft - paddingRight
        val h = height - paddingTop - paddingBottom
        val size = min(w, h)
        val left = paddingLeft + (w - size) / 2
        val top = paddingTop + (h - size) / 2

        canvas.save()
        canvas.translate(left.toFloat(), top.toFloat())
        canvas.scale(size / SIZE, size / SIZE)
        for (cy in CENTERS) for (cx in CENTERS) {
            if (cx == MID && cy == MID) continue
            canvas.drawCircle(cx, cy, RADIUS, paint)
        }
        canvas.restore()

        head.setBounds(left, top, left + size, top + size)
        head.draw(canvas)
    }
}
