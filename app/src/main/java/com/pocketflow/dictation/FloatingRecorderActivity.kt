package com.pocketflow.dictation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class FloatingRecorderActivity : ComponentActivity() {
    private var requestId by mutableStateOf<Long?>(null)
    private var message by mutableStateOf<String?>(null)
    private var waitingForPermission by mutableStateOf(false)
    private var autoStartPending = false
    private val permission = registerForActivityResult(RequestPermission()) { granted ->
        waitingForPermission = false
        if (granted) {
            autoStartPending = true
            startWhenVisible()
        } else {
            message = "Microphone permission is off. Allow it in Android App info to record."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = savedInstanceState?.getLong(ID)?.takeIf { it != 0L }
            ?: intent.getLongExtra(ID, 0).takeIf { it != 0L }
        waitingForPermission = savedInstanceState?.getBoolean(WAIT_PERMISSION) == true
        autoStartPending = savedInstanceState?.getBoolean(AUTO_START) ?: (requestId == null)
        val dark = OverlayPreferences(this).read().isDark(this)

        setContent {
            val current by FloatingRecording.state.collectAsState()
            val mine = current?.takeIf { it.id == requestId }
            LaunchedEffect(mine?.id, mine?.foreground, requestId) {
                if (requestId != null && mine == null && FloatingRecording.state.value?.id != requestId) finish()
                if (mine?.foreground == true && mine.active) finish()
                if (mine?.active == true && !mine.foreground) {
                    delay(5_000)
                    if (FloatingRecording.state.value?.let { it.id == mine.id && it.active && !it.foreground } == true) {
                        FloatingRecording.finish(mine.id, message = "The microphone service did not start. Try again.")
                    }
                }
            }
            KanthaTheme(dark) {
                androidx.compose.foundation.layout.Box(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 36.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
                        Column(
                            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Kantha mic", style = MaterialTheme.typography.titleLarge)
                            when (mine?.stage) {
                                RecordingStage.OPENING -> Text(if (mine.preparingOffline) "Preparing offline dictation…" else "Opening microphone…")
                                RecordingStage.LISTENING -> Text("Listening · Phone microphone")
                                RecordingStage.FINISHING -> Text("Finishing transcript…")
                                RecordingStage.DISCARDING -> Text("Closing microphone…")
                                RecordingStage.ERROR -> Text(mine.text)
                                RecordingStage.DONE ->
                                    SelectionContainer { Text(mine.text.ifBlank { "No speech detected." }) }
                                null -> if (message == null) Text("Opening microphone…")
                            }
                            message?.let { Text(it) }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (mine?.active == true) {
                                    Button(enabled = mine.stage == RecordingStage.LISTENING,
                                        onClick = { FloatingRecording.stop(mine.id) }) { Text("■  Stop") }
                                    OutlinedButton(onClick = { FloatingRecording.cancel(mine.id) }) { Text("×  Cancel") }
                                } else {
                                    if (mine?.stage == RecordingStage.DONE && mine.text.isNotBlank()) {
                                        Button(onClick = {
                                            if (DictationClipboard.copy(this@FloatingRecorderActivity, mine.text)) {
                                                FloatingRecording.dismiss(mine.id)
                                                finish()
                                            } else {
                                                message = "Android could not copy the transcript. You can select the text above."
                                            }
                                        }) { Text("Copy text") }
                                    } else if (mine?.stage == RecordingStage.ERROR || message != null) {
                                        Button(enabled = !waitingForPermission, onClick = ::requestRecord) {
                                            Text("Retry")
                                        }
                                    }
                                    OutlinedButton(onClick = { finish() }) { Text("Close") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) startWhenVisible()
    }

    private fun startWhenVisible() {
        if (!autoStartPending || !hasWindowFocus()) return
        autoStartPending = false
        lifecycleScope.launch {
            lifecycle.withResumed {
                if (!isFinishing) {
                    if (hasWindowFocus()) requestRecord()
                    else autoStartPending = true
                }
            }
        }
    }

    private fun requestRecord() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record()
        else {
            waitingForPermission = true
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun record() {
        message = null
        if (!Settings.canDrawOverlays(this) || !OverlayPreferences(this).read().enabled) {
            message = "Floating mic is off. Use Kantha Mic from the keyboard picker."
            return
        }
        val id = FloatingRecording.begin(RecorderSource.FLOATING)
        if (id == null) {
            message = "A Kantha recording is already active."
            return
        }
        requestId = id
        try {
            FloatingRecordingService.launch(this, id)
        } catch (_: IllegalStateException) {
            FloatingRecording.finish(id, message = "Android blocked the microphone start. Reopen the recorder and try again.")
        } catch (_: SecurityException) {
            FloatingRecording.finish(id, message = "Android did not allow microphone access.")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        requestId?.let { outState.putLong(ID, it) }
        outState.putBoolean(WAIT_PERMISSION, waitingForPermission)
        outState.putBoolean(AUTO_START, autoStartPending)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            val current = FloatingRecording.state.value
            if (current?.active == true && current.id == requestId && !current.foreground) {
                FloatingRecording.cancel(current.id, interrupted = true)
            }
        }
        super.onStop()
    }

    companion object {
        private const val ID = "result_id"
        private const val WAIT_PERMISSION = "wait_permission"
        private const val AUTO_START = "auto_start_pending"

        fun open(context: Context, id: Long? = null) {
            val intent = Intent(context, FloatingRecorderActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            id?.let { intent.putExtra(ID, it) }
            context.startActivity(intent)
        }
    }
}
