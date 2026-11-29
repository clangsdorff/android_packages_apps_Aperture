/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import org.lineageos.aperture.R
import org.lineageos.aperture.models.CameraState
import org.lineageos.aperture.models.CameraUiMode
import org.lineageos.aperture.utils.TimeUtils
import kotlin.math.abs
import kotlin.math.roundToInt

@SuppressLint("ClickableViewAccessibility")
class CameraModeSelectorLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {
    private val modeScrollView by lazy { findViewById<HorizontalScrollView>(R.id.modeScrollView) }
    private val cameraModeButtonsLinearLayout by lazy { findViewById<LinearLayout>(R.id.cameraModeButtonsLinearLayout) }
    private val modeIndicatorDot by lazy { findViewById<View>(R.id.modeIndicatorDot) }
    private val videoDurationButton by lazy { findViewById<MaterialButton>(R.id.videoDurationButton) }

    private val layoutInflater by lazy { context.getSystemService(LayoutInflater::class.java) }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val modeToView = mutableMapOf<CameraUiMode, TextView>()

    private var availableUiModes = CameraUiMode.entries.toList()
    private var inSingleCaptureMode = false
    private var cameraState = CameraState.IDLE
    private var currentUiMode: CameraUiMode? = null
    private var lastTickMode: CameraUiMode? = null
    private var userDragged = false
    private var downX = 0f
    private var velocityTracker: VelocityTracker? = null
    private var scrollAnimator: ValueAnimator? = null

    var onUiModeSelectedCallback: (uiMode: CameraUiMode) -> Unit = {}
    var onModeTickCallback: () -> Unit = {}

    init {
        inflate(context, R.layout.camera_mode_selector_layout, this)

        for (uiMode in CameraUiMode.entries) {
            val view = layoutInflater.inflate(
                R.layout.camera_mode_button, cameraModeButtonsLinearLayout, false
            ) as TextView
            view.setText(
                when (uiMode) {
                    CameraUiMode.NIGHT -> R.string.camera_mode_night
                    CameraUiMode.PORTRAIT -> R.string.camera_mode_portrait
                    CameraUiMode.PHOTO -> R.string.camera_mode_photo
                    CameraUiMode.VIDEO -> R.string.camera_mode_video
                    CameraUiMode.MACRO -> R.string.camera_mode_macro
                    CameraUiMode.PRO -> R.string.camera_mode_pro
                    CameraUiMode.MORE -> R.string.camera_mode_more
                }
            )
            view.setOnClickListener {
                scrollAnimator?.cancel()
                if (uiMode != currentUiMode) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onModeTickCallback()
                }
                onUiModeSelectedCallback(uiMode)
            }
            modeToView[uiMode] = view
            cameraModeButtonsLinearLayout.addView(view)
        }

        modeScrollView.setOnScrollChangeListener { _, scrollX, _, _, _ ->
            if (userDragged) {
                val nearest = findNearestMode(scrollX + modeScrollView.width / 2)
                if (nearest != null && nearest != lastTickMode) {
                    lastTickMode = nearest
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onModeTickCallback()
                }
            }
        }

        modeScrollView.setOnTouchListener { _, event ->
            if (cameraState != CameraState.IDLE || inSingleCaptureMode) {
                return@setOnTouchListener true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    scrollAnimator?.cancel()
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                    downX = event.x
                    userDragged = false
                    lastTickMode = currentUiMode
                }

                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    if (abs(event.x - downX) > touchSlop) {
                        userDragged = true
                    }
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    var projectedScrollX = modeScrollView.scrollX
                    velocityTracker?.let { vt ->
                        vt.addMovement(event)
                        vt.computeCurrentVelocity(1000)
                        projectedScrollX =
                            (modeScrollView.scrollX - vt.xVelocity / VELOCITY_NORMALIZE).roundToInt()
                        vt.recycle()
                    }
                    velocityTracker = null

                    if (userDragged) {
                        userDragged = false
                        snapToProjectedPosition(projectedScrollX)
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }

        modeScrollView.doOnLayout {
            updatePaddingAndScroll(animate = false)
        }
    }

    override fun onDetachedFromWindow() {
        scrollAnimator?.cancel()
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) {
            post {
                updatePaddingAndScroll(animate = false)
            }
        }
    }

    fun setCurrentUiMode(uiMode: CameraUiMode, animate: Boolean = true) {
        val changed = currentUiMode != null && currentUiMode != uiMode
        currentUiMode = uiMode

        modeToView.forEach { (mode, view) ->
            val selected = mode == uiMode
            view.alpha = if (selected) 1.0f else 0.7f
            view.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }

        if (changed && animate) {
            onModeTickCallback()
        }

        modeScrollView.doOnLayout {
            updatePaddingAndScroll(animate)
        }
    }

    fun setAvailableUiModes(availableUiModes: List<CameraUiMode>) {
        this.availableUiModes = availableUiModes
        updateButtons()

        cameraModeButtonsLinearLayout.doOnNextLayout {
            updatePaddingAndScroll(animate = false)
        }
    }

    fun setInSingleCaptureMode(inSingleCaptureMode: Boolean) {
        this.inSingleCaptureMode = inSingleCaptureMode
        updateButtons()
    }

    fun setCameraState(cameraState: CameraState) {
        this.cameraState = cameraState
        videoDurationButton.isVisible = cameraState.isRecordingVideo
        updateButtons()
    }

    fun setVideoRecordingDuration(duration: Long) {
        videoDurationButton.text = TimeUtils.convertNanosToString(duration)
    }

    private fun updateButtons() {
        val hideStrip = cameraState.isRecordingVideo || inSingleCaptureMode
        modeScrollView.visibility = if (hideStrip) View.INVISIBLE else View.VISIBLE
        modeIndicatorDot.visibility = if (hideStrip) View.INVISIBLE else View.VISIBLE

        modeToView.forEach { (mode, view) ->
            view.visibility = if (mode in availableUiModes) View.VISIBLE else View.GONE
        }
    }

    private fun updatePaddingAndScroll(animate: Boolean) {
        if (updateScrollPadding()) {
            cameraModeButtonsLinearLayout.doOnNextLayout {
                currentUiMode?.let { scrollToMode(it, animate, SWITCH_ANIMATION_MS) }
            }
        } else {
            currentUiMode?.let { scrollToMode(it, animate, SWITCH_ANIMATION_MS) }
        }
    }

    private fun updateScrollPadding(): Boolean {
        val scrollWidth = modeScrollView.width
        if (scrollWidth <= 0) {
            return false
        }

        val visibleViews = availableUiModes.mapNotNull { mode ->
            modeToView[mode]?.takeIf { it.visibility == View.VISIBLE }
        }
        val firstHalf = (visibleViews.firstOrNull()?.width ?: 0) / 2
        val lastHalf = (visibleViews.lastOrNull()?.width ?: 0) / 2

        val padStart = (scrollWidth / 2 - firstHalf).coerceAtLeast(0)
        val padEnd = (scrollWidth / 2 - lastHalf).coerceAtLeast(0)

        if (cameraModeButtonsLinearLayout.paddingLeft != padStart ||
            cameraModeButtonsLinearLayout.paddingRight != padEnd
        ) {
            cameraModeButtonsLinearLayout.setPadding(padStart, 0, padEnd, 0)
            return true
        }
        return false
    }

    private fun scrollToMode(
        uiMode: CameraUiMode,
        animate: Boolean,
        durationMs: Long = SWITCH_ANIMATION_MS,
    ) {
        val view = modeToView[uiMode] ?: return
        if (view.visibility != View.VISIBLE || modeScrollView.width <= 0) {
            return
        }
        val targetX = (view.left + view.width / 2 - modeScrollView.width / 2).coerceAtLeast(0)
        scrollAnimator?.cancel()
        if (animate && modeScrollView.scrollX != targetX) {
            scrollAnimator = ValueAnimator.ofInt(modeScrollView.scrollX, targetX).apply {
                duration = durationMs
                interpolator = SWITCH_INTERPOLATOR
                addUpdateListener { anim ->
                    modeScrollView.scrollTo(anim.animatedValue as Int, 0)
                }
                start()
            }
        } else {
            modeScrollView.scrollTo(targetX, 0)
        }
    }

    private fun findNearestMode(centerX: Int): CameraUiMode? {
        var nearestMode: CameraUiMode? = null
        var minDistance = Int.MAX_VALUE

        for (mode in availableUiModes) {
            val view = modeToView[mode] ?: continue
            if (view.visibility != View.VISIBLE) {
                continue
            }
            val viewCenter = view.left + view.width / 2
            val distance = abs(viewCenter - centerX)
            if (distance < minDistance) {
                minDistance = distance
                nearestMode = mode
            }
        }
        return nearestMode
    }

    private fun snapToProjectedPosition(projectedScrollX: Int) {
        val centerX = projectedScrollX + modeScrollView.width / 2
        val nearestMode = findNearestMode(centerX) ?: return
        scrollToMode(nearestMode, animate = true, durationMs = ROLLBACK_ANIMATION_MS)
        if (nearestMode != currentUiMode) {
            onUiModeSelectedCallback(nearestMode)
        }
    }

    companion object {
        private const val SWITCH_ANIMATION_MS = 200L
        private const val ROLLBACK_ANIMATION_MS = 100L
        private const val VELOCITY_NORMALIZE = 40f
        private val SWITCH_INTERPOLATOR = PathInterpolator(0.2f, 0f, 0.2f, 1f)
    }
}
