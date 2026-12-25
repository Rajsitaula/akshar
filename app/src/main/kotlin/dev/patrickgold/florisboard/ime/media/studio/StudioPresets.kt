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

package dev.patrickgold.florisboard.ime.media.studio

/**
 * Blends that are offered ready-made. A preset is only the name of a blend: its picture is made from
 * the parts pack like every other blend, so a preset adds no artwork to the app.
 */
object StudioPresets {
    /**
     * Everyday Nepali things as blends of emoji the pack already holds: a momo and a bowl of bhat
     * with faces, a cup of chiya, a himal with sunglasses, a kite for Dashain, a madal, a heart of diyo
     * lamps for Tihar, a heart of momos, a red flower and a rhinoceros among flowers.
     */
    val NEPALI: List<StudioMixSpec> = listOf(
        "giveface_1f95f_1f970",
        "giveface_1f35a_1f60b",
        "giveface_1f375_263a-fe0f",
        "giveface_1f3d4-fe0f_1f60e",
        "giveface_1fa81_1f600",
        "giveface_1fa98_1f609",
        "pattern_2764-fe0f_1fa94",
        "pattern_2764-fe0f_1f95f",
        "tint_1f33c_2764-fe0f",
        "pattern_1f98f_1f33c",
    ).mapNotNull { StudioMixSpec.parse(it) }.distinct()

    /** The emoji whose picture stands for the Nepali presets on their tab: the snow-capped mountain. */
    const val NEPALI_TAB_EMOJI = "1f3d4-fe0f"
}
