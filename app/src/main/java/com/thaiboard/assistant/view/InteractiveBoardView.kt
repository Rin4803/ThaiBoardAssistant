package com.thaiboard.assistant.view

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.thaiboard.assistant.model.BoardPiece
import com.thaiboard.assistant.model.BoardState
import com.thaiboard.assistant.model.GameType
import com.thaiboard.assistant.model.MoveSuggestion
import com.thaiboard.assistant.model.PieceType
import com.thaiboard.assistant.model.Side
import com.thaiboard.assistant.model.SquareCoord
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class InteractiveBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var boardState: BoardState = BoardState.startPosition(GameType.THAI_CHECKERS)
    private var suggestions: List<MoveSuggestion> = emptyList()
    private var selectedSquare: SquareCoord? = null
    private var highlightedTargets: Set<SquareCoord> = emptySet()
    var onSquareClicked: ((SquareCoord) -> Unit)? = null

    private val lightTilePaint = Paint().apply { color = Color.rgb(238, 217, 181) }
    private val darkTilePaint = Paint().apply { color = Color.rgb(166, 118, 76) }
    private val selectedPaint = Paint().apply { color = Color.argb(140, 255, 214, 0) }
    private val targetHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 0, 200, 100)
        style = Paint.Style.FILL
    }

    private val whitePiecePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(248, 248, 245)
        style = Paint.Style.FILL
    }
    private val blackPiecePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(34, 38, 46)
        style = Paint.Style.FILL
    }
    private val pieceBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(20, 20, 20)
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val pieceTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun setState(
        board: BoardState,
        suggestions: List<MoveSuggestion> = emptyList(),
        selected: SquareCoord? = null,
        targets: Set<SquareCoord> = emptySet()
    ) {
        this.boardState = board
        this.suggestions = suggestions
        this.selectedSquare = selected
        this.highlightedTargets = targets
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val size = if (h == 0) w else min(w, h)
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val n = boardState.gridSize
        val cell = size / n

        for (r in 0 until n) {
            for (c in 0 until n) {
                val x = c * cell
                val y = r * cell
                val isDark = ((r + c) and 1) == 1
                canvas.drawRect(x, y, x + cell, y + cell, if (isDark) darkTilePaint else lightTilePaint)

                val coord = SquareCoord(r, c)
                if (coord == selectedSquare) {
                    canvas.drawRect(x, y, x + cell, y + cell, selectedPaint)
                }

                if (coord in highlightedTargets) {
                    canvas.drawCircle(x + cell / 2f, y + cell / 2f, cell * 0.17f, targetHintPaint)
                }

                val piece = boardState.get(r, c)
                if (!piece.isEmpty) {
                    drawPiece(canvas, x, y, cell, piece)
                }
            }
        }

        // Draw suggestion arrows
        for (i in suggestions.indices.reversed()) {
            drawArrow(canvas, cell, suggestions[i])
        }
    }

    private fun drawPiece(canvas: Canvas, x: Float, y: Float, cell: Float, piece: BoardPiece) {
        val cx = x + cell / 2f
        val cy = y + cell / 2f
        val r = cell * 0.37f
        val isWhite = piece.side == Side.WHITE

        if (piece.type == PieceType.CHECKERS_MAN || piece.type == PieceType.CHECKERS_KING) {
            canvas.drawCircle(cx, cy, r, if (isWhite) whitePiecePaint else blackPiecePaint)
            pieceBorderPaint.color = if (isWhite) Color.rgb(120, 120, 120) else Color.rgb(210, 210, 210)
            canvas.drawCircle(cx, cy, r, pieceBorderPaint)
            if (piece.type == PieceType.CHECKERS_KING) {
                canvas.drawCircle(cx, cy, r * 0.64f, pieceBorderPaint)
                pieceTextPaint.color = if (isWhite) Color.rgb(200, 130, 0) else Color.rgb(255, 215, 64)
                pieceTextPaint.textSize = cell * 0.42f
                canvas.drawText("★", cx, cy + cell * 0.14f, pieceTextPaint)
            }
        } else {
            // Makruk / Chess discs with clear crisp symbol
            canvas.drawCircle(cx, cy, r, if (isWhite) whitePiecePaint else blackPiecePaint)
            pieceBorderPaint.color = if (isWhite) Color.rgb(90, 90, 90) else Color.rgb(220, 220, 220)
            canvas.drawCircle(cx, cy, r, pieceBorderPaint)
            pieceTextPaint.color = if (isWhite) Color.rgb(25, 25, 30) else Color.rgb(245, 245, 245)
            pieceTextPaint.textSize = cell * 0.45f
            canvas.drawText(piece.displayLabel(), cx, cy + cell * 0.16f, pieceTextPaint)
        }
    }

    private fun drawArrow(canvas: Canvas, cell: Float, s: MoveSuggestion) {
        if (s.path.size < 2) return
        val color = when (s.rank) {
            1 -> Color.argb(220, 0, 220, 110)
            2 -> Color.argb(165, 33, 150, 243)
            else -> Color.argb(145, 255, 193, 7)
        }
        arrowPaint.color = color
        arrowPaint.strokeWidth = (cell * if (s.rank == 1) 0.15f else 0.09f).coerceIn(5f, 16f)

        val p = Path()
        p.moveTo((s.path.first().col + 0.5f) * cell, (s.path.first().row + 0.5f) * cell)
        for (i in 1 until s.path.size) {
            p.lineTo((s.path[i].col + 0.5f) * cell, (s.path[i].row + 0.5f) * cell)
        }
        canvas.drawPath(p, arrowPaint)

        val a = s.path[s.path.size - 2]
        val b = s.path.last()
        val x1 = (a.col + 0.5f) * cell
        val y1 = (a.row + 0.5f) * cell
        val x2 = (b.col + 0.5f) * cell
        val y2 = (b.row + 0.5f) * cell
        val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
        val head = cell * 0.34f
        val spread = Math.toRadians(30.0)
        val hp = Path().apply {
            moveTo(x2, y2)
            lineTo((x2 - head * cos(angle - spread)).toFloat(), (y2 - head * sin(angle - spread)).toFloat())
            lineTo((x2 - head * cos(angle + spread)).toFloat(), (y2 - head * sin(angle + spread)).toFloat())
            close()
        }
        arrowFillPaint.color = color
        canvas.drawPath(hp, arrowFillPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val size = min(width, height).toFloat()
            if (size <= 0f) return true
            val n = boardState.gridSize
            val cell = size / n
            val col = (event.x / cell).toInt().coerceIn(0, n - 1)
            val row = (event.y / cell).toInt().coerceIn(0, n - 1)
            onSquareClicked?.invoke(SquareCoord(row, col))
        }
        return true
    }
}
