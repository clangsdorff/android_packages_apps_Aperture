/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.media.MediaRecorder
import android.os.Build
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ExperimentalLensFacing
import androidx.camera.core.ExperimentalZeroShutterLag
import androidx.camera.core.ImageCapture
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.core.util.toClosedRange
import androidx.lifecycle.asFlow
import org.lineageos.aperture.ext.getSupportedModes
import org.lineageos.aperture.repositories.OverlaysRepository
import org.lineageos.aperture.utils.HuaweiSuperNight
import java.util.SortedMap
import kotlin.reflect.safeCast

/**
 * Class representing a device camera.
 */
@OptIn(
    ExperimentalCamera2Interop::class,
    ExperimentalLensFacing::class,
    ExperimentalZeroShutterLag::class,
)
class Camera private constructor(
    cameraInfo: CameraInfo,
    val logicalZoomRatios: SortedMap<Float, Float>,
    additionalVideoFrameRates: Map<Quality, Map<FrameRate, Boolean>>,
    val supportedExtensionModes: Set<Int>,
    private val cameraXExtensionModes: Set<Int>,
    val isMacro: Boolean,
    private val highResolutionPixelThreshold: Int,
) {
    /**
     * The [androidx.camera.core.CameraSelector] for this camera.
     */
    val cameraSelector: CameraSelector = cameraInfo.cameraSelector

    /**
     * The [androidx.camera.camera2.interop.Camera2CameraInfo] of this camera.
     */
    private val camera2CameraInfo: Camera2CameraInfo = Camera2CameraInfo.from(cameraInfo)

    /**
     * Camera2's camera ID.
     */
    val cameraId: String = camera2CameraInfo.cameraId

    /**
     * The [CameraFacing] of this camera.
     */
    val cameraFacing = when (cameraInfo.lensFacing) {
        CameraSelector.LENS_FACING_UNKNOWN -> CameraFacing.UNKNOWN
        CameraSelector.LENS_FACING_FRONT -> CameraFacing.FRONT
        CameraSelector.LENS_FACING_BACK -> CameraFacing.BACK
        CameraSelector.LENS_FACING_EXTERNAL -> CameraFacing.EXTERNAL
        else -> throw Exception("Unknown lens facing value")
    }

    val exposureCompensationRange =
        cameraInfo.exposureState.exposureCompensationRange.toClosedRange<Int>()

    val exposureCompensationStep =
        cameraInfo.exposureState.exposureCompensationStep.toFloat().takeIf { it > 0f } ?: 1f

    val intrinsicZoomRatio = cameraInfo.intrinsicZoomRatio

    private val imageCaptureCapabilities = ImageCapture.getImageCaptureCapabilities(cameraInfo)

    val supportedPhotoOutputFormats = imageCaptureCapabilities.supportedOutputFormats.map {
        when (it) {
            ImageCapture.OUTPUT_FORMAT_JPEG -> PhotoOutputFormat.JPEG
            ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR -> PhotoOutputFormat.JPEG_ULTRA_HDR
            ImageCapture.OUTPUT_FORMAT_RAW -> PhotoOutputFormat.RAW
            ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> PhotoOutputFormat.RAW_JPEG
            else -> error("Unknown CameraX output format $it")
        }
    }

    private val supportedVideoFrameRates = cameraInfo.supportedFrameRateRanges.mapNotNull {
        FrameRate.fromRange(it.toClosedRange())
    }.toSet()

    private val videoCapabilities = Recorder.getVideoCapabilities(cameraInfo)

    private val supportedVideoDynamicRanges = videoCapabilities.supportedDynamicRanges.map {
        VideoDynamicRange.fromDynamicRange(it)
    }

    private val videoQualityForDynamicRanges = supportedVideoDynamicRanges.associateWith {
        videoCapabilities.getSupportedQualities(it.dynamicRange)
    }

    private val streamConfigurationMap = camera2CameraInfo.getCameraCharacteristic(
        CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
    )

    val supportedVideoQualities =
        videoQualityForDynamicRanges.values.flatten().toSet().associateWith {
            val videoResolution = QualitySelector.getResolution(cameraInfo, it)

            VideoQualityInfo(
                it,
                supportedVideoFrameRates.filter { frameRate ->
                    canSustainFrameRate(videoResolution, frameRate)
                }.toMutableSet().apply {
                    additionalVideoFrameRates[it].orEmpty().forEach { (frameRate, remove) ->
                        if (remove) {
                            remove(frameRate)
                        } else {
                            add(frameRate)
                        }
                    }
                }.toSet(),
                videoQualityForDynamicRanges.entries.filter { dynamicRangeToQualities ->
                    dynamicRangeToQualities.value.contains(it)
                }.map { dynamicRangeToQualities -> dynamicRangeToQualities.key }.toSet()
            )
        }

    private val activeArraySize = camera2CameraInfo.getCameraCharacteristic(
        CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE
    )

    private val jpegOutputSizes = streamConfigurationMap?.getOutputSizes(
        ImageFormat.JPEG
    ).orEmpty().toList()

    private val highResolutionJpegSizes = streamConfigurationMap?.getHighResolutionOutputSizes(
        ImageFormat.JPEG
    ).orEmpty().toList() + jpegOutputSizes.filter { isRemosaicSize(it) }

    val supportsHighResolution = highResolutionJpegSizes.isNotEmpty()

    val isoRange: ClosedRange<Int>? = camera2CameraInfo.getCameraCharacteristic(
        CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE
    )?.toClosedRange()

    val exposureTimeRange: ClosedRange<Long>? = camera2CameraInfo.getCameraCharacteristic(
        CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE
    )?.toClosedRange()

    val minimumFocusDistance: Float = camera2CameraInfo.getCameraCharacteristic(
        CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE
    ) ?: 0f

    val supportedAwbModes: List<Int> = camera2CameraInfo.getCameraCharacteristic(
        CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES
    )?.toList().orEmpty()

    val supportsManualControls: Boolean = !isMacro &&
            (isoRange != null || exposureTimeRange != null || minimumFocusDistance > 0f || supportedAwbModes.size > 1)

    val sensorOrientation: Int = camera2CameraInfo.getCameraCharacteristic(
        CameraCharacteristics.SENSOR_ORIENTATION
    ) ?: 0

    val supportsHuaweiSuperNight: Boolean = cameraFacing == CameraFacing.BACK &&
            camera2CameraInfo.getCameraCharacteristic(
                HuaweiSuperNight.AVAILABLE_EXPOSURE_VALUES
            ) != null

    val highResolutionMegapixels = highResolutionJpegSizes.maxOfOrNull { it.megapixels() } ?: 0

    val defaultMegapixels = jpegOutputSizes.filterNot {
        highResolutionJpegSizes.contains(it)
    }.maxOfOrNull { it.megapixels() } ?: 0

    fun isHighResolutionSize(size: Size) = highResolutionJpegSizes.contains(size)
            || isRemosaicSize(size)

    val supportedVideoStabilizationModes = buildList {
        add(VideoStabilizationMode.OFF)

        val availableVideoStabilizationModes = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES
        ) ?: IntArray(0)

        if (
            availableVideoStabilizationModes.contains(
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
            )
        ) {
            add(VideoStabilizationMode.ON)
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            availableVideoStabilizationModes.contains(
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
            )
        ) {
            add(VideoStabilizationMode.ON_PREVIEW)
        }
    }

    val supportsZsl = cameraInfo.isZslSupported

    val cameraXCameraState = cameraInfo.cameraState.asFlow<CameraState>()

    val supportedEdgeModes = camera2CameraInfo.getAndMapCameraCharacteristics(
        CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES,
    ) {
        when (it) {
            CameraCharacteristics.EDGE_MODE_OFF -> EdgeMode.OFF
            CameraCharacteristics.EDGE_MODE_FAST -> EdgeMode.FAST
            CameraCharacteristics.EDGE_MODE_HIGH_QUALITY -> EdgeMode.HIGH_QUALITY
            CameraCharacteristics.EDGE_MODE_ZERO_SHUTTER_LAG -> EdgeMode.ZERO_SHUTTER_LAG
            else -> null
        }
    }

    val supportedNoiseReductionModes = camera2CameraInfo.getAndMapCameraCharacteristics(
        CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES,
    ) {
        when (it) {
            CameraCharacteristics.NOISE_REDUCTION_MODE_OFF -> NoiseReductionMode.OFF
            CameraCharacteristics.NOISE_REDUCTION_MODE_FAST -> NoiseReductionMode.FAST
            CameraCharacteristics.NOISE_REDUCTION_MODE_HIGH_QUALITY ->
                NoiseReductionMode.HIGH_QUALITY

            CameraCharacteristics.NOISE_REDUCTION_MODE_MINIMAL -> NoiseReductionMode.MINIMAL
            CameraCharacteristics.NOISE_REDUCTION_MODE_ZERO_SHUTTER_LAG ->
                NoiseReductionMode.ZERO_SHUTTER_LAG

            else -> null
        }
    }

    val supportedShadingModes = camera2CameraInfo.getAndMapCameraCharacteristics(
        CameraCharacteristics.SHADING_AVAILABLE_MODES,
    ) {
        when (it) {
            CameraCharacteristics.SHADING_MODE_OFF -> ShadingMode.OFF
            CameraCharacteristics.SHADING_MODE_FAST -> ShadingMode.FAST
            CameraCharacteristics.SHADING_MODE_HIGH_QUALITY -> ShadingMode.HIGH_QUALITY
            else -> null
        }
    }

    val supportedColorCorrectionAberrationModes = camera2CameraInfo.getAndMapCameraCharacteristics(
        CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES,
    ) {
        when (it) {
            CameraCharacteristics.COLOR_CORRECTION_ABERRATION_MODE_OFF ->
                ColorCorrectionAberrationMode.OFF

            CameraCharacteristics.COLOR_CORRECTION_ABERRATION_MODE_FAST ->
                ColorCorrectionAberrationMode.FAST

            CameraCharacteristics.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY ->
                ColorCorrectionAberrationMode.HIGH_QUALITY

            else -> null
        }
    }

    val supportedDistortionCorrectionModes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        camera2CameraInfo.getAndMapCameraCharacteristics(
            CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES,
        ) {
            when (it) {
                CameraCharacteristics.DISTORTION_CORRECTION_MODE_OFF ->
                    DistortionCorrectionMode.OFF

                CameraCharacteristics.DISTORTION_CORRECTION_MODE_FAST ->
                    DistortionCorrectionMode.FAST

                CameraCharacteristics.DISTORTION_CORRECTION_MODE_HIGH_QUALITY ->
                    DistortionCorrectionMode.HIGH_QUALITY

                else -> null
            }
        }
    } else {
        setOf()
    }

    val supportedHotPixelModes = camera2CameraInfo.getAndMapCameraCharacteristics(
        CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES,
    ) {
        when (it) {
            CameraCharacteristics.HOT_PIXEL_MODE_OFF -> HotPixelMode.OFF
            CameraCharacteristics.HOT_PIXEL_MODE_FAST -> HotPixelMode.FAST
            CameraCharacteristics.HOT_PIXEL_MODE_HIGH_QUALITY -> HotPixelMode.HIGH_QUALITY
            else -> null
        }
    }

    /**
     * The supported flash modes of this camera.
     * Keep in mind that support also depends on the camera mode used.
     */
    val supportedFlashModes = buildSet {
        add(FlashMode.OFF)

        if (cameraInfo.hasFlashUnit()) {
            val aeModes = camera2CameraInfo.getCameraCharacteristic(
                CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES
            )
            if (aeModes?.contains(CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH) != false) {
                add(FlashMode.AUTO)
            }
            if (aeModes?.contains(CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH) != false) {
                add(FlashMode.ON)
            }
            add(FlashMode.TORCH)
        }

        if (cameraFacing == CameraFacing.FRONT) {
            add(FlashMode.SCREEN)
        }
    }

    override fun equals(other: Any?) = this::class.safeCast(other)?.let {
        this.cameraId == it.cameraId
    } ?: false

    private fun exceedsActiveArray(size: Size) = activeArraySize?.let {
        size.width.toLong() * size.height > it.width().toLong() * it.height()
    } ?: false

    private fun isRemosaicSize(size: Size) = exceedsActiveArray(size) ||
            highResolutionPixelThreshold > 0 &&
            size.width.toLong() * size.height > highResolutionPixelThreshold

    private fun Size.megapixels() = ((width.toLong() * height + 500_000) / 1_000_000).toInt()

    override fun hashCode() = this::class.qualifiedName.hashCode() + cameraId.hashCode()

    fun supportsExtensionMode(extensionMode: Int): Boolean {
        return supportedExtensionModes.contains(extensionMode)
    }

    fun supportsCameraXExtensionMode(extensionMode: Int): Boolean {
        return cameraXExtensionModes.contains(extensionMode)
    }

    fun supportsCameraMode(cameraMode: CameraMode): Boolean {
        return when (cameraMode) {
            CameraMode.MACRO -> isMacro
            CameraMode.VIDEO -> !isMacro && supportedVideoQualities.isNotEmpty()
            else -> !isMacro
        }
    }

    fun supportsVideoFrameRate(videoQuality: Quality, videoFrameRate: FrameRate?) =
        supportedVideoQualities[videoQuality]?.supportedFrameRates?.let {
            videoFrameRate == null || it.contains(videoFrameRate)
        } ?: true

    private fun canSustainFrameRate(resolution: Size?, frameRate: FrameRate): Boolean {
        val minFrameDuration = resolution?.let {
            runCatching {
                streamConfigurationMap?.getOutputMinFrameDuration(MediaRecorder::class.java, it)
            }.getOrNull()
        } ?: return true

        // 1% slack for HALs that round 1e9 / fps up
        return minFrameDuration * frameRate.value <= 1_010_000_000L
    }

    private inline fun <T : Enum<T>> Camera2CameraInfo.getAndMapCameraCharacteristics(
        key: CameraCharacteristics.Key<IntArray>,
        mapper: (Int) -> T?,
    ): Set<T> = getCameraCharacteristic(key)?.toSet().orEmpty().mapNotNull {
        mapper(it)
    }.toSet()

    companion object {
        fun fromCameraX(
            cameraXCameraInfo: CameraInfo,
            extensionsManager: ExtensionsManager,
            overlaysRepository: OverlaysRepository,
        ): Camera {
            val cameraId = Camera2CameraInfo.from(cameraXCameraInfo).cameraId

            val logicalZoomRatios = buildMap {
                put(1f, 1f)
                overlaysRepository.logicalZoomRatios[cameraId]?.let {
                    putAll(it)
                }
            }.toSortedMap()
            val additionalVideoFrameRates =
                overlaysRepository.additionalVideoConfigurations[cameraId].orEmpty()
            val cameraXExtensionModes = extensionsManager.getSupportedModes(
                cameraXCameraInfo.cameraSelector
            )
            val isMacro = cameraId in overlaysRepository.macroCameraIds
            val supportedExtensionModes = buildSet {
                addAll(cameraXExtensionModes)
                if (overlaysRepository.enableHuaweiCameraModes && !isMacro) {
                    add(ExtensionMode.NONE)
                    add(ExtensionMode.BOKEH)
                    add(ExtensionMode.HDR)
                    add(ExtensionMode.NIGHT)
                }
            }

            return Camera(
                cameraXCameraInfo,
                logicalZoomRatios,
                additionalVideoFrameRates,
                supportedExtensionModes,
                cameraXExtensionModes,
                isMacro,
                overlaysRepository.highResolutionPixelThreshold,
            )
        }
    }
}