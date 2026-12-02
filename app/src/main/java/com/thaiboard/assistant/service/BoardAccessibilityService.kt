package com.thaiboard.assistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.graphics.Bitmap
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class BoardAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var captureRunning = false
    private var captureInFlight = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isConnected.value = true
        captureRunning = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        // Do not request screenshots while the user is still in Android Settings.
        // Some vendor builds throw from takeScreenshot() in that state.
        if (captureRunning) handler.postDelayed({ captureLoop() }, 700L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()?.trim()
        if (!pkg.isNullOrEmpty() && pkg != packageName) {
            _foregroundPackage.value = pkg
            if (pkg == CHESS_PACKAGE || pkg == WEPLAY_PACKAGE) {
                _lastWindowText.value = collectVisibleText(rootInActiveWindow)
            }
        }
    }

    private fun captureLoop() {
        if (!captureRunning || Build.VERSION.SDK_INT < Build.VERSION_CODES.R || captureInFlight) return
        val pkg = _foregroundPackage.value
        if (pkg != CHESS_PACKAGE && pkg != WEPLAY_PACKAGE) {
            scheduleNextCapture()
            return
        }
        captureInFlight = true
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        try {
                            val buffer: HardwareBuffer = result.hardwareBuffer
                            val wrapped = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                            val copy = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            wrapped?.recycle()
                            buffer.close()
                            if (copy != null) AccessibilityFrameBus.publish(copy)
                        } catch (_: RuntimeException) {
                            // A vendor may reject hardware-buffer conversion; retry later.
                        } finally {
                            captureInFlight = false
                            scheduleNextCapture()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        captureInFlight = false
                        scheduleNextCapture()
                    }
                }
            )
        } catch (_: RuntimeException) {
            captureInFlight = false
            scheduleNextCapture()
        }
    }

    private fun scheduleNextCapture() {
        if (captureRunning) handler.postDelayed({ captureLoop() }, 420L)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        captureRunning = false
        handler.removeCallbacksAndMessages(null)
        AccessibilityFrameBus.clear()
        _isConnected.value = false
        super.onDestroy()
    }

    private fun collectVisibleText(root: AccessibilityNodeInfo?): String {
        if (root == null) return ""
        val out = StringBuilder()
        fun visit(node: AccessibilityNodeInfo) {
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                if (out.isNotEmpty()) out.append(' ')
                out.append(it)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        visit(root)
        return out.toString().take(4000)
    }

    companion object {
        const val CHESS_PACKAGE = "com.chess"
        const val WEPLAY_PACKAGE = "com.wejoy.weplay"
        private val _foregroundPackage = MutableStateFlow<String?>(null)
        val foregroundPackage: StateFlow<String?> = _foregroundPackage
        private val _lastWindowText = MutableStateFlow("")
        val lastWindowText: StateFlow<String> = _lastWindowText
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected
    }
}
