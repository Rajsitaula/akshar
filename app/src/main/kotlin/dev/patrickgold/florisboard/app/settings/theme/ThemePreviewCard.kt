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

package dev.patrickgold.florisboard.app.settings.theme

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import dev.patrickgold.florisboard.ime.theme.FlorisImeThemeBaseStyle
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.ime.theme.ThemeExtension
import dev.patrickgold.florisboard.ime.theme.ThemeExtensionComponent
import dev.patrickgold.florisboard.ime.theme.ThemeManager
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import dev.patrickgold.florisboard.lib.io.ZipUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.florisboard.lib.color.MaterialYouFlags
import org.florisboard.lib.compose.AksharMotionSpecs
import org.florisboard.lib.compose.LocalReducedMotion
import org.florisboard.lib.kotlin.io.FsDir
import org.florisboard.lib.kotlin.io.FsFile
import org.florisboard.lib.kotlin.io.subFile
import org.florisboard.lib.snygg.SnyggStylesheet
import org.florisboard.lib.snygg.ui.ProvideSnyggTheme
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.rememberSnyggTheme
import org.florisboard.lib.snygg.ui.rememberSnyggThemeQuery
import org.florisboard.lib.snygg.ui.uriOrNull
import org.florisboard.lib.snygg.value.SnyggAssetResolver
import java.net.URI

internal enum class ThemePreviewFilter(val label: String) {
    ALL("All"),
    DAY("Day"),
    NIGHT("Night"),
}

internal data class ThemePreviewEntry(
    val id: ExtensionComponentName,
    val extensionTitle: String,
    val config: ThemeExtensionComponent,
)

private val AKSHAR_SIGNATURE_THEME_IDS = setOf(
    "akshar_parchment_day",
    "akshar_himalayan_night",
    "akshar_crimson_day",
    "akshar_amoled_night",
    "akshar_everest_day",
    "akshar_chandra_surya_night",
    "akshar_jhanda_night",
    "akshar_rastriya_day",
    "akshar_dhaka_topi_day",
    "akshar_daura_day",
)

internal fun themeDisplaySortTier(id: String): Int = when {
    id in AKSHAR_SIGNATURE_THEME_IDS -> 0
    id.startsWith("akshar_") -> 1
    else -> 2
}

/**
 * Sorts themes so Akshar's signature built-in themes appear first, followed by standard Akshar
 * themes, optionally prioritizing either day or night themes to match the slot being configured.
 */
internal fun sortThemeConfigsForDisplay(
    configs: List<ThemeExtensionComponent>,
    preferNight: Boolean? = null,
): List<ThemeExtensionComponent> {
    return configs.sortedWith(
        compareBy<ThemeExtensionComponent>(
            { themeDisplaySortTier(it.id) },
            {
                when (preferNight) {
                    null -> 0
                    true -> if (it.isNightTheme) 0 else 1
                    false -> if (!it.isNightTheme) 0 else 1
                }
            },
            { it.label.lowercase() },
        )
    )
}

internal fun filterThemeConfigs(
    configs: List<ThemeExtensionComponent>,
    filter: ThemePreviewFilter,
): List<ThemeExtensionComponent> = when (filter) {
    ThemePreviewFilter.ALL -> configs
    ThemePreviewFilter.DAY -> configs.filter { !it.isNightTheme }
    ThemePreviewFilter.NIGHT -> configs.filter { it.isNightTheme }
}

/**
 * No-op [SnyggAssetResolver] used when no readable asset directory or APK asset base is available.
 */
internal object NoOpSnyggAssetResolver : SnyggAssetResolver {
    override fun resolveAbsolutePath(uri: String): Result<String> {
        return Result.failure(UnsupportedOperationException("No asset resolver available for URI '$uri'"))
    }
}

/**
 * Resolves a `flex:/<relativePath>` Snygg asset URI against an APK asset base directory,
 * returning a `file:///android_asset/...` URI understood by Coil's asset fetcher.
 */
internal fun resolveFlexUriToAndroidAsset(
    uri: String,
    assetBasePath: String,
): Result<String> = runCatching {
    val parsed = URI.create(uri)
    require(parsed.scheme == "flex") { "Unsupported URI scheme '${parsed.scheme}' in '$uri'" }
    require(parsed.authority.isNullOrEmpty()) { "Unexpected URI authority '${parsed.authority}' in '$uri'" }
    require(parsed.rawQuery == null && parsed.rawFragment == null) { "Unexpected query or fragment in '$uri'" }
    // Validate the path as written: URI.normalize() would silently collapse "//", "." and "..".
    val decodedPath = requireNotNull(parsed.path) { "URI path is null in '$uri'" }
    val encodedPath = requireNotNull(parsed.rawPath) { "URI raw path is null in '$uri'" }
    require('\u0000' !in decodedPath && '\\' !in decodedPath) { "Invalid characters in URI path '$uri'" }
    require(decodedPath.startsWith("/") && encodedPath.startsWith("/")) { "URI path must be absolute in '$uri'" }
    val decodedRel = decodedPath.removePrefix("/")
    val encodedRel = encodedPath.removePrefix("/")
    require(decodedRel.isNotEmpty() && encodedRel.isNotEmpty()) { "Empty URI path in '$uri'" }
    val invalidSegment: (String) -> Boolean = { it == ".." || it == "." || it.isEmpty() }
    require(decodedRel.split('/').none(invalidSegment) && encodedRel.split('/').none(invalidSegment)) {
        "Path traversal or invalid segment in URI '$uri'"
    }
    val base = assetBasePath.trim('/')
    require(base.isNotEmpty()) { "Asset base path is empty" }
    "file:///android_asset/$base/$encodedRel"
}

/**
 * Resolves a `flex:/<relativePath>` Snygg asset URI against an extracted directory on disk,
 * enforcing canonical prefix containment identical to [dev.patrickgold.florisboard.ime.theme.FlorisAssetResolver].
 */
internal fun resolveFlexUriInDirectory(
    uri: String,
    baseDir: FsDir,
): Result<String> = runCatching {
    val parsed = URI.create(uri)
    require(parsed.scheme == "flex") { "Unsupported URI scheme '${parsed.scheme}' in '$uri'" }
    require(parsed.authority.isNullOrEmpty()) { "Unexpected URI authority '${parsed.authority}' in '$uri'" }
    val rawPath = requireNotNull(parsed.path) { "URI path is null in '$uri'" }
    require('\u0000' !in rawPath && '\\' !in rawPath) { "Invalid characters in URI path '$uri'" }
    val canonicalBase = baseDir.canonicalPath
    val canonicalBasePrefix = if (canonicalBase.endsWith(FsFile.separator)) {
        canonicalBase
    } else {
        canonicalBase + FsFile.separator
    }
    val canonicalFile = baseDir.subFile(rawPath).canonicalFile
    val canonicalPath = canonicalFile.path
    check(canonicalPath.startsWith(canonicalBasePrefix)) {
        "Calculated path '$canonicalPath' does not start with base path '$canonicalBase'"
    }
    check(canonicalFile.exists()) {
        "Calculated path '$canonicalPath' does not exist"
    }
    check(canonicalFile.isFile) {
        "Calculated path '$canonicalPath' is not a file"
    }
    canonicalPath
}

private data class AssetBaseSnyggAssetResolver(
    val assetBasePath: String,
) : SnyggAssetResolver {
    override fun resolveAbsolutePath(uri: String): Result<String> {
        return resolveFlexUriToAndroidAsset(uri, assetBasePath)
    }
}

private data class DirectorySnyggAssetResolver(
    val baseDir: FsDir,
) : SnyggAssetResolver {
    override fun resolveAbsolutePath(uri: String): Result<String> {
        return resolveFlexUriInDirectory(uri, baseDir)
    }
}

/**
 * Builds a [SnyggAssetResolver] for [extension] without extracting archives on disk.
 *
 * Asset-bundled extensions resolve directly to stable `file:///android_asset/...` URIs (so Coil
 * decodes asynchronously off the main thread and shares cached bitmaps across preview cards).
 * Non-asset extensions fall back to an extracted [loadedDir] or [ThemeExtension.workingDir] when
 * available, and otherwise to [NoOpSnyggAssetResolver].
 */
internal fun createThemeExtensionAssetResolver(
    extension: ThemeExtension,
    loadedDir: FsDir? = null,
): SnyggAssetResolver {
    val sourceRef = extension.sourceRef
    if (sourceRef != null && sourceRef.isAssets) {
        val assetBase = sourceRef.relativePath.trim('/')
        if (assetBase.isNotEmpty()) {
            return AssetBaseSnyggAssetResolver(assetBase)
        }
    }
    val dir = loadedDir ?: extension.workingDir
    if (dir != null) {
        return DirectorySnyggAssetResolver(dir)
    }
    return NoOpSnyggAssetResolver
}

/**
 * Remembers one [SnyggAssetResolver] per indexed [ThemeExtension] (keyed by extension ID) so
 * theme preview grids share stable resolver instances without per-card allocations.
 */
@Composable
internal fun rememberThemePreviewAssetResolvers(
    extensions: List<ThemeExtension>,
    activeThemeInfo: ThemeManager.ThemeInfo? = null,
): Map<String, SnyggAssetResolver> {
    val activeExtId = activeThemeInfo?.takeIf { it.loadFailure == null && it.loadedDir != null }?.name?.extensionId
    val activeLoadedDir = activeThemeInfo?.takeIf { it.loadFailure == null }?.loadedDir
    return remember(extensions, activeExtId, activeLoadedDir) {
        buildMap {
            for (ext in extensions) {
                val fallbackDir = if (ext.meta.id == activeExtId) activeLoadedDir else null
                put(ext.meta.id, createThemeExtensionAssetResolver(ext, fallbackDir))
            }
        }
    }
}

/**
 * Reads and parses a theme's Snygg stylesheet directly from its asset folder or `.flex` archive
 * without extracting temporary files to disk.
 */
internal fun loadThemePreviewStylesheet(
    context: Context,
    extension: ThemeExtension,
    config: ThemeExtensionComponent,
): SnyggStylesheet {
    val relPath = config.stylesheetPath()
    val rawJson = extension.sourceRef?.let { sourceRef ->
        ZipUtils.readFileFromArchive(context, sourceRef, relPath).getOrNull()
    } ?: extension.readExtensionFile(context, relPath)
    return rawJson
        ?.let { SnyggStylesheet.fromJson(it).getOrNull() }
        ?: FlorisImeThemeBaseStyle
}

/**
 * Asynchronously loads and remembers parsed Snygg stylesheets for all indexed theme extensions so
 * visual theme galleries render authentic live colors without blocking the main thread.
 */
@Composable
internal fun rememberThemePreviewStylesheets(
    extensions: List<ThemeExtension>,
): Map<ExtensionComponentName, SnyggStylesheet> {
    val context = LocalContext.current
    var cache by remember { mutableStateOf<Map<ExtensionComponentName, SnyggStylesheet>>(emptyMap()) }

    LaunchedEffect(extensions) {
        val loaded = withContext(Dispatchers.IO) {
            buildMap {
                for (ext in extensions) {
                    for (config in ext.themes) {
                        val key = ExtensionComponentName(ext.meta.id, config.id)
                        put(key, loadThemePreviewStylesheet(context, ext, config))
                    }
                }
            }
        }
        cache = loaded
    }
    return cache
}

/**
 * Visual theme card rendering a live miniature Akshar keyboard preview, Day/Night indicator,
 * selection checkmark ring, and theme title.
 */
@Composable
internal fun ThemePreviewCard(
    config: ThemeExtensionComponent,
    stylesheet: SnyggStylesheet?,
    dynamicAccentColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    previewHeight: Dp = 96.dp,
    assetResolver: SnyggAssetResolver? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val reducedMotion = LocalReducedMotion.current
    val cornerRadius by animateDpAsState(
        targetValue = if (selected) 22.dp else 16.dp,
        animationSpec = AksharMotionSpecs.fastSpatial(reducedMotion),
        label = "themePreviewCardCorner",
    )
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            lerp(colorScheme.surfaceContainerLow, colorScheme.primaryContainer, 0.55f)
        } else {
            colorScheme.surfaceContainerLow
        },
        animationSpec = AksharMotionSpecs.fastEffects(reducedMotion),
        label = "themePreviewCardColor",
    )
    val modeTag = if (config.isNightTheme) "Night" else "Day"

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = if (selected) BorderStroke(2.dp, colorScheme.primary) else null,
        modifier = modifier.semantics(mergeDescendants = true) {
            this.selected = selected
            role = Role.RadioButton
            contentDescription = "${config.label} ($modeTag theme)"
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(previewHeight),
            ) {
                KeyboardThemeMiniPreview(
                    stylesheet = stylesheet ?: FlorisImeThemeBaseStyle,
                    materialYouFlags = config.materialYouFlags,
                    dynamicAccentColor = dynamicAccentColor,
                    isNightTheme = config.isNightTheme,
                    assetResolver = assetResolver,
                    modifier = Modifier.fillMaxSize(),
                )
                if (selected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(colorScheme.primary)
                            .border(1.5.dp, colorScheme.onPrimary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = colorScheme.onPrimary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = config.label,
                    color = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                    style = if (selected) {
                        MaterialTheme.typography.labelMediumEmphasized
                    } else {
                        MaterialTheme.typography.labelMedium
                    },
                    maxLines = 2,
                    minLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (config.isNightTheme) Icons.Default.DarkMode else Icons.Default.LightMode,
                    contentDescription = modeTag,
                    tint = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

/**
 * Miniature Akshar keyboard thumbnail styled directly from the theme's compiled [SnyggStylesheet],
 * supporting both static stylesheets and Material 3 Expressive dynamic color schemes.
 */
@Composable
internal fun KeyboardThemeMiniPreview(
    stylesheet: SnyggStylesheet,
    materialYouFlags: MaterialYouFlags,
    dynamicAccentColor: Color,
    isNightTheme: Boolean,
    modifier: Modifier = Modifier,
    assetResolver: SnyggAssetResolver? = null,
) {
    val snyggTheme = rememberSnyggTheme(stylesheet)
    ProvideSnyggTheme(
        snyggTheme = snyggTheme,
        dynamicAccentColor = dynamicAccentColor,
        assetResolver = assetResolver ?: NoOpSnyggAssetResolver,
        materialYouFlags = materialYouFlags,
    ) {
        MiniKeyboardPreviewContent(
            isNightTheme = isNightTheme,
            modifier = modifier,
        )
    }
}

/**
 * Resolved color palette for drawn Akshar keyboard previews and tour illustrations, derived from
 * the active Snygg theme provided by [ProvideSnyggTheme].
 */
internal data class IllustrationColors(
    val windowBg: Color,
    val onWindow: Color,
    val isBorderless: Boolean,
    val keyBg: Color,
    val keyFg: Color,
    val modifierKeyBg: Color,
    val smartbarBg: Color,
    val accentBg: Color,
    val enterBg: Color,
    val enterFg: Color,
    val candidateHighlightBg: Color,
    val candidateHighlightFg: Color,
    val mutedFg: Color,
    val frameOutline: Color,
    val hasBackgroundImage: Boolean = false,
)

/**
 * Resolves [IllustrationColors] from the current Snygg theme queries, falling back to day or night
 * defaults when a stylesheet omits specific tokens.
 */
@Composable
internal fun rememberIllustrationColors(
    isNightTheme: Boolean = false,
): IllustrationColors {
    val windowStyle = rememberSnyggThemeQuery(FlorisImeUi.Window.elementName)
    val keyStyle = rememberSnyggThemeQuery(FlorisImeUi.Key.elementName)
    val cardStyle = rememberSnyggThemeQuery(FlorisImeUi.ClipboardItem.elementName)
    val trackStyle = rememberSnyggThemeQuery(FlorisImeUi.ClipboardFilterRow.elementName)
    val enterStyle = rememberSnyggThemeQuery(
        elementName = FlorisImeUi.Key.elementName,
        attributes = mapOf(FlorisImeUi.Attr.Code to KeyCode.ENTER),
    )
    val activeChipStyle = rememberSnyggThemeQuery(
        elementName = FlorisImeUi.ClipboardFilterChip.elementName,
        attributes = mapOf("state" to "active"),
    )
    val autoCommitStyle = rememberSnyggThemeQuery(
        elementName = FlorisImeUi.SmartbarCandidateWord.elementName,
        attributes = mapOf("auto-commit" to 1),
    )
    val hintStyle = rememberSnyggThemeQuery(FlorisImeUi.KeyHint.elementName)

    return remember(
        isNightTheme,
        windowStyle,
        keyStyle,
        cardStyle,
        trackStyle,
        enterStyle,
        activeChipStyle,
        autoCommitStyle,
        hintStyle,
    ) {
        val fallbackBg = if (isNightTheme) Color(0xFF181C24) else Color(0xFFECEAE4)
        val fallbackFg = if (isNightTheme) Color(0xFFF2F5FA) else Color(0xFF1B2A4A)
        val fallbackSurface = if (isNightTheme) Color(0xFF262D3B) else Color.White

        val windowBg = windowStyle.background(Color.Unspecified).takeOrElse { fallbackBg }
        val onWindow = windowStyle.foreground(Color.Unspecified).takeOrElse { fallbackFg }
        val hasBackgroundImage = windowStyle.backgroundImage.uriOrNull() != null
        val rawKeyBg = keyStyle.background(Color.Unspecified)
        val isBorderless = rawKeyBg == Color.Transparent || (rawKeyBg != Color.Unspecified && rawKeyBg.alpha < 0.05f)
        val keyBg = if (isBorderless) {
            Color.Transparent
        } else {
            rawKeyBg.takeOrElse {
                cardStyle.background(Color.Unspecified).takeOrElse { fallbackSurface }
            }
        }
        val keyFg = keyStyle.foreground(Color.Unspecified).takeOrElse { onWindow }
        val modifierKeyBg = if (isBorderless) {
            lerp(windowBg, onWindow, 0.08f)
        } else {
            trackStyle.background(Color.Unspecified).takeOrElse { lerp(windowBg, keyBg, 0.45f) }
        }
        val smartbarBg = trackStyle.background(Color.Unspecified).takeOrElse { lerp(windowBg, onWindow, 0.05f) }
        val accentBg = activeChipStyle.background(Color.Unspecified).takeOrElse {
            enterStyle.background(Color.Unspecified).takeOrElse { Color(0xFFC8102E) }
        }
        val enterBg = enterStyle.background(Color.Unspecified).takeOrElse { accentBg }
        val enterFg = activeChipStyle.foreground(Color.Unspecified).takeOrElse {
            enterStyle.foreground(Color.Unspecified).takeOrElse { Color.White }
        }
        val candidateHighlightBg = autoCommitStyle.background(Color.Unspecified).takeOrElse {
            lerp(smartbarBg, accentBg, 0.16f)
        }
        val candidateHighlightFg = autoCommitStyle.foreground(Color.Unspecified).takeOrElse { accentBg }
        val mutedFg = hintStyle.foreground(Color.Unspecified).takeOrElse { onWindow.copy(alpha = 0.65f) }
        val frameOutline = onWindow.copy(alpha = 0.14f)

        IllustrationColors(
            windowBg = windowBg,
            onWindow = onWindow,
            isBorderless = isBorderless,
            keyBg = keyBg,
            keyFg = keyFg,
            modifierKeyBg = modifierKeyBg,
            smartbarBg = smartbarBg,
            accentBg = accentBg,
            enterBg = enterBg,
            enterFg = enterFg,
            candidateHighlightBg = candidateHighlightBg,
            candidateHighlightFg = candidateHighlightFg,
            mutedFg = mutedFg,
            frameOutline = frameOutline,
            hasBackgroundImage = hasBackgroundImage,
        )
    }
}

@Composable
private fun MiniKeyboardPreviewContent(
    isNightTheme: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = rememberIllustrationColors(isNightTheme)
    val frameShape = RoundedCornerShape(10.dp)

    val row1 = remember { listOf("क", "ख", "ग", "घ", "च", "ज", "ट") }
    val row2 = remember { listOf("त", "थ", "द", "न", "प", "म", "र") }
    val row3 = remember { listOf("ल", "व", "स", "ह", "य") }

    Box(
        modifier = modifier
            .clip(frameShape)
            .background(colors.windowBg)
            .border(0.75.dp, colors.frameOutline, frameShape),
    ) {
        if (colors.hasBackgroundImage) {
            SnyggBox(
                elementName = FlorisImeUi.Window.elementName,
                modifier = Modifier.matchParentSize(),
                supportsBackgroundImage = true,
                allowClip = false,
            ) {}
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            // Mini Smartbar with auto-commit highlight chip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(15.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.smartbarBg.copy(alpha = 0.85f))
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.candidateHighlightBg)
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "नमस्ते",
                        color = colors.candidateHighlightFg,
                        fontSize = 6.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                Text(
                    text = "नेपाल",
                    color = colors.mutedFg,
                    fontSize = 6.5.sp,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(colors.accentBg.copy(alpha = 0.85f)),
                )
            }

            // Row 1 keys
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            ) {
                for (glyph in row1) {
                    MiniKeyCap(
                        label = glyph,
                        background = colors.keyBg,
                        foreground = colors.keyFg,
                        borderColor = if (colors.isBorderless) Color.Transparent else colors.frameOutline.copy(alpha = 0.10f),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Row 2 keys
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            ) {
                for (glyph in row2) {
                    MiniKeyCap(
                        label = glyph,
                        background = colors.keyBg,
                        foreground = colors.keyFg,
                        borderColor = if (colors.isBorderless) Color.Transparent else colors.frameOutline.copy(alpha = 0.10f),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Row 3 keys (Shift + letters + Backspace)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            ) {
                MiniKeyCap(
                    label = "⇧",
                    background = colors.modifierKeyBg,
                    foreground = colors.mutedFg,
                    borderColor = Color.Transparent,
                    modifier = Modifier.weight(1.25f),
                )
                for (glyph in row3) {
                    MiniKeyCap(
                        label = glyph,
                        background = colors.keyBg,
                        foreground = colors.keyFg,
                        borderColor = if (colors.isBorderless) Color.Transparent else colors.frameOutline.copy(alpha = 0.10f),
                        modifier = Modifier.weight(1f),
                    )
                }
                MiniKeyCap(
                    label = "⌫",
                    background = colors.modifierKeyBg,
                    foreground = colors.mutedFg,
                    borderColor = Color.Transparent,
                    modifier = Modifier.weight(1.25f),
                )
            }

            // Bottom row (Symbols + Spacebar + Accent Enter key)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            ) {
                MiniKeyCap(
                    label = "१२३",
                    background = colors.modifierKeyBg,
                    foreground = colors.mutedFg,
                    borderColor = Color.Transparent,
                    fontSizeSp = 6.5f,
                    modifier = Modifier.weight(1.5f),
                )
                MiniKeyCap(
                    label = "नेपाली",
                    background = if (colors.isBorderless) colors.modifierKeyBg else colors.keyBg,
                    foreground = colors.mutedFg,
                    borderColor = if (colors.isBorderless) Color.Transparent else colors.frameOutline.copy(alpha = 0.10f),
                    fontSizeSp = 6.5f,
                    modifier = Modifier.weight(3.8f),
                )
                MiniKeyCap(
                    label = "↵",
                    background = colors.enterBg,
                    foreground = colors.enterFg,
                    borderColor = Color.Transparent,
                    fontSizeSp = 8f,
                    modifier = Modifier.weight(1.6f),
                )
            }
        }
    }
}

@Composable
internal fun MiniKeyCap(
    label: String,
    background: Color,
    foreground: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
    fontSizeSp: Float = 7.5f,
    cornerRadius: Dp = 3.5.dp,
    lineHeight: TextUnit = TextUnit.Unspecified,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(shape)
            .background(background)
            .then(
                if (borderColor.alpha > 0f) {
                    Modifier.border(0.5.dp, borderColor, shape)
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = foreground,
            fontSize = fontSizeSp.sp,
            lineHeight = lineHeight,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}
