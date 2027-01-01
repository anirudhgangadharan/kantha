package com.pocketflow.dictation

import org.junit.Assert.assertEquals
import org.junit.Test

class FlowerLevelTest {
    @Test fun onlyNewSamplesDriveTheFlower() {
        val buffer = shortArrayOf(Short.MIN_VALUE, 0, 100, -1870, 1870)
        FlowerLevel.sample(buffer, 1, 2)
        assertEquals(0f, FlowerLevel.amplitude, 0f)
        FlowerLevel.sample(buffer, 3, 2)
        assertEquals(.5f, FlowerLevel.amplitude, .001f)
        FlowerLevel.sample(buffer, 0, 1)
        assertEquals(1f, FlowerLevel.amplitude, 0f)
    }
}
