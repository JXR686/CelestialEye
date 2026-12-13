package com.celestial.eye

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class RotaryKnobView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0) : View(context, attrs, defStyleAttr) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#33FFFFFF"); style = Paint.Style.STROKE; strokeWidth = 8f }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#6c8cff"); style = Paint.Style.STROKE; strokeWidth = 8f; strokeCap = Paint.Cap.ROUND }
    private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 40f; isFakeBoldText = true }
    private val rectF = RectF()
    private val startAngle = 150f
    private val sweepAngle = 240f

    var progress = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }
    private var maxZoom = 10f
    var onRotaryChangeListener: ((Float) -> Unit)? = null

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padding = 30f
        rectF.set(padding, padding, width - padding, height - padding)
        canvas.drawArc(rectF, startAngle, sweepAngle, false, bgPaint)
        canvas.drawArc(rectF, startAngle, sweepAngle * progress, false, activePaint)
        val centerX = width / 2f
        val centerY = height / 2f
        val radius = (width - 2 * padding) / 2f
        val currentAngle = startAngle + sweepAngle * progress
        val angleRad = Math.toRadians(currentAngle.toDouble())
        val indicatorX = centerX + radius * cos(angleRad).toFloat()
        val indicatorY = centerY + radius * sin(angleRad).toFloat()
        canvas.drawCircle(indicatorX, indicatorY, 20f, indicatorPaint)
        val zoomValue = 1.0f + progress * (maxZoom - 1.0f)
        canvas.drawText(String.format("%.1fx", zoomValue), centerX, centerY + 15f, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val centerX = width / 2f
                val centerY = height / 2f
                val angleRad = atan2(event.y - centerY, event.x - centerX)
                var angleDeg = Math.toDegrees(angleRad.toDouble()).toFloat()
                if (angleDeg < 0) angleDeg += 360f
                var adjustedAngle = angleDeg
                if (adjustedAngle < startAngle) adjustedAngle += 360f
                progress = ((adjustedAngle - startAngle) / sweepAngle).coerceIn(0f, 1f)
                onRotaryChangeListener?.invoke(progress)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
