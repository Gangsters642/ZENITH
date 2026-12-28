package com.zenith.assistant.overlay

import android.animation.ValueAnimator
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.TextView
import com.zenith.assistant.voice.ZenithWakeWordService
import com.zenith.assistant.web.ZenithLiveAgentBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

class ZenithFloatingBubbleService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var orbView: MorphicOrbView
    private lateinit var orbParams: WindowManager.LayoutParams

    private var closeView: CloseDropTargetView? = null
    private var closeParams: WindowManager.LayoutParams? = null
    private var closeShowing = false
    private var isOverCloseZone = false
    private var hudContainer: LinearLayout? = null
    private var hudTagView: TextView? = null
    private var hudPillView: TextView? = null
    private val hudHandler = Handler(Looper.getMainLooper())
    private var hudRollRunnable: Runnable? = null
    private var hudPillParams: WindowManager.LayoutParams? = null
    private var hudShowing = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val density get() = resources.displayMetrics.density
    private val screenWidth get() = resources.displayMetrics.widthPixels
    private val screenHeight get() = resources.displayMetrics.heightPixels

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!_isRunning.value) {
            setupOverlay()
            _isRunning.value = true
        }
        return START_STICKY
    }

    private fun setupOverlay() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        // Medium-sized clean circular orb (72dp canvas with 56dp glowing orb inside)
        val orbSizePx = (72 * density).toInt()
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        orbParams = WindowManager.LayoutParams(
            orbSizePx,
            orbSizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth - orbSizePx - (8 * density).toInt()
            y = (screenHeight * 0.34f).toInt()
        }

        orbView = MorphicOrbView(this)
        setupTouchListener(orbSizePx)
        runCatching { windowManager.addView(orbView, orbParams) }

        // Prepare center-bottom Close ("X") drop zone
        val closeSizePx = (74 * density).toInt()
        closeParams = WindowManager.LayoutParams(
            closeSizePx,
            closeSizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (48 * density).toInt()
        }
        closeView = CloseDropTargetView(this)

        // Prepare VIP 2-Line Rolling Teleprompter HUD Pill
        hudPillParams = WindowManager.LayoutParams(
            (screenWidth * 0.86f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (38 * density).toInt()
        }

        val hPad = (16 * density).toInt()
        val vPad = (10 * density).toInt()

        hudTagView = TextView(this).apply {
            setTextColor(Color.parseColor("#258BEB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            maxLines = 1
        }

        hudPillView = TextView(this).apply {
            setTextColor(Color.parseColor("#142B59"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            minLines = 1
            maxLines = 2
            setLineSpacing(2.5f * density, 1.0f)
        }

        hudContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, vPad, hPad, vPad)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#F4F3F6FF"), Color.parseColor("#F4E7EFFF"))
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20 * density
                setStroke((1.5f * density).toInt(), Color.parseColor("#CCFFFFFF"))
            }
            addView(hudTagView)
            addView(hudPillView)
        }

        scope.launch {
            ZenithLiveAgentBus.hudPillState.collect { st ->
                if (st.text.isBlank()) hideHudPill() else showOrUpdateHudPill(st.tag, st.text, st.isLiveStream)
            }
        }

        // Sync animation dynamically with live ZENITH Voice Agent state
        scope.launch {
            ZenithWakeWordService.liveVisualState.collect { st ->
                orbView.setVisualState(st)
            }
        }

        scope.launch {
            ZenithWakeWordService.liveAudioLevel.collect { lvl ->
                orbView.setAudioLevel(lvl)
            }
        }
    }

    private fun setupTouchListener(orbSizePx: Int) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var downTime = 0L
        var isDragging = false
        val touchSlopPx = 10 * density

        orbView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = orbParams.x
                    initialY = orbParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    downTime = System.currentTimeMillis()
                    isDragging = false
                    isOverCloseZone = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY
                    if (!isDragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlopPx) {
                        isDragging = true
                        showCloseTarget()
                    }
                    if (isDragging) {
                        val newX = (initialX + dx.toInt()).coerceIn(0, screenWidth - orbSizePx)
                        val newY = (initialY + dy.toInt()).coerceIn((24 * density).toInt(), screenHeight - orbSizePx - (16 * density).toInt())
                        orbParams.x = newX
                        orbParams.y = newY
                        runCatching { windowManager.updateViewLayout(orbView, orbParams) }

                        val bubbleCx = newX + orbSizePx / 2f
                        val bubbleCy = newY + orbSizePx / 2f
                        val closeCx = screenWidth / 2f
                        val closeCy = screenHeight - (48 * density) - (37 * density)
                        val dist = hypot((bubbleCx - closeCx).toDouble(), (bubbleCy - closeCy).toDouble())
                        val nowOver = dist < (86 * density)
                        if (nowOver != isOverCloseZone) {
                            isOverCloseZone = nowOver
                            closeView?.setHighlighted(nowOver)
                            if (nowOver) v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val elapsed = System.currentTimeMillis() - downTime
                    if (!isDragging && elapsed < 350L) {
                        // Single Tap -> Instant hands-free command listening!
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onBubbleTapped()
                    } else if (isDragging) {
                        hideCloseTarget()
        hideHudPill()
                        if (isOverCloseZone) {
                            stopSelf()
                        } else {
                            snapToNearestEdge(orbSizePx)
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun onBubbleTapped() {
        ZenithWakeWordService.triggerInstantListen(this)
    }

    private fun snapToNearestEdge(orbSizePx: Int) {
        val margin = (8 * density).toInt()
        val startX = orbParams.x
        val targetX = if (startX + orbSizePx / 2 < screenWidth / 2) margin else screenWidth - orbSizePx - margin
        if (abs(targetX - startX) < 4) return

        ValueAnimator.ofInt(startX, targetX).apply {
            duration = 240L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                orbParams.x = anim.animatedValue as Int
                runCatching { windowManager.updateViewLayout(orbView, orbParams) }
            }
            start()
        }
    }

    private fun showCloseTarget() {
        if (closeShowing) return
        val cv = closeView ?: return
        val cp = closeParams ?: return
        cv.setHighlighted(false)
        runCatching {
            windowManager.addView(cv, cp)
            closeShowing = true
        }
    }

    private fun hideCloseTarget() {
        if (!closeShowing) return
        val cv = closeView ?: return
        runCatching { windowManager.removeView(cv) }
        closeShowing = false
    }


    private fun showOrUpdateHudPill(tag: String, fullText: String, isLiveStream: Boolean) {
        val box = hudContainer ?: return
        val tagTv = hudTagView ?: return
        val bodyTv = hudPillView ?: return
        val lp = hudPillParams ?: return

        hudRollRunnable?.let { hudHandler.removeCallbacks(it) }
        hudRollRunnable = null

        val cleanTag = tag.ifBlank { "ZENITH" }
        val badgeColor = when {
            cleanTag.contains("LISTEN") -> Color.parseColor("#00F5D4")
            cleanTag.contains("THINK") || cleanTag.contains("SEARCH") || cleanTag.contains("WORK") -> Color.parseColor("#C77DFF")
            cleanTag.contains("SPEAK") || cleanTag.contains("REPLY") -> Color.parseColor("#FF6B9D")
            else -> Color.parseColor("#258BEB")
        }
        tagTv.setTextColor(badgeColor)
        tagTv.text = "✦  $cleanTag"

        val normalized = fullText.replace(Regex("\\s+"), " ").trim()
        val windowChars = 76

        if (isLiveStream || normalized.length <= windowChars) {
            // Live speaking: keep only the rolling tail so oldest words erase smoothly as pill fills
            bodyTv.text = tailWindow(normalized, windowChars)
        } else {
            // Long completed text/reply: smoothly roll forward line-by-line so user sees every word
            val words = normalized.split(" ")
            var cursor = 0
            fun buildSlice(startIdx: Int): Pair<String, Int> {
                val sb = StringBuilder()
                var i = startIdx
                while (i < words.size) {
                    val nextLen = if (sb.isEmpty()) words[i].length else sb.length + 1 + words[i].length
                    if (nextLen > windowChars && sb.isNotEmpty()) break
                    if (sb.isNotEmpty()) sb.append(' ')
                    sb.append(words[i])
                    i++
                }
                return sb.toString() to i
            }

            val first = buildSlice(0)
            bodyTv.text = first.first
            cursor = first.second

            if (cursor < words.size) {
                val roller = object : Runnable {
                    override fun run() {
                        if (!hudShowing) return
                        // Shift window forward by ~1 line (~34 chars) so top line rolls out & new line enters below
                        val stepBackStart = (cursor - 4).coerceAtLeast(0)
                        val next = buildSlice(stepBackStart)
                        bodyTv.text = next.first
                        if (next.second < words.size) {
                            cursor = next.second
                            hudHandler.postDelayed(this, 1350L)
                        }
                    }
                }
                hudRollRunnable = roller
                hudHandler.postDelayed(roller, 1450L)
            }
        }

        if (!hudShowing) {
            runCatching {
                windowManager.addView(box, lp)
                hudShowing = true
            }
        }
    }

    private fun tailWindow(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val cut = text.takeLast(maxChars)
        val firstSpace = cut.indexOf(' ')
        return if (firstSpace in 1..14) "…" + cut.substring(firstSpace + 1) else "…$cut"
    }

    private fun hideHudPill() {
        hudRollRunnable?.let { hudHandler.removeCallbacks(it) }
        hudRollRunnable = null
        if (!hudShowing) return
        val box = hudContainer ?: return
        runCatching { windowManager.removeView(box) }
        hudShowing = false
    }

    override fun onDestroy() {
        hideCloseTarget()
        if (::windowManager.isInitialized && ::orbView.isInitialized) {
            runCatching { windowManager.removeView(orbView) }
        }
        scope.cancel()
        _isRunning.value = false
        super.onDestroy()
    }

    private class CloseDropTargetView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private var highlighted = false

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * density
        }
        private val xPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 3.0f * density
            strokeCap = Paint.Cap.ROUND
        }

        fun setHighlighted(active: Boolean) {
            if (highlighted != active) {
                highlighted = active
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val radius = (if (highlighted) 32f else 26f) * density

            bgPaint.color = if (highlighted) Color.parseColor("#E6FF2E5B") else Color.parseColor("#CC141B2D")
            borderPaint.color = if (highlighted) Color.parseColor("#FFFF6B8B") else Color.parseColor("#99FFFFFF")

            canvas.drawCircle(cx, cy, radius, bgPaint)
            canvas.drawCircle(cx, cy, radius, borderPaint)

            val arm = (if (highlighted) 10f else 8.5f) * density
            canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, xPaint)
            canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, xPaint)
        }
    }

    companion object {
        private const val ACTION_STOP = "com.zenith.assistant.STOP_FLOATING_BUBBLE"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context): Boolean {
            if (!Settings.canDrawOverlays(context)) return false
            val intent = Intent(context, ZenithFloatingBubbleService::class.java)
            context.startService(intent)
            return true
        }

        fun stop(context: Context) {
            val intent = Intent(context, ZenithFloatingBubbleService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
        }
    }
}
