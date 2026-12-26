package com.shiftandchangemedia.soundmi.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

class AudioVisualizerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val barCount = 16
    private val heights = FloatArray(barCount) { 0.18f }
    private val rect = RectF()
    private val paintCyan = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
    }
    private val paintAmber = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
    }

    private var phase = 0f
    private var playing = false

    private val ticker = object : Runnable {
        override fun run() {
            if (playing) {
                phase += 0.22f
                for (i in 0 until barCount) {
                    val wave1 = abs(sin(phase + i * 0.55f))
                    val wave2 = abs(sin(phase * 1.45f - i * 0.37f))
                    val target = (0.16f + 0.84f * (wave1 * 0.6f + wave2 * 0.4f)).coerceIn(0.14f, 1f)
                    heights[i] = heights[i] * 0.45f + target * 0.55f
                }
                invalidate()
                postDelayed(this, 65L)
            } else {
                var needsMore = false
                for (i in 0 until barCount) {
                    heights[i] = heights[i] * 0.78f + 0.12f * 0.22f
                    if (heights[i] > 0.14f) needsMore = true
                }
                invalidate()
                if (needsMore) postDelayed(this, 65L)
            }
        }
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        removeCallbacks(ticker)
        post(ticker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val gap = w * 0.018f
        val barW = (w - gap * (barCount - 1)) / barCount
        val radius = barW * 0.45f

        for (i in 0 until barCount) {
            val left = i * (barW + gap)
            val barH = (h * heights[i]).coerceAtLeast(barW)
            rect.set(left, h - barH, left + barW, h)
            val paint = if (i % 5 == 4) paintAmber else paintCyan
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
    }
}
