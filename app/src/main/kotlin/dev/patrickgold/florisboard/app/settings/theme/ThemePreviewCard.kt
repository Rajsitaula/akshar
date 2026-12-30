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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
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
import dev.patrickgold.florisboard.ime.theme.scalePreviewCornerDp
import dev.patrickgold.florisboard.lib.io.FlorisRef
import dev.patrickgold.florisboard.lib.io.ZipUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.florisboard.lib.color.MaterialYouFlags
import org.florisboard.lib.compose.AksharMotionSpecs
import org.florisboard.lib.compose.LocalReducedMotion
import org.florisboard.lib.kotlin.io.FsDir
import org.florisboard.lib.kotlin.io.FsFile
import org.florisboard.lib.kotlin.io.subDir
import org.florisboard.lib.kotlin.io.subFile
import org.florisboard.lib.snygg.SnyggElementRule
import org.florisboard.lib.snygg.SnyggSinglePropertySet
import org.florisboard.lib.snygg.SnyggStylesheet
import org.florisboard.lib.snygg.ui.ProvideSnyggTheme
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.rememberSnyggTheme
import org.florisboard.lib.snygg.ui.rememberSnyggThemeQuery
import org.florisboard.lib.snygg.ui.uriOrNull
import org.florisboard.lib.snygg.value.SnyggAssetResolver
import org.florisboard.lib.snygg.value.SnyggCircleShapeValue
import org.florisboard.lib.snygg.value.SnyggCutCornerDpShapeValue
import org.florisboard.lib.snygg.value.SnyggCutCornerPercentShapeValue
import org.florisboard.lib.snygg.value.SnyggRectangleShapeValue
import org.florisboard.lib.snygg.value.SnyggRoundedCornerDpShapeValue
import org.florisboard.lib.snygg.value.SnyggRoundedCornerPercentShapeValue
import org.florisboard.lib.snygg.value.SnyggStaticColorValue
import org.florisboard.lib.snygg.value.SnyggValue
import java.net.URI
import java.util.UUID
import java.util.zip.ZipFile

private const val MAX_PREVIEW_ASSET_BYTES = 15L * 1024L * 1024L
private const val PREVIEW_COPY_BUFFER_BYTES = 8 * 1024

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

internal data class ThemePreviewCacheKey(
    val extensionId: String,
    val componentId: String,
    val extensionIdentity: Int,
)

internal data class LazyThemePreviewData(
    val stylesheet: SnyggStylesheet,
    val assetResolver: SnyggAssetResolver,
)

/**
 * Session cache for lazily parsed stylesheets and preview asset resolvers so only visible grid
 * tiles perform I/O and scrolling back is instantaneous.
 */
internal class ThemePreviewCache {
    private val entries = mutableStateMapOf<ThemePreviewCacheKey, LazyThemePreviewData>()

    operator fun get(key: ThemePreviewCacheKey): LazyThemePreviewData? = entries[key]

    operator fun set(key: ThemePreviewCacheKey, value: LazyThemePreviewData) {
        entries[key] = value
    }
}

@Composable
internal fun rememberThemePreviewCache(): ThemePreviewCache {
    return remember { ThemePreviewCache() }
}

/**
 * Lazily parses [config]'s stylesheet (and, for internal `.flex` themes with a window background
 * image, extracts only that single image into cache) off the main thread when this tile is
 * composed into view.
 */
@Composable
internal fun rememberLazyThemePreview(
    extension: ThemeExtension,
    config: ThemeExtensionComponent,
    activeThemeInfo: ThemeManager.ThemeInfo?,
    cache: ThemePreviewCache,
): LazyThemePreviewData? {
    val context = LocalContext.current
    val extensionIdentity = if (extension.sourceRef?.isInternal == true) {
        System.identityHashCode(extension)
    } else {
        0
    }
    val key = ThemePreviewCacheKey(
        extensionId = extension.meta.id,
        componentId = config.id,
        extensionIdentity = extensionIdentity,
    )
    val cached = cache[key]
    LaunchedEffect(key, activeThemeInfo?.loadedDir) {
        if (cache[key] != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            loadLazyThemePreviewData(
                context = context,
                extension = extension,
                config = config,
                activeThemeInfo = activeThemeInfo,
            )
        }
        cache[key] = loaded
    }
    return cached
}

private fun loadLazyThemePreviewData(
    context: Context,
    extension: ThemeExtension,
    config: ThemeExtensionComponent,
    activeThemeInfo: ThemeManager.ThemeInfo?,
): LazyThemePreviewData {
    val stylesheet = loadThemePreviewStylesheet(context, extension, config)
    val sourceRef = extension.sourceRef
    if (sourceRef != null && sourceRef.isAssets) {
        return LazyThemePreviewData(
            stylesheet = stylesheet,
            assetResolver = createThemeExtensionAssetResolver(extension, null),
        )
    }
    val activeDir = activeThemeInfo
        ?.takeIf { it.loadFailure == null && it.name.extensionId == extension.meta.id }
        ?.loadedDir
    if (activeDir != null) {
        return LazyThemePreviewData(
            stylesheet = stylesheet,
            assetResolver = createThemeExtensionAssetResolver(extension, activeDir),
        )
    }
    val bgUri = findWindowBackgroundFlexUri(stylesheet)
    if (bgUri != null && sourceRef != null && sourceRef.isInternal) {
        val archiveFile = sourceRef.absoluteFile(context)
        val archiveStamp = archiveFile.lastModified() xor (archiveFile.length() shl 16)
        val extractedDir = extractSingleFlexAssetForPreview(
            context = context,
            sourceRef = sourceRef,
            flexUri = bgUri,
            cacheKey = "${sanitizeCacheSegment(extension.meta.id)}_${archiveStamp.toULong()}",
        )
        if (extractedDir != null) {
            return LazyThemePreviewData(
                stylesheet = stylesheet,
                assetResolver = DirectorySnyggAssetResolver(extractedDir),
            )
        }
    }
    return LazyThemePreviewData(
        stylesheet = stylesheet,
        assetResolver = createThemeExtensionAssetResolver(extension, null),
    )
}

private fun findWindowBackgroundFlexUri(stylesheet: SnyggStylesheet): String? {
    for ((rule, propertySet) in stylesheet.rules) {
        if (rule is SnyggElementRule && rule.elementName == FlorisImeUi.Window.elementName) {
            val single = propertySet as? SnyggSinglePropertySet ?: continue
            val uri = single.backgroundImage.uriOrNull()
            if (uri != null) return uri
        }
    }
    return null
}

private fun extractSingleFlexAssetForPreview(
    context: Context,
    sourceRef: FlorisRef,
    flexUri: String,
    cacheKey: String,
): FsDir? = runCatching {
    val relPath = parseFlexRelativePath(flexUri) ?: return@runCatching null
    val archiveFile = sourceRef.absoluteFile(context)
    if (!archiveFile.isFile) return@runCatching null

    val baseDir = context.cacheDir.subDir("theme_preview_assets").subDir(cacheKey)
    baseDir.mkdirs()
    val canonicalBase = baseDir.canonicalPath
    val canonicalPrefix = if (canonicalBase.endsWith(FsFile.separator)) {
        canonicalBase
    } else {
        canonicalBase + FsFile.separator
    }
    val targetFile = baseDir.subFile(relPath).canonicalFile
    if (!targetFile.path.startsWith(canonicalPrefix)) return@runCatching null
    if (targetFile.isFile && targetFile.length() > 0L) return@runCatching baseDir

    ZipFile(archiveFile).use { zip ->
        val entry = zip.getEntry(relPath) ?: return@runCatching null
        if (entry.isDirectory) return@runCatching null
        targetFile.parentFile?.mkdirs()
        val tempFile = FsFile(targetFile.parentFile, "${targetFile.name}.${UUID.randomUUID()}.tmp")
        var total = 0L
        try {
            zip.getInputStream(entry).use { input ->
                tempFile.outputStream().use { output ->
                    val buffer = ByteArray(PREVIEW_COPY_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > MAX_PREVIEW_ASSET_BYTES) {
                            error("Preview asset exceeds max size")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }
    baseDir
}.getOrNull()

private fun parseFlexRelativePath(uri: String): String? {
    val parsed = runCatching { URI.create(uri) }.getOrNull() ?: return null
    if (parsed.scheme != "flex") return null
    if (!parsed.authority.isNullOrEmpty()) return null
    if (parsed.rawQuery != null || parsed.rawFragment != null) return null
    val path = parsed.path ?: return null
    if ('\u0000' in path || '\\' in path || !path.startsWith("/")) return null
    val rel = path.removePrefix("/")
    if (rel.isEmpty()) return null
    val segments = rel.split('/')
    if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
    return rel
}

private fun sanitizeCacheSegment(raw: String): String {
    return raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
}

/**
 * Clean minimal theme tile showing a live miniature keyboard preview, the theme name below,
 * and a clear selection ring and check badge when active.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ThemeFamilyTile(
    title: String,
    config: ThemeExtensionComponent,
    previewData: LazyThemePreviewData?,
    dynamicAccentColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    previewHeight: Dp = 96.dp,
    onLongClick: (() -> Unit)? = null,
    optionsContentDescription: String? = null,
    renameActionLabel: String? = null,
    deleteActionLabel: String? = null,
    onRenameAction: (() -> Unit)? = null,
    onDeleteAction: (() -> Unit)? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val reducedMotion = LocalReducedMotion.current
    val cornerRadius by animateDpAsState(
        targetValue = if (selected) 24.dp else 16.dp,
        animationSpec = AksharMotionSpecs.fastSpatial(reducedMotion),
        label = "themeTileCorner",
    )
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            lerp(colorScheme.surfaceContainerLow, colorScheme.primaryContainer, 0.45f)
        } else {
            colorScheme.surfaceContainerLow
        },
        animationSpec = AksharMotionSpecs.fastEffects(reducedMotion),
        label = "themeTileColor",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colorScheme.primary else Color.Transparent,
        animationSpec = AksharMotionSpecs.fastEffects(reducedMotion),
        label = "themeTileBorder",
    )
    val shape = RoundedCornerShape(cornerRadius)

    val a11yActions = remember(renameActionLabel, deleteActionLabel, onRenameAction, onDeleteAction) {
        buildList {
            if (renameActionLabel != null && onRenameAction != null) {
                add(CustomAccessibilityAction(renameActionLabel) { onRenameAction(); true })
            }
            if (deleteActionLabel != null && onDeleteAction != null) {
                add(CustomAccessibilityAction(deleteActionLabel) { onDeleteAction(); true })
            }
        }
    }

    Surface(
        shape = shape,
        color = containerColor,
        border = if (selected) BorderStroke(2.dp, borderColor) else null,
        modifier = modifier
            .clip(shape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics(mergeDescendants = true) {
                this.selected = selected
                role = Role.RadioButton
                contentDescription = title
                if (a11yActions.isNotEmpty()) {
                    customActions = a11yActions
                }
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
                if (previewData != null) {
                    KeyboardThemeMiniPreview(
                        stylesheet = previewData.stylesheet,
                        materialYouFlags = config.materialYouFlags,
                        dynamicAccentColor = dynamicAccentColor,
                        isNightTheme = config.isNightTheme,
                        assetResolver = previewData.assetResolver,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(MaterialTheme.shapes.small)
                            .background(colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)),
                    )
                }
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
                    .heightIn(min = 32.dp)
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                    style = if (selected) {
                        MaterialTheme.typography.labelMediumEmphasized
                    } else {
                        MaterialTheme.typography.labelMedium
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onLongClick != null) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = optionsContentDescription,
                                onClick = onLongClick,
                            )
                            .semantics {
                                if (optionsContentDescription != null) {
                                    contentDescription = optionsContentDescription
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = null,
                            tint = colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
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
    showWindowBackground: Boolean = true,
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
            showWindowBackground = showWindowBackground,
            modifier = modifier,
        )
    }
}

/**
 * Resolved color and shape palette for drawn Akshar keyboard previews and tour illustrations,
 * derived from the active Snygg theme provided by [ProvideSnyggTheme].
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
    val keyBorder: Color = Color.Unspecified,
    val modifierKeyFg: Color = mutedFg,
    val spaceKeyBg: Color = keyBg,
    val spaceKeyFg: Color = mutedFg,
    val keyShape: Shape = RoundedCornerShape(3.5.dp),
    val modifierKeyShape: Shape = keyShape,
    val spaceKeyShape: Shape = keyShape,
    val enterKeyShape: Shape = keyShape,
    val candidatePillShape: Shape = RoundedCornerShape(4.dp),
)

internal fun scaleSnyggShapeForMiniPreview(
    shapeValue: SnyggValue,
    fallbackCornerDp: Float = 3.5f,
    scaleFactor: Float = 0.42f,
    maxCornerDp: Float = 10f,
): Shape = when (shapeValue) {
    is SnyggRectangleShapeValue -> RectangleShape
    is SnyggCircleShapeValue -> CircleShape
    is SnyggRoundedCornerPercentShapeValue -> RoundedCornerShape(
        shapeValue.topStart.coerceIn(0, 50),
        shapeValue.topEnd.coerceIn(0, 50),
        shapeValue.bottomEnd.coerceIn(0, 50),
        shapeValue.bottomStart.coerceIn(0, 50),
    )
    is SnyggRoundedCornerDpShapeValue -> RoundedCornerShape(
        scalePreviewCornerDp(shapeValue.topStart.value, scaleFactor, maxCornerDp).dp,
        scalePreviewCornerDp(shapeValue.topEnd.value, scaleFactor, maxCornerDp).dp,
        scalePreviewCornerDp(shapeValue.bottomEnd.value, scaleFactor, maxCornerDp).dp,
        scalePreviewCornerDp(shapeValue.bottomStart.value, scaleFactor, maxCornerDp).dp,
    )
    is SnyggCutCornerPercentShapeValue -> CutCornerShape(
        shapeValue.topStart.coerceIn(0, 50),
        shapeValue.topEnd.coerceIn(0, 50),
        shapeValue.bottomEnd.coerceIn(0, 50),
        shapeValue.bottomStart.coerceIn(0, 50),
    )
    is SnyggCutCornerDpShapeValue -> CutCornerShape(
        scalePreviewCornerDp(shapeValue.topStart.value, scaleFactor, maxCornerDp).dp,
        scalePreviewCornerDp(shapeValue.topEnd.value, scaleFactor, maxCornerDp).dp,
        scalePreviewCornerDp(shapeValue.bottomEnd.value, scaleFactor, maxCornerDp).dp,
        scalePreviewCornerDp(shapeValue.bottomStart.value, scaleFactor, maxCornerDp).dp,
    )
    else -> RoundedCornerShape(fallbackCornerDp.dp)
}

/**
 * Resolves [IllustrationColors] from the current Snygg theme queries, falling back cleanly for
 * legacy or third-party stylesheets that omit Material 3 Expressive role rules.
 */
@Composable
internal fun rememberIllustrationColors(
    isNightTheme: Boolean = false,
): IllustrationColors {
    val windowStyle = rememberSnyggThemeQuery(FlorisImeUi.Window.elementName)
    val keyStyle = rememberSnyggThemeQuery(FlorisImeUi.Key.elementName)
    val functionKeyStyle = rememberSnyggThemeQuery(
        elementName = FlorisImeUi.Key.elementName,
        attributes = mapOf(FlorisImeUi.Attr.Code to KeyCode.SHIFT),
    )
    val spaceStyle = rememberSnyggThemeQuery(
        elementName = FlorisImeUi.Key.elementName,
        attributes = mapOf(FlorisImeUi.Attr.Code to KeyCode.SPACE),
    )
    val cardStyle = rememberSnyggThemeQuery(FlorisImeUi.ClipboardItem.elementName)
    val trackStyle = rememberSnyggThemeQuery(FlorisImeUi.ClipboardFilterRow.elementName)
    val smartbarStyle = rememberSnyggThemeQuery(FlorisImeUi.Smartbar.elementName)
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
        functionKeyStyle,
        spaceStyle,
        cardStyle,
        trackStyle,
        smartbarStyle,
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
        val keyBorder = (keyStyle.borderColor as? SnyggStaticColorValue)?.color ?: Color.Unspecified
        val mutedFg = hintStyle.foreground(Color.Unspecified).takeOrElse { onWindow.copy(alpha = 0.65f) }

        val rawFuncBg = functionKeyStyle.background(Color.Unspecified)
        val hasExplicitFuncRole = rawFuncBg.isSpecified && rawFuncBg != rawKeyBg && rawFuncBg.alpha >= 0.05f
        val modifierKeyBg = when {
            hasExplicitFuncRole -> rawFuncBg
            isBorderless -> lerp(windowBg, onWindow, 0.08f)
            hasBackgroundImage && keyBg.alpha < 0.99f -> keyBg
            else -> trackStyle.background(Color.Unspecified).takeOrElse { lerp(windowBg, keyBg, 0.45f) }
        }
        val modifierKeyFg = if (hasExplicitFuncRole) {
            functionKeyStyle.foreground(Color.Unspecified).takeOrElse { keyFg }
        } else {
            mutedFg
        }

        val rawSpaceBg = spaceStyle.background(Color.Unspecified)
        val spaceKeyBg = when {
            isBorderless -> modifierKeyBg
            rawSpaceBg.isSpecified && rawSpaceBg.alpha >= 0.05f -> rawSpaceBg
            else -> keyBg
        }
        val spaceKeyFg = spaceStyle.foreground(Color.Unspecified).takeOrElse { mutedFg }

        val smartbarBg = smartbarStyle.background(Color.Unspecified).takeOrElse {
            trackStyle.background(Color.Unspecified).takeOrElse { lerp(windowBg, onWindow, 0.05f) }
        }
        val accentBg = enterStyle.background(Color.Unspecified).takeOrElse {
            activeChipStyle.background(Color.Unspecified).takeOrElse { Color(0xFFC8102E) }
        }
        val enterBg = enterStyle.background(Color.Unspecified).takeOrElse { accentBg }
        val enterFg = enterStyle.foreground(Color.Unspecified).takeOrElse {
            activeChipStyle.foreground(Color.Unspecified).takeOrElse { Color.White }
        }
        val candidateHighlightBg = autoCommitStyle.background(Color.Unspecified).takeOrElse {
            lerp(smartbarBg, accentBg, 0.16f)
        }
        val candidateHighlightFg = autoCommitStyle.foreground(Color.Unspecified).takeOrElse { accentBg }
        val frameOutline = onWindow.copy(alpha = 0.14f)

        val keyShape = scaleSnyggShapeForMiniPreview(keyStyle.shape, fallbackCornerDp = 3.5f)
        val modifierKeyShape = scaleSnyggShapeForMiniPreview(functionKeyStyle.shape, fallbackCornerDp = 3.5f)
        val spaceKeyShape = scaleSnyggShapeForMiniPreview(spaceStyle.shape, fallbackCornerDp = 3.5f)
        val enterKeyShape = scaleSnyggShapeForMiniPreview(enterStyle.shape, fallbackCornerDp = 3.5f)
        val candidatePillShape = scaleSnyggShapeForMiniPreview(autoCommitStyle.shape, fallbackCornerDp = 4f)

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
            keyBorder = keyBorder,
            modifierKeyFg = modifierKeyFg,
            spaceKeyBg = spaceKeyBg,
            spaceKeyFg = spaceKeyFg,
            keyShape = keyShape,
            modifierKeyShape = modifierKeyShape,
            spaceKeyShape = spaceKeyShape,
            enterKeyShape = enterKeyShape,
            candidatePillShape = candidatePillShape,
        )
    }
}

@Composable
private fun MiniKeyboardPreviewContent(
    isNightTheme: Boolean,
    showWindowBackground: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = rememberIllustrationColors(isNightTheme)
    val frameShape = RoundedCornerShape(10.dp)

    val row1 = remember { listOf("क", "ख", "ग", "घ", "च", "ज", "ट") }
    val row2 = remember { listOf("त", "थ", "द", "न", "प", "म", "र") }
    val row3 = remember { listOf("ल", "व", "स", "ह", "य") }

    val keyBorder = when {
        colors.isBorderless -> Color.Transparent
        colors.keyBorder.isSpecified -> colors.keyBorder
        else -> colors.frameOutline.copy(alpha = 0.10f)
    }
    val translucentImageKeys = colors.hasBackgroundImage && !colors.isBorderless && colors.keyBg.alpha < 0.99f
    val modifierBorder = if (translucentImageKeys) keyBorder else Color.Transparent
    val renderedSmartbarBg = if (colors.smartbarBg.alpha < 0.99f) {
        colors.smartbarBg
    } else {
        colors.smartbarBg.copy(alpha = 0.85f)
    }
    val smartbarSecondaryText = if (colors.hasBackgroundImage && colors.smartbarBg.alpha < 0.99f) {
        colors.onWindow
    } else {
        colors.mutedFg
    }

    val frameModifier = if (showWindowBackground) {
        modifier
            .clearAndSetSemantics {}
            .clip(frameShape)
            .background(colors.windowBg)
            .border(0.75.dp, colors.frameOutline, frameShape)
    } else {
        modifier
            .clearAndSetSemantics {}
            .clip(frameShape)
            .border(0.75.dp, colors.frameOutline, frameShape)
    }

    Box(modifier = frameModifier) {
        if (showWindowBackground && colors.hasBackgroundImage) {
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(15.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(renderedSmartbarBg)
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(colors.candidatePillShape)
                        .background(colors.candidateHighlightBg)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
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
                    color = smartbarSecondaryText,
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
                        borderColor = keyBorder,
                        shape = colors.keyShape,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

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
                        borderColor = keyBorder,
                        shape = colors.keyShape,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            ) {
                MiniKeyCap(
                    label = "⇧",
                    background = colors.modifierKeyBg,
                    foreground = colors.modifierKeyFg,
                    borderColor = modifierBorder,
                    shape = colors.modifierKeyShape,
                    modifier = Modifier.weight(1.25f),
                )
                for (glyph in row3) {
                    MiniKeyCap(
                        label = glyph,
                        background = colors.keyBg,
                        foreground = colors.keyFg,
                        borderColor = keyBorder,
                        shape = colors.keyShape,
                        modifier = Modifier.weight(1f),
                    )
                }
                MiniKeyCap(
                    label = "⌫",
                    background = colors.modifierKeyBg,
                    foreground = colors.modifierKeyFg,
                    borderColor = modifierBorder,
                    shape = colors.modifierKeyShape,
                    modifier = Modifier.weight(1.25f),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            ) {
                MiniKeyCap(
                    label = "१२३",
                    background = colors.modifierKeyBg,
                    foreground = colors.modifierKeyFg,
                    borderColor = modifierBorder,
                    shape = colors.modifierKeyShape,
                    fontSizeSp = 6.5f,
                    modifier = Modifier.weight(1.5f),
                )
                MiniKeyCap(
                    label = "नेपाली",
                    background = colors.spaceKeyBg,
                    foreground = colors.spaceKeyFg,
                    borderColor = keyBorder,
                    shape = colors.spaceKeyShape,
                    fontSizeSp = 6.5f,
                    modifier = Modifier.weight(3.8f),
                )
                MiniKeyCap(
                    label = "↵",
                    background = colors.enterBg,
                    foreground = colors.enterFg,
                    borderColor = Color.Transparent,
                    shape = colors.enterKeyShape,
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
    shape: Shape = RoundedCornerShape(cornerRadius),
    lineHeight: TextUnit = TextUnit.Unspecified,
) {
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
            maxLines = 1,
            softWrap = false,
        )
    }
}
