package com.thaiboard.assistant.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.thaiboard.assistant.R
import com.thaiboard.assistant.engine.UnifiedEngineManager
import com.thaiboard.assistant.model.BoardProfile
import com.thaiboard.assistant.model.Side
import com.thaiboard.assistant.storage.ProfileRepository
import com.thaiboard.assistant.ui.MainActivity
import com.thaiboard.assistant.view.OverlayArrowView
import com.thaiboard.assistant.view.OverlayHudController
import com.thaiboard.assistant.vision.BoardDetector
import com.thaiboard.assistant.vision.BoardRecognizer
import com.thaiboard.assistant.vision.BoardStateTracker
import com.thaiboard.assistant.vision.PieceTemplateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var windowManager: WindowManager
    private lateinit var profileRepo: ProfileRepository
    private lateinit var templateStore: PieceTemplateStore
    private lateinit var recognizer: BoardRecognizer
    private lateinit var engineManager: UnifiedEngineManager
    private val tracker = BoardStateTracker()

    private var arrowView: OverlayArrowView? = null
    private var hudController: OverlayHudController? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var screenWidth = 1080
    private var screenHeight = 1920
    private var screenDensity = 320
    private var capWidth = 720
    private var capHeight = 1280

    private var isScanning = true
    private var accessibilityCapture = false
    private var scanJob: Job? = null
    private var pkgWatcherJob: Job? = null
    private var activeProfile: BoardProfile? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(this@OverlayService, "หยุดจับภาพหน้าจอแล้ว", Toast.LENGTH_SHORT).show()
                stopSelf()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        _isRunning.value = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        profileRepo = ProfileRepository(this)
        templateStore = PieceTemplateStore(this)
        recognizer = BoardRecognizer(templateStore)
        engineManager = UnifiedEngineManager(this, profileRepo)

        val (w, h, dpi) = resolveScreenMetrics()
        screenWidth = w
        screenHeight = h
        screenDensity = dpi
        val scale = 720f / w.coerceAtLeast(1)
        capWidth = (w * scale).toInt().coerceAtLeast(360)
        capHeight = (h * scale).toInt().coerceAtLeast(640)

        activeProfile = profileRepo.getActiveProfile()
        tracker.reset(Side.WHITE)

        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Android 14 requires startForeground with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        // BEFORE calling mediaProjectionManager.getMediaProjection().
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        accessibilityCapture = intent?.getBooleanExtra(EXTRA_ACCESSIBILITY_MODE, false) == true &&
            BoardAccessibilityService.isConnected.value

        val fgsType = if (!accessibilityCapture && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else 0

        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), fgsType)

        if (!accessibilityCapture && (resultCode != Activity.RESULT_OK || resultData == null)) {
            Toast.makeText(this, "ไม่ได้รับสิทธิ์จับภาพหน้าจอ", Toast.LENGTH_SHORT).show()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!accessibilityCapture) setupMediaProjection(resultCode, resultData!!)
        setupOverlays()
        scheduleAutomaticGridDetection()
        startPackageWatcher()
        startScanLoop()
        return START_NOT_STICKY
    }

    private fun setupMediaProjection(resultCode: Int, resultData: Intent) {
        releaseMediaProjection()
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mgr.getMediaProjection(resultCode, resultData)
        mediaProjection = proj

        val thread = HandlerThread("BoardCaptureThread").apply { start() }
        captureThread = thread
        captureHandler = Handler(thread.looper)

        // Android 14 requires callback registration before createVirtualDisplay
        proj.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

        val reader = ImageReader.newInstance(capWidth, capHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = proj.createVirtualDisplay(
            "ThaiBoardCapture",
            capWidth,
            capHeight,
            screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler
        )
    }

    private fun setupOverlays() {
        val prof = activeProfile ?: profileRepo.getActiveProfile().also { activeProfile = it }

        if (arrowView == null) {
            val av = OverlayArrowView(this)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            arrowView = av
            windowManager.addView(av, params)
        }

        if (hudController == null) {
            val hud = OverlayHudController(
                context = this,
                windowManager = windowManager,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                onToggleScan = {
                    isScanning = !isScanning
                    if (!isScanning) arrowView?.clearArrows()
                    refreshHud("โหมด: ${if (isScanning) "กำลังสแกน" else "หยุดชั่วคราว"}")
                },
                onFlipTurn = {
                    val newSide = tracker.flipSide()
                    refreshHud("สลับเป็นตา${if (newSide == Side.WHITE) "ขาว" else "ดำ"}")
                    triggerImmediateRescan()
                },
                onFlipBottomColor = {
                    val cur = activeProfile ?: return@OverlayHudController
                    val updated = cur.copy(bottomColor = cur.bottomColor.opposite())
                    activeProfile = updated
                    profileRepo.upsertProfile(updated)
                    tracker.reset(Side.WHITE)
                    refreshHud("สลับด้านกระดานแล้ว")
                    triggerImmediateRescan()
                },
                onLearnStartBoard = { learnStartBoardAction() },
                onAutoDetectGrid = { autoDetectGridAction() },
                onCycleProfile = { cycleProfileAction() },
                onCalibrationSaved = { rect ->
                    val cur = activeProfile ?: return@OverlayHudController
                    val updated = cur.copy(boardRectNorm = rect)
                    activeProfile = updated
                    profileRepo.upsertProfile(updated)
                    tracker.reset(tracker.getCurrentSide())
                    arrowView?.updateState(updated, null, profileRepo.loadSettings().showEvalBar, "บันทึกกรอบกระดานแล้ว")
                    refreshHud("บันทึกกรอบกระดานแล้ว")
                },
                onStopService = { stopSelf() }
            )
            hudController = hud
            hud.show()
        }

        hudController?.setCalibrationProfile(prof)
        arrowView?.updateState(prof, null, profileRepo.loadSettings().showEvalBar)
        refreshHud("พร้อมสแกน")
    }

    private fun startPackageWatcher() {
        pkgWatcherJob?.cancel()
        pkgWatcherJob = serviceScope.launch {
            var lastPkg: String? = null
            BoardAccessibilityService.foregroundPackage.collect { pkg ->
                if (!pkg.isNullOrBlank() && pkg != lastPkg) {
                    lastPkg = pkg
                    val matched = profileRepo.findProfileByPackage(pkg)
                    if (matched != null && matched.id != activeProfile?.id) {
                        withContext(Dispatchers.Main) {
                            activeProfile = matched
                            profileRepo.setActiveProfileId(matched.id)
                            tracker.reset(Side.WHITE)
                            hudController?.setCalibrationProfile(matched)
                            arrowView?.clearArrows()
                            refreshHud("สลับโปรไฟล์อัตโนมัติ: ${matched.name}")
                        }
                    }
                }
            }
        }
    }

    private fun startScanLoop() {
        scanJob?.cancel()
        scanJob = serviceScope.launch {
            while (isActive) {
                val settings = profileRepo.loadSettings()
                if (isScanning) {
                    val frame = acquireFrameBitmap()
                    val prof = activeProfile
                    if (frame != null && prof != null) {
                        try {
                            val recog = recognizer.recognize(frame, prof, tracker.getCurrentSide())
                            if (!recog.usedTemplates && !prof.gameType.isCheckers) {
                                val isStart = recog.occupiedCount >= 28 && recognizer.isLikelyStartingPosition(frame, prof)
                                if (isStart) {
                                    val learned = recognizer.learnFromStartBoard(frame, prof)
                                    if (learned.isNotEmpty()) {
                                        val updated = prof.copy(templateCount = learned.size)
                                        activeProfile = updated
                                        profileRepo.upsertProfile(updated)
                                        withContext(Dispatchers.Main) {
                                            hudController?.setCalibrationProfile(updated)
                                            arrowView?.updateState(updated, null, settings.showEvalBar, "จำรูปหมากอัตโนมัติแล้ว กำลังตรวจฝ่ายที่เดิน")
                                            refreshHud("เริ่มวิเคราะห์อัตโนมัติ")
                                        }
                                    }
                                }
                                withContext(Dispatchers.Main) {
                                    arrowView?.updateState(
                                        prof,
                                        null,
                                        settings.showEvalBar,
                                        if (isStart) "กำลังเตรียมอ่านรูปหมากอัตโนมัติ..."
                                        else "ยังยืนยันรูปหมากไม่ได้ จึงไม่แนะนำการเดิน"
                                    )
                                    refreshHud("กำลังตรวจจับกระดานอัตโนมัติ")
                                }
                                continue
                            }
                            val stabilized = tracker.onFrameRecognized(recog.boardState, settings.autoDetectTurn)
                            if (stabilized != null) {
                                val shouldAnalyze = when (settings.mySideFilter) {
                                    "WHITE" -> stabilized.sideToMove == Side.WHITE
                                    "BLACK" -> stabilized.sideToMove == Side.BLACK
                                    else -> true
                                }
                                if (shouldAnalyze) {
                                    val result = engineManager.analyze(stabilized, settings)
                                    withContext(Dispatchers.Main) {
                                        arrowView?.updateState(prof, result, settings.showEvalBar, recog.warningMessage)
                                        val top = result.suggestions.firstOrNull()
                                        val statusMsg = if (top != null) {
                                            "${top.notation} (${top.formatScoreTh()})"
                                        } else {
                                            result.errorMessage ?: recog.warningMessage ?: "ไม่พบตาเดิน"
                                        }
                                        refreshHud(statusMsg)
                                    }
                                } else {
                                    withContext(Dispatchers.Main) {
                                        arrowView?.updateState(prof, null, settings.showEvalBar, "รอตาเดินฝ่ายเรา...")
                                        refreshHud("รอตาฝ่ายเรา")
                                    }
                                }
                            } else if (recog.warningMessage != null) {
                                withContext(Dispatchers.Main) {
                                    arrowView?.updateState(prof, null, settings.showEvalBar, recog.warningMessage)
                                }
                            }
                        } finally {
                            frame.recycle()
                        }
                    }
                }
                delay(settings.scanIntervalMs.coerceIn(200L, 1500L))
            }
        }
    }

    /** Run once after projection starts so a fresh profile gets a usable grid automatically. */
    private fun scheduleAutomaticGridDetection() {
        serviceScope.launch {
            delay(500)
            val frame = acquireFrameBitmap() ?: return@launch
            try {
                val prof = activeProfile ?: return@launch
                val detected = BoardDetector.detectBoardRect(frame, prof.gameType.gridSize) ?: return@launch
                val updated = prof.copy(boardRectNorm = detected)
                activeProfile = updated
                profileRepo.upsertProfile(updated)
                withContext(Dispatchers.Main) {
                    hudController?.setCalibrationProfile(updated)
                    arrowView?.updateState(updated, null, profileRepo.loadSettings().showEvalBar, "ตรวจพบกรอบกระดานอัตโนมัติ")
                    refreshHud("ตรวจพบกรอบกระดานอัตโนมัติ")
                }
            } finally {
                frame.recycle()
            }
        }
    }

    private fun triggerImmediateRescan() {
        serviceScope.launch {
            val frame = acquireFrameBitmap() ?: return@launch
            val prof = activeProfile ?: run { frame.recycle(); return@launch }
            val settings = profileRepo.loadSettings()
            try {
                val recog = recognizer.recognize(frame, prof, tracker.getCurrentSide())
                if (!recog.usedTemplates && !prof.gameType.isCheckers) {
                    withContext(Dispatchers.Main) {
                        arrowView?.updateState(
                            prof,
                            null,
                            settings.showEvalBar,
                            recog.warningMessage ?: "ยังไม่ได้จำรูปหมาก จึงยังไม่แนะนำการเดิน"
                        )
                        refreshHud("ต้องกดจำหมากเริ่มต้นก่อน")
                    }
                    return@launch
                }
                val board = recog.boardState.copy(sideToMove = tracker.getCurrentSide())
                val result = engineManager.analyze(board, settings)
                withContext(Dispatchers.Main) {
                    arrowView?.updateState(prof, result, settings.showEvalBar, recog.warningMessage)
                    val top = result.suggestions.firstOrNull()
                    refreshHud(top?.let { "${it.notation} (${it.formatScoreTh()})" } ?: "คำนวณแล้ว")
                }
            } finally {
                frame.recycle()
            }
        }
    }

    private fun learnStartBoardAction() {
        val prof = activeProfile ?: return
        serviceScope.launch {
            withContext(Dispatchers.Main) {
                arrowView?.let { it.visibility = View.INVISIBLE }
                hudController?.setVisibleForCapture(false)
            }
            delay(160)
            val frame = acquireFrameBitmap()
            withContext(Dispatchers.Main) {
                arrowView?.let { it.visibility = View.VISIBLE }
                hudController?.setVisibleForCapture(true)
            }
            if (frame == null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@OverlayService, "จับภาพหน้าจอไม่สำเร็จ", Toast.LENGTH_SHORT).show()
                }
                return@launch
            }
            try {
                val learned = recognizer.learnFromStartBoard(frame, prof)
                val updated = prof.copy(templateCount = learned.size)
                activeProfile = updated
                profileRepo.upsertProfile(updated)
                tracker.reset(Side.WHITE)
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@OverlayService,
                        "จำหมากเริ่มต้นแล้ว (${learned.size} ตัวอย่าง)",
                        Toast.LENGTH_SHORT
                    ).show()
                    refreshHud("จำหมากแล้ว ${learned.size} ตัว")
                }
                triggerImmediateRescan()
            } finally {
                frame.recycle()
            }
        }
    }

    private fun autoDetectGridAction() {
        val prof = activeProfile ?: return
        serviceScope.launch {
            withContext(Dispatchers.Main) {
                arrowView?.let { it.visibility = View.INVISIBLE }
                hudController?.setVisibleForCapture(false)
            }
            delay(160)
            val frame = acquireFrameBitmap()
            withContext(Dispatchers.Main) {
                arrowView?.let { it.visibility = View.VISIBLE }
                hudController?.setVisibleForCapture(true)
            }
            if (frame == null) return@launch
            try {
                val detected = BoardDetector.detectBoardRect(frame, prof.gameType.gridSize)
                withContext(Dispatchers.Main) {
                    if (detected != null) {
                        hudController?.updateCalibratedRect(detected)
                        Toast.makeText(this@OverlayService, "พบกรอบกระดานอัตโนมัติ ลองปรับละเอียดแล้วกดบันทึก", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@OverlayService, "ไม่พบตารางอัตโนมัติ กรุณาลากมุมกรอบด้วยตนเอง", Toast.LENGTH_SHORT).show()
                    }
                }
            } finally {
                frame.recycle()
            }
        }
    }

    private fun cycleProfileAction() {
        val profiles = profileRepo.loadProfiles()
        if (profiles.isEmpty()) return
        val curIdx = profiles.indexOfFirst { it.id == activeProfile?.id }
        val next = profiles[(curIdx + 1) % profiles.size]
        activeProfile = next
        profileRepo.setActiveProfileId(next.id)
        tracker.reset(Side.WHITE)
        hudController?.setCalibrationProfile(next)
        arrowView?.updateState(next, null, profileRepo.loadSettings().showEvalBar)
        refreshHud("สลับเป็น ${next.gameType.shortNameTh}")
    }

    private fun acquireFrameBitmap(): Bitmap? {
        if (accessibilityCapture) return AccessibilityFrameBus.takeCopy()
        val reader = imageReader ?: return null
        val image = reader.acquireLatestImage() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * capWidth
            val padded = Bitmap.createBitmap(
                capWidth + rowPadding / pixelStride,
                capHeight,
                Bitmap.Config.ARGB_8888
            )
            padded.copyPixelsFromBuffer(buffer)
            if (rowPadding == 0) {
                padded
            } else {
                Bitmap.createBitmap(padded, 0, 0, capWidth, capHeight).also { padded.recycle() }
            }
        } catch (_: Exception) {
            null
        } finally {
            image.close()
        }
    }

    private fun refreshHud(status: String) {
        val prof = activeProfile ?: return
        hudController?.updateHud(prof, isScanning, tracker.getCurrentSide(), status)
    }

    private fun resolveScreenMetrics(): Triple<Int, Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds: Rect = windowManager.maximumWindowMetrics.bounds
            val dpi = resources.configuration.densityDpi
            Triple(bounds.width(), bounds.height(), dpi)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            Triple(dm.widthPixels, dm.heightPixels, dm.densityDpi)
        }
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "ThaiBoard Overlay",
            NotificationManager.IMPORTANCE_LOW
        )
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("กำลังเปิดโหมด Overlay วิเคราะห์กระดาน")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "ปิด Overlay", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun releaseMediaProjection() {
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        runCatching { captureThread?.quitSafely() }
        virtualDisplay = null
        imageReader = null
        mediaProjection = null
        captureThread = null
        captureHandler = null
    }

    override fun onDestroy() {
        _isRunning.value = false
        scanJob?.cancel()
        pkgWatcherJob?.cancel()
        serviceScope.cancel()
        hudController?.hide()
        arrowView?.let { view -> runCatching { windowManager.removeView(view) } }
        arrowView = null
        releaseMediaProjection()
        engineManager.shutdown()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "thaiboard_overlay_channel"
        const val NOTIFICATION_ID = 1042
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_ACCESSIBILITY_MODE = "accessibility_mode"
        const val ACTION_STOP = "com.thaiboard.assistant.STOP_OVERLAY"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning
    }
}
