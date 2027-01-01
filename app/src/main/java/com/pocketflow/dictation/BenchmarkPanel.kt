package com.pocketflow.dictation

import android.os.Build

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

@Composable
internal fun BenchmarkPanel(setup: ModelSetup, state: BenchmarkState, available: Boolean) {
    val chooseClip = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) setup.setBenchmarkClip(uri)
    }
    Text("Performance results", style = MaterialTheme.typography.titleLarge)
    Text("Keep the same settings for replay, live stops and battery.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (threads in listOf(1, 2)) {
            FilterChip(
                selected = state.settings.threads == threads,
                onClick = { setup.setBenchmarkSettings(state.settings.copy(threads = threads)) },
                label = { Text(if (threads == 1) "1 thread" else "2 threads") },
                enabled = available,
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (beam in listOf(1, 4)) {
            FilterChip(
                selected = state.settings.beam == beam,
                onClick = { setup.setBenchmarkSettings(state.settings.copy(beam = beam)) },
                label = { Text("Beam $beam") },
                enabled = available,
            )
        }
    }
    Text("Changing these settings clears the results.")
    OutlinedButton(enabled = available, onClick = { chooseClip.launch(arrayOf("audio/*")) }) {
        Text(if (state.clip == null) "Choose benchmark WAV" else "Change benchmark WAV")
    }
    Button(enabled = available && state.clip != null, onClick = { setup.runBenchmark(battery = false) }) {
        Text("Run five replays")
    }
    OutlinedButton(enabled = available && state.clip != null, onClick = { setup.runBenchmark(battery = true) }) {
        Text("Run 10-minute battery test")
    }
    state.progress?.let {
        Text(it)
        LinearProgressIndicator()
        OutlinedButton(onClick = setup::cancelBenchmark) { Text("Cancel benchmark") }
    }
    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    SelectionContainer {
        Text("${Build.MODEL} · Android API ${Build.VERSION.SDK_INT}\n${state.report}")
    }
}
