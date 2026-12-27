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

package dev.patrickgold.florisboard.app.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.launch
import org.florisboard.lib.compose.AksharMotionSpecs
import org.florisboard.lib.compose.LocalReducedMotion
import org.florisboard.lib.compose.stringRes
import java.util.Locale

enum class AksharAppLanguage(
    val tag: String,
    val badgeLabel: String,
    val nativeTitle: String,
    val nativeSubtitle: String,
) {
    ENGLISH(
        tag = "en",
        badgeLabel = "EN",
        nativeTitle = "English",
        nativeSubtitle = "Use Akshar in English",
    ),
    NEPALI(
        tag = "ne",
        badgeLabel = "ने",
        nativeTitle = "नेपाली",
        nativeSubtitle = "अक्षर नेपाली भाषामा प्रयोग गर्नुहोस्",
    ),
}

object AksharAppLanguagePolicy {
    fun resolveActiveLanguage(
        storedTag: String,
        systemLanguage: String,
    ): AksharAppLanguage {
        val trimmedStored = storedTag.trim()
        val effectiveTag = if (trimmedStored.isEmpty() || trimmedStored.equals("auto", ignoreCase = true)) {
            systemLanguage
        } else {
            trimmedStored
        }
        val primarySubtag = effectiveTag
            .trim()
            .substringBefore('-')
            .substringBefore('_')
            .lowercase(Locale.ROOT)
        return if (primarySubtag == AksharAppLanguage.NEPALI.tag) {
            AksharAppLanguage.NEPALI
        } else {
            AksharAppLanguage.ENGLISH
        }
    }

    fun toggledTag(
        storedTag: String,
        systemLanguage: String,
    ): String {
        val active = resolveActiveLanguage(storedTag = storedTag, systemLanguage = systemLanguage)
        return when (active) {
            AksharAppLanguage.ENGLISH -> AksharAppLanguage.NEPALI.tag
            AksharAppLanguage.NEPALI -> AksharAppLanguage.ENGLISH.tag
        }
    }
}

/**
 * Compact one-tap English / Nepali app-language toggle pill for the top app bar.
 * Updates [dev.patrickgold.florisboard.app.FlorisPreferenceModel.Other.settingsLanguage] live
 * without restarting the activity.
 */
@Composable
fun AksharAppLanguageToggle(
    modifier: Modifier = Modifier,
) {
    val prefs by FlorisPreferenceStore
    val scope = rememberCoroutineScope()
    val storedTag by prefs.other.settingsLanguage.collectAsState()
    val systemLanguage = Locale.getDefault().language
    val activeLanguage = AksharAppLanguagePolicy.resolveActiveLanguage(
        storedTag = storedTag,
        systemLanguage = systemLanguage,
    )
    val toggleDescription = stringRes(
        when (activeLanguage) {
            AksharAppLanguage.ENGLISH -> R.string.akshar__app_lang__switch_to_nepali
            AksharAppLanguage.NEPALI -> R.string.akshar__app_lang__switch_to_english
        },
    )
    val colorScheme = MaterialTheme.colorScheme
    val reducedMotion = LocalReducedMotion.current

    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 36.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button) {
                val nextTag = AksharAppLanguagePolicy.toggledTag(
                    storedTag = storedTag,
                    systemLanguage = systemLanguage,
                )
                scope.launch {
                    prefs.other.settingsLanguage.set(nextTag)
                }
            }
            .semantics(mergeDescendants = true) {
                contentDescription = toggleDescription
            },
        shape = CircleShape,
        color = colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (language in AksharAppLanguage.entries) {
                val isSelected = language == activeLanguage
                val chipCorner by animateDpAsState(
                    targetValue = if (isSelected) 16.dp else 8.dp,
                    animationSpec = AksharMotionSpecs.fastSpatial(reducedMotion),
                    label = "appLangChipCorner_${language.tag}",
                )
                val chipBg by animateColorAsState(
                    targetValue = if (isSelected) colorScheme.primary else Color.Transparent,
                    animationSpec = AksharMotionSpecs.fastEffects(reducedMotion),
                    label = "appLangChipBg_${language.tag}",
                )
                val chipFg by animateColorAsState(
                    targetValue = if (isSelected) colorScheme.onPrimary else colorScheme.onSurfaceVariant,
                    animationSpec = AksharMotionSpecs.fastEffects(reducedMotion),
                    label = "appLangChipFg_${language.tag}",
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(chipCorner))
                        .background(chipBg)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = language.badgeLabel,
                        style = if (isSelected) {
                            MaterialTheme.typography.labelMediumEmphasized
                        } else {
                            MaterialTheme.typography.labelMedium
                        },
                        color = chipFg,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
