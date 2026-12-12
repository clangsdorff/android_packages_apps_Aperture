/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.annotation.SuppressLint
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraFilter
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.impl.CameraConfig
import androidx.camera.core.impl.CameraConfigProvider
import androidx.camera.core.impl.Config
import androidx.camera.core.impl.ExtendedCameraConfigProviderStore
import androidx.camera.core.impl.Identifier
import androidx.camera.core.impl.MutableOptionsBundle
import androidx.camera.core.impl.UseCaseConfigFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Huawei HAL super night: the long exposure path HwCamera2's SuperNightMode drives through
 * the light painting tags.
 */
@SuppressLint("RestrictedApi")
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
object HuaweiSuperNight {
    sealed interface Stage {
        data object Idle : Stage
        data object TryAe : Stage
        data class Exposing(val rotation: Int) : Stage
    }

    // HwCamera2 CameraSceneModeUtil index of SuperNightMode
    internal const val SCENE_MODE = 7

    val AVAILABLE_EXPOSURE_VALUES = CameraCharacteristics.Key(
        "com.huawei.device.capabilities.availbaleSupernightExposureTime",
        ByteArray::class.java,
    )

    private val SESSION_SCENE_MODE = CaptureRequest.Key(
        "com.huawei.capture.metadata.cameraSessionSceneMode",
        Int::class.javaPrimitiveType!!,
    )
    internal val CAMERA_SCENE_MODE = CaptureRequest.Key(
        "com.huawei.capture.metadata.cameraSceneMode",
        Int::class.javaPrimitiveType!!,
    )
    internal val LIGHT_PAINTING_MODE = CaptureRequest.Key(
        "com.huawei.capture.metadata.lightPaintingMode",
        Byte::class.javaPrimitiveType!!,
    )
    internal val LIGHT_PAINTING_TRY_AE = CaptureRequest.Key(
        "com.huawei.capture.metadata.lightPaintingTryAe",
        Byte::class.javaPrimitiveType!!,
    )
    internal val LIGHT_PAINTING_RELAYOUT_MODE = CaptureRequest.Key(
        "com.huawei.capture.metadata.lightPaintingRelayoutMode",
        Byte::class.javaPrimitiveType!!,
    )
    internal val MANUAL_ISO_VALUE = CaptureRequest.Key(
        "com.huawei.capture.metadata.manualIsoValue",
        Byte::class.javaPrimitiveType!!,
    )
    internal val MANUAL_EXPOSURE_VALUE = CaptureRequest.Key(
        "com.huawei.capture.metadata.manualExposureValue",
        Byte::class.javaPrimitiveType!!,
    )
    internal val ROTATION_VALUE = CaptureRequest.Key(
        "com.huawei.capture.metadata.hw-rotation-value",
        Int::class.javaPrimitiveType!!,
    )
    private val LIGHT_PAINTING_EXPOSURE_TIME = CaptureResult.Key(
        "com.huawei.capture.metadata.lightPaintingExposureTime",
        Int::class.javaPrimitiveType!!,
    )

    private val identifier: Identifier = Identifier.create("org.lineageos.aperture.huawei.supernight")

    private val cameraFilter = object : CameraFilter {
        override fun filter(cameraInfos: List<CameraInfo>): List<CameraInfo> = ArrayList(cameraInfos)

        override fun getIdentifier(): Identifier = identifier
    }

    @Volatile
    private var pendingExposureTime: CompletableDeferred<Int>? = null

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            val pending = pendingExposureTime ?: return
            if (request.get(LIGHT_PAINTING_TRY_AE) != 1.toByte()) {
                return
            }
            result.get(LIGHT_PAINTING_EXPOSURE_TIME)?.let {
                pending.complete(it)
            }
        }
    }

    private val sessionConfig: Config by lazy {
        val builder = CaptureRequestOptions.Builder()
        Camera2Interop.Extender(builder)
            .setCaptureRequestOption(SESSION_SCENE_MODE, SCENE_MODE)
        builder.mutableConfig
    }

    private val previewConfig: Config by lazy {
        val builder = CaptureRequestOptions.Builder()
        Camera2Interop.Extender(builder)
            .setCaptureRequestOption(SESSION_SCENE_MODE, SCENE_MODE)
            .setSessionCaptureCallback(captureCallback)
        builder.mutableConfig
    }

    private val useCaseConfigFactory = UseCaseConfigFactory { captureType, _ ->
        when (captureType) {
            UseCaseConfigFactory.CaptureType.PREVIEW -> previewConfig
            UseCaseConfigFactory.CaptureType.IMAGE_CAPTURE -> sessionConfig
            else -> null
        }
    }

    private class SuperNightCameraConfig(private val config: Config) : CameraConfig {
        override fun getConfig() = config

        override fun getCompatibilityId(): Identifier =
            retrieveOption(CameraConfig.OPTION_COMPATIBILITY_ID)!!
    }

    /**
     * Wrap [cameraSelector] so CameraX opens the session with the super night session scene
     * mode, the HAL picks its night pipeline in configureStreams.
     */
    fun getCameraSelector(cameraSelector: CameraSelector): CameraSelector {
        if (ExtendedCameraConfigProviderStore.getConfigProvider(identifier) ==
            CameraConfigProvider.EMPTY
        ) {
            ExtendedCameraConfigProviderStore.addConfig(identifier) { _, _ ->
                SuperNightCameraConfig(
                    MutableOptionsBundle.create().apply {
                        insertOption(CameraConfig.OPTION_USECASE_CONFIG_FACTORY, useCaseConfigFactory)
                        insertOption(CameraConfig.OPTION_COMPATIBILITY_ID, identifier)
                    }
                )
            }
        }

        return CameraSelector.Builder.fromSelector(cameraSelector)
            .addCameraFilter(cameraFilter)
            .build()
    }

    fun newExposureTimeRequest(): CompletableDeferred<Int> = CompletableDeferred<Int>().also {
        pendingExposureTime = it
    }

    /**
     * Wait for the exposure time in seconds the HAL reports after try AE.
     */
    suspend fun awaitExposureTime(request: CompletableDeferred<Int>, timeoutMs: Long): Int? =
        try {
            withTimeoutOrNull(timeoutMs) { request.await() }
        } finally {
            if (pendingExposureTime === request) {
                pendingExposureTime = null
            }
        }
}

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
fun CaptureRequestOptions.Builder.setSuperNightStage(
    stage: HuaweiSuperNight.Stage?,
): CaptureRequestOptions.Builder {
    if (stage == null) {
        clearCaptureRequestOption(HuaweiSuperNight.CAMERA_SCENE_MODE)
        clearCaptureRequestOption(HuaweiSuperNight.ROTATION_VALUE)
        clearCaptureRequestOption(HuaweiSuperNight.LIGHT_PAINTING_MODE)
        clearCaptureRequestOption(HuaweiSuperNight.LIGHT_PAINTING_TRY_AE)
        clearCaptureRequestOption(HuaweiSuperNight.LIGHT_PAINTING_RELAYOUT_MODE)
        clearCaptureRequestOption(HuaweiSuperNight.MANUAL_ISO_VALUE)
        clearCaptureRequestOption(HuaweiSuperNight.MANUAL_EXPOSURE_VALUE)
        return this
    }

    setCaptureRequestOption(HuaweiSuperNight.CAMERA_SCENE_MODE, HuaweiSuperNight.SCENE_MODE)
    setCaptureRequestOption(HuaweiSuperNight.LIGHT_PAINTING_MODE, 1.toByte())
    // 0 is auto in both manualIsoValue and manualExposureValue
    setCaptureRequestOption(HuaweiSuperNight.MANUAL_ISO_VALUE, 0.toByte())
    setCaptureRequestOption(HuaweiSuperNight.MANUAL_EXPOSURE_VALUE, 0.toByte())
    setCaptureRequestOption(
        HuaweiSuperNight.LIGHT_PAINTING_TRY_AE,
        if (stage == HuaweiSuperNight.Stage.Idle) 0.toByte() else 1.toByte(),
    )
    when (stage) {
        is HuaweiSuperNight.Stage.Exposing -> {
            setCaptureRequestOption(HuaweiSuperNight.LIGHT_PAINTING_RELAYOUT_MODE, 1.toByte())
            setCaptureRequestOption(HuaweiSuperNight.ROTATION_VALUE, stage.rotation)
        }

        else -> {
            setCaptureRequestOption(HuaweiSuperNight.LIGHT_PAINTING_RELAYOUT_MODE, 0.toByte())
            clearCaptureRequestOption(HuaweiSuperNight.ROTATION_VALUE)
        }
    }

    return this
}
