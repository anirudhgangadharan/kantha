package com.pocketflow.dictation

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TrainingExportTest {
    private val manifest = "id\tsplit\tsession\tprompt\tfile\ttext\n" +
        "one\ttrain\ts1\tp1\tone.wav\tFirst synthetic fixture.\n" +
        "two\tdev\ts2\tp2\ttwo.wav\tSecond synthetic fixture.\n" +
        "three\ttest\ts3\tp3\tthree.wav\tThird synthetic fixture.\n"

    @Test
    fun acceptsDisjointPairsAndRejectsSplitLeakage() {
        assertEquals(listOf("train", "dev", "test"), trainingRows(manifest).map { it.split })
        for ((before, after) in listOf(
            "s3" to "s1", "p3" to "p1", "Third synthetic fixture." to "First synthetic fixture!",
            "three.wav" to "../three.wav",
        )) {
            assertThrows(IOException::class.java) { trainingRows(manifest.replace(before, after)) }
        }
    }
}
