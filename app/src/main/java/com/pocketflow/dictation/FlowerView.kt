package com.pocketflow.dictation

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.Build
import android.os.SystemClock
import android.view.View
import kotlin.math.*

internal object FlowerLevel {
    @Volatile var amplitude = 0f
    fun sample(data: ShortArray, offset: Int, count: Int) {
        var energy = 0.0
        for (i in offset until offset + count) {
            val value = data[i].toInt()
            energy += value * value
        }
        amplitude = ((sqrt(energy / count).toFloat() - 120) / 3500).coerceIn(0f, 1f)
    }
}

internal class FlowerView(context: Context, private val stage: RecordingStage?) : View(context) {
    private val live = stage == RecordingStage.LISTENING
    private val busy = stage == RecordingStage.FINISHING || stage == RecordingStage.OPENING
    private val born = SystemClock.uptimeMillis()
    private var success: Long? = null
    private var level = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }
    private val glow = RadialGradient(96f, 71f, 96f, 0xffffba12.toInt(), 0x00ffba12, Shader.TileMode.CLAMP)
    private val heart = Path().apply {
        moveTo(0f, 15f)
        cubicTo(-34f,-5f,-13f,-25f,0f,-10f)
        cubicTo(13f,-25f,34f,-5f,0f,15f)
    }
    private val idle = BitmapFactory.decodeResource(resources, R.drawable.flower_idle)
    private val awake = BitmapFactory.decodeResource(resources, R.drawable.flower_listening)
    private val box = RectF(0f,0f,192f,192f)

    fun delivered(receipt: TranscriptDelivery?) {
        if (receipt != null && success == null) {
            success = SystemClock.uptimeMillis()
            invalidate()
        }
    }

    private fun drawRays(canvas: Canvas, amplitude: Float, pulse: Float) {
        val strength = sqrt(amplitude)
        val count = when {
            strength < .32f -> 3
            strength < .79f -> 5
            else -> 7
        }
        val endRadius = 98f + 1.5f * strength + .5f * pulse
        repeat(count) { index ->
            val angle = PI * (-.9 + .8 * index / (count - 1))
            val x = cos(angle).toFloat()
            val y = sin(angle).toFloat()
            val startX = 96f + 81f * x
            val startY = 71f + 81f * y
            val endX = 96f + endRadius * x
            val endY = 71f + endRadius * y

            // The outline keeps the rays legible over pale chat backgrounds.
            paint.color = 0xff713600.toInt()
            paint.strokeWidth = 10f
            canvas.drawLine(startX, startY, endX, endY, paint)
            val green = (if (index % 2 == 0) 222 else 184) - (28 * strength).roundToInt()
            paint.color = Color.rgb(255, green, 28)
            paint.alpha = (153 + 102 * strength).roundToInt()
            paint.strokeWidth = 6f
            canvas.drawLine(startX, startY, endX, endY, paint)
        }
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val motion = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
        val elapsed = (now - born).toFloat()
        val pop = success?.let { (now - it) / 700f } ?: 2f
        val happy = pop < 1
        val pulse = if (motion) sin(elapsed / 180f) else 0f
        level += (FlowerLevel.amplitude - level) * .32f
        val canvasState = c.save()
        c.scale(width / 240f, height / 240f)
        c.translate(24f, 40f)
        if (busy || happy) {
            paint.shader = glow
            paint.alpha = (210 + 44 * pulse).toInt()
            c.drawCircle(96f,71f,96f,paint)
            paint.shader = null
        }
        if (live) drawRays(c, if (motion) level else 0f, pulse)
        paint.alpha = 255
        val sprite = if (live || happy) awake else idle
        if (live && motion) {
            // Keep the original head and stem fixed. Pivot each leaf at its base.
            c.save()
            c.clipRect(0f,0f,192f,143f)
            c.drawBitmap(sprite,null,box,paint)
            c.restore()
            c.save()
            c.clipRect(91f,143f,101f,192f)
            c.drawBitmap(sprite,null,box,paint)
            c.restore()
            for (side in listOf(-1,1)) {
                c.save()
                c.rotate(side * (5 + level * 7) * sin(elapsed / 140f + side * .4f),96f,181f)
                if (side < 0) c.clipRect(0f,143f,92f,192f)
                else c.clipRect(100f,143f,192f,192f)
                c.drawBitmap(sprite,null,box,paint)
                c.restore()
            }
        } else c.drawBitmap(sprite,null,box,paint)
        if (happy) {
            c.translate(170f, 12f - if (motion) pop * 32 else 0f)
            val size = if (motion) min(1f,pop*6) else 1f
            c.scale(size,size)
            paint.color = 0xffff6356.toInt()
            if (motion) paint.alpha = min(255, ((1-pop)*850).toInt())
            c.drawPath(heart,paint)
        }
        c.restoreToCount(canvasState)
        if (motion && (live || busy || happy)) postInvalidateDelayed(34)
        else if (happy) postInvalidateDelayed(710)
    }
}
