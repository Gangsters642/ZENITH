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
    private lateinit var orbView: GalaxyOrbView
    private lateinit var orbParams: WindowManager.LayoutParams

    private var closeView: CloseDropTargetView? = null
    private var closeParams: WindowManager.LayoutParams? = null
    private var closeShowing = false
    private var isOverCloseZone = false
    private var hudPillView: TextView? = null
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

        orbView = GalaxyOrbView(this)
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

        // Prepare Floating Live HUD Pill (sleek dark-glass live status banner)
        hudPillParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (44 * density).toInt()
        }
        hudPillView = TextView(this).apply {
            setTextColor(Color.parseColor("#EAF4FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (screenWidth * 0.78f).toInt()
            val hPad = (16 * density).toInt()
            val vPad = (9 * density).toInt()
            setPadding(hPad, vPad, hPad, vPad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24 * density
                setColor(Color.parseColor("#E00B1224"))
                setStroke((1.3f * density).toInt(), Color.parseColor("#9900F5FF"))
            }
        }

        scope.launch {
            ZenithLiveAgentBus.hudPillText.collect { txt ->
                if (txt.isBlank()) hideHudPill() else showOrUpdateHudPill(txt)
            }
        }

        // Sync animation dynamically with live ZENITH Voice Agent state
        scope.launch {
            ZenithWakeWordService.liveVisualState.collect { st ->
                orbView.setVisualState(st)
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


    private fun showOrUpdateHudPill(text: String) {
        val tv = hudPillView ?: return
        val lp = hudPillParams ?: return
        tv.text = "✦  $text"
        if (!hudShowing) {
            runCatching {
                windowManager.addView(tv, lp)
                hudShowing = true
            }
        }
    }

    private fun hideHudPill() {
        if (!hudShowing) return
        val tv = hudPillView ?: return
        runCatching { windowManager.removeView(tv) }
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
