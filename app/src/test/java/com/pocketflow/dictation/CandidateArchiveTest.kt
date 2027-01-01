package com.pocketflow.dictation

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CandidateArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun stagesVerifiedBytesAndCleansUpOnReturnOrCancellation() {
        val scratch = temp.newFolder()
        val model = "placeholder model".toByteArray()
        val compressed = gzip(model)
        val archive = CandidateArchive(hash(compressed))
        val result = archive.withModel(scratch, { compressed.inputStream() }, {}) {
            assertArrayEquals(model, it.readBytes())
            42
        }
        assertEquals(42, result)
        assertTrue(scratch.listFiles()!!.isEmpty())
        assertThrows(CancellationException::class.java) {
            archive.withModel(scratch, { compressed.inputStream() }, {}) { throw CancellationException() }
        }
        assertTrue(scratch.listFiles()!!.isEmpty())
    }

    @Test
    fun rejectsHashMismatchAndOversizedExpansionWithoutTouchingStock() {
        val scratch = temp.newFolder()
        val stock = temp.newFolder()
        val stockFile = File(stock, StockPack.english.name).apply { writeText("stock fixture") }
        val compressed = gzip(ByteArray(256))
        for (archive in listOf(CandidateArchive("0".repeat(64)), CandidateArchive(hash(compressed), 64))) {
            assertThrows(IOException::class.java) {
                archive.withModel(scratch, { compressed.inputStream() }, {}) { error("Invalid model was opened") }
            }
            assertTrue(scratch.listFiles()!!.isEmpty())
            assertEquals("stock fixture", stockFile.readText())
        }
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private fun gzip(bytes: ByteArray): ByteArray {
        val buffer = ByteArrayOutputStream()
        GZIPOutputStream(buffer).use { it.write(bytes) }
        return buffer.toByteArray()
    }
}
