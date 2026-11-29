/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.viewmodels

import android.animation.ValueAnimator
import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraMetadata
import android.graphics.ImageFormat
import android.location.LocationManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.OrientationEventListener
import androidx.camera.core.AspectRatio
import androidx.camera.core.ExperimentalZeroShutterLag
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.extensions.ExtensionMode
import androidx.camera.video.Quality
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.video.AudioConfig
import androidx.core.animation.addListener
import androidx.core.content.ContextCompat
import androidx.core.location.LocationRequestCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asFlow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import org.lineageos.aperture.ext.applicationContext
import org.lineageos.aperture.ext.broadcastReceiverFlow
import org.lineageos.aperture.ext.flashMode
import org.lineageos.aperture.ext.locationFlow
import org.lineageos.aperture.ext.mapToRange
import org.lineageos.aperture.ext.next
import org.lineageos.aperture.ext.nextPowerOfTwo
import org.lineageos.aperture.ext.previous
import org.lineageos.aperture.ext.previousPowerOfTwo
import org.lineageos.aperture.ext.thermalStatusFlow
import org.lineageos.aperture.models.Camera
import org.lineageos.aperture.models.CameraConfiguration
import org.lineageos.aperture.models.CameraFacing
import org.lineageos.aperture.models.CameraMode
import org.lineageos.aperture.models.CameraState
import org.lineageos.aperture.models.CameraUiMode
import org.lineageos.aperture.models.ColorCorrectionAberrationMode
import org.lineageos.aperture.models.DistortionCorrectionMode
import org.lineageos.aperture.models.EdgeMode
import org.lineageos.aperture.models.Event
import org.lineageos.aperture.models.FlashMode
import org.lineageos.aperture.models.GridMode
import org.lineageos.aperture.models.HardwareKey
import org.lineageos.aperture.models.HotPixelMode
import org.lineageos.aperture.models.IslandItem
import org.lineageos.aperture.models.MoreModeItem
import org.lineageos.aperture.models.NoiseReductionMode
import org.lineageos.aperture.models.PhotoOutputFormat
import org.lineageos.aperture.models.PortraitEffectsState
import org.lineageos.aperture.models.ProControlsState
import org.lineageos.aperture.models.Rotation
import org.lineageos.aperture.models.ShadingMode
import org.lineageos.aperture.models.ThermalStatus
import org.lineageos.aperture.models.TimerMode
import org.lineageos.aperture.qr.QrImageAnalyzer
import org.lineageos.aperture.repositories.CameraRepository
import org.lineageos.aperture.utils.CameraSoundsUtils
import org.lineageos.aperture.utils.HuaweiSuperNight
import org.lineageos.aperture.utils.StorageUtils
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.safeCast

/**
 * [ViewModel] representing a camera session. This data is used to receive
 * live data regarding the setting currently enabled.
 */
class CameraViewModel(application: Application) : ApertureViewModel(application) {
    // System services
    private val locationManager = applicationContext.getSystemService(LocationManager::class.java)
    private val powerManager = applicationContext.getSystemService(PowerManager::class.java)

    // Camera sounds
    val cameraSoundsUtils = CameraSoundsUtils(applicationContext, preferencesRepository)

    // Orientation
    private val orientation = callbackFlow {
        val orientationEventListener = object : OrientationEventListener(applicationContext) {
            override fun onOrientationChanged(orientation: Int) {
                trySend(orientation)
            }
        }

        orientationEventListener.enable()

        awaitClose {
            orientationEventListener.disable()
        }
    }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    /**
     * [ExecutorService] for camera related operations.
     */
    val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    /**
     * CameraX's [LifecycleCameraController].
     */
    val cameraController = LifecycleCameraController(applicationContext)

    /**
     * Mutex used to rebind the camera.
     */
    val rebindMutex = Mutex()

    /**
     * Mutex used to zoom the camera.
     */
    private var zoomGestureMutex = Mutex()

    /**
     * QR image analyzer.
     */
    val qrImageAnalyzer = QrImageAnalyzer(applicationContext, viewModelScope)

    /**
     * Do not emit here directly, use [emitEvent].
     */
    private val _event = MutableSharedFlow<Event>()

    /**
     * Events.
     */
    val event = _event.asSharedFlow()

    /**
     * The initial camera mode.
     */
    var initialCameraMode = preferencesRepository.lastCameraMode.value

    /**
     * The initial camera facing.
     */
    var initialCameraFacing = preferencesRepository.lastCameraFacing.value

    /**
     * Whether the current session is in single capture mode.
     */
    val inSingleCaptureMode = MutableStateFlow(false)

    private val _cameraConfiguration = MutableStateFlow<CameraConfiguration?>(null)
    val cameraConfiguration = _cameraConfiguration
        .filterNotNull()
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            replay = 1,
        )

    /**
     * The current camera.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val camera = cameraConfiguration
        .mapLatest { cameraConfiguration -> cameraConfiguration.camera }
        .flowOn(Dispatchers.IO)
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1,
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val cameraFacing = camera
        .mapLatest { camera -> camera.cameraFacing }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = preferencesRepository.lastCameraFacing.value,
        )

    /**
     * The current camera mode.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val cameraMode = cameraConfiguration
        .mapLatest { cameraConfiguration -> cameraConfiguration.cameraMode }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.lastCameraMode.value,
        )

    /**
     * The list of [Camera]s to use for cycling.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val camerasForCycling = combine(
        cameraRepository.cameras,
        cameraMode,
    ) { cameras, cameraMode ->
        cameras.filter { it.supportsCameraMode(cameraMode) }.groupBy(Camera::cameraFacing)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = mapOf(),
        )

    /**
     * The [CameraMode]s at least one camera supports.
     */
    val availableCameraModes = cameraRepository.cameras
        .map { cameras ->
            CameraMode.entries.filter { cameraMode ->
                cameras.any { it.supportsCameraMode(cameraMode) }
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = CameraMode.entries.filter { it != CameraMode.MACRO },
        )

    private val _uiMode = MutableStateFlow(CameraUiMode.PHOTO)
    val uiMode = _uiMode.asStateFlow()

    private val _activeMoreSubMode = MutableStateFlow<MoreModeItem?>(null)
    val activeMoreSubMode = _activeMoreSubMode.asStateFlow()

    private val _isMoreGridVisible = MutableStateFlow(false)
    val isMoreGridVisible = _isMoreGridVisible.asStateFlow()

    private val _photoHdrEnabled = MutableStateFlow(
        preferencesRepository.photoEffect.value == ExtensionMode.HDR
    )

    val availableUiModes = cameraRepository.cameras
        .map { cameras ->
            buildList {
                val photoCameras = cameras.filter { it.supportsCameraMode(CameraMode.PHOTO) }
                if (photoCameras.any { it.supportsExtensionMode(ExtensionMode.NIGHT) }) {
                    add(CameraUiMode.NIGHT)
                }
                if (photoCameras.any { it.supportsExtensionMode(ExtensionMode.BOKEH) }) {
                    add(CameraUiMode.PORTRAIT)
                }
                if (photoCameras.isNotEmpty()) {
                    add(CameraUiMode.PHOTO)
                }
                if (cameras.any { it.supportsCameraMode(CameraMode.VIDEO) }) {
                    add(CameraUiMode.VIDEO)
                }
                if (cameras.any { it.supportsCameraMode(CameraMode.MACRO) }) {
                    add(CameraUiMode.MACRO)
                }
                if (photoCameras.any {
                        overlaysRepository.enableHuaweiCameraModes || it.supportsManualControls
                    }
                ) {
                    add(CameraUiMode.PRO)
                }
                add(CameraUiMode.MORE)
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = listOf(CameraUiMode.PHOTO, CameraUiMode.VIDEO, CameraUiMode.MORE),
        )

    val availableMoreItems = combine(
        cameraRepository.cameras,
        inSingleCaptureMode,
    ) { cameras, singleCapture ->
        buildList {
            if (overlaysRepository.enableHighResolution &&
                !singleCapture &&
                cameras.any { it.supportsCameraMode(CameraMode.PHOTO) && it.supportsHighResolution }
            ) {
                add(MoreModeItem.HIGH_RES)
            }
            if (cameras.any { it.supportsCameraMode(CameraMode.QR) }) {
                add(MoreModeItem.QR)
            }
            if (cameras.any {
                    it.supportsCameraMode(CameraMode.PHOTO) &&
                        it.supportsExtensionMode(ExtensionMode.HDR)
                }
            ) {
                add(MoreModeItem.HDR)
            }
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = listOf(MoreModeItem.QR),
        )

    val highResolutionMegapixels = cameraRepository.cameras
        .map { cameras ->
            cameras.filter { it.supportsCameraMode(CameraMode.PHOTO) && it.supportsHighResolution }
                .maxOfOrNull { it.highResolutionMegapixels } ?: 0
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = 0,
        )

    /**
     * Flow used for camera mode animations.
     */
    val cameraModeTransition = cameraMode
        .runningFold(null as CameraMode? to cameraMode.value) { acc, value ->
            acc.second to value
        }
        .flowOn(Dispatchers.IO)
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
        )

    /**
     * Pair of active camera to the available cameras.
     */
    val lenses = combine(
        cameraRepository.cameras,
        cameraConfiguration,
    ) { cameras, cameraConfiguration ->
        val camera = cameraConfiguration.camera

        camera to cameras.filter {
            it.cameraFacing == camera.cameraFacing
                    && it.supportsCameraMode(cameraConfiguration.cameraMode)
                    && (cameraConfiguration !is CameraConfiguration.Video
                    || it.supportsVideoFrameRate(
                cameraConfiguration.videoQuality,
                cameraConfiguration.videoFrameRate,
            ))
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = null to listOf(),
        )

    /**
     * CameraX's state of the current camera.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val cameraXCameraState = camera
        .flatMapLatest { camera ->
            camera.cameraXCameraState
        }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    /**
     * Current camera state.
     */
    val cameraState = MutableStateFlow(CameraState.IDLE)

    private val _burstCount = MutableStateFlow(0)
    val burstCount = _burstCount.asStateFlow()

    private val _isBurstCapturing = MutableStateFlow(false)
    val isBurstCapturing = _isBurstCapturing.asStateFlow()

    private val _aeAfLocked = MutableStateFlow(false)
    val aeAfLocked = _aeAfLocked.asStateFlow()

    private var burstStopRequested = false
    private var burstInFlight = false

    /**
     * Current screen rotation.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val screenRotation = orientation
        .filter { it != OrientationEventListener.ORIENTATION_UNKNOWN }
        .mapLatest { orientation ->
            Rotation.fromDegreesInAperture(orientation)
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = Rotation.ROTATION_0
        )

    /**
     * Captured media [Uri]s
     */
    val capturedMedia = mediaRepository.capturedMedia()
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = listOf(),
        )

    /**
     * The current list of supported [FlashMode]s.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val supportedFlashModes = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            cameraConfiguration.cameraMode.supportedFlashModes.intersect(
                cameraConfiguration.camera.supportedFlashModes
            )
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = setOf()
        )

    /**
     * Whether force torch mode should be enabled.
     */
    private val forceTorch = MutableStateFlow(false)

    /**
     * Whether QR torch mode should be enabled.
     */
    private val qrFlashMode = MutableStateFlow(FlashMode.OFF)

    /**
     * The user selected flash mode.
     */
    private val wantedFlashMode = combine(
        cameraConfiguration,
        preferencesRepository.photoFlashMode,
        preferencesRepository.videoFlashMode,
        qrFlashMode,
    ) { cameraConfiguration, photoFlashMode, videoFlashMode, qrFlashMode ->
        when (cameraConfiguration.cameraMode) {
            CameraMode.PHOTO, CameraMode.MACRO -> photoFlashMode
            CameraMode.VIDEO -> videoFlashMode
            CameraMode.QR -> qrFlashMode
        }
    }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.Eagerly,
            replay = 1
        )

    /**
     * The flash mode that will actually be used.
     */
    val flashMode = combine(
        supportedFlashModes,
        wantedFlashMode,
        forceTorch,
        cameraConfiguration,
    ) { supportedFlashModes, wantedFlashMode, forceTorch, cameraConfiguration ->
        val flashMode = wantedFlashMode.takeIf { it in supportedFlashModes } ?: FlashMode.OFF

        val shouldForceTorch = forceTorch
                && cameraConfiguration.cameraMode.capturesPhotos
                && FlashMode.TORCH in cameraConfiguration.camera.supportedFlashModes

        when (shouldForceTorch) {
            true -> FlashMode.TORCH
            false -> flashMode
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = FlashMode.OFF
        )

    /**
     * Whether the user should be able to cycle between different flash modes.
     */
    val isFlashButtonEnabled = combine(
        cameraState,
        cameraMode,
    ) { cameraState, cameraMode ->
        cameraState == CameraState.IDLE || cameraMode == CameraMode.VIDEO
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    /**
     * Grid mode.
     */
    val gridMode = combine(
        preferencesRepository.lastGridMode,
        cameraConfiguration,
    ) { gridMode, cameraConfiguration ->
        gridMode.takeIf { cameraConfiguration.cameraMode != CameraMode.QR } ?: GridMode.OFF
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = GridMode.OFF
        )

    /**
     * Timer mode.
     */
    val timerMode = preferencesRepository.timerMode
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = TimerMode.OFF
        )

    /**
     * Whether the leveler is enabled.
     */
    val levelerEnabled = preferencesRepository.leveler
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    /**
     * Whether screen brightness should be forced to full.
     */
    val fullScreenBrightness = preferencesRepository.brightScreen
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        powerManager.thermalStatusFlow().mapLatest { thermalStatus ->
            when (thermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> ThermalStatus.NONE
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalStatus.LIGHT
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalStatus.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalStatus.SEVERE
                PowerManager.THERMAL_STATUS_CRITICAL -> ThermalStatus.CRITICAL
                PowerManager.THERMAL_STATUS_EMERGENCY -> ThermalStatus.EMERGENCY
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalStatus.SHUTDOWN
                else -> error("Unknown thermal status: $thermalStatus")
            }
        }
    } else {
        flowOf(ThermalStatus.NONE)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = ThermalStatus.NONE,
        )

    /**
     * The current zoom state.
     */
    val zoomState = cameraController.zoomState.asFlow()
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = null
        )

    val tapToFocusInfoState = cameraController.tapToFocusInfoState.asFlow()
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    @Suppress("MissingPermission")
    val location = locationManager.locationFlow(
        LocationRequestCompat.Builder(1000)
            .setMinUpdateDistanceMeters(1f)
            .setQuality(LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY)
            .build()
    )
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = null
        )

    val saveLocation = combine(
        preferencesRepository.saveLocation,
        inSingleCaptureMode,
    ) { saveLocation, inSingleCaptureMode ->
        when (inSingleCaptureMode) {
            true -> false
            false -> saveLocation
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = preferencesRepository.saveLocation,
        )

    private val batteryIntent = applicationContext.broadcastReceiverFlow(
        IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    )
        .onStart { emit(null) }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = null
        )

    /**
     * The current, exposure compensation level, from 0 to 1
     */
    private val exposureCompensationLevel = MutableStateFlow(0.5f)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val exposureCompensationRange = cameraConfiguration
        .mapLatest { it.camera.exposureCompensationRange }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    val exposureCompensationRangeToLevel = combine(
        exposureCompensationLevel,
        exposureCompensationRange,
    ) { exposureCompensationLevel, exposureCompensationRange ->
        exposureCompensationRange to exposureCompensationLevel
    }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val exposureCompensationIndex = exposureCompensationRangeToLevel
        .mapLatest { (exposureCompensationLevel, exposureCompensationRange) ->
            Int.mapToRange(exposureCompensationLevel, exposureCompensationRange)
        }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    val isShutterButtonEnabled = combine(
        cameraMode,
        cameraState,
    ) { cameraMode, cameraState ->
        when (cameraState) {
            CameraState.IDLE -> true
            CameraState.COUNTDOWN -> true
            CameraState.TAKING_PHOTO -> false
            CameraState.PRE_RECORDING_VIDEO -> false
            CameraState.RECORDING_VIDEO -> true
            CameraState.RECORDING_VIDEO_PAUSED -> true
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    // Photo

    /**
     * Photo capture mode.
     * @see ImageCapture.CaptureMode
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val photoCaptureMode = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Photo -> cameraConfiguration.photoCaptureMode
                else -> preferencesRepository.photoCaptureMode.value
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.photoCaptureMode.value,
        )

    /**
     * Photo aspect ratio.
     * @see AspectRatio.Ratio
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val photoAspectRatio = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Photo -> cameraConfiguration.photoAspectRatio
                else -> preferencesRepository.photoAspectRatio.value
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.photoAspectRatio.value,
        )

    /**
     * Whether high resolution photos are available and enabled, null when unavailable.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val photoHighResolution = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Photo -> cameraConfiguration.takeIf {
                    supportsPhotoHighResolution(it.camera)
                }?.enableHighResolution

                else -> null
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = null,
        )

    /**
     * Whether zoom is locked to 1x, the HAL can't crop high resolution captures.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val isZoomLocked = photoHighResolution
        .mapLatest { photoHighResolution -> photoHighResolution == true }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false,
        )

    /**
     * Photo effect.
     * @see ExtensionMode.Mode
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val photoEffect = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            cameraConfiguration.extensionMode
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.photoEffect.value,
        )

    /**
     * Whether the user should be able to select a photo effect.
     */
    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    val isPhotoEffectButtonVisible = combine(
        cameraConfiguration,
        cameraMode,
        photoCaptureMode,
    ) { cameraConfiguration, cameraMode, photoCaptureMode ->
        cameraMode.capturesPhotos &&
                photoCaptureMode != ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG &&
                cameraConfiguration.camera.supportedExtensionModes.size > 1
    }

    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    val isHdrToggleAvailable = combine(
        cameraConfiguration,
        uiMode,
        activeMoreSubMode,
        photoCaptureMode,
    ) { cameraConfiguration, uiMode, activeMoreSubMode, photoCaptureMode ->
        uiMode == CameraUiMode.PHOTO &&
                activeMoreSubMode == null &&
                photoCaptureMode != ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG &&
                cameraConfiguration.camera.supportsExtensionMode(ExtensionMode.HDR)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false,
        )

    val enableHuaweiCameraModes get() = overlaysRepository.enableHuaweiCameraModes

    private val _superNightStage = MutableStateFlow<HuaweiSuperNight.Stage>(
        HuaweiSuperNight.Stage.Idle
    )
    val superNightStage = _superNightStage.asStateFlow()

    private val _superNightExposureMs = MutableStateFlow<Long?>(null)
    val superNightExposureMs = _superNightExposureMs.asStateFlow()

    fun usesHuaweiSuperNight(cameraConfiguration: CameraConfiguration) =
        enableHuaweiCameraModes
                && cameraConfiguration is CameraConfiguration.Photo
                && cameraConfiguration.extensionMode == ExtensionMode.NIGHT
                && !cameraConfiguration.camera.supportsCameraXExtensionMode(ExtensionMode.NIGHT)
                && cameraConfiguration.camera.supportsHuaweiSuperNight

    private val _proControls = MutableStateFlow(ProControlsState())
    val proControls = _proControls.asStateFlow()

    private val _portraitEffects = MutableStateFlow(PortraitEffectsState())
    val portraitEffects = _portraitEffects.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val isProControlsAvailable = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            cameraConfiguration is CameraConfiguration.Photo &&
                    !cameraConfiguration.camera.isMacro &&
                    (overlaysRepository.enableHuaweiCameraModes ||
                            cameraConfiguration.camera.supportsManualControls)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false,
        )

    // Video

    /**
     * Video quality.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val videoQuality = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Video -> cameraConfiguration.videoQuality
                else -> preferencesRepository.videoQuality.value
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.videoQuality.value,
        )

    val isVideoQualityButtonEnabled = combine(
        camera,
        cameraState,
    ) { camera, cameraState ->
        cameraState == CameraState.IDLE && camera.supportedVideoQualities.size > 1
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false,
        )

    /**
     * Video frame rate.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val videoFrameRate = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Video -> cameraConfiguration.videoFrameRate
                else -> preferencesRepository.videoFrameRate.value
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.videoFrameRate.value,
        )

    val isVideoFrameRateButtonEnabled = combine(
        cameraConfiguration,
        cameraState,
    ) { cameraConfiguration, cameraState ->
        cameraState == CameraState.IDLE && when (cameraConfiguration) {
            is CameraConfiguration.Video -> {
                val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                    cameraConfiguration.videoQuality
                ] ?: error("Video quality not supported")

                videoQualityInfo.supportedFrameRates.size > 1
            }

            else -> false
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false,
        )

    /**
     * Video dynamic range.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val videoDynamicRange = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Video -> cameraConfiguration.videoDynamicRange
                else -> preferencesRepository.videoDynamicRange.value
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.videoDynamicRange.value,
        )

    val isVideoDynamicRangeButtonEnabled = combine(
        cameraConfiguration,
        cameraState,
    ) { cameraConfiguration, cameraState ->
        cameraState == CameraState.IDLE && when (cameraConfiguration) {
            is CameraConfiguration.Video -> {
                val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                    cameraConfiguration.videoQuality
                ] ?: error("Video quality not supported")

                videoQualityInfo.supportedDynamicRanges.size > 1
            }

            else -> false
        }
    }

    /**
     * Video mic mode.
     */
    val videoMicMode = MutableStateFlow(preferencesRepository.videoMicMode.value)

    /**
     * Video [AudioConfig].
     */
    var videoAudioConfig: AudioConfig = AudioConfig.AUDIO_DISABLED

    /**
     * Video [Recording].
     */
    val videoRecording = MutableStateFlow<Recording?>(null)

    val isVideoMicButtonEnabled = combine(
        cameraState,
        videoRecording,
    ) { cameraState, videoRecording ->
        cameraState == CameraState.IDLE || videoRecording?.isAudioSourceConfigured == true
    }

    /**
     * Video recording duration.
     */
    val videoRecordingDuration = MutableStateFlow(0L)

    /**
     * Video record event.
     */
    val videoRecordEvent = MutableSharedFlow<VideoRecordEvent>()

    // QR

    /**
     * QR result.
     */
    val qrResult = qrImageAnalyzer.qrResult
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
        )

    /**
     * Whether the camera can be flipped.
     */
    val canFlipCamera = combine(
        camerasForCycling,
        cameraState,
    ) { camerasForCycling, cameraState ->
        camerasForCycling.keys.size > 1 && !cameraState.isRecordingVideo
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    /**
     * Island items.
     */
    val islandItems = combine(
        cameraConfiguration,
        videoMicMode,
        batteryIntent,
        thermalStatus,
    ) { cameraConfiguration, videoMicMode, batteryIntent, thermalStatus ->
        buildList {
            when (thermalStatus) {
                ThermalStatus.NONE,
                ThermalStatus.LIGHT -> Unit

                ThermalStatus.MODERATE,
                ThermalStatus.SEVERE -> add(
                    IslandItem.ThermalThrottling(false)
                )

                ThermalStatus.CRITICAL,
                ThermalStatus.EMERGENCY,
                ThermalStatus.SHUTDOWN -> add(
                    IslandItem.ThermalThrottling(true)
                )
            }

            batteryIntent?.let {
                val level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)

                val percentage = level.times(100).div(scale)

                if (percentage <= 15) {
                    add(
                        IslandItem.LowBattery(
                            isCharging = it.getIntExtra(
                                BatteryManager.EXTRA_PLUGGED,
                                0,
                            ) != 0,
                        )
                    )
                }

                when (cameraConfiguration) {
                    is CameraConfiguration.Photo -> {
                        when (cameraConfiguration.photoOutputFormat) {
                            PhotoOutputFormat.JPEG -> {}

                            PhotoOutputFormat.JPEG_ULTRA_HDR -> add(
                                IslandItem.PhotoJpegUltraHdr
                            )

                            PhotoOutputFormat.RAW -> add(
                                IslandItem.PhotoRawEnabled(false)
                            )

                            PhotoOutputFormat.RAW_JPEG -> add(
                                IslandItem.PhotoRawEnabled(true)
                            )
                        }
                    }

                    is CameraConfiguration.Video -> {
                        if (!videoMicMode) {
                            add(IslandItem.VideoMicMuted)
                        }
                    }

                    is CameraConfiguration.Qr -> {}
                }
            }
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = listOf(),
        )

    init {
        viewModelScope.launch {
            launch {
                flashMode.collectLatest { flashMode ->
                    cameraController.flashMode = flashMode
                }
            }

            launch {
                exposureCompensationIndex.collectLatest { exposureCompensationIndex ->
                    cameraController.cameraControl?.setExposureCompensationIndex(
                        exposureCompensationIndex
                    )
                }
            }

            launch {
                // Track all user preferences that requires a rebind
                combine<Any?, _>(
                    preferencesRepository.photoAspectRatio,
                    preferencesRepository.videoQuality,
                    preferencesRepository.photoCaptureMode,
                    preferencesRepository.enableZsl,
                    preferencesRepository.usePhotoJpegUltraHdr,
                    preferencesRepository.enableRawImageCapture,
                    preferencesRepository.disableJpegWithRaw,
                    preferencesRepository.videoStabilization,
                    preferencesRepository.videoMirrorMode,
                    preferencesRepository.edgeMode,
                    preferencesRepository.noiseReductionMode,
                    preferencesRepository.shadingMode,
                    preferencesRepository.colorCorrectionAberrationMode,
                    preferencesRepository.distortionCorrectionMode,
                    preferencesRepository.hotPixelMode,
                ) { }.drop(1).collectLatest {
                    updateConfiguration<CameraConfiguration> { cameraConfiguration ->
                        val next = createInitialCameraConfiguration(
                            camera = cameraConfiguration.camera,
                            cameraMode = cameraConfiguration.cameraMode,
                        )
                        if (next == cameraConfiguration) cameraConfiguration else next
                    }
                }
            }
        }
    }

    override fun onCleared() {
        stopBurstCapture()
        cameraController.unbind()

        cameraExecutor.shutdown()

        cameraSoundsUtils.release()
    }

    /**
     * Initialize [cameraConfiguration].
     * [initialCameraMode] and [initialCameraFacing] must be initialized.
     */
    suspend fun initializeCameraConfiguration(): Boolean {
        var cameraMode = initialCameraMode
        val cameraFacing = initialCameraFacing

        val camera = getSuitableCamera(
            cameraMode = cameraMode,
            cameraFacing = cameraFacing,
        ) ?: getSuitableCamera(
            cameraMode = CameraMode.PHOTO,
            cameraFacing = cameraFacing,
        )?.also { cameraMode = CameraMode.PHOTO } ?: return false

        val cameraConfiguration = createInitialCameraConfiguration(
            camera = camera,
            cameraMode = cameraMode,
        )

        _cameraConfiguration.value = cameraConfiguration
        syncUiModeFromConfiguration(cameraConfiguration)

        return true
    }

    private fun syncUiModeFromConfiguration(cameraConfiguration: CameraConfiguration) {
        _isMoreGridVisible.value = false
        when (cameraConfiguration) {
            is CameraConfiguration.Video -> {
                _uiMode.value = CameraUiMode.VIDEO
                _activeMoreSubMode.value = null
            }

            is CameraConfiguration.Qr -> {
                _uiMode.value = CameraUiMode.MORE
                _activeMoreSubMode.value = MoreModeItem.QR
            }

            is CameraConfiguration.Photo -> when {
                cameraConfiguration.cameraMode == CameraMode.MACRO -> {
                    _uiMode.value = CameraUiMode.MACRO
                    _activeMoreSubMode.value = null
                }

                cameraConfiguration.enableHighResolution -> {
                    _uiMode.value = CameraUiMode.MORE
                    _activeMoreSubMode.value = MoreModeItem.HIGH_RES
                }

                cameraConfiguration.extensionMode == ExtensionMode.NIGHT -> {
                    _uiMode.value = CameraUiMode.NIGHT
                    _activeMoreSubMode.value = null
                }

                cameraConfiguration.extensionMode == ExtensionMode.BOKEH -> {
                    _uiMode.value = CameraUiMode.PORTRAIT
                    _activeMoreSubMode.value = null
                }

                else -> {
                    _uiMode.value = CameraUiMode.PHOTO
                    _activeMoreSubMode.value = null
                }
            }
        }
    }

    /**
     * @see CameraRepository.getExtensionEnabledCameraSelector
     */
    fun getExtensionEnabledCameraSelector(
        camera: Camera,
        mode: Int,
    ) = cameraRepository.getExtensionEnabledCameraSelector(camera, mode)

    /**
     * Get whether we can restart the camera.
     */
    fun canRestartCamera() = cameraState.value == CameraState.IDLE

    /**
     * Select another camera.
     *
     * @param camera The new camera
     */
    fun selectCamera(
        camera: Camera,
    ) = updateConfiguration<CameraConfiguration> { cameraConfiguration ->
        if (_proControls.value.enabled && camera.cameraId != cameraConfiguration.camera.cameraId) {
            _proControls.value = ProControlsState(enabled = true)
        }
        createInitialCameraConfiguration(
            camera = camera,
            cameraMode = cameraConfiguration.cameraMode,
        )
    }

    fun canBurstCapture(): Boolean {
        if (cameraState.value != CameraState.IDLE || inSingleCaptureMode.value) {
            return false
        }
        val config = _cameraConfiguration.value as? CameraConfiguration.Photo ?: return false
        if (config.camera.cameraFacing != CameraFacing.BACK) {
            return false
        }
        if (config.enableHighResolution || config.extensionMode == ExtensionMode.NIGHT ||
            config.extensionMode == ExtensionMode.BOKEH
        ) {
            return false
        }
        if (_proControls.value.enabled || _isMoreGridVisible.value) {
            return false
        }
        if (timerMode.value != TimerMode.OFF) {
            return false
        }
        return true
    }

    fun startBurstCapture(): Boolean {
        if (!canBurstCapture() || _isBurstCapturing.value) {
            return false
        }
        _isBurstCapturing.value = true
        _burstCount.value = 0
        burstStopRequested = false
        burstInFlight = false
        cameraState.value = CameraState.TAKING_PHOTO
        cameraSoundsUtils.playBurstStart()
        takeNextBurstFrame()
        return true
    }

    fun stopBurstCapture() {
        if (!_isBurstCapturing.value) {
            return
        }
        burstStopRequested = true
        if (!burstInFlight) {
            finishBurstCapture()
        }
    }

    private fun takeNextBurstFrame() {
        if (!_isBurstCapturing.value) {
            return
        }
        if ((burstStopRequested && _burstCount.value >= MIN_BURST_COUNT) ||
            _burstCount.value >= MAX_BURST_COUNT
        ) {
            finishBurstCapture()
            return
        }
        burstInFlight = true
        val timestamp = System.currentTimeMillis()
        val outputOptions = StorageUtils.getPhotoMediaStoreOutputOptions(
            applicationContext.contentResolver,
            ImageCapture.Metadata().apply {
                location = this@CameraViewModel.location.value
            },
            "image/jpeg",
            timestamp,
            null,
        )
        cameraController.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(applicationContext),
            object : ImageCapture.OnImageSavedCallback {
                override fun onCaptureStarted() {
                    if (_isBurstCapturing.value) {
                        _burstCount.value = _burstCount.value + 1
                    }
                }

                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    burstInFlight = false
                    output.savedUri?.let {
                        mediaRepository.broadcastNewPicture(it)
                    }
                    emitEvent(Event.PhotoCaptureStatus.ImageSaved(output, null))

                    if (!_isBurstCapturing.value ||
                        (burstStopRequested && _burstCount.value >= MIN_BURST_COUNT) ||
                        _burstCount.value >= MAX_BURST_COUNT
                    ) {
                        finishBurstCapture()
                    } else {
                        takeNextBurstFrame()
                    }
                }

                override fun onError(exc: ImageCaptureException) {
                    burstInFlight = false
                    Log.e(LOG_TAG, "Burst frame failed", exc)
                    finishBurstCapture()
                }
            }
        )
    }

    private fun finishBurstCapture() {
        if (!_isBurstCapturing.value) {
            return
        }
        _isBurstCapturing.value = false
        burstStopRequested = false
        burstInFlight = false
        cameraSoundsUtils.playBurstStop()
        cameraState.value = CameraState.IDLE
    }

    fun takePhoto() {
        // Bail out if a photo is already being taken
        if (cameraState.value == CameraState.TAKING_PHOTO) {
            return
        }

        cameraState.value = CameraState.TAKING_PHOTO

        val config = _cameraConfiguration.value
        if (config != null && usesHuaweiSuperNight(config)) {
            viewModelScope.launch {
                val request = HuaweiSuperNight.newExposureTimeRequest()
                _superNightStage.value = HuaweiSuperNight.Stage.TryAe
                val exposureSeconds = HuaweiSuperNight.awaitExposureTime(
                    request, SUPER_NIGHT_TRY_AE_TIMEOUT_MS
                )
                if (exposureSeconds == null) {
                    Log.w(LOG_TAG, "Super night try AE returned no exposure time")
                }
                val rotation = (config.camera.sensorOrientation +
                        screenRotation.value.offset) % 360
                _superNightStage.value = HuaweiSuperNight.Stage.Exposing(rotation)
                val exposureMs = (exposureSeconds ?: 0).coerceAtLeast(0) * 1000L
                _superNightExposureMs.value = exposureMs
                delay(exposureMs)
                if (cameraState.value == CameraState.TAKING_PHOTO) {
                    capturePhoto()
                } else {
                    resetSuperNight()
                }
            }
            return
        }

        capturePhoto()
    }

    private fun resetSuperNight() {
        _superNightExposureMs.value = null
        _superNightStage.value = HuaweiSuperNight.Stage.Idle
    }

    private fun capturePhoto() {
        val photoOutputStream = if (inSingleCaptureMode.value) {
            ByteArrayOutputStream(SINGLE_CAPTURE_PHOTO_BUFFER_INITIAL_SIZE_BYTES)
        } else {
            null
        }

        val imageOutputFormat = cameraController.imageOutputFormat

        val mimeType = when (imageOutputFormat) {
            ImageCapture.OUTPUT_FORMAT_JPEG,
            ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR,
            ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> "image/jpeg"

            ImageCapture.OUTPUT_FORMAT_RAW -> "image/x-adobe-dng"

            else -> error("Unknown image output format")
        }

        val imageCount = AtomicInteger(
            when (imageOutputFormat) {
                ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> 2
                else -> 1
            }
        )

        // Create output options object which contains file + metadata
        val timestamp = System.currentTimeMillis()
        val outputOptions = StorageUtils.getPhotoMediaStoreOutputOptions(
            applicationContext.contentResolver,
            ImageCapture.Metadata().apply {
                if (!inSingleCaptureMode.value) {
                    location = this@CameraViewModel.location.value
                }
                if (cameraFacing.value == CameraFacing.FRONT) {
                    isReversedHorizontal = preferencesRepository.photoFfcMirror.value
                }
            },
            mimeType,
            timestamp,
            photoOutputStream,
        )

        // Set up image capture listener, which is triggered after photo has
        // been taken
        val onImageSavedCallback = object : ImageCapture.OnImageSavedCallback {
            override fun onCaptureStarted() {
                emitEvent(Event.PhotoCaptureStatus.CaptureStarted)

                cameraSoundsUtils.playShutterClick()
            }

            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                Log.d(
                    LOG_TAG,
                    "Photo capture succeeded: ${output.savedUri} format = ${output.imageFormat}"
                )

                if (!inSingleCaptureMode.value) {
                    output.savedUri?.let {
                        mediaRepository.broadcastNewPicture(it)
                    }
                }

                if (imageCount.decrementAndGet() == 0) {
                    resetSuperNight()
                    cameraState.value = CameraState.IDLE
                }

                // We only care about JPEG-like formats
                if (imageOutputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG
                    && output.imageFormat in RAW_FORMATS
                ) {
                    return
                }

                emitEvent(
                    Event.PhotoCaptureStatus.ImageSaved(
                        output,
                        photoOutputStream,
                    )
                )
            }

            override fun onError(exc: ImageCaptureException) {
                emitEvent(Event.PhotoCaptureStatus.Error(exc))

                Log.e(LOG_TAG, "Photo capture failed", exc)
                resetSuperNight()
                cameraState.value = CameraState.IDLE
            }
        }

        when (imageOutputFormat) {
            ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> {
                // Create output options object which contains raw file + metadata
                val rawOutputOptions = StorageUtils.getPhotoMediaStoreOutputOptions(
                    applicationContext.contentResolver,
                    ImageCapture.Metadata().apply {
                        if (!inSingleCaptureMode.value) {
                            location = this@CameraViewModel.location.value
                        }
                        if (cameraFacing.value == CameraFacing.FRONT) {
                            isReversedHorizontal = preferencesRepository.photoFfcMirror.value
                        }
                    },
                    "image/x-adobe-dng",
                    timestamp,
                )

                cameraController.takePicture(
                    rawOutputOptions,
                    outputOptions,
                    ContextCompat.getMainExecutor(applicationContext),
                    onImageSavedCallback,
                )
            }

            else -> cameraController.takePicture(
                outputOptions,
                ContextCompat.getMainExecutor(applicationContext),
                onImageSavedCallback,
            )
        }
    }

    fun captureVideo() {
        if (cameraState.value != CameraState.IDLE) {
            if (cameraController.isRecording) {
                // Stop the current recording session.
                videoRecording.value?.stop()
            }
            return
        }

        // Disallow state changes while we are about to prepare for recording video
        cameraState.value = CameraState.PRE_RECORDING_VIDEO

        // Update duration text
        videoRecordingDuration.value = 0L

        // Create output options object which contains file + metadata
        val outputOptions = StorageUtils.getVideoMediaStoreOutputOptions(
            applicationContext.contentResolver,
            System.currentTimeMillis(),
            location.value.takeUnless { inSingleCaptureMode.value }
        )

        // Play shutter sound
        val delayTime = if (cameraSoundsUtils.playStartVideoRecording()) 500L else 0L

        viewModelScope.launch {
            delay(delayTime)

            // Start recording
            videoRecording.value = cameraController.startRecording(
                outputOptions,
                videoAudioConfig,
                cameraExecutor,
            ) {
                viewModelScope.launch {
                    videoRecordEvent.emit(it)
                }

                when (it) {
                    is VideoRecordEvent.Start -> {
                        cameraState.value = CameraState.RECORDING_VIDEO
                    }

                    is VideoRecordEvent.Pause -> {
                        cameraSoundsUtils.playVideoPause()
                        cameraState.value = CameraState.RECORDING_VIDEO_PAUSED
                    }

                    is VideoRecordEvent.Resume -> {
                        cameraSoundsUtils.playVideoResume()
                        cameraState.value = CameraState.RECORDING_VIDEO
                    }

                    is VideoRecordEvent.Status -> {
                        videoRecordingDuration.value = it.recordingStats.recordedDurationNanos
                    }

                    is VideoRecordEvent.Finalize -> {
                        cameraSoundsUtils.playStopVideoRecording()
                        if (it.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) {
                            Log.d(
                                LOG_TAG,
                                "Video capture succeeded: ${it.outputResults.outputUri}",
                            )

                            if (!inSingleCaptureMode.value) {
                                mediaRepository.broadcastNewVideo(it.outputResults.outputUri)
                            }
                        }
                        cameraState.value = CameraState.IDLE
                        videoRecording.value = null
                    }
                }
            }
        }
    }

    fun onVideoRecordingStateButtonPress() {
        when (cameraState.value) {
            CameraState.RECORDING_VIDEO -> videoRecording.value?.pause()
            CameraState.RECORDING_VIDEO_PAUSED -> videoRecording.value?.resume()
            else -> error(
                "videoRecordingStateButton clicked while in invalid state: ${cameraState.value}"
            )
        }
    }

    /**
     * Flip the camera.
     */
    fun flipCamera() = updateConfiguration<CameraConfiguration> { cameraConfiguration ->
        val cameraForCycling = camerasForCycling.value

        val cameraFacing = cameraForCycling.keys.sortedWith(
            cameraFacingComparator
        ).next(cameraConfiguration.camera.cameraFacing) ?: error("No camera available")

        val camera = when (cameraFacing) {
            CameraFacing.UNKNOWN -> null
            CameraFacing.FRONT -> cameraRepository.mainFrontCamera
            CameraFacing.BACK -> cameraRepository.mainBackCamera
            CameraFacing.EXTERNAL -> null
        } ?: cameraForCycling[cameraFacing]?.firstOrNull() ?: error(
            "Camera with facing $cameraFacing not available"
        )

        preferencesRepository.lastCameraFacing.value = camera.cameraFacing

        emitEvent(Event.FlipCameraAnimation)

        if (_proControls.value.enabled) {
            _proControls.value = ProControlsState(enabled = true)
        }

        createInitialCameraConfiguration(
            camera = camera,
            cameraMode = cameraConfiguration.cameraMode,
        )
    }

    fun setCameraMode(
        cameraMode: CameraMode,
    ) = viewModelScope.launch {
        updateConfiguration<CameraConfiguration> { cameraConfiguration ->
            if (cameraConfiguration.cameraMode == cameraMode) {
                return@updateConfiguration cameraConfiguration
            }

            val camera = cameraConfiguration.camera.takeIf {
                it.supportsCameraMode(cameraMode)
            } ?: getSuitableCamera(
                cameraMode,
                cameraConfiguration.camera.cameraFacing,
            ) ?: run {
                Log.e(LOG_TAG, "No camera supports the requested camera mode $cameraMode")
                return@updateConfiguration cameraConfiguration
            }

            preferencesRepository.lastCameraMode.value = cameraMode

            createInitialCameraConfiguration(
                camera = camera,
                cameraMode = cameraMode,
            )
        }
    }

    /**
     * Switch to the previous camera mode.
     */
    fun previousCameraMode() =
        availableCameraModes.value.previous(cameraMode.value)?.let { setCameraMode(it) }

    fun nextCameraMode() =
        availableCameraModes.value.next(cameraMode.value)?.let { setCameraMode(it) }

    fun selectUiMode(mode: CameraUiMode) {
        if (cameraState.value != CameraState.IDLE || inSingleCaptureMode.value) {
            return
        }
        if (mode !in availableUiModes.value) {
            return
        }

        if (mode == CameraUiMode.MORE) {
            _uiMode.value = CameraUiMode.MORE
            _isMoreGridVisible.value = true
            return
        }

        _isMoreGridVisible.value = false
        _activeMoreSubMode.value = null
        _uiMode.value = mode

        when (mode) {
            CameraUiMode.NIGHT -> {
                _proControls.value = ProControlsState(enabled = false)
                applyPhotoUiMode(extensionMode = ExtensionMode.NIGHT, enableHighRes = false)
            }

            CameraUiMode.PORTRAIT -> {
                _proControls.value = ProControlsState(enabled = false)
                applyPhotoUiMode(extensionMode = ExtensionMode.BOKEH, enableHighRes = false)
            }

            CameraUiMode.PHOTO -> {
                _proControls.value = ProControlsState(enabled = false)
                val ext = if (_photoHdrEnabled.value) ExtensionMode.HDR else ExtensionMode.NONE
                applyPhotoUiMode(extensionMode = ext, enableHighRes = false)
            }

            CameraUiMode.VIDEO -> {
                _proControls.value = ProControlsState(enabled = false)
                setCameraMode(CameraMode.VIDEO)
            }

            CameraUiMode.MACRO -> {
                _proControls.value = ProControlsState(enabled = false)
                setCameraMode(CameraMode.MACRO)
            }

            CameraUiMode.PRO -> {
                applyPhotoUiMode(
                    extensionMode = ExtensionMode.NONE,
                    enableHighRes = false,
                    enablePro = true,
                )
            }

            CameraUiMode.MORE -> Unit
        }
    }

    fun selectMoreItem(item: MoreModeItem) {
        if (cameraState.value != CameraState.IDLE || inSingleCaptureMode.value) {
            return
        }
        _isMoreGridVisible.value = false

        when (item) {
            MoreModeItem.HIGH_RES -> {
                _uiMode.value = CameraUiMode.MORE
                _activeMoreSubMode.value = MoreModeItem.HIGH_RES
                _proControls.value = ProControlsState(enabled = false)
                applyPhotoUiMode(
                    extensionMode = ExtensionMode.NONE,
                    enableHighRes = true,
                    requireHighResCamera = true,
                )
            }

            MoreModeItem.QR -> {
                _uiMode.value = CameraUiMode.MORE
                _activeMoreSubMode.value = MoreModeItem.QR
                _proControls.value = ProControlsState(enabled = false)
                setCameraMode(CameraMode.QR)
            }

            MoreModeItem.HDR -> {
                _photoHdrEnabled.value = true
                selectUiMode(CameraUiMode.PHOTO)
            }
        }
    }

    fun exitMoreSubMode() {
        selectUiMode(CameraUiMode.PHOTO)
    }

    fun previousUiMode() {
        if (inSingleCaptureMode.value) {
            return
        }
        val modes = availableUiModes.value
        val idx = modes.indexOf(_uiMode.value)
        if (idx > 0) {
            selectUiMode(modes[idx - 1])
        }
    }

    fun nextUiMode() {
        if (inSingleCaptureMode.value) {
            return
        }
        val modes = availableUiModes.value
        val idx = modes.indexOf(_uiMode.value)
        if (idx in 0 until modes.lastIndex) {
            selectUiMode(modes[idx + 1])
        }
    }

    private fun applyPhotoUiMode(
        extensionMode: Int,
        enableHighRes: Boolean,
        enablePro: Boolean = false,
        requireHighResCamera: Boolean = false,
    ) = viewModelScope.launch {
        val current = _cameraConfiguration.value ?: return@launch
        val cameras = cameraRepository.cameras.first()

        val targetCamera = if (requireHighResCamera) {
            current.camera.takeIf {
                it.supportsCameraMode(CameraMode.PHOTO) && supportsPhotoHighResolution(it)
            } ?: cameras.firstOrNull {
                it.supportsCameraMode(CameraMode.PHOTO) && supportsPhotoHighResolution(it)
            } ?: return@launch
        } else {
            current.camera.takeIf {
                it.supportsCameraMode(CameraMode.PHOTO)
            } ?: getSuitableCamera(CameraMode.PHOTO, current.camera.cameraFacing) ?: return@launch
        }

        val resolvedExtension = extensionMode.takeIf {
            targetCamera.supportsExtensionMode(it)
        } ?: ExtensionMode.NONE

        preferencesRepository.lastCameraMode.value = CameraMode.PHOTO
        preferencesRepository.photoHighResolution.value = enableHighRes
        preferencesRepository.photoEffect.value = resolvedExtension

        val updated = updateConfiguration<CameraConfiguration> {
            createInitialCameraConfiguration(
                camera = targetCamera,
                cameraMode = CameraMode.PHOTO,
            )
        }
        if (updated) {
            _proControls.value = if (enablePro) {
                _proControls.value.copy(enabled = true)
            } else {
                ProControlsState(enabled = false)
            }
        }
    }

    /**
     * Cycle flash mode
     *
     * @param forceTorch Whether force torch mode should be toggled
     * @return true if the flash mode was changed, false otherwise
     */
    fun cycleFlashMode(forceTorch: Boolean): Boolean {
        val cameraConfiguration = _cameraConfiguration.value ?: return false

        // Long-press is supported only on photo mode and if torch mode is available
        val forceTorchAvailable = cameraConfiguration.cameraMode.capturesPhotos
                && cameraConfiguration.camera.supportedFlashModes.contains(FlashMode.TORCH)
        if (forceTorch && !forceTorchAvailable) {
            this.forceTorch.value = false

            return false
        }

        when (forceTorch) {
            true -> {
                this.forceTorch.value = this.forceTorch.value.not()
            }

            else -> when (this.forceTorch.value) {
                true -> {
                    // Just disable torch mode
                    this.forceTorch.value = false
                }

                false -> supportedFlashModes.value.toList().next(flashMode.value)?.let {
                    when (cameraConfiguration.cameraMode) {
                        CameraMode.PHOTO, CameraMode.MACRO ->
                            preferencesRepository.photoFlashMode.value = it

                        CameraMode.VIDEO -> preferencesRepository.videoFlashMode.value = it
                        CameraMode.QR -> qrFlashMode.value = it
                    }
                }
            }
        }

        // Check if we should show the force torch suggestion
        if (!preferencesRepository.forceTorchHelpShown.value) {
            if (forceTorch) {
                // The user figured it out by themself
                preferencesRepository.forceTorchHelpShown.value = true
            } else {
                emitEvent(Event.ShowForceTorchHelp)
            }
        }

        return true
    }

    /**
     * Set whether the force torch help has been shown.
     */
    fun setForceModeHelpShown(forceTorchHelpShown: Boolean) {
        preferencesRepository.forceTorchHelpShown.value = forceTorchHelpShown
    }

    /**
     * Cycle to the next grid mode.
     */
    fun cycleGridMode() {
        gridMode.value.next()?.let {
            preferencesRepository.lastGridMode.value = it
        }
    }

    /**
     * Toggle the timer mode.
     */
    fun toggleTimerMode() {
        timerMode.value.next()?.let {
            preferencesRepository.timerMode.value = it
        }
    }

    /**
     * Cycle the extension mode.
     */
    fun cycleExtensionMode() =
        updateConfiguration<CameraConfiguration.Photo> { cameraConfiguration ->
            val supportedExtensionModes = cameraConfiguration.camera.supportedExtensionModes
            val extensionMode = supportedExtensionModes.toList().sorted().next(
                cameraConfiguration.extensionMode
            ) ?: error("No extension mode supported by the camera")

            preferencesRepository.photoEffect.value = extensionMode

            cameraConfiguration.copy(
                extensionMode = extensionMode,
            )
        }

    fun togglePhotoHdr() =
        updateConfiguration<CameraConfiguration.Photo> { cameraConfiguration ->
            if (!cameraConfiguration.camera.supportsExtensionMode(ExtensionMode.HDR)) {
                return@updateConfiguration cameraConfiguration
            }

            val enableHdr = cameraConfiguration.extensionMode != ExtensionMode.HDR
            val extensionMode = if (enableHdr) {
                ExtensionMode.HDR
            } else {
                ExtensionMode.NONE
            }

            _photoHdrEnabled.value = enableHdr
            preferencesRepository.photoEffect.value = extensionMode

            cameraConfiguration.copy(
                extensionMode = extensionMode,
            )
        }

    fun toggleProMode() {
        if (!isProControlsAvailable.value) {
            return
        }
        if (_uiMode.value == CameraUiMode.PRO) {
            selectUiMode(CameraUiMode.PHOTO)
        } else {
            selectUiMode(CameraUiMode.PRO)
        }
    }

    fun setProMeteringMode(meteringMode: Int) {
        if (_proControls.value.enabled) {
            _proControls.value = _proControls.value.copy(meteringMode = meteringMode)
        }
    }

    fun setProIso(iso: Int?) {
        if (_proControls.value.enabled) {
            _proControls.value = _proControls.value.copy(iso = iso)
        }
    }

    fun setProExposureTime(exposureTimeNs: Long?) {
        if (_proControls.value.enabled) {
            _proControls.value = _proControls.value.copy(exposureTimeNs = exposureTimeNs)
        }
    }

    fun setProAfMode(afMode: Int, focusDistance: Float? = _proControls.value.focusDistance) {
        if (_proControls.value.enabled) {
            _proControls.value = _proControls.value.copy(
                afMode = afMode,
                focusDistance = if (afMode == 3) focusDistance else null,
            )
        }
    }

    fun setProWbKelvin(kelvin: Int?) {
        if (_proControls.value.enabled) {
            _proControls.value = _proControls.value.copy(
                wbKelvin = kelvin,
                awbMode = if (kelvin != null) null else _proControls.value.awbMode,
                awbLocked = if (kelvin != null) false else _proControls.value.awbLocked,
            )
        }
    }

    fun toggleProAeLock() {
        if (_proControls.value.enabled) {
            _proControls.value = _proControls.value.copy(aeLocked = !_proControls.value.aeLocked)
        }
    }

    fun toggleProAwbLock() {
        if (_proControls.value.enabled) {
            _proControls.value = _proControls.value.copy(awbLocked = !_proControls.value.awbLocked)
        }
    }

    fun setPortraitAperture(fStop: Float) {
        _portraitEffects.value = _portraitEffects.value.copy(apertureFStop = fStop)
    }

    fun setPortraitBeautyLevel(level: Int) {
        _portraitEffects.value = _portraitEffects.value.copy(beautyLevel = level.coerceIn(0, 10))
    }

    fun cycleProAwbMode() {
        if (!_proControls.value.enabled) {
            return
        }
        val modes = _cameraConfiguration.value?.camera?.supportedAwbModes
            ?.filter { it != CameraMetadata.CONTROL_AWB_MODE_OFF }
            ?.ifEmpty { listOf(CameraMetadata.CONTROL_AWB_MODE_AUTO) }
            ?: listOf(CameraMetadata.CONTROL_AWB_MODE_AUTO)
        val current = _proControls.value.awbMode
        val nextMode = if (current == null) {
            modes.firstOrNull { it != CameraMetadata.CONTROL_AWB_MODE_AUTO }
        } else {
            val idx = modes.indexOf(current)
            if (idx < 0 || idx + 1 >= modes.size) null else modes[idx + 1]
        }
        _proControls.value = _proControls.value.copy(
            awbMode = if (nextMode == CameraMetadata.CONTROL_AWB_MODE_AUTO) null else nextMode
        )
    }

    fun setProAwbMode(awbMode: Int?) {
        if (_proControls.value.enabled) {
            val resolved = if (awbMode == CameraMetadata.CONTROL_AWB_MODE_AUTO) null else awbMode
            _proControls.value = _proControls.value.copy(
                awbMode = resolved,
                wbKelvin = null,
                awbLocked = if (resolved != null) false else _proControls.value.awbLocked,
            )
        }
    }

    fun clearProManualExposure() {
        if (_proControls.value.enabled &&
            (_proControls.value.iso != null || _proControls.value.exposureTimeNs != null)
        ) {
            _proControls.value = _proControls.value.copy(iso = null, exposureTimeNs = null)
        }
    }

    fun setProFocusDistance(focusDistance: Float?) {
        if (_proControls.value.enabled) {
            _proControls.value = _proControls.value.copy(
                afMode = if (focusDistance != null) 3 else 2,
                focusDistance = focusDistance,
            )
        }
    }

    fun resetProControls() {
        if (_proControls.value.enabled) {
            _proControls.value = ProControlsState(enabled = true)
            setExposureCompensationLevel(0.5f)
        }
    }

    /**
     * Toggle high resolution photos.
     */
    fun togglePhotoHighResolution() {
        val current = _cameraConfiguration.value as? CameraConfiguration.Photo ?: return
        if (current.enableHighResolution) {
            selectUiMode(CameraUiMode.PHOTO)
        } else {
            selectMoreItem(MoreModeItem.HIGH_RES)
        }
    }

    /**
     * Cycle the photo aspect ratio.
     */
    fun cyclePhotoAspectRatio() =
        updateConfiguration<CameraConfiguration.Photo> { cameraConfiguration ->
            if (cameraConfiguration.enableHighResolution) {
                return@updateConfiguration cameraConfiguration
            }

            val newAspectRatio = when (cameraConfiguration.photoAspectRatio) {
                AspectRatio.RATIO_4_3 -> AspectRatio.RATIO_16_9
                AspectRatio.RATIO_16_9 -> AspectRatio.RATIO_4_3
                else -> AspectRatio.RATIO_4_3
            }

            preferencesRepository.photoAspectRatio.value = newAspectRatio

            cameraConfiguration.copy(
                photoAspectRatio = newAspectRatio,
            )
        }

    /**
     * Cycle the video quality.
     */
    fun cycleVideoQuality() =
        updateConfiguration<CameraConfiguration.Video> { cameraConfiguration ->
            val videoQuality =
                cameraConfiguration.camera.supportedVideoQualities.keys.toList()
                    .sortedWith { a, b ->
                        listOf(Quality.SD, Quality.HD, Quality.FHD, Quality.QHD, Quality.UHD).let {
                            it.indexOf(a) - it.indexOf(b)
                        }
                    }.next(cameraConfiguration.videoQuality) ?: error(
                    "No video quality supported by the camera"
                )

            val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                videoQuality
            ] ?: error("Video quality not supported")

            val videoFrameRate = videoQualityInfo.getClosestFrameRate(
                cameraConfiguration.videoFrameRate
            )

            val videoDynamicRange = cameraConfiguration.videoDynamicRange.takeIf {
                videoQualityInfo.supportedDynamicRanges.contains(it)
            } ?: videoQualityInfo.supportedDynamicRanges.firstOrNull() ?: error(
                "No video dynamic range supported by the camera"
            )

            preferencesRepository.videoQuality.value = videoQuality

            cameraConfiguration.copy(
                videoQuality = videoQuality,
                videoFrameRate = videoFrameRate,
                videoDynamicRange = videoDynamicRange,
            )
        }

    /**
     * Cycle the video frame rate.
     */
    fun cycleVideoFrameRate() =
        updateConfiguration<CameraConfiguration.Video> { cameraConfiguration ->
            val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                cameraConfiguration.videoQuality
            ] ?: error(
                "Camera ${cameraConfiguration.camera.cameraId} does not support video quality ${cameraConfiguration.videoQuality}"
            )

            val videoFrameRate = videoQualityInfo.supportedFrameRates.toList().sorted().next(
                cameraConfiguration.videoFrameRate
            )

            preferencesRepository.videoFrameRate.value = videoFrameRate

            cameraConfiguration.copy(
                videoFrameRate = videoFrameRate,
            )
        }

    /**
     * Cycle the video dynamic range.
     */
    fun cycleVideoDynamicRange() =
        updateConfiguration<CameraConfiguration.Video> { cameraConfiguration ->
            val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                cameraConfiguration.videoQuality
            ] ?: error(
                "Camera ${cameraConfiguration.camera.cameraId} does not support video quality ${cameraConfiguration.videoQuality}"
            )

            val videoDynamicRange = videoQualityInfo.supportedDynamicRanges.toList().next(
                cameraConfiguration.videoDynamicRange
            ) ?: error("No video dynamic range supported by the camera")

            preferencesRepository.videoDynamicRange.value = videoDynamicRange

            cameraConfiguration.copy(
                videoDynamicRange = videoDynamicRange,
            )
        }

    /**
     * Toggle the video microphone status.
     */
    fun toggleVideoMicrophoneEnabled() = setVideoMicrophoneEnabled(!videoMicMode.value)

    /**
     * Set whether the video microphone is enabled.
     *
     * @param videoMicrophoneEnabled Whether the video microphone should be enabled
     */
    @Suppress("MissingPermission")
    fun setVideoMicrophoneEnabled(videoMicrophoneEnabled: Boolean) {
        videoAudioConfig = when (videoMicrophoneEnabled) {
            true -> AudioConfig.create(true)
            false -> AudioConfig.AUDIO_DISABLED
        }

        videoRecording.value?.mute(!videoMicrophoneEnabled)

        this.videoMicMode.value = videoMicrophoneEnabled

        preferencesRepository.videoMicMode.value = videoMicrophoneEnabled
    }

    fun setAeAfLocked(locked: Boolean) {
        if (_aeAfLocked.value != locked) {
            _aeAfLocked.value = locked
            if (!locked) {
                cameraController.cameraControl?.cancelFocusAndMetering()
            }
        }
    }

    /**
     * Set the desired exposure compensation range.
     *
     * @param exposureCompensationLevel A value between 0 and 1, with 0.5 being 0 EV
     */
    fun setExposureCompensationLevel(exposureCompensationLevel: Float) {
        require(exposureCompensationLevel in 0f..1f) {
            "Exposure compensation level must be between 0 and 1, got $exposureCompensationLevel"
        }

        this.exposureCompensationLevel.value = exposureCompensationLevel
    }

    /**
     * Apply the specified zoom smoothly. The value will be automatically clamped
     * between min and max.
     * @param zoomRatio The zoom ratio to apply
     */
    fun smoothZoom(zoomRatio: Float) {
        if (isZoomLocked.value) {
            return
        }

        val acquired = zoomGestureMutex.tryLock()
        if (!acquired) {
            return
        }

        val zoomState = zoomState.value ?: return

        ValueAnimator.ofFloat(
            zoomState.zoomRatio,
            zoomRatio.coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
        ).apply {
            addUpdateListener {
                cameraController.setZoomRatio(it.animatedValue as Float)
            }
            addListener(
                onEnd = {
                    zoomGestureMutex.unlock()
                }
            )
        }.start()
    }

    /**
     * Reset the zoom to 1.0x (value relative to the lens, not of the FOV).
     */
    fun resetZoom() = smoothZoom(1f)

    /**
     * Zoom in by a power of 2.
     */
    fun zoomIn() = zoomState.value?.zoomRatio?.let {
        smoothZoom(it.nextPowerOfTwo())
    }

    /**
     * Zoom out by a power of 2.
     */
    fun zoomOut() = zoomState.value?.zoomRatio?.let {
        smoothZoom(it.previousPowerOfTwo())
    }

    fun stepZoom(zoomIn: Boolean): Float? {
        if (isZoomLocked.value) {
            return null
        }
        val state = zoomState.value ?: return null
        if (state.minZoomRatio == state.maxZoomRatio) {
            return null
        }
        val factor = if (zoomIn) 1.15f else (1f / 1.15f)
        val next = (state.zoomRatio * factor).coerceIn(state.minZoomRatio, state.maxZoomRatio)
        cameraController.setZoomRatio(next)
        return next
    }

    fun stepProFocus(focusUp: Boolean): Boolean {
        val pro = _proControls.value
        val camera = _cameraConfiguration.value?.camera ?: return false
        val minDist = camera.minimumFocusDistance
        if (!pro.enabled || pro.focusDistance == null || minDist <= 0f) {
            return false
        }
        val step = minDist / 30f
        val next = (pro.focusDistance + if (focusUp) -step else step).coerceIn(0f, minDist)
        setProFocusDistance(next)
        return true
    }

    fun setSaveLocation(saveLocation: Boolean?) {
        preferencesRepository.saveLocation.value = saveLocation
    }

    fun onQrDialogDismissed() {
        qrImageAnalyzer.dismissResult()
    }

    fun getHardwareKeyAction(
        hardwareKey: HardwareKey,
    ) = preferencesRepository.hardwareKeyActionPreferences[
        hardwareKey
    ]?.value ?: hardwareKey.defaultAction

    fun getHardwareKeyInvert(
        hardwareKey: HardwareKey,
    ) = hardwareKey.isTwoWayKey && preferencesRepository.hardwareKeyInvertPreferences[
        hardwareKey
    ]?.value ?: false

    fun fileExists(uri: Uri) = mediaRepository.fileExists(uri)

    /**
     * Get whether or not any camera currently supports video mode.
     */
    suspend fun isVideoRecordingAvailable() = cameraRepository.cameras.first().any {
        it.supportsCameraMode(CameraMode.VIDEO)
    }

    /**
     * Emit a new event to let the activity handle it.
     */
    private fun emitEvent(event: Event) = viewModelScope.launch {
        _event.emit(event)
    }

    /**
     * Get a suitable [Camera] for the provided [CameraFacing] and the current [CameraMode].
     *
     * @param cameraMode The requested [CameraMode]
     * @param cameraFacing The requested [CameraFacing]
     * @return A [Camera] that is compatible with the provided configuration or null
     */
    private suspend fun getSuitableCamera(
        cameraMode: CameraMode,
        cameraFacing: CameraFacing,
    ): Camera? {
        val compatibleCameras = cameraRepository.cameras.first()
            .filter { camera ->
                camera.supportsCameraMode(cameraMode)
            }

        return compatibleCameras.firstOrNull { camera ->
            camera.cameraFacing == cameraFacing
        } ?: compatibleCameras.firstOrNull()
    }

    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    private fun createInitialCameraConfiguration(
        camera: Camera,
        cameraMode: CameraMode,
    ): CameraConfiguration {
        if (!cameraMode.capturesPhotos) {
            _proControls.value = ProControlsState(enabled = false)
        }
        return when (cameraMode) {
        CameraMode.PHOTO, CameraMode.MACRO -> {
            // Enable ZSL when requested by the user and supported by the camera
            val photoCaptureMode = when (
                val photoCaptureMode = preferencesRepository.photoCaptureMode.value
            ) {
                ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY -> when (
                    preferencesRepository.enableZsl.value && camera.supportsZsl
                ) {
                    true -> ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
                    false -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                }

                else -> photoCaptureMode
            }

            val enableHighResolution = supportsPhotoHighResolution(camera)
                    && preferencesRepository.photoHighResolution.value

            val usePhotoJpegUltraHdr = preferencesRepository.usePhotoJpegUltraHdr.value
            val enableRawImageCapture = preferencesRepository.enableRawImageCapture.value
            val disableJpegWithRaw = preferencesRepository.disableJpegWithRaw.value
            val photoOutputFormat = when {
                inSingleCaptureMode.value -> PhotoOutputFormat.JPEG

                // The HAL skips remosaic when RAW shares the request
                enableHighResolution -> PhotoOutputFormat.JPEG

                enableRawImageCapture
                        && disableJpegWithRaw
                        && camera.supportedPhotoOutputFormats.contains(
                    PhotoOutputFormat.RAW
                ) -> PhotoOutputFormat.RAW

                enableRawImageCapture && camera.supportedPhotoOutputFormats.contains(
                    PhotoOutputFormat.RAW_JPEG
                ) -> PhotoOutputFormat.RAW_JPEG

                usePhotoJpegUltraHdr && camera.supportedPhotoOutputFormats.contains(
                    PhotoOutputFormat.JPEG_ULTRA_HDR
                ) -> PhotoOutputFormat.JPEG_ULTRA_HDR

                else -> PhotoOutputFormat.JPEG
            }

            val resolvedExtensionMode = preferencesRepository.photoEffect.value.takeIf {
                camera.supportsExtensionMode(it)
            } ?: ExtensionMode.NONE

            CameraConfiguration.Photo(
                camera = camera,
                extensionMode = resolvedExtensionMode,
                camera2Options = buildPhotoCamera2Options(camera, photoCaptureMode),
                photoCaptureMode = photoCaptureMode,
                photoAspectRatio = when (enableHighResolution) {
                    true -> AspectRatio.RATIO_4_3
                    false -> preferencesRepository.photoAspectRatio.value
                },
                enableHighResolution = enableHighResolution,
                photoOutputFormat = photoOutputFormat,
                cameraMode = cameraMode,
            )
        }

        CameraMode.VIDEO -> {
            val videoQuality = preferencesRepository.videoQuality.value.takeIf {
                camera.supportedVideoQualities.contains(it)
            } ?: camera.supportedVideoQualities.keys.firstOrNull() ?: error(
                "Camera ${camera.cameraId} does not support any video quality"
            )

            val videoQualityInfo = camera.supportedVideoQualities[videoQuality] ?: error(
                "Camera ${camera.cameraId} does not support video quality $videoQuality"
            )

            val videoFrameRate = videoQualityInfo.getClosestFrameRate(
                preferencesRepository.videoFrameRate.value
            )

            val videoDynamicRange = preferencesRepository.videoDynamicRange.value.takeIf {
                videoQualityInfo.supportedDynamicRanges.contains(it)
            } ?: videoQualityInfo.supportedDynamicRanges.firstOrNull() ?: error(
                "No video dynamic range supported by the camera"
            )

            CameraConfiguration.Video(
                camera = camera,
                camera2Options = buildVideoCamera2Options(camera),
                videoQuality = videoQuality,
                videoFrameRate = videoFrameRate,
                videoDynamicRange = videoDynamicRange,
                videoMirrorMode = preferencesRepository.videoMirrorMode.value,
                enableVideoStabilization = preferencesRepository.videoStabilization.value,
            )
        }

        CameraMode.QR -> CameraConfiguration.Qr(
            camera = camera,
        )
        }
    }

    private fun supportsPhotoHighResolution(camera: Camera) =
        overlaysRepository.enableHighResolution
                && camera.supportsHighResolution
                && !camera.isMacro
                && !inSingleCaptureMode.value

    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    private fun buildPhotoCamera2Options(
        camera: Camera,
        photoCaptureMode: Int,
    ) = CameraConfiguration.Camera2Options(
        edgeMode = preferencesRepository.edgeMode.value?.takeIf {
            camera.supportedEdgeModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    EdgeMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
        noiseReductionMode = preferencesRepository.noiseReductionMode.value?.takeIf {
            camera.supportedNoiseReductionModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    NoiseReductionMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
        shadingMode = preferencesRepository.shadingMode.value?.takeIf {
            camera.supportedShadingModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    ShadingMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
        colorCorrectionAberrationMode = preferencesRepository.colorCorrectionAberrationMode.value?.takeIf {
            camera.supportedColorCorrectionAberrationModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    ColorCorrectionAberrationMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
        distortionCorrectionMode = preferencesRepository.distortionCorrectionMode.value?.takeIf {
            camera.supportedDistortionCorrectionModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    DistortionCorrectionMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
        hotPixelMode = preferencesRepository.hotPixelMode.value?.takeIf {
            camera.supportedHotPixelModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    HotPixelMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
    )

    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    private fun buildVideoCamera2Options(
        camera: Camera,
    ) = CameraConfiguration.Camera2Options(
        edgeMode = preferencesRepository.edgeMode.value?.takeIf {
            camera.supportedEdgeModes.contains(it)
                    && EdgeMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
        noiseReductionMode = preferencesRepository.noiseReductionMode.value?.takeIf {
            camera.supportedNoiseReductionModes.contains(it)
                    && NoiseReductionMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
        shadingMode = preferencesRepository.shadingMode.value?.takeIf {
            camera.supportedShadingModes.contains(it)
                    && ShadingMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
        colorCorrectionAberrationMode = preferencesRepository.colorCorrectionAberrationMode.value?.takeIf {
            camera.supportedColorCorrectionAberrationModes.contains(it)
                    && ColorCorrectionAberrationMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
        distortionCorrectionMode = preferencesRepository.distortionCorrectionMode.value?.takeIf {
            camera.supportedDistortionCorrectionModes.contains(it)
                    && DistortionCorrectionMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
        hotPixelMode = preferencesRepository.hotPixelMode.value?.takeIf {
            camera.supportedHotPixelModes.contains(it)
                    && HotPixelMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
    )

    /**
     * Reconfigure the camera session. This helper method will also handle concurrency.
     *
     * @param block A block that will be executed with the current [CameraConfiguration] and should
     *   return a new one.
     */
    private inline fun <reified T : CameraConfiguration> updateConfiguration(
        block: (T) -> CameraConfiguration,
    ): Boolean {
        if (!canRestartCamera()) {
            return false
        }

        if (!rebindMutex.tryLock()) {
            return false
        }

        return try {
            val currentCameraConfiguration = _cameraConfiguration.value ?: error(
                "Camera configuration is null"
            )

            T::class.safeCast(currentCameraConfiguration)?.let {
                val newCameraConfiguration = block(it)

                _cameraConfiguration.value = newCameraConfiguration

                true
            } ?: false
        } finally {
            rebindMutex.unlock()
        }
    }

    companion object {
        private val LOG_TAG = CameraViewModel::class.simpleName!!

        private const val SINGLE_CAPTURE_PHOTO_BUFFER_INITIAL_SIZE_BYTES = 8 * 1024 * 1024 // 8 MiB
        private const val SUPER_NIGHT_TRY_AE_TIMEOUT_MS = 3000L
        private const val MIN_BURST_COUNT = 2
        private const val MAX_BURST_COUNT = 100

        private val cameraFacingComparator = Comparator.comparingInt<CameraFacing> {
            when (it) {
                CameraFacing.UNKNOWN -> 3
                CameraFacing.FRONT -> 1
                CameraFacing.BACK -> 0
                CameraFacing.EXTERNAL -> 2
            }
        }

        private val RAW_FORMATS = listOf(
            ImageFormat.RAW10,
            ImageFormat.RAW12,
            ImageFormat.RAW_SENSOR,
            ImageFormat.RAW_PRIVATE,
        )
    }
}
