/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.annotation.SuppressLint
import android.content.Context
import android.icu.text.DecimalFormat
import android.icu.text.DecimalFormatSymbols
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.Button
import androidx.appcompat.widget.LinearLayoutCompat
import androidx.core.view.children
import androidx.core.view.setMargins
import org.lineageos.aperture.R
import org.lineageos.aperture.ext.px
import org.lineageos.aperture.ext.smoothRotate
import org.lineageos.aperture.models.Camera
import org.lineageos.aperture.models.CameraState
import org.lineageos.aperture.models.Rotation
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class LensSelectorLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : LinearLayoutCompat(context, attrs, defStyleAttr) {
    private val layoutInflater by lazy { context.getSystemService(LayoutInflater::class.java) }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private lateinit var activeCamera: Camera

    private var usesLogicalZoomRatio = false
    private var currentZoomRatio = 1.0f
    private var zoomDragEnabled = true

    private val buttonToApproximateZoomRatio = mutableMapOf<Button, Float>()

    private val buttonToCamera = mutableMapOf<Button, Camera>()
    private val buttonToZoomRatio = mutableMapOf<Button, Float>()

    private var screenRotation = Rotation.ROTATION_0
    private var downX = 0f
    private var lastX = 0f
    private var draggingZoom = false
    private var touchDownActive = false

    private val longPressRunnable = Runnable {
        if (touchDownActive && zoomDragEnabled && !draggingZoom) {
            draggingZoom = true
            parent?.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            cancelChildTouches()
            onZoomDragStartCallback()
        }
    }

    var onCameraChangeCallback: (camera: Camera) -> Unit = {}
    var onZoomRatioChangeCallback: (zoomRatio: Float) -> Unit = {}
    var onActiveZoomTapCallback: () -> Unit = {}
    var onZoomDragStartCallback: () -> Unit = {}
    var onZoomDragMoveCallback: (dxPx: Float) -> Unit = {}
    var onZoomDragEndCallback: () -> Unit = {}

    fun setZoomDragEnabled(enabled: Boolean) {
        zoomDragEnabled = enabled
        if (!enabled) {
            removeCallbacks(longPressRunnable)
        }
    }

    fun getDisplayZoomMultiplier(): Float = if (!::activeCamera.isInitialized || usesLogicalZoomRatio) {
        1f
    } else {
        activeCamera.intrinsicZoomRatio.coerceAtLeast(0.1f)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    private fun cancelChildTouches() {
        val now = android.os.SystemClock.uptimeMillis()
        val cancelEvent = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        super.dispatchTouchEvent(cancelEvent)
        cancelEvent.recycle()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!zoomDragEnabled) {
            return super.dispatchTouchEvent(ev)
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                lastX = ev.x
                draggingZoom = false
                touchDownActive = true
                removeCallbacks(longPressRunnable)
                postDelayed(longPressRunnable, LONG_PRESS_DELAY_MS)
                return super.dispatchTouchEvent(ev)
            }

            MotionEvent.ACTION_MOVE -> {
                if (!draggingZoom && abs(ev.x - downX) > touchSlop) {
                    removeCallbacks(longPressRunnable)
                    draggingZoom = true
                    lastX = ev.x
                    parent?.requestDisallowInterceptTouchEvent(true)
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    cancelChildTouches()
                    onZoomDragStartCallback()
                    return true
                }
                if (draggingZoom) {
                    val dx = ev.x - lastX
                    lastX = ev.x
                    onZoomDragMoveCallback(dx)
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                touchDownActive = false
                removeCallbacks(longPressRunnable)
                if (draggingZoom) {
                    draggingZoom = false
                    onZoomDragEndCallback()
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    fun setCamera(activeCamera: Camera, availableCameras: Collection<Camera>) {
        this.activeCamera = activeCamera

        removeAllViews()
        buttonToApproximateZoomRatio.clear()

        buttonToCamera.clear()
        buttonToZoomRatio.clear()

        usesLogicalZoomRatio = activeCamera.logicalZoomRatios.size > 1

        if (usesLogicalZoomRatio) {
            for ((approximateZoomRatio, exactZoomRatio) in activeCamera.logicalZoomRatios) {
                val button = inflateButton().apply {
                    setOnClickListener {
                        if (!isSelected) {
                            buttonToZoomRatio[it]?.let(onZoomRatioChangeCallback)
                        } else {
                            onActiveZoomTapCallback()
                        }
                    }
                    text = formatZoomRatio(approximateZoomRatio)
                }

                addView(button)
                buttonToZoomRatio[button] = exactZoomRatio
                buttonToApproximateZoomRatio[button] = approximateZoomRatio
            }
        } else {
            for (camera in availableCameras.sortedBy { it.intrinsicZoomRatio }) {
                val button = inflateButton().apply {
                    setOnClickListener {
                        if (!isSelected) {
                            buttonToCamera[it]?.let(onCameraChangeCallback)
                        } else {
                            onActiveZoomTapCallback()
                        }
                    }
                    text = formatZoomRatio(camera.intrinsicZoomRatio)
                }

                addView(button)
                buttonToCamera[button] = camera
                buttonToApproximateZoomRatio[button] = camera.intrinsicZoomRatio
            }
        }

        updateButtonsAttributes()
    }

    fun onZoomRatioChanged(zoomRatio: Float) {
        currentZoomRatio = zoomRatio
        updateButtonsAttributes()
    }

    fun setCameraState(cameraState: CameraState) {
        children.forEach { view ->
            view.isSoundEffectsEnabled = cameraState == CameraState.IDLE
        }
    }

    fun setScreenRotation(screenRotation: Rotation) {
        this.screenRotation = screenRotation

        val rotation = screenRotation.compensationValue.toFloat()

        for (button in buttonToApproximateZoomRatio.keys) {
            button.smoothRotate(rotation)
        }
    }

    private fun inflateButton(): Button {
        val button = layoutInflater.inflate(R.layout.lens_selector_button, this, false) as Button
        return button.apply {
            layoutParams = LayoutParams(36.px, 36.px).apply {
                setMargins(5.px)
            }
        }
    }

    private fun updateButtonsAttributes() {
        if (usesLogicalZoomRatio) {
            buttonToZoomRatio.asSequence().let {
                val firstButton = it.first().key
                val lastButton = it.last().key

                var activeButton: Button? = null
                for ((button, exactZoomRatio) in it) {
                    if (currentZoomRatio >= exactZoomRatio) {
                        activeButton = button
                    } else if (activeButton != null) {
                        break
                    } else if (button == firstButton || button == lastButton) {
                        activeButton = button
                        break
                    }
                }

                for ((button, _) in it) {
                    updateButtonAttributes(button, button == activeButton)
                }
            }
        } else {
            for ((button, camera) in buttonToCamera) {
                updateButtonAttributes(button, camera == activeCamera)
            }
        }
    }

    @Suppress("SetTextI18n")
    private fun updateButtonAttributes(button: Button, currentCamera: Boolean) {
        button.isSelected = currentCamera
        val baseZoom = buttonToApproximateZoomRatio[button] ?: 1f
        button.text = if (currentCamera) {
            val displayedZoom = if (usesLogicalZoomRatio) {
                currentZoomRatio
            } else {
                baseZoom * currentZoomRatio
            }
            "${formatZoomRatio(displayedZoom)}x"
        } else {
            formatZoomRatio(baseZoom)
        }
        val sizePx = if (currentCamera) 36.px else 30.px
        val lp = button.layoutParams
        if (lp != null && (lp.width != sizePx || lp.height != sizePx)) {
            lp.width = sizePx
            lp.height = sizePx
            button.layoutParams = lp
        }
        button.rotation = screenRotation.compensationValue.toFloat()
    }

    private fun formatZoomRatio(zoomRatio: Float): String {
        val rounded = (zoomRatio * 10f).roundToInt() / 10f
        return if (rounded < 1f) {
            ZOOM_RATIO_FORMATTER_SUB_ONE.format(rounded)
        } else {
            ZOOM_RATIO_FORMATTER.format(rounded)
        }
    }

    companion object {
        private const val LONG_PRESS_DELAY_MS = 300L
        private val DECIMAL_FORMAT_SYMBOLS = DecimalFormatSymbols(Locale.US)

        private val ZOOM_RATIO_FORMATTER = DecimalFormat("0.#", DECIMAL_FORMAT_SYMBOLS)
        private val ZOOM_RATIO_FORMATTER_SUB_ONE = DecimalFormat(".#", DECIMAL_FORMAT_SYMBOLS)
    }
}
