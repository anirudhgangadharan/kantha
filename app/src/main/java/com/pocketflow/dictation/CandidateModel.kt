package com.pocketflow.dictation

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

internal data class CandidateArchive(
    val sha256: String,
    val maxBytes: Long = 64L * 1024 * 1024,
) {
    init {
        require(sha256.matches(Regex("[a-fA-F0-9]{64}"))) { "Enter the candidate archive's 64-character SHA-256." }
    }

    // Keep the verified candidate outside the installed model directory and remove it after use.
    fun <T> withModel(
        scratch: File,
        open: () -> InputStream,
        checkpoint: () -> Unit,
        evaluate: (File) -> T,
    ): T {
        if (scratch.usableSpace < maxBytes * 2) throw IOException("Allow 128 MiB of free space for model comparison.")
        val archive = File.createTempFile("candidate-", ".gz", scratch)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(open(), digest).use { input ->
                archive.outputStream().buffered().use { output -> copyBounded(input, output, checkpoint) }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(sha256, ignoreCase = true)) throw IOException("Candidate SHA-256 mismatch.")
            val model = File.createTempFile("candidate-", ".tzf", scratch)
            try {
                GZIPInputStream(archive.inputStream().buffered()).use { input ->
                    model.outputStream().buffered().use { output -> copyBounded(input, output, checkpoint) }
                }
                checkpoint()
                return evaluate(model)
            } finally {
                model.delete()
            }
        } finally {
            archive.delete()
        }
    }

    private fun copyBounded(input: InputStream, output: OutputStream, checkpoint: () -> Unit) {
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            checkpoint()
            val n = input.read(buffer)
            if (n == -1) break
            size += n
            if (size > maxBytes) throw IOException("Candidate exceeds the model size limit.")
            output.write(buffer, 0, n)
        }
        if (size == 0L) throw IOException("Candidate file is empty.")
    }
}
