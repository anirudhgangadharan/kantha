package com.pocketflow.dictation

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class LivePhase { IDLE, STARTING, LISTENING, FINISHING, DISCARDING }

internal data class ModelSetupState(
    val installed: Boolean,
    val busy: Boolean = false,
    val preparingOffline: Boolean = false,
    val message: String? = null,
    val transcribing: Boolean = false,
    val benchmarking: Boolean = false,
    val transcript: TranscriptDraft? = null,
    val livePhase: LivePhase = LivePhase.IDLE,
    val partial: String = "",
    val liveRoute: String? = null,
) {
    val available: Boolean get() = !busy && !transcribing && !benchmarking && livePhase == LivePhase.IDLE
}

internal class ModelSetup(application: Application) : AndroidViewModel(application) {
    private val store = ModelStore(File(application.noBackupFilesDir, "models"))
    private val mutableState = MutableStateFlow(ModelSetupState(store.readyDirectory() != null))
    val state = mutableState.asStateFlow()
    private var setup: Job? = null
    private var capture: CaptureControl? = null
    private var stopNanos: Long? = null
    private val mutableBenchmark = MutableStateFlow(BenchmarkState())
    val benchmark = mutableBenchmark.asStateFlow()
    private var benchmarkJob: Job? = null

    fun refreshInstalledModels() {
        if (mutableState.value.available) {
            mutableState.update { it.copy(installed = store.readyDirectory() != null) }
        }
    }

    fun importFiles(english: Uri, vad: Uri) = install { spec ->
        val uri = if (spec == StockPack.english) english else vad
        getApplication<Application>().contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open ${spec.archiveName}.")
    }

    fun download() {
        downloadModelFile?.let(::install)
    }

    fun cancel() {
        mutableState.value = mutableState.value.copy(message = "Cancelling setup…")
        setup?.cancel()
    }

    fun transcribe(uri: Uri) {
        val current = mutableState.value
        if (!current.available || !current.installed) return
        mutableState.value = current.copy(transcribing = true, transcript = null, message = null)
        viewModelScope.launch {
            try {
                val transcript = withContext(Dispatchers.IO) {
                    val directory = store.verifiedDirectory { ensureActive() }
                    val samples = SavedAudio.read(getApplication(), uri) { ensureActive() }
                    ensureActive()
                    Personalization.draft(getApplication(), TinyAsr.transcribe(directory, samples))
                }
                mutableState.value = mutableState.value.copy(transcript = transcript)
                rememberTranscript(transcript)
            } catch (error: IOException) {
                mutableState.value = mutableState.value.copy(message = error.message ?: "Transcription failed.")
            } catch (_: SecurityException) {
                mutableState.value = mutableState.value.copy(message = "File access was lost. Choose the audio again.")
            } finally {
                mutableState.value = mutableState.value.copy(transcribing = false)
            }
        }
    }

    fun showBenchmark(visible: Boolean) {
        if (developerTools) mutableBenchmark.update { it.copy(visible = visible) }
    }

    fun setBenchmarkClip(uri: Uri) {
        if (mutableState.value.available) mutableBenchmark.update { it.copy(clip = uri, error = null) }
    }

    fun setBenchmarkSettings(settings: DecoderSettings) {
        if (mutableState.value.available) mutableBenchmark.update {
            if (it.settings == settings) it else BenchmarkState(visible = it.visible, settings = settings, clip = it.clip)
        }
    }

    fun runBenchmark(battery: Boolean) {
        val current = mutableState.value
        val options = mutableBenchmark.value
        val clip = options.clip ?: return
        if (!current.available || !current.installed || !options.visible) return
        mutableState.update { it.copy(benchmarking = true, message = null) }
        mutableBenchmark.update { it.copy(error = null, progress = "Preparing benchmark…") }
        benchmarkJob = viewModelScope.launch {
            try {
                val (replay, power) = withContext(Dispatchers.IO) {
                    PerformanceBenchmark.run(
                        getApplication(), clip, options.settings, battery,
                        verifyModel = store::verifiedDirectory,
                        onProgress = { progress -> mutableBenchmark.update { it.copy(progress = progress) } },
                    )
                }
                mutableBenchmark.update { it.copy(replay = replay ?: it.replay, battery = power ?: it.battery) }
            } catch (cancelled: CancellationException) {
                mutableBenchmark.update { it.copy(error = "Benchmark cancelled.") }
                throw cancelled
            } catch (error: IOException) {
                mutableBenchmark.update { it.copy(error = error.message ?: "Benchmark failed.") }
            } catch (_: SecurityException) {
                mutableBenchmark.update { it.copy(error = "File access was lost. Select the benchmark WAV again.") }
            } finally {
                mutableBenchmark.update { it.copy(progress = null) }
                mutableState.update { it.copy(benchmarking = false) }
            }
        }
    }

    fun cancelBenchmark() {
        benchmarkJob?.cancel()
    }

    fun microphonePermissionDenied() {
        if (mutableState.value.available) {
            mutableState.update {
                it.copy(message = "Microphone permission is off. Allow it in Android App info to record.")
            }
        }
    }

    fun startLive(bluetooth: Boolean) {
        val current = mutableState.value
        if (!current.available || (!current.installed && !hasBundledModels)) return
        val control = CaptureControl()
        val options = mutableBenchmark.value
        val measured = options.visible && !bluetooth && options.stopsNanos.size < 20
        val settings = if (options.visible) options.settings else DecoderSettings()
        stopNanos = null
        capture = control
        mutableState.value = current.copy(
            livePhase = LivePhase.STARTING, transcript = null, message = null,
            preparingOffline = hasBundledModels && !current.installed,
        )
        viewModelScope.launch {
            var result: TranscriptDraft? = null
            var error: String? = null
            try {
                result = withContext(Dispatchers.IO) {
                    val checkpoint: () -> Unit = {
                        ensureActive()
                        if (control.discarding) throw CaptureDiscarded()
                    }
                    val directory = store.prepareForDictation(getApplication(), checkpoint) {
                        mutableState.update { it.copy(preparingOffline = true) }
                    }
                    mutableState.update { it.copy(installed = true, preparingOffline = false) }
                    if (control.discarding) return@withContext null
                    val raw = TinyAsr.openLive(directory, settings).use { session ->
                        if (control.discarding) return@withContext null
                        LiveCapture.run(
                            getApplication(), session, bluetooth, control,
                            onListening = { route ->
                                mutableState.update {
                                    if (it.livePhase == LivePhase.STARTING) {
                                        it.copy(livePhase = LivePhase.LISTENING, liveRoute = route)
                                    } else it
                                }
                            },
                            onPartial = { text ->
                                mutableState.update {
                                    if (it.livePhase == LivePhase.LISTENING || it.livePhase == LivePhase.FINISHING) {
                                        it.copy(partial = text)
                                    } else it
                                }
                            },
                            onFinishing = { markFinishing() },
                        )
                    }
                    raw?.let { if (options.visible) TranscriptDraft(it, it) else Personalization.draft(getApplication(), it) }
                }
            } catch (_: CaptureDiscarded) {
                // Cancelled before the microphone started.
            } catch (failure: IOException) {
                error = failure.message ?: "Live transcription stopped."
            } catch (_: SecurityException) {
                error = "Microphone permission is unavailable. Check Android App info."
            } finally {
                val outcome = when (control.command) {
                    CaptureCommand.INTERRUPT -> "Recording interrupted. Audio and partial text discarded."
                    CaptureCommand.CANCEL -> "Recording cancelled."
                    else -> error
                }
                capture = null
                mutableState.update {
                    it.copy(
                        livePhase = LivePhase.IDLE,
                        installed = store.readyDirectory() != null,
                        preparingOffline = false,
                        liveRoute = null,
                        partial = "",
                        transcript = if (outcome == null) result else null,
                        message = outcome,
                    )
                }
                val stopped = stopNanos
                if (measured && stopped != null && outcome == null && result?.raw?.isNotBlank() == true) {
                    val latency = SystemClock.elapsedRealtimeNanos() - stopped
                    mutableBenchmark.update { it.copy(stopsNanos = it.stopsNanos + latency) }
                }
                if (!options.visible && outcome == null) result?.let(::rememberTranscript)
                stopNanos = null
            }
        }
    }

    private fun rememberTranscript(draft: TranscriptDraft) {
        Personalization.show(draft)
        if (Personalization.historyEnabled(getApplication()) && draft.raw.isNotBlank()) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { Personalization.archive(getApplication(), draft) }
            }
        }
    }

    fun stopLive() {
        val tapped = SystemClock.elapsedRealtimeNanos()
        if (capture?.stop() == true) {
            stopNanos = tapped
            markFinishing()
        }
    }

    fun discardLive(interrupted: Boolean = false) {
        val control = capture ?: return
        control.discard(if (interrupted) CaptureCommand.INTERRUPT else CaptureCommand.CANCEL)
        mutableState.update { it.copy(livePhase = LivePhase.DISCARDING, liveRoute = null, partial = "") }
    }

    private fun markFinishing() {
        mutableState.update {
            if (it.livePhase == LivePhase.LISTENING) it.copy(livePhase = LivePhase.FINISHING) else it
        }
    }

    private class CaptureDiscarded : IOException()

    private fun install(open: (ModelFile) -> InputStream) {
        if (!mutableState.value.available) return
        mutableState.value = mutableState.value.copy(busy = true, message = "Preparing model files…")
        setup = viewModelScope.launch {
            var outcome = "Setup cancelled."
            try {
                withContext(Dispatchers.IO) {
                    store.install(
                        open = { spec ->
                            mutableState.value = mutableState.value.copy(message = "Checking ${spec.archiveName}…")
                            open(spec)
                        },
                        checkpoint = { ensureActive() },
                    )
                }
                outcome = "SHA-256 verified for both files."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IOException) {
                outcome = error.message ?: "Model setup failed."
            } catch (_: SecurityException) {
                outcome = "File access was lost. Select both files again."
            } finally {
                mutableState.value = ModelSetupState(store.readyDirectory() != null, message = outcome)
            }
        }
    }
}
