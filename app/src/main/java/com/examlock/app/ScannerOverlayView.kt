package com.examlock.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator

/** Dimmed background with a rounded scan window, glowing corner brackets and an animated scan line. */
class ScannerOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#B3060A16"); style = Paint.Style.FILL }
    private val frameLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#33FFFFFF"); style = Paint.Style.STROKE; strokeWidth = 1.5f * density }
    private val bracket = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6AA7FF"); style = Paint.Style.STROKE; strokeWidth = 5f * density
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#336AA7FF"); style = Paint.Style.STROKE; strokeWidth = 12f * density
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val scan = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val windowRect = RectF()
    private val dimPath = Path()
    private val corner = Path()
    private val radius = 28f * density
    private val arm = 34f * density
    private var progress = 0f
    private var ok = false

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2000
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener { progress = it.animatedValue as Float; invalidate() }
    }

    /** Size and position of the scan window (also used by the screen to place its texts). */
    fun windowBounds(): RectF = RectF(windowRect)

    fun setSuccess(value: Boolean) {
        ok = value
        val c = if (value) Color.parseColor("#3DDC97") else Color.parseColor("#6AA7FF")
        bracket.color = c
        glow.color = (c and 0x00FFFFFF) or 0x33000000
        invalidate()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); animator.start() }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val side = minOf(w * 0.72f, h * 0.5f)
        val left = (w - side) / 2f
        val top = h * 0.5f - side / 2f - 24f * density
        windowRect.set(left, top, left + side, top + side)
        dimPath.reset()
        dimPath.fillType = Path.FillType.EVEN_ODD
        dimPath.addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
        dimPath.addRoundRect(windowRect, radius, radius, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(dimPath, dim)
        canvas.drawRoundRect(windowRect, radius, radius, frameLine)

        // scan line
        val inset = 14f * density
        val y = windowRect.top + inset + (windowRect.height() - inset * 2) * progress
        val c = if (ok) Color.parseColor("#3DDC97") else Color.parseColor("#8B7CFF")
        scan.shader = LinearGradient(
            windowRect.left, y, windowRect.right, y,
            intArrayOf(Color.TRANSPARENT, c, Color.parseColor("#6AA7FF"), c, Color.TRANSPARENT),
            floatArrayOf(0f, 0.2f, 0.5f, 0.8f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(windowRect.left + inset, y - 1.5f * density, windowRect.right - inset, y + 1.5f * density, 3f * density, 3f * density, scan)

        // corner brackets (glow first, then crisp line)
        drawCorners(canvas, glow)
        drawCorners(canvas, bracket)
    }

    private fun drawCorners(canvas: Canvas, p: Paint) {
        val r = windowRect
        val rr = radius
        corner.reset()
        // top-left
        corner.moveTo(r.left, r.top + arm); corner.lineTo(r.left, r.top + rr)
        corner.quadTo(r.left, r.top, r.left + rr, r.top); corner.lineTo(r.left + arm, r.top)
        // top-right
        corner.moveTo(r.right - arm, r.top); corner.lineTo(r.right - rr, r.top)
        corner.quadTo(r.right, r.top, r.right, r.top + rr); corner.lineTo(r.right, r.top + arm)
        // bottom-right
        corner.moveTo(r.right, r.bottom - arm); corner.lineTo(r.right, r.bottom - rr)
        corner.quadTo(r.right, r.bottom, r.right - rr, r.bottom); corner.lineTo(r.right - arm, r.bottom)
        // bottom-left
        corner.moveTo(r.left + arm, r.bottom); corner.lineTo(r.left + rr, r.bottom)
        corner.quadTo(r.left, r.bottom, r.left, r.bottom - rr); corner.lineTo(r.left, r.bottom - arm)
        canvas.drawPath(corner, p)
    }
}
