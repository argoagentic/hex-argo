package com.argoagentic.hex.textfix

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.argoagentic.hex.HexTheme
import com.argoagentic.hex.R
import kotlin.concurrent.thread

/** Handles Android's selected-text "Исправить" action, shared text, and the text editor opened from Settings. */
class TextFixActivity : ComponentActivity() {
    private var selectedText: String? = null
    private var shared = false
    private var editorText by mutableStateOf("")
    private var state by mutableStateOf<FixState>(FixState.Loading)
    private var language = FixLanguage.Russian
    private val editorMode get() = selectedText == null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        shared = intent?.action == Intent.ACTION_SEND
        selectedText = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            ?: if (shared) intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() else null
        setContent {
            HexTheme {
                FixScreen(
                    state = state,
                    editorText = editorText,
                    onEditorText = { editorText = it },
                    onPaste = ::pasteFromClipboard,
                    onFixEditor = ::fixEditorText,
                    onDownload = ::startDownload,
                    onRetry = ::start,
                    onApply = ::applyCorrection,
                    onDone = ::done,
                    onBack = { if (editorMode) state = FixState.Editor else cancel() },
                    onCancel = ::cancel,
                )
            }
        }
        start()
    }

    private fun cancel() {
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun done() {
        if (editorMode) {
            val copied = state as? FixState.Copied
            if (copied != null) editorText = copied.corrected
            state = FixState.Editor
        } else finish()
    }

    private fun pasteFromClipboard() {
        val clip = getSystemService(ClipboardManager::class.java)?.primaryClip ?: return
        val text = if (clip.itemCount > 0) clip.getItemAt(0).text?.toString() else null
        if (!text.isNullOrEmpty()) editorText = text
    }

    private fun defaultLanguage(): FixLanguage {
        val locale = resources.configuration.locales[0].language.lowercase()
        return if (locale == "ru" || locale == "be" || locale == "uk" || locale == "kk") FixLanguage.Russian else FixLanguage.English
    }

    private fun fixEditorText() {
        val text = editorText.trim()
        if (text.isEmpty()) return
        val picked = FixLanguage.forText(text, defaultLanguage())
        language = picked
        if (TextFixStore.ready(this, picked)) runFix(text, picked)
        else state = FixState.NeedDownload(picked)
    }

    private fun start() {
        val text = selectedText
        if (text == null) {
            state = FixState.Editor
            return
        }
        val picked = FixLanguage.forText(text, defaultLanguage())
        language = picked
        if (TextFixStore.ready(this, picked)) runFix(text, picked)
        else state = FixState.NeedDownload(picked)
    }

    private fun startDownload() {
        val picked = language
        state = FixState.Downloading(0)
        TextFixStore.download(
            applicationContext, picked,
            onProgress = { percent -> runOnUiThread { state = FixState.Downloading(percent) } },
            onDone = { failure ->
                runOnUiThread {
                    if (failure != null) {
                        state = FixState.Error(failure.message ?: getString(R.string.text_fix_error))
                    } else {
                        val text = selectedText
                        if (text != null) runFix(text, picked) else state = FixState.Editor
                    }
                }
            },
        )
    }

    private fun runFix(text: String, picked: FixLanguage) {
        state = FixState.Correcting
        thread(name = "hex-fix-run") {
            try {
                val corrected = TextFixEngine.correct(picked, TextFixStore.dir(applicationContext, picked), text)
                runOnUiThread {
                    state = if (corrected.trim() == text.trim()) FixState.NoChanges
                    else FixState.Review(text, corrected)
                }
            } catch (e: Exception) {
                runOnUiThread { state = FixState.Error(e.message ?: getString(R.string.text_fix_error)) }
            }
        }
    }

    private fun applyCorrection() {
        val review = state as? FixState.Review ?: return
        if (shared || editorMode) {
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(null, review.corrected))
            state = FixState.Copied(review.corrected)
            return
        }
        setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, review.corrected))
        finish()
    }

    sealed interface FixState {
        data object Loading : FixState
        data object Editor : FixState
        data class NeedDownload(val language: FixLanguage) : FixState
        data class Downloading(val percent: Int) : FixState
        data object Correcting : FixState
        data class Review(val original: String, val corrected: String) : FixState
        data class Copied(val corrected: String) : FixState
        data object NoChanges : FixState
        data class Error(val message: String) : FixState
    }

    companion object {
        const val ACTION_DOWNLOAD = "com.argoagentic.hex.action.DOWNLOAD_TEXT_MODEL"
    }
}

@Composable
private fun FixScreen(
    state: TextFixActivity.FixState,
    editorText: String,
    onEditorText: (String) -> Unit,
    onPaste: () -> Unit,
    onFixEditor: () -> Unit,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    onApply: () -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.text_fix_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            when (state) {
                TextFixActivity.FixState.Loading -> CircularProgressIndicator()
                TextFixActivity.FixState.Editor -> {
                    Text(stringResource(R.string.text_fix_editor_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = editorText,
                        onValueChange = onEditorText,
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4,
                        label = { Text(stringResource(R.string.text_fix_field_label)) },
                    )
                    Button(onClick = onFixEditor, enabled = editorText.isNotBlank()) { Text(stringResource(R.string.text_fix_action)) }
                    OutlinedButton(onClick = onPaste) { Text(stringResource(R.string.text_fix_paste)) }
                    OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.text_fix_cancel)) }
                }
                is TextFixActivity.FixState.NeedDownload -> {
                    val detail = stringResource(
                        if (state.language == FixLanguage.Russian) R.string.text_fix_model_ru_detail else R.string.text_fix_model_en_detail,
                        TextFixStore.megabytes(state.language),
                    )
                    Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = onDownload) { Text(stringResource(R.string.text_fix_download)) }
                    OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.text_fix_cancel)) }
                }
                is TextFixActivity.FixState.Downloading -> {
                    LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.text_fix_downloading, state.percent))
                    OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.text_fix_cancel)) }
                }
                TextFixActivity.FixState.Correcting -> {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.text_fix_correcting), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is TextFixActivity.FixState.Review -> {
                    Text(stringResource(R.string.text_fix_original), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer { Text(state.original, style = MaterialTheme.typography.bodyLarge) }
                    Text(stringResource(R.string.text_fix_corrected), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer { Text(state.corrected, style = MaterialTheme.typography.bodyLarge) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.text_fix_cancel)) }
                        Button(onClick = onApply, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.text_fix_apply)) }
                    }
                }
                is TextFixActivity.FixState.Copied -> {
                    Text(stringResource(R.string.text_fix_share_copied), style = MaterialTheme.typography.bodyLarge)
                    SelectionContainer { Text(state.corrected, style = MaterialTheme.typography.bodyLarge) }
                    Button(onClick = onDone) { Text(stringResource(R.string.text_fix_done)) }
                }
                TextFixActivity.FixState.NoChanges -> {
                    Text(stringResource(R.string.text_fix_no_changes), style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = onDone) { Text(stringResource(R.string.text_fix_done)) }
                }
                is TextFixActivity.FixState.Error -> {
                    Text(state.message, style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = onRetry) { Text(stringResource(R.string.text_fix_retry)) }
                    OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.text_fix_cancel)) }
                }
            }
        }
    }
}
