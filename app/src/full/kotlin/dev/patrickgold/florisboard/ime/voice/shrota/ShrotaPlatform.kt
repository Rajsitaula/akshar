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


package dev.patrickgold.florisboard.ime.voice.shrota

import ai.onnxruntime.OrtEnvironment
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/** Full Edition: ONNX Runtime inference and microphone capture for on-device voice typing. */
object ShrotaPlatform : ShrotaRuntime {
    override val isSupported: Boolean = true

    override fun openModel(context: Context, threads: Int): ShrotaAcousticModel {
        // The native runtime is packaged for ARM devices only. Anywhere else, or if the library
        // cannot be loaded, report "unsupported" instead of blaming the model files.
        try {
            OrtEnvironment.getEnvironment()
        } catch (e: Throwable) {
            throw UnsupportedOperationException("ONNX Runtime is not available on this device", e)
        }
        return ShrotaOrtModel(mapModelAsset(context), threads)
    }

    /**
     * Maps the model straight out of the APK. The asset is stored uncompressed (`noCompress` in
     * `app/build.gradle.kts`), so this needs no copy on disk. If a repackaged APK compressed it,
     * fall back to reading it into a direct buffer.
     */
    private fun mapModelAsset(context: Context): ByteBuffer {
        val path = ShrotaModelPack.entry(ShrotaModelPack.Role.MODEL).assetPath
        try {
            context.assets.openFd(path).use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use { stream ->
                    return stream.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        descriptor.startOffset,
                        descriptor.declaredLength,
                    )
                }
            }
        } catch (_: IOException) {
            val bytes = context.assets.open(path).use { it.readBytes() }
            val buffer = ByteBuffer.allocateDirect(bytes.size)
            buffer.put(bytes)
            buffer.flip()
            return buffer
        }
    }

    override fun openMicrophone(context: Context): ShrotaAudioSource {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) throw SecurityException("RECORD_AUDIO is not granted")
        return MicrophoneSource()
    }

    /**
     * Plain [AudioRecord] capture. Samples go straight to the recognizer's in-memory buffer. This
     * class never writes audio to a file and holds no wake lock.
     */
    @SuppressLint("MissingPermission")
    private class MicrophoneSource : ShrotaAudioSource {
        private val stopped = AtomicBoolean(false)
        private val released = AtomicBoolean(false)
        private val record: AudioRecord

        init {
            val minBytes = AudioRecord.getMinBufferSize(
                ShrotaFeatures.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            check(minBytes > 0) { "16 kHz mono capture is not supported" }
            // Two seconds of headroom so a slow decode never overruns the driver buffer.
            val bufferBytes = max(minBytes, ShrotaFeatures.SAMPLE_RATE * 2 * 2)
            val created = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                ShrotaFeatures.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
            if (created.state != AudioRecord.STATE_INITIALIZED) {
                created.release()
                error("Microphone is unavailable")
            }
            created.startRecording()
            if (created.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                created.release()
                error("Microphone is in use")
            }
            record = created
        }

        override fun read(buffer: ShortArray): Int {
            if (stopped.get()) return 0
            return record.read(buffer, 0, buffer.size)
        }

        override fun stop() {
            if (stopped.compareAndSet(false, true)) {
                runCatching { record.stop() }
            }
        }

        override fun close() {
            stop()
            if (released.compareAndSet(false, true)) record.release()
        }
    }
}
