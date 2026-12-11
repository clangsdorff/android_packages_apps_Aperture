/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import androidx.core.content.ContextCompat
import org.lineageos.aperture.R
import org.lineageos.aperture.ext.px
import org.lineageos.aperture.models.Rotation
import kotlin.math.abs
import kotlin.math.roundToInt

class FocusOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val focusDrawable: Drawable? =
        ContextCompat.getDrawable(context, R.drawable.camera_focus_circle)?.mutate()
    private val sunDrawable: Drawable? =
        ContextCompat.getDrawable(context, R.drawable.ic_focus_exposure_sun)?.mutate()

    private val ringSizePx = 80.px.toFloat()
    private val sunSizePx = 24.px.toFloat()
    private val sunOffsetPx = 26.px.toFloat()
    private val trackLengthPx = 96.px.toFloat()
    private val dotRadiusPx = 1.px.toFloat()
    private val rightEdgeGuardPx = 48.px.toFloat()
    private val sunHotHalfPx = 32.px.toFloat()
    private val dragSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(7.px.toFloat())

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
        setShadowLayer(2f, 0f, 0f, Color.argb(153, 0, 0, 0))
    }

    private val evReadoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(3f, 0f, 1f, Color.argb(180, 0, 0, 0))
    }

    private var showing = false
    private var focusX = 0f
    private var focusY = 0f
    private var focusScale = 1f
    private var focusAlpha = 0f
    private var trackAlpha = 0f
    private var focusFailed = false
    private var isLocked = false
    private var evSliderEnabled = true
    private var evProgress = 0.5f
    private var evSteps = 0
    private var evLabel: String = "0.0"
    private var hasDraggedEv = false
    private var draggingEv = false
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var lastHapticStep = -1

    private var focusAnimator: Animator? = null
    private var trackFadeAnimator: Animator? = null

    var screenRotation = Rotation.ROTATION_0
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var onEvProgressChanged: ((progress: Float) -> Unit)? = null
    var onEvDraggingChanged: ((dragging: Boolean) -> Unit)? = null

    fun setEvConfig(enabled: Boolean, progress: Float, steps: Int, formattedEv: String) {
        evSliderEnabled = enabled
        if (!draggingEv) {
            evProgress = progress.coerceIn(0f, 1f)
        }
        evSteps = steps.coerceAtLeast(0)
        evLabel = formattedEv
        invalidate()
    }

    fun showFocusStart(x: Float, y: Float, locked: Boolean = false) {
        cancelAnimators()
        focusX = x.coerceIn(ringSizePx / 2f, (width - ringSizePx / 2f).coerceAtLeast(ringSizePx / 2f))
        focusY = y.coerceIn(ringSizePx / 2f, (height - ringSizePx / 2f).coerceAtLeast(ringSizePx / 2f))
        focusFailed = false
        isLocked = locked
        hasDraggedEv = false
        draggingEv = false
        trackAlpha = 0f
        showing = true
        visibility = VISIBLE

        focusScale = 1.4f
        focusAlpha = 0f
        invalidate()

        val scaleAnim = ValueAnimator.ofFloat(1.4f, 1.0f).apply {
            duration = FOCUS_START_DURATION_MS
            interpolator = FOCUS_START_INTERPOLATOR
            addUpdateListener {
                focusScale = it.animatedValue as Float
                invalidate()
            }
        }
        val alphaAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FOCUS_START_DURATION_MS
            interpolator = FOCUS_START_INTERPOLATOR
            addUpdateListener {
                focusAlpha = it.animatedValue as Float
                invalidate()
            }
        }
        focusAnimator = AnimatorSet().apply {
            playTogether(scaleAnim, alphaAnim)
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled && showing) {
                        startFocusingPulse()
                    }
                }
            })
            start()
        }
    }

    fun onFocusCompleted(succeeded: Boolean) {
        if (!showing) {
            return
        }
        focusFailed = !succeeded
        focusAnimator?.cancel()
        focusScale = 1.0f
        focusAlpha = 1.0f
        invalidate()

        if (!isLocked && !draggingEv) {
            startFadeOutSequence()
        }
    }

    fun setLocked(locked: Boolean) {
        isLocked = locked
        if (locked && showing) {
            focusAnimator?.cancel()
            focusAlpha = 1.0f
            focusScale = 1.0f
            invalidate()
        } else if (!locked && showing && !draggingEv) {
            startFadeOutSequence()
        }
    }

    fun hideImmediate() {
        cancelAnimators()
        showing = false
        isLocked = false
        hasDraggedEv = false
        draggingEv = false
        focusAlpha = 0f
        trackAlpha = 0f
        visibility = INVISIBLE
        invalidate()
    }

    private fun startFocusingPulse() {
        val step1 = ValueAnimator.ofFloat(1.0f, 0.97f).apply {
            duration = 50L
            interpolator = PULSE_INTERPOLATOR
            addUpdateListener {
                focusScale = it.animatedValue as Float
                invalidate()
            }
        }
        val step2 = ValueAnimator.ofFloat(0.97f, 1.01f).apply {
            duration = 100L
            interpolator = PULSE_INTERPOLATOR
            addUpdateListener {
                focusScale = it.animatedValue as Float
                invalidate()
            }
        }
        val step3 = ValueAnimator.ofFloat(1.01f, 1.0f).apply {
            duration = 50L
            interpolator = PULSE_INTERPOLATOR
            addUpdateListener {
                focusScale = it.animatedValue as Float
                invalidate()
            }
        }
        focusAnimator = AnimatorSet().apply {
            playSequentially(step1, step2, step3)
            start()
        }
    }

    private fun startFadeOutSequence() {
        focusAnimator?.cancel()
        if (isLocked) {
            focusAlpha = 1.0f
            invalidate()
            return
        }
        val holdFull = ValueAnimator.ofFloat(1.0f, 1.0f).apply {
            duration = 1500L
        }
        val fadeHalf = ValueAnimator.ofFloat(1.0f, 0.5f).apply {
            duration = 500L
            interpolator = FADE_INTERPOLATOR
            addUpdateListener {
                val a = it.animatedValue as Float
                focusAlpha = a
                if (hasDraggedEv) {
                    trackAlpha = a
                }
                invalidate()
            }
        }
        val holdHalf = ValueAnimator.ofFloat(0.5f, 0.5f).apply {
            duration = 800L
        }
        val fadeOut = ValueAnimator.ofFloat(0.5f, 0.0f).apply {
            duration = 200L
            interpolator = FADE_INTERPOLATOR
            addUpdateListener {
                val a = it.animatedValue as Float
                focusAlpha = a
                if (hasDraggedEv) {
                    trackAlpha = a
                }
                invalidate()
            }
        }
        focusAnimator = AnimatorSet().apply {
            playSequentially(holdFull, fadeHalf, holdHalf, fadeOut)
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled && !isLocked && !draggingEv) {
                        hideImmediate()
                    }
                }
            })
            start()
        }
    }

    private fun startLockedTrackFadeOut() {
        trackFadeAnimator?.cancel()
        val holdFull = ValueAnimator.ofFloat(1.0f, 1.0f).apply { duration = 1500L }
        val fadeHalf = ValueAnimator.ofFloat(1.0f, 0.5f).apply {
            duration = 500L
            interpolator = FADE_INTERPOLATOR
            addUpdateListener {
                trackAlpha = it.animatedValue as Float
                invalidate()
            }
        }
        val holdHalf = ValueAnimator.ofFloat(0.5f, 0.5f).apply { duration = 800L }
        val fadeOut = ValueAnimator.ofFloat(0.5f, 0.0f).apply {
            duration = 200L
            interpolator = FADE_INTERPOLATOR
            addUpdateListener {
                trackAlpha = it.animatedValue as Float
                invalidate()
            }
        }
        trackFadeAnimator = AnimatorSet().apply {
            playSequentially(holdFull, fadeHalf, holdHalf, fadeOut)
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) {
                        hasDraggedEv = false
                        trackAlpha = 0f
                        invalidate()
                    }
                }
            })
            start()
        }
    }

    private fun cancelAnimators() {
        focusAnimator?.cancel()
        focusAnimator = null
        trackFadeAnimator?.cancel()
        trackFadeAnimator = null
    }

    private fun sunCenterX(): Float {
        val rightX = focusX + ringSizePx / 2f + sunOffsetPx
        return if (rightX + sunSizePx / 2f > width - rightEdgeGuardPx) {
            (focusX - ringSizePx / 2f - sunOffsetPx).coerceAtLeast(sunSizePx)
        } else {
            rightX
        }
    }

    private fun sunCenterY(): Float {
        val offsetY = (0.5f - evProgress) * trackLengthPx
        return (focusY + offsetY).coerceIn(sunSizePx, (height - sunSizePx).coerceAtLeast(sunSizePx))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!showing || !evSliderEnabled || evSteps <= 0) {
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val sx = sunCenterX()
                val sy = sunCenterY()
                val nearSun = abs(event.x - sx) <= sunHotHalfPx &&
                        abs(event.y - focusY) <= trackLengthPx / 2f + sunHotHalfPx
                if (!nearSun) {
                    return false
                }
                downX = event.x
                downY = event.y
                lastY = event.y
                draggingEv = false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dyTotal = event.y - downY
                val dxTotal = event.x - downX
                if (!draggingEv && abs(dyTotal) > dragSlopPx && abs(dyTotal) >= abs(dxTotal)) {
                    draggingEv = true
                    hasDraggedEv = true
                    focusAnimator?.cancel()
                    trackFadeAnimator?.cancel()
                    focusAlpha = 1.0f
                    trackAlpha = 1.0f
                    lastHapticStep = (evProgress * evSteps).roundToInt()
                    onEvDraggingChanged?.invoke(true)
                }
                if (draggingEv) {
                    val dy = event.y - lastY
                    lastY = event.y
                    val deltaProgress = -(dy / (trackLengthPx * DRAG_DAMPING_FACTOR))
                    val nextProgress = (evProgress + deltaProgress).coerceIn(0f, 1f)
                    if (nextProgress != evProgress) {
                        evProgress = nextProgress
                        val step = (evProgress * evSteps).roundToInt()
                        if (step != lastHapticStep) {
                            lastHapticStep = step
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        onEvProgressChanged?.invoke(evProgress)
                        invalidate()
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                val wasDragging = draggingEv
                draggingEv = false
                if (wasDragging) {
                    onEvDraggingChanged?.invoke(false)
                    if (isLocked) {
                        startLockedTrackFadeOut()
                    } else {
                        startFadeOutSequence()
                    }
                }
                return wasDragging
            }
        }
        return false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showing || focusAlpha <= 0.01f) {
            return
        }

        val ringAlphaInt = (focusAlpha * 255f).roundToInt().coerceIn(0, 255)
        val halfRing = (ringSizePx * focusScale) / 2f
        focusDrawable?.let { d ->
            d.colorFilter = if (focusFailed) {
                PorterDuffColorFilter(Color.RED, PorterDuff.Mode.SRC_IN)
            } else {
                null
            }
            d.alpha = ringAlphaInt
            d.setBounds(
                (focusX - halfRing).roundToInt(),
                (focusY - halfRing).roundToInt(),
                (focusX + halfRing).roundToInt(),
                (focusY + halfRing).roundToInt(),
            )
            d.draw(canvas)
        }

        if (!evSliderEnabled || evSteps <= 0) {
            return
        }

        val sx = sunCenterX()
        val sy = sunCenterY()

        if (hasDraggedEv && trackAlpha > 0.01f) {
            val dotAlphaInt = (trackAlpha * 255f).roundToInt().coerceIn(0, 255)
            dotPaint.alpha = dotAlphaInt
            val startY = focusY - trackLengthPx / 2f
            val spacing = trackLengthPx / (EXPOSURE_DOT_COUNT - 1)
            val sunExclusionRadius = sunSizePx * 0.62f
            for (i in 0 until EXPOSURE_DOT_COUNT) {
                val dotY = startY + i * spacing
                if (abs(dotY - sy) > sunExclusionRadius) {
                    canvas.drawCircle(sx, dotY, dotRadiusPx, dotPaint)
                }
            }
        }

        sunDrawable?.let { sun ->
            sun.alpha = ringAlphaInt
            val halfSun = sunSizePx / 2f
            canvas.save()
            canvas.rotate(screenRotation.compensationValue.toFloat(), sx, sy)
            sun.setBounds(
                (sx - halfSun).roundToInt(),
                (sy - halfSun).roundToInt(),
                (sx + halfSun).roundToInt(),
                (sy + halfSun).roundToInt(),
            )
            sun.draw(canvas)
            canvas.restore()
        }

        if (draggingEv) {
            evReadoutPaint.alpha = 255
            val labelY = (focusY - ringSizePx / 2f - 12.px).coerceAtLeast(24.px.toFloat())
            canvas.save()
            canvas.rotate(screenRotation.compensationValue.toFloat(), focusX, labelY)
            canvas.drawText(evLabel, focusX, labelY, evReadoutPaint)
            canvas.restore()
        }
    }

    override fun onDetachedFromWindow() {
        cancelAnimators()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val FOCUS_START_DURATION_MS = 200L
        private const val EXPOSURE_DOT_COUNT = 17
        private const val DRAG_DAMPING_FACTOR = 2.2f
        private val FOCUS_START_INTERPOLATOR = PathInterpolator(0.3f, 0.15f, 0.1f, 0.85f)
        private val PULSE_INTERPOLATOR = PathInterpolator(0.33f, 0f, 0.67f, 1f)
        private val FADE_INTERPOLATOR = PathInterpolator(0.53f, 0.51f, 0.69f, 0.99f)
    }
}
