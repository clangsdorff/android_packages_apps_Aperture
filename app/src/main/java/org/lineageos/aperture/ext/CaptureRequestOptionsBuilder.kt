/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ext

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.os.Build
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.extensions.ExtensionMode
import androidx.core.util.toRange
import org.lineageos.aperture.models.ColorCorrectionAberrationMode
import org.lineageos.aperture.models.DistortionCorrectionMode
import org.lineageos.aperture.models.EdgeMode
import org.lineageos.aperture.models.FrameRate
import org.lineageos.aperture.models.HotPixelMode
import org.lineageos.aperture.models.NoiseReductionMode
import org.lineageos.aperture.models.ProControlsState
import org.lineageos.aperture.models.ShadingMode
import org.lineageos.aperture.models.VideoStabilizationMode

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun <ValueT> CaptureRequestOptions.Builder.setOrClearCaptureRequestOption(
    key: CaptureRequest.Key<ValueT>,
    value: ValueT?
): CaptureRequestOptions.Builder = value?.let {
    setCaptureRequestOption(key, it)
} ?: clearCaptureRequestOption(key)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setFrameRate(
    frameRate: FrameRate?
) = setOrClearCaptureRequestOption(
    CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
    frameRate?.range?.toRange(),
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setVideoStabilizationMode(
    videoStabilizationMode: VideoStabilizationMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
    when (videoStabilizationMode) {
        VideoStabilizationMode.OFF -> CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
        VideoStabilizationMode.ON -> CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
        VideoStabilizationMode.ON_PREVIEW ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
            } else {
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
            }

        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setEdgeMode(
    edgeMode: EdgeMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.EDGE_MODE,
    when (edgeMode) {
        EdgeMode.OFF -> CameraMetadata.EDGE_MODE_OFF
        EdgeMode.FAST -> CameraMetadata.EDGE_MODE_FAST
        EdgeMode.HIGH_QUALITY -> CameraMetadata.EDGE_MODE_HIGH_QUALITY
        EdgeMode.ZERO_SHUTTER_LAG -> CameraMetadata.EDGE_MODE_ZERO_SHUTTER_LAG
        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setNoiseReductionMode(
    noiseReductionMode: NoiseReductionMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.NOISE_REDUCTION_MODE,
    when (noiseReductionMode) {
        NoiseReductionMode.OFF -> CameraMetadata.NOISE_REDUCTION_MODE_OFF
        NoiseReductionMode.FAST -> CameraMetadata.NOISE_REDUCTION_MODE_FAST
        NoiseReductionMode.HIGH_QUALITY -> CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
        NoiseReductionMode.MINIMAL -> CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
        NoiseReductionMode.ZERO_SHUTTER_LAG -> CameraMetadata.NOISE_REDUCTION_MODE_ZERO_SHUTTER_LAG
        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setShadingMode(
    shadingMode: ShadingMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.SHADING_MODE,
    when (shadingMode) {
        ShadingMode.OFF -> CameraMetadata.SHADING_MODE_OFF
        ShadingMode.FAST -> CameraMetadata.SHADING_MODE_FAST
        ShadingMode.HIGH_QUALITY -> CameraMetadata.SHADING_MODE_HIGH_QUALITY
        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setColorCorrectionAberrationMode(
    colorCorrectionAberrationMode: ColorCorrectionAberrationMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
    when (colorCorrectionAberrationMode) {
        ColorCorrectionAberrationMode.OFF -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF
        ColorCorrectionAberrationMode.FAST -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST
        ColorCorrectionAberrationMode.HIGH_QUALITY ->
            CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY

        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setDistortionCorrectionMode(
    distortionCorrectionMode: DistortionCorrectionMode?
) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
    setOrClearCaptureRequestOption(
        CaptureRequest.DISTORTION_CORRECTION_MODE,
        when (distortionCorrectionMode) {
            DistortionCorrectionMode.OFF -> CameraMetadata.DISTORTION_CORRECTION_MODE_OFF
            DistortionCorrectionMode.FAST -> CameraMetadata.DISTORTION_CORRECTION_MODE_FAST
            DistortionCorrectionMode.HIGH_QUALITY ->
                CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY

            null -> null
        }
    )
} else {
    this
}

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setHotPixelMode(
    hotPixelMode: HotPixelMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.HOT_PIXEL_MODE,
    when (hotPixelMode) {
        HotPixelMode.OFF -> CameraMetadata.HOT_PIXEL_MODE_OFF
        HotPixelMode.FAST -> CameraMetadata.HOT_PIXEL_MODE_FAST
        HotPixelMode.HIGH_QUALITY -> CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY
        null -> null
    }
)

private val HUAWEI_QUADRA_REMOSAIC_HD_MODE = CaptureRequest.Key(
    "com.huawei.capture.metadata.quadraRemosaicHdMode",
    Byte::class.javaPrimitiveType!!,
)
private val HUAWEI_DARK_RAIDER_MODE = CaptureRequest.Key(
    "com.huawei.capture.metadata.darkRaiderMode",
    Byte::class.javaPrimitiveType!!,
)
private val HUAWEI_SMART_HDR_MODE = CaptureRequest.Key(
    "com.huawei.capture.metadata.smartHdr_mode",
    FloatArray::class.java,
)
private val HUAWEI_PORTRAIT_MODE = CaptureRequest.Key(
    "com.huawei.capture.metadata.portraitMode",
    Byte::class.javaPrimitiveType!!,
)
private val HUAWEI_APERTURE_MODE = CaptureRequest.Key(
    "com.huawei.capture.metadata.apertureMode",
    Byte::class.javaPrimitiveType!!,
)
private val HUAWEI_PROFESSIONAL_MODE = CaptureRequest.Key(
    "com.huawei.capture.metadata.professionalMode",
    Byte::class.javaPrimitiveType!!,
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setHuaweiCameraModes(
    enableHuaweiModes: Boolean,
    enableHighResolution: Boolean,
    extensionMode: Int?,
): CaptureRequestOptions.Builder {
    if (!enableHuaweiModes) {
        return this
    }

    setOrClearCaptureRequestOption(
        HUAWEI_QUADRA_REMOSAIC_HD_MODE,
        if (enableHighResolution) 1.toByte() else null,
    )
    setOrClearCaptureRequestOption(
        HUAWEI_DARK_RAIDER_MODE,
        if (extensionMode == ExtensionMode.NIGHT) 1.toByte() else null,
    )
    setOrClearCaptureRequestOption(
        HUAWEI_SMART_HDR_MODE,
        if (extensionMode == ExtensionMode.HDR) floatArrayOf(1f) else null,
    )
    setOrClearCaptureRequestOption(
        HUAWEI_PORTRAIT_MODE,
        if (extensionMode == ExtensionMode.BOKEH) 1.toByte() else null,
    )
    setOrClearCaptureRequestOption(
        HUAWEI_APERTURE_MODE,
        if (extensionMode == ExtensionMode.BOKEH) 1.toByte() else null,
    )

    val sceneMode = when (extensionMode) {
        ExtensionMode.NIGHT -> CameraMetadata.CONTROL_SCENE_MODE_NIGHT
        ExtensionMode.HDR -> CameraMetadata.CONTROL_SCENE_MODE_HDR
        else -> null
    }
    setOrClearCaptureRequestOption(
        CaptureRequest.CONTROL_MODE,
        if (sceneMode != null) CameraMetadata.CONTROL_MODE_USE_SCENE_MODE else null,
    )
    setOrClearCaptureRequestOption(CaptureRequest.CONTROL_SCENE_MODE, sceneMode)

    return this
}

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setAeLock(
    locked: Boolean,
): CaptureRequestOptions.Builder = setOrClearCaptureRequestOption(
    CaptureRequest.CONTROL_AE_LOCK,
    if (locked) true else null,
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setProControls(
    proControls: ProControlsState,
    enableHuaweiModes: Boolean,
): CaptureRequestOptions.Builder {
    val manualAe = proControls.enabled && (proControls.iso != null || proControls.exposureTimeNs != null)
    setOrClearCaptureRequestOption(
        CaptureRequest.CONTROL_AE_MODE,
        if (manualAe) CameraMetadata.CONTROL_AE_MODE_OFF else null,
    )
    setOrClearCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, if (manualAe) proControls.iso else null)
    setOrClearCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, if (manualAe) proControls.exposureTimeNs else null)

    setOrClearCaptureRequestOption(
        CaptureRequest.CONTROL_AWB_MODE,
        if (proControls.enabled) proControls.awbMode else null,
    )

    val manualAf = proControls.enabled && proControls.focusDistance != null
    setOrClearCaptureRequestOption(
        CaptureRequest.CONTROL_AF_MODE,
        if (manualAf) CameraMetadata.CONTROL_AF_MODE_OFF else null,
    )
    setOrClearCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, if (manualAf) proControls.focusDistance else null)

    if (enableHuaweiModes) {
        setOrClearCaptureRequestOption(
            HUAWEI_PROFESSIONAL_MODE,
            if (proControls.enabled) 1.toByte() else null,
        )
    }

    return this
}
