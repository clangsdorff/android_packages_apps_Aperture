/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.hardware.SensorManager
import android.util.AttributeSet
import android.view.OrientationEventListener
import android.view.OrientationEventListener.ORIENTATION_UNKNOWN
import android.view.View
import org.lineageos.aperture.R
import org.lineageos.aperture.ext.px
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class LevelerView(context: Context, attributeSet: AttributeSet?) : View(context, attributeSet) {
    private val sampleAngles = FloatArray(SMOOTH_WINDOW)
    private var sampleCount = 0
    private var sampleCursor = 0
    private var smoothedAngle = Float.NaN

    private val orientationEventListener = runCatching {
        object : OrientationEventListener(context, SensorManager.SENSOR_DELAY_UI) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) {
                    return
                }
                pushOrientationSample(orientation.toFloat())
                postInvalidate()
            }
        }
    }.getOrNull()

    private val strokePx = 1.5f * resources.displayMetrics.density
    private val dashEffect = DashPathEffect(floatArrayOf(4.px.toFloat(), 4.px.toFloat()), 0f)

    private val referencePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = strokePx
        style = Paint.Style.STROKE
        color = Color.argb(128, 255, 255, 255)
        pathEffect = dashEffect
    }

    private val movingLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = strokePx
        style = Paint.Style.STROKE
        color = Color.argb(128, 255, 255, 255)
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(128, 255, 255, 255)
    }

    private val levelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = strokePx * 1.25f
        style = Paint.Style.STROKE
        color = context.getColor(R.color.yellow)
    }

    private fun pushOrientationSample(angleDeg: Float) {
        sampleAngles[sampleCursor] = angleDeg
        sampleCursor = (sampleCursor + 1) % SMOOTH_WINDOW
        if (sampleCount < SMOOTH_WINDOW) {
            sampleCount++
        }
        var sumSin = 0.0
        var sumCos = 0.0
        for (i in 0 until sampleCount) {
            val rad = Math.toRadians(sampleAngles[i].toDouble())
            sumSin += sin(rad)
            sumCos += cos(rad)
        }
        var avgDeg = Math.toDegrees(atan2(sumSin, sumCos)).toFloat()
        if (avgDeg < 0f) {
            avgDeg += 360f
        }
        smoothedAngle = avgDeg
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)

        if (visibility == VISIBLE) {
            sampleCount = 0
            sampleCursor = 0
            smoothedAngle = Float.NaN
            orientationEventListener?.enable()
        } else {
            orientationEventListener?.disable()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (smoothedAngle.isNaN() || width <= 0 || height <= 0) {
            return
        }

        val cx = width / 2f
        val cy = height / 2f
        val baseHalfLen = min(width, height) * RELATIVE_LINE_LENGTH
        val centerCircleR = 6.px.toFloat()
        val snappedDeg = (smoothedAngle / 90f).roundToInt() * 90f
        var diff = smoothedAngle - snappedDeg
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f

        val isLevel = kotlin.math.abs(diff) <= LEVEL_ZONE_DEG
        val isLandscape = (snappedDeg.toInt() % 180) != 0
        val refRotDeg = if (isLandscape) 90f else 0f

        canvas.save()
        canvas.rotate(refRotDeg, cx, cy)
        if (isLevel) {
            canvas.drawLine(cx - baseHalfLen, cy, cx + baseHalfLen, cy, levelPaint)
            canvas.drawCircle(cx, cy, centerCircleR, levelPaint)
        } else {
            val outerStart = baseHalfLen * 0.55f
            canvas.drawLine(cx - baseHalfLen, cy, cx - outerStart, cy, referencePaint)
            canvas.drawLine(cx + outerStart, cy, cx + baseHalfLen, cy, referencePaint)

            val dotSpanStart = centerCircleR + 8.px
            val dotSpanEnd = outerStart - 6.px
            val dotStep = ((dotSpanEnd - dotSpanStart) / (DOTS_PER_SIDE - 1)).coerceAtLeast(4.px.toFloat())
            val dotR = 1.25f * resources.displayMetrics.density
            for (i in 0 until DOTS_PER_SIDE) {
                val offset = dotSpanStart + i * dotStep
                canvas.drawCircle(cx - offset, cy, dotR, dotPaint)
                canvas.drawCircle(cx + offset, cy, dotR, dotPaint)
            }
            canvas.drawCircle(cx, cy, centerCircleR, movingLinePaint)

            val tiltRad = -(diff * PI.toFloat() / 180f)
            val wingLen = outerStart - 4.px
            val dx = cos(tiltRad) * wingLen
            val dy = sin(tiltRad) * wingLen
            val gapDx = cos(tiltRad) * centerCircleR
            val gapDy = sin(tiltRad) * centerCircleR
            canvas.drawLine(cx - dx, cy - dy, cx - gapDx, cy - gapDy, movingLinePaint)
            canvas.drawLine(cx + gapDx, cy + gapDy, cx + dx, cy + dy, movingLinePaint)
        }
        canvas.restore()
    }

    companion object {
        private const val SMOOTH_WINDOW = 5
        private const val LEVEL_ZONE_DEG = 1.05f
        private const val RELATIVE_LINE_LENGTH = 0.22f
        private const val DOTS_PER_SIDE = 4
    }
}
