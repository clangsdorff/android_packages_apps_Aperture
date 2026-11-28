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

    var onCameraChangeCallback: (camera: Camera) -> Unit = {}
    var onZoomRatioChangeCallback: (zoomRatio: Float) -> Unit = {}
    var onActiveZoomTapCallback: () -> Unit = {}
    var onZoomDragStartCallback: () -> Unit = {}
    var onZoomDragMoveCallback: (dxPx: Float) -> Unit = {}
    var onZoomDragEndCallback: () -> Unit = {}

    fun setZoomDragEnabled(enabled: Boolean) {
        zoomDragEnabled = enabled
    }

    fun getDisplayZoomMultiplier(): Float = if (!::activeCamera.isInitialized || usesLogicalZoomRatio) {
        1f
    } else {
        activeCamera.intrinsicZoomRatio.coerceAtLeast(0.1f)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!zoomDragEnabled) {
            return super.onInterceptTouchEvent(ev)
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                lastX = ev.x
                draggingZoom = false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!draggingZoom && abs(ev.x - downX) > touchSlop) {
                    draggingZoom = true
                    lastX = ev.x
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onZoomDragStartCallback()
                    return true
                }
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                draggingZoom = false
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!zoomDragEnabled) {
            return super.onTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                lastX = event.x
                draggingZoom = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!draggingZoom && abs(event.x - downX) > touchSlop) {
                    draggingZoom = true
                    lastX = event.x
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onZoomDragStartCallback()
                }
                if (draggingZoom) {
                    val dx = event.x - lastX
                    lastX = event.x
                    onZoomDragMoveCallback(dx)
                    return true
                }
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                if (draggingZoom) {
                    draggingZoom = false
                    onZoomDragEndCallback()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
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
        private val DECIMAL_FORMAT_SYMBOLS = DecimalFormatSymbols(Locale.US)

        private val ZOOM_RATIO_FORMATTER = DecimalFormat("0.#", DECIMAL_FORMAT_SYMBOLS)
        private val ZOOM_RATIO_FORMATTER_SUB_ONE = DecimalFormat(".#", DECIMAL_FORMAT_SYMBOLS)
    }
}
