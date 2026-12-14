package com.zenith.assistant.automation

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.view.Display
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Captures a compact JPEG Base64 screenshot via Android 11+ AccessibilityService.takeScreenshot()
 * for Gemini Vision visual UI inspection without needing MediaProjection prompts.
 */
object AccessibilityScreenshotHelper {

    suspend fun captureJpegBase64(
        service: AccessibilityService,
        maxWidthPx: Int = 768,
        jpegQuality: Int = 72
    ): Result<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return Result.failure(IllegalStateException("Live Vision screenshots require Android 11+ (API 30)."))
        }

        val captured = withTimeoutOrNull(4500L) {
            suspendCancellableCoroutine<Result<String>> { cont ->
                try {
                    service.takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        service.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                val res = runCatching {
                                    val buffer = screenshot.hardwareBuffer
                                    val hwBitmap = try {
                                        Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                            ?: throw IllegalStateException("Failed to wrap hardware screenshot buffer")
                                    } finally {
                                        runCatching { buffer.close() }
                                    }
                                    val softBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                    hwBitmap.recycle()

                                    val finalBitmap = if (softBitmap.width > maxWidthPx) {
                                        val scale = maxWidthPx.toFloat() / softBitmap.width.toFloat()
                                        val targetH = (softBitmap.height * scale).toInt().coerceAtLeast(1)
                                        val scaled = Bitmap.createScaledBitmap(softBitmap, maxWidthPx, targetH, true)
                                        softBitmap.recycle()
                                        scaled
                                    } else {
                                        softBitmap
                                    }

                                    val out = ByteArrayOutputStream()
                                    finalBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
                                    finalBitmap.recycle()
                                    Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                                }
                                if (cont.isActive) cont.resume(res)
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) {
                                    cont.resume(Result.failure(IllegalStateException("Android takeScreenshot failed (code $errorCode). Ensure Accessibility Service is re-enabled after update.")))
                                }
                            }
                        }
                    )
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resume(Result.failure(t))
                }
            }
        }
        return captured ?: Result.failure(IllegalStateException("Screenshot timed out."))
    }
}
