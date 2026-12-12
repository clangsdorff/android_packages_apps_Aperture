/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.annotation.SuppressLint
import android.hardware.camera2.CameraCaptureSession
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

/**
 * The ISO and exposure time of the latest preview frame.
 */
@SuppressLint("RestrictedApi")
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
object LiveExposure {
    @Volatile
    var iso: Int? = null
        private set

    @Volatile
    var exposureTimeNs: Long? = null
        private set

    private val identifier: Identifier = Identifier.create("org.lineageos.aperture.liveexposure")

    private val cameraFilter = object : CameraFilter {
        override fun filter(cameraInfos: List<CameraInfo>): List<CameraInfo> = ArrayList(cameraInfos)

        override fun getIdentifier(): Identifier = identifier
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
            exposureTimeNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
        }
    }

    private val previewConfig: Config by lazy {
        val builder = CaptureRequestOptions.Builder()
        Camera2Interop.Extender(builder)
            .setSessionCaptureCallback(captureCallback)
        builder.mutableConfig
    }

    private val useCaseConfigFactory = UseCaseConfigFactory { captureType, _ ->
        when (captureType) {
            UseCaseConfigFactory.CaptureType.PREVIEW -> previewConfig
            else -> null
        }
    }

    private class LiveExposureCameraConfig(private val config: Config) : CameraConfig {
        override fun getConfig() = config

        override fun getCompatibilityId(): Identifier =
            retrieveOption(CameraConfig.OPTION_COMPATIBILITY_ID)!!
    }

    fun getCameraSelector(cameraSelector: CameraSelector): CameraSelector {
        if (ExtendedCameraConfigProviderStore.getConfigProvider(identifier) ==
            CameraConfigProvider.EMPTY
        ) {
            ExtendedCameraConfigProviderStore.addConfig(identifier) { _, _ ->
                LiveExposureCameraConfig(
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

    fun reset() {
        iso = null
        exposureTimeNs = null
    }
}
