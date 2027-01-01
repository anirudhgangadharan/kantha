package com.pocketflow.dictation

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TrainingExportPanel() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var work by remember { mutableStateOf<Job?>(null) }
    var batch by remember { mutableStateOf<TrainingExport?>(null) }
    var consent by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    fun start(operation: suspend () -> Unit) {
        if (work != null) return
        work = scope.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "Could not complete the export."
            } finally {
                work = null
            }
        }
    }

    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { tree ->
        if (tree != null) {
            batch = null
            consent = false
            start {
                batch = withContext(Dispatchers.IO) {
                    checkTrainingExport(context, tree, { ensureActive() }) { status = "Checking pair $it…" }
                }
                status = "Audio and transcripts verified."
            }
        }
    }
    val destination = rememberLauncherForActivityResult(CreateDocument("application/zip")) { output ->
        val selected = batch
        if (output != null && consent && selected != null) {
            start {
                status = "Writing selected pairs…"
                withContext(Dispatchers.IO) { writeTrainingExport(context, output, selected) { ensureActive() } }
                status = "Training pairs exported."
                consent = false
            }
        }
    }

    Text("Choose a local folder with dataset.tsv and the recordings you want to export.")
    OutlinedButton(enabled = work == null, onClick = { folder.launch(null) }) { Text("Check training folder") }
    batch?.let {
        Text(it.summary)
        Text(if (it.pilotReady) "Pilot duration reached." else "Pilot needs at least 30 train minutes and 5 dev minutes.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = consent, enabled = work == null, onCheckedChange = { consent = it })
            Text("I choose to export these recordings and transcripts.")
        }
        Button(enabled = consent && work == null, onClick = { destination.launch("PocketFlow-private-pairs.zip") }) {
            Text("Export selected pairs")
        }
    }
    status?.let { Text(it) }
    if (work != null) {
        LinearProgressIndicator()
        OutlinedButton(onClick = { work?.cancel() }) { Text("Cancel") }
    }
}
