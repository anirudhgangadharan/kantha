package com.pocketflow.dictation

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceBaselineTest {
    @Test
    fun scoresWordEditsAndTermsWithoutStrippingDigits() {
        val expected = VoiceBaseline.words("Pune has 2 trains.")
        val actual = VoiceBaseline.words("pune has three extra trains")
        assertEquals(listOf("pune", "has", "2", "trains"), expected)
        assertEquals(2, VoiceBaseline.distance(expected, actual))
        assertEquals(4, VoiceBaseline.distance(expected, emptyList()))
        assertTrue(VoiceBaseline.containsTerm(actual, listOf("extra", "trains")))
        assertFalse(VoiceBaseline.containsTerm(actual, listOf("two", "trains")))
    }

    @Test
    fun enforcesFrozenGroupCountsAndUniqueIds() {
        val content = buildString {
            appendLine("id\tgroup\treference\tterm")
            for ((groupIndex, group) in VoiceBaseline.groups.withIndex()) {
                for (index in 1..25) appendLine("${groupIndex}_$index\t$group\tA synthetic fixture.\tfixture")
            }
        }
        assertEquals(100, VoiceBaseline.parse(content).size)
        assertEquals(100, VoiceBaseline.parse(content.replace("\tfixture\n", "\t\n")).size)
        assertThrows(IOException::class.java) { VoiceBaseline.parse(content.substringBefore("\n3_25")) }
        assertThrows(IOException::class.java) { VoiceBaseline.parse(content.replace("3_25\t", "3_24\t")) }
    }
}
