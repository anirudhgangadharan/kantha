package com.pocketflow.dictation

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal enum class CaptureCommand { CAPTURE, STOP, CANCEL, INTERRUPT }

internal class CaptureControl {
    private val value = AtomicReference(CaptureCommand.CAPTURE)
    val command: CaptureCommand get() = value.get()
    val discarding: Boolean get() = when (command) {
        CaptureCommand.CANCEL, CaptureCommand.INTERRUPT -> true
        else -> false
    }

    fun stop() = value.compareAndSet(CaptureCommand.CAPTURE, CaptureCommand.STOP)

    fun discard(reason: CaptureCommand) {
        value.updateAndGet { current ->
            if (current == CaptureCommand.CAPTURE || current == CaptureCommand.STOP) reason else current
        }
    }
}

internal object LiveCapture {
    private const val sampleRate = 16_000
    private const val chunkSamples = 1_600
    private const val maxSamples = 5 * 60 * sampleRate
    private val microphoneInUse = AtomicBoolean(false)

    suspend fun run(
        context: Context,
        session: TinyAsr.LiveSession,
        bluetooth: Boolean,
        control: CaptureControl,
        onListening: (String) -> Unit,
        onPartial: (String) -> Unit,
        onFinishing: () -> Unit,
    ): String? = coroutineScope {
        // The microphone and decoder run separately. Report lag before audio could be lost.
        val chunks = Channel<ShortArray>(capacity = 50)
        val capture = launch {
            try {
                if (!microphoneInUse.compareAndSet(false, true)) {
                    throw IOException("Another Kantha recording is using the microphone.")
                }
                try {
                    record(context, bluetooth, control, onListening) { chunk ->
                        if (!control.discarding && !chunks.trySend(chunk).isSuccess) {
                            throw IOException("Transcription fell behind. Try a shorter recording.")
                        }
                    }
                } finally {
                    microphoneInUse.set(false)
                }
            } finally {
                chunks.close()
            }
        }
        try {
            for (chunk in chunks) {
                ensureActive()
                if (control.discarding) break
                val partial = session.push(chunk)
                if (!control.discarding) onPartial(partial)
            }
            capture.join()
            if (control.discarding) null else {
                onFinishing()
                session.finish()
            }
        } finally {
            capture.cancel()
        }
    }

    // The caller starts from visible UI with permission and holds the microphone lease.
    @SuppressLint("MissingPermission")
    private suspend fun record(
        context: Context,
        bluetooth: Boolean,
        control: CaptureControl,
        onListening: (String) -> Unit,
        onChunk: (ShortArray) -> Unit,
    ) {
        if (control.command != CaptureCommand.CAPTURE) return
        val audio = context.getSystemService(AudioManager::class.java)
        var communicationRequested = false
        var recorder: AudioRecord? = null
        try {
            if (bluetooth) {
                if (Build.VERSION.SDK_INT < 31) throw IOException("Bluetooth microphone selection needs Android 12 or later.")
                if (audio.mode != AudioManager.MODE_NORMAL) throw IOException("Another app is using the call audio route.")
                val headset = audio.availableCommunicationDevices.firstOrNull { isBluetooth(it.type) }
                    ?: throw IOException("Connect a Bluetooth headset with call audio enabled.")
                audio.mode = AudioManager.MODE_IN_COMMUNICATION
                communicationRequested = true
                if (!audio.setCommunicationDevice(headset)) throw IOException("Could not select the Bluetooth microphone.")
                val deadline = SystemClock.elapsedRealtime() + 5_000
                while (audio.communicationDevice?.id != headset.id) {
                    if (control.command != CaptureCommand.CAPTURE) return
                    if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Bluetooth microphone connection timed out.")
                    delay(50)
                }
            }
            if (control.command != CaptureCommand.CAPTURE) return

            val minimum = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minimum <= 0) throw IOException("The microphone does not support the required audio format.")
            val source = if (bluetooth) MediaRecorder.AudioSource.VOICE_COMMUNICATION
                         else MediaRecorder.AudioSource.VOICE_RECOGNITION
            val active = AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build(),
                )
                .setBufferSizeInBytes(maxOf(minimum * 2, chunkSamples * 8))
                .build()
            recorder = active
            if (active.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone could not be opened.")

            val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
            val preferred = inputs.firstOrNull { input ->
                if (bluetooth) isBluetooth(input.type) else input.type == AudioDeviceInfo.TYPE_BUILTIN_MIC
            }
            if (preferred != null) active.setPreferredDevice(preferred)
            if (control.command != CaptureCommand.CAPTURE) return
            active.startRecording()
            if (active.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IOException("The microphone could not start.")
            }

            val routeDeadline = SystemClock.elapsedRealtime() + 4_000
            var lastRead = SystemClock.elapsedRealtime()
            var routeId: Int? = null
            var samples = ShortArray(chunkSamples)
            var used = 0
            var total = 0
            while (control.command == CaptureCommand.CAPTURE) {
                val count = active.read(samples, used, minOf(samples.size - used, maxSamples - total), AudioRecord.READ_NON_BLOCKING)
                if (count > 0) FlowerLevel.sample(samples, used, count)
                if (count < 0) throw IOException("Microphone capture was interrupted.")
                if (active.recordingState != AudioRecord.RECORDSTATE_RECORDING ||
                    (Build.VERSION.SDK_INT >= 29 && active.activeRecordingConfiguration?.isClientSilenced == true)
                ) throw IOException("Microphone capture was interrupted by Android.")

                val route = active.routedDevice
                val now = SystemClock.elapsedRealtime()
                if (routeId == null) {
                    if (route == null || !matchesRoute(route.type, bluetooth)) {
                        if (now >= routeDeadline) throw IOException("The selected microphone was not routed by Android.")
                        delay(15)
                        continue
                    }
                    routeId = route.id
                    onListening(if (bluetooth) "Bluetooth microphone" else "Phone microphone")
                } else if (route?.id != routeId) {
                    throw IOException("Microphone route changed. Start a new recording.")
                }
                if (count == 0) {
                    if (now - lastRead > 3_000) throw IOException("The microphone stopped delivering audio.")
                    delay(10)
                    continue
                }

                lastRead = now
                used += count
                total += count
                if (used == samples.size) {
                    onChunk(samples)
                    samples = ShortArray(chunkSamples)
                    used = 0
                }
                if (total == maxSamples) control.stop()
            }
            if (control.command == CaptureCommand.STOP && used > 0) onChunk(samples.copyOf(used))
        } catch (error: IllegalStateException) {
            throw IOException("The microphone stopped or could not start.", error)
        } catch (error: IllegalArgumentException) {
            throw IOException("Android could not configure the selected microphone.", error)
        } finally {
            try {
                recorder?.let {
                    try {
                        if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop()
                    } finally {
                        it.release()
                    }
                }
            } finally {
                if (Build.VERSION.SDK_INT >= 31 && communicationRequested) {
                    try {
                        audio.clearCommunicationDevice()
                    } finally {
                        audio.mode = AudioManager.MODE_NORMAL
                    }
                }
            }
        }
    }

    private fun matchesRoute(type: Int, bluetooth: Boolean) =
        if (bluetooth) isBluetooth(type) else type == AudioDeviceInfo.TYPE_BUILTIN_MIC

    private fun isBluetooth(type: Int) =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLE_HEADSET
}
