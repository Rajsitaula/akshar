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

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.core.content.FileProvider
import dev.patrickgold.florisboard.ime.utilities.AnimatedGifEncoder
import dev.patrickgold.florisboard.ime.utilities.NepaliStickerPacks
import dev.patrickgold.florisboard.ime.utilities.StickerDeliveryFormat
import dev.patrickgold.florisboard.ime.utilities.StickerWebp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Everything Emoji Studio does with the device: it reads the parts pack from the app's assets,
 * draws blends and keeps a bounded number of them.
 *
 * Nothing here opens a network connection and nothing is fetched: the pack is part of the app, a
 * blend is computed from it when it is asked for, on a background thread. Three bounded stores are
 * used: the outlines of at most [MAX_SHARDS_IN_MEMORY] pack files, small preview pictures by size
 * in bytes, and the picture files of blends that were sent (see [StudioCachePolicy]).
 *
 * Nothing here throws at the panel. What cannot be read or drawn (a pack file that does not parse, a
 * picture there is no memory for, a folder that cannot be written) comes back as "nothing": an empty
 * list, or `null` for one emoji, one blend or one picture, and the panel shows a plain sentence or an
 * empty place.
 */
object EmojiStudioRepository {
    /** Folder of the parts pack in the assets. */
    const val ASSET_DIR = "ime/emojistudio"

    /** Side of a sent blend in pixels: the size WhatsApp asks of a sticker, used for every app. */
    const val STICKER_SIZE_PX = StickerWebp.SIDE

    /** Parsed pack files kept in memory. One file holds 64 emoji. */
    const val MAX_SHARDS_IN_MEMORY = 4

    /** Memory for the pictures of the emoji in the two pickers. */
    const val TILE_CACHE_BYTES = 5 * 1024 * 1024

    /** Memory for the preview pictures of blends. */
    const val PREVIEW_CACHE_BYTES = 4 * 1024 * 1024

    private const val TEMP_FILE_SUFFIX = ".tmp"
    private const val STALE_TEMP_FILE_AGE_MS = 10 * 60 * 1000L
    private val WEBP_QUALITIES = intArrayOf(92, 84, 76, 68, 58, 48)

    @Volatile
    private var pack: StudioPack? = null

    private val tiles = BitmapCache(TILE_CACHE_BYTES)
    private val previews = BitmapCache(PREVIEW_CACHE_BYTES)

    private class BitmapCache(bytes: Int) : LruCache<String, Bitmap>(bytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun pack(context: Context): StudioPack {
        pack?.let { return it }
        return synchronized(this) {
            pack ?: run {
                val assets = context.applicationContext.assets
                val source = StudioPackSource { name ->
                    runCatching {
                        assets.open("$ASSET_DIR/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
                    }.getOrNull()
                }
                StudioPack(source, maxShards = MAX_SHARDS_IN_MEMORY).also { pack = it }
            }
        }
    }

    /**
     * [block], with every failure turned into [fallback]. When the device has no memory left for a
     * picture, the pictures held here are let go as well, so that the next one has room.
     */
    private inline fun <T> softly(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        fallback
    } catch (_: OutOfMemoryError) {
        tiles.evictAll()
        previews.evictAll()
        fallback
    }

    /** The list of the emoji that can be blended. Empty when the pack cannot be read. */
    suspend fun index(context: Context): StudioIndex = withContext(Dispatchers.IO) {
        softly(StudioIndex.EMPTY) { pack(context).index }
    }

    /** The outlines of [entry], or `null` when the pack cannot be read. */
    suspend fun emoji(context: Context, entry: StudioEntry): StudioEmoji? = withContext(Dispatchers.IO) {
        softly(null) { pack(context).emoji(entry) }
    }

    /** Every blend of [first] and [second], best first. Empty when the two do not blend. */
    suspend fun mixes(first: StudioEmoji, second: StudioEmoji, limit: Int): List<StudioMix> {
        return withContext(Dispatchers.Default) {
            softly(emptyList()) { StudioComposer.suggest(first, second, limit) }
        }
    }

    /** The blend [spec] names, made again from the pack (for the recent and favourite blends). */
    suspend fun mix(context: Context, spec: StudioMixSpec): StudioMix? = withContext(Dispatchers.IO) {
        softly(null) {
            val pack = pack(context)
            val base = pack.emoji(spec.baseId)
            val donor = pack.emoji(spec.donorId)
            if (base == null || donor == null) {
                null
            } else {
                StudioComposer.compose(spec, base, donor)?.let { StudioMix(spec, it) }
            }
        }
    }

    /** The picture of one emoji of the pack for a picker, [sizePx] pixels a side, or `null`. */
    suspend fun tile(context: Context, entry: StudioEntry, sizePx: Int): Bitmap? {
        val key = entry.id + "@" + sizePx
        tiles.get(key)?.let { return it }
        return withContext(Dispatchers.Default) {
            softly(null) {
                val composition = pack(context).emoji(entry)?.let { StudioComposition.of(it) }
                if (composition == null || !composition.isDrawable) {
                    null
                } else {
                    StudioAndroidSurface.render(composition, sizePx).also { tiles.put(key, it) }
                }
            }
        }
    }

    /**
     * The preview picture of [mix], [sizePx] pixels a side: pair, order, style and size name it.
     * `null` when it cannot be drawn.
     */
    suspend fun preview(mix: StudioMix, sizePx: Int): Bitmap? {
        val key = mix.spec.key + "@" + sizePx
        previews.get(key)?.let { return it }
        return withContext(Dispatchers.Default) {
            softly(null) { StudioAndroidSurface.render(mix.composition, sizePx).also { previews.put(key, it) } }
        }
    }

    /**
     * Draws [mix] as a file in [format] and returns its content address for the app that receives
     * it, or `null` when the format cannot be made or the file cannot be written. Call this off the
     * main thread; the sticker sender does. The same blend in the same format is drawn and encoded once.
     */
    fun renderForDelivery(context: Context, mix: StudioMix, format: StickerDeliveryFormat): Uri? {
        return softly(null) { deliveryFile(context, mix, format) }
    }

    private fun deliveryFile(context: Context, mix: StudioMix, format: StickerDeliveryFormat): Uri? {
        val variant = if (format.isWhatsAppSticker) "wa" else ""
        // A blend does not move, so there is no animated WhatsApp sticker of it; the still one follows.
        if (format == StickerDeliveryFormat.WHATSAPP_ANIMATED) return null
        val dir = File(File(context.cacheDir, NepaliStickerPacks.STICKER_CACHE_SUBDIR), StudioCachePolicy.SUBDIR)
        if (!dir.exists() && !dir.mkdirs()) return null
        val file = File(dir, StudioCachePolicy.fileName(mix.spec, STICKER_SIZE_PX, format.extension, variant))
        if (file.exists() && file.length() > 0L) {
            file.setLastModified(System.currentTimeMillis())
        } else {
            val bitmap = StudioAndroidSurface.render(mix.composition, STICKER_SIZE_PX)
            val bytes = try {
                encode(bitmap, format)
            } finally {
                bitmap.recycle()
            } ?: return null
            if (!writeAtomically(dir, file, bytes)) return null
            // Tidying the folder is not what the tap asked for: a failure there must not cost the sticker.
            runCatching { prune(dir) }
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.provider.file", file)
    }

    private fun encode(bitmap: Bitmap, format: StickerDeliveryFormat): ByteArray? = when (format) {
        StickerDeliveryFormat.STATIC_PNG -> {
            val out = ByteArrayOutputStream(48 * 1024)
            if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) out.toByteArray() else null
        }
        StickerDeliveryFormat.WHATSAPP_STATIC -> encodeWhatsAppStill(bitmap)
        StickerDeliveryFormat.ANIMATED_GIF -> {
            // For apps that take nothing but GIF: one still frame.
            val side = bitmap.width
            val pixels = IntArray(side * side)
            bitmap.getPixels(pixels, 0, side, 0, 0, side, side)
            val out = ByteArrayOutputStream(64 * 1024)
            val frame = AnimatedGifEncoder.GifFrame(side, side, pixels, delayCs = 100)
            if (AnimatedGifEncoder.encode(listOf(frame), out, loopCount = 0)) out.toByteArray() else null
        }
        StickerDeliveryFormat.WHATSAPP_ANIMATED -> null
    }

    /** A still WebP within WhatsApp's size limit for stickers, at the best quality that fits. */
    @Suppress("DEPRECATION")
    private fun encodeWhatsAppStill(bitmap: Bitmap): ByteArray? {
        val side = StickerWebp.SIDE
        if (bitmap.width != side || bitmap.height != side) return null
        val webp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
        for (quality in WEBP_QUALITIES) {
            val out = ByteArrayOutputStream(48 * 1024)
            if (!bitmap.compress(webp, quality, out)) continue
            val bytes = out.toByteArray()
            if (bytes.size <= StickerWebp.STILL_BUDGET_BYTES && StickerWebp.canvasSize(bytes) == side to side) {
                return bytes
            }
        }
        return null
    }

    /** Writes through a temporary file, so that [file] is never seen half written. */
    private fun writeAtomically(dir: File, file: File, bytes: ByteArray): Boolean {
        var temp: File? = null
        return try {
            val written = File.createTempFile("studio", TEMP_FILE_SUFFIX, dir).also { temp = it }
            FileOutputStream(written).use { stream ->
                stream.write(bytes)
                stream.flush()
            }
            if (!written.renameTo(file)) written.copyTo(file, overwrite = true)
            true
        } catch (_: java.io.IOException) {
            false
        } catch (_: SecurityException) {
            false
        } finally {
            temp?.let { if (it.exists()) it.delete() }
        }
    }

    private fun prune(dir: File) {
        val now = System.currentTimeMillis()
        val entries = ArrayList<StudioCachePolicy.Entry>()
        for (file in dir.listFiles() ?: return) {
            if (!file.isFile) continue
            // A temporary file is in use while it is young; an old one is left from a process that died.
            if (file.name.endsWith(TEMP_FILE_SUFFIX)) {
                if (now - file.lastModified() > STALE_TEMP_FILE_AGE_MS) runCatching { file.delete() }
                continue
            }
            entries.add(StudioCachePolicy.Entry(file.name, file.length(), file.lastModified()))
        }
        for (name in StudioCachePolicy.toDelete(entries)) runCatching { File(dir, name).delete() }
    }

    /** Lets go of everything held in memory. Called when the system asks the keyboard for memory. */
    fun trimMemory() {
        tiles.evictAll()
        previews.evictAll()
        pack?.trim()
    }
}
