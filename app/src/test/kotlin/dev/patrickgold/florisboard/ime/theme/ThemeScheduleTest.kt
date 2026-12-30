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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemeScheduleTest {

    @Test
    fun `shouldUseNightTheme honours ALWAYS_DAY ALWAYS_NIGHT and FOLLOW_SYSTEM`() {
        val noon = LocalTime.of(12, 0)
        val sunrise = LocalTime.of(6, 0)
        val sunset = LocalTime.of(18, 0)

        assertFalse(shouldUseNightTheme(ThemeMode.ALWAYS_DAY, isSystemNight = true, noon, sunrise, sunset))
        assertTrue(shouldUseNightTheme(ThemeMode.ALWAYS_NIGHT, isSystemNight = false, noon, sunrise, sunset))
        assertFalse(shouldUseNightTheme(ThemeMode.FOLLOW_SYSTEM, isSystemNight = false, noon, sunrise, sunset))
        assertTrue(shouldUseNightTheme(ThemeMode.FOLLOW_SYSTEM, isSystemNight = true, noon, sunrise, sunset))
    }

    @Test
    fun `FOLLOW_TIME switches accurately at sunrise and sunset boundaries`() {
        val sunrise = LocalTime.of(6, 0)
        val sunset = LocalTime.of(18, 0)

        val justBeforeSunrise = LocalTime.of(5, 59, 59, 999_000_000)
        val justBeforeSunset = LocalTime.of(17, 59, 59, 999_000_000)
        assertTrue(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, false, LocalTime.of(0, 0), sunrise, sunset))
        assertTrue(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, false, justBeforeSunrise, sunrise, sunset))
        assertFalse(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, true, LocalTime.of(6, 0, 0), sunrise, sunset))
        assertFalse(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, true, LocalTime.of(12, 0), sunrise, sunset))
        assertFalse(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, true, justBeforeSunset, sunrise, sunset))
        assertTrue(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, false, LocalTime.of(18, 0, 0), sunrise, sunset))
        assertTrue(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, false, LocalTime.of(23, 59), sunrise, sunset))
    }

    @Test
    fun `FOLLOW_TIME handles sunset earlier than sunrise across midnight`() {
        val sunrise = LocalTime.of(18, 0)
        val sunset = LocalTime.of(6, 0)

        // Day window is [18:00, 24:00) U [00:00, 06:00); night window is [06:00, 18:00).
        assertFalse(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, true, LocalTime.of(18, 0), sunrise, sunset))
        assertFalse(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, true, LocalTime.of(23, 30), sunrise, sunset))
        assertFalse(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, true, LocalTime.of(0, 0), sunrise, sunset))
        assertFalse(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, true, LocalTime.of(5, 59, 59), sunrise, sunset))

        assertTrue(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, false, LocalTime.of(6, 0), sunrise, sunset))
        assertTrue(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, false, LocalTime.of(12, 0), sunrise, sunset))
        assertTrue(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, false, LocalTime.of(17, 59, 59), sunrise, sunset))
    }

    @Test
    fun `equal sunrise and sunset yields night and no next boundary`() {
        val same = LocalTime.of(7, 30)
        assertFalse(isDaytime(LocalTime.of(7, 30), same, same))
        assertTrue(shouldUseNightTheme(ThemeMode.FOLLOW_TIME, false, LocalTime.of(12, 0), same, same))
        assertNull(millisUntilNextBoundary(LocalTime.of(7, 30), same, same))
    }

    @Test
    fun `millisUntilNextBoundary computes positive durations including midnight wrap and sub-millisecond ceil`() {
        val sunrise = LocalTime.of(6, 0)
        val sunset = LocalTime.of(18, 0)

        // 500 ms before sunrise
        assertEquals(500L, millisUntilNextBoundary(LocalTime.of(5, 59, 59, 500_000_000), sunrise, sunset))
        // 1 microsecond before sunrise rounds up to 1 ms (never 0)
        assertEquals(1L, millisUntilNextBoundary(LocalTime.of(5, 59, 59, 999_999_000), sunrise, sunset))
        // Exactly at sunrise -> 12 hours until sunset
        assertEquals(12L * 3600L * 1000L, millisUntilNextBoundary(LocalTime.of(6, 0), sunrise, sunset))
        // Exactly at sunset -> 12 hours until next sunrise
        assertEquals(12L * 3600L * 1000L, millisUntilNextBoundary(LocalTime.of(18, 0), sunrise, sunset))
        // Wrap across midnight: 23:00 -> 06:00 = 7 hours
        assertEquals(7L * 3600L * 1000L, millisUntilNextBoundary(LocalTime.of(23, 0), sunrise, sunset))

        // Inverted schedule (sunrise 18:00, sunset 06:00)
        assertEquals(8L * 3600L * 1000L, millisUntilNextBoundary(LocalTime.of(10, 0), sunset, sunrise))
        assertEquals(7L * 3600L * 1000L, millisUntilNextBoundary(LocalTime.of(23, 0), sunset, sunrise))
    }
}
