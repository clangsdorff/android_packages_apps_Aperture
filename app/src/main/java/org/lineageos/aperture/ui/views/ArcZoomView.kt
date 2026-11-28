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
import android.graphics.RectF
import android.graphics.Typeface
import android.icu.text.DecimalFormat
import android.icu.text.DecimalFormatSymbols
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import org.lineageos.aperture.R
import org.lineageos.aperture.ext.px
import org.lineageos.aperture.models.Rotation
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

class ArcZoomView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val accentColor = ContextCompat.getColor(context, R.color.yellow)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val arcFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val arcRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(72, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.px.toFloat()
    }

    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.px.toFloat()
        strokeCap = Paint.Cap.ROUND
    }

    private val minorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }

    private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 2.5f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }

    private val tickLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val valuePillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val valuePillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(110, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.px.toFloat()
    }

    private val valueTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        textSize = 13f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val pointerPath = Path()
    private val pillRect = RectF()
    private val arcClipPath = Path()

    private var minZoomRatio = 1f
    private var maxZoomRatio = 1f
    private var currentZoomRatio = 1f
    private var displayZoomMultiplier = 1f
    private var majorStops = listOf(1f)
    private var lastHapticStopIndex = -1

    private var lastTouchX = 0f
    private var downTouchX = 0f
    private var downTouchY = 0f
    private var draggedInSelf = false
    private var internalDragging = false
    private var externalDragging = false

    val isUserDragging: Boolean
        get() = internalDragging || externalDragging

    var screenRotation = Rotation.ROTATION_0
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var onZoomRatioChangedByUser: ((zoomRatio: Float) -> Unit)? = null
    var onZoomStopSelected: ((zoomRatio: Float) -> Unit)? = null
    var onInteractionChanged: ((active: Boolean) -> Unit)? = null

    fun setZoomState(
        minZoom: Float,
        maxZoom: Float,
        currentZoom: Float,
        displayMultiplier: Float = 1f,
    ) {
        val safeMin = minZoom.coerceAtLeast(0.1f)
        val safeMax = maxZoom.coerceAtLeast(safeMin)
        val rangeChanged = safeMin != minZoomRatio || safeMax != maxZoomRatio
        minZoomRatio = safeMin
        maxZoomRatio = safeMax
        displayZoomMultiplier = displayMultiplier.coerceAtLeast(0.1f)
        currentZoomRatio = currentZoom.coerceIn(safeMin, safeMax)
        if (rangeChanged) {
            majorStops = buildMajorStops(safeMin, safeMax)
            lastHapticStopIndex = nearestStopIndex(currentZoomRatio)
        }
        invalidate()
    }

    fun beginExternalDrag() {
        externalDragging = true
        lastHapticStopIndex = nearestStopIndex(currentZoomRatio)
        onInteractionChanged?.invoke(true)
    }

    fun onExternalDragBy(dxPx: Float) {
        if (!externalDragging) {
            return
        }
        applyHorizontalDelta(dxPx)
    }

    fun endExternalDrag() {
        if (!externalDragging) {
            return
        }
        externalDragging = false
        onInteractionChanged?.invoke(false)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (maxZoomRatio <= minZoomRatio) {
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downTouchX = event.x
                downTouchY = event.y
                lastTouchX = event.x
                draggedInSelf = false
                internalDragging = true
                lastHapticStopIndex = nearestStopIndex(currentZoomRatio)
                onInteractionChanged?.invoke(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                lastTouchX = event.x
                if (!draggedInSelf && abs(event.x - downTouchX) > touchSlop) {
                    draggedInSelf = true
                }
                if (draggedInSelf) {
                    applyHorizontalDelta(dx)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val wasTap = !draggedInSelf
                internalDragging = false
                draggedInSelf = false
                if (wasTap) {
                    findTappedMajorStop(event.x, event.y)?.let { stopZoom ->
                        onZoomStopSelected?.invoke(stopZoom)
                    }
                }
                onInteractionChanged?.invoke(false)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                internalDragging = false
                draggedInSelf = false
                onInteractionChanged?.invoke(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0 || maxZoomRatio <= minZoomRatio) {
            return
        }

        val cx = width / 2f
        val arcTopY = 36.px.toFloat()
        val radius = width * ARC_RADIUS_WIDTH_FACTOR
        val cy = arcTopY + radius
        val totalSweepDeg = totalRangeDegrees()
        val currentU = zoomToLogNorm(currentZoomRatio)

        canvas.save()
        arcClipPath.reset()
        arcClipPath.addCircle(cx, cy, radius, Path.Direction.CW)
        canvas.drawPath(arcClipPath, arcFillPaint)
        canvas.drawCircle(cx, cy, radius, arcRimPaint)
        canvas.restore()

        val tickStartY = arcTopY + 10.px
        val majorLen = 14.px.toFloat()
        val minorLen = 8.px.toFloat()
        val labelY = tickStartY + majorLen + 14.px

        for (i in majorStops.indices) {
            val stop = majorStops[i]
            val stopU = zoomToLogNorm(stop)
            val deg = (stopU - currentU) * totalSweepDeg
            if (abs(deg) <= VISIBLE_HALF_ANGLE_DEG) {
                val alpha = edgeFadeAlpha(deg)
                majorTickPaint.alpha = alpha
                tickLabelPaint.alpha = alpha

                canvas.save()
                canvas.rotate(deg, cx, cy)
                canvas.drawLine(cx, tickStartY, cx, tickStartY + majorLen, majorTickPaint)
                canvas.drawText(formatZoomLabel(stop * displayZoomMultiplier), cx, labelY, tickLabelPaint)
                canvas.restore()
            }

            if (i < majorStops.lastIndex) {
                val nextU = zoomToLogNorm(majorStops[i + 1])
                for (step in 1 until MINOR_TICKS_PER_SEGMENT) {
                    val subU = stopU + (nextU - stopU) * (step.toFloat() / MINOR_TICKS_PER_SEGMENT)
                    val subDeg = (subU - currentU) * totalSweepDeg
                    if (abs(subDeg) <= VISIBLE_HALF_ANGLE_DEG) {
                        minorTickPaint.alpha = (edgeFadeAlpha(subDeg) * 0.7f).toInt()
                        canvas.save()
                        canvas.rotate(subDeg, cx, cy)
                        canvas.drawLine(cx, tickStartY + 2.px, cx, tickStartY + 2.px + minorLen, minorTickPaint)
                        canvas.restore()
                    }
                }
            }
        }

        val triHalf = 4.5f * resources.displayMetrics.density
        val triTop = arcTopY - 2.px
        val triTip = arcTopY + 5.px
        pointerPath.reset()
        pointerPath.moveTo(cx - triHalf, triTop)
        pointerPath.lineTo(cx + triHalf, triTop)
        pointerPath.lineTo(cx, triTip)
        pointerPath.close()
        canvas.drawPath(pointerPath, indicatorPaint)
        canvas.drawLine(cx, tickStartY - 1.px, cx, tickStartY + majorLen + 2.px, indicatorPaint)

        val valueText = formatZoomLabel(currentZoomRatio * displayZoomMultiplier)
        val textWidth = valueTextPaint.measureText(valueText)
        val pillHalfW = (textWidth / 2f + 12.px).coerceAtLeast(28.px.toFloat())
        val pillCenterY = 16.px.toFloat()
        val pillHalfH = 12.px.toFloat()

        canvas.save()
        canvas.rotate(screenRotation.compensationValue.toFloat(), cx, pillCenterY)
        pillRect.set(
            cx - pillHalfW,
            pillCenterY - pillHalfH,
            cx + pillHalfW,
            pillCenterY + pillHalfH,
        )
        canvas.drawRoundRect(pillRect, pillHalfH, pillHalfH, valuePillPaint)
        canvas.drawRoundRect(pillRect, pillHalfH, pillHalfH, valuePillBorderPaint)
        val fm = valueTextPaint.fontMetrics
        val baselineY = pillCenterY - (fm.ascent + fm.descent) / 2f
        canvas.drawText(valueText, cx, baselineY, valueTextPaint)
        canvas.restore()
    }

    private fun applyHorizontalDelta(dxPx: Float) {
        if (width <= 0 || maxZoomRatio <= minZoomRatio) {
            return
        }
        val radius = width * ARC_RADIUS_WIDTH_FACTOR
        val totalSweepDeg = totalRangeDegrees()
        val deltaDeg = (-dxPx / radius) * (180.0 / PI).toFloat() * DRAG_SENSITIVITY
        val currentU = zoomToLogNorm(currentZoomRatio)
        val nextU = (currentU + deltaDeg / totalSweepDeg).coerceIn(0f, 1f)
        val nextZoom = logNormToZoom(nextU)

        currentZoomRatio = nextZoom
        val stopIndex = nearestStopIndex(nextZoom)
        if (stopIndex != lastHapticStopIndex && abs(zoomToLogNorm(majorStops[stopIndex]) - nextU) < 0.03f) {
            lastHapticStopIndex = stopIndex
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        invalidate()
        onZoomRatioChangedByUser?.invoke(nextZoom)
    }

    private fun findTappedMajorStop(x: Float, y: Float): Float? {
        val cx = width / 2f
        val arcTopY = 36.px.toFloat()
        if (y < arcTopY - 8.px) {
            return null
        }
        val radius = width * ARC_RADIUS_WIDTH_FACTOR
        val cy = arcTopY + radius
        val tapAngleDeg = Math.toDegrees(atan2((x - cx).toDouble(), (cy - y).toDouble())).toFloat()
        val totalSweepDeg = totalRangeDegrees()
        val currentU = zoomToLogNorm(currentZoomRatio)

        var bestStop: Float? = null
        var bestDiff = TAP_ANGLE_TOLERANCE_DEG
        for (stop in majorStops) {
            val stopDeg = (zoomToLogNorm(stop) - currentU) * totalSweepDeg
            val diff = abs(stopDeg - tapAngleDeg)
            if (diff < bestDiff) {
                bestDiff = diff
                bestStop = stop
            }
        }
        return bestStop
    }

    private fun totalRangeDegrees(): Float {
        val ratio = (maxZoomRatio / minZoomRatio).coerceAtLeast(1.01f)
        return (ln(ratio.toDouble()) * DEG_PER_LOG_UNIT).toFloat().coerceIn(28f, 92f)
    }

    private fun zoomToLogNorm(zoom: Float): Float {
        val clamped = zoom.coerceIn(minZoomRatio, maxZoomRatio)
        val denom = ln((maxZoomRatio / minZoomRatio).toDouble())
        if (denom <= 1e-6) {
            return 0f
        }
        return (ln((clamped / minZoomRatio).toDouble()) / denom).toFloat().coerceIn(0f, 1f)
    }

    private fun logNormToZoom(u: Float): Float {
        val clampedU = u.coerceIn(0f, 1f)
        val ratio = (maxZoomRatio / minZoomRatio).toDouble()
        return (minZoomRatio * exp(clampedU * ln(ratio))).toFloat()
            .coerceIn(minZoomRatio, maxZoomRatio)
    }

    private fun edgeFadeAlpha(deg: Float): Int {
        val absDeg = abs(deg)
        if (absDeg <= FADE_START_ANGLE_DEG) {
            return 255
        }
        val t = ((VISIBLE_HALF_ANGLE_DEG - absDeg) / (VISIBLE_HALF_ANGLE_DEG - FADE_START_ANGLE_DEG))
            .coerceIn(0f, 1f)
        return (t * 255).toInt()
    }

    private fun buildMajorStops(minZ: Float, maxZ: Float): List<Float> {
        val candidates = listOf(0.5f, 0.6f, 1f, 2f, 3f, 5f, 8f, 10f, 15f, 20f)
        val stops = mutableListOf(minZ)
        for (c in candidates) {
            if (c > minZ + 0.08f && c < maxZ - 0.08f) {
                if (stops.none { abs(it - c) < 0.08f }) {
                    stops.add(c)
                }
            }
        }
        if (stops.none { abs(it - maxZ) < 0.08f }) {
            stops.add(maxZ)
        }
        return stops.sorted()
    }

    private fun nearestStopIndex(zoom: Float): Int {
        var bestIdx = 0
        var bestDist = Float.MAX_VALUE
        for (i in majorStops.indices) {
            val d = abs(majorStops[i] - zoom)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun formatZoomLabel(zoom: Float): String {
        val rounded = (zoom * 10f).roundToInt() / 10f
        val formatted = if (rounded < 1f) {
            SUB_ONE_FORMATTER.format(rounded)
        } else {
            ZOOM_FORMATTER.format(rounded)
        }
        return "${formatted}x"
    }

    companion object {
        private const val ARC_RADIUS_WIDTH_FACTOR = 0.92f
        private const val VISIBLE_HALF_ANGLE_DEG = 29f
        private const val FADE_START_ANGLE_DEG = 19f
        private const val DEG_PER_LOG_UNIT = 26.0
        private const val DRAG_SENSITIVITY = 1.45f
        private const val TAP_ANGLE_TOLERANCE_DEG = 6.5f
        private const val MINOR_TICKS_PER_SEGMENT = 5

        private val DECIMAL_FORMAT_SYMBOLS = DecimalFormatSymbols(Locale.US)
        private val ZOOM_FORMATTER = DecimalFormat("0.#", DECIMAL_FORMAT_SYMBOLS)
        private val SUB_ONE_FORMATTER = DecimalFormat("0.#", DECIMAL_FORMAT_SYMBOLS)
    }
}
