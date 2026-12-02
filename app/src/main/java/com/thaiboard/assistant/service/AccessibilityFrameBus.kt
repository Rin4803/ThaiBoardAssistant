package com.thaiboard.assistant.service

import android.graphics.Bitmap

/** Latest screenshot supplied by AccessibilityService.takeScreenshot(). */
object AccessibilityFrameBus {
    private val lock = Any()
    private var latest: Bitmap? = null

    fun publish(frame: Bitmap) {
        synchronized(lock) {
            latest?.recycle()
            latest = frame
        }
    }

    fun takeCopy(): Bitmap? = synchronized(lock) {
        latest?.let { it.copy(Bitmap.Config.ARGB_8888, false) }
    }

    fun clear() {
        synchronized(lock) {
            latest?.recycle()
            latest = null
        }
    }
}
