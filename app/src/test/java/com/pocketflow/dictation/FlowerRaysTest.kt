package com.pocketflow.dictation

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlowerRaysTest {
    @Test fun recordingRaysRespondToSpeechAndStayInsideTheOverlay() {
        for (size in listOf(48, 72)) {
            for (background in listOf(Color.WHITE, 0xff142318.toInt())) {
                checkRays(size, background, 0, expected = 3)
                checkRays(size, background, 970, expected = 5)
                checkRays(size, background, 4000, expected = 7)
            }
        }
    }

    @Test fun recordingShowsStaticRaysWithAnimationsDisabled() {
        ReflectionHelpers.callStaticMethod<Unit>(
            ValueAnimator::class.java, "setDurationScale",
            ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, 0f),
        )
        try {
            checkRays(48, Color.WHITE, 4000, expected = 3)
        } finally {
            ReflectionHelpers.callStaticMethod<Unit>(
                ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, 1f),
            )
        }
    }

    private fun checkRays(size: Int, background: Int, pcm: Short, expected: Int) {
        val previous = FlowerLevel.amplitude
        try {
            FlowerLevel.sample(shortArrayOf(pcm, pcm), 0, 2)
            val flower = FlowerView(RuntimeEnvironment.getApplication(), RecordingStage.LISTENING)
            flower.layout(0, 0, size, size)
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            repeat(24) {
                bitmap.eraseColor(background)
                flower.draw(canvas)
            }
            // Follow the arc through the middle of each ray and count colored runs.
            var runs = 0
            var previousPixelWasRay = false
            for (step in 0..180) {
                val angle = -PI + PI * step / 180
                val x = ((120 + 92 * cos(angle)) * size / 240).roundToInt()
                val y = ((111 + 92 * sin(angle)) * size / 240).roundToInt()
                val colored = bitmap.getPixel(x, y) != background
                if (colored && !previousPixelWasRay) runs++
                previousPixelWasRay = colored
            }
            assertEquals("$size px, PCM $pcm", expected, runs)
            assertTrue((0 until size).all { bitmap.getPixel(it, 0) == background })
            assertTrue((0 until size).all {
                bitmap.getPixel(0, it) == background && bitmap.getPixel(size - 1, it) == background
            })
        } finally {
            FlowerLevel.amplitude = previous
        }
    }
}
