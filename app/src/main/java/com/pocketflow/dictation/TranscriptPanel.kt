package com.pocketflow.dictation

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class RecordsEditor {
    var records by mutableStateOf(PersonalRecords())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    suspend fun update(operation: () -> PersonalRecords): Boolean {
        if (busy) return false
        busy = true
        return try {
            records = withContext(Dispatchers.IO) { operation() }
            error = null
            true
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: IllegalArgumentException) {
            error = failure.message
            false
        } catch (_: Exception) {
            error = "Kantha could not access saved corrections or history."
            false
        } finally {
            busy = false
        }
    }
}

@Composable
private fun rememberRecords(context: Context): RecordsEditor {
    val editor = remember(context) { RecordsEditor() }
    LaunchedEffect(editor) { editor.update { Personalization.records(context) } }
    return editor
}

@Composable
internal fun DictionaryPanel(suggestion: String?) {
    val context = LocalContext.current.applicationContext
    val editor = rememberRecords(context)
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var showingForm by remember { mutableStateOf(suggestion != null) }
    var editing by remember { mutableStateOf<TermRule?>(null) }
    var heard by remember { mutableStateOf(suggestion.orEmpty()) }
    var preferred by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(true) }

    fun edit(rule: TermRule?) {
        editing = rule
        heard = rule?.heard.orEmpty()
        preferred = rule?.preferred.orEmpty()
        enabled = rule?.enabled ?: true
        showingForm = true
    }

    if (showingForm) {
        Text(if (editing == null) "Teach correction" else "Edit correction",
            style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(heard, { heard = it }, label = { Text("Heard as") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(preferred, { preferred = it }, label = { Text("Write it as") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        if (editing != null) SettingSwitch("Enabled", enabled) { enabled = it }
        Button(
            onClick = {
                val original = editing
                val source = heard
                val replacement = preferred
                val active = enabled
                scope.launch {
                    if (editor.update { Personalization.saveRule(context, source, replacement, active, original) }) {
                        showingForm = false
                    }
                }
            },
            enabled = !editor.busy && heard.isNotBlank() && preferred.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(if (editing == null) "Save correction" else "Save changes") }
        editing?.let { rule ->
            GlassAction("Delete correction", !editor.busy) {
                scope.launch {
                    if (editor.update { Personalization.removeRule(context, rule) }) showingForm = false
                }
            }
        }
        GlassAction("Cancel", !editor.busy) { showingForm = false }
    } else {
        OutlinedTextField(query, { query = it }, label = { Text("Search corrections") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        val matches = editor.records.rules.filter {
            it.heard.contains(query.trim(), ignoreCase = true) || it.preferred.contains(query.trim(), ignoreCase = true)
        }
        if (matches.isEmpty() && !editor.busy) {
            Text(if (query.isBlank()) "No corrections yet." else "No matching corrections.")
        }
        for (rule in matches) {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface.copy(alpha = .82f)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(rule.preferred, style = MaterialTheme.typography.titleMedium)
                        Text("Heard as ${rule.heard}" + if (rule.enabled) "" else " · Off")
                    }
                    TextButton(onClick = { edit(rule) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Edit") }
                }
            }
        }
        Button(onClick = { edit(null) }, enabled = !editor.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("+ Add correction") }
    }
    editor.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
internal fun CleanupPanel() {
    val context = LocalContext.current.applicationContext
    var options by remember { mutableStateOf(Personalization.options(context)) }
    fun save(next: EditOptions) {
        options = next
        Personalization.setOptions(context, next)
    }
    SettingSwitch("Formatting", options.format) { save(options.copy(format = it)) }
    SettingSwitch("Remove hesitations", options.fillers) { save(options.copy(fillers = it)) }
    SettingSwitch("Use dictionary", options.vocabulary) { save(options.copy(vocabulary = it)) }
}

@Composable
internal fun HistoryPanel() {
    val context = LocalContext.current.applicationContext
    val editor = rememberRecords(context)
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(Personalization.historyEnabled(context)) }
    var confirmClear by remember { mutableStateOf(false) }
    SettingSwitch("Save transcripts on this phone", enabled) {
        enabled = it
        Personalization.setHistory(context, it)
    }
    if (editor.records.history.isEmpty() && !editor.busy) Text("No saved transcripts.")
    for (entry in editor.records.history) key(entry.id) {
        TranscriptReview(entry.draft, context)
        GlassAction("Delete transcript", !editor.busy) {
            scope.launch { editor.update { Personalization.removeHistory(context, entry.id) } }
        }
    }
    if (editor.records.history.isNotEmpty()) GlassAction("Clear history", !editor.busy) { confirmClear = true }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear saved transcripts?") },
        confirmButton = { TextButton(onClick = {
            confirmClear = false
            scope.launch { editor.update { Personalization.removeHistory(context, null) } }
        }) { Text("Clear history") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
    editor.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun SettingSwitch(label: String, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = change,
            modifier = Modifier.semantics { contentDescription = label })
    }
}

@Composable
internal fun TranscriptReview(draft: TranscriptDraft, context: Context, teach: ((String) -> Unit)? = null) {
    var original by remember(draft) { mutableStateOf(false) }
    var copied by remember(draft) { mutableStateOf(false) }
    val text = draft.text(original)
    var selection by remember(text) { mutableStateOf(TextFieldValue(text)) }
    if (teach != null) {
        OutlinedTextField(selection, { selection = it }, readOnly = true,
            label = { Text("Transcript text") }, modifier = Modifier.fillMaxWidth())
    } else SelectionContainer { Text(text) }
    Button(onClick = { copied = DictationClipboard.copy(context, text) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (copied) "Copied" else "Copy text") }
    if (teach != null) GlassAction("Teach correction") {
        teach(text.substring(selection.selection.min, selection.selection.max))
    }
    if (draft.changed) GlassAction(if (original) "Use cleaned" else "Undo cleanup") {
        original = !original
        copied = false
    }
}
