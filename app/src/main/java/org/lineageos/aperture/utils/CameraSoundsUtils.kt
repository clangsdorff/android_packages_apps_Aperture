/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.content.Context
import android.content.res.Resources
import android.media.AudioAttributes
import android.media.MediaActionSound
import android.media.SoundPool
import android.os.Build
import org.lineageos.aperture.R
import org.lineageos.aperture.repositories.PreferencesRepository

class CameraSoundsUtils(
    context: Context,
    private val preferencesRepository: PreferencesRepository,
) {
    private val soundPool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val shutterClickId = soundPool.load(context, R.raw.hw_camera_click, 1)
    private val burstDownId = soundPool.load(context, R.raw.hw_camera_click_continuous_down, 1)
    private val burstUpId = soundPool.load(context, R.raw.hw_camera_click_continuous_up, 1)
    private val videoRecordId = soundPool.load(context, R.raw.hw_videorecord, 1)
    private val videoPauseId = soundPool.load(context, R.raw.hw_videopause, 1)
    private val videoRecordEndId = soundPool.load(context, R.raw.hw_videorecordend, 1)
    private val timerTickId = soundPool.load(context, R.raw.hw_timer, 1)
    private val modeGearId = soundPool.load(context, R.raw.hw_mode_gear_sliding, 1)
    private val proGearId = soundPool.load(context, R.raw.hw_gear_sliding, 1)

    private var activeBurstStreamId = 0

    private fun shouldPlayCaptureSound() = preferencesRepository.shutterSound.value || mustPlaySounds

    fun playShutterClick() {
        if (shouldPlayCaptureSound()) {
            soundPool.play(shutterClickId, 1f, 1f, 1, 0, 1f)
        }
    }

    fun playBurstStart() {
        if (shouldPlayCaptureSound()) {
            if (activeBurstStreamId != 0) {
                soundPool.stop(activeBurstStreamId)
            }
            activeBurstStreamId = soundPool.play(burstDownId, 1f, 1f, 1, -1, 1f)
        }
    }

    fun playBurstStop() {
        if (activeBurstStreamId != 0) {
            soundPool.stop(activeBurstStreamId)
            activeBurstStreamId = 0
        }
        if (shouldPlayCaptureSound()) {
            soundPool.play(burstUpId, 1f, 1f, 1, 0, 1f)
        }
    }

    fun playStartVideoRecording(): Boolean {
        if (shouldPlayCaptureSound()) {
            soundPool.play(videoRecordId, 1f, 1f, 1, 0, 1f)
            return true
        }
        return false
    }

    fun playVideoPause() {
        if (shouldPlayCaptureSound()) {
            soundPool.play(videoPauseId, 1f, 1f, 1, 0, 1f)
        }
    }

    fun playVideoResume() {
        if (shouldPlayCaptureSound()) {
            soundPool.play(videoRecordId, 1f, 1f, 1, 0, 1f)
        }
    }

    fun playStopVideoRecording() {
        if (shouldPlayCaptureSound()) {
            soundPool.play(videoRecordEndId, 1f, 1f, 1, 0, 1f)
        }
    }

    fun playTimerTick() {
        if (shouldPlayCaptureSound()) {
            soundPool.play(timerTickId, 1f, 1f, 1, 0, 1f)
        }
    }

    fun playModeGearSlide() {
        if (preferencesRepository.shutterSound.value) {
            soundPool.play(modeGearId, 0.7f, 0.7f, 0, 0, 1f)
        }
    }

    fun playProGearSlide() {
        if (preferencesRepository.shutterSound.value) {
            soundPool.play(proGearId, 0.65f, 0.65f, 0, 0, 1f)
        }
    }

    fun release() {
        if (activeBurstStreamId != 0) {
            soundPool.stop(activeBurstStreamId)
            activeBurstStreamId = 0
        }
        soundPool.release()
    }

    companion object {
        val mustPlaySounds: Boolean
            @Suppress("DiscouragedApi")
            get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                MediaActionSound.mustPlayShutterSound()
            } else {
                val resources = Resources.getSystem()
                val id = resources.getIdentifier("config_camera_sound_forced", "bool", "android")
                id > 0 && resources.getBoolean(id)
            }
    }
}
