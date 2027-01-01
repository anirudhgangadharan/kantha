package com.pocketflow.dictation

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal val developerTools = BuildConfig.BUILD_TYPE == "developer"

@Composable
internal fun KanthaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) darkColorScheme(
        primary = Color(0xFFFFCC33), onPrimary = Color(0xFF302500),
        background = Color(0xFF101C15), surface = Color(0xFF1D3022),
        onSurface = Color(0xFFFFF9DF), onBackground = Color(0xFFFFF9DF),
    ) else lightColorScheme(
        primary = Color(0xFF386328), onPrimary = Color.White,
        background = Color(0xFFFFFDF5), surface = Color(0xFFFFFAE9),
        onSurface = Color(0xFF172C1C), onBackground = Color(0xFF172C1C),
    )
    val leaf = if (dark) Color(0xFFC1DF98) else Color(0xFF345629)
    val tint = if (dark) Color(0xFF354C32) else Color(0xFFE8F1D3)
    MaterialTheme(colorScheme = colors.copy(
        secondary = leaf, tertiary = leaf, surfaceTint = leaf,
        primaryContainer = tint, secondaryContainer = tint, tertiaryContainer = tint,
        onPrimaryContainer = colors.onSurface, onSecondaryContainer = colors.onSurface,
        onTertiaryContainer = colors.onSurface, surfaceVariant = tint,
        onSurfaceVariant = colors.onSurface, surfaceContainer = colors.surface,
        surfaceContainerHigh = colors.surface, surfaceContainerHighest = tint,
        surfaceContainerLow = colors.background, surfaceContainerLowest = colors.background,
    ), content = content)
}

private enum class Page(val title: String) {
    HOME(""), SETTINGS("Settings"), DICTIONARY("Dictionary"), TRANSCRIPT("Transcript"),
    FLOATING("Floating mic and keyboard"), MICROPHONE("Microphone"), MODELS("Models and audio"),
    CLEANUP("Cleanup"), HISTORY("History"), PRIVACY("Privacy"),
    DEVELOPER("Developer tools"), PERFORMANCE("Performance"), ACCURACY("Voice accuracy"),
    EXPORT("Private training export"),
}

@Composable
internal fun KanthaScreen(
    setup: ModelSetup, startRecording: (Boolean) -> Unit, enableFloatingMic: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by setup.state.collectAsState()
    val context = LocalContext.current
    val externalRecording by FloatingRecording.state.collectAsState()
    val latest by Personalization.latest.collectAsState()
    val benchmark by setup.benchmark.collectAsState()
    val available = state.available && externalRecording?.active != true
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var showLatest by rememberSaveable { mutableStateOf(false) }
    var bluetooth by rememberSaveable { mutableStateOf(false) }
    var pendingCorrection by remember { mutableStateOf<String?>(null) }
    var returnToTranscript by rememberSaveable { mutableStateOf(false) }
    val recording = state.livePhase != LivePhase.IDLE
    val audio = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            showLatest = false
            page = Page.TRANSCRIPT
            setup.transcribe(uri)
        }
    }
    fun back() {
        if (recording) {
            setup.discardLive()
            return
        }
        page = when (page) {
            Page.SETTINGS, Page.TRANSCRIPT -> Page.HOME
            Page.DICTIONARY -> if (returnToTranscript) Page.TRANSCRIPT else Page.HOME
            Page.PERFORMANCE -> {
                setup.cancelBenchmark()
                setup.showBenchmark(false)
                Page.DEVELOPER
            }
            Page.ACCURACY, Page.EXPORT -> Page.DEVELOPER
            else -> Page.SETTINGS
        }
        pendingCorrection = null
    }

    BackHandler(page != Page.HOME || recording, onBack = ::back)
    val dark = isSystemInDarkTheme()
    val colors = MaterialTheme.colorScheme
    val gradient = remember(dark, colors.background) {
        Brush.verticalGradient(listOf(
            if (dark) Color(0xFF163522) else Color(0xFFFFF2C2),
            colors.background,
            if (dark) Color(0xFF14241A) else Color(0xFFE6F0D8),
        ))
    }
    Column(modifier.fillMaxSize().background(gradient).padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (page == Page.HOME) {
                val flower = if (state.livePhase == LivePhase.LISTENING) R.drawable.flower_listening
                    else R.drawable.flower_idle
                Image(painterResource(flower), null, Modifier.size(40.dp))
            } else TextButton(onClick = ::back) { Text("Back") }
            Text(
                if (page == Page.HOME) stringResource(R.string.app_name) else page.title,
                Modifier.weight(1f).padding(vertical = 16.dp),
                style = MaterialTheme.typography.headlineSmall,
            )
            if (page == Page.HOME && !recording) {
                TextButton(onClick = { page = Page.SETTINGS }) { Text("Settings") }
            }
        }
        key(page) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (page) {
                    Page.HOME -> {
                        Text(if (state.installed || hasBundledModels) "Ready offline" else "Set up TinyASR for English.")
                        if (recording) RecordingControls(state, setup)
                        state.message?.let { Status(it) }
                        if (!recording && latest != null) {
                            GlassAction("Last transcript") { showLatest = true; page = Page.TRANSCRIPT }
                        }
                    }
                    Page.SETTINGS -> {
                        val destinations = listOf(Page.FLOATING, Page.MICROPHONE, Page.MODELS,
                            Page.CLEANUP, Page.HISTORY, Page.PRIVACY)
                        for (destination in destinations) GlassAction(destination.title) { page = destination }
                        if (developerTools) GlassAction(Page.DEVELOPER.title) { page = Page.DEVELOPER }
                    }
                    Page.DICTIONARY -> DictionaryPanel(pendingCorrection)
                    Page.TRANSCRIPT -> {
                        if (recording) RecordingControls(state, setup)
                        if (state.transcribing) {
                            Status("Transcribing on this phone…")
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        val draft = if (showLatest) latest else state.transcript
                        draft?.let {
                            if (it.raw.isBlank()) Status("No speech detected.")
                            else TranscriptReview(it, context) { phrase ->
                                pendingCorrection = phrase
                                returnToTranscript = true
                                page = Page.DICTIONARY
                            }
                        }
                        state.message?.let { Status(it) }
                    }
                    Page.FLOATING -> OverlaySettings(enableFloatingMic)
                    Page.MICROPHONE -> {
                        FilterChip(!bluetooth, { bluetooth = false }, { Text("Phone mic") })
                        if (Build.VERSION.SDK_INT >= 31) {
                            FilterChip(bluetooth, { bluetooth = true }, { Text("Bluetooth mic") })
                        }
                    }
                    Page.MODELS -> {
                        ModelImportPanel(setup, state, available)
                        if (state.installed) GlassAction("Transcribe audio file", available) {
                            audio.launch(arrayOf("audio/*", "application/ogg"))
                        }
                    }
                    Page.CLEANUP -> CleanupPanel()
                    Page.HISTORY -> HistoryPanel()
                    Page.PRIVACY -> {
                        Text("Speech is processed on this phone. Transcript history is off by default.")
                        if (BuildConfig.FLAVOR == "offline") {
                            Text("Kantha Offline uses the microphone when you start dictation and reads audio files you choose. It sends no audio, transcripts, or dictionary entries to a server.")
                            Text("Dictionary entries and settings stay on this device. Delete saved transcripts in History or clear all local data in Android settings.")
                            Text("Android manages copied text. Other apps handle text you paste or send under their own privacy policies.")
                            Text("For privacy questions, use the support email in Kantha’s Google Play listing.")
                        }
                        Text("With another keyboard, Kantha copies finished dictation for manual paste.")
                        GlassAction("Android app permissions") {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null)))
                        }
                    }
                    Page.DEVELOPER -> if (developerTools) {
                        GlassAction(Page.PERFORMANCE.title, available && state.installed) {
                            setup.showBenchmark(true)
                            page = Page.PERFORMANCE
                        }
                        GlassAction(Page.ACCURACY.title, available && state.installed) { page = Page.ACCURACY }
                        GlassAction(Page.EXPORT.title, available) { page = Page.EXPORT }
                    }
                    Page.PERFORMANCE -> if (developerTools) {
                        if (recording) RecordingControls(state, setup)
                        else Button(onClick = { startRecording(false) }, enabled = available) {
                            Text("Start test dictation")
                        }
                        state.transcript?.let { Text(it.raw) }
                        BenchmarkPanel(setup, benchmark, available)
                        state.message?.let { Status(it) }
                    }
                    Page.ACCURACY -> if (developerTools) VoiceBaselinePanel()
                    Page.EXPORT -> if (developerTools) TrainingExportPanel()
                }
            }
        }
        if (page == Page.HOME && !recording) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = colors.surface.copy(alpha = .83f),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.onSurface.copy(alpha = .12f)),
            ) {
                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                    TextButton(onClick = {
                        pendingCorrection = null
                        returnToTranscript = false
                        page = Page.DICTIONARY
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Dictionary") }
                    Button(
                        onClick = {
                            if (state.installed || hasBundledModels) {
                                showLatest = false
                                page = Page.TRANSCRIPT
                                startRecording(bluetooth)
                            } else page = Page.MODELS
                        },
                        enabled = available,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) { Text(if (state.installed || hasBundledModels) "Start dictation" else "Set up offline dictation") }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
internal fun GlassAction(label: String, enabled: Boolean = true, action: () -> Unit) {
    FilledTonalButton(
        onClick = action,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .82f),
        ),
    ) { Text(label) }
}

@Composable
private fun Status(text: String) {
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun RecordingControls(state: ModelSetupState, setup: ModelSetup) {
    Status(when (state.livePhase) {
        LivePhase.STARTING -> if (state.preparingOffline) "Preparing offline dictation…" else "Opening microphone…"
        LivePhase.LISTENING -> "Listening · ${state.liveRoute}"
        LivePhase.FINISHING -> "Finishing transcript…"
        else -> "Closing microphone…"
    })
    Button(
        onClick = setup::stopLive,
        enabled = state.livePhase == LivePhase.LISTENING,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text("■  Stop") }
    GlassAction("×  Cancel", state.livePhase != LivePhase.DISCARDING) { setup.discardLive() }
}

@Composable
private fun ModelImportPanel(setup: ModelSetup, state: ModelSetupState, available: Boolean) {
    var english by rememberSaveable { mutableStateOf<String?>(null) }
    var vad by rememberSaveable { mutableStateOf<String?>(null) }
    val chooseEnglish = rememberLauncherForActivityResult(OpenDocument()) { uri -> english = uri?.toString() ?: english }
    val chooseVad = rememberLauncherForActivityResult(OpenDocument()) { uri -> vad = uri?.toString() ?: vad }
    Text(when {
        state.installed -> "Models installed"
        hasBundledModels -> "Kantha prepares the included models on your first dictation. You can import replacements here."
        else -> "Choose both official model files. Setup needs about 71 MiB."
    })
    GlassAction(if (english == null) "Choose ${StockPack.english.archiveName}" else "Change English model", available) {
        chooseEnglish.launch(arrayOf("*/*"))
    }
    GlassAction(if (vad == null) "Choose ${StockPack.vad.archiveName}" else "Change voice detector", available) {
        chooseVad.launch(arrayOf("*/*"))
    }
    Button(onClick = { setup.importFiles(Uri.parse(requireNotNull(english)), Uri.parse(requireNotNull(vad))) },
        enabled = available && english != null && vad != null) { Text("Import both files") }
    if (downloadModelFile != null) GlassAction("Download both files", available, setup::download)
    if (state.busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        GlassAction("Cancel setup", action = setup::cancel)
    }
    state.message?.let { Status(it) }
}
