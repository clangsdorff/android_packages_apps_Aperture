/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.animation.PathInterpolator
import androidx.appcompat.widget.AppCompatImageButton
import org.lineageos.aperture.ext.px
import kotlin.math.min

class ShutterButtonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : AppCompatImageButton(context, attrs, defStyleAttr) {


    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
    }

    private val innerDiscPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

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


    fun animatePressDown() {
        if (!isPhotoShutterMode) {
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

    override fun onDetachedFromWindow() {
        pressAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (!isPhotoShutterMode) {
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

        canvas.drawCircle(cx, cy, outerRadius, outerRingPaint)
        canvas.drawCircle(cx, cy, innerRadius, innerDiscPaint)
    }

    companion object {
        private const val MIN_INNER_RATIO = 0.8f
        private const val PRESS_ANIM_DURATION_MS = 125L
        private val SHARP_INTERPOLATOR = PathInterpolator(0.33f, 0f, 0.67f, 1f)
    }
}
