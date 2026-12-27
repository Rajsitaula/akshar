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

package org.florisboard.lib.compose

import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * Ambient reduced-motion state provided at the theme root (`FlorisAppTheme` and `FlorisImeTheme`).
 */
val LocalReducedMotion = staticCompositionLocalOf { false }

/**
 * Returns `true` when Android's global animator duration scale is disabled (`<= 0f`), indicating
 * that spring/expressive motion and looping highlights should snap cleanly instead of animating.
 */
@Composable
fun rememberReducedMotionEnabled(): Boolean {
    val context = LocalContext.current
    fun readReducedMotion(): Boolean = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) <= 0f
    } catch (_: Exception) {
        false
    }

    var reducedMotion by remember(context) { mutableStateOf(readReducedMotion()) }
    DisposableLifecycleEffect(
        onResume = { reducedMotion = readReducedMotion() },
        onPause = {},
    )
    return reducedMotion
}

/**
 * A [MotionScheme] whose spatial and effects specs snap cleanly with zero duration when the user
 * has disabled system animations (reduced motion).
 */
@Immutable
object ReducedMotionScheme : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = snap()
}

/**
 * Returns Material 3 Expressive's official [MotionScheme.expressive] when animations are enabled,
 * or [ReducedMotionScheme] when reduced motion is active.
 */
@Composable
fun rememberAksharMotionScheme(reducedMotion: Boolean = LocalReducedMotion.current): MotionScheme {
    return remember(reducedMotion) {
        if (reducedMotion) ReducedMotionScheme else MotionScheme.expressive()
    }
}

/**
 * Material 3 Expressive spring physics tokens with automatic reduced-motion snap fallback.
 */
object AksharMotionSpecs {
    fun <T> fastSpatial(reducedMotion: Boolean): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.8f, stiffness = 800f)

    fun <T> defaultSpatial(reducedMotion: Boolean): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.8f, stiffness = 380f)

    fun <T> fastEffects(reducedMotion: Boolean): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)

    fun <T> defaultEffects(reducedMotion: Boolean): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 800f)
}
