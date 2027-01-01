package com.pocketflow.dictation

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal data class DecoderSettings(val threads: Int = 1, val beam: Int = 4) {
    val label get() = "$threads thread${if (threads == 1) "" else "s"}, beam $beam"
}

internal data class ReplayResult(
    val processingNanos: List<Long>,
    val loadNanos: Long,
    val firstOpenInProcess: Boolean,
    val peakPssKiB: Long?,
    val sampleCount: Int,
    val largestSampleGapMillis: Long,
    val thermal: String,
) {
    private val rtf = processingNanos.sorted()[processingNanos.size / 2] / 60_000_000_000.0
    val speedPass get() = rtf <= 1.0
    val memoryPass get() = peakPssKiB?.let { it <= 1024L * 1024 }
    val report get() = buildString {
        appendLine("Replay · 1 warmup, 5 × 60 s")
        appendLine("RTF ${number(rtf, 3)} (median) · ${if (speedPass) "PASS" else "FAIL"}")
        appendLine("Run times ${processingNanos.joinToString { number(it / 1e9, 2) }} s")
        appendLine("Model + session load ${number(loadNanos / 1e6, 1)} ms · ${if (firstOpenInProcess) "first live open in process" else "repeat open"}")
        appendLine("Peak PSS ${peakPssKiB?.let { number(it / 1024.0, 1) + " MiB" } ?: "unavailable"} · ${memoryPass?.let { if (it) "PASS" else "FAIL" } ?: "PENDING"}")
        appendLine("PSS samples $sampleCount · largest gap ${largestSampleGapMillis} ms")
        append("Replay thermal $thermal")
    }
}

internal data class BatteryResult(
    val elapsedMillis: Long,
    val startLevel: Double,
    val endLevel: Double,
    val chargeUsedMah: Double?,
    val completedClips: Int,
    val thermal: String,
) {
    val report get() = buildString {
        appendLine("Battery · ${number(elapsedMillis / 1000.0, 1)} s, unplugged")
        appendLine("Level ${number(startLevel, 1)}% → ${number(endLevel, 1)}% (${number(endLevel - startLevel, 1)} pp)")
        appendLine("Charge used ${chargeUsedMah?.let { number(it, 1) + " mAh" } ?: "unavailable"}")
        appendLine("Paced replay · $completedClips full 60 s inputs")
        append("Battery thermal $thermal")
    }
}

internal data class BenchmarkState(
    val visible: Boolean = false,
    val settings: DecoderSettings = DecoderSettings(),
    val clip: Uri? = null,
    val progress: String? = null,
    val error: String? = null,
    val replay: ReplayResult? = null,
    val battery: BatteryResult? = null,
    val stopsNanos: List<Long> = emptyList(),
) {
    val liveSummary: String get() {
        if (stopsNanos.isEmpty()) return "Live stops 0/20"
        val latest = number(stopsNanos.last() / 1e6, 1)
        return if (stopsNanos.size < 20) {
            "Live stops ${stopsNanos.size}/20 · last $latest ms"
        } else {
            val p95 = nearestRank95(stopsNanos)
            "Live stops 20/20 · p95 ${number(p95 / 1e6, 1)} ms · ${if (p95 <= 1_000_000_000) "PASS" else "FAIL"}"
        }
    }

    val report: String get() = buildString {
        appendLine("M6 · ${settings.label}")
        appendLine(liveSummary)
        if (replay != null) appendLine(replay.report)
        if (battery != null) appendLine(battery.report)
    }.trim()

}

internal fun nearestRank95(values: List<Long>): Long {
    require(values.isNotEmpty())
    return values.sorted()[(95 * values.size + 99) / 100 - 1]
}

private fun number(value: Double, decimals: Int) = String.format(Locale.ROOT, "%.${decimals}f", value)

internal object PerformanceBenchmark {
    private const val fixtureSha256 = "141a1ea0a9103a95f8c8aec633dc34304b22bd1ebd73b8402ec3d1abc813d5e0"
    private const val clipSamples = 60 * 16_000
    private const val chunkSamples = 1600
    private const val chunkMillis = 100L
    private const val batteryMillis = 600_000L

    suspend fun run(
        context: Context,
        clip: Uri,
        settings: DecoderSettings,
        battery: Boolean,
        verifyModel: (() -> Unit) -> File,
        onProgress: (String) -> Unit,
    ): Pair<ReplayResult?, BatteryResult?> = coroutineScope {
        onProgress("Checking the 60-second test clip…")
        val pcm = SavedAudio.read(context, clip) { ensureActive() }
        if (pcm.size != clipSamples) throw IOException("Select the supplied 60-second benchmark WAV.")
        val digest = MessageDigest.getInstance("SHA-256")
        val chunks = List(clipSamples / chunkSamples) { part ->
            ensureActive()
            ShortArray(chunkSamples) { i ->
                val sample = (pcm[part * chunkSamples + i] * 32768f).toInt().coerceIn(-32768, 32767)
                digest.update(sample.toByte())
                digest.update((sample shr 8).toByte())
                sample.toShort()
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != fixtureSha256) {
            throw IOException("Select the unmodified PocketFlow benchmark WAV.")
        }

        val observations = Observations(context)
        observations.sample()
        val sampler = launch(Dispatchers.IO) {
            var next = SystemClock.elapsedRealtime() + 1_000
            while (true) {
                delay((next - SystemClock.elapsedRealtime()).coerceAtLeast(1))
                observations.sample()
                next += 1_000
                if (next <= SystemClock.elapsedRealtime()) next = SystemClock.elapsedRealtime() + 1_000
            }
        }
        try {
            onProgress("Loading TinyASR…")
            val directory = verifyModel { ensureActive() }
            val firstOpen = TinyAsr.firstLiveOpenPending
            val loadStart = SystemClock.elapsedRealtimeNanos()
            val session = TinyAsr.openLive(directory, settings)
            val loadNanos = SystemClock.elapsedRealtimeNanos() - loadStart
            session.use {
                observations.sample()
                onProgress("Warming up on the test clip…")
                replayOnce(session, chunks)
                if (battery) {
                    val result = batteryReplay(context, session, chunks, onProgress)
                    null to result
                } else {
                    val times = List(5) { index ->
                        ensureActive()
                        onProgress("Benchmark run ${index + 1}/5…")
                        session.reset()
                        replayOnce(session, chunks)
                    }
                    observations.sample()
                    val summary = observations.result()
                    ReplayResult(times, loadNanos, firstOpen, summary.peakPssKiB, summary.sampleCount,
                        summary.largestGapMillis, summary.thermal) to null
                }
            }
        } finally {
            sampler.cancelAndJoin()
        }
    }

    private suspend fun replayOnce(session: TinyAsr.LiveSession, chunks: List<ShortArray>): Long = coroutineScope {
        val start = SystemClock.elapsedRealtimeNanos()
        for (chunk in chunks) {
            ensureActive()
            session.push(chunk)
        }
        if (session.finish().isBlank()) throw IOException("TinyASR returned no words for the test clip.")
        SystemClock.elapsedRealtimeNanos() - start
    }

    private suspend fun batteryReplay(
        context: Context,
        session: TinyAsr.LiveSession,
        chunks: List<ShortArray>,
        onProgress: (String) -> Unit,
    ): BatteryResult = coroutineScope {
        session.reset()
        val beginning = readBattery(context)
        if (beginning.plugged) throw IOException("Unplug the charger to run the battery test.")
        val thermalStart = thermalStatus(context)
        val start = SystemClock.elapsedRealtime()
        var thermalPeak = thermalStart
        val endMeasurement = async(Dispatchers.IO) {
            var next = start + 1_000
            while (next < start + batteryMillis) {
                delay((next - SystemClock.elapsedRealtime()).coerceAtLeast(1))
                if (readBattery(context).plugged) throw IOException("The charger was connected during the battery test.")
                thermalPeak = maxOf(thermalPeak, thermalStatus(context))
                next += 1_000
                if (next <= SystemClock.elapsedRealtime()) next = SystemClock.elapsedRealtime() + 1_000
            }
            delay((start + batteryMillis - SystemClock.elapsedRealtime()).coerceAtLeast(1))
            val end = readBattery(context)
            if (end.plugged) throw IOException("The charger was connected during the battery test.")
            Triple(end, SystemClock.elapsedRealtime() - start, thermalStatus(context))
        }
        var completed = 0
        val totalChunks = (batteryMillis / chunkMillis).toInt()
        for (index in 0 until totalChunks) {
            ensureActive()
            val scheduled = start + index * chunkMillis
            delay((scheduled - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            if (SystemClock.elapsedRealtime() >= start + batteryMillis) break
            if (index % 10 == 0) {
                val seconds = minOf((SystemClock.elapsedRealtime() - start) / 1000, batteryMillis / 1000)
                onProgress("Battery test · $seconds / 600 s")
            }
            val chunk = index % chunks.size
            session.push(chunks[chunk])
            if (chunk == chunks.lastIndex) {
                session.finish()
                completed++
                if (index + 1 < totalChunks) session.reset()
            }
        }
        val (end, elapsed, thermalEnd) = endMeasurement.await()
        val charge = if (beginning.chargeMicroAh != null && end.chargeMicroAh != null) {
            (beginning.chargeMicroAh - end.chargeMicroAh) / 1000.0
        } else null
        BatteryResult(elapsed, beginning.percent, end.percent, charge, completed,
            thermalSummary(thermalStart, thermalEnd, maxOf(thermalPeak, thermalEnd)))
    }
}

private data class BatteryReading(val percent: Double, val plugged: Boolean, val chargeMicroAh: Int?)

private fun readBattery(context: Context): BatteryReading {
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
    if (level < 0 || scale <= 0 || plugged < 0) throw IOException("Android did not report battery status.")
    val charge = context.getSystemService(BatteryManager::class.java)
        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0 }
    return BatteryReading(level * 100.0 / scale, plugged != 0, charge)
}

private fun thermalStatus(context: Context): Int =
    if (Build.VERSION.SDK_INT >= 29) context.getSystemService(PowerManager::class.java).currentThermalStatus else -1

private fun thermalSummary(start: Int, end: Int, peak: Int): String {
    fun label(status: Int) = when (status) {
        0 -> "none"
        1 -> "light"
        2 -> "moderate"
        3 -> "severe"
        4 -> "critical"
        5 -> "emergency"
        6 -> "shutdown"
        else -> "unavailable"
    }
    return "${label(start)} → ${label(end)}, peak ${label(peak)}"
}

private class Observations(private val context: Context) {
    private var peakPssKiB: Long? = null
    private var count = 0
    private var largestGapMillis = 0L
    private var lastMillis = 0L
    private var thermalStart = -1
    private var thermalEnd = -1
    private var thermalPeak = -1

    @Synchronized fun sample() {
        val now = SystemClock.elapsedRealtime()
        val pss = Debug.getPss()
        val thermal = thermalStatus(context)
        if (count == 0) thermalStart = thermal
        else largestGapMillis = maxOf(largestGapMillis, now - lastMillis)
        lastMillis = now
        count++
        if (pss > 0) peakPssKiB = maxOf(peakPssKiB ?: 0, pss)
        thermalEnd = thermal
        thermalPeak = maxOf(thermalPeak, thermal)
    }

    @Synchronized fun result() = ObservationResult(
        peakPssKiB, count, largestGapMillis, thermalSummary(thermalStart, thermalEnd, thermalPeak),
    )
}

private data class ObservationResult(
    val peakPssKiB: Long?, val sampleCount: Int, val largestGapMillis: Long, val thermal: String,
)
