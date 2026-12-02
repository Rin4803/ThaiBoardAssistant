package com.thaiboard.assistant.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.thaiboard.assistant.model.BoardProfile
import com.thaiboard.assistant.model.EngineResult
import com.thaiboard.assistant.model.MoveSuggestion
import com.thaiboard.assistant.model.Side
import com.thaiboard.assistant.model.SquareCoord
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Transparent touch-passthrough overlay view that draws move arrows, multi-jump paths,
 * subtle board frame indicator, and evaluation bar directly over another game app.
 */
class OverlayArrowView(context: Context) : View(context) {

    private var profile: BoardProfile? = null
    private var engineResult: EngineResult? = null
    private var showEvalBar: Boolean = true
    private var statusHint: String? = null

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.argb(110, 0, 229, 255)
    }

    private val arrowColors = intArrayOf(
        Color.argb(225, 0, 230, 118),   // Best move: vivid emerald green
        Color.argb(175, 41, 182, 246),  // 2nd best: sky blue
        Color.argb(150, 255, 193, 7)    // 3rd best: amber
    )

    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val arrowOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(175, 0, 0, 0)
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(195, 18, 22, 30)
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 30f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    private val evalWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(230, 245, 245, 245)
    }

    private val evalBlackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(230, 32, 36, 44)
    }

    fun updateState(
        profile: BoardProfile,
        result: EngineResult?,
        showEvalBar: Boolean,
        statusHint: String? = null
    ) {
        this.profile = profile
        this.engineResult = result
        this.showEvalBar = showEvalBar
        this.statusHint = statusHint
        invalidate()
    }

    fun clearArrows() {
        this.engineResult = null
        this.statusHint = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val prof = profile ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val boardRect = RectF(
            prof.boardRectNorm.left * w,
            prof.boardRectNorm.top * h,
            prof.boardRectNorm.right * w,
            prof.boardRectNorm.bottom * h
        )
        canvas.drawRect(boardRect, borderPaint)

        val res = engineResult
        if (res != null && res.suggestions.isNotEmpty()) {
            // Draw lower-ranked suggestions first so Rank 1 sits cleanly on top
            for (i in res.suggestions.indices.reversed()) {
                val suggestion = res.suggestions[i]
                drawSuggestion(canvas, boardRect, prof, suggestion)
            }
            if (showEvalBar) {
                drawEvalBar(canvas, boardRect, prof, res.suggestions.first())
            }
        }

        val hint = statusHint ?: res?.errorMessage
        if (!hint.isNullOrBlank()) {
            drawBottomToast(canvas, boardRect, hint)
        }
    }

    private fun drawSuggestion(
        canvas: Canvas,
        boardRect: RectF,
        profile: BoardProfile,
        suggestion: MoveSuggestion
    ) {
        if (suggestion.path.size < 2) return
        val gridSize = profile.gameType.gridSize
        val cellW = boardRect.width() / gridSize
        val cellH = boardRect.height() / gridSize
        val color = arrowColors.getOrElse(suggestion.rank - 1) { arrowColors.last() }
        val strokeW = (minOf(cellW, cellH) * if (suggestion.rank == 1) 0.17f else 0.11f)
            .coerceIn(6f, 20f)

        val points = suggestion.path.map { coord ->
            canonicalToScreenCenter(coord, boardRect, gridSize, profile.bottomColor)
        }

        // Draw multi-segment line (great for multi-jump Checkers!)
        val linePath = Path()
        linePath.moveTo(points.first().first, points.first().second)
        for (i in 1 until points.size) {
            linePath.lineTo(points[i].first, points[i].second)
        }

        arrowOutlinePaint.strokeWidth = strokeW + 4f
        arrowPaint.strokeWidth = strokeW
        arrowPaint.color = color
        arrowPaint.pathEffect = if (suggestion.rank > 1) {
            DashPathEffect(floatArrayOf(18f, 10f), 0f)
        } else null

        canvas.drawPath(linePath, arrowOutlinePaint)
        canvas.drawPath(linePath, arrowPaint)
        arrowPaint.pathEffect = null

        // Draw arrowhead on final segment
        val pPrev = points[points.size - 2]
        val pEnd = points.last()
        drawArrowHead(canvas, pPrev.first, pPrev.second, pEnd.first, pEnd.second, strokeW * 2.1f, color)

        // Draw hop step numbers for multi-jump captures
        if (points.size > 2 && suggestion.rank == 1) {
            textPaint.textSize = (minOf(cellW, cellH) * 0.28f).coerceIn(18f, 34f)
            for (i in 1 until points.size) {
                val (px, py) = points[i]
                val r = textPaint.textSize * 0.72f
                fillPaint.color = Color.argb(235, 18, 22, 30)
                canvas.drawCircle(px, py, r, fillPaint)
                fillPaint.color = color
                canvas.drawText(i.toString(), px, py + textPaint.textSize * 0.35f, textPaint)
            }
        }
    }

    private fun drawArrowHead(
        canvas: Canvas,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        headLen: Float,
        color: Int
    ) {
        val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
        val spread = Math.toRadians(30.0)
        val ax = (x2 - headLen * cos(angle - spread)).toFloat()
        val ay = (y2 - headLen * sin(angle - spread)).toFloat()
        val bx = (x2 - headLen * cos(angle + spread)).toFloat()
        val by = (y2 - headLen * sin(angle + spread)).toFloat()

        val headPath = Path().apply {
            moveTo(x2, y2)
            lineTo(ax, ay)
            lineTo(bx, by)
            close()
        }
        fillPaint.color = Color.argb(180, 0, 0, 0)
        canvas.drawPath(headPath, fillPaint)
        fillPaint.color = color
        canvas.drawPath(headPath, fillPaint)
    }

    private fun drawEvalBar(
        canvas: Canvas,
        boardRect: RectF,
        profile: BoardProfile,
        topMove: MoveSuggestion
    ) {
        val barW = 16f
        val barLeft = (boardRect.left - barW - 8f).coerceAtLeast(4f)
        val barRect = RectF(barLeft, boardRect.top, barLeft + barW, boardRect.bottom)
        val whiteFrac = topMove.evalBarFraction()

        // If White is at bottom, white portion fills from bottom up
        val whiteOnBottom = profile.bottomColor == Side.WHITE
        val splitY = if (whiteOnBottom) {
            barRect.bottom - barRect.height() * whiteFrac
        } else {
            barRect.top + barRect.height() * whiteFrac
        }

        if (whiteOnBottom) {
            canvas.drawRect(barRect.left, barRect.top, barRect.right, splitY, evalBlackPaint)
            canvas.drawRect(barRect.left, splitY, barRect.right, barRect.bottom, evalWhitePaint)
        } else {
            canvas.drawRect(barRect.left, barRect.top, barRect.right, splitY, evalWhitePaint)
            canvas.drawRect(barRect.left, splitY, barRect.right, barRect.bottom, evalBlackPaint)
        }

        // Draw compact score pill above board
        val label = "${topMove.notation}  (${topMove.formatScoreTh()})"
        textPaint.textSize = 26f
        val textW = textPaint.measureText(label)
        val pillRect = RectF(
            boardRect.left,
            (boardRect.top - 44f).coerceAtLeast(8f),
            boardRect.left + textW + 28f,
            (boardRect.top - 6f).coerceAtLeast(46f)
        )
        canvas.drawRoundRect(pillRect, 14f, 14f, badgeBgPaint)
        canvas.drawText(label, pillRect.centerX(), pillRect.centerY() + 9f, textPaint)
    }

    private fun drawBottomToast(canvas: Canvas, boardRect: RectF, message: String) {
        textPaint.textSize = 24f
        val maxW = boardRect.width().coerceAtLeast(240f)
        val textW = textPaint.measureText(message).coerceAtMost(maxW - 24f)
        val pill = RectF(
            boardRect.centerX() - textW / 2f - 18f,
            boardRect.bottom + 8f,
            boardRect.centerX() + textW / 2f + 18f,
            boardRect.bottom + 46f
        )
        canvas.drawRoundRect(pill, 12f, 12f, badgeBgPaint)
        canvas.drawText(message, pill.centerX(), pill.centerY() + 8f, textPaint)
    }

    private fun canonicalToScreenCenter(
        coord: SquareCoord,
        boardRect: RectF,
        gridSize: Int,
        bottomColor: Side
    ): Pair<Float, Float> {
        val sr = if (bottomColor == Side.WHITE) coord.row else (gridSize - 1 - coord.row)
        val sc = if (bottomColor == Side.WHITE) coord.col else (gridSize - 1 - coord.col)
        val cellW = boardRect.width() / gridSize
        val cellH = boardRect.height() / gridSize
        return Pair(
            boardRect.left + (sc + 0.5f) * cellW,
            boardRect.top + (sr + 0.5f) * cellH
        )
    }
}
