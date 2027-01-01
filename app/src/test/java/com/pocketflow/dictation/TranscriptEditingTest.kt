package com.pocketflow.dictation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TranscriptEditingTest {
    @Test
    fun twentyFrozenCasesAndExactUndo() {
        val cases = listOf(
            "hello everyone !" to "Hello everyone!",
            "please check  the file ." to "Please check the file.",
            "um, please leave at 7:30 PM." to "Please leave at 7:30 PM.",
            "the price is 3.14, not 31.4." to "The price is 3.14, not 31.4.",
            "do not remove it." to "Do not remove it.",
            "no, no, no. this matters." to "No, no, no. This matters.",
            "we need uh two copies." to "We need two copies.",
            "yes, erm, we can." to "Yes, we can.",
            "i am ready." to "I am ready.",
            "i'm ready. are you?" to "I'm ready. Are you?",
            "hi, R. K. Narayan." to "Hi, R. K. Narayan.",
            "iPhone and eBay use APIs." to "iPhone and eBay use APIs.",
            "read `npm install` first." to "Read `npm install` first.",
            "the code uses C++ and HTTP/2." to "The code uses C++ and HTTP/2.",
            "call +91 98765 43210." to "Call +91 98765 43210.",
            "we heard \"um, uh\" exactly." to "We heard \"um, uh\" exactly.",
            "uh-huh, yes." to "uh-huh, yes.",
            "check https://example.test/um?q=i now." to "Check https://example.test/um?q=i now.",
            "send to i@example.test." to "Send to i@example.test.",
            "  the number is zero !  " to "The number is zero!",
        )
        assertEquals(20, cases.size)
        cases.forEach { (raw, expected) ->
            val draft = TranscriptEditing.edit(raw, EditOptions(fillers = true))
            assertEquals(raw, expected, draft.processed)
            assertEquals(raw, draft.text(original = true))
        }
    }

    @Test
    fun disablingCleanupPreservesTheOriginalByteForByte() {
        val raw = "  um, i  HAVE 2.5 hours.\n"
        val draft = TranscriptEditing.edit(raw, EditOptions(false, false, false))
        assertEquals(raw, draft.processed)
        assertFalse(draft.changed)
    }

    @Test
    fun twentyApprovedVocabularyTermsUseWholeTermBoundaries() {
        val rules = listOf("pune", "nashik", "kanpur", "mysuru", "kochi", "ranchi", "patna", "bengaluru",
            "vizag", "thane", "git hub", "post gres", "dock er", "cube net ease", "react js", "type script",
            "java script", "air flow", "see sharp", "tiny a s r")
            .zip(listOf("Pune", "Nashik", "Kanpur", "Mysuru", "Kochi", "Ranchi", "Patna", "Bengaluru",
                "Vizag", "Thane", "GitHub", "Postgres", "Docker", "Kubernetes", "React.js", "TypeScript",
                "JavaScript", "Airflow", "C#", "TinyASR"))
            .map { TermRule(it.first, it.second) }
        rules.forEach {
            assertEquals("use ${it.preferred}.", TranscriptEditing.edit("use ${it.heard}.", EditOptions(format = false), rules).processed)
            val near = "x${it.heard}x"
            assertEquals(near, TranscriptEditing.edit(near, EditOptions(format = false), rules).processed)
        }
        assertEquals("use git hub.", TranscriptEditing.edit("use git hub.", EditOptions(false, false, false), rules).processed)
        assertEquals("use git hub.", TranscriptEditing.edit("use git hub.", EditOptions(format = false), rules.drop(11)).processed)
        assertEquals("use Dock Er.", TranscriptEditing.edit("use git hub.", EditOptions(format = false),
            listOf(TermRule("git hub", "Dock Er"), TermRule("dock er", "Docker"))).processed)
    }
    @Test
    fun disabledDictionaryEntryDoesNotChangeDictation() {
        val rule = TermRule("chen eye", "Chennai", enabled = false)
        val options = EditOptions(format = false)
        assertEquals("to chen eye", TranscriptEditing.edit("to chen eye", options, listOf(rule)).processed)
        assertEquals("to Chennai", TranscriptEditing.edit("to chen eye", options, listOf(rule.copy(enabled = true))).processed)
    }
}
