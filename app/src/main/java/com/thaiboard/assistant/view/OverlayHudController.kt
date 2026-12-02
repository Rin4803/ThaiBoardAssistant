package com.thaiboard.assistant.view

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.thaiboard.assistant.R
import com.thaiboard.assistant.model.BoardProfile
import com.thaiboard.assistant.model.Side
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Manages the draggable floating HUD pill/panel and the interactive grid calibration view.
 */
class OverlayHudController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val onToggleScan: () -> Unit,
    private val onFlipTurn: () -> Unit,
    private val onFlipBottomColor: () -> Unit,
    private val onLearnStartBoard: () -> Unit,
    private val onAutoDetectGrid: () -> Unit,
    private val onCycleProfile: () -> Unit,
    private val onCalibrationSaved: (RectF) -> Unit,
    private val onStopService: () -> Unit
) {
    private var hudView: View? = null
    private var hudParams: WindowManager.LayoutParams? = null
    private var calibView: CalibrationOverlayView? = null
    private var calibControlsView: View? = null
    private var isExpanded = true

    private lateinit var collapsedPill: View
    private lateinit var expandedPanel: LinearLayout
    private lateinit var txtProfile: TextView
    private lateinit var txtStatus: TextView
    private lateinit var btnScanToggle: Button
    private lateinit var btnTurn: Button
    private lateinit var btnOrientation: Button

    @SuppressLint("InflateParams")
    fun show() {
        if (hudView != null) return

        val view = LayoutInflater.from(context).inflate(R.layout.overlay_hud, null)
        collapsedPill = view.findViewById(R.id.hudCollapsedPill)
        expandedPanel = view.findViewById(R.id.hudExpandedPanel)
        txtProfile = view.findViewById(R.id.hudTxtProfile)
        txtStatus = view.findViewById(R.id.hudTxtStatus)
        btnScanToggle = view.findViewById(R.id.hudBtnScan)
        btnTurn = view.findViewById(R.id.hudBtnTurn)
        btnOrientation = view.findViewById(R.id.hudBtnOrientation)

        view.findViewById<View>(R.id.hudBtnMinimize).setOnClickListener {
            setExpanded(false)
        }
        collapsedPill.setOnClickListener {
            setExpanded(true)
        }
        txtProfile.setOnClickListener { onCycleProfile() }
        btnScanToggle.setOnClickListener { onToggleScan() }
        btnTurn.setOnClickListener { onFlipTurn() }
        btnOrientation.setOnClickListener { onFlipBottomColor() }
        view.findViewById<View>(R.id.hudBtnCalibrate).setOnClickListener { openCalibration() }
        view.findViewById<View>(R.id.hudBtnLearn).setOnClickListener { onLearnStartBoard() }
        view.findViewById<View>(R.id.hudBtnClose).setOnClickListener { onStopService() }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }

        attachDragListener(view.findViewById(R.id.hudDragHandle), params, view)
        attachDragListener(collapsedPill, params, view) { setExpanded(true) }

        hudView = view
        hudParams = params
        windowManager.addView(view, params)
    }

    fun hide() {
        closeCalibration()
        hudView?.let {
            runCatching { windowManager.removeView(it) }
        }
        hudView = null
        hudParams = null
    }

    fun setVisibleForCapture(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.INVISIBLE
        hudView?.visibility = v
        calibView?.visibility = v
        calibControlsView?.visibility = v
    }

    fun updateHud(
        profile: BoardProfile,
        isScanning: Boolean,
        sideToMove: Side,
        statusText: String
    ) {
        if (hudView == null) return
        txtProfile.text = "${profile.name} ▾"
        txtStatus.text = statusText
        btnScanToggle.text = if (isScanning) "⏸ หยุดสแกน" else "▶ เริ่มสแกน"
        btnTurn.text = if (sideToMove == Side.WHITE) "ตา: ขาว/ล่าง" else "ตา: ดำ/บน"
        btnOrientation.text = if (profile.bottomColor == Side.WHITE) "มุม: ขาวล่าง" else "มุม: ดำล่าง"
    }

    private fun setExpanded(expanded: Boolean) {
        isExpanded = expanded
        collapsedPill.visibility = if (expanded) View.GONE else View.VISIBLE
        expandedPanel.visibility = if (expanded) View.VISIBLE else View.GONE
        hudView?.let { v ->
            hudParams?.let { p ->
                runCatching { windowManager.updateViewLayout(v, p) }
            }
        }
    }

    private var currentCalibProfile: BoardProfile? = null

    fun setCalibrationProfile(profile: BoardProfile) {
        currentCalibProfile = profile
        calibView?.setGrid(profile.gameType.gridSize, profile.boardRectNorm)
    }

    fun updateCalibratedRect(normRect: RectF) {
        calibView?.setNormalizedRect(normRect)
    }

    @SuppressLint("InflateParams")
    fun openCalibration() {
        val prof = currentCalibProfile ?: return
        if (calibView != null) return

        val box = CalibrationOverlayView(context, screenWidth, screenHeight, prof.gameType.gridSize, prof.boardRectNorm)
        val boxParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val controls = LayoutInflater.from(context).inflate(R.layout.overlay_calibration, null)
        controls.findViewById<View>(R.id.calibBtnAuto).setOnClickListener {
            onAutoDetectGrid()
        }
        controls.findViewById<View>(R.id.calibBtnCancel).setOnClickListener {
            closeCalibration()
        }
        controls.findViewById<View>(R.id.calibBtnSave).setOnClickListener {
            val saved = box.getNormalizedRect()
            closeCalibration()
            onCalibrationSaved(saved)
        }

        val ctrlParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 48
        }

        calibView = box
        calibControlsView = controls
        windowManager.addView(box, boxParams)
        windowManager.addView(controls, ctrlParams)
    }

    fun closeCalibration() {
        calibView?.let { runCatching { windowManager.removeView(it) } }
        calibControlsView?.let { runCatching { windowManager.removeView(it) } }
        calibView = null
        calibControlsView = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(
        handle: View,
        params: WindowManager.LayoutParams,
        root: View,
        onTap: (() -> Unit)? = null
    ) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) moved = true
                    params.x = (startX + dx).coerceIn(0, (screenWidth - 100).coerceAtLeast(0))
                    params.y = (startY + dy).coerceIn(0, (screenHeight - 100).coerceAtLeast(0))
                    runCatching { windowManager.updateViewLayout(root, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap?.invoke()
                    true
                }
                else -> false
            }
        }
    }
}

class CalibrationOverlayView(
    context: Context,
    private val screenW: Int,
    private val screenH: Int,
    private var gridSize: Int,
    initialNormRect: RectF
) : View(context) {

    private val boxRect = RectF(
        initialNormRect.left * screenW,
        initialNormRect.top * screenH,
        initialNormRect.right * screenW,
        initialNormRect.bottom * screenH
    )

    private val shadePaint = Paint().apply {
        color = Color.argb(95, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 0, 230, 118)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 230, 118)
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }

    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 214, 0)
        style = Paint.Style.FILL
    }

    private enum class DragMode { NONE, MOVE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

    private var dragMode = DragMode.NONE
    private var lastX = 0f
    private var lastY = 0f

    fun setGrid(size: Int, normRect: RectF) {
        gridSize = size
        setNormalizedRect(normRect)
    }

    fun setNormalizedRect(normRect: RectF) {
        val w = if (width > 0) width else screenW
        val h = if (height > 0) height else screenH
        boxRect.set(
            normRect.left * w,
            normRect.top * h,
            normRect.right * w,
            normRect.bottom * h
        )
        invalidate()
    }

    fun getNormalizedRect(): RectF {
        val w = (if (width > 0) width else screenW).toFloat().coerceAtLeast(1f)
        val h = (if (height > 0) height else screenH).toFloat().coerceAtLeast(1f)
        return RectF(
            (boxRect.left / w).coerceIn(0f, 0.95f),
            (boxRect.top / h).coerceIn(0f, 0.95f),
            (boxRect.right / w).coerceIn(0.05f, 1f),
            (boxRect.bottom / h).coerceIn(0.05f, 1f)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        // Dim outside region
        canvas.drawRect(0f, 0f, w, boxRect.top, shadePaint)
        canvas.drawRect(0f, boxRect.bottom, w, h, shadePaint)
        canvas.drawRect(0f, boxRect.top, boxRect.left, boxRect.bottom, shadePaint)
        canvas.drawRect(boxRect.right, boxRect.top, w, boxRect.bottom, shadePaint)

        // Draw grid lines
        val cw = boxRect.width() / gridSize
        val ch = boxRect.height() / gridSize
        for (i in 1 until gridSize) {
            val x = boxRect.left + i * cw
            val y = boxRect.top + i * ch
            canvas.drawLine(x, boxRect.top, x, boxRect.bottom, gridPaint)
            canvas.drawLine(boxRect.left, y, boxRect.right, y, gridPaint)
        }

        canvas.drawRect(boxRect, borderPaint)

        // Corner drag handles
        val r = 22f
        canvas.drawCircle(boxRect.left, boxRect.top, r, handlePaint)
        canvas.drawCircle(boxRect.right, boxRect.top, r, handlePaint)
        canvas.drawCircle(boxRect.left, boxRect.bottom, r, handlePaint)
        canvas.drawCircle(boxRect.right, boxRect.bottom, r, handlePaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        val hitRadius = 64f
        val minSize = 180f

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                dragMode = when {
                    dist(x, y, boxRect.left, boxRect.top) <= hitRadius -> DragMode.TOP_LEFT
                    dist(x, y, boxRect.right, boxRect.top) <= hitRadius -> DragMode.TOP_RIGHT
                    dist(x, y, boxRect.left, boxRect.bottom) <= hitRadius -> DragMode.BOTTOM_LEFT
                    dist(x, y, boxRect.right, boxRect.bottom) <= hitRadius -> DragMode.BOTTOM_RIGHT
                    boxRect.contains(x, y) -> DragMode.MOVE
                    else -> DragMode.NONE
                }
                lastX = x
                lastY = y
                return dragMode != DragMode.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastX
                val dy = y - lastY
                lastX = x
                lastY = y
                when (dragMode) {
                    DragMode.MOVE -> {
                        val bw = boxRect.width()
                        val bh = boxRect.height()
                        val nl = (boxRect.left + dx).coerceIn(0f, (width - bw).coerceAtLeast(0f))
                        val nt = (boxRect.top + dy).coerceIn(0f, (height - bh).coerceAtLeast(0f))
                        boxRect.set(nl, nt, nl + bw, nt + bh)
                    }
                    DragMode.TOP_LEFT -> {
                        val delta = (dx + dy) * 0.5f
                        val nl = min(boxRect.right - minSize, max(0f, boxRect.left + delta))
                        val side = boxRect.right - nl
                        val nt = (boxRect.bottom - side).coerceAtLeast(0f)
                        boxRect.left = nl
                        boxRect.top = nt
                    }
                    DragMode.TOP_RIGHT -> {
                        val delta = (dx - dy) * 0.5f
                        val nr = max(boxRect.left + minSize, min(width.toFloat(), boxRect.right + delta))
                        val side = nr - boxRect.left
                        val nt = (boxRect.bottom - side).coerceAtLeast(0f)
                        boxRect.right = nr
                        boxRect.top = nt
                    }
                    DragMode.BOTTOM_LEFT -> {
                        val delta = (-dx + dy) * 0.5f
                        val nl = min(boxRect.right - minSize, max(0f, boxRect.left - delta))
                        val side = boxRect.right - nl
                        val nb = min(height.toFloat(), boxRect.top + side)
                        boxRect.left = nl
                        boxRect.bottom = nb
                    }
                    DragMode.BOTTOM_RIGHT -> {
                        val delta = (dx + dy) * 0.5f
                        val nr = max(boxRect.left + minSize, min(width.toFloat(), boxRect.right + delta))
                        val side = nr - boxRect.left
                        val nb = min(height.toFloat(), boxRect.top + side)
                        boxRect.right = nr
                        boxRect.bottom = nb
                    }
                    DragMode.NONE -> Unit
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragMode = DragMode.NONE
                return true
            }
        }
        return false
    }

    private fun dist(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}
