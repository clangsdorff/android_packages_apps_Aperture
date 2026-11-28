/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.ImageView
import androidx.appcompat.widget.AppCompatImageView
import androidx.camera.view.PreviewView
import androidx.core.view.isVisible
import org.lineageos.aperture.ext.stackBlur

class PreviewBlurView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : AppCompatImageView(context, attrs, defStyleAttr) {
    var previewView: PreviewView? = null
    var backdropView: View? = null
    var outBlurView: ImageView? = null

    private var activeAnimator: Animator? = null
    private var flipAnimating = false
    private var pendingHide = false
    private var hideRunnable: Runnable? = null

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setRenderEffect(RenderEffect.createBlurEffect(RADIUS, RADIUS, Shader.TileMode.CLAMP))
        }
    }

    fun captureBlurredSnapshot(): Bitmap? {
        val bitmap = previewView?.takeUnless { it.height <= 0 || it.width <= 0 }?.bitmap
            ?: return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            bitmap
        } else {
            bitmap.stackBlur(RADIUS.toInt())
        }
    }

    fun freeze() {
        cancelRunningAnimations()
        val snapshot = captureBlurredSnapshot()
        if (snapshot != null) {
            setImageBitmap(snapshot)
        } else {
            setImageResource(android.R.color.black)
        }
        resetTransforms(this)
        alpha = 1f
        isVisible = true
        outBlurView?.isVisible = false
        backdropView?.isVisible = false
    }

    fun showBlurFade() {
        cancelRunningAnimations()
        val snapshot = captureBlurredSnapshot()
        if (snapshot != null) {
            setImageBitmap(snapshot)
        } else {
            setImageResource(android.R.color.black)
        }
        resetTransforms(this)
        alpha = 0f
        isVisible = true
        outBlurView?.isVisible = false
        backdropView?.isVisible = false

        activeAnimator = ObjectAnimator.ofFloat(this, View.ALPHA, 0f, 1f).apply {
            duration = DURATION_SHOW_BLUR_MS
            start()
        }
    }

    fun startCameraFlipTransition() {
        cancelRunningAnimations()
        val snapshot = captureBlurredSnapshot()
        val outView = outBlurView
        val backdrop = backdropView

        if (snapshot != null) {
            setImageBitmap(snapshot)
            outView?.setImageBitmap(snapshot)
        } else {
            setImageResource(android.R.color.black)
            outView?.setImageResource(android.R.color.black)
        }

        if (outView == null) {
            resetTransforms(this)
            alpha = 1f
            isVisible = true
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            outView.setRenderEffect(
                RenderEffect.createBlurEffect(RADIUS, RADIUS, Shader.TileMode.CLAMP)
            )
        }

        resetTransforms(this)
        alpha = 1f
        isVisible = true
        backdrop?.isVisible = true

        outView.scaleX = FLIP_SCALE_RATIO
        outView.scaleY = FLIP_SCALE_RATIO
        outView.rotationY = FLIP_END_ROTATION_DEG
        outView.alpha = 0f
        outView.isVisible = true

        flipAnimating = true
        pendingHide = false

        val beginSet = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(this@PreviewBlurView, View.SCALE_X, 1f, FLIP_SCALE_RATIO)
                    .setDuration(FLIP_PHASE_MS),
                ObjectAnimator.ofFloat(this@PreviewBlurView, View.SCALE_Y, 1f, FLIP_SCALE_RATIO)
                    .setDuration(FLIP_PHASE_MS),
                ObjectAnimator.ofFloat(this@PreviewBlurView, View.ROTATION_Y, 0f, FLIP_BEGIN_ROTATION_DEG)
                    .setDuration(FLIP_PHASE_MS),
                ObjectAnimator.ofFloat(this@PreviewBlurView, View.ALPHA, 1f, 0f).apply {
                    duration = FLIP_PHASE_MS
                    interpolator = FLIP_ALPHA_INTERPOLATOR
                },
            )
        }

        val endAlpha = ObjectAnimator.ofFloat(outView, View.ALPHA, 0f, 1f).apply {
            startDelay = FLIP_SECOND_DELAY_MS
            duration = FLIP_SECOND_ALPHA_MS
        }

        val endTransform = AnimatorSet().apply {
            startDelay = FLIP_SECOND_DELAY_MS
            playTogether(
                ObjectAnimator.ofFloat(outView, View.SCALE_X, FLIP_SCALE_RATIO, 1f)
                    .setDuration(FLIP_PHASE_MS),
                ObjectAnimator.ofFloat(outView, View.SCALE_Y, FLIP_SCALE_RATIO, 1f)
                    .setDuration(FLIP_PHASE_MS),
                ObjectAnimator.ofFloat(outView, View.ROTATION_Y, FLIP_END_ROTATION_DEG, 0f)
                    .setDuration(FLIP_PHASE_MS),
            )
        }

        activeAnimator = AnimatorSet().apply {
            playTogether(beginSet, endAlpha, endTransform)
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) {
                        return
                    }
                    flipAnimating = false
                    isVisible = false
                    resetTransforms(this@PreviewBlurView)
                    if (pendingHide) {
                        pendingHide = false
                        runHideFade(0L)
                    }
                }
            })
            start()
        }
    }

    fun hideBlur(delayMs: Long = UNBLUR_DELAY_MS) {
        if (!isVisible && outBlurView?.isVisible != true && backdropView?.isVisible != true) {
            return
        }
        if (flipAnimating) {
            pendingHide = true
            return
        }
        runHideFade(delayMs)
    }

    private fun runHideFade(delayMs: Long) {
        hideRunnable?.let { removeCallbacks(it) }
        val runnable = Runnable {
            hideRunnable = null
            activeAnimator?.cancel()

            val targets = mutableListOf<Animator>()
            if (isVisible) {
                targets.add(ObjectAnimator.ofFloat(this, View.ALPHA, alpha, 0f))
            }
            outBlurView?.takeIf { it.isVisible }?.let { outView ->
                targets.add(ObjectAnimator.ofFloat(outView, View.ALPHA, outView.alpha, 0f))
            }
            if (targets.isEmpty()) {
                hideAllImmediate()
                return@Runnable
            }
            activeAnimator = AnimatorSet().apply {
                duration = DURATION_HIDE_BLUR_MS
                playTogether(targets)
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false

                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (!cancelled) {
                            hideAllImmediate()
                        }
                    }
                })
                start()
            }
        }
        hideRunnable = runnable
        if (delayMs > 0L) {
            postDelayed(runnable, delayMs)
        } else {
            runnable.run()
        }
    }

    private fun cancelRunningAnimations() {
        hideRunnable?.let { removeCallbacks(it) }
        hideRunnable = null
        activeAnimator?.cancel()
        activeAnimator = null
        flipAnimating = false
        pendingHide = false
    }

    private fun hideAllImmediate() {
        isVisible = false
        resetTransforms(this)
        alpha = 1f
        outBlurView?.let {
            it.isVisible = false
            resetTransforms(it)
            it.alpha = 1f
        }
        backdropView?.isVisible = false
    }

    private fun resetTransforms(view: View) {
        view.scaleX = 1f
        view.scaleY = 1f
        view.rotationY = 0f
    }

    companion object {
        private const val RADIUS = 25f
        private const val DURATION_SHOW_BLUR_MS = 300L
        private const val DURATION_HIDE_BLUR_MS = 150L
        private const val UNBLUR_DELAY_MS = 80L
        private const val FLIP_PHASE_MS = 300L
        private const val FLIP_SECOND_DELAY_MS = 150L
        private const val FLIP_SECOND_ALPHA_MS = 150L
        private const val FLIP_SCALE_RATIO = 0.95f
        private const val FLIP_BEGIN_ROTATION_DEG = 3f
        private const val FLIP_END_ROTATION_DEG = -3f
        private val FLIP_ALPHA_INTERPOLATOR = PathInterpolator(0.33f, 0f, 0.67f, 1f)
    }
}
