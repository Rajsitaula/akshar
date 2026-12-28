/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * Modified 2026 by The Akshar Contributors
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

package dev.patrickgold.florisboard.app.settings.about

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Policy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.app.Routes
import dev.patrickgold.florisboard.clipboardManager
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.lib.util.launchUrl
import dev.patrickgold.jetpref.datastore.ui.Preference
import org.florisboard.lib.android.stringRes
import org.florisboard.lib.compose.AksharActionButtonGroup
import org.florisboard.lib.compose.AksharTonalSectionCard
import org.florisboard.lib.compose.FlorisCanvasIcon
import org.florisboard.lib.compose.FlorisInfoCard
import org.florisboard.lib.compose.stringRes

@Composable
fun AboutScreen() = FlorisScreen {
    title = stringRes(R.string.about__title)

    val navController = LocalNavController.current
    val context = LocalContext.current
    val clipboardManager by context.clipboardManager()

    val appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    content {
        val colorScheme = MaterialTheme.colorScheme
        val cardColor = colorScheme.surfaceContainerLow
        val changelogLabel = stringRes(R.string.about__changelog__title)
        val repositoryLabel = stringRes(R.string.about__repository__title)
        val privacyLabel = stringRes(R.string.about__privacy_policy__title)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AksharTonalSectionCard(
                containerColor = cardColor,
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 24.dp),
                ) {
                    FlorisCanvasIcon(
                        modifier = Modifier.requiredSize(68.dp),
                        iconId = R.mipmap.floris_app_icon,
                        contentDescription = stringRes(R.string.about__app_icon_content_description),
                    )
                    Text(
                        text = stringRes(R.string.floris_app_name),
                        style = MaterialTheme.typography.headlineMediumEmphasized,
                        color = colorScheme.onSurface,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        text = stringRes(R.string.about__tagline),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Surface(
                        shape = CircleShape,
                        color = colorScheme.secondaryContainer,
                        contentColor = colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Text(
                            text = appVersion,
                            style = MaterialTheme.typography.labelMediumEmphasized,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            AksharActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
            ) {
                clickableItem(
                    onClick = { context.launchUrl(R.string.florisboard__changelog_url, "version" to BuildConfig.VERSION_NAME) },
                    label = changelogLabel,
                    icon = {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    weight = 1f,
                )
                clickableItem(
                    onClick = { context.launchUrl(R.string.florisboard__repo_url) },
                    label = repositoryLabel,
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Code,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    weight = 1f,
                )
                clickableItem(
                    onClick = { context.launchUrl(R.string.florisboard__privacy_policy_url) },
                    label = privacyLabel,
                    icon = {
                        Icon(
                            imageVector = Icons.Outlined.Policy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    weight = 1f,
                )
            }

            FlorisInfoCard(
                text = stringRes(
                    when {
                        BuildConfig.HAS_ONDEVICE_VOICE && BuildConfig.IS_OFFLINE_EDITION ->
                            R.string.akshar__privacy__edition_voice
                        BuildConfig.IS_OFFLINE_EDITION -> R.string.akshar__privacy__edition_offline
                        else -> R.string.akshar__privacy__edition_full
                    }
                ),
            )

            AksharTonalSectionCard(
                containerColor = cardColor,
            ) {
                MaterialTheme(
                    colorScheme = colorScheme.copy(surface = cardColor),
                    shapes = MaterialTheme.shapes,
                    typography = MaterialTheme.typography,
                ) {
                    Preference(
                        icon = Icons.Outlined.Info,
                        title = stringRes(R.string.about__version__title),
                        summary = appVersion,
                        onClick = {
                            try {
                                clipboardManager.addNewPlaintext(appVersion)
                                Toast.makeText(context, R.string.about__version_copied__title, Toast.LENGTH_SHORT).show()
                            } catch (e: Throwable) {
                                Toast.makeText(
                                    context,
                                    context.stringRes(R.string.about__version_copied__error, "error_message" to e.message),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = colorScheme.outlineVariant.copy(alpha = 0.45f),
                    )
                    Preference(
                        icon = Icons.Default.History,
                        title = changelogLabel,
                        summary = stringRes(R.string.about__changelog__summary),
                        onClick = { context.launchUrl(R.string.florisboard__changelog_url, "version" to BuildConfig.VERSION_NAME) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = colorScheme.outlineVariant.copy(alpha = 0.45f),
                    )
                    Preference(
                        icon = Icons.Default.Code,
                        title = repositoryLabel,
                        summary = stringRes(R.string.about__repository__summary),
                        onClick = { context.launchUrl(R.string.florisboard__repo_url) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = colorScheme.outlineVariant.copy(alpha = 0.45f),
                    )
                    Preference(
                        icon = Icons.Outlined.Policy,
                        title = privacyLabel,
                        summary = stringRes(R.string.about__privacy_policy__summary),
                        onClick = { context.launchUrl(R.string.florisboard__privacy_policy_url) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = colorScheme.outlineVariant.copy(alpha = 0.45f),
                    )
                    Preference(
                        icon = Icons.Outlined.Description,
                        title = stringRes(R.string.about__project_license__title),
                        summary = stringRes(R.string.about__project_license__summary, "license_name" to "Apache 2.0"),
                        onClick = { navController.navigate(Routes.Settings.ProjectLicense) },
                    )
                    if (BuildConfig.HAS_ONDEVICE_VOICE) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.45f),
                        )
                        // The credit the voice model's licence (CC BY 4.0) asks for. It is here and in the
                        // third-party list, and not in the voice panel.
                        Preference(
                            icon = Icons.Outlined.Info,
                            title = stringRes(R.string.about__voice_model_credit__title),
                            summary = stringRes(R.string.about__voice_model_credit__summary),
                            onClick = { navController.navigate(Routes.Settings.ThirdPartyLicenses) },
                        )
                    }
                    if (BuildConfig.HAS_NEURAL_TRANSLITERATION) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.45f),
                        )
                        // The copyright and licence credit of the transliteration model that every edition bundles
                        // (MIT). It is here and in the third-party list, and nowhere in the typing interface.
                        Preference(
                            icon = Icons.Outlined.Info,
                            title = stringRes(R.string.about__translit_model_credit__title),
                            summary = stringRes(R.string.about__translit_model_credit__summary),
                            onClick = { navController.navigate(Routes.Settings.ThirdPartyLicenses) },
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = colorScheme.outlineVariant.copy(alpha = 0.45f),
                    )
                    Preference(
                        icon = Icons.Outlined.Description,
                        title = stringRes(id = R.string.about__third_party_licenses__title),
                        summary = stringRes(id = R.string.about__third_party_licenses__summary),
                        onClick = { navController.navigate(Routes.Settings.ThirdPartyLicenses) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
