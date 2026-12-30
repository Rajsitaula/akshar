/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.patrickgold.florisboard.ime.theme

import java.time.LocalTime

private const val NANOS_PER_DAY = 86_400_000_000_000L
private const val NANOS_PER_MILLI = 1_000_000L

/**
 * Decides whether the night theme should be active for the given [mode], [isSystemNight],
 * current wall time [now], and configured [sunrise]/[sunset] times.
 */
fun shouldUseNightTheme(
    mode: ThemeMode,
    isSystemNight: Boolean,
    now: LocalTime,
    sunrise: LocalTime,
    sunset: LocalTime,
): Boolean = when (mode) {
    ThemeMode.ALWAYS_DAY -> false
    ThemeMode.ALWAYS_NIGHT -> true
    ThemeMode.FOLLOW_SYSTEM -> isSystemNight
    ThemeMode.FOLLOW_TIME -> !isDaytime(now = now, sunrise = sunrise, sunset = sunset)
}

/**
 * Returns true if [now] falls within the day window `[sunrise, sunset)`.
 *
 * When [sunset] is earlier than [sunrise], the day window wraps across midnight:
 * `[sunrise, 24:00)` union `[00:00, sunset)`.
 * When [sunrise] equals [sunset], the day window is empty and this returns false.
 */
fun isDaytime(
    now: LocalTime,
    sunrise: LocalTime,
    sunset: LocalTime,
): Boolean = when {
    sunrise.isBefore(sunset) -> !now.isBefore(sunrise) && now.isBefore(sunset)
    sunset.isBefore(sunrise) -> !now.isBefore(sunrise) || now.isBefore(sunset)
    else -> false
}

/**
 * Returns the positive delay in milliseconds from [now] until the next [sunrise] or [sunset]
 * transition, or `null` when [sunrise] == [sunset].
 *
 * Rounds upward to whole milliseconds so a scheduled delay never wakes up just before the
 * boundary and spins.
 */
fun millisUntilNextBoundary(
    now: LocalTime,
    sunrise: LocalTime,
    sunset: LocalTime,
): Long? {
    if (sunrise == sunset) return null
    val nowNano = now.toNanoOfDay()
    val toSunrise = forwardNanos(nowNano, sunrise.toNanoOfDay())
    val toSunset = forwardNanos(nowNano, sunset.toNanoOfDay())
    val minNanos = minOf(toSunrise, toSunset)
    return (minNanos + NANOS_PER_MILLI - 1L) / NANOS_PER_MILLI
}

private fun forwardNanos(nowNano: Long, targetNano: Long): Long {
    val diff = targetNano - nowNano
    return if (diff > 0L) diff else diff + NANOS_PER_DAY
}
