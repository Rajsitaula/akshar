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

package dev.patrickgold.florisboard.ime.nlp.nepali.neural

import android.content.Context
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyGate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.neural.NeuralHypothesis
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * A small text log in a directory of the app's private storage, one JSON object per line.
 *
 * The size is bounded: when the file reaches [maxFileBytes] it replaces the one older file that is
 * kept, so the log never holds more than twice [maxFileBytes]. Nothing is written anywhere else,
 * and in particular nothing goes to the system log.
 */
class TransliterationDiagnosticLog(
    private val directory: File,
    private val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
) {
    private val current = File(directory, CURRENT_NAME)
    private val previous = File(directory, PREVIOUS_NAME)

    /** Appends one record. A record that cannot be written is dropped without an error. */
    @Synchronized
    fun append(record: JsonObject) {
        val line = (record.toString() + "\n").toByteArray(Charsets.UTF_8)
        if (line.size > maxFileBytes) return
        try {
            directory.mkdirs()
            if (current.length() + line.size > maxFileBytes) {
                previous.delete()
                if (!current.renameTo(previous)) current.delete()
            }
            FileOutputStream(current, true).use { it.write(line) }
        } catch (_: IOException) {
            // Storage is full or locked: diagnostics never disturb typing.
        } catch (_: SecurityException) {
            // The same.
        }
    }

    /** Writes the whole log, oldest record first, and returns the number of bytes written. */
    @Synchronized
    fun exportTo(out: OutputStream): Long {
        var written = 0L
        for (file in listOf(previous, current)) {
            if (!file.isFile) continue
            file.inputStream().use { input -> written += input.copyTo(out) }
        }
        out.flush()
        return written
    }

    /** Deletes every record. */
    @Synchronized
    fun clear() {
        current.delete()
        previous.delete()
    }

    @Synchronized
    fun sizeBytes(): Long = current.length() + previous.length()

    companion object {
        const val DEFAULT_MAX_FILE_BYTES = 256L * 1024L
        const val CURRENT_NAME = "transliteration.jsonl"
        const val PREVIOUS_NAME = "transliteration.1.jsonl"
    }
}

/**
 * Opt-in local record of what Romanized typing did with a word: what the rules offered, what the
 * neural model offered, the row that was shown, and how long the model took.
 *
 * Rules that the code enforces and the tests check:
 *
 * - **Off unless switched on.** The switch is in the developer tools and is off by default.
 * - **Never in a sensitive place.** A word is recorded only when the keyboard may learn in the
 *   field: not in a password field, not in incognito mode, not in a field that asks for no
 *   personalized learning, not in an OTP, PIN, payment, e-mail, address or number field. A typed
 *   token that looks like a number, an address or a code is not recorded in any field.
 * - **Local.** Records go to one bounded file in the app's private storage. There is no upload and
 *   no network code; the only way out is the export the user starts by hand.
 * - **Erasable.** "Clear" deletes the file.
 *
 * Model events (loaded, released, failed) hold no typed text and are recorded whenever the switch
 * is on.
 */
object TransliterationDiagnostics {
    private const val DIRECTORY = "diagnostics"

    @Volatile
    private var log: TransliterationDiagnosticLog? = null

    /** The switch, mirrored here by the keyboard so that the model's worker thread can read it. */
    @Volatile
    var enabled: Boolean = false

    fun log(context: Context): TransliterationDiagnosticLog {
        log?.let { return it }
        return synchronized(this) {
            log ?: TransliterationDiagnosticLog(File((context.applicationContext ?: context).filesDir, DIRECTORY))
                .also { log = it }
        }
    }

    /** The one rule that decides whether typed text may be recorded. */
    fun mayRecord(enabled: Boolean, isPrivateSession: Boolean, typed: String): Boolean =
        enabled && !isPrivateSession && PersonalizationPrivacyGate.isRecordableText(typed)

    /** One word that went through neural transliteration, or was refused by it. */
    fun recordWord(
        context: Context,
        isPrivateSession: Boolean,
        typed: String,
        query: String,
        rules: List<TransliterationCandidate>,
        beam: List<NeuralHypothesis>,
        row: List<TransliterationCandidate>,
        outcome: String,
        waitMillis: Double,
        inferenceMillis: Double,
        servedFromCache: Boolean,
        ranker: String,
    ) {
        if (!mayRecord(enabled, isPrivateSession, typed)) return
        log(context).append(
            wordRecord(typed, query, rules, beam, row, outcome, waitMillis, inferenceMillis, servedFromCache, ranker),
        )
    }

    /** The candidate the user took for a typed word. */
    fun recordCommit(context: Context, isPrivateSession: Boolean, typed: String, chosen: String, auto: Boolean) {
        if (!mayRecord(enabled, isPrivateSession, typed) || !PersonalizationPrivacyGate.isRecordableText(chosen)) {
            return
        }
        log(context).append(
            record("commit") {
                put("typed", typed)
                put("chosen", chosen)
                put("auto", auto)
            },
        )
    }

    /** A load, release or failure of the model. Holds no typed text. */
    fun recordModelEvent(context: Context, event: String, detail: String, millis: Double) {
        if (!enabled) return
        log(context).append(
            record("model") {
                put("event", event)
                put("detail", detail)
                put("ms", round(millis))
            },
        )
    }

    internal fun wordRecord(
        typed: String,
        query: String,
        rules: List<TransliterationCandidate>,
        beam: List<NeuralHypothesis>,
        row: List<TransliterationCandidate>,
        outcome: String,
        waitMillis: Double,
        inferenceMillis: Double,
        servedFromCache: Boolean,
        ranker: String,
    ): JsonObject = record("word") {
        put("typed", typed)
        put("query", query)
        put("outcome", outcome)
        // Which ranker produced the shown row: see NeuralPrimaryRows.
        put("ranker", ranker)
        put("cached", servedFromCache)
        put("waitMs", round(waitMillis))
        put("inferMs", round(inferenceMillis))
        // A row the ranker remembered comes without the rule row it once replaced: no comparison then.
        if (rules.isNotEmpty()) put("topChanged", rules.firstOrNull()?.text != row.firstOrNull()?.text)
        put("rules", candidates(rules))
        put(
            "beam",
            buildJsonArray {
                for (h in beam) {
                    add(
                        buildJsonObject {
                            put("w", h.text)
                            put("lp", round(h.logProbability))
                        },
                    )
                }
            },
        )
        put("row", candidates(row))
    }

    private fun candidates(list: List<TransliterationCandidate>) = buildJsonArray {
        for (c in list) {
            add(
                buildJsonObject {
                    put("w", c.text)
                    put("c", round(c.confidence))
                    if (c.isAutoCommit) put("auto", true)
                    if (c.isVerbatim) put("verbatim", true)
                },
            )
        }
    }

    private fun record(kind: String, fill: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
        put("t", System.currentTimeMillis())
        put("e", kind)
        put("model", TransliterationModelPack.PACK_ID)
        fill()
    }

    private fun round(value: Double): Double = Math.round(value * 1000.0) / 1000.0
}
