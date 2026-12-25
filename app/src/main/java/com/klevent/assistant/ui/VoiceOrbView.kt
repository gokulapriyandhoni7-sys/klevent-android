package com.klevent.assistant.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class VoiceOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class OrbMode {
        IDLE,
        LISTENING,
        THINKING,
        RUNNING
    }

    private var mode: OrbMode = OrbMode.IDLE
    private var targetLevel: Float = 0f
    private var smoothLevel: Float = 0f
    private var startTime: Long = SystemClock.uptimeMillis()

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#08211E")
    }
    private val arcRect = RectF()

    fun setOrbMode(newMode: OrbMode) {
        mode = newMode
        invalidate()
    }

    fun setAudioLevel(normalized: Float) {
        targetLevel = normalized.coerceIn(0f, 1f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val minDim = minOf(width, height).toFloat()
        if (minDim <= 0f) return

        val elapsedSec = (SystemClock.uptimeMillis() - startTime) / 1000f
        smoothLevel += (targetLevel - smoothLevel) * 0.22f

        val baseRadius = minDim * 0.29f
        val pulse = when (mode) {
            OrbMode.IDLE -> sin(elapsedSec * 1.9f) * 0.025f
            OrbMode.LISTENING -> 0.04f + smoothLevel * 0.14f + sin(elapsedSec * 7f) * 0.02f
            OrbMode.THINKING -> 0.03f + sin(elapsedSec * 4.2f) * 0.025f
            OrbMode.RUNNING -> 0.05f + sin(elapsedSec * 5.2f) * 0.03f
        }
        val coreRadius = baseRadius * (1f + pulse)

        val primaryColor = when (mode) {
            OrbMode.IDLE -> Color.parseColor("#2DD4BF")
            OrbMode.LISTENING -> Color.parseColor("#38BDF8")
            OrbMode.THINKING -> Color.parseColor("#F59E0B")
            OrbMode.RUNNING -> Color.parseColor("#34D399")
        }
        val secondaryColor = when (mode) {
            OrbMode.IDLE -> Color.parseColor("#0D9488")
            OrbMode.LISTENING -> Color.parseColor("#2DD4BF")
            OrbMode.THINKING -> Color.parseColor("#FB923C")
            OrbMode.RUNNING -> Color.parseColor("#10B981")
        }

        // Ambient soft glow
        val glowRadius = minDim * (0.44f + if (mode == OrbMode.LISTENING) smoothLevel * 0.06f else 0f)
        glowPaint.shader = RadialGradient(
            cx, cy, glowRadius,
            intArrayOf(
                Color.argb(if (mode == OrbMode.LISTENING) 92 else 58, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor)),
                Color.argb(0, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
            ),
            floatArrayOf(0.25f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        // Outer concentric orbital ring
        val outerR = minDim * 0.40f
        ringPaint.color = Color.argb(55, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
        ringPaint.strokeWidth = minDim * 0.012f
        canvas.drawCircle(cx, cy, outerR, ringPaint)

        // Animated arc when thinking/running or acoustic ring when listening
        if (mode == OrbMode.THINKING || mode == OrbMode.RUNNING) {
            val sweepStart = (elapsedSec * (if (mode == OrbMode.RUNNING) 190f else 140f)) % 360f
            arcRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
            ringPaint.color = primaryColor
            ringPaint.strokeWidth = minDim * 0.022f
            canvas.drawArc(arcRect, sweepStart, 105f, false, ringPaint)
            canvas.drawArc(arcRect, sweepStart + 180f, 60f, false, ringPaint)
        } else if (mode == OrbMode.LISTENING) {
            val barCount = 24
            ringPaint.color = primaryColor
            ringPaint.strokeWidth = minDim * 0.016f
            for (i in 0 until barCount) {
                val angle = (i.toFloat() / barCount) * 2.0 * PI
                val wave = (0.5f + 0.5f * sin(elapsedSec * 9f + i * 0.65f))
                val barLen = minDim * (0.02f + (smoothLevel * 0.075f + 0.015f) * wave)
                val r0 = baseRadius * 1.18f
                val r1 = r0 + barLen
                canvas.drawLine(
                    cx + (cos(angle) * r0).toFloat(),
                    cy + (sin(angle) * r0).toFloat(),
                    cx + (cos(angle) * r1).toFloat(),
                    cy + (sin(angle) * r1).toFloat(),
                    ringPaint
                )
            }
        }

        // Tactile core disc
        corePaint.shader = RadialGradient(
            cx - coreRadius * 0.25f,
            cy - coreRadius * 0.25f,
            coreRadius * 1.3f,
            intArrayOf(primaryColor, secondaryColor),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, coreRadius, corePaint)

        // Stylized geometric microphone wave mark inside orb
        val stroke = minDim * 0.024f
        glyphPaint.strokeWidth = stroke
        val bw = coreRadius * 0.19f
        val barHeights = floatArrayOf(0.28f, 0.52f, 0.72f, 0.50f, 0.26f)
        for (idx in barHeights.indices) {
            val offset = (idx - 2) * bw * 1.25f
            val dynamicBoost = if (mode == OrbMode.LISTENING) {
                0.75f + smoothLevel * 0.55f + 0.2f * sin(elapsedSec * 12f + idx)
            } else {
                1f + 0.08f * sin(elapsedSec * 3f + idx * 0.9f)
            }
            val halfH = (coreRadius * 0.44f * barHeights[idx] * dynamicBoost).coerceAtMost(coreRadius * 0.58f)
            canvas.drawLine(cx + offset, cy - halfH, cx + offset, cy + halfH, glyphPaint)
        }

        postInvalidateOnAnimation()
    }
}
