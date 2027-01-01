package com.pocketflow.dictation

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PersistableBundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class RecorderSource { FLOATING, KEYBOARD }
internal enum class TranscriptDelivery { CLIPBOARD, EDITOR }
internal enum class RecordingStage { OPENING, LISTENING, FINISHING, DISCARDING, DONE, ERROR }

internal data class RecordingState(
    val id: Long,
    val source: RecorderSource,
    val delivery: TranscriptDelivery,
    val stage: RecordingStage = RecordingStage.OPENING,
    val foreground: Boolean = false,
    val preparingOffline: Boolean = false,
    val text: String = "",
) {
    val active get() = stage != RecordingStage.DONE && stage != RecordingStage.ERROR
}

internal data class DictationFeedback(val id: Long, val source: RecorderSource, val delivery: TranscriptDelivery)

internal object FloatingRecording {
    private val mutableState = MutableStateFlow<RecordingState?>(null)
    val state = mutableState.asStateFlow()
    private val mutableFeedback = MutableStateFlow<DictationFeedback?>(null)
    val feedback = mutableFeedback.asStateFlow()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    // Requests and microphone commands originate on the main thread.
    private var currentControl: CaptureControl? = null
    private var requestSerial = SystemClock.elapsedRealtimeNanos()

    fun begin(source: RecorderSource, delivery: TranscriptDelivery = TranscriptDelivery.CLIPBOARD): Long? {
        if (state.value?.active == true) return null
        val id = ++requestSerial
        mutableFeedback.value = null
        currentControl = CaptureControl()
        mutableState.value = RecordingState(id, source, delivery)
        return id
    }

    fun control(id: Long) = currentControl.takeIf { state.value?.let { it.id == id && it.active } == true }

    fun stop(id: Long) {
        if (state.value?.stage == RecordingStage.LISTENING && control(id)?.stop() == true) {
            update(id) { it.copy(stage = RecordingStage.FINISHING) }
        }
    }

    fun cancel(id: Long, interrupted: Boolean = false) {
        control(id)?.let {
            it.discard(if (interrupted) CaptureCommand.INTERRUPT else CaptureCommand.CANCEL)
            update(id) { current -> current.copy(stage = RecordingStage.DISCARDING, text = "") }
        }
    }

    fun cancelOverlay() {
        state.value?.takeIf { it.source == RecorderSource.FLOATING && it.active }?.let { cancel(it.id, true) }
    }

    fun update(id: Long, transform: (RecordingState) -> RecordingState) {
        mutableState.update { current -> if (current?.id == id) transform(current) else current }
    }

    fun finish(
        id: Long,
        transcript: String? = null,
        message: String? = null,
        delivered: TranscriptDelivery? = null,
    ) {
        val recording = state.value?.takeIf { it.id == id } ?: return
        currentControl = null
        if (delivered != null) {
            val receipt = DictationFeedback(id, recording.source, delivered)
            mutableFeedback.value = receipt
            mainHandler.postDelayed({
                if (mutableFeedback.value == receipt) mutableFeedback.value = null
            }, 1_800)
        }
        mutableState.update { current ->
            when {
                current == null -> null
                message != null -> current.copy(stage = RecordingStage.ERROR, text = message)
                transcript != null -> current.copy(stage = RecordingStage.DONE, text = transcript)
                else -> null
            }
        }
    }

    fun complete(id: Long, transcript: String?, failure: String?, copy: (String) -> Boolean) {
        if (state.value?.delivery != TranscriptDelivery.CLIPBOARD) return
        val control = control(id) ?: return
        when {
            control.discarding -> finish(id)
            failure != null -> finish(id, message = failure)
            transcript.isNullOrBlank() -> finish(id)
            copy(transcript) -> finish(id, delivered = TranscriptDelivery.CLIPBOARD)
            else -> finish(id, transcript)
        }
    }

    fun dismiss(id: Long) {
        if (state.value?.let { it.id == id && !it.active } == true) mutableState.value = null
    }
}

internal suspend fun captureDictation(context: Context, id: Long, control: CaptureControl): String? =
    withContext(Dispatchers.IO) {
        val store = ModelStore(File(context.noBackupFilesDir, "models"))
        val directory = store.prepareForDictation(context, checkpoint = {
            ensureActive()
            if (control.discarding) throw IOException("Recording cancelled.")
        }) {
            FloatingRecording.update(id) { it.copy(preparingOffline = true) }
        }
        FloatingRecording.update(id) { it.copy(preparingOffline = false) }
        if (control.discarding) return@withContext null
        TinyAsr.openLive(directory).use { session ->
            LiveCapture.run(
                context, session, false, control,
                onListening = {
                    FloatingRecording.update(id) {
                        if (it.stage == RecordingStage.OPENING) it.copy(stage = RecordingStage.LISTENING) else it
                    }
                },
                onPartial = {},
                onFinishing = {
                    FloatingRecording.update(id) {
                        if (it.stage != RecordingStage.DISCARDING) it.copy(stage = RecordingStage.FINISHING) else it
                    }
                },
            )
        }
    }

internal object DictationClipboard {
    fun copy(context: Context, text: String): Boolean {
        if (text.isBlank()) return false
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return false
        val clip = ClipData.newPlainText("Kantha transcript", text)
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        return try {
            manager.setPrimaryClip(clip)
            true
        } catch (_: RuntimeException) {
            false
        }
    }
}

internal object FloatingNotifications {
    const val channel = "pocketflow_floating_mic"

    fun builder(context: Context, title: String, message: String): Notification.Builder {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channel, "Kantha microphone controls", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(message)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
    }

    fun activity(context: Context, request: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(context, request, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun service(context: Context, request: Int, intent: Intent): PendingIntent =
        PendingIntent.getService(context, request, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

class FloatingRecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recordingId: Long? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra(EXTRA_ID, 0) ?: 0
        when (intent?.action) {
            ACTION_STOP -> FloatingRecording.stop(id)
            ACTION_CANCEL -> FloatingRecording.cancel(id)
            ACTION_RECORD -> if (recordingId == null) startCapture(id)
        }
        if (recordingId == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun startCapture(id: Long) {
        val control = FloatingRecording.control(id) ?: return
        val state = FloatingRecording.state.value ?: return
        if (state.delivery != TranscriptDelivery.CLIPBOARD) return
        if (control.discarding ||
            (state.source == RecorderSource.FLOATING && !Settings.canDrawOverlays(this)) ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            FloatingRecording.finish(id, message = "Recording needs microphone access and an active dictation control.")
            return
        }
        val stop = Intent(this, FloatingRecordingService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_ID, id)
        val cancel = Intent(this, FloatingRecordingService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, id)
        val notification = FloatingNotifications.builder(this, "Kantha microphone", "Offline dictation in progress")
            .addAction(Notification.Action.Builder(null, "Stop", FloatingNotifications.service(this, 71, stop)).build())
            .addAction(Notification.Action.Builder(null, "Cancel", FloatingNotifications.service(this, 72, cancel)).build())
            .build()
        try {
            ServiceCompat.startForeground(
                this, 701, notification,
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        } catch (_: IllegalStateException) {
            FloatingRecording.finish(id, message = "Android blocked the microphone start. Open Kantha and try again.")
            return
        } catch (_: SecurityException) {
            FloatingRecording.finish(id, message = "Android did not allow microphone access. Check Kantha permissions.")
            return
        }
        recordingId = id
        FloatingRecording.update(id) { it.copy(foreground = true) }
        scope.launch {
            var transcript: TranscriptDraft? = null
            var failure: String? = null
            try {
                val raw = captureDictation(applicationContext, id, control)
                transcript = if (raw == null || control.discarding) null else withContext(Dispatchers.IO) {
                    Personalization.draft(applicationContext, raw)
                }
            } catch (error: IOException) {
                failure = error.message ?: "Recording stopped."
            } catch (_: SecurityException) {
                failure = "Android stopped microphone access."
            } finally {
                if (recordingId == id) {
                    recordingId = null
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    if (!control.discarding && failure == null) transcript?.let(Personalization::show)
                    FloatingRecording.complete(id, transcript?.processed, failure) {
                        DictationClipboard.copy(this@FloatingRecordingService, it)
                    }
                    stopSelf()
                }
            }
        }
    }

    override fun onDestroy() {
        recordingId?.let {
            FloatingRecording.cancel(it, interrupted = true)
            FloatingRecording.finish(it)
        }
        recordingId = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ID = "recording_id"
        private const val ACTION_RECORD = "record"
        private const val ACTION_STOP = "stop"
        private const val ACTION_CANCEL = "cancel"

        fun launch(context: Context, id: Long) {
            val intent = Intent(context, FloatingRecordingService::class.java).setAction(ACTION_RECORD).putExtra(EXTRA_ID, id)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
