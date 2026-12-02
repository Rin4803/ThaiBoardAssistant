package com.thaiboard.assistant.vision

import com.thaiboard.assistant.model.BoardPiece
import com.thaiboard.assistant.model.BoardState
import com.thaiboard.assistant.model.GameType
import com.thaiboard.assistant.model.PieceType
import com.thaiboard.assistant.model.Side

/**
 * Stabilizes consecutive recognized frames, infers whose turn it is by comparing
 * piece diffs against the previous stable board, and preserves promoted Checkers Kings.
 */
class BoardStateTracker {

    private var pendingSignature: String? = null
    private var stableBoard: BoardState? = null
    private var currentSideToMove: Side = Side.WHITE

    fun reset(initialSide: Side = Side.WHITE) {
        pendingSignature = null
        stableBoard = null
        currentSideToMove = initialSide
    }

    fun forceSide(side: Side): BoardState? {
        currentSideToMove = side
        stableBoard = stableBoard?.copy(sideToMove = side)
        return stableBoard
    }

    fun flipSide(): Side {
        currentSideToMove = currentSideToMove.opposite()
        stableBoard = stableBoard?.copy(sideToMove = currentSideToMove)
        return currentSideToMove
    }

    fun getCurrentSide(): Side = currentSideToMove

    /**
     * Returns a non-null BoardState only when a newly stabilized board change is ready for analysis.
     */
    fun onFrameRecognized(rawBoard: BoardState, autoDetectTurn: Boolean): BoardState? {
        val sig = rawBoard.pieceSignature()
        if (sig != pendingSignature) {
            // Require 2 consecutive matching frames to avoid reading mid-animation slides
            pendingSignature = sig
            return null
        }

        val prev = stableBoard
        if (prev == null && autoDetectTurn) {
            inferInitialTurn(rawBoard)?.let { currentSideToMove = it }
        }
        if (prev != null && prev.gameType == rawBoard.gameType && prev.pieceSignature() == sig) {
            return null // Unchanged board
        }

        var refinedBoard = rawBoard
        if (prev != null && prev.gameType == rawBoard.gameType) {
            if (rawBoard.gameType.isCheckers) {
                refinedBoard = preserveCheckersKings(prev, rawBoard)
            }
            if (autoDetectTurn) {
                inferTurnFromDiff(prev, refinedBoard)?.let { detected ->
                    currentSideToMove = detected
                }
            }
        }

        val committed = refinedBoard.copy(sideToMove = currentSideToMove)
        stableBoard = committed
        return committed
    }

    /** Infer the side to move when the first captured frame is already mid-game. */
    private fun inferInitialTurn(board: BoardState): Side? {
        val start = BoardState.startPosition(board.gameType, Side.WHITE)
        var whiteChanged = false
        var blackChanged = false
        for (i in board.cells.indices) {
            val initial = start.cells[i]
            val current = board.cells[i]
            if (initial != current) {
                if (initial.side == Side.WHITE || current.side == Side.WHITE) whiteChanged = true
                if (initial.side == Side.BLACK || current.side == Side.BLACK) blackChanged = true
            }
        }
        return when {
            whiteChanged && !blackChanged -> Side.BLACK
            blackChanged && !whiteChanged -> Side.WHITE
            else -> null
        }
    }

    private fun inferTurnFromDiff(prev: BoardState, curr: BoardState): Side? {
        var whiteChanged = 0
        var blackChanged = 0
        val n = curr.gridSize
        for (r in 0 until n) {
            for (c in 0 until n) {
                val p1 = prev.get(r, c)
                val p2 = curr.get(r, c)
                if (p1 != p2) {
                    if (p1.side == Side.WHITE || p2.side == Side.WHITE) whiteChanged++
                    if (p1.side == Side.BLACK || p2.side == Side.BLACK) blackChanged++
                }
            }
        }
        // If White piece relocated (disappeared + appeared) without Black changing or only losing captured piece
        val (prevW, prevB) = prev.countPieces()
        val (currW, currB) = curr.countPieces()

        if (currW == prevW && currB <= prevB && whiteChanged >= 2 && (blackChanged == 0 || currB < prevB)) {
            return Side.BLACK
        }
        if (currB == prevB && currW <= prevW && blackChanged >= 2 && (whiteChanged == 0 || currW < prevW)) {
            return Side.WHITE
        }
        return null
    }

    private fun preserveCheckersKings(prev: BoardState, curr: BoardState): BoardState {
        val n = curr.gridSize
        val updated = curr.cells.clone()

        for (side in listOf(Side.WHITE, Side.BLACK)) {
            val prevKingSquares = mutableListOf<Int>()
            val newSquares = mutableListOf<Int>()
            for (i in updated.indices) {
                val pPrev = prev.cells[i]
                val pCurr = curr.cells[i]
                if (pPrev.side == side && pPrev.type == PieceType.CHECKERS_KING && pCurr.isEmpty) {
                    prevKingSquares.add(i)
                }
                if (pCurr.side == side && pPrev.side != side) {
                    newSquares.add(i)
                }
            }
            if (prevKingSquares.size == 1 && newSquares.size == 1) {
                updated[newSquares[0]] = BoardPiece(side, PieceType.CHECKERS_KING)
            }
        }

        // Promotion row check
        for (c in 0 until n) {
            if (updated[0 * n + c] == BoardPiece(Side.WHITE, PieceType.CHECKERS_MAN)) {
                updated[0 * n + c] = BoardPiece(Side.WHITE, PieceType.CHECKERS_KING)
            }
            if (updated[(n - 1) * n + c] == BoardPiece(Side.BLACK, PieceType.CHECKERS_MAN)) {
                updated[(n - 1) * n + c] = BoardPiece(Side.BLACK, PieceType.CHECKERS_KING)
            }
        }

        return curr.copy(cells = updated)
    }
}
