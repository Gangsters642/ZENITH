package com.zenith.assistant.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Premium Morphic AI Orb for ZENITH's floating assistant.
 * Organic multi-layered translucent glass/neomorphic geometry driven strictly
 * by real application state: IDLE, LISTENING (+ real mic RMS), THINKING, SPEAKING, ERROR.
 */
class MorphicOrbView(context: Context) : View(context) {

    enum class OrbVisualMode {
        IDLE, LISTENING, THINKING, SPEAKING, ERROR
    }

    private var mode: OrbVisualMode = OrbVisualMode.IDLE
    private var targetAudioLevel = 0f
    private var smoothAudioLevel = 0f
    private var lastFrameMs = 0L
    private var phase = 0f

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outerBlobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val innerBlobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val outerPath = Path()
    private val innerPath = Path()

    private var running = false
    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            // Battery-efficient frame pacing: ~30fps in IDLE, ~50fps during active voice states
            val delayMs = if (mode == OrbVisualMode.IDLE) 33L else 20L
            postDelayed(this, delayMs)
        }
    }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun setVisualState(rawState: String) {
        val next = when (rawState.trim().uppercase()) {
            "LISTENING" -> OrbVisualMode.LISTENING
            "THINKING", "PROCESSING" -> OrbVisualMode.THINKING
            "SPEAKING" -> OrbVisualMode.SPEAKING
            "ERROR" -> OrbVisualMode.ERROR
            else -> OrbVisualMode.IDLE
        }
        if (next != mode) {
            mode = next
            if (mode != OrbVisualMode.LISTENING) {
                targetAudioLevel = 0f
            }
            invalidate()
        }
    }

    fun setAudioLevel(level: Float) {
        targetAudioLevel = level.coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        lastFrameMs = SystemClock.uptimeMillis()
        removeCallbacks(frameRunnable)
        post(frameRunnable)
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(frameRunnable)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(1L, 64L)) / 1000f
        lastFrameMs = now

        val speed = when (mode) {
            OrbVisualMode.IDLE -> 1.15f
            OrbVisualMode.LISTENING -> 2.8f + smoothAudioLevel * 2.2f
            OrbVisualMode.THINKING -> 3.6f
            OrbVisualMode.SPEAKING -> 3.1f
            OrbVisualMode.ERROR -> 1.6f
        }
        phase += dt * speed
        smoothAudioLevel += (targetAudioLevel - smoothAudioLevel) * (dt * 12f).coerceAtMost(1f)

        val cx = w / 2f
        val cy = h / 2f
        val maxR = (minOf(w, h) / 2f)
        val baseR = maxR * 0.62f

        val breath = (sin(phase.toDouble()).toFloat() * 0.5f + 0.5f)
        val radiusScale = when (mode) {
            OrbVisualMode.IDLE -> 0.97f + breath * 0.045f
            OrbVisualMode.LISTENING -> 0.98f + smoothAudioLevel * 0.10f + breath * 0.03f
            OrbVisualMode.THINKING -> 0.98f + breath * 0.04f
            OrbVisualMode.SPEAKING -> 0.96f + (sin((phase * 2.3f).toDouble()).toFloat() * 0.5f + 0.5f) * 0.09f
            OrbVisualMode.ERROR -> 0.95f + breath * 0.02f
        }
        val orbR = baseR * radiusScale

        // Palette by state — stays cohesive with ZENITH's light neomorphic blue/violet identity
        val (primaryColor, secondaryColor, haloColor) = when (mode) {
            OrbVisualMode.IDLE -> Triple(
                Color.parseColor("#258BEB"),
                Color.parseColor("#8175E8"),
                Color.parseColor("#55258BEB")
            )
            OrbVisualMode.LISTENING -> Triple(
                Color.parseColor("#1D9BF0"),
                Color.parseColor("#22B887"),
                Color.parseColor("#75258BEB")
            )
            OrbVisualMode.THINKING -> Triple(
                Color.parseColor("#6E64E8"),
                Color.parseColor("#258BEB"),
                Color.parseColor("#708175E8")
            )
            OrbVisualMode.SPEAKING -> Triple(
                Color.parseColor("#258BEB"),
                Color.parseColor("#4BC3F7"),
                Color.parseColor("#7A38BDF8")
            )
            OrbVisualMode.ERROR -> Triple(
                Color.parseColor("#D95B74"),
                Color.parseColor("#9B6B9E"),
                Color.parseColor("#55D95B74")
            )
        }

        // 1. Soft ambient depth halo + subtle bottom-right neomorphic shadow
        shadowPaint.shader = RadialGradient(
            cx + maxR * 0.08f,
            cy + maxR * 0.12f,
            orbR * 1.28f,
            intArrayOf(Color.parseColor("#5A8BA6D6"), Color.TRANSPARENT),
            floatArrayOf(0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx + maxR * 0.06f, cy + maxR * 0.10f, orbR * 1.25f, shadowPaint)

        haloPaint.shader = RadialGradient(
            cx, cy, maxR * 0.98f,
            intArrayOf(haloColor, Color.TRANSPARENT),
            floatArrayOf(0.35f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, maxR * 0.96f, haloPaint)

        // 2. State-specific outer soundwaves / energy rings
        when (mode) {
            OrbVisualMode.LISTENING -> {
                for (i in 0..1) {
                    val p = ((phase * 0.42f + i * 0.5f) % 1f)
                    val ringR = orbR * (1.04f + p * (0.38f + smoothAudioLevel * 0.16f))
                    wavePaint.color = primaryColor
                    wavePaint.alpha = ((1f - p) * (135 + smoothAudioLevel * 95)).toInt().coerceIn(0, 230)
                    wavePaint.strokeWidth = (2.2f + smoothAudioLevel * 1.6f) * resources.displayMetrics.density
                    canvas.drawCircle(cx, cy, ringR.coerceAtMost(maxR * 0.95f), wavePaint)
                }
            }
            OrbVisualMode.THINKING -> {
                canvas.save()
                canvas.rotate((phase * 58f) % 360f, cx, cy)
                rimPaint.shader = SweepGradient(
                    cx, cy,
                    intArrayOf(Color.TRANSPARENT, secondaryColor, primaryColor, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.35f, 0.68f, 1f)
                )
                rimPaint.strokeWidth = 2.6f * resources.displayMetrics.density
                canvas.drawCircle(cx, cy, orbR * 1.15f, rimPaint)
                canvas.restore()
            }
            OrbVisualMode.SPEAKING -> {
                val pulse = (sin((phase * 2.6f).toDouble()).toFloat() * 0.5f + 0.5f)
                wavePaint.color = primaryColor
                wavePaint.alpha = (85 + pulse * 95).toInt()
                wavePaint.strokeWidth = 2.0f * resources.displayMetrics.density
                canvas.drawCircle(cx, cy, orbR * (1.10f + pulse * 0.18f), wavePaint)
            }
            OrbVisualMode.ERROR -> {
                wavePaint.color = primaryColor
                wavePaint.alpha = (65 + breath * 45).toInt()
                wavePaint.strokeWidth = 1.8f * resources.displayMetrics.density
                canvas.drawCircle(cx, cy, orbR * 1.12f, wavePaint)
            }
            OrbVisualMode.IDLE -> Unit
        }

        // 3. Outer organic morphing translucent membrane
        val outerAmp = when (mode) {
            OrbVisualMode.IDLE -> 0.048f
            OrbVisualMode.LISTENING -> 0.065f + smoothAudioLevel * 0.06f
            OrbVisualMode.THINKING -> 0.075f
            OrbVisualMode.SPEAKING -> 0.07f
            OrbVisualMode.ERROR -> 0.035f
        }
        buildMorphicPath(outerPath, cx, cy, orbR, outerAmp, phase, harmonicOffset = 0f)
        outerBlobPaint.shader = LinearGradient(
            cx - orbR, cy - orbR, cx + orbR, cy + orbR,
            intArrayOf(
                Color.parseColor("#F7FAFF"),
                Color.parseColor("#DCEBFF"),
                blendAlpha(primaryColor, 0.58f),
                blendAlpha(secondaryColor, 0.52f)
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(outerPath, outerBlobPaint)

        // 4. Inner luminous core blob (counter-rotating organic fluid)
        buildMorphicPath(innerPath, cx, cy, orbR * 0.76f, outerAmp * 1.15f, -phase * 0.85f, harmonicOffset = 1.4f)
        innerBlobPaint.shader = RadialGradient(
            cx - orbR * 0.22f,
            cy - orbR * 0.22f,
            orbR * 0.95f,
            intArrayOf(
                Color.parseColor("#E6FFFFFF"),
                blendAlpha(primaryColor, 0.78f),
                blendAlpha(secondaryColor, 0.86f)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(innerPath, innerBlobPaint)

        // 5. Crisp top-left glass specular highlight
        specularPaint.shader = RadialGradient(
            cx - orbR * 0.30f,
            cy - orbR * 0.32f,
            orbR * 0.55f,
            intArrayOf(Color.parseColor("#D8FFFFFF"), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx - orbR * 0.24f, cy - orbR * 0.26f, orbR * 0.48f, specularPaint)

        // 6. Subtle internal rhythmic audio bars during LISTENING / SPEAKING
        if (mode == OrbVisualMode.LISTENING || mode == OrbVisualMode.SPEAKING) {
            drawCenterWaveform(canvas, cx, cy, orbR)
        }

        // 7. Delicate frosted glass outer rim
        rimPaint.shader = LinearGradient(
            cx - orbR, cy - orbR, cx + orbR, cy + orbR,
            intArrayOf(Color.parseColor("#E6FFFFFF"), Color.parseColor("#44FFFFFF"), blendAlpha(primaryColor, 0.45f)),
            null,
            Shader.TileMode.CLAMP
        )
        rimPaint.strokeWidth = 1.4f * resources.displayMetrics.density
        canvas.drawPath(outerPath, rimPaint)
    }

    private fun drawCenterWaveform(canvas: Canvas, cx: Float, cy: Float, orbR: Float) {
        val barCount = 5
        val spacing = orbR * 0.20f
        val startX = cx - ((barCount - 1) * spacing) / 2f
        barPaint.color = Color.WHITE
        barPaint.alpha = 230
        barPaint.strokeWidth = 2.4f * resources.displayMetrics.density

        for (i in 0 until barCount) {
            val centerWeight = 1f - kotlin.math.abs(i - 2) * 0.24f
            val wave = if (mode == OrbVisualMode.LISTENING) {
                val live = (0.28f + smoothAudioLevel * 0.72f)
                live * (0.65f + 0.35f * sin((phase * 2.4f + i * 0.9f).toDouble()).toFloat())
            } else {
                0.35f + 0.65f * (sin((phase * 3.2f + i * 1.15f).toDouble()).toFloat() * 0.5f + 0.5f)
            }
            val halfH = (orbR * 0.34f * centerWeight * wave).coerceAtLeast(orbR * 0.07f)
            val x = startX + i * spacing
            canvas.drawLine(x, cy - halfH, x, cy + halfH, barPaint)
        }
    }

    private fun buildMorphicPath(
        outPath: Path,
        cx: Float,
        cy: Float,
        radius: Float,
        amp: Float,
        t: Float,
        harmonicOffset: Float
    ) {
        outPath.reset()
        val steps = 40
        val ptsX = FloatArray(steps)
        val ptsY = FloatArray(steps)

        for (i in 0 until steps) {
            val angle = (i.toDouble() / steps) * (2.0 * PI)
            val n1 = sin(angle * 3.0 + t + harmonicOffset).toFloat()
            val n2 = cos(angle * 2.0 - t * 1.3 + harmonicOffset * 0.7).toFloat()
            val n3 = sin(angle * 5.0 + t * 0.8).toFloat() * 0.35f
            val r = radius * (1f + amp * (n1 * 0.55f + n2 * 0.35f + n3 * 0.25f))
            ptsX[i] = cx + (cos(angle) * r).toFloat()
            ptsY[i] = cy + (sin(angle) * r).toFloat()
        }

        val startMidX = (ptsX[steps - 1] + ptsX[0]) / 2f
        val startMidY = (ptsY[steps - 1] + ptsY[0]) / 2f
        outPath.moveTo(startMidX, startMidY)
        for (i in 0 until steps) {
            val next = (i + 1) % steps
            val midX = (ptsX[i] + ptsX[next]) / 2f
            val midY = (ptsY[i] + ptsY[next]) / 2f
            outPath.quadTo(ptsX[i], ptsY[i], midX, midY)
        }
        outPath.close()
    }

    private fun blendAlpha(color: Int, alphaFraction: Float): Int {
        val a = (255 * alphaFraction).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}
