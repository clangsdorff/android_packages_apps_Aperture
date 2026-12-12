/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.scale
import kotlin.math.min

/**
 * Luma histogram of the preview.
 */
class HistogramView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 255, 255, 255)
    }
    private val path = Path()
    private var bins = IntArray(0)

    fun setBins(bins: IntArray) {
        this.bins = bins
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (bins.isEmpty()) {
            return
        }

        // Ignore the clipped ends when scaling, they would flatten everything else
        val peak = (1 until bins.size - 1).maxOf { bins[it] }.coerceAtLeast(1)
        val step = width.toFloat() / (bins.size - 1)

        path.rewind()
        path.moveTo(0f, height.toFloat())
        bins.forEachIndexed { i, count ->
            path.lineTo(i * step, height - height * min(count.toFloat() / peak, 1f))
        }
        path.lineTo(width.toFloat(), height.toFloat())
        path.close()

        canvas.drawPath(path, paint)
    }

    companion object {
        private const val BINS = 64
        private const val SAMPLE_WIDTH = 96
        private const val SAMPLE_HEIGHT = 128

        fun computeBins(frame: Bitmap): IntArray {
            val sample = frame.scale(SAMPLE_WIDTH, SAMPLE_HEIGHT, false)
            val pixels = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)
            sample.getPixels(pixels, 0, SAMPLE_WIDTH, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT)

            if (sample !== frame) {
                sample.recycle()
            }

            val bins = IntArray(BINS)
            for (pixel in pixels) {
                // The letterbox around the preview is transparent
                if (Color.alpha(pixel) == 0) {
                    continue
                }
                val luma = (Color.red(pixel) * 299 +
                        Color.green(pixel) * 587 +
                        Color.blue(pixel) * 114) / 1000
                bins[luma * BINS / 256]++
            }
            return bins
        }
    }
}
