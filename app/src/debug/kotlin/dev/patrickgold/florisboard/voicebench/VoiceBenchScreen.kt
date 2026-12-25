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

package dev.patrickgold.florisboard.voicebench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

// Every string on this screen is plain English in code on purpose: the utility is for developers
// and testers, lives only in debug builds, and must not add entries to the app's translations.

private const val TICK_MS = 100L

/** Nepali text is shown large, with room for the marks above and below the line. */
private val NepaliText = TextStyle(fontSize = 22.sp, lineHeight = 36.sp)
private val NepaliSmall = TextStyle(fontSize = 18.sp, lineHeight = 30.sp)

/**
 * Colours of the word comparison. Each kind of difference also has a mark that does not depend on
 * colour (underline, strike-through, a plus sign), and the three hues stay apart for the common
 * forms of colour blindness.
 */
private class DiffPalette(val wrong: Color, val missing: Color, val inserted: Color)

@Composable
private fun diffPalette(): DiffPalette = if (isSystemInDarkTheme()) {
    DiffPalette(wrong = Color(0xFFFFB74D), missing = Color(0xFF82B1FF), inserted = Color(0xFFF48FB1))
} else {
    DiffPalette(wrong = Color(0xFFA84300), missing = Color(0xFF0D47A1), inserted = Color(0xFF8E0038))
}

@Composable
internal fun VoiceBenchTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}

/** The whole screen of an edition that has no on-device voice typing. */
@Composable
internal fun VoiceBenchUnavailableScreen(edition: String) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Title("Akshar Voice Bench")
            Text(
                "This build is the \"$edition\" edition, which ships without on-device voice typing: it has no " +
                    "voice model, no speech runtime and no microphone permission. There is nothing to measure here.",
            )
            Text("Install a debug build of the Offline Complete Edition (voiceDebug) or the Full Edition (fullDebug).")
        }
    }
}

@Composable
internal fun VoiceBenchScreen(
    host: VoiceBenchHost,
    onRecord: () -> Unit,
    onExportResults: () -> Unit,
    onExportRecordings: () -> Unit,
    onPickWav: () -> Unit,
    onClose: () -> Unit,
) {
    val running = host.isRunning
    LaunchedEffect(host) { host.engineState.collect { host.onEngineState(it) } }
    LaunchedEffect(host, running) {
        while (running) {
            host.tick()
            delay(TICK_MS)
        }
    }
    var confirmExport by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var strictView by remember { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(host, onClose)
            host.message?.let { text -> Notice(text) { host.message = null } }
            host.busy?.let { Text("$it ...", fontWeight = FontWeight.Bold) }
            if (host.collection) CollectionSetup(host) else SentencePicker(host)
            PromptCard(host)
            Setup(host, onDelete = { confirmDelete = true })
            RecordPanel(host, onRecord)
            if (host.collection) {
                CollectionResult(host)
            } else {
                ResultSection(host, strictView, onStrictView = { strictView = it })
                RepeatSection(host)
            }
            ExportSection(host, onExportResults, onExportRecordings = { confirmExport = true }, onPickWav)
            NotMeasuredSection()
        }
    }

    if (confirmExport) {
        AlertDialog(
            onDismissRequest = { confirmExport = false },
            title = { Text("Export voice recordings?") },
            text = {
                Text(
                    "${host.storedTakes} recording(s) of a person's voice will be copied to the folder you pick " +
                        "next. Do this only with the speaker's consent, and pick a folder on this phone or on a " +
                        "computer connected by cable, never a cloud folder.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmExport = false
                    onExportRecordings()
                }) { Text("Choose folder and export") }
            },
            dismissButton = { TextButton(onClick = { confirmExport = false }) { Text("Do not export") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete the kept recordings?") },
            text = {
                Text(
                    "All ${host.storedTakes} kept recording(s) will be deleted from this phone. Recordings you " +
                        "already exported are not touched. This cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    host.deleteStoredTakes()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep them") } },
        )
    }
}

// Building blocks ---------------------------------------------------------------------------------

@Composable
private fun Title(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
}

@Composable
private fun SectionTitle(text: String) {
    HorizontalDivider()
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Fact(label: String, value: String) {
    // One merged line for a screen reader: "Stop tap to final text, 180 ms".
    Row(modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun Notice(text: String, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSecondaryContainer)
            TextButton(onClick = onDismiss) { Text("OK") }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** A button that opens a list to choose from. [options] pairs each value with the text shown for it. */
@Composable
private fun <T> Picker(
    label: String,
    value: T,
    options: List<Pair<T, String>>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onPick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val shown = options.firstOrNull { it.first == value }?.second ?: "choose"
    Box(modifier = modifier) {
        OutlinedButton(
            onClick = { open = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$label: $shown. Tap to change." },
        ) {
            Text("$label: $shown")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((option, text) in options) {
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        open = false
                        onPick(option)
                    },
                )
            }
        }
    }
}

// Sections ----------------------------------------------------------------------------------------

@Composable
private fun Header(host: VoiceBenchHost, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Title("Akshar Voice Bench")
            Hint("Developer utility, debug builds only. Session ${host.session.code}.")
        }
        TextButton(onClick = onClose) { Text("Close") }
    }
    Hint(
        "Runs the keyboard's own voice pipeline on a known sentence. Results stay in memory and are forgotten " +
            "when you close this screen. No audio is stored unless you switch on Keep audio. Nothing is sent anywhere.",
    )
    SwitchRow(
        label = "Collection mode (record prompts for the benchmark; recogniser output hidden)",
        checked = host.collection,
        enabled = !host.isRunning,
        onChange = host::changeCollection,
    )
}

@Composable
private fun SentencePicker(host: VoiceBenchHost) {
    SectionTitle("1. Sentence")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceButton("Prompt list", selected = !host.freeTextMode, Modifier.weight(1f)) { host.freeTextMode = false }
        ChoiceButton("Free text", selected = host.freeTextMode, Modifier.weight(1f)) { host.freeTextMode = true }
    }
    if (host.freeTextMode) {
        OutlinedTextField(
            value = host.freeText,
            onValueChange = { host.freeText = it },
            modifier = Modifier.fillMaxWidth(),
            enabled = !host.isRunning,
            label = { Text("Sentence to read (type or paste)") },
            textStyle = NepaliSmall,
            minLines = 2,
        )
        return
    }
    val splits = listOf<Pair<String?, String>>(null to "all") + VoiceBenchPrompts.SPLITS.map { it to it }
    val categories = listOf<Pair<String?, String>>(null to "all") +
        VoiceBenchPrompts.categories(host.prompts).map { it to it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Picker("Split", host.split, splits, Modifier.weight(1f), !host.isRunning, host::chooseSplit)
        Picker("Category", host.category, categories, Modifier.weight(1f), !host.isRunning, host::chooseCategory)
    }
    StepButtons(host, showRandom = true)
}

@Composable
private fun ChoiceButton(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val description = if (selected) "$text, selected" else text
    if (selected) {
        Button(onClick = onClick, modifier = modifier.semantics { contentDescription = description }) { Text(text) }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier.semantics { contentDescription = description }) {
            Text(text)
        }
    }
}

@Composable
private fun StepButtons(host: VoiceBenchHost, showRandom: Boolean) {
    val enabled = !host.isRunning && host.list.isNotEmpty()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { host.step(-1) },
            enabled = enabled && host.index > 0,
            modifier = Modifier.weight(1f),
        ) {
            Text("Previous")
        }
        if (showRandom) {
            OutlinedButton(onClick = host::random, enabled = enabled, modifier = Modifier.weight(1f)) { Text("Random") }
        }
        OutlinedButton(
            onClick = { host.step(1) },
            enabled = enabled && host.index < host.list.size - 1,
            modifier = Modifier.weight(1f),
        ) {
            Text("Next")
        }
    }
}

@Composable
private fun PromptCard(host: VoiceBenchHost) {
    val prompt = host.currentPrompt
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (prompt == null) {
                val empty = when {
                    host.collection -> "No reading list loaded yet."
                    host.freeTextMode -> "Type or paste the sentence above."
                    host.prompts.isEmpty() -> "Loading the prompt list ..."
                    else -> "No prompt matches this split and category."
                }
                Text(empty)
            } else {
                val place = if (prompt.fromManifest) "${host.index + 1} of ${host.list.size}" else "free text"
                Hint("${prompt.id}  |  ${prompt.split} / ${prompt.category}  |  $place")
                Text(
                    prompt.text,
                    style = NepaliText,
                    modifier = Modifier.semantics { contentDescription = "Sentence to read: ${prompt.text}" },
                )
                if (prompt.spoken != null) {
                    Hint("One usual way to read it aloud:")
                    Text(prompt.spoken, style = NepaliSmall)
                }
            }
        }
    }
}

@Composable
private fun Setup(host: VoiceBenchHost, onDelete: () -> Unit) {
    SectionTitle(if (host.collection) "Speaker and conditions" else "2. Speaker and conditions (optional)")
    val idle = !host.isRunning
    OutlinedTextField(
        value = host.speaker,
        onValueChange = host::changeSpeaker,
        modifier = Modifier.fillMaxWidth(),
        enabled = idle,
        singleLine = true,
        label = {
            Text(if (host.collection) "Speaker id from the id slip (spk-0007)" else "Speaker code, never a name (S07)")
        },
    )
    val conditions = (if (host.collection) emptyList() else listOf<Pair<BenchCondition?, String>>(null to "not set")) +
        BenchCondition.entries.map { it to "${it.id}: ${it.label}" }
    Picker("Condition", host.condition, conditions, Modifier.fillMaxWidth(), idle) { host.condition = it }
    val classes = listOf<Pair<BenchDeviceClass?, String>>(null to "not set") +
        BenchDeviceClass.entries.map { it to "${it.id}: ${it.label}" }
    Picker("Device class", host.deviceClass, classes, Modifier.fillMaxWidth(), idle) { host.deviceClass = it }
    Hint("This phone is exported as: ${host.device.machine}. No serial number, Android ID or account is read.")

    SwitchRow(
        label = if (host.collection) "Keep audio (always on in collection mode)" else "Keep audio (off by default)",
        checked = host.keepAudio,
        enabled = idle && !host.collection,
        onChange = host::changeKeepAudio,
    )
    Hint(
        if (host.keepAudio) {
            "ON: every take is saved as a WAV file in this app's private storage, so that it can be replayed " +
                "and exported. It stays on this phone until you delete it below, also after you close this screen."
        } else {
            "OFF: no audio is stored anywhere. Switch it on to replay an attempt or to export recordings."
        },
    )
    if (host.storedTakes > 0) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Kept on this phone: ${host.storedTakes} recording(s), ${VoiceBenchFormat.bytes(host.storedBytes)}",
                modifier = Modifier.weight(1f),
                fontWeight = FontWeight.Bold,
            )
            TextButton(onClick = onDelete, enabled = idle && host.busy == null) { Text("Delete all") }
        }
    }
}

@Composable
private fun CollectionSetup(host: VoiceBenchHost) {
    SectionTitle("Collection mode")
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Text(
            "AUDIO IS BEING SAVED on this phone in this mode. What the recogniser hears is not shown and not " +
                "stored. Follow benchmarks/voice/recording/PROTOCOL.md and record only with a signed consent sheet.",
            modifier = Modifier.padding(12.dp),
            color = MaterialTheme.colorScheme.onErrorContainer,
            fontWeight = FontWeight.Bold,
        )
    }
    val idle = !host.isRunning
    val splits = VoiceBenchPrompts.SPLITS.map { it to it }
    Picker("Speaker's split", host.collectionSplit, splits, Modifier.fillMaxWidth(), idle) {
        host.collectionSplit = it
        host.collectionBlock = 1
    }
    val blocks = (1..VoiceBenchPrompts.sheetCount(host.collectionSplit)).map { it to "sheet $it plus core prompts" } +
        listOf(0 to "core prompts only")
    Picker("Reading list", host.collectionBlock, blocks, Modifier.fillMaxWidth(), idle) { host.collectionBlock = it }
    SwitchRow("Consent sheet: agreed to benchmark use", host.consentBenchmark, idle) { host.consentBenchmark = it }
    SwitchRow("Consent sheet: agreed to public release", host.consentPublic, idle) { host.consentPublic = it }
    Hint("Consent text version ${VoiceBenchHost.CONSENT_VERSION}. Enter exactly what the speaker ticked on paper.")
    Button(onClick = host::loadCollectionList, enabled = idle, modifier = Modifier.fillMaxWidth()) {
        Text("Load the reading list for this speaker")
    }
    StepButtons(host, showRandom = false)
}

@Composable
private fun RecordPanel(host: VoiceBenchHost, onRecord: () -> Unit) {
    SectionTitle(if (host.collection) "Record" else "3. Record")
    val level by host.level.collectAsState()
    val running = host.isRunning
    if (running) {
        Button(
            onClick = host::stop,
            enabled = host.phase != AttemptPhase.FINISHING,
            modifier = Modifier.fillMaxWidth().height(64.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
        ) {
            Text("Stop", style = MaterialTheme.typography.titleLarge)
        }
    } else {
        Button(
            onClick = onRecord,
            enabled = host.busy == null,
            modifier = Modifier.fillMaxWidth().height(64.dp),
        ) {
            Text("Record", style = MaterialTheme.typography.titleLarge)
        }
    }
    val percent = (level * 100).toInt().coerceIn(0, 100)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(14.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics {
                contentDescription = "Microphone level"
                progressBarRangeInfo = ProgressBarRangeInfo(level.coerceIn(0f, 1f), 0f..1f)
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(level.coerceIn(0f, 1f))
                .background(MaterialTheme.colorScheme.primary),
        )
    }
    val status = when (host.phase) {
        AttemptPhase.STARTING -> "Starting: opening the audio source"
        AttemptPhase.LISTENING -> "Listening"
        AttemptPhase.FINISHING -> "Finishing: recognising the last words"
        AttemptPhase.DONE -> "Done"
        AttemptPhase.CANCELLED -> "Cancelled: nothing of that attempt was kept"
        AttemptPhase.FAILED -> "Failed"
        null -> "Idle: the microphone is off"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text("$status  |  ${VoiceBenchFormat.clock(host.elapsedMs)}", fontFamily = FontFamily.Monospace)
            Hint("Level $percent%")
        }
        TextButton(onClick = host::cancel, enabled = running) { Text("Cancel") }
    }
    if (running && !host.collection && host.preview.isNotEmpty()) {
        Hint("Preview (not final):")
        Text(host.preview, style = NepaliSmall)
    }
    if (running && host.collection) Hint("Recording. The recogniser's output is hidden in collection mode.")
}

@Composable
private fun CollectionResult(host: VoiceBenchHost) {
    SectionTitle("Takes of this prompt")
    val prompt = host.currentPrompt
    val takes = host.attempts.filter { it.collection && it.prompt.id == prompt?.id && it.condition == host.condition }
    if (takes.isEmpty()) {
        Text("No take of this prompt under this condition yet.")
    } else {
        for (take in takes) {
            val audio = take.audio
            val what = when {
                audio != null ->
                    "take ${take.take}, ${VoiceBenchFormat.seconds(take.timing.audioSec)}, saved as ${audio.fileName}"
                take.status == AttemptStatus.CANCELLED -> "cancelled, nothing saved"
                else -> "nothing saved (${take.endReason.lowercase(Locale.ROOT)})"
            }
            Text("#${take.seq}: $what")
        }
        Hint(
            "Record again only if the speaker asks at once or there was an interruption. Every take is kept; " +
                "the last one counts.",
        )
    }
    val saved = host.attempts.filter { it.collection && it.audio != null }.map { it.prompt.id }.toSet()
    val done = host.list.count { it.id in saved }
    if (host.list.isNotEmpty()) Text("Prompts of this list with a saved take: $done of ${host.list.size}")
}

@Composable
private fun ResultSection(host: VoiceBenchHost, strictView: Boolean, onStrictView: (Boolean) -> Unit) {
    SectionTitle("4. Result")
    val attempt = host.attempts.firstOrNull { it.seq == host.selectedSeq }
    if (attempt == null) {
        Text("No attempt yet. Read the sentence above after tapping Record.")
        return
    }
    val source = when {
        attempt.source == AttemptSource.LIVE -> "live reading"
        attempt.replayOf != null -> "replay of attempt #${attempt.replayOf}"
        else -> "replay of a picked file"
    }
    Text(
        "Attempt #${attempt.seq} (${attempt.prompt.id}), $source, ${attempt.status.name.lowercase(Locale.ROOT)}, " +
            "ended by ${attempt.endReason.lowercase(Locale.ROOT)}",
        fontWeight = FontWeight.Bold,
    )
    attempt.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (attempt.audio != null) {
            OutlinedButton(
                onClick = { host.replayKept(attempt.seq) },
                enabled = !host.isRunning && host.busy == null,
                modifier = Modifier.weight(1f),
            ) {
                Text("Replay kept audio")
            }
        }
        if (attempt.status == AttemptStatus.OK || attempt.status == AttemptStatus.VOID) {
            val void = attempt.status == AttemptStatus.VOID
            OutlinedButton(onClick = { host.setVoid(attempt.seq, !void) }, modifier = Modifier.weight(1f)) {
                Text(if (void) "Count it again" else "Mark void (misread)")
            }
        }
    }
    val scores = attempt.scores
    if (scores == null) {
        Text("This attempt has no text to score.")
        return
    }
    if (attempt.status == AttemptStatus.VOID) Hint("Void: shown here, left out of the statistics and of the export.")

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceButton("Normalised", selected = !strictView, Modifier.weight(1f)) { onStrictView(false) }
        ChoiceButton("Strict", selected = strictView, Modifier.weight(1f)) { onStrictView(true) }
    }
    Hint(
        if (strictView) {
            "Strict: text as written, only Unicode form and spacing unified. Punctuation counts."
        } else {
            "Normalised: punctuation and the scorer's listed spelling variants are not counted."
        },
    )
    val live = if (strictView) scores.liveStrict else scores.liveNormalized
    val raw = if (strictView) scores.rawStrict else scores.rawNormalized
    val palette = diffPalette()

    Hint("Expected")
    Text(expectedLine(VoiceBenchMetrics.diff(live), palette), style = NepaliText)
    Hint("Committed by the keyboard (live)")
    Text(actualLine(VoiceBenchMetrics.diff(live), palette), style = NepaliText)
    Legend(palette)
    Text(VoiceBenchFormat.errors("WER", live.words, "words"), fontFamily = FontFamily.Monospace)
    Text(VoiceBenchFormat.errors("CER", live.chars, "characters"), fontFamily = FontFamily.Monospace)
    Hint("Exactly as committed, between the marks: \u00BB${attempt.liveText.orEmpty()}\u00AB")

    SectionTitle("5. Recogniser text before and after the text stage")
    Hint("Raw: the recogniser's segments before grammar and punctuation")
    Text(actualLine(VoiceBenchMetrics.diff(raw), palette), style = NepaliSmall)
    Text(VoiceBenchFormat.errors("Raw WER", raw.words, "words"), fontFamily = FontFamily.Monospace)
    Text(VoiceBenchFormat.errors("Raw CER", raw.chars, "characters"), fontFamily = FontFamily.Monospace)
    val stage = scores.stage
    val fixed = stage.count(StageEffect.FIXED)
    val broken = stage.count(StageEffect.BROKEN)
    val verdict = when {
        stage.errorChange < 0 -> "it helped"
        stage.errorChange > 0 -> "it hurt"
        else -> "no net change"
    }
    Text(
        "Text stage (normalised view): fixed $fixed word(s), broke $broken; word errors " +
            "${scores.rawNormalized.words.errors} before, ${scores.liveNormalized.words.errors} after: $verdict.",
    )
    for (effect in stage.effects) {
        val label = when (effect.effect) {
            StageEffect.FIXED -> "FIXED"
            StageEffect.BROKEN -> "BROKE"
            StageEffect.CHANGED_STILL_WRONG -> "CHANGED, STILL WRONG"
            else -> continue
        }
        Text("$label: ${effect.before} -> ${effect.after} (expected ${effect.refWord})", style = NepaliSmall)
    }

    SectionTitle("6. Timing and memory of this attempt")
    TimingFacts(attempt.timing)
}

@Composable
private fun Legend(palette: DiffPalette) {
    val legend = buildAnnotatedString {
        append("Marks: ")
        withStyle(wrongStyle(palette)) { append("wrong word") }
        append(" (underlined), ")
        withStyle(missingStyle(palette)) { append("missing") }
        append(" (struck through; shown as (-) in the result), ")
        withStyle(SpanStyle(color = palette.inserted, fontWeight = FontWeight.Bold)) { append("+added") }
        append(" (plus sign).")
    }
    Text(legend, style = MaterialTheme.typography.bodySmall)
}

private fun wrongStyle(palette: DiffPalette) =
    SpanStyle(color = palette.wrong, textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Bold)

private fun missingStyle(palette: DiffPalette) =
    SpanStyle(color = palette.missing, textDecoration = TextDecoration.LineThrough)

/** The reference words, with the ones that went wrong marked. */
private fun expectedLine(tokens: List<DiffToken>, palette: DiffPalette): AnnotatedString = buildAnnotatedString {
    for (token in tokens) {
        val word = token.reference ?: continue
        when (token.kind) {
            DiffKind.WRONG -> withStyle(wrongStyle(palette)) { append(word) }
            DiffKind.MISSING -> withStyle(missingStyle(palette)) { append(word) }
            else -> append(word)
        }
        append(' ')
    }
    if (length == 0) append("(empty reference)")
}

/** The hypothesis words, with a place holder where a reference word is missing. */
private fun actualLine(tokens: List<DiffToken>, palette: DiffPalette): AnnotatedString = buildAnnotatedString {
    for (token in tokens) {
        when (token.kind) {
            DiffKind.MATCH -> append(token.hypothesis.orEmpty())
            DiffKind.WRONG -> withStyle(wrongStyle(palette)) { append(token.hypothesis.orEmpty()) }
            DiffKind.MISSING -> withStyle(SpanStyle(color = palette.missing)) { append("(-)") }
            DiffKind.INSERTED -> withStyle(SpanStyle(color = palette.inserted, fontWeight = FontWeight.Bold)) {
                append("+")
                append(token.hypothesis.orEmpty())
            }
        }
        append(' ')
    }
    if (tokens.none { it.hypothesis != null }) append(" (nothing recognised)")
}

@Composable
private fun TimingFacts(timing: AttemptTiming) {
    Fact("Record tap to audio source open", VoiceBenchFormat.ms(timing.sourceOpenMs))
    Fact("Record tap to first audio (50 ms chunk)", VoiceBenchFormat.ms(timing.firstAudioMs))
    Fact("Record tap to first preview", VoiceBenchFormat.ms(timing.firstPreviewMs))
    Fact("Record tap to first finished segment", VoiceBenchFormat.ms(timing.firstSegmentMs))
    Fact("Stop tap to final text", VoiceBenchFormat.ms(timing.stopToFinalMs))
    Fact("Finishing state to final text", VoiceBenchFormat.ms(timing.finalizeMs))
    Fact("Audio length", VoiceBenchFormat.seconds(timing.audioSec))
    Fact("Model", if (timing.modelCold) "cold, opened in ${VoiceBenchFormat.ms(timing.modelOpenMs)}" else "warm")
    Fact("Acoustic model time (${timing.inferCalls} calls)", VoiceBenchFormat.ms(timing.inferMs))
    Fact("Acoustic model time / audio time", VoiceBenchFormat.factor(timing.modelRealTimeFactor))
    Fact("Text stage", String.format(Locale.ROOT, "%.2f ms", timing.textStageMs))
    Fact("Peak Java heap (sampled)", VoiceBenchFormat.megabytes(timing.javaHeapPeakMb))
    Fact("Peak native heap (sampled)", VoiceBenchFormat.megabytes(timing.nativeHeapPeakMb))
    Fact("Features, decoding, whole-pipeline RTF", VoiceBenchFormat.NOT_MEASURED)
    if (timing.stopToFinalMs == null) Hint("Stop to final is measured only when the attempt ended by a tap on Stop.")
    if (timing.firstPreviewMs == null) Hint("No preview was observed in this attempt.")
    if (timing.inferMs == null) {
        Hint("The model in memory was loaded outside this screen, so its time was not seen. Unload it and try again.")
    }
    Hint("Clock: SystemClock.elapsedRealtimeNanos. Previews are seen within about one screen frame of happening.")
}

@Composable
private fun RepeatSection(host: VoiceBenchHost) {
    SectionTitle("7. Repeated attempts on this sentence")
    val prompt = host.currentPrompt
    if (prompt == null) {
        Text("No sentence chosen.")
        return
    }
    val rows = host.attempts.filter { it.prompt.id == prompt.id && it.condition == host.condition }
    if (rows.isEmpty()) {
        Text("No attempt on this sentence under this condition yet.")
        return
    }
    for (row in rows) {
        val kind = if (row.source == AttemptSource.LIVE) "live ${row.attempt}" else "replay"
        val wer = row.scores?.liveNormalized?.words?.rate
        val result = when {
            row.status != AttemptStatus.OK -> row.status.name.lowercase(Locale.ROOT)
            else ->
                "WER ${VoiceBenchFormat.percent(wer)}, stop to final ${VoiceBenchFormat.ms(row.timing.stopToFinalMs)}"
        }
        val mark = if (row.seq == host.selectedSeq) "> " else "  "
        Text(
            "$mark#${row.seq} $kind: $result",
            fontFamily = FontFamily.Monospace,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .clickable(onClickLabel = "Show this attempt", role = Role.Button) { host.selectedSeq = row.seq },
        )
    }
    // Reading the session here ties this block to host.attempts, which changes with every attempt.
    for (source in AttemptSource.entries) {
        val summary = host.session.repeatSummary(prompt.id, host.condition, source) ?: continue
        val name = if (source == AttemptSource.LIVE) "Live readings" else "Replays of kept audio"
        Text("$name: ${summary.attempts} scored", fontWeight = FontWeight.Bold)
        Fact("WER normalised", VoiceBenchFormat.rateSpread(summary.liveWerNormalized))
        Fact("WER strict", VoiceBenchFormat.rateSpread(summary.liveWerStrict))
        Fact("CER normalised", VoiceBenchFormat.rateSpread(summary.liveCerNormalized))
        Fact("Raw WER normalised", VoiceBenchFormat.rateSpread(summary.rawWerNormalized))
        Fact("Stop to final", VoiceBenchFormat.msSpread(summary.stopToFinalMs))
        Fact("Record to first audio", VoiceBenchFormat.msSpread(summary.firstAudioMs))
        Text("Committed text: ${VoiceBenchFormat.consistency(summary.liveTextStrict)}")
        Text("Ignoring punctuation: ${VoiceBenchFormat.consistency(summary.liveTextNormalized)}")
        Text("Raw recogniser text: ${VoiceBenchFormat.consistency(summary.rawTextStrict)}")
    }
    Hint("sd is the sample standard deviation. A replay is the same audio again, never another reading.")
}

@Composable
private fun ExportSection(
    host: VoiceBenchHost,
    onExportResults: () -> Unit,
    onExportRecordings: () -> Unit,
    onPickWav: () -> Unit,
) {
    SectionTitle("Export and tools")
    val idle = !host.isRunning && host.busy == null
    Hint(
        "The numbers on this screen come from a Kotlin port of the scorer's normalisation, version " +
            "${VoiceBenchNormalizer.VERSION}. The numbers of record are the exported file scored by " +
            "benchmarks/voice/tools/voice_score.py.",
    )
    Button(onClick = onExportResults, enabled = idle && host.hasResults, modifier = Modifier.fillMaxWidth()) {
        Text("Export results (JSONL, run info, CSV)")
    }
    OutlinedButton(
        onClick = onExportRecordings,
        enabled = idle && host.storedTakes > 0,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Export kept recordings (WAV) ...")
    }
    Hint("Both ask you for a folder in the system file picker. Recordings are exported only after you confirm.")
    if (!host.collection) {
        OutlinedButton(onClick = onPickWav, enabled = idle, modifier = Modifier.fillMaxWidth()) {
            Text("Replay a 16 kHz mono WAV file ...")
        }
    }
    OutlinedButton(onClick = host::unloadModel, enabled = idle, modifier = Modifier.fillMaxWidth()) {
        Text("Unload the model (next attempt is cold)")
    }
    OutlinedButton(
        onClick = host::forgetSession,
        enabled = idle && host.hasResults,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Forget the results of this session")
    }
}

@Composable
private fun NotMeasuredSection() {
    SectionTitle("Not measured by this utility")
    for ((name, reason) in VoiceBenchExport.NEVER_MEASURED) {
        Text("$name: $reason", style = MaterialTheme.typography.bodySmall)
    }
    Hint("These are written as NOT_MEASURED in the export, never as 0.")
}
