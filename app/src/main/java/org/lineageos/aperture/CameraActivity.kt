/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.ClipData
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.ColorDrawable
import android.icu.text.DecimalFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.ExperimentalZeroShutterLag
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.MirrorMode
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.ScreenFlashView
import androidx.camera.viewfinder.core.ZoomGestureDetector
import androidx.cardview.widget.CardView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.children
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil3.load
import coil3.request.crossfade
import coil3.request.error
import coil3.request.fallback
import coil3.size.Scale
import coil3.video.VideoFrameDecoder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lineageos.aperture.ext.camera2CameraControl
import org.lineageos.aperture.ext.flashMode
import org.lineageos.aperture.ext.mapToRange
import org.lineageos.aperture.ext.px
import org.lineageos.aperture.ext.scale
import org.lineageos.aperture.ext.setAeLock
import org.lineageos.aperture.ext.setColorCorrectionAberrationMode
import org.lineageos.aperture.ext.setDistortionCorrectionMode
import org.lineageos.aperture.ext.setEdgeMode
import org.lineageos.aperture.ext.setFrameRate
import org.lineageos.aperture.ext.hideToTop
import org.lineageos.aperture.ext.setHotPixelMode
import org.lineageos.aperture.ext.setNoiseReductionMode
import org.lineageos.aperture.ext.setPadding
import org.lineageos.aperture.ext.setShadingMode
import org.lineageos.aperture.ext.setVideoStabilizationMode
import org.lineageos.aperture.ext.slideFromTop
import org.lineageos.aperture.ext.smoothRotate
import kotlin.math.roundToInt
import org.lineageos.aperture.ext.transform
import org.lineageos.aperture.ext.updateBarsVisibility
import org.lineageos.aperture.models.AssistantIntent
import org.lineageos.aperture.models.CameraConfiguration
import org.lineageos.aperture.models.CameraFacing
import org.lineageos.aperture.models.CameraMode
import org.lineageos.aperture.models.CameraState
import org.lineageos.aperture.models.Event
import org.lineageos.aperture.models.FlashMode
import org.lineageos.aperture.models.GestureAction
import org.lineageos.aperture.models.GridMode
import org.lineageos.aperture.models.HardwareKey
import org.lineageos.aperture.models.MediaType
import org.lineageos.aperture.models.Permission
import org.lineageos.aperture.models.PermissionState
import org.lineageos.aperture.models.PhotoOutputFormat
import org.lineageos.aperture.models.Rotation
import org.lineageos.aperture.models.ThermalStatus
import org.lineageos.aperture.models.TimerMode
import org.lineageos.aperture.models.VideoDynamicRange
import org.lineageos.aperture.models.VideoMirrorMode
import org.lineageos.aperture.models.VideoStabilizationMode
import org.lineageos.aperture.ui.dialogs.LocationPermissionsDialog
import org.lineageos.aperture.ui.dialogs.QrBottomSheetDialog
import org.lineageos.aperture.ui.views.ArcZoomView
import org.lineageos.aperture.ui.views.CameraModeSelectorLayout
import org.lineageos.aperture.ui.views.CapturePreviewLayout
import org.lineageos.aperture.ui.views.CountDownView
import org.lineageos.aperture.ui.views.FocusOverlayView
import org.lineageos.aperture.ui.views.GridView
import org.lineageos.aperture.ui.views.IslandView
import org.lineageos.aperture.ui.views.LensSelectorLayout
import org.lineageos.aperture.ui.views.LevelerView
import org.lineageos.aperture.ui.views.PreviewBlurView
import org.lineageos.aperture.ui.views.ShutterButtonView
import org.lineageos.aperture.ui.views.VerticalSlider
import org.lineageos.aperture.utils.ExifUtils
import org.lineageos.aperture.utils.GoogleLensUtils
import org.lineageos.aperture.utils.PermissionsManager
import org.lineageos.aperture.utils.ShortcutsUtils
import org.lineageos.aperture.viewmodels.CameraViewModel
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.reflect.safeCast
import androidx.camera.core.CameraState as CameraXCameraState

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class, ExperimentalZeroShutterLag::class)
open class CameraActivity : AppCompatActivity(R.layout.activity_camera) {
    // View models
    private val viewModel by viewModels<CameraViewModel>()

    // Views
    private val aeAfLockBanner by lazy { findViewById<TextView>(R.id.aeAfLockBanner) }
    private val aspectRatioButton by lazy { findViewById<Button>(R.id.aspectRatioButton) }
    private val bigCenterHudLayout by lazy { findViewById<LinearLayout>(R.id.bigCenterHudLayout) }
    private val bottomControlsContainer by lazy { findViewById<LinearLayout>(R.id.bottomControlsContainer) }
    private val centerBigText by lazy { findViewById<TextView>(R.id.centerBigText) }
    private val highResolutionButton by lazy { findViewById<TextView>(R.id.highResolutionButton) }
    private val cameraModeSelectorLayout by lazy { findViewById<CameraModeSelectorLayout>(R.id.cameraModeSelectorLayout) }
    private val captureFlyThumbnail by lazy { findViewById<CardView>(R.id.captureFlyThumbnail) }
    private val captureFlyThumbnailImage by lazy { findViewById<ImageView>(R.id.captureFlyThumbnailImage) }
    private val capturePreviewLayout by lazy { findViewById<CapturePreviewLayout>(R.id.capturePreviewLayout) }
    private val countDownView by lazy { findViewById<CountDownView>(R.id.countDownView) }
    private val effectButton by lazy { findViewById<Button>(R.id.effectButton) }
    private val exposureLevel by lazy { findViewById<VerticalSlider>(R.id.exposureLevel) }
    private val flashButton by lazy { findViewById<ImageButton>(R.id.flashButton) }
    private val flipCameraButton by lazy { findViewById<ImageButton>(R.id.flipCameraButton) }
    private val focusOverlayView by lazy { findViewById<FocusOverlayView>(R.id.focusOverlayView) }
    private val galleryButtonCardView by lazy { findViewById<CardView>(R.id.galleryButtonCardView) }
    private val galleryButtonIconImageView by lazy { findViewById<ImageView>(R.id.galleryButtonIconImageView) }
    private val galleryButtonPreviewImageView by lazy { findViewById<ImageView>(R.id.galleryButtonPreviewImageView) }
    private val googleLensButton by lazy { findViewById<ImageButton>(R.id.googleLensButton) }
    private val gridButton by lazy { findViewById<Button>(R.id.gridButton) }
    private val gridView by lazy { findViewById<GridView>(R.id.gridView) }
    private val islandView by lazy { findViewById<IslandView>(R.id.islandView) }
    private val lensSelectorLayout by lazy { findViewById<LensSelectorLayout>(R.id.lensSelectorLayout) }
    private val levelerView by lazy { findViewById<LevelerView>(R.id.levelerView) }
    private val mainLayout by lazy { findViewById<ConstraintLayout>(R.id.mainLayout) }
    private val primaryBarLayout by lazy { findViewById<ConstraintLayout>(R.id.primaryBarLayout) }
    private val micButton by lazy { findViewById<Button>(R.id.micButton) }
    private val previewBlurBackdrop by lazy { findViewById<View>(R.id.previewBlurBackdrop) }
    private val previewBlurView by lazy { findViewById<PreviewBlurView>(R.id.previewBlurView) }
    private val previewBlurViewOut by lazy { findViewById<ImageView>(R.id.previewBlurViewOut) }
    private val quickOptionsButton by lazy { findViewById<ImageButton>(R.id.quickOptionsButton) }
    private val rightBigText by lazy { findViewById<TextView>(R.id.rightBigText) }
    private val screenFlashView by lazy { findViewById<ScreenFlashView>(R.id.screenFlashView) }
    private val secondaryTopBarLayout by lazy { findViewById<HorizontalScrollView>(R.id.secondaryTopBarLayout) }
    private val settingsButton by lazy { findViewById<ImageButton>(R.id.settingsButton) }
    private val shutterButton by lazy { findViewById<ShutterButtonView>(R.id.shutterButton) }
    private val timerButton by lazy { findViewById<Button>(R.id.timerButton) }
    private val topBarLayout by lazy { findViewById<LinearLayout>(R.id.topBarLayout) }
    private val videoFrameRateButton by lazy { findViewById<Button>(R.id.videoFrameRateButton) }
    private val videoFrameRateQuickButton by lazy { findViewById<TextView>(R.id.videoFrameRateQuickButton) }
    private val videoQualityButton by lazy { findViewById<Button>(R.id.videoQualityButton) }
    private val videoQualityQuickButton by lazy { findViewById<TextView>(R.id.videoQualityQuickButton) }
    private val videoQuickControlsLayout by lazy { findViewById<LinearLayout>(R.id.videoQuickControlsLayout) }
    private val videoRecordingStateButton by lazy { findViewById<ImageButton>(R.id.videoRecordingStateButton) }
    private val videoDynamicRangeButton by lazy { findViewById<Button>(R.id.videoDynamicRangeButton) }
    private val viewFinder by lazy { findViewById<PreviewView>(R.id.viewFinder) }
    private val viewFinderFocus by lazy { findViewById<ImageView>(R.id.viewFinderFocus) }
    private val arcZoomView by lazy { findViewById<ArcZoomView>(R.id.arcZoomView) }

    // System services
    private val keyguardManager by lazy { getSystemService(KeyguardManager::class.java) }


    private var currentEvRange: ClosedRange<Int> = 0..0
    private var currentEvLevel: Float = 0.5f

    /**
     * The currently shown URI.
     */
    private var galleryButtonUri: Uri? = null

    /**
     * Medias captured from secure activity will be stored here
     * NOTE: Order is important, the first element is the newest one.
     */
    private val secureMediaUris = ArrayDeque<Uri>()

    // QR
    private val qrBottomSheetDialog by lazy { QrBottomSheetDialog(this) }
    private val isGoogleLensAvailable by lazy { GoogleLensUtils.isGoogleLensAvailable(this) }

    private var viewFinderTouchEvent: MotionEvent? = null
    private var viewFinderDownX = 0f
    private var viewFinderDownY = 0f
    private var viewFinderDownTime = 0L
    private var viewFinderMultiTouch = false
    private var viewFinderSwipeConsumed = false
    private var viewFinderLongPressConsumed = false
    private var aeAfMeteringRequest = 0
    private var aeAfMetering = false
    private var pendingCameraFlipTransition = false
    private var boundCameraConfiguration: CameraConfiguration? = null
    private var lastUnbindElapsedMs = 0L
    private var flipButtonAnimator: Animator? = null
    private val gestureDetector by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                viewFinderTouchEvent = e
                return false
            }

            override fun onLongPress(e: MotionEvent) {
                if (viewFinderMultiTouch || viewFinderSwipeConsumed ||
                    handler.hasMessages(MSG_ON_PINCH_TO_ZOOM) ||
                    viewModel.cameraMode.value == CameraMode.QR
                ) {
                    return
                }
                viewFinderLongPressConsumed = true
                lockAeAfAt(e.x, e.y)
            }

            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float
            ): Boolean {
                val start = e1 ?: return false
                if (viewFinderMultiTouch || viewFinderSwipeConsumed ||
                    handler.hasMessages(MSG_ON_PINCH_TO_ZOOM)
                ) {
                    return false
                }
                val elapsed = e2.eventTime - start.eventTime
                val dx = e2.x - start.x
                val dy = e2.y - start.y
                val minFlingPx = 25f * resources.displayMetrics.density
                if (elapsed < 500L && abs(dx) > minFlingPx &&
                    abs(velocityX) >= abs(velocityY) && abs(dx) > abs(dy) * 1.15f
                ) {
                    viewFinderSwipeConsumed = true
                    if (dx > 0f) {
                        viewModel.previousUiMode()
                    } else {
                        viewModel.nextUiMode()
                    }
                    return true
                }
                return false
            }
        })
    }
    private val zoomGestureDetector by lazy {
        ZoomGestureDetector(this) {
            when (it) {
                is ZoomGestureDetector.ZoomEvent.Begin -> {
                    zoomGestureDetectorIsInProgress = true
                    if (!viewModel.isZoomLocked.value) {
                        showArcZoomSlider(autoHide = false)
                        viewModel.zoomState.value?.let { z ->
                            showZoomHud(z.zoomRatio, autoHide = false)
                        }
                    }
                }

                is ZoomGestureDetector.ZoomEvent.Move -> {
                    if (!viewModel.isZoomLocked.value) {
                        viewModel.cameraController.onPinchToZoom(it.incrementalScaleFactor)
                        handler.removeMessages(MSG_ON_PINCH_TO_ZOOM)
                        handler.sendMessageDelayed(
                            handler.obtainMessage(MSG_ON_PINCH_TO_ZOOM), 500
                        )
                    }
                }

                is ZoomGestureDetector.ZoomEvent.End -> {
                    zoomGestureDetectorIsInProgress = false
                    if (!viewModel.isBurstCapturing.value) {
                        hideBigCenterHud()
                    }
                    scheduleHideArcZoomSlider()
                }
            }
            true
        }
    }
    private var zoomGestureDetectorIsInProgress = false
    private var lastObservedZoomRatio: Float? = null
    private var shutterLongPressTriggered = false
    private var volumeShutterConsumedOnDown = false
    private var volumeKeyZoomActive = false
    private var thumbnailFlyAnimator: Animator? = null
    private var galleryPopAnimator: Animator? = null

    private val handler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            super.handleMessage(msg)
            when (msg.what) {
                MSG_HIDE_ZOOM_SLIDER -> {
                    if (!arcZoomView.isUserDragging && !zoomGestureDetectorIsInProgress) {
                        hideArcZoomSlider()
                    }
                }

                MSG_HIDE_FOCUS_RING -> {
                    viewFinderFocus.isVisible = false
                }

                MSG_HIDE_EXPOSURE_SLIDER -> {
                    exposureLevel.isVisible = false
                }

                MSG_SHUTTER_LONG_PRESS -> {
                    if (viewModel.startBurstCapture()) {
                        shutterLongPressTriggered = true
                        shutterButton.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                }

                MSG_HIDE_BIG_HUD -> {
                    hideBigCenterHud()
                }

            }
        }
    }

    // Permissions
    private val permissionsManager = PermissionsManager(this)

    private val locationPermissionsDialog by lazy {
        LocationPermissionsDialog(this).also {
            it.onResultCallback = { result ->
                if (result) {
                    lifecycleScope.launch {
                        val permissionState = permissionsManager.requestPermission(
                            Permission.LOCATION
                        )
                        viewModel.setSaveLocation(permissionState == PermissionState.GRANTED)
                    }
                } else {
                    viewModel.setSaveLocation(false)
                }
            }
        }
    }

    private val forceTorchSnackbar by lazy {
        Snackbar.make(
            bottomControlsContainer, R.string.force_torch_help, Snackbar.LENGTH_INDEFINITE
        )
            .setAnchorView(bottomControlsContainer)
            .setAction(android.R.string.ok) {
                viewModel.setForceModeHelpShown(true)
            }
    }

    enum class ShutterAnimation(val resourceId: Int) {
        InitPhoto(R.drawable.avd_photo_capture),
        InitVideo(R.drawable.avd_mode_video_photo),

        PhotoCapture(R.drawable.avd_photo_capture),
        PhotoToVideo(R.drawable.avd_mode_photo_video),

        VideoToPhoto(R.drawable.avd_mode_video_photo),
        VideoStart(R.drawable.avd_video_start),
        VideoEnd(R.drawable.avd_video_end),
    }

    enum class VideoRecordingStateAnimation(val resourceId: Int) {
        Init(R.drawable.avd_video_recording_pause),
        ResumeToPause(R.drawable.avd_video_recording_pause),
        PauseToResume(R.drawable.avd_video_recording_resume),
    }

    private val intentActions = mapOf(
        // Intents
        MediaStore.ACTION_IMAGE_CAPTURE to {
            viewModel.initialCameraMode = CameraMode.PHOTO
            viewModel.inSingleCaptureMode.value = true
        },
        MediaStore.ACTION_IMAGE_CAPTURE_SECURE to {
            viewModel.initialCameraMode = CameraMode.PHOTO
            viewModel.inSingleCaptureMode.value = true
        },
        MediaStore.ACTION_VIDEO_CAPTURE to {
            viewModel.initialCameraMode = CameraMode.VIDEO
            viewModel.inSingleCaptureMode.value = true
        },
        MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA to {
            viewModel.initialCameraMode = CameraMode.PHOTO
        },
        MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE to {
            viewModel.initialCameraMode = CameraMode.PHOTO
        },
        MediaStore.INTENT_ACTION_VIDEO_CAMERA to {
            viewModel.initialCameraMode = CameraMode.VIDEO
        },

        // Shortcuts
        ShortcutsUtils.SHORTCUT_ID_SELFIE to {
            viewModel.initialCameraMode = CameraMode.PHOTO
            viewModel.initialCameraFacing = CameraFacing.FRONT
        },
        ShortcutsUtils.SHORTCUT_ID_VIDEO to {
            viewModel.initialCameraMode = CameraMode.VIDEO
            viewModel.initialCameraFacing = CameraFacing.BACK
        },
        ShortcutsUtils.SHORTCUT_ID_QR to {
            viewModel.initialCameraMode = CameraMode.QR
        },
    )
    private val assistantIntent
        get() = AssistantIntent.fromIntent(intent)
    private val launchedViaVoiceIntent
        get() = isVoiceInteractionRoot && intent.hasCategory(Intent.CATEGORY_VOICE)

    @Suppress("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Enable edge-to-edge
        enableEdgeToEdge()

        // Hide the status bars
        window.updateBarsVisibility(
            WindowInsetsControllerCompat.BEHAVIOR_DEFAULT,
            statusBars = false,
        )

        // Force dark navigation bar
        WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightNavigationBars = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
            && keyguardManager.isKeyguardLocked
        ) {
            setShowWhenLocked(true)

            @Suppress("SourceLockedOrientationActivity")
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        // Register shortcuts
        ShortcutsUtils.registerShortcuts(this)

        // Initialize initial camera mode
        overrideInitialCameraMode()?.let {
            viewModel.initialCameraMode = it
        }

        // Handle intent
        intent.action?.let {
            intentActions[it]?.invoke()
        }

        // Handle assistant intent
        assistantIntent?.useFrontCamera?.let {
            viewModel.initialCameraFacing = if (it) {
                CameraFacing.FRONT
            } else {
                CameraFacing.BACK
            }
        }

        // Setup window insets
        ViewCompat.setOnApplyWindowInsetsListener(mainLayout) { _, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val systemBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())

            topBarLayout.setPadding(
                16.px + insets.left,
                8.px + insets.top,
                16.px + insets.right,
                8.px,
            )

            bottomControlsContainer.setPadding(
                systemBars.left,
                8.px,
                systemBars.right,
                systemBars.bottom,
            )

            capturePreviewLayout.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = systemBars.bottom
                leftMargin = systemBars.left
                rightMargin = systemBars.right
            }

            windowInsets
        }

        // Set secondary top bar button callbacks
        aspectRatioButton.setOnClickListener { viewModel.cyclePhotoAspectRatio() }
        highResolutionButton.setOnClickListener { viewModel.togglePhotoHighResolution() }
        videoQualityButton.setOnClickListener { viewModel.cycleVideoQuality() }
        videoFrameRateButton.setOnClickListener { viewModel.cycleVideoFrameRate() }
        videoDynamicRangeButton.setOnClickListener { viewModel.cycleVideoDynamicRange() }
        effectButton.setOnClickListener { viewModel.cycleExtensionMode() }
        gridButton.setOnClickListener { viewModel.cycleGridMode() }
        timerButton.setOnClickListener { viewModel.toggleTimerMode() }
        micButton.setOnClickListener { viewModel.toggleVideoMicrophoneEnabled() }
        settingsButton.setOnClickListener { openSettings() }

        videoQualityQuickButton.setOnClickListener { viewModel.cycleVideoQuality() }
        videoFrameRateQuickButton.setOnClickListener { viewModel.cycleVideoFrameRate() }
        quickOptionsButton.setOnClickListener {
            secondaryTopBarLayout.slideFromTop()
        }
        googleLensButton.setOnClickListener {
            dismissKeyguardAndRun {
                GoogleLensUtils.launchGoogleLens(this)
            }
        }
        flashButton.setOnClickListener { viewModel.cycleFlashMode(false) }
        flashButton.setOnLongClickListener { viewModel.cycleFlashMode(true) }

        // Observe manual focus
        viewFinder.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    viewFinderDownX = event.x
                    viewFinderDownY = event.y
                    viewFinderDownTime = event.eventTime
                    viewFinderMultiTouch = false
                    viewFinderSwipeConsumed = false
                    viewFinderLongPressConsumed = false
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    viewFinderMultiTouch = true
                }
            }
            if (zoomGestureDetector.onTouchEvent(event) && zoomGestureDetectorIsInProgress) {
                return@setOnTouchListener true
            }
            if (gestureDetector.onTouchEvent(event)) {
                return@setOnTouchListener true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (!viewFinderMultiTouch &&
                        !viewFinderSwipeConsumed &&
                        !viewFinderLongPressConsumed &&
                        !handler.hasMessages(MSG_ON_PINCH_TO_ZOOM)
                    ) {
                        val dx = event.x - viewFinderDownX
                        val dy = event.y - viewFinderDownY
                        val dragThresholdPx = 60f * resources.displayMetrics.density
                        if (abs(dx) > dragThresholdPx && abs(dx) > abs(dy) * 1.25f) {
                            viewFinderSwipeConsumed = true
                            if (dx > 0f) {
                                viewModel.previousUiMode()
                            } else {
                                viewModel.nextUiMode()
                            }
                            return@setOnTouchListener true
                        }
                    }
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    val consumed = viewFinderSwipeConsumed || viewFinderLongPressConsumed
                    viewFinderSwipeConsumed = false
                    viewFinderLongPressConsumed = false
                    viewFinderMultiTouch = false
                    if (consumed) {
                        return@setOnTouchListener true
                    }
                }
            }
            return@setOnTouchListener viewFinderSwipeConsumed || viewFinderLongPressConsumed
        }
        viewFinder.setOnClickListener {
            if (countDownView.cancelCountDown()) {
                viewModel.cameraState.value = CameraState.IDLE
                if (viewModel.cameraMode.value == CameraMode.VIDEO) {
                    startShutterAnimation(ShutterAnimation.VideoEnd)
                }
                return@setOnClickListener
            }
            if (viewModel.aeAfLocked.value) {
                viewModel.setAeAfLocked(false)
            }
            viewModel.setExposureCompensationLevel(0.5f)

            secondaryTopBarLayout.hideToTop()
            hideArcZoomSlider()
        }

        countDownView.onTickCallback = {
            viewModel.cameraSoundsUtils.playTimerTick()
        }

        focusOverlayView.onEvProgressChanged = { progress ->
            viewModel.setExposureCompensationLevel(progress)
        }

        // Observe preview stream state
        viewFinder.previewStreamState.observe(this) {
            when (it) {
                PreviewView.StreamState.STREAMING -> {
                    // Show grid
                    gridView.alpha = 1f
                    gridView.previewView = viewFinder

                    // Hide preview blur
                    previewBlurView.hideBlur()

                    // Issue capture if requested via assistant
                    if ((launchedViaVoiceIntent || assistantIntent?.cameraOpenOnly != null)
                        && assistantIntent?.cameraOpenOnly != true
                    ) {
                        shutterButton.performClick()
                    }
                }

                else -> {}
            }
        }

        arcZoomView.onZoomRatioChangedByUser = { zoomRatio ->
            if (!viewModel.isZoomLocked.value) {
                viewModel.cameraController.setZoomRatio(zoomRatio)
                showZoomHud(zoomRatio, autoHide = false)
            }
        }
        arcZoomView.onZoomStopSelected = { zoomRatio ->
            if (!viewModel.isZoomLocked.value) {
                viewModel.smoothZoom(zoomRatio)
                showZoomHud(zoomRatio, autoHide = true)
                scheduleHideArcZoomSlider()
            }
        }
        arcZoomView.onInteractionChanged = { active ->
            if (active) {
                handler.removeMessages(MSG_HIDE_ZOOM_SLIDER)
                viewModel.zoomState.value?.let { z ->
                    showZoomHud(z.zoomRatio, autoHide = false)
                }
            } else {
                if (!viewModel.isBurstCapturing.value) {
                    hideBigCenterHud()
                }
                scheduleHideArcZoomSlider()
            }
        }

        // Set expose level callback & text formatter
        exposureLevel.onProgressChangedByUser = {
            viewModel.setExposureCompensationLevel(it)

            handler.removeMessages(MSG_HIDE_EXPOSURE_SLIDER)
            handler.sendMessageDelayed(handler.obtainMessage(MSG_HIDE_EXPOSURE_SLIDER), 2000)
        }

        // Set primary bar button callbacks
        flipCameraButton.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (v.isEnabled) {
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        flipButtonAnimator?.cancel()
                        flipButtonAnimator = AnimatorSet().apply {
                            duration = 100L
                            interpolator = SHARP_INTERPOLATOR
                            playTogether(
                                ObjectAnimator.ofFloat(v, View.SCALE_X, v.scaleX, 0.9f),
                                ObjectAnimator.ofFloat(v, View.SCALE_Y, v.scaleY, 0.9f),
                            )
                            start()
                        }
                    }
                }

                MotionEvent.ACTION_CANCEL -> {
                    flipButtonAnimator?.cancel()
                    flipButtonAnimator = AnimatorSet().apply {
                        duration = 100L
                        interpolator = SHARP_INTERPOLATOR
                        playTogether(
                            ObjectAnimator.ofFloat(v, View.SCALE_X, v.scaleX, 1f),
                            ObjectAnimator.ofFloat(v, View.SCALE_Y, v.scaleY, 1f),
                        )
                        start()
                    }
                }
            }
            false
        }
        flipCameraButton.setOnClickListener {
            pendingCameraFlipTransition = true
            if (!viewModel.flipCamera()) {
                pendingCameraFlipTransition = false
            }
        }

        videoRecordingStateButton.setOnClickListener {
            viewModel.onVideoRecordingStateButtonPress()
        }

        shutterButton.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    shutterLongPressTriggered = false
                    if (v.isEnabled) {
                        shutterButton.animatePressDown()
                        if (viewModel.canBurstCapture()) {
                            handler.removeMessages(MSG_SHUTTER_LONG_PRESS)
                            handler.sendEmptyMessageDelayed(
                                MSG_SHUTTER_LONG_PRESS,
                                SHUTTER_LONG_PRESS_MS,
                            )
                        }
                    }
                }

                MotionEvent.ACTION_MOVE -> {
                    val inside = event.x >= 0f && event.x <= v.width &&
                            event.y >= 0f && event.y <= v.height
                    if (!inside && !shutterLongPressTriggered) {
                        handler.removeMessages(MSG_SHUTTER_LONG_PRESS)
                        shutterButton.animatePressRelease()
                    }
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeMessages(MSG_SHUTTER_LONG_PRESS)
                    shutterButton.animatePressRelease()
                    if (shutterLongPressTriggered) {
                        shutterLongPressTriggered = false
                        viewModel.stopBurstCapture()
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }

        shutterButton.setOnClickListener {
            // Shutter animation
            when (viewModel.cameraMode.value) {
                CameraMode.PHOTO, CameraMode.MACRO -> {
                    if (countDownView.cancelCountDown()) {
                        viewModel.cameraState.value = CameraState.IDLE
                        return@setOnClickListener
                    }
                    startShutterAnimation(ShutterAnimation.PhotoCapture)
                }

                CameraMode.VIDEO -> {
                    if (countDownView.cancelCountDown()) {
                        viewModel.cameraState.value = CameraState.IDLE
                        startShutterAnimation(ShutterAnimation.VideoEnd)
                        return@setOnClickListener
                    }
                    if (viewModel.cameraState.value == CameraState.IDLE) {
                        startShutterAnimation(ShutterAnimation.VideoStart)
                    }
                }

                else -> {}
            }

            startTimerAndRun {
                when (viewModel.cameraMode.value) {
                    CameraMode.PHOTO, CameraMode.MACRO -> viewModel.takePhoto()
                    CameraMode.VIDEO -> viewModel.captureVideo()
                    else -> {}
                }
            }
        }

        galleryButtonCardView.setOnClickListener { openGallery() }

        // Set lens switching callback
        lensSelectorLayout.onCameraChangeCallback = {
            viewModel.selectCamera(it)
        }
        lensSelectorLayout.onZoomRatioChangeCallback = {
            viewModel.smoothZoom(it)
            showZoomHud(it, autoHide = true)
        }
        lensSelectorLayout.onActiveZoomTapCallback = {
            val zoomState = viewModel.zoomState.value
            if (!viewModel.isZoomLocked.value &&
                zoomState != null &&
                zoomState.minZoomRatio != zoomState.maxZoomRatio
            ) {
                val targetZoom = if (abs(zoomState.zoomRatio - 1f) <= 0.1f) {
                    2f.coerceAtMost(zoomState.maxZoomRatio)
                } else {
                    1f
                }
                lensSelectorLayout.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                viewModel.smoothZoom(targetZoom)
                showZoomHud(targetZoom, autoHide = true)
                if (arcZoomView.isVisible) {
                    scheduleHideArcZoomSlider()
                }
            }
        }
        lensSelectorLayout.onZoomDragStartCallback = {
            val zoomState = viewModel.zoomState.value
            if (!viewModel.isZoomLocked.value &&
                zoomState != null &&
                zoomState.minZoomRatio != zoomState.maxZoomRatio
            ) {
                showArcZoomSlider(autoHide = false)
                arcZoomView.beginExternalDrag()
                showZoomHud(zoomState.zoomRatio, autoHide = false)
            }
        }
        lensSelectorLayout.onZoomDragMoveCallback = { dx ->
            arcZoomView.onExternalDragBy(dx)
        }
        lensSelectorLayout.onZoomDragEndCallback = {
            arcZoomView.endExternalDrag()
        }

        // Set capture preview callback
        capturePreviewLayout.onChoiceCallback = { input ->
            when (input) {
                null -> {
                    capturePreviewLayout.isVisible = false
                }

                is InputStream,
                is Uri -> sendIntentResultAndExit(input)

                else -> throw Exception("Invalid input")
            }
        }

        // Set mode selector callback
        cameraModeSelectorLayout.onUiModeSelectedCallback = {
            viewModel.selectUiMode(it)
        }
        cameraModeSelectorLayout.onModeTickCallback = {
            viewModel.cameraSoundsUtils.playModeGearSlide()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    countDownView.cancelCountDown() -> {
                        viewModel.cameraState.value = CameraState.IDLE
                        if (viewModel.cameraMode.value == CameraMode.VIDEO) {
                            startShutterAnimation(ShutterAnimation.VideoEnd)
                        }
                    }

                    capturePreviewLayout.isVisible -> {
                        capturePreviewLayout.isVisible = false
                    }

                    secondaryTopBarLayout.isVisible -> {
                        secondaryTopBarLayout.hideToTop()
                    }

                    arcZoomView.isVisible -> {
                        hideArcZoomSlider()
                    }

                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        // Bind viewfinder and preview blur view
        previewBlurView.previewView = viewFinder
        previewBlurView.backdropView = previewBlurBackdrop
        previewBlurView.outBlurView = previewBlurViewOut

        // Observe QR dialog dismiss
        qrBottomSheetDialog.setOnDismissListener {
            viewModel.onQrDialogDismissed()
        }

        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                permissionsManager.withPermissionGranted(Permission.CAMERA) {
                    loadData()
                }
            }
        }

        // Also collect location
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                permissionsManager.withPermissionGranted(Permission.LOCATION) {
                    viewModel.location.collect()
                }
            }
        }

        // Check for permissions
        lifecycleScope.launch {
            permissionsManager.permissionStateFlow(
                Permission.CAMERA
            ).collectLatest { permissionState ->
                if (permissionState != PermissionState.GRANTED) {
                    when (permissionsManager.requestPermission(Permission.CAMERA)) {
                        PermissionState.GRANTED -> {
                            // This is a good time to ask the user for location permissions
                            if (viewModel.saveLocation.value == null) {
                                locationPermissionsDialog.show()
                            }
                        }

                        else -> {
                            Toast.makeText(
                                this@CameraActivity,
                                R.string.app_permissions_toast,
                                Toast.LENGTH_LONG,
                            ).show()
                            finish()
                        }
                    }
                }
            }
        }

        // Initialize stuff after camera permissions are granted
        lifecycleScope.launch {
            queueSetupWithCameraPermissions()
        }
    }

    override fun onPause() {
        handler.removeMessages(MSG_SHUTTER_LONG_PRESS)
        shutterLongPressTriggered = false
        shutterButton.animatePressRelease()
        viewModel.stopBurstCapture()
        super.onPause()
    }

    override fun onDestroy() {
        // Detach CameraController from ScreenFlashView
        screenFlashView.setController(null)

        // Detach CameraController from PreviewView
        viewFinder.controller = null

        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?) = when (capturePreviewLayout.isVisible) {
        true -> super.onKeyDown(keyCode, event)
        false -> handleHardwareKeyDown(keyCode, event) ?: super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?) = when (capturePreviewLayout.isVisible) {
        true -> super.onKeyUp(keyCode, event)
        false -> handleHardwareKeyUp(keyCode, event) ?: super.onKeyUp(keyCode, event)
    }

    /**
     * This is a method that can be overridden to set the initial camera mode and facing.
     * It's gonna have priority over shared preferences and intents.
     */
    protected open fun overrideInitialCameraMode(): CameraMode? = null

    private fun CoroutineScope.loadData() {
        launch {
            viewModel.event.collect { event ->
                when (event) {
                    is Event.NoCamera -> noCamera()

                    is Event.ShowForceTorchHelp -> if (!forceTorchSnackbar.isShownOrQueued) {
                        forceTorchSnackbar.show()
                    }

                    is Event.FlipCameraAnimation -> {
                        playFlipCameraButtonAnimation()
                    }

                    is Event.PhotoCaptureStatus -> when (event) {
                        is Event.PhotoCaptureStatus.CaptureStarted -> {
                            if (!viewModel.isBurstCapturing.value) {
                                if (!viewModel.inSingleCaptureMode.value) {
                                    playCaptureFlyToGalleryAnimation()
                                }
                                viewFinder.foreground = ColorDrawable(Color.BLACK)
                                ValueAnimator.ofInt(190, 0).apply {
                                    duration = 60L
                                    interpolator = AccelerateInterpolator()
                                    addUpdateListener { anim ->
                                        viewFinder.foreground?.alpha = anim.animatedValue as Int
                                    }
                                    addListener(object : AnimatorListenerAdapter() {
                                        override fun onAnimationEnd(animation: Animator) {
                                            viewFinder.foreground = null
                                        }
                                    })
                                }.start()
                            }
                        }

                        is Event.PhotoCaptureStatus.ImageSaved -> {
                            if (!viewModel.inSingleCaptureMode.value) {
                                onCapturedMedia(event.output.savedUri)
                            } else {
                                event.output.savedUri?.let {
                                    openCapturePreview(it, MediaType.PHOTO)
                                }
                                event.photoOutputStream?.use {
                                    openCapturePreview(
                                        ByteArrayInputStream(
                                            event.photoOutputStream.toByteArray()
                                        )
                                    )
                                }
                            }
                        }

                        is Event.PhotoCaptureStatus.Error -> {
                            // Do nothing
                        }
                    }
                }
            }
        }

        launch {
            viewModel.cameraConfiguration.collectLatest { cameraConfiguration ->
                bindCameraUseCases(cameraConfiguration)
            }
        }

        launch {
            viewModel.cameraMode.collectLatest { cameraMode ->
                // Hide secondary top bar
                secondaryTopBarLayout.isVisible = false
                // Update secondary top bar buttons
                aspectRatioButton.isVisible = cameraMode != CameraMode.VIDEO
                videoQualityButton.isVisible = cameraMode == CameraMode.VIDEO
                videoFrameRateButton.isVisible = cameraMode == CameraMode.VIDEO
                videoDynamicRangeButton.isVisible = cameraMode == CameraMode.VIDEO
                micButton.isVisible = cameraMode == CameraMode.VIDEO

                // Update top bar buttons
                videoQuickControlsLayout.isVisible = cameraMode == CameraMode.VIDEO
                quickOptionsButton.isVisible = cameraMode != CameraMode.QR
                googleLensButton.isVisible = cameraMode == CameraMode.QR && isGoogleLensAvailable

                // Update primary bar buttons
                shutterButton.isInvisible = cameraMode == CameraMode.QR
                updateLensSelectorVisibility()
            }
        }

        launch {
            viewModel.uiMode.collectLatest { uiMode ->
                cameraModeSelectorLayout.setCurrentUiMode(uiMode)
            }
        }

        launch {
            viewModel.availableUiModes.collectLatest { availableUiModes ->
                cameraModeSelectorLayout.setAvailableUiModes(availableUiModes)
            }
        }

        launch {
            viewModel.cameraModeTransition.collectLatest { (oldCameraMode, newCameraMode) ->
                when (oldCameraMode) {
                    CameraMode.PHOTO, CameraMode.MACRO -> when (newCameraMode) {
                        CameraMode.VIDEO -> startShutterAnimation(ShutterAnimation.PhotoToVideo)
                        else -> startShutterAnimation(ShutterAnimation.InitPhoto)
                    }

                    CameraMode.VIDEO -> when (newCameraMode) {
                        CameraMode.PHOTO, CameraMode.MACRO ->
                            startShutterAnimation(ShutterAnimation.VideoToPhoto)

                        else -> startShutterAnimation(ShutterAnimation.InitVideo)
                    }

                    CameraMode.QR, null -> when (newCameraMode) {
                        CameraMode.PHOTO, CameraMode.MACRO ->
                            startShutterAnimation(ShutterAnimation.InitPhoto)

                        CameraMode.VIDEO -> startShutterAnimation(ShutterAnimation.InitVideo)

                        CameraMode.QR -> {}
                    }
                }
            }
        }

        launch {
            viewModel.lenses.collectLatest { (activeCamera, availableCameras) ->
                // Update lens selector
                activeCamera?.let {
                    lensSelectorLayout.setCamera(
                        it,
                        availableCameras,
                    )
                }
            }
        }

        launch {
            viewModel.cameraXCameraState.collect { cameraXCameraState ->
                cameraXCameraState.error?.let {
                    // Log the error
                    Log.e(
                        LOG_TAG,
                        "Error: code: ${it.code}, type: ${it.type}",
                        it.cause
                    )

                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        return@collect
                    }

                    val showToast = { stringId: Int ->
                        Toast.makeText(
                            this@CameraActivity,
                            stringId,
                            Toast.LENGTH_SHORT
                        ).show()
                    }

                    when (it.code) {
                        CameraXCameraState.ERROR_MAX_CAMERAS_IN_USE -> {
                            // No way to fix it without user action, bail out
                            showToast(R.string.error_max_cameras_in_use)
                            finish()
                        }

                        CameraXCameraState.ERROR_CAMERA_IN_USE -> {
                            // No way to fix it without user action, bail out
                            showToast(R.string.error_camera_in_use)
                            finish()
                        }

                        CameraXCameraState.ERROR_OTHER_RECOVERABLE_ERROR -> {
                            // Warn the user and don't do anything
                            showToast(R.string.error_other_recoverable_error)
                        }

                        CameraXCameraState.ERROR_STREAM_CONFIG -> {
                            // CameraX use case misconfiguration, no way to recover
                            showToast(R.string.error_stream_config)
                            finish()
                        }

                        CameraXCameraState.ERROR_CAMERA_DISABLED -> {
                            // No way to fix it without user action, bail out
                            showToast(R.string.error_camera_disabled)
                            finish()
                        }

                        CameraXCameraState.ERROR_CAMERA_FATAL_ERROR -> {
                            // No way to fix it without user action, bail out
                            showToast(R.string.error_camera_fatal_error)
                            finish()
                        }

                        CameraXCameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> {
                            // No way to fix it without user action, bail out
                            showToast(R.string.error_do_not_disturb_mode_enabled)
                            finish()
                        }

                        else -> {
                            // We know anything about it, just check if it's recoverable or
                            // critical
                            when (it.type) {
                                CameraXCameraState.ErrorType.RECOVERABLE -> {
                                    showToast(R.string.error_unknown_recoverable)
                                }

                                CameraXCameraState.ErrorType.CRITICAL -> {
                                    showToast(R.string.error_unknown_critical)
                                    finish()
                                }

                                null -> {
                                    // Do nothing
                                }
                            }
                        }
                    }
                }
            }
        }

        launch {
            viewModel.inSingleCaptureMode.collectLatest { inSingleCaptureMode ->
                // Update primary bar buttons
                galleryButtonCardView.isInvisible = inSingleCaptureMode

                // Update camera mode selector
                cameraModeSelectorLayout.setInSingleCaptureMode(inSingleCaptureMode)
            }
        }

        launch {
            viewModel.cameraState.collectLatest { cameraState ->
                // Update secondary bar buttons
                timerButton.isEnabled = cameraState == CameraState.IDLE
                aspectRatioButton.isEnabled = cameraState == CameraState.IDLE
                        && !viewModel.isZoomLocked.value
                highResolutionButton.isEnabled = cameraState == CameraState.IDLE
                effectButton.isEnabled = cameraState == CameraState.IDLE
                quickOptionsButton.isEnabled = cameraState == CameraState.IDLE
                settingsButton.isEnabled = cameraState == CameraState.IDLE

                lensSelectorLayout.setCameraState(cameraState)

                // Update primary bar buttons
                galleryButtonCardView.isEnabled = cameraState == CameraState.IDLE
                // Shutter button must stay enabled
                flipCameraButton.isEnabled = cameraState == CameraState.IDLE
                videoRecordingStateButton.isVisible = cameraState.isRecordingVideo

                // Update camera mode selector
                cameraModeSelectorLayout.setCameraState(cameraState)

            }
        }

        launch {
            viewModel.screenRotation.collectLatest { screenRotation ->
                val compensationValue = screenRotation.compensationValue.toFloat()

                // Rotate sliders
                exposureLevel.screenRotation = screenRotation
                focusOverlayView.screenRotation = screenRotation
                arcZoomView.screenRotation = screenRotation

                // Rotate info chip
                islandView.setScreenRotation(screenRotation)

                // Rotate secondary top bar buttons
                ConstraintLayout::class.safeCast(
                    secondaryTopBarLayout.getChildAt(0)
                )?.let { layout ->
                    for (child in layout.children) {
                        Button::class.safeCast(child)?.let {
                            it.smoothRotate(compensationValue)
                            ValueAnimator.ofFloat(
                                (it.layoutParams as ConstraintLayout.LayoutParams).verticalBias,
                                when (screenRotation) {
                                    Rotation.ROTATION_0 -> 0.0f
                                    Rotation.ROTATION_180 -> 1.0f
                                    Rotation.ROTATION_90,
                                    Rotation.ROTATION_270 -> 0.5f
                                }
                            ).apply {
                                addUpdateListener { anim ->
                                    it.updateLayoutParams<ConstraintLayout.LayoutParams> {
                                        verticalBias = anim.animatedValue as Float
                                    }
                                }
                            }.start()
                        }
                    }
                }

                // Rotate top bar buttons
                flashButton.smoothRotate(compensationValue)
                highResolutionButton.smoothRotate(compensationValue)
                quickOptionsButton.smoothRotate(compensationValue)
                googleLensButton.smoothRotate(compensationValue)
                settingsButton.smoothRotate(compensationValue)
                lensSelectorLayout.setScreenRotation(screenRotation)

                // Rotate primary bar buttons
                galleryButtonCardView.smoothRotate(compensationValue)
                shutterButton.smoothRotate(compensationValue)
                flipCameraButton.smoothRotate(compensationValue)

                // Rotate capture preview
                capturePreviewLayout.setScreenRotation(screenRotation)

                // Rotate count down view
                countDownView.setScreenRotation(screenRotation)
                bigCenterHudLayout.smoothRotate(compensationValue)
            }
        }

        launch {
            viewModel.capturedMedia.collectLatest { capturedMedia ->
                // CameraX publishes an interruption resilient recording in the MediaStore
                // while it's being written, no frame can be decoded from it yet. The
                // recorded video is set once the recording gets finalized.
                val cameraState = viewModel.cameraState.value
                if (cameraState.isRecordingVideo ||
                    cameraState == CameraState.PRE_RECORDING_VIDEO
                ) {
                    return@collectLatest
                }

                updateGalleryButton(capturedMedia.firstOrNull(), false)
            }
        }

        launch {
            viewModel.supportedFlashModes.collectLatest { supportedFlashModes ->
                // Hide the button if the only available mode is off,
                // we want the user to know if any other mode is being used
                flashButton.isVisible = supportedFlashModes.size != 1
                        || supportedFlashModes.first() != FlashMode.OFF
            }
        }

        launch {
            viewModel.flashMode.collectLatest { flashMode ->
                // Update secondary bar buttons
                flashButton.setImageResource(
                    when (flashMode) {
                        FlashMode.OFF -> R.drawable.ic_flash_off
                        FlashMode.AUTO -> R.drawable.ic_flash_auto
                        FlashMode.ON -> R.drawable.ic_flash_on
                        FlashMode.TORCH -> R.drawable.ic_flashlight_on
                        FlashMode.SCREEN -> R.drawable.ic_flash_screen
                    }
                )
            }
        }

        launch {
            viewModel.isFlashButtonEnabled.collectLatest { isFlashButtonEnabled ->
                flashButton.isEnabled = isFlashButtonEnabled
            }
        }

        launch {
            viewModel.gridMode.collectLatest { gridMode ->
                gridView.mode = gridMode

                // Update secondary bar buttons
                gridButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (gridMode) {
                        GridMode.OFF -> R.drawable.ic_grid_3x3_off
                        GridMode.ON_3 -> R.drawable.ic_grid_3x3
                        GridMode.ON_4 -> R.drawable.ic_grid_4x4
                        GridMode.ON_GOLDEN_RATIO -> R.drawable.ic_grid_goldenratio
                    },
                    0,
                    0
                )
                gridButton.setText(
                    when (gridMode) {
                        GridMode.OFF -> R.string.grid_off
                        GridMode.ON_3 -> R.string.grid_on_3
                        GridMode.ON_4 -> R.string.grid_on_4
                        GridMode.ON_GOLDEN_RATIO -> R.string.grid_on_goldenratio
                    }
                )
            }
        }

        launch {
            viewModel.timerMode.collectLatest { timerMode ->
                // Update secondary bar buttons
                timerButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (timerMode) {
                        TimerMode.OFF -> R.drawable.ic_timer_off
                        TimerMode.ON_2S, TimerMode.ON_5S -> R.drawable.ic_timer_on
                        TimerMode.ON_10S -> R.drawable.ic_timer_10_alt_1
                    },
                    0,
                    0
                )
                timerButton.setText(
                    when (timerMode) {
                        TimerMode.OFF -> R.string.timer_off
                        TimerMode.ON_2S -> R.string.timer_2
                        TimerMode.ON_5S -> R.string.timer_5
                        TimerMode.ON_10S -> R.string.timer_10
                    }
                )
            }
        }

        launch {
            combine(
                viewModel.levelerEnabled,
                viewModel.cameraState,
            ) { levelerEnabled, cameraState ->
                levelerEnabled && cameraState != CameraState.COUNTDOWN
            }.collectLatest { visible ->
                levelerView.isVisible = visible
            }
        }

        launch {
            viewModel.fullScreenBrightness.collectLatest { fullScreenBrightness ->
                window.attributes = window.attributes.apply {
                    screenBrightness = when (fullScreenBrightness) {
                        true -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
                        false -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    }
                }
            }
        }

        launch {
            viewModel.thermalStatus.collectLatest { thermalStatus ->
                val showSnackBar = { stringId: Int ->
                    Snackbar.make(
                        bottomControlsContainer,
                        stringId,
                        Snackbar.LENGTH_INDEFINITE
                    )
                        .setAnchorView(bottomControlsContainer)
                        .setAction(android.R.string.ok) {
                            // Do nothing
                        }
                        .show()
                }

                when (thermalStatus) {
                    ThermalStatus.NONE,
                    ThermalStatus.LIGHT -> Unit

                    ThermalStatus.MODERATE -> {
                        showSnackBar(R.string.thermal_status_moderate)
                    }

                    ThermalStatus.SEVERE -> {
                        showSnackBar(R.string.thermal_status_severe)
                    }

                    ThermalStatus.CRITICAL -> {
                        showSnackBar(R.string.thermal_status_critical)
                    }

                    ThermalStatus.EMERGENCY -> {
                        showSnackBar(R.string.thermal_status_emergency)
                        finish()
                    }

                    ThermalStatus.SHUTDOWN -> {
                        showSnackBar(R.string.thermal_status_shutdown)
                        finish()
                    }
                }
            }
        }

        launch {
            viewModel.zoomState.collectLatest { zoomState ->
                if (viewModel.isZoomLocked.value) {
                    zoomState?.takeIf { it.zoomRatio != 1f }?.let {
                        viewModel.cameraController.setZoomRatio(1f)
                    }
                    hideArcZoomSlider()
                    return@collectLatest
                }

                zoomState?.let {
                    val hasRange = it.minZoomRatio != it.maxZoomRatio
                    lensSelectorLayout.setZoomDragEnabled(hasRange && lensSelectorLayout.isVisible)
                    lensSelectorLayout.onZoomRatioChanged(it.zoomRatio)
                    if (!hasRange) {
                        hideArcZoomSlider()
                        lastObservedZoomRatio = it.zoomRatio
                        return@collectLatest
                    }

                    arcZoomView.setZoomState(
                        minZoom = it.minZoomRatio,
                        maxZoom = it.maxZoomRatio,
                        currentZoom = it.zoomRatio,
                        displayMultiplier = lensSelectorLayout.getDisplayZoomMultiplier(),
                    )

                    val previous = lastObservedZoomRatio
                    lastObservedZoomRatio = it.zoomRatio
                    val zoomChanged = previous != null && abs(it.zoomRatio - previous) > 0.01f
                    if (zoomGestureDetectorIsInProgress) {
                        showArcZoomSlider(autoHide = false)
                        showZoomHud(it.zoomRatio, autoHide = false)
                    } else if (arcZoomView.isUserDragging) {
                        showZoomHud(it.zoomRatio, autoHide = false)
                    } else if (zoomChanged && arcZoomView.isVisible) {
                        scheduleHideArcZoomSlider()
                    }
                }
            }
        }

        launch {
            viewModel.tapToFocusInfoState.collectLatest { tapToFocusInfoState ->
                when (tapToFocusInfoState.focusState) {
                    CameraController.TAP_TO_FOCUS_STARTED -> {
                        val tapPoint = tapToFocusInfoState.tapPoint ?: return@collectLatest
                        if (viewModel.aeAfLocked.value) {
                            viewModel.setAeAfLocked(false)
                        }
                        viewModel.setExposureCompensationLevel(0.5f)
                        focusOverlayView.showFocusStart(tapPoint.x, tapPoint.y, locked = false)
                    }

                    CameraController.TAP_TO_FOCUS_FOCUSED -> {
                        focusOverlayView.onFocusCompleted(true)
                    }

                    CameraController.TAP_TO_FOCUS_NOT_FOCUSED,
                    CameraController.TAP_TO_FOCUS_FAILED -> {
                        focusOverlayView.onFocusCompleted(false)
                    }

                    else -> Unit
                }
            }
        }

        launch {
            viewModel.aeAfLocked.collectLatest { locked ->
                aeAfLockBanner.isVisible = locked
                focusOverlayView.setLocked(locked)
                viewModel.cameraConfiguration.replayCache.lastOrNull()?.let { config ->
                    applyCaptureRequestOptions(config)
                }
            }
        }

        launch {
            viewModel.exposureCompensationRangeToLevel.collectLatest { (range, level) ->
                currentEvRange = range
                currentEvLevel = level
                exposureLevel.steps = range.endInclusive - range.start
                exposureLevel.progress = level
                exposureLevel.textFormatter = {
                    val ev = Int.mapToRange(range, it)
                    when (ev == 0) {
                        true -> "0"
                        false -> EXPOSURE_LEVEL_FORMATTER.format(ev).toString()
                    }
                }
                val camera = viewModel.cameraConfiguration.replayCache.lastOrNull()?.camera
                val evStep = camera?.exposureCompensationStep ?: (1f / 3f)
                val evIndex = Int.mapToRange(range, level)
                focusOverlayView.setEvConfig(
                    enabled = range.endInclusive > range.start,
                    progress = level,
                    steps = range.endInclusive - range.start,
                    formattedEv = formatEvValue(evIndex * evStep),
                )
            }
        }

        launch {
            viewModel.isShutterButtonEnabled.collectLatest { isShutterButtonEnabled ->
                shutterButton.isEnabled = isShutterButtonEnabled
            }
        }

        launch {
            viewModel.photoHighResolution.collectLatest { photoHighResolution ->
                highResolutionButton.isVisible = photoHighResolution != null
                aspectRatioButton.isEnabled = photoHighResolution != true
                        && viewModel.cameraState.value == CameraState.IDLE
                updateLensSelectorVisibility()

                if (photoHighResolution == true) {
                    viewModel.cameraController.setZoomRatio(1f)
                }
            }
        }

        launch {
            viewModel.cameraConfiguration.collectLatest { cameraConfiguration ->
                if (cameraConfiguration is CameraConfiguration.Photo) {
                    val camera = cameraConfiguration.camera

                    highResolutionButton.text = getString(
                        R.string.photo_megapixels,
                        when (cameraConfiguration.enableHighResolution) {
                            true -> camera.highResolutionMegapixels
                            false -> camera.defaultMegapixels
                        },
                    )
                }
            }
        }

        launch {
            viewModel.photoAspectRatio.collectLatest { photoAspectRatio ->
                // Update secondary bar buttons
                aspectRatioButton.setText(
                    when (photoAspectRatio) {
                        AspectRatio.RATIO_4_3 -> R.string.aspect_ratio_4_3
                        AspectRatio.RATIO_16_9 -> R.string.aspect_ratio_16_9
                        else -> throw Exception("Unknown aspect ratio $photoAspectRatio")
                    }
                )
            }
        }

        launch {
            viewModel.photoEffect.collectLatest { photoEffect ->
                // Update secondary bar buttons
                effectButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (photoEffect) {
                        ExtensionMode.NONE -> R.drawable.ic_blur_off
                        ExtensionMode.BOKEH -> R.drawable.ic_effect_bokeh
                        ExtensionMode.HDR -> R.drawable.ic_hdr_on
                        ExtensionMode.NIGHT -> R.drawable.ic_clear_night
                        ExtensionMode.FACE_RETOUCH -> R.drawable.ic_face_retouching_natural
                        ExtensionMode.AUTO -> R.drawable.ic_hdr_auto
                        else -> R.drawable.ic_blur_off
                    },
                    0,
                    0
                )
                effectButton.setText(
                    when (photoEffect) {
                        ExtensionMode.NONE -> R.string.effect_none
                        ExtensionMode.BOKEH -> R.string.effect_bokeh
                        ExtensionMode.HDR -> R.string.effect_hdr
                        ExtensionMode.NIGHT -> R.string.effect_night
                        ExtensionMode.FACE_RETOUCH -> R.string.effect_face_retouch
                        ExtensionMode.AUTO -> R.string.effect_auto
                        else -> R.string.effect_none
                    }
                )
            }
        }

        launch {
            viewModel.isPhotoEffectButtonVisible.collectLatest { isPhotoEffectButtonVisible ->
                effectButton.isVisible = isPhotoEffectButtonVisible
            }
        }

        launch {
            viewModel.videoQuality.collectLatest { videoQuality ->
                // Update secondary bar buttons
                videoQualityButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (videoQuality) {
                        Quality.SD -> R.drawable.ic_sd
                        Quality.HD -> R.drawable.ic_hd
                        Quality.FHD -> R.drawable.ic_full_hd
                        Quality.QHD -> R.drawable.ic_qhd
                        Quality.UHD -> R.drawable.ic_4k
                        else -> throw Exception("Unknown video quality $videoQuality")
                    },
                    0,
                    0
                )
                val qualityStringRes = when (videoQuality) {
                    Quality.SD -> R.string.video_quality_sd
                    Quality.HD -> R.string.video_quality_hd
                    Quality.FHD -> R.string.video_quality_fhd
                    Quality.QHD -> R.string.video_quality_qhd
                    Quality.UHD -> R.string.video_quality_uhd
                    else -> throw Exception("Unknown video quality $videoQuality")
                }
                videoQualityButton.setText(qualityStringRes)
                videoQualityQuickButton.setText(qualityStringRes)
            }
        }

        launch {
            viewModel.isVideoQualityButtonEnabled.collectLatest { isVideoQualityButtonEnabled ->
                videoQualityButton.isEnabled = isVideoQualityButtonEnabled
                videoQualityQuickButton.isEnabled = isVideoQualityButtonEnabled
                videoQualityQuickButton.alpha = if (isVideoQualityButtonEnabled) 1f else 0.5f
            }
        }

        launch {
            viewModel.videoFrameRate.collectLatest { videoFrameRate ->
                // Update secondary bar buttons
                val frameRateText = videoFrameRate?.let {
                    resources.getString(R.string.video_framerate_value, it.value)
                } ?: resources.getString(R.string.video_framerate_auto)
                videoFrameRateButton.text = frameRateText
                videoFrameRateQuickButton.text = frameRateText
            }
        }

        launch {
            viewModel.isVideoFrameRateButtonEnabled.collectLatest { isVideoFrameRateButtonEnabled ->
                videoFrameRateButton.isEnabled = isVideoFrameRateButtonEnabled
                videoFrameRateQuickButton.isEnabled = isVideoFrameRateButtonEnabled
                videoFrameRateQuickButton.alpha = if (isVideoFrameRateButtonEnabled) 1f else 0.5f
            }
        }

        launch {
            viewModel.videoDynamicRange.collectLatest { videoDynamicRange ->
                // Update secondary bar buttons
                videoDynamicRangeButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (videoDynamicRange) {
                        VideoDynamicRange.SDR -> R.drawable.ic_hdr_off
                        VideoDynamicRange.HLG_10_BIT -> R.drawable.ic_hdr_on
                        VideoDynamicRange.HDR10_10_BIT -> R.drawable.ic_hdr_on
                        VideoDynamicRange.HDR10_PLUS_10_BIT -> R.drawable.ic_hdr_on
                        VideoDynamicRange.DOLBY_VISION_10_BIT -> R.drawable.ic_dolby
                        VideoDynamicRange.DOLBY_VISION_8_BIT -> R.drawable.ic_dolby
                    },
                    0,
                    0,
                )
                videoDynamicRangeButton.setText(
                    when (videoDynamicRange) {
                        VideoDynamicRange.SDR -> R.string.video_dynamic_range_sdr
                        VideoDynamicRange.HLG_10_BIT -> R.string.video_dynamic_range_hlg_10_bit
                        VideoDynamicRange.HDR10_10_BIT -> R.string.video_dynamic_range_hdr10_10_bit
                        VideoDynamicRange.HDR10_PLUS_10_BIT -> R.string.video_dynamic_range_hdr10_plus_10_bit
                        VideoDynamicRange.DOLBY_VISION_10_BIT -> R.string.video_dynamic_range_dolby_vision_10_bit
                        VideoDynamicRange.DOLBY_VISION_8_BIT -> R.string.video_dynamic_range_dolby_vision_8_bit
                    }
                )
            }
        }

        launch {
            viewModel.isVideoDynamicRangeButtonEnabled.collectLatest { isVideoDynamicRangeButtonEnabled ->
                videoDynamicRangeButton.isEnabled = isVideoDynamicRangeButtonEnabled
            }
        }

        launch {
            viewModel.videoMicMode.collectLatest { videoMicMode ->
                micButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (videoMicMode) {
                        true -> R.drawable.ic_mic_on
                        false -> R.drawable.ic_mic_off
                    },
                    0,
                    0
                )
                micButton.setText(
                    when (videoMicMode) {
                        true -> R.string.mic_on
                        false -> R.string.mic_off
                    }
                )
            }
        }

        launch {
            viewModel.isVideoMicButtonEnabled.collectLatest { isVideoMicButtonEnabled ->
                micButton.isEnabled = isVideoMicButtonEnabled
            }
        }

        launch {
            viewModel.videoRecordingDuration.collectLatest { videoRecordingDuration ->
                cameraModeSelectorLayout.setVideoRecordingDuration(videoRecordingDuration)
            }
        }

        launch {
            viewModel.videoRecordEvent.collect { videoRecordEvent ->
                when (videoRecordEvent) {
                    is VideoRecordEvent.Start -> runOnUiThread {
                        startVideoRecordingStateAnimation(
                            VideoRecordingStateAnimation.Init
                        )
                    }

                    is VideoRecordEvent.Pause -> runOnUiThread {
                        startVideoRecordingStateAnimation(
                            VideoRecordingStateAnimation.ResumeToPause
                        )
                    }

                    is VideoRecordEvent.Resume -> runOnUiThread {
                        startVideoRecordingStateAnimation(
                            VideoRecordingStateAnimation.PauseToResume
                        )
                    }

                    is VideoRecordEvent.Status -> {
                        // Do nothing
                    }

                    is VideoRecordEvent.Finalize -> {
                        runOnUiThread {
                            startShutterAnimation(ShutterAnimation.VideoEnd)
                        }
                        if (videoRecordEvent.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) {
                            if (!viewModel.inSingleCaptureMode.value) {
                                onCapturedMedia(videoRecordEvent.outputResults.outputUri)
                            } else {
                                openCapturePreview(
                                    videoRecordEvent.outputResults.outputUri,
                                    MediaType.VIDEO,
                                )
                            }
                        }
                    }
                }
            }
        }

        launch {
            viewModel.qrResult.collectLatest { qrResult ->
                qrBottomSheetDialog.setQrResult(qrResult)
            }
        }

        launch {
            viewModel.canFlipCamera.collectLatest { canFlipCamera ->
                flipCameraButton.isInvisible = !canFlipCamera
            }
        }

        launch {
            viewModel.islandItems.collectLatest { islandItems ->
                islandView.setItems(islandItems)
            }
        }

        launch {
            combine(
                viewModel.isBurstCapturing,
                viewModel.burstCount,
            ) { bursting, count ->
                bursting to count
            }.collectLatest { (bursting, count) ->
                if (bursting && count > 0) {
                    showBigCenterHud(
                        mainText = BURST_COUNT_FORMATTER.format(count),
                        suffixText = null,
                        autoHideMs = 0L,
                    )
                } else if (!bursting && bigCenterHudLayout.isVisible && rightBigText.isVisible.not()) {
                    hideBigCenterHud()
                }
            }
        }
    }

    private suspend fun queueSetupWithCameraPermissions() {
        var initialized = false

        permissionsManager.permissionStateFlow(Permission.CAMERA).collect { permissionState ->
            if (permissionState == PermissionState.GRANTED && !initialized) {
                // Attach CameraController to PreviewView
                viewFinder.controller = viewModel.cameraController

                // Attach CameraController to ScreenFlashView
                screenFlashView.setController(viewModel.cameraController)
                screenFlashView.setScreenFlashWindow(window)

                val videoRecordingAvailable = viewModel.isVideoRecordingAvailable()
                if (viewModel.initialCameraMode == CameraMode.VIDEO && !videoRecordingAvailable) {
                    // If an app asked for a video we have to bail out
                    if (viewModel.inSingleCaptureMode.value) {
                        Toast.makeText(
                            this@CameraActivity,
                            R.string.camcorder_unsupported_toast,
                            Toast.LENGTH_LONG,
                        ).show()
                        finish()
                        return@collect
                    }
                    // Fallback to photo mode
                    viewModel.initialCameraMode = CameraMode.PHOTO
                }

                if (!viewModel.initializeCameraConfiguration()) {
                    noCamera()
                }

                initialized = true
            }
        }
    }

    private fun playFlipCameraButtonAnimation() {
        (flipCameraButton.drawable as? AnimatedVectorDrawable)?.start()
        flipButtonAnimator?.cancel()
        val scaleUp = AnimatorSet().apply {
            duration = 200L
            interpolator = STANDARD_INTERPOLATOR
            playTogether(
                ObjectAnimator.ofFloat(flipCameraButton, View.SCALE_X, flipCameraButton.scaleX, 1.35f),
                ObjectAnimator.ofFloat(flipCameraButton, View.SCALE_Y, flipCameraButton.scaleY, 1.35f),
            )
        }
        val scaleDown = AnimatorSet().apply {
            duration = 200L
            interpolator = STANDARD_INTERPOLATOR
            playTogether(
                ObjectAnimator.ofFloat(flipCameraButton, View.SCALE_X, 1.35f, 1f),
                ObjectAnimator.ofFloat(flipCameraButton, View.SCALE_Y, 1.35f, 1f),
            )
        }
        val scaleSequence = AnimatorSet().apply {
            playSequentially(scaleUp, scaleDown)
        }
        val rotateY = ObjectAnimator.ofFloat(flipCameraButton, View.ROTATION_Y, 0f, 180f).apply {
            duration = 400L
        }
        flipButtonAnimator = AnimatorSet().apply {
            playTogether(scaleSequence, rotateY)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    flipCameraButton.rotationY = 0f
                    flipCameraButton.scaleX = 1f
                    flipCameraButton.scaleY = 1f
                }
            })
            start()
        }
    }

    private fun showBigCenterHud(
        mainText: String,
        suffixText: String? = null,
        autoHideMs: Long = 0L,
    ) {
        handler.removeMessages(MSG_HIDE_BIG_HUD)
        centerBigText.text = mainText
        if (suffixText != null) {
            rightBigText.text = suffixText
            rightBigText.isVisible = true
        } else {
            rightBigText.isVisible = false
        }
        bigCenterHudLayout.animate().cancel()
        if (!bigCenterHudLayout.isVisible) {
            bigCenterHudLayout.alpha = 0f
            bigCenterHudLayout.isVisible = true
            bigCenterHudLayout.animate()
                .alpha(1f)
                .setDuration(50L)
                .start()
        } else {
            bigCenterHudLayout.alpha = 1f
        }
        if (autoHideMs > 0L) {
            handler.sendEmptyMessageDelayed(MSG_HIDE_BIG_HUD, autoHideMs)
        }
    }

    private fun hideBigCenterHud() {
        handler.removeMessages(MSG_HIDE_BIG_HUD)
        if (!bigCenterHudLayout.isVisible) {
            return
        }
        bigCenterHudLayout.animate().cancel()
        bigCenterHudLayout.animate()
            .alpha(0f)
            .setDuration(50L)
            .withEndAction {
                bigCenterHudLayout.isVisible = false
                bigCenterHudLayout.alpha = 1f
            }
            .start()
    }

    private fun startShutterAnimation(shutterAnimation: ShutterAnimation) {
        when (shutterAnimation) {
            ShutterAnimation.InitPhoto -> {
                shutterButton.isPhotoShutterMode = true
                return
            }

            ShutterAnimation.PhotoCapture -> {
                shutterButton.isPhotoShutterMode = true
                return
            }

            else -> {
                shutterButton.isPhotoShutterMode = false
            }
        }

        // Get appropriate drawable
        val drawable = ContextCompat.getDrawable(
            this, shutterAnimation.resourceId
        ) as AnimatedVectorDrawable

        // Update current drawable
        shutterButton.setImageDrawable(drawable)

        // Start or reset animation
        when (shutterAnimation) {
            ShutterAnimation.InitVideo -> drawable.reset()

            ShutterAnimation.VideoToPhoto -> {
                drawable.start()
                shutterButton.postDelayed({
                    if (viewModel.cameraMode.value.capturesPhotos) {
                        shutterButton.isPhotoShutterMode = true
                    }
                }, 260L)
            }

            else -> drawable.start()
        }
    }

    private fun startVideoRecordingStateAnimation(animation: VideoRecordingStateAnimation) {
        // Get appropriate drawable
        val drawable = ContextCompat.getDrawable(
            this, animation.resourceId
        ) as AnimatedVectorDrawable

        // Update current drawable
        videoRecordingStateButton.setImageDrawable(drawable)

        // Start or reset animation
        when (animation) {
            VideoRecordingStateAnimation.Init -> drawable.reset()
            else -> drawable.start()
        }
    }

    /**
     * Rebind cameraProvider use cases
     */
    @androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    private suspend fun bindCameraUseCases(cameraConfiguration: CameraConfiguration) {
        require(viewModel.cameraState.value == CameraState.IDLE) {
            "Trying to rebind camera while camera is not in IDLE state"
        }

        // Block live capture option updates before unbinding so a pending mode switch never
        // sends the new mode's FPS/settings onto the still-running session
        boundCameraConfiguration = null

        // Show blurred preview
        val isFlip = pendingCameraFlipTransition
        pendingCameraFlipTransition = false
        if (isFlip) {
            previewBlurView.startCameraFlipTransition()
        } else if (viewFinder.previewStreamState.value == PreviewView.StreamState.STREAMING) {
            previewBlurView.showBlurFade()
        } else {
            previewBlurView.freeze()
        }
        lastObservedZoomRatio = null
        hideArcZoomSlider()
        focusOverlayView.hideImmediate()
        viewModel.setAeAfLocked(false)

        // Unbind previous use cases
        val wasBound = viewModel.cameraController.cameraInfo != null
        if (wasBound) {
            val previousCameraControl = viewModel.cameraController.camera2CameraControl
            viewModel.cameraController.unbind()

            // Options are kept across rebinds; drop them so the new session doesn't open with
            // the old mode's frame rate and get switched by the HAL mid-stream
            runCatching { previousCameraControl?.clearCaptureRequestOptions() }
            lastUnbindElapsedMs = SystemClock.elapsedRealtime()
        }

        // Let the HAL fully close the old session before opening a new one; a newer
        // configuration cancels this wait, so quick mode changes only rebuild once
        if (lastUnbindElapsedMs > 0L) {
            val remainingDelayMs =
                (lastUnbindElapsedMs + CAMERA_REBUILD_DELAY_MS) - SystemClock.elapsedRealtime()
            if (remainingDelayMs > 0L) {
                delay(remainingDelayMs)
            }
        }

        // Hide grid until preview is ready
        gridView.alpha = 0f

        // If the current camera doesn't support the selected camera mode, give up
        require(cameraConfiguration.camera.supportsCameraMode(cameraConfiguration.cameraMode)) {
            "Selected camera mode (${
                cameraConfiguration.cameraMode
            }) not supported by camera ${cameraConfiguration.camera.cameraId}"
        }

        // Make sure the extension mode is supported
        require(
            cameraConfiguration.camera.supportsExtensionMode(
                cameraConfiguration.extensionMode
            )
        ) {
            "Selected extension mode (${
                cameraConfiguration.extensionMode
            }) not supported by camera ${cameraConfiguration.camera.cameraId}"
        }

        viewModel.cameraController.previewResolutionSelector = null

        // Initialize the use case we want and set its properties
        val cameraUseCases = when (cameraConfiguration) {
            is CameraConfiguration.Photo -> {
                require(
                    cameraConfiguration.photoCaptureMode != ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
                            || cameraConfiguration.camera.supportsZsl
                ) {
                    "Requested ZSL capture mode when the camera doesn't support it"
                }

                require(
                    cameraConfiguration.camera.supportedPhotoOutputFormats.contains(
                        cameraConfiguration.photoOutputFormat
                    )
                ) {
                    "Selected photo output format (${
                        cameraConfiguration.photoOutputFormat
                    } not supported by camera ${cameraConfiguration.camera.cameraId})"
                }

                viewModel.cameraController.imageCaptureMode = cameraConfiguration.photoCaptureMode

                viewModel.cameraController.imageOutputFormat = when (
                    cameraConfiguration.photoOutputFormat
                ) {
                    PhotoOutputFormat.JPEG -> ImageCapture.OUTPUT_FORMAT_JPEG
                    PhotoOutputFormat.JPEG_ULTRA_HDR -> ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR
                    PhotoOutputFormat.RAW -> ImageCapture.OUTPUT_FORMAT_RAW
                    PhotoOutputFormat.RAW_JPEG -> ImageCapture.OUTPUT_FORMAT_RAW_JPEG
                }

                viewModel.cameraController.imageCaptureResolutionSelector =
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(
                            AspectRatioStrategy(
                                cameraConfiguration.photoAspectRatio,
                                AspectRatioStrategy.FALLBACK_RULE_AUTO,
                            )
                        )
                        .setAllowedResolutionMode(
                            if (cameraConfiguration.enableHighResolution) {
                                ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
                            } else {
                                ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION
                            }
                        )
                        .apply {
                            if (!cameraConfiguration.enableHighResolution) {
                                val camera = cameraConfiguration.camera

                                setResolutionFilter { supportedSizes, _ ->
                                    supportedSizes.filterNot { camera.isHighResolutionSize(it) }
                                }
                            }
                        }
                        .build()

                CameraController.IMAGE_CAPTURE
            }

            is CameraConfiguration.Video -> {
                // Check whether or not the video quality is supported
                val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                    cameraConfiguration.videoQuality
                ] ?: error("Video quality not supported by the camera")

                require(
                    videoQualityInfo.supportedFrameRates.contains(
                        cameraConfiguration.videoFrameRate
                    )
                ) {
                    "Video frame rate not supported with the requested video quality"
                }

                require(
                    videoQualityInfo.supportedDynamicRanges.contains(
                        cameraConfiguration.videoDynamicRange
                    )
                ) {
                    "Video dynamic range not supported with the requested video quality"
                }

                // Set the quality
                viewModel.cameraController.videoCaptureQualitySelector =
                    QualitySelector.from(cameraConfiguration.videoQuality)

                // Some HALs have no 4:3 sensor mode above 30fps
                viewModel.cameraController.previewResolutionSelector =
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(
                            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                        )
                        .build()

                // Set the dynamic range
                viewModel.cameraController.videoCaptureDynamicRange =
                    cameraConfiguration.videoDynamicRange.dynamicRange

                // Set video mirror mode
                viewModel.cameraController.videoCaptureMirrorMode =
                    when (cameraConfiguration.videoMirrorMode) {
                        VideoMirrorMode.OFF -> MirrorMode.MIRROR_MODE_OFF
                        VideoMirrorMode.ON -> MirrorMode.MIRROR_MODE_ON
                        VideoMirrorMode.ON_FFC_ONLY -> when (
                            cameraConfiguration.camera.cameraFacing
                        ) {
                            CameraFacing.FRONT -> MirrorMode.MIRROR_MODE_ON
                            else -> MirrorMode.MIRROR_MODE_OFF
                        }
                    }

                CameraController.VIDEO_CAPTURE
            }

            is CameraConfiguration.Qr -> {
                viewModel.cameraController.setImageAnalysisAnalyzer(
                    viewModel.cameraExecutor, viewModel.qrImageAnalyzer
                )

                CameraController.IMAGE_ANALYSIS
            }
        }

        // Get the camera selector
        val cameraSelector = viewModel.getExtensionEnabledCameraSelector(
            cameraConfiguration.camera, cameraConfiguration.extensionMode
        )

        // Workaround: We cannot set flash mode to screen with a non front facing camera.
        // VM will set the correct value later on
        if (cameraConfiguration.camera.cameraFacing != CameraFacing.FRONT
            && viewModel.cameraController.flashMode == FlashMode.SCREEN
        ) {
            viewModel.cameraController.flashMode = FlashMode.OFF
        }

        // Bind use cases to camera
        viewModel.cameraController.cameraSelector = cameraSelector
        viewModel.cameraController.setEnabledUseCases(cameraUseCases)

        // Bind camera controller to lifecycle
        viewModel.cameraController.bindToLifecycle(this)
        lastUnbindElapsedMs = 0L

        // Restore settings that can be set on the fly
        viewModel.setVideoMicrophoneEnabled(viewModel.videoMicMode.value)

        // Reset exposure level
        viewModel.setExposureCompensationLevel(0.5f)
        // Wait inside collectLatest scope so an interrupting rebind cancels applying stale options
        viewModel.cameraController.initializationFuture.await()
        if (viewModel.currentCameraConfiguration === cameraConfiguration) {
            boundCameraConfiguration = cameraConfiguration
            applyCaptureRequestOptions(cameraConfiguration)
        }
    }

    @androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    private fun applyCaptureRequestOptions(cameraConfiguration: CameraConfiguration) {
        val bound = boundCameraConfiguration ?: return
        if (cameraConfiguration !== bound || viewModel.currentCameraConfiguration !== bound) {
            return
        }
        val camera2CameraControl = viewModel.cameraController.camera2CameraControl ?: return
        val camera2Options = cameraConfiguration.camera2Options
        val builder = CaptureRequestOptions.Builder()
            .setFrameRate(
                when (cameraConfiguration) {
                    is CameraConfiguration.Video -> cameraConfiguration.videoFrameRate
                    else -> null
                }
            )
            .setVideoStabilizationMode(
                when (cameraConfiguration) {
                    is CameraConfiguration.Video -> when (
                        cameraConfiguration.enableVideoStabilization
                    ) {
                        true -> VideoStabilizationMode.getMode(cameraConfiguration.camera)
                        false -> null
                    }

                    else -> null
                } ?: VideoStabilizationMode.OFF
            )
            .setEdgeMode(camera2Options.edgeMode)
            .setNoiseReductionMode(camera2Options.noiseReductionMode)
            .setShadingMode(camera2Options.shadingMode)
            .setColorCorrectionAberrationMode(camera2Options.colorCorrectionAberrationMode)
            .setDistortionCorrectionMode(camera2Options.distortionCorrectionMode)
            .setHotPixelMode(camera2Options.hotPixelMode)
            .setAeLock(viewModel.aeAfLocked.value && !aeAfMetering)

        runCatching {
            camera2CameraControl.setCaptureRequestOptions(builder.build())
        }
    }

    private fun lockAeAfAt(x: Float, y: Float) {
        viewFinder.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        secondaryTopBarLayout.hideToTop()
        hideArcZoomSlider()

        val point = viewFinder.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB,
        ).disableAutoCancel().build()

        // AE lock must wait for metering to converge on the new point
        val meteringRequest = ++aeAfMeteringRequest
        aeAfMetering = true
        viewModel.setAeAfLocked(true)
        viewModel.cameraConfiguration.replayCache.lastOrNull()?.let { config ->
            applyCaptureRequestOptions(config)
        }
        focusOverlayView.showFocusStart(x, y, locked = true)

        val future = viewModel.cameraController.cameraControl?.startFocusAndMetering(action)
        if (future == null) {
            aeAfMetering = false
        }
        future?.addListener(
            {
                val focused = runCatching { future.get().isFocusSuccessful }.getOrDefault(true)
                focusOverlayView.onFocusCompleted(focused)
                if (meteringRequest == aeAfMeteringRequest) {
                    aeAfMetering = false
                    viewModel.cameraConfiguration.replayCache.lastOrNull()?.let { config ->
                        applyCaptureRequestOptions(config)
                    }
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    private fun updateLensSelectorVisibility() {
        val mode = viewModel.cameraMode.value
        val hide = mode == CameraMode.MACRO
                || mode == CameraMode.QR
                || viewModel.isZoomLocked.value
        lensSelectorLayout.isInvisible = hide
        val zoomState = viewModel.zoomState.value
        val hasRange = zoomState != null && zoomState.minZoomRatio != zoomState.maxZoomRatio
        lensSelectorLayout.setZoomDragEnabled(!hide && hasRange)
        if (hide) {
            hideArcZoomSlider()
        }
    }

    private fun showZoomHud(zoomRatio: Float, autoHide: Boolean) {
        if (viewModel.isBurstCapturing.value) {
            return
        }
        val displayZoom = (zoomRatio * lensSelectorLayout.getDisplayZoomMultiplier()).coerceAtLeast(0.1f)
        val formatted = String.format(Locale.US, "%.1f", displayZoom)
        showBigCenterHud(
            mainText = formatted,
            suffixText = "x",
            autoHideMs = if (autoHide) ZOOM_HUD_HOLD_MS else 0L,
        )
    }

    private fun showArcZoomSlider(autoHide: Boolean) {
        if (viewModel.isZoomLocked.value) {
            return
        }
        arcZoomView.animate().cancel()
        if (!arcZoomView.isVisible) {
            arcZoomView.alpha = 0f
            arcZoomView.translationY = 16.px.toFloat()
            arcZoomView.isVisible = true
            arcZoomView.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(150L)
                .setInterpolator(STANDARD_INTERPOLATOR)
                .start()
        } else {
            arcZoomView.alpha = 1f
            arcZoomView.translationY = 0f
        }
        if (autoHide) {
            scheduleHideArcZoomSlider()
        } else {
            handler.removeMessages(MSG_HIDE_ZOOM_SLIDER)
        }
    }

    private fun scheduleHideArcZoomSlider() {
        handler.removeMessages(MSG_HIDE_ZOOM_SLIDER)
        handler.sendMessageDelayed(
            handler.obtainMessage(MSG_HIDE_ZOOM_SLIDER),
            ZOOM_SLIDER_AUTO_HIDE_MS,
        )
    }

    private fun hideArcZoomSlider() {
        handler.removeMessages(MSG_HIDE_ZOOM_SLIDER)
        if (!arcZoomView.isVisible) {
            return
        }
        arcZoomView.animate().cancel()
        arcZoomView.animate()
            .alpha(0f)
            .translationY(12.px.toFloat())
            .setDuration(100L)
            .withEndAction {
                arcZoomView.isVisible = false
                arcZoomView.alpha = 1f
                arcZoomView.translationY = 0f
            }
            .start()
    }

    private fun formatEvValue(ev: Float): String {
        val rounded = (ev * 10f).roundToInt() / 10f
        return when {
            abs(rounded) < 0.05f -> "0.0"
            rounded > 0f -> "+%.1f".format(rounded)
            else -> "%.1f".format(rounded)
        }
    }

    private fun playCaptureFlyToGalleryAnimation() {
        val snapshot = viewFinder.bitmap ?: return
        if (!galleryButtonCardView.isVisible || galleryButtonCardView.width <= 0) {
            return
        }
        thumbnailFlyAnimator?.cancel()

        captureFlyThumbnailImage.setImageBitmap(snapshot)
        captureFlyThumbnail.isVisible = true
        captureFlyThumbnail.alpha = 0.95f
        captureFlyThumbnail.scaleX = 1f
        captureFlyThumbnail.scaleY = 1f
        captureFlyThumbnail.translationX = 0f
        captureFlyThumbnail.translationY = 0f

        captureFlyThumbnail.post {
            val flyLoc = IntArray(2)
            val galleryLoc = IntArray(2)
            captureFlyThumbnail.getLocationInWindow(flyLoc)
            galleryButtonCardView.getLocationInWindow(galleryLoc)

            val flyCx = flyLoc[0] + captureFlyThumbnail.width / 2f
            val flyCy = flyLoc[1] + captureFlyThumbnail.height / 2f
            val targetCx = galleryLoc[0] + galleryButtonCardView.width / 2f
            val targetCy = galleryLoc[1] + galleryButtonCardView.height / 2f

            val targetScaleX =
                (galleryButtonCardView.width.toFloat() / captureFlyThumbnail.width.coerceAtLeast(1))
                    .coerceIn(0.15f, 1f)
            val targetScaleY =
                (galleryButtonCardView.height.toFloat() / captureFlyThumbnail.height.coerceAtLeast(1))
                    .coerceIn(0.15f, 1f)

            thumbnailFlyAnimator = AnimatorSet().apply {
                duration = 220L
                interpolator = STANDARD_INTERPOLATOR
                playTogether(
                    ObjectAnimator.ofFloat(captureFlyThumbnail, View.TRANSLATION_X, 0f, targetCx - flyCx),
                    ObjectAnimator.ofFloat(captureFlyThumbnail, View.TRANSLATION_Y, 0f, targetCy - flyCy),
                    ObjectAnimator.ofFloat(captureFlyThumbnail, View.SCALE_X, 1f, targetScaleX),
                    ObjectAnimator.ofFloat(captureFlyThumbnail, View.SCALE_Y, 1f, targetScaleY),
                    ObjectAnimator.ofFloat(captureFlyThumbnail, View.ALPHA, 0.95f, 0.2f),
                )
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false

                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (!cancelled) {
                            captureFlyThumbnail.isVisible = false
                            captureFlyThumbnailImage.setImageDrawable(null)
                        }
                    }
                })
                start()
            }
        }
    }

    private fun playGalleryThumbnailPopAnimation(isBurst: Boolean) {
        galleryPopAnimator?.cancel()
        val targetView: View = if (isBurst) galleryButtonPreviewImageView else galleryButtonCardView
        val scaleAnim = AnimatorSet().apply {
            duration = 250L
            interpolator = STANDARD_INTERPOLATOR
            playTogether(
                ObjectAnimator.ofFloat(targetView, View.SCALE_X, 1.5f, 1f),
                ObjectAnimator.ofFloat(targetView, View.SCALE_Y, 1.5f, 1f),
            )
        }
        val alphaAnim = ObjectAnimator.ofFloat(galleryButtonPreviewImageView, View.ALPHA, 0f, 1f).apply {
            duration = 100L
            interpolator = SHARP_INTERPOLATOR
        }
        galleryPopAnimator = AnimatorSet().apply {
            playTogether(scaleAnim, alphaAnim)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    targetView.scaleX = 1f
                    targetView.scaleY = 1f
                    galleryButtonPreviewImageView.alpha = 1f
                }
            })
            start()
        }
    }

    private fun updateGalleryButton(uri: Uri?, fromCapture: Boolean) {
        runOnUiThread {
            val keyguardLocked = keyguardManager.isKeyguardLocked

            galleryButtonIconImageView.setImageResource(
                when (keyguardLocked) {
                    true -> R.drawable.ic_lock
                    false -> R.drawable.ic_image
                }
            )

            if (keyguardLocked && !fromCapture) {
                return@runOnUiThread
            }

            galleryButtonUri = uri

            // When keyguard is unlocked, we want media from MediaStore, else we only trust the
            // ones coming from the capture
            uri?.also {
                galleryButtonPreviewImageView.load(uri) {
                    decoderFactory(VideoFrameDecoder.Factory())
                    crossfade(true)
                    scale(Scale.FILL)
                    size(75.px)
                    error(R.drawable.ic_image)
                    fallback(R.drawable.ic_image)
                    listener(
                        onCancel = {
                            galleryButtonPreviewImageView.isVisible = false
                            galleryButtonIconImageView.isVisible = true
                        },
                        onError = { _, _ ->
                            galleryButtonPreviewImageView.isVisible = false
                            galleryButtonIconImageView.isVisible = true
                        },
                        onSuccess = { _, _ ->
                            galleryButtonPreviewImageView.isVisible = true
                            galleryButtonIconImageView.isVisible = false
                            if (fromCapture) {
                                playGalleryThumbnailPopAnimation(viewModel.isBurstCapturing.value)
                            }
                        }
                    )
                }
            } ?: run {
                galleryButtonIconImageView.isVisible = true
                galleryButtonPreviewImageView.isVisible = false
            }
        }
    }

    private fun dismissKeyguardAndRun(runnable: () -> Unit) {
        if (!keyguardManager.isKeyguardLocked) {
            runnable()
            return
        }

        keyguardManager.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    super.onDismissSucceeded()
                    runnable()
                }
            }
        )
    }

    private fun openGallery() {
        lifecycleScope.launch {
            // secureMediaUris will be cleared if keyguard is unlocked
            // or none of the items were found.
            withContext(Dispatchers.IO) {
                updateSecureMediaUris(keyguardManager.isKeyguardLocked)
            }

            if (keyguardManager.isKeyguardLocked) {
                // In this state the only thing we can do is launch a secure review intent
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    && secureMediaUris.isNotEmpty()
                ) {
                    val intent = Intent(
                        MediaStore.ACTION_REVIEW_SECURE, secureMediaUris.first()
                    ).apply {
                        flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                        if (secureMediaUris.size > 1) {
                            clipData = ClipData.newUri(
                                contentResolver, null, secureMediaUris[1]
                            ).apply {
                                for (i in 2 until secureMediaUris.size) {
                                    addItem(contentResolver, ClipData.Item(secureMediaUris[i]))
                                }
                            }
                        }
                    }
                    runCatching {
                        startActivity(intent)
                        return@launch
                    }
                }
            }

            galleryButtonUri?.also { uri ->
                // Try to open the Uri in the non secure gallery
                dismissKeyguardAndRun {
                    mutableListOf<String>().apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            add(MediaStore.ACTION_REVIEW)
                        }
                        add(Intent.ACTION_VIEW)
                    }.forEach {
                        val intent = Intent(it, uri).apply {
                            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                        }
                        runCatching {
                            startActivity(intent)
                            return@dismissKeyguardAndRun
                        }
                    }
                }
            } ?: run {
                // If the Uri is null, attempt to launch non secure-gallery
                dismissKeyguardAndRun {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        type = "image/*"
                    }
                    runCatching {
                        startActivity(intent)
                    }
                }
            }
        }
    }

    private fun openCapturePreview(uri: Uri, mediaType: MediaType) {
        runOnUiThread {
            capturePreviewLayout.updateSource(uri, mediaType)
            capturePreviewLayout.isVisible = true
        }
    }

    private fun openCapturePreview(photoInputStream: InputStream) {
        runOnUiThread {
            capturePreviewLayout.updateSource(photoInputStream)
            capturePreviewLayout.isVisible = true
        }
    }

    /**
     * When the user took a photo or a video and confirmed it, its URI gets sent back to the
     * app that sent the intent and closes the camera.
     */
    private fun sendIntentResultAndExit(input: Any) {
        // The user confirmed the choice
        var outputUri: Uri? = null
        if (intent.extras?.containsKey(MediaStore.EXTRA_OUTPUT) == true) {
            outputUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.extras?.getParcelable(MediaStore.EXTRA_OUTPUT, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.extras?.get(MediaStore.EXTRA_OUTPUT) as Uri
            }
        }

        outputUri?.let {
            try {
                contentResolver.openOutputStream(it, "wt").use { outputStream ->
                    when (input) {
                        is InputStream -> input.use {
                            input.copyTo(outputStream!!)
                        }

                        is Uri -> contentResolver.openInputStream(input).use { inputStream ->
                            inputStream!!.copyTo(outputStream!!)
                        }

                        else -> throw IllegalStateException("Input is not Uri or InputStream")
                    }
                }

                setResult(RESULT_OK)
            } catch (exc: FileNotFoundException) {
                Log.e(LOG_TAG, "Failed to open URI")
                setResult(RESULT_CANCELED)
            }
        } ?: setResult(RESULT_OK, Intent().apply {
            when (input) {
                is InputStream -> {
                    // No output URI provided, so return the photo inline as a downscaled Bitmap.
                    action = "inline-data"
                    val transform = ExifUtils.getTransform(input)
                    val bitmap = input.use { BitmapFactory.decodeStream(input) }
                    val scaledAndRotatedBitmap = bitmap.scale(
                        SINGLE_CAPTURE_INLINE_MAX_SIDE_LEN_PIXELS
                    ).transform(transform)
                    putExtra("data", scaledAndRotatedBitmap)
                }

                is Uri -> {
                    // We saved the media (video), so return the URI that we saved.
                    data = input
                    flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    putExtra(MediaStore.EXTRA_OUTPUT, input)
                }

                else -> throw IllegalStateException("Input is not Uri or InputStream")
            }
        })

        finish()
    }

    private fun openSettings() {
        val intent = Intent(this, SettingsActivity::class.java)
        startActivity(intent)
    }

    private fun startTimerAndRun(runnable: () -> Unit) {
        // Allow forcing timer if requested by the assistant
        val timerModeSeconds =
            assistantIntent?.timerDurationSeconds ?: viewModel.timerMode.value.seconds

        if (timerModeSeconds <= 0 || !viewModel.canRestartCamera()) {
            runnable()
            return
        }

        val previousCameraState = viewModel.cameraState.value
        viewModel.cameraState.value = CameraState.COUNTDOWN

        countDownView.onPreviewAreaChanged(Rect().apply {
            viewFinder.getGlobalVisibleRect(this)
        })
        countDownView.startCountDown(timerModeSeconds) {
            viewModel.cameraState.value = previousCameraState
            runnable()
        }
    }

    /**
     * Show a toast warning the user that no camera is available and close the activity.
     */
    private fun noCamera() {
        Toast.makeText(
            this, R.string.error_no_cameras_available, Toast.LENGTH_LONG
        ).show()
        finish()
    }

    /**
     * Method called when a new media have been successfully captured and saved.
     * Keep track of media items captured while in a secure lockscreen state so that they
     * can be passed to the gallery for viewing without unlocking the device. However, if the
     * keyguard is no longer locked, clear any existing URIs, and do not add this one.
     */
    private fun onCapturedMedia(item: Uri?) {
        updateGalleryButton(item, true)

        if (!keyguardManager.isKeyguardLocked) {
            secureMediaUris.clear()
        } else {
            item?.let {
                secureMediaUris.addFirst(it)
            }
        }
    }

    /**
     * If keyguard is not locked, remove any URIs that were stored while in the secure camera state.
     * Otherwise, remove any URIs that no longer exist.
     */
    private fun updateSecureMediaUris(keyguardLocked: Boolean) {
        if (!keyguardLocked) {
            secureMediaUris.clear()
        } else {
            secureMediaUris.removeIf { !viewModel.fileExists(it) }
        }
    }

    private fun handleHardwareKeyDown(
        keyCode: Int, event: KeyEvent?
    ) = HardwareKey.match(keyCode)?.let { (hardwareKey, tempIncrease) ->
        val increase = when (viewModel.getHardwareKeyInvert(hardwareKey)) {
            true -> !tempIncrease
            false -> tempIncrease
        }

        val gestureAction = viewModel.getHardwareKeyAction(hardwareKey)

        if (gestureAction.isTwoWayAction && !hardwareKey.isTwoWayKey) {
            Log.wtf(
                LOG_TAG,
                "${gestureAction.name} requires two-way key but ${hardwareKey.name} is not"
            )
            return@let true
        }

        when (gestureAction) {
            GestureAction.SHUTTER -> {
                if (event?.repeatCount == 0 && viewModel.isShutterButtonEnabled.value) {
                    if (viewModel.cameraMode.value == CameraMode.VIDEO) {
                        volumeShutterConsumedOnDown = true
                        shutterButton.performClick()
                    } else if (viewModel.cameraMode.value != CameraMode.QR) {
                        volumeShutterConsumedOnDown = false
                        shutterLongPressTriggered = false
                        shutterButton.animatePressDown()
                        if (viewModel.canBurstCapture()) {
                            handler.removeMessages(MSG_SHUTTER_LONG_PRESS)
                            handler.sendEmptyMessageDelayed(
                                MSG_SHUTTER_LONG_PRESS,
                                SHUTTER_LONG_PRESS_MS,
                            )
                        }
                    }
                }
                true
            }

            GestureAction.FOCUS -> {
                if (event?.repeatCount == 0) {
                    val cx = viewFinder.width / 2f
                    val cy = viewFinder.height / 2f
                    val point = viewFinder.meteringPointFactory.createPoint(cx, cy)
                    val action = FocusMeteringAction.Builder(point).build()
                    focusOverlayView.showFocusStart(cx, cy, locked = false)
                    val future = viewModel.cameraController.cameraControl?.startFocusAndMetering(action)
                    future?.addListener(
                        {
                            val ok = runCatching { future.get().isFocusSuccessful }.getOrDefault(true)
                            focusOverlayView.onFocusCompleted(ok)
                        },
                        ContextCompat.getMainExecutor(this),
                    )
                }
                true
            }

            GestureAction.MIC_MUTE -> {
                if (viewModel.cameraMode.value == CameraMode.VIDEO && micButton.isEnabled &&
                    event?.repeatCount == 0
                ) {
                    viewModel.toggleVideoMicrophoneEnabled()
                }
                true
            }

            GestureAction.ZOOM -> {
                val nextZoom = viewModel.stepZoom(increase)
                if (nextZoom != null) {
                    volumeKeyZoomActive = true
                    showArcZoomSlider(autoHide = false)
                    showZoomHud(nextZoom, autoHide = false)
                }
                true
            }

            GestureAction.DEFAULT -> {
                if (hardwareKey.supportsDefault) {
                    super.onKeyDown(keyCode, event)
                } else {
                    Log.wtf(
                        LOG_TAG,
                        "Got GestureAction.DEFAULT for ${hardwareKey.name} which doesn't support it"
                    )
                    true
                }
            }

            GestureAction.NOTHING -> {
                // Do nothing
                true
            }
        }
    }

    private fun handleHardwareKeyUp(
        keyCode: Int, event: KeyEvent?
    ) = HardwareKey.match(keyCode)?.let { (hardwareKey, _) ->
        val gestureAction = viewModel.getHardwareKeyAction(hardwareKey)

        if (gestureAction.isTwoWayAction && !hardwareKey.isTwoWayKey) {
            Log.wtf(
                LOG_TAG,
                "${gestureAction.name} requires two-way key but ${hardwareKey.name} is not"
            )
            return@let true
        }

        when (gestureAction) {
            GestureAction.SHUTTER -> {
                handler.removeMessages(MSG_SHUTTER_LONG_PRESS)
                shutterButton.animatePressRelease()
                if (shutterLongPressTriggered) {
                    shutterLongPressTriggered = false
                    viewModel.stopBurstCapture()
                } else if (!volumeShutterConsumedOnDown &&
                    viewModel.cameraMode.value != CameraMode.QR &&
                    viewModel.isShutterButtonEnabled.value
                ) {
                    shutterButton.performClick()
                }
                volumeShutterConsumedOnDown = false
                true
            }

            GestureAction.FOCUS -> {
                true
            }

            GestureAction.MIC_MUTE -> {
                true
            }

            GestureAction.ZOOM -> {
                if (volumeKeyZoomActive) {
                    volumeKeyZoomActive = false
                    if (!viewModel.isBurstCapturing.value) {
                        hideBigCenterHud()
                    }
                    scheduleHideArcZoomSlider()
                }
                true
            }

            GestureAction.DEFAULT -> {
                if (hardwareKey.supportsDefault) {
                    super.onKeyUp(keyCode, event)
                } else {
                    Log.wtf(
                        LOG_TAG,
                        "Got GestureAction.DEFAULT for ${hardwareKey.name} which doesn't support it"
                    )
                    true
                }
            }

            GestureAction.NOTHING -> {
                // Do nothing
                true
            }
        }
    }

    companion object {
        private val LOG_TAG = CameraActivity::class.simpleName!!

        private const val CAMERA_REBUILD_DELAY_MS = 200L

        private const val MSG_HIDE_ZOOM_SLIDER = 0
        private const val MSG_HIDE_FOCUS_RING = 1
        private const val MSG_HIDE_EXPOSURE_SLIDER = 2
        private const val MSG_ON_PINCH_TO_ZOOM = 3
        private const val MSG_SHUTTER_LONG_PRESS = 4
        private const val MSG_HIDE_BIG_HUD = 5

        private const val SHUTTER_LONG_PRESS_MS = 800L
        private const val ZOOM_SLIDER_AUTO_HIDE_MS = 1500L
        private const val ZOOM_HUD_HOLD_MS = 350L
        private val BURST_COUNT_FORMATTER = DecimalFormat("00")

        // We need to return something small enough so as not to overwhelm Binder. 1MB is the
        // per-process limit across all transactions. Camera2 sets a max pixel count of 51200.
        // We set a max side length of 256, for a max pixel count of 65536. Even at 4 bytes per
        // pixel, this is only 256K, well within the limits. (Note: It's not clear if any modern
        // app expects a photo to be returned inline, rather than providing an output URI.)
        // https://developer.android.com/guide/components/activities/parcelables-and-bundles#sdbp
        private const val SINGLE_CAPTURE_INLINE_MAX_SIDE_LEN_PIXELS = 256

        private val SHARP_INTERPOLATOR = PathInterpolator(0.33f, 0f, 0.67f, 1f)
        private val STANDARD_INTERPOLATOR = PathInterpolator(0.4f, 0f, 0.2f, 1f)

        private val EXPOSURE_LEVEL_FORMATTER = DecimalFormat("+#;-#")

    }
}
