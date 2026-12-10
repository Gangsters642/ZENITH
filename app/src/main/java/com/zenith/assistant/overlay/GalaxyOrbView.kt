package com.zenith.assistant.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

class GalaxyOrbView(context: Context) : View(context) {

    private data class GalaxyDot(
        val orbitFraction: Float,
        val baseAngleDeg: Float,
        val speedMultiplier: Float,
        val radiusDp: Float,
        val color: Int
    )

    private val density = resources.displayMetrics.density
    private var phaseDeg = 0f
    private var pulsePhase = 0f
    private var visualState: String = "IDLE" // IDLE, LISTENING, THINKING, SPEAKING

    private val ringMatrix = Matrix()
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val galaxyRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
    }
    private val innerSwirlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }
    private val dotHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotCorePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coreGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
    }

    private var cachedSize = 0
    private var sweepPrimary: SweepGradient? = null
    private var sweepSecondary: SweepGradient? = null

    private val dots = listOf(
        GalaxyDot(0.28f, 0f, 1.8f, 2.5f, Color.parseColor("#00F5FF")),
        GalaxyDot(0.35f, 72f, -1.5f, 2.2f, Color.parseColor("#9D4EDD")),
        GalaxyDot(0.42f, 145f, 2.1f, 2.8f, Color.parseColor("#2979FF")),
        GalaxyDot(0.31f, 215f, -2.0f, 2.0f, Color.parseColor("#FF2E93")),
        GalaxyDot(0.48f, 290f, 1.4f, 2.4f, Color.parseColor("#1EE6A8")),
        GalaxyDot(0.56f, 25f, -1.7f, 2.6f, Color.parseColor("#00E5FF")),
        GalaxyDot(0.62f, 95f, 1.3f, 2.1f, Color.parseColor("#B5179E")),
        GalaxyDot(0.52f, 175f, 2.4f, 1.9f, Color.parseColor("#4CC9F0")),
        GalaxyDot(0.66f, 240f, -1.2f, 2.5f, Color.parseColor("#7209B7")),
        GalaxyDot(0.58f, 320f, 1.9f, 2.2f, Color.parseColor("#FF6B9D")),
        GalaxyDot(0.73f, 50f, 1.1f, 2.0f, Color.parseColor("#3A86FF")),
        GalaxyDot(0.76f, 130f, -1.4f, 2.3f, Color.parseColor("#00F5D4")),
        GalaxyDot(0.70f, 205f, 1.6f, 1.8f, Color.parseColor("#C77DFF")),
        GalaxyDot(0.78f, 275f, -1.1f, 2.1f, Color.parseColor("#00BBF9")),
        GalaxyDot(0.64f, 350f, -2.2f, 1.9f, Color.parseColor("#F72585")),
        GalaxyDot(0.44f, 110f, 2.6f, 1.7f, Color.parseColor("#80FFDB"))
    )

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 4200L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            val speedBoost = when (visualState) {
                "LISTENING" -> 1.85f
                "THINKING" -> 2.4f
                "SPEAKING" -> 1.55f
                else -> 1.0f
            }
            phaseDeg = (phaseDeg + 1.45f * speedBoost) % 360f
            pulsePhase = (pulsePhase + 0.08f * speedBoost) % (Math.PI.toFloat() * 2f)
            invalidate()
        }
    }

    fun setVisualState(newState: String) {
        if (visualState != newState) {
            visualState = newState
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height)
        if (size <= 0) return

        val cx = width / 2f
        val cy = height / 2f
        val orbRadius = size * 0.39f
        val pulse = 0.5f + 0.5f * sin(pulsePhase.toDouble()).toFloat()

        if (cachedSize != size) {
            cachedSize = size
            sweepPrimary = SweepGradient(
                cx, cy,
                intArrayOf(
                    Color.parseColor("#00F5FF"),
                    Color.parseColor("#2979FF"),
                    Color.parseColor("#9D4EDD"),
                    Color.parseColor("#FF2E93"),
                    Color.parseColor("#1EE6A8"),
                    Color.parseColor("#00F5FF")
                ),
                null
            )
            sweepSecondary = SweepGradient(
                cx, cy,
                intArrayOf(
                    Color.parseColor("#8000F5FF"),
                    Color.parseColor("#809D4EDD"),
                    Color.parseColor("#80FF2E93"),
                    Color.parseColor("#8000F5FF")
                ),
                null
            )
            bodyPaint.shader = RadialGradient(
                cx - orbRadius * 0.28f,
                cy - orbRadius * 0.28f,
                orbRadius * 1.35f,
                intArrayOf(
                    Color.parseColor("#1E2949"),
                    Color.parseColor("#0E1529"),
                    Color.parseColor("#070B16")
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            rimHighlightPaint.shader = RadialGradient(
                cx - orbRadius * 0.45f,
                cy - orbRadius * 0.45f,
                orbRadius * 1.5f,
                intArrayOf(Color.parseColor("#66A9D6FF"), Color.parseColor("#18000000")),
                null,
                Shader.TileMode.CLAMP
            )
        }

        // 1. Dynamic outer aura glow
        val auraColor = when (visualState) {
            "LISTENING" -> Color.parseColor("#00F5D4")
            "THINKING" -> Color.parseColor("#9D4EDD")
            "SPEAKING" -> Color.parseColor("#FF2E93")
            else -> Color.parseColor("#2979FF")
        }
        val auraRadius = orbRadius * (1.22f + 0.08f * pulse)
        auraPaint.shader = RadialGradient(
            cx, cy, auraRadius,
            intArrayOf(
                Color.argb((115 + (45 * pulse)).toInt(), Color.red(auraColor), Color.green(auraColor), Color.blue(auraColor)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, auraRadius, auraPaint)

        // 2. Listening / Speaking expanding energy ripple
        if (visualState == "LISTENING" || visualState == "SPEAKING") {
            val rippleR = orbRadius * (1.02f + 0.24f * pulse)
            wavePaint.color = Color.argb(((1f - pulse) * 190).toInt().coerceIn(0, 255), Color.red(auraColor), Color.green(auraColor), Color.blue(auraColor))
            canvas.drawCircle(cx, cy, rippleR, wavePaint)
        }

        // 3. Dark Soft Neumorphic circular core body
        canvas.drawCircle(cx, cy, orbRadius, bodyPaint)
        canvas.drawCircle(cx, cy, orbRadius - density, rimHighlightPaint)

        // 4. Rotating outer & counter-rotating inner galaxy plasma rings
        sweepPrimary?.let { shader ->
            ringMatrix.setRotate(phaseDeg, cx, cy)
            shader.setLocalMatrix(ringMatrix)
            galaxyRingPaint.shader = shader
            canvas.drawCircle(cx, cy, orbRadius * 0.90f, galaxyRingPaint)
        }
        sweepSecondary?.let { shader ->
            ringMatrix.setRotate(-phaseDeg * 1.4f, cx, cy)
            shader.setLocalMatrix(ringMatrix)
            innerSwirlPaint.shader = shader
            canvas.drawCircle(cx, cy, orbRadius * 0.60f, innerSwirlPaint)
        }

        // 5. Orbiting colorful anti-gravity galaxy dots
        val wobble = sin(pulsePhase.toDouble()).toFloat() * 0.05f
        for (dot in dots) {
            val angleRad = Math.toRadians((dot.baseAngleDeg + phaseDeg * dot.speedMultiplier).toDouble())
            val r = orbRadius * (dot.orbitFraction + wobble)
            val dx = cx + (r * cos(angleRad)).toFloat()
            val dy = cy + (r * sin(angleRad)).toFloat()
            val dotPx = dot.radiusDp * density * (0.88f + 0.22f * pulse)

            dotHaloPaint.color = Color.argb(95, Color.red(dot.color), Color.green(dot.color), Color.blue(dot.color))
            canvas.drawCircle(dx, dy, dotPx * 2.1f, dotHaloPaint)

            dotCorePaint.color = dot.color
            canvas.drawCircle(dx, dy, dotPx, dotCorePaint)
        }

        // 6. Luminous center core
        val coreR = orbRadius * (0.20f + 0.06f * pulse)
        coreGlowPaint.shader = RadialGradient(
            cx, cy, coreR * 2.0f,
            intArrayOf(Color.WHITE, auraColor, Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, coreR * 2.0f, coreGlowPaint)
    }
}
