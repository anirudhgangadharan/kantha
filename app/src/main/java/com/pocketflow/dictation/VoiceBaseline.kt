package com.pocketflow.dictation

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

internal data class BaselinePrompt(val id: String, val group: String, val reference: String, val term: String)

internal object VoiceBaseline {
    val groups = listOf("everyday", "indian-names", "technical", "noisy")
    private val punctuation = Regex("[\\p{P}]")
    private val whitespace = Regex("\\s+")

    fun words(value: String): List<String> =
        punctuation.replace(value.lowercase(Locale.ROOT), "").trim().split(whitespace).filter(String::isNotEmpty)

    fun parse(reference: String): List<BaselinePrompt> {
        val lines = reference.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() }.toList()
        if (lines.firstOrNull() != "id\tgroup\treference\tterm") throw IOException("Invalid refs.tsv header.")
        val prompts = lines.drop(1).map { row ->
            val columns = row.split('\t', limit = 4)
            if (columns.size != 4 || !columns[0].matches(Regex("[A-Za-z0-9_-]{1,64}")) ||
                columns[1] !in groups || words(columns[2]).isEmpty()
            ) throw IOException("Each row needs an ID, group and verbatim reference.")
            val declaredTerm = words(columns[3])
            if (declaredTerm.isNotEmpty() && !containsTerm(words(columns[2]), declaredTerm)) {
                throw IOException("A declared term does not appear in its reference.")
            }
            BaselinePrompt(columns[0], columns[1], columns[2], columns[3])
        }
        if (prompts.size != 100 || prompts.distinctBy { it.id }.size != 100 ||
            groups.any { group -> prompts.count { it.group == group } != 25 }
        ) throw IOException("Provide 100 unique clips, exactly 25 per group.")
        return prompts.sortedBy { it.id }
    }

    fun distance(reference: List<String>, actual: List<String>): Int {
        var previous = IntArray(actual.size + 1) { it }
        val scratch = IntArray(actual.size + 1)
        var current = scratch
        reference.forEachIndexed { i, word ->
            current[0] = i + 1
            actual.forEachIndexed { j, item ->
                current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + if (word == item) 0 else 1)
            }
            val swapped = previous
            previous = current
            current = swapped
        }
        return previous.last()
    }

    fun containsTerm(text: List<String>, term: List<String>): Boolean =
        term.isNotEmpty() && (0..text.size - term.size).any { start -> text.subList(start, start + term.size) == term }
}

private class Score {
    var words = 0
    var rawEdits = 0
    var processedEdits = 0
    var terms = 0
    var rawMisses = 0
    var processedMisses = 0
    val latencies = mutableListOf<Long>()

    fun add(prompt: BaselinePrompt, raw: String, processed: String, latency: Long) {
        val reference = VoiceBaseline.words(prompt.reference)
        val before = VoiceBaseline.words(raw)
        val after = VoiceBaseline.words(processed)
        val term = VoiceBaseline.words(prompt.term)
        words += reference.size
        rawEdits += VoiceBaseline.distance(reference, before)
        processedEdits += VoiceBaseline.distance(reference, after)
        if (term.isNotEmpty()) {
            terms++
            if (!VoiceBaseline.containsTerm(before, term)) rawMisses++
            if (!VoiceBaseline.containsTerm(after, term)) processedMisses++
        }
        latencies += latency
    }

    fun line(name: String): String {
        val median = latencies.sorted()[latencies.size / 2]
        return String.format(Locale.ROOT,
            "%s · %d clips, raw WER %.1f%%, processed WER %.1f%%, term misses %d → %d of %d, median %.2f s",
            name, latencies.size, 100.0 * rawEdits / words, 100.0 * processedEdits / words,
            rawMisses, processedMisses, terms, median / 1e9)
    }
}

internal fun runVoiceBaseline(
    context: Context, tree: Uri, checkpoint: () -> Unit,
    candidate: File? = null, candidateHash: String? = null, onProgress: (Int) -> Unit,
): String {
    val resolver = context.contentResolver
    val root = DocumentsContract.getTreeDocumentId(tree)
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
    val clips = mutableMapOf<String, Uri>()
    var refs: Uri? = null
    resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)
        ?.use { cursor ->
            while (cursor.moveToNext()) {
                checkpoint()
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2) ?: continue
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                if (name == "refs.tsv") refs = uri
                else if (name.substringAfterLast('.').lowercase(Locale.ROOT) in setOf("wav", "m4a", "ogg", "mp3", "aac", "flac")) {
                    val id = name.substringBeforeLast('.')
                    if (clips.put(id, uri) != null) throw IOException("Two audio files share the same ID.")
                }
            }
        } ?: throw IOException("Could not read the selected folder.")
    val referenceUri = refs ?: throw IOException("Choose the folder containing refs.tsv and the audio clips.")
    val bytes = resolver.openInputStream(referenceUri)?.use {
        val buffer = ByteArray(256 * 1024 + 1)
        var used = 0
        while (used < buffer.size) {
            val n = it.read(buffer, used, buffer.size - used)
            if (n <= 0) break
            used += n
        }
        if (used == buffer.size) throw IOException("refs.tsv is too large.")
        buffer.copyOf(used)
    } ?: throw IOException("Could not open refs.tsv.")
    val prompts = VoiceBaseline.parse(bytes.toString(Charsets.UTF_8))
    if (prompts.any { it.id !in clips }) throw IOException("At least one reference ID has no matching audio file.")

    val digest = MessageDigest.getInstance("SHA-256").apply { update(bytes) }
    val seenAudio = mutableSetOf<String>()
    val options = Personalization.options(context)
    val rules = if (options.vocabulary) Personalization.records(context).rules.filter { it.enabled } else emptyList()
    val settings = MessageDigest.getInstance("SHA-256").apply {
        update(options.toString().toByteArray())
        rules.forEach {
            update(it.heard.toByteArray())
            update(0)
            update(it.preferred.toByteArray())
            update(0)
        }
    }.digest().hex()
    val directory = ModelStore(File(context.noBackupFilesDir, "models")).verifiedDirectory(checkpoint)
    val scores = VoiceBaseline.groups.associateWith { Score() }
    val total = Score()
    val stockLive = Score()
    val candidateLive = Score()
    val candidateFile = Score()
    val decoder = DecoderSettings()
    if (candidate != null) {
        val silence = FloatArray(16000)
        if (TinyAsr.transcribe(directory, silence, candidate).isNotBlank() ||
            replaySpeech(directory, candidate, decoder, silence, checkpoint).first.isNotBlank()
        ) throw IOException("Candidate returned text for silence.")
    }
    prompts.forEachIndexed { index, prompt ->
        checkpoint()
        onProgress(index + 1)
        val samples = SavedAudio.read(context, clips.getValue(prompt.id), checkpoint)
        val clipDigest = MessageDigest.getInstance("SHA-256")
        for (sample in samples) {
            val bits = sample.toRawBits()
            for (shift in 0..24 step 8) clipDigest.update((bits ushr shift).toByte())
        }
        val fingerprint = clipDigest.digest()
        if (!seenAudio.add(fingerprint.hex())) throw IOException("Two baseline IDs contain the same audio.")
        digest.update(fingerprint)
        val start = SystemClock.elapsedRealtimeNanos()
        val raw = TinyAsr.transcribe(directory, samples)
        val latency = SystemClock.elapsedRealtimeNanos() - start
        val processed = TranscriptEditing.edit(raw, options, rules).processed
        scores.getValue(prompt.group).add(prompt, raw, processed, latency)
        total.add(prompt, raw, processed, latency)
        if (candidate != null) {
            val started = SystemClock.elapsedRealtimeNanos()
            val file = TinyAsr.transcribe(directory, samples, candidate)
            candidateFile.add(prompt, file, file, SystemClock.elapsedRealtimeNanos() - started)
            val (stock, stockNanos) = replaySpeech(directory, null, decoder, samples, checkpoint)
            stockLive.add(prompt, stock, stock, stockNanos)
            val (tuned, tunedNanos) = replaySpeech(directory, candidate, decoder, samples, checkpoint)
            candidateLive.add(prompt, tuned, tuned, tunedNanos)
        }
    }
    return buildString {
        appendLine("Indian English baseline · TinyASR stock ${StockPack.revision.take(12)}")
        appendLine("English file decoding · beam 4 · time includes model load")
        appendLine(total.line("All clips"))
        for ((name, score) in scores) appendLine(score.line(name))
        appendLine("Frozen corpus SHA-256 ${digest.digest().hex()}")
        appendLine("Cleanup and vocabulary settings SHA-256 $settings")
        if (candidateHash != null) {
            appendLine()
            appendLine("Held-out comparison · candidate SHA-256 $candidateHash")
            appendLine("Streaming replay · ${decoder.threads} thread, beam ${decoder.beam} · decode time excludes load")
            appendLine(candidateFile.line("Candidate file"))
            appendLine(stockLive.line("Stock streaming"))
            appendLine(candidateLive.line("Candidate streaming"))
            val change = if (stockLive.rawEdits == 0) null
                else 100.0 * (stockLive.rawEdits - candidateLive.rawEdits) / stockLive.rawEdits
            val passes = change != null && change >= 10 && candidateFile.rawEdits <= total.rawEdits
            appendLine(if (change == null) "Stock streaming WER is zero." else
                String.format(Locale.ROOT, "Relative streaming WER reduction %.1f%%", change))
            appendLine(if (passes) "Accuracy targets met." else "Accuracy targets unmet.")
            append("M6 performance and microphone checks are separate. Dictation uses stock.")
        }
    }
}

private fun replaySpeech(
    directory: File, model: File?, settings: DecoderSettings, samples: FloatArray, checkpoint: () -> Unit,
): Pair<String, Long> {
    checkpoint()
    val session = TinyAsr.openLive(directory, settings, model ?: File(directory, StockPack.english.name), measured = false)
    return session.use {
        val start = SystemClock.elapsedRealtimeNanos()
        for (offset in samples.indices step 1600) {
            checkpoint()
            val pcm = ShortArray(minOf(1600, samples.size - offset)) { index ->
                (samples[offset + index] * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
            }
            session.push(pcm)
        }
        session.finish() to (SystemClock.elapsedRealtimeNanos() - start)
    }
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
