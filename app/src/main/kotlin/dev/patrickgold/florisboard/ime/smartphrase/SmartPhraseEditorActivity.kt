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

package dev.patrickgold.florisboard.ime.smartphrase

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.AppTheme
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.app.apptheme.FlorisAppTheme
import dev.patrickgold.florisboard.lib.FlorisLocale
import dev.patrickgold.florisboard.smartPhraseStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.florisboard.lib.compose.ProvideLocalizedResources
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.kotlin.collectIn

/**
 * Translucent bottom-sheet activity for adding or editing a Smart Phrase. Uses `EditText` views so
 * every field can set `IME_FLAG_NO_PERSONALIZED_LEARNING` and the Roman shortcut field can use
 * `TYPE_TEXT_VARIATION_VISIBLE_PASSWORD` to stay literal Latin on every keyboard layout.
 */
class SmartPhraseEditorActivity : ComponentActivity() {
    private val prefs by FlorisPreferenceStore
    private val store by lazy { smartPhraseStore().value }

    private var sessionId: Long? = null
    private var appTheme by mutableStateOf(AppTheme.AUTO)
    private var resourcesContext by mutableStateOf<Context>(this)
    private var request by mutableStateOf<SmartPhraseEditRequest>(SmartPhraseEditRequest.New())
    private var draft by mutableStateOf(SmartPhraseDraft(text = ""))
    private var formError by mutableStateOf<SmartPhraseError?>(null)
    private var isSaving by mutableStateOf(false)
    private var focusGeneration by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val savedId = savedInstanceState
            ?.takeIf { it.containsKey(STATE_SESSION_ID) }
            ?.getLong(STATE_SESSION_ID)

        val attached = SmartPhraseEditor.sessions.attach(savedId) { id ->
            store.index.value.byId(id)
        }
        if (!applyAttachResult(attached)) return
        lifecycleScope.launch { store.load() }

        prefs.other.settingsTheme.asFlow().collectIn(lifecycleScope) {
            appTheme = it
        }
        prefs.other.settingsLanguage.asFlow().collectIn(lifecycleScope) { lang ->
            val config = Configuration(resources.configuration)
            val locale = if (lang == "auto") FlorisLocale.default() else FlorisLocale.fromTag(lang)
            config.setLocale(locale.base)
            resourcesContext = createConfigurationContext(config)
        }

        setContent {
            ProvideLocalizedResources(
                resourcesContext = resourcesContext,
                appName = R.string.app_name,
            ) {
                FlorisAppTheme(theme = appTheme) {
                    SmartPhraseEditorSheet(
                        isEditing = request is SmartPhraseEditRequest.Edit,
                        draft = draft,
                        error = formError,
                        isSaving = isSaving,
                        focusGeneration = focusGeneration,
                        onTextChange = { updateField(SmartPhraseField.TEXT, it) },
                        onNepaliShortcutChange = { updateField(SmartPhraseField.NEPALI_SHORTCUT, it) },
                        onRomanShortcutChange = { updateField(SmartPhraseField.ROMAN_SHORTCUT, it) },
                        onSave = ::submitSave,
                        onCancel = ::cancelAndFinish,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val replaced = SmartPhraseEditor.sessions.replaceFromPending(sessionId) { id ->
            store.index.value.byId(id)
        }
        applyAttachResult(replaced)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Store only the opaque numeric session id; private phrase text never enters the Bundle.
        sessionId?.let { outState.putLong(STATE_SESSION_ID, it) }
    }

    override fun onDestroy() {
        if (isFinishing) {
            sessionId?.let(SmartPhraseEditor.sessions::close)
            sessionId = null
        }
        super.onDestroy()
    }

    private fun applyAttachResult(result: SmartPhraseAttachResult): Boolean {
        return when (result) {
            is SmartPhraseAttachResult.Ready -> {
                sessionId = result.state.sessionId
                request = result.state.request
                draft = result.state.draft
                formError = result.state.error
                focusGeneration++
                true
            }
            SmartPhraseAttachResult.PhraseNotFound -> {
                Toast.makeText(
                    applicationContext,
                    getString(R.string.akshar__smart_phrase__error_not_found),
                    Toast.LENGTH_SHORT,
                ).show()
                finish()
                false
            }
            SmartPhraseAttachResult.MissingSession -> {
                finish()
                false
            }
        }
    }

    private fun updateField(field: SmartPhraseField, value: String) {
        val updatedDraft = when (field) {
            SmartPhraseField.TEXT -> draft.copy(text = value)
            SmartPhraseField.NEPALI_SHORTCUT -> draft.copy(nepaliShortcut = value)
            SmartPhraseField.ROMAN_SHORTCUT -> draft.copy(romanShortcut = value)
        }
        val nextError = if (SmartPhrasePanelModel.shouldClearErrorOnEdit(formError, field)) {
            null
        } else {
            formError
        }
        draft = updatedDraft
        formError = nextError
        sessionId?.let { SmartPhraseEditor.sessions.updateDraft(it, updatedDraft, nextError) }
    }

    private fun submitSave() {
        if (isSaving) return
        isSaving = true
        val currentRequest = request
        val currentDraft = draft
        lifecycleScope.launch {
            try {
                val result = when (currentRequest) {
                    is SmartPhraseEditRequest.New -> store.add(currentDraft)
                    is SmartPhraseEditRequest.Edit -> store.update(currentRequest.phraseId, currentDraft)
                }
                when (result) {
                    is SmartPhraseResult.Saved -> {
                        sessionId?.let(SmartPhraseEditor.sessions::close)
                        sessionId = null
                        finish()
                    }
                    is SmartPhraseResult.Refused -> {
                        formError = result.error
                        sessionId?.let { SmartPhraseEditor.sessions.updateDraft(it, currentDraft, result.error) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                isSaving = false
            }
        }
    }

    private fun cancelAndFinish() {
        sessionId?.let(SmartPhraseEditor.sessions::close)
        sessionId = null
        finish()
    }

    companion object {
        private const val STATE_SESSION_ID = "smart_phrase_session_id"
    }
}

@Composable
internal fun SmartPhraseEditorSheet(
    isEditing: Boolean,
    draft: SmartPhraseDraft,
    error: SmartPhraseError?,
    isSaving: Boolean,
    focusGeneration: Int,
    onTextChange: (String) -> Unit,
    onNepaliShortcutChange: (String) -> Unit,
    onRomanShortcutChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)

    val cs = MaterialTheme.colorScheme
    val errorTarget = error?.let(SmartPhrasePanelModel::errorTarget)
    val errorMessage = error?.let { smartPhraseErrorMessage(it) }
    val title = stringRes(
        if (isEditing) R.string.akshar__smart_phrase__edit_title else R.string.akshar__smart_phrase__add_title,
    )
    val dismissA11y = stringRes(R.string.akshar__smart_phrase__cancel)

    // Focus phrase field when blank or editing; focus Nepali shortcut when selected text was pre-filled.
    val initialFocusField = remember(focusGeneration) {
        if (!isEditing && draft.text.isNotBlank()) SmartPhraseField.NEPALI_SHORTCUT else SmartPhraseField.TEXT
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.36f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onCancel,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = cs.surfaceContainerLow,
            contentColor = cs.onSurface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(36.dp)
                        .height(4.dp)
                        .background(cs.outlineVariant, CircleShape),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier.semantics {
                            contentDescription = dismissA11y
                            role = Role.Button
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                        )
                    }
                }

                SmartPhraseInputField(
                    label = stringRes(R.string.akshar__smart_phrase__field_phrase_label),
                    placeholder = stringRes(R.string.akshar__smart_phrase__field_phrase_hint),
                    value = draft.text,
                    onValueChange = onTextChange,
                    inputType = SmartPhraseEditorFieldSpecs.PHRASE_INPUT_TYPE,
                    imeOptions = SmartPhraseEditorFieldSpecs.PHRASE_IME_OPTIONS,
                    singleLine = false,
                    minLines = 3,
                    maxLines = 6,
                    requestInitialFocus = initialFocusField == SmartPhraseField.TEXT,
                    focusKey = focusGeneration,
                    errorText = if (errorTarget == SmartPhraseErrorTarget.TEXT) errorMessage else null,
                )

                SmartPhraseInputField(
                    label = stringRes(R.string.akshar__smart_phrase__field_nepali_shortcut_label),
                    placeholder = stringRes(R.string.akshar__smart_phrase__field_nepali_shortcut_hint),
                    value = draft.nepaliShortcut,
                    onValueChange = onNepaliShortcutChange,
                    inputType = SmartPhraseEditorFieldSpecs.NEPALI_SHORTCUT_INPUT_TYPE,
                    imeOptions = SmartPhraseEditorFieldSpecs.NEPALI_SHORTCUT_IME_OPTIONS,
                    singleLine = true,
                    requestInitialFocus = initialFocusField == SmartPhraseField.NEPALI_SHORTCUT,
                    focusKey = focusGeneration,
                    errorText = if (errorTarget == SmartPhraseErrorTarget.NEPALI_SHORTCUT) errorMessage else null,
                )

                SmartPhraseInputField(
                    label = stringRes(R.string.akshar__smart_phrase__field_roman_shortcut_label),
                    placeholder = stringRes(R.string.akshar__smart_phrase__field_roman_shortcut_hint),
                    value = draft.romanShortcut,
                    onValueChange = onRomanShortcutChange,
                    inputType = SmartPhraseEditorFieldSpecs.ROMAN_SHORTCUT_INPUT_TYPE,
                    imeOptions = SmartPhraseEditorFieldSpecs.ROMAN_SHORTCUT_IME_OPTIONS,
                    singleLine = true,
                    forceDefaultTypeface = true,
                    onDone = onSave,
                    focusKey = focusGeneration,
                    errorText = if (errorTarget == SmartPhraseErrorTarget.ROMAN_SHORTCUT) errorMessage else null,
                )

                val shortcutHelper = if (errorTarget == SmartPhraseErrorTarget.SHORTCUTS && errorMessage != null) {
                    errorMessage
                } else {
                    stringRes(R.string.akshar__smart_phrase__shortcut_requirement_hint)
                }
                Text(
                    text = shortcutHelper,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (errorTarget == SmartPhraseErrorTarget.SHORTCUTS) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                if (errorTarget == SmartPhraseErrorTarget.FORM && errorMessage != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = cs.errorContainer,
                        contentColor = cs.onErrorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        enabled = !isSaving,
                        shape = CircleShape,
                    ) {
                        Text(text = stringRes(R.string.akshar__smart_phrase__cancel))
                    }
                    Button(
                        onClick = onSave,
                        enabled = !isSaving,
                        shape = CircleShape,
                    ) {
                        Text(text = stringRes(R.string.akshar__smart_phrase__save))
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartPhraseInputField(
    label: String,
    placeholder: String,
    value: String,
    onValueChange: (String) -> Unit,
    inputType: Int,
    imeOptions: Int,
    singleLine: Boolean,
    minLines: Int = 1,
    maxLines: Int = 1,
    forceDefaultTypeface: Boolean = false,
    requestInitialFocus: Boolean = false,
    focusKey: Int = 0,
    onDone: (() -> Unit)? = null,
    errorText: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val textColorArgb = cs.onSurface.toArgb()
    val hintColorArgb = cs.onSurfaceVariant.copy(alpha = 0.72f).toArgb()
    var isFocused by remember { mutableStateOf(false) }

    val borderColor = when {
        errorText != null -> cs.error
        isFocused -> cs.primary
        else -> cs.outlineVariant
    }
    val borderWidth = if (isFocused || errorText != null) 1.5.dp else 1.dp

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (errorText != null) cs.error else cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = cs.surfaceContainerHighest,
            border = BorderStroke(borderWidth, borderColor),
            modifier = Modifier.fillMaxWidth(),
        ) {
            val stateHolder = remember {
                EditTextStateHolder(
                    onValueChange = onValueChange,
                    onDone = onDone,
                )
            }
            stateHolder.onValueChange = onValueChange
            stateHolder.onDone = onDone

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                factory = { ctx ->
                    EditText(ctx).apply {
                        background = null
                        setPadding(0, 0, 0, 0)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setTextColor(textColorArgb)
                        setHintTextColor(hintColorArgb)
                        hint = placeholder
                        contentDescription = label
                        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                        isSingleLine = singleLine
                        this.inputType = inputType
                        if (forceDefaultTypeface) {
                            // VISIBLE_PASSWORD switches EditText to monospace; restore sans-serif.
                            typeface = Typeface.DEFAULT
                        }
                        this.imeOptions = imeOptions
                        if (!singleLine) {
                            this.minLines = minLines
                            this.maxLines = maxLines
                            gravity = Gravity.TOP or Gravity.START
                        } else {
                            this.maxLines = 1
                            gravity = Gravity.CENTER_VERTICAL or Gravity.START
                        }
                        stateHolder.lastKnownText = value
                        setText(value)
                        setSelection(value.length)
                        setOnFocusChangeListener { _, hasFocus ->
                            isFocused = hasFocus
                        }
                        setOnEditorActionListener { _, actionId, event ->
                            val isHardwareEnter = actionId == EditorInfo.IME_NULL &&
                                event?.action == KeyEvent.ACTION_DOWN &&
                                event.keyCode == KeyEvent.KEYCODE_ENTER
                            if ((actionId == EditorInfo.IME_ACTION_DONE || isHardwareEnter) &&
                                stateHolder.onDone != null
                            ) {
                                stateHolder.onDone?.invoke()
                                true
                            } else {
                                false
                            }
                        }
                        addTextChangedListener(object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                            override fun afterTextChanged(s: Editable?) {
                                val current = s?.toString().orEmpty()
                                if (current != stateHolder.lastKnownText) {
                                    stateHolder.lastKnownText = current
                                    stateHolder.onValueChange(current)
                                }
                            }
                        })
                    }
                },
                update = { editText ->
                    editText.setTextColor(textColorArgb)
                    editText.setHintTextColor(hintColorArgb)
                    editText.hint = placeholder
                    editText.contentDescription = label
                    if (value != stateHolder.lastKnownText && editText.text.toString() != value) {
                        stateHolder.lastKnownText = value
                        editText.setText(value)
                        editText.setSelection(value.length)
                    }
                    if (requestInitialFocus && stateHolder.appliedFocusKey != focusKey) {
                        stateHolder.appliedFocusKey = focusKey
                        editText.post {
                            if (editText.requestFocus()) {
                                val imm = editText.context.getSystemService(InputMethodManager::class.java)
                                imm?.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
                            }
                        }
                    }
                },
            )
        }
        if (errorText != null) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

private class EditTextStateHolder(
    var onValueChange: (String) -> Unit,
    var onDone: (() -> Unit)?,
    var lastKnownText: String = "",
    var appliedFocusKey: Int = -1,
)

@Composable
internal fun smartPhraseErrorMessage(error: SmartPhraseError): String = when (error) {
    SmartPhraseError.EmptyText -> stringRes(R.string.akshar__smart_phrase__error_empty_text)
    SmartPhraseError.TextTooLong -> stringRes(
        R.string.akshar__smart_phrase__error_text_too_long,
        "max" to SmartPhraseRules.MAX_TEXT_CHARS.toString(),
    )
    SmartPhraseError.NoShortcut -> stringRes(R.string.akshar__smart_phrase__error_no_shortcut)
    is SmartPhraseError.ShortcutHasSpace -> stringRes(R.string.akshar__smart_phrase__error_shortcut_has_space)
    is SmartPhraseError.ShortcutTooLong -> stringRes(
        R.string.akshar__smart_phrase__error_shortcut_too_long,
        "max" to SmartPhraseRules.MAX_SHORTCUT_CHARS.toString(),
    )
    is SmartPhraseError.ShortcutTaken -> stringRes(
        R.string.akshar__smart_phrase__error_shortcut_taken,
        "phrase" to SmartPhrasePanelModel.singleLinePreview(error.owner.text, maxChars = 40),
    )
    SmartPhraseError.TooManyPhrases -> stringRes(
        R.string.akshar__smart_phrase__error_too_many,
        "max" to SmartPhraseRules.MAX_PHRASES.toString(),
    )
    SmartPhraseError.NotSaved -> stringRes(R.string.akshar__smart_phrase__error_not_saved)
    SmartPhraseError.NotFound -> stringRes(R.string.akshar__smart_phrase__error_not_found)
}
