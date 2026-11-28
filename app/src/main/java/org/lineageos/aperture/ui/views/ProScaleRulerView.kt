/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import org.lineageos.aperture.R
import org.lineageos.aperture.ext.px
import kotlin.math.abs
import kotlin.math.roundToInt

class ProScaleRulerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    data class Step(
        val valueLabel: String,
        val majorLabel: String? = null,
    )

    private val accentColor = ContextCompat.getColor(context, R.color.yellow)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val stepSpacingPx = 15.px.toFloat()

    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }

    private val minorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 255, 255, 255)
        textSize = 10f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 2.2f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }

    private val pointerPath = Path()

    private var steps: List<Step> = emptyList()
    private var currentPos = 0f
    private var selectedIndex = 0

    private var downX = 0f
    private var lastX = 0f
    private var dragging = false

    var onStepSelectedByUser: ((index: Int) -> Unit)? = null

    fun setSteps(newSteps: List<Step>, initialIndex: Int) {
        steps = newSteps
        val clamped = if (newSteps.isEmpty()) 0 else initialIndex.coerceIn(0, newSteps.lastIndex)
        selectedIndex = clamped
        currentPos = clamped.toFloat()
        invalidate()
    }

    fun setSelectedIndex(index: Int) {
        if (steps.isEmpty() || dragging) {
            return
        }
        val clamped = index.coerceIn(0, steps.lastIndex)
        if (selectedIndex != clamped || abs(currentPos - clamped) > 0.01f) {
            selectedIndex = clamped
            currentPos = clamped.toFloat()
            invalidate()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (steps.size <= 1) {
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                lastX = event.x
                dragging = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                lastX = event.x
                if (!dragging && abs(event.x - downX) > touchSlop) {
                    dragging = true
                }
                if (dragging) {
                    val maxIndex = steps.lastIndex.toFloat()
                    currentPos = (currentPos - dx / stepSpacingPx).coerceIn(0f, maxIndex)
                    val nearest = currentPos.roundToInt().coerceIn(0, steps.lastIndex)
                    if (nearest != selectedIndex) {
                        selectedIndex = nearest
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onStepSelectedByUser?.invoke(nearest)
                    }
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!dragging) {
                    val cx = width / 2f
                    val tappedPos = currentPos + (event.x - cx) / stepSpacingPx
                    val nearest = tappedPos.roundToInt().coerceIn(0, steps.lastIndex)
                    selectedIndex = nearest
                    currentPos = nearest.toFloat()
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onStepSelectedByUser?.invoke(nearest)
                } else {
                    currentPos = selectedIndex.toFloat()
                }
                dragging = false
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                currentPos = selectedIndex.toFloat()
                dragging = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0 || steps.isEmpty()) {
            return
        }

        val cx = width / 2f
        val halfW = width / 2f
        val tickTop = 10.px.toFloat()
        val majorLen = 15.px.toFloat()
        val minorLen = 9.px.toFloat()
        val labelY = tickTop + majorLen + 14.px

        for (i in steps.indices) {
            val x = cx + (i - currentPos) * stepSpacingPx
            if (x < -24.px || x > width + 24.px) {
                continue
            }

            val edgeRatio = (abs(x - cx) / halfW).coerceIn(0f, 1f)
            val alpha = if (edgeRatio <= 0.65f) {
                255
            } else {
                (((1f - edgeRatio) / 0.35f).coerceIn(0f, 1f) * 255f).toInt()
            }

            val step = steps[i]
            if (step.majorLabel != null) {
                majorTickPaint.alpha = alpha
                labelPaint.alpha = alpha
                canvas.drawLine(x, tickTop, x, tickTop + majorLen, majorTickPaint)
                canvas.drawText(step.majorLabel, x, labelY, labelPaint)
            } else {
                minorTickPaint.alpha = (alpha * 0.7f).toInt()
                canvas.drawLine(x, tickTop + 3.px, x, tickTop + 3.px + minorLen, minorTickPaint)
            }
        }

        val triHalf = 4.px.toFloat()
        pointerPath.reset()
        pointerPath.moveTo(cx - triHalf, 2.px.toFloat())
        pointerPath.lineTo(cx + triHalf, 2.px.toFloat())
        pointerPath.lineTo(cx, 7.px.toFloat())
        pointerPath.close()
        canvas.drawPath(pointerPath, indicatorPaint)
        canvas.drawLine(cx, tickTop - 1.px, cx, tickTop + majorLen + 2.px, indicatorPaint)
    }
}
