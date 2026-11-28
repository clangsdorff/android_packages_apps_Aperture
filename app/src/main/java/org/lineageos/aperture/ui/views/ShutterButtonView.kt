/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.ContextCompat
import org.lineageos.aperture.R
import org.lineageos.aperture.ext.px
import kotlin.math.min

class ShutterButtonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : AppCompatImageButton(context, attrs, defStyleAttr) {

    private val accentColor = ContextCompat.getColor(context, R.color.yellow)

    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
    }

    private val innerDiscPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val nightTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * resources.displayMetrics.density
    }

    private val nightProgressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }

    private val arcBounds = RectF()

    var isPhotoShutterMode: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                if (value) {
                    setImageDrawable(null)
                }
                invalidate()
            }
        }

    private var innerRatio = 1.0f
    private var pressAnimator: ValueAnimator? = null

    private var nightModeCapturing = false
    private var nightSpinning = false
    private var nightSweepDeg = 0f
    private var nightSpinStartDeg = -90f
    private var nightAnimator: ValueAnimator? = null

    fun animatePressDown() {
        if (!isPhotoShutterMode || nightModeCapturing) {
            return
        }
        pressAnimator?.cancel()
        pressAnimator = ValueAnimator.ofFloat(innerRatio, MIN_INNER_RATIO).apply {
            duration = PRESS_ANIM_DURATION_MS
            interpolator = SHARP_INTERPOLATOR
            addUpdateListener { anim ->
                innerRatio = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun animatePressRelease() {
        if (!isPhotoShutterMode) {
            innerRatio = 1.0f
            return
        }
        pressAnimator?.cancel()
        val progress = ((1.0f - innerRatio) / (1.0f - MIN_INNER_RATIO)).coerceIn(0f, 1f)
        val durationMs = (progress * PRESS_ANIM_DURATION_MS).toLong().coerceAtLeast(30L)
        pressAnimator = ValueAnimator.ofFloat(innerRatio, 1.0f).apply {
            duration = durationMs
            interpolator = SHARP_INTERPOLATOR
            addUpdateListener { anim ->
                innerRatio = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun startNightProgress(estimatedDurationMs: Long = 3500L) {
        stopNightProgress()
        nightModeCapturing = true
        nightSpinning = false
        nightSweepDeg = 0f
        innerRatio = 0.65f
        invalidate()

        nightAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = estimatedDurationMs.coerceAtLeast(500L)
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                nightSweepDeg = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled && nightModeCapturing) {
                        startNightSpinning()
                    }
                }
            })
            start()
        }
    }

    private fun startNightSpinning() {
        nightSpinning = true
        nightAnimator = ValueAnimator.ofFloat(-90f, 270f).apply {
            duration = NIGHT_LOADING_SPIN_MS
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                nightSpinStartDeg = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopNightProgress() {
        nightAnimator?.cancel()
        nightAnimator = null
        if (nightModeCapturing) {
            nightModeCapturing = false
            nightSpinning = false
            nightSweepDeg = 0f
            animatePressRelease()
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        pressAnimator?.cancel()
        nightAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (!isPhotoShutterMode && !nightModeCapturing) {
            super.onDraw(canvas)
            return
        }

        val size = min(width, height).toFloat()
        if (size <= 0f) {
            return
        }
        val cx = width / 2f
        val cy = height / 2f
        val outerRadius = (size / 2f) - outerRingPaint.strokeWidth / 2f - 2.px
        val baseInnerRadius = outerRadius * (54f / 72f)
        val innerRadius = baseInnerRadius * innerRatio

        if (nightModeCapturing) {
            arcBounds.set(cx - outerRadius, cy - outerRadius, cx + outerRadius, cy + outerRadius)
            canvas.drawCircle(cx, cy, outerRadius, nightTrackPaint)
            if (nightSpinning) {
                canvas.drawArc(arcBounds, nightSpinStartDeg, 110f, false, nightProgressPaint)
            } else {
                canvas.drawArc(arcBounds, -90f, nightSweepDeg, false, nightProgressPaint)
            }
            val stopHalf = (baseInnerRadius * 0.42f).coerceAtLeast(10.px.toFloat())
            val stopCorner = 5.px.toFloat()
            arcBounds.set(cx - stopHalf, cy - stopHalf, cx + stopHalf, cy + stopHalf)
            canvas.drawRoundRect(arcBounds, stopCorner, stopCorner, innerDiscPaint)
        } else {
            canvas.drawCircle(cx, cy, outerRadius, outerRingPaint)
            canvas.drawCircle(cx, cy, innerRadius, innerDiscPaint)
        }
    }

    companion object {
        private const val MIN_INNER_RATIO = 0.8f
        private const val PRESS_ANIM_DURATION_MS = 125L
        private const val NIGHT_LOADING_SPIN_MS = 640L
        private val SHARP_INTERPOLATOR = PathInterpolator(0.33f, 0f, 0.67f, 1f)
    }
}
