/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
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

@SuppressLint("ClickableViewAccessibility")
class CameraModeSelectorLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {
    private val modeScrollView by lazy { findViewById<HorizontalScrollView>(R.id.modeScrollView) }
    private val cameraModeButtonsLinearLayout by lazy { findViewById<LinearLayout>(R.id.cameraModeButtonsLinearLayout) }
    private val modeIndicatorDot by lazy { findViewById<View>(R.id.modeIndicatorDot) }
    private val videoDurationButton by lazy { findViewById<MaterialButton>(R.id.videoDurationButton) }

    private val layoutInflater by lazy { context.getSystemService(LayoutInflater::class.java) }

    private val modeToView = mutableMapOf<CameraUiMode, TextView>()

    private var availableUiModes = CameraUiMode.entries.toList()
    private var inSingleCaptureMode = false
    private var cameraState = CameraState.IDLE
    private var currentUiMode: CameraUiMode? = null
    private var lastScrollX = -1
    private var userDragged = false
    private var downX = 0f

    var onUiModeSelectedCallback: (uiMode: CameraUiMode) -> Unit = {}

    private val snapCheckRunnable = object : Runnable {
        override fun run() {
            val currentX = modeScrollView.scrollX
            if (currentX != lastScrollX) {
                lastScrollX = currentX
                modeScrollView.postDelayed(this, SNAP_POLL_MS)
            } else {
                snapToNearestMode()
            }
        }
    }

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
                    CameraUiMode.PRO -> R.string.camera_mode_pro
                    CameraUiMode.MORE -> R.string.camera_mode_more
                }
            )
            view.setOnClickListener {
                modeScrollView.removeCallbacks(snapCheckRunnable)
                onUiModeSelectedCallback(uiMode)
            }
            modeToView[uiMode] = view
            cameraModeButtonsLinearLayout.addView(view)
        }

        modeScrollView.setOnTouchListener { _, event ->
            if (cameraState != CameraState.IDLE || inSingleCaptureMode) {
                return@setOnTouchListener true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    modeScrollView.removeCallbacks(snapCheckRunnable)
                    downX = event.x
                    userDragged = false
                }

                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.x - downX) > DRAG_SLOP_PX) {
                        userDragged = true
                    }
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    if (userDragged) {
                        lastScrollX = modeScrollView.scrollX
                        modeScrollView.postDelayed(snapCheckRunnable, SNAP_POLL_MS)
                    }
                }
            }
            false
        }

        modeScrollView.doOnLayout {
            updateScrollPadding()
            currentUiMode?.let { scrollToMode(it, animate = false) }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) {
            post {
                updateScrollPadding()
                currentUiMode?.let { scrollToMode(it, animate = false) }
            }
        }
    }

    fun setCurrentUiMode(uiMode: CameraUiMode, animate: Boolean = true) {
        currentUiMode = uiMode

        modeToView.forEach { (mode, view) ->
            val selected = mode == uiMode
            view.alpha = if (selected) 1.0f else 0.6f
            view.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            view.textSize = if (selected) 14f else 13f
        }

        modeScrollView.doOnLayout {
            updateScrollPadding()
            cameraModeButtonsLinearLayout.doOnNextLayout {
                scrollToMode(uiMode, animate)
            }
            scrollToMode(uiMode, animate)
        }
    }

    fun setAvailableUiModes(availableUiModes: List<CameraUiMode>) {
        this.availableUiModes = availableUiModes
        updateButtons()

        cameraModeButtonsLinearLayout.doOnNextLayout {
            updateScrollPadding()
            currentUiMode?.let { scrollToMode(it, animate = false) }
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

    private fun updateScrollPadding() {
        val scrollWidth = modeScrollView.width
        if (scrollWidth <= 0) {
            return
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
        }
    }

    private fun scrollToMode(uiMode: CameraUiMode, animate: Boolean) {
        val view = modeToView[uiMode] ?: return
        if (view.visibility != View.VISIBLE || modeScrollView.width <= 0) {
            return
        }
        val targetX = (view.left + view.width / 2 - modeScrollView.width / 2).coerceAtLeast(0)
        if (animate) {
            modeScrollView.smoothScrollTo(targetX, 0)
        } else {
            modeScrollView.scrollTo(targetX, 0)
        }
    }

    private fun snapToNearestMode() {
        val centerX = modeScrollView.scrollX + modeScrollView.width / 2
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

        nearestMode?.let { mode ->
            scrollToMode(mode, animate = true)
            if (mode != currentUiMode) {
                onUiModeSelectedCallback(mode)
            }
        }
    }

    companion object {
        private const val SNAP_POLL_MS = 60L
        private const val DRAG_SLOP_PX = 12f
    }
}
