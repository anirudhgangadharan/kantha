package com.pocketflow.dictation

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun VoiceBaselinePanel() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf(0) }
    var result by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var compare by remember { mutableStateOf(false) }
    var archive by remember { mutableStateOf<Uri?>(null) }
    var hash by remember { mutableStateOf("") }
    val chooseArchive = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) archive = uri
    }
    val save = rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
        val report = result
        if (uri != null && report != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri) ?: throw IOException()
                    output.bufferedWriter().use { it.write(report) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                error = "Could not save the report."
            } catch (_: SecurityException) {
                error = "Report destination is unavailable."
            }
        }
    }
    val choose = rememberLauncherForActivityResult(OpenDocumentTree()) { folder ->
        if (folder != null && job == null) {
            result = null
            error = null
            progress = 0
            val candidateUri = archive.takeIf { compare }
            val expected = hash.trim().lowercase()
            job = scope.launch {
                try {
                    result = withContext(Dispatchers.IO) {
                        val checkpoint = { ensureActive() }
                        if (candidateUri == null) runVoiceBaseline(context, folder, checkpoint) { progress = it }
                        else CandidateArchive(expected).withModel(
                            context.cacheDir,
                            open = {
                                context.contentResolver.openInputStream(candidateUri)
                                    ?: throw IOException("Could not open the candidate archive.")
                            },
                            checkpoint = checkpoint,
                            evaluate = { model ->
                                runVoiceBaseline(context, folder, checkpoint, model, expected) { progress = it }
                            },
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: IOException) {
                    error = failure.message ?: "Voice scoring failed."
                } catch (_: SecurityException) {
                    error = "File access was lost. Choose the local files again."
                } finally {
                    job = null
                }
            }
        }
    }

    Text("Score 100 private English clips in a folder with refs.tsv. The report contains totals and hashes.")
    if (job == null) {
        OutlinedButton(onClick = { compare = !compare }) {
            Text(if (compare) "Use stock baseline" else "Compare a trained TinyASR model")
        }
        if (compare) {
            Text("Choose a trusted candidate.tzf.gz exported by your training script. Dictation continues to use stock.")
            OutlinedButton(onClick = { chooseArchive.launch(arrayOf("*/*")) }) {
                Text(if (archive == null) "Choose candidate.tzf.gz" else "Change candidate archive")
            }
            OutlinedTextField(
                value = hash, onValueChange = { hash = it.take(66) },
                label = { Text("Candidate SHA-256") }, singleLine = true,
            )
        }
        val ready = !compare || (archive != null && hash.trim().matches(Regex("[a-fA-F0-9]{64}")))
        Button(enabled = ready, onClick = { choose.launch(null) }) {
            Text(if (compare) "Choose held-out folder" else "Choose baseline folder")
        }
    } else {
        Text(if (progress == 0) "Checking local files…" else "Scoring clip $progress of 100…")
        LinearProgressIndicator()
        OutlinedButton(onClick = { job?.cancel() }) { Text("Cancel scoring") }
    }
    result?.let { report ->
        SelectionContainer { Text(report) }
        OutlinedButton(onClick = { save.launch("pocketflow-voice-metrics.txt") }) { Text("Save metrics report") }
        OutlinedButton(onClick = { DictationClipboard.copy(context, report) }) { Text("Copy metrics") }
    }
    error?.let { Text(it) }
}
