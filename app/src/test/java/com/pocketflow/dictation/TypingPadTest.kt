package com.pocketflow.dictation

import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TypingPadTest {
    @Test
    fun entersLettersShiftSymbolsSpaceAndBackspace() {
        val text = StringBuilder()
        val pad = TypingPad(RuntimeEnvironment.getApplication(), { text.append(it); true },
            { if (text.isNotEmpty()) text.deleteCharAt(text.length - 1) })
        fun tap(label: String) {
            val key = descendants(pad).single { it.contentDescription == label }
            assertTrue(key.performClick())
        }

        tap("Shift")
        tap("H")
        tap("i")
        tap("Space")
        tap("Letters and symbols")
        tap("7")
        tap("8")
        tap("Backspace")
        tap("Letters and symbols")
        tap("Period")
        assertEquals("Hi 7.", text.toString())
    }

    private fun descendants(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) for (index in 0 until root.childCount) {
            yieldAll(descendants(root.getChildAt(index)))
        }
    }
}
