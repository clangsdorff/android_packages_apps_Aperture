/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

enum class TimerMode(val seconds: Int) {
    OFF(0),
    ON_2S(2),
    ON_5S(5),
    ON_10S(10),
}
