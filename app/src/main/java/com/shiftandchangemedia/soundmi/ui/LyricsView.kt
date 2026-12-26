package com.shiftandchangemedia.soundmi.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import com.shiftandchangemedia.soundmi.lyrics.LyricsDocument
import kotlin.math.abs

class LyricsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var document: LyricsDocument? = null
    private var statusMessage: String = "Play a song to view live lyrics"
    private var activeIndex: Int = -1
    private var theaterMode: Boolean = false

    private var currentScrollY: Float = 0f
    private var targetScrollY: Float = 0f
    private var userDragging = false
    private var lastTouchY = 0f
    private var touchDownY = 0f
    private var touchMoved = false
    private var manualScrollHoldUntil = 0L

    var onLineSeekRequested: ((Long) -> Unit)? = null

    private data class LaidOutLine(
        val index: Int,
        val timeMs: Long,
        val layout: StaticLayout,
        val topY: Float,
        val height: Float
    )

    private val laidOutLines = mutableListOf<LaidOutLine>()
    private var totalContentHeight = 0f
    private var lastLayoutWidth = -1

    private val activePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val inactivePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8D9EB8")
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }

    private val statusPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textAlign = Paint.Align.CENTER
    }

    private val accentBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
    }

    private val accentRect = RectF()
    private val fadePaintTop = Paint()
    private val fadePaintBottom = Paint()

    init {
        isClickable = true
        applyModeTypography()
    }

    fun setTheaterMode(enabled: Boolean) {
        if (theaterMode == enabled) return
        theaterMode = enabled
        applyModeTypography()
        rebuildLayouts()
        recenterOnActive(immediate = true)
        invalidate()
    }

    fun setLyrics(doc: LyricsDocument?) {
        document = doc
        activeIndex = if (doc != null && doc.isSynced) 0 else -1
        currentScrollY = 0f
        targetScrollY = 0f
        rebuildLayouts()
        recenterOnActive(immediate = true)
        invalidate()
    }

    fun setStatusMessage(msg: String) {
        document = null
        statusMessage = msg
        activeIndex = -1
        laidOutLines.clear()
        invalidate()
    }

    fun updatePlaybackPosition(positionMs: Long) {
        val doc = document ?: return
        if (!doc.isSynced || doc.lines.isEmpty()) return
        val nextActive = doc.findActiveLineIndex(positionMs)
        if (nextActive != activeIndex) {
            activeIndex = nextActive
            rebuildLayouts()
            if (System.currentTimeMillis() > manualScrollHoldUntil) {
                recenterOnActive(immediate = false)
            }
            invalidate()
        }
    }

    fun scrollPlainBy(deltaPx: Float) {
        val maxScroll = (totalContentHeight - height * 0.65f).coerceAtLeast(0f)
        targetScrollY = (targetScrollY + deltaPx).coerceIn(0f, maxScroll)
        manualScrollHoldUntil = System.currentTimeMillis() + 4500L
        invalidate()
    }

    private fun applyModeTypography() {
        val activeSp = if (theaterMode) 25f else 17.5f
        val inactiveSp = if (theaterMode) 18.5f else 13.5f
        activePaint.textSize = sp(activeSp)
        activePaint.setShadowLayer(if (theaterMode) 14f else 10f, 0f, 0f, Color.parseColor("#6638BDF8"))
        inactivePaint.textSize = sp(inactiveSp)
        statusPaint.textSize = sp(if (theaterMode) 17f else 14f)
    }

    private fun rebuildLayouts() {
        laidOutLines.clear()
        totalContentHeight = 0f
        val doc = document ?: return
        val w = width
        if (w <= 0) return
        lastLayoutWidth = w

        val horizPad = dp(if (theaterMode) 28f else 18f).toInt()
        val availW = (w - horizPad * 2).coerceAtLeast(100)
        val alignment = if (theaterMode) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_CENTER
        val lineGap = dp(if (theaterMode) 22f else 14f)

        var y = 0f
        for (i in doc.lines.indices) {
            val line = doc.lines[i]
            val isAct = doc.isSynced && i == activeIndex
            val paint = if (isAct) activePaint else inactivePaint
            val text = line.text.ifBlank { "♪" }
            val layout = buildStaticLayout(text, paint, availW, alignment)
            val h = layout.height.toFloat()
            laidOutLines.add(LaidOutLine(i, line.timeMs, layout, y, h))
            y += h + lineGap
        }
        totalContentHeight = y
    }

    private fun recenterOnActive(immediate: Boolean) {
        val doc = document ?: return
        if (!doc.isSynced || activeIndex !in laidOutLines.indices) return
        val entry = laidOutLines[activeIndex]
        val anchorRatio = if (theaterMode) 0.42f else 0.46f
        val desired = (entry.topY + entry.height * 0.5f) - (height * anchorRatio)
        targetScrollY = desired.coerceAtLeast(-height * 0.25f)
        if (immediate) {
            currentScrollY = targetScrollY
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != lastLayoutWidth) {
            rebuildLayouts()
            recenterOnActive(immediate = true)
        }
        val fadeH = dp(24f)
        val bgFade = Color.parseColor(if (theaterMode) "#080D16" else "#121C2B")
        fadePaintTop.shader = LinearGradient(0f, 0f, 0f, fadeH, bgFade, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        fadePaintBottom.shader = LinearGradient(0f, h - fadeH, 0f, h.toFloat(), Color.TRANSPARENT, bgFade, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val doc = document
        if (doc == null || laidOutLines.isEmpty()) {
            val cx = width * 0.5f
            val cy = height * 0.5f - (statusPaint.descent() + statusPaint.ascent()) * 0.5f
            canvas.drawText(statusMessage, cx, cy, statusPaint)
            return
        }

        // Smooth interpolation toward targetScrollY
        if (!userDragging) {
            val diff = targetScrollY - currentScrollY
            if (abs(diff) > 0.6f) {
                currentScrollY += diff * 0.16f
                postInvalidateOnAnimation()
            } else {
                currentScrollY = targetScrollY
            }
        }

        val horizPad = dp(if (theaterMode) 28f else 18f)
        val topPadding = if (!doc.isSynced) dp(18f) else 0f

        canvas.save()
        canvas.translate(0f, topPadding - currentScrollY)

        for (entry in laidOutLines) {
            val screenTop = entry.topY + topPadding - currentScrollY
            if (screenTop + entry.height < -40f || screenTop > height + 40f) continue

            val isAct = doc.isSynced && entry.index == activeIndex
            val distance = if (doc.isSynced && activeIndex >= 0) abs(entry.index - activeIndex) else 0
            val alpha = when {
                !doc.isSynced -> 225
                isAct -> 255
                distance == 1 -> 175
                distance == 2 -> 125
                else -> 80
            }

            if (isAct && theaterMode) {
                val barW = dp(4f)
                val barLeft = horizPad - dp(14f)
                accentRect.set(barLeft, entry.topY + dp(2f), barLeft + barW, entry.topY + entry.height - dp(2f))
                accentBarPaint.alpha = 255
                canvas.drawRoundRect(accentRect, barW, barW, accentBarPaint)
            }

            entry.layout.paint.alpha = alpha
            canvas.save()
            canvas.translate(horizPad, entry.topY)
            entry.layout.draw(canvas)
            canvas.restore()
        }

        canvas.restore()

        // Soft top & bottom fade edges
        val fadeH = dp(24f)
        canvas.drawRect(0f, 0f, width.toFloat(), fadeH, fadePaintTop)
        canvas.drawRect(0f, height - fadeH, width.toFloat(), height.toFloat(), fadePaintBottom)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val doc = document ?: return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                userDragging = true
                touchMoved = false
                touchDownY = event.y
                lastTouchY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = lastTouchY - event.y
                if (abs(event.y - touchDownY) > dp(8f)) touchMoved = true
                lastTouchY = event.y
                val minY = if (doc.isSynced) -height * 0.35f else 0f
                val maxY = (totalContentHeight - height * 0.4f).coerceAtLeast(0f)
                currentScrollY = (currentScrollY + dy).coerceIn(minY, maxY)
                targetScrollY = currentScrollY
                manualScrollHoldUntil = System.currentTimeMillis() + 3500L
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                userDragging = false
                if (!touchMoved && doc.isSynced && event.actionMasked == MotionEvent.ACTION_UP) {
                    // Tap synced lyric line to seek directly to it
                    val contentY = event.y + currentScrollY
                    val hit = laidOutLines.firstOrNull {
                        contentY >= it.topY - dp(6f) && contentY <= it.topY + it.height + dp(6f)
                    }
                    if (hit != null && hit.timeMs >= 0L) {
                        manualScrollHoldUntil = 0L
                        onLineSeekRequested?.invoke(hit.timeMs)
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        return when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                scrollPlainBy(dp(56f))
                true
            }
            android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                scrollPlainBy(-dp(56f))
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    @Suppress("DEPRECATION")
    private fun buildStaticLayout(
        text: String,
        paint: TextPaint,
        width: Int,
        align: Layout.Alignment
    ): StaticLayout {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(align)
                .setLineSpacing(0f, 1.15f)
                .setIncludePad(false)
                .build()
        } else {
            StaticLayout(text, paint, width, align, 1.15f, 0f, false)
        }
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
}
