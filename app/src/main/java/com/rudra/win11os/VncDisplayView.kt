package com.rudra.win11os

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

class VncDisplayView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {
    private var frame: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dstRect = RectF()
    var onPointer: ((Int, Int, Int) -> Unit)? = null
    var rightClickMode = false

    fun updateFrame(bmp: Bitmap) {
        frame = bmp
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val bmp = frame ?: return
        val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val left = (width - dw) / 2f
        val top = (height - dh) / 2f
        dstRect.set(left, top, left + dw, top + dh)
        canvas.drawBitmap(bmp, null, dstRect, paint)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val bmp = frame ?: return true
        if (dstRect.width() <= 0f || dstRect.height() <= 0f) return true
        val vx = ((ev.x - dstRect.left) / dstRect.width() * bmp.width).toInt()
        val vy = ((ev.y - dstRect.top) / dstRect.height() * bmp.height).toInt()
        val btn = if (rightClickMode) 4 else 1
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> onPointer?.invoke(vx, vy, btn)
            MotionEvent.ACTION_MOVE -> onPointer?.invoke(vx, vy, btn)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onPointer?.invoke(vx, vy, 0)
        }
        return true
    }
}
