package com.thaiboard.assistant

import com.thaiboard.assistant.model.BoardPiece
import com.thaiboard.assistant.model.BoardState
import com.thaiboard.assistant.model.GameType
import com.thaiboard.assistant.model.PieceType
import com.thaiboard.assistant.model.Side
import com.thaiboard.assistant.model.SquareCoord
import com.thaiboard.assistant.vision.BoardStateTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BoardModelAndFenTest {

    @Test
    fun makrukStartFenMatchesFairyStockfish() {
        val board = BoardState.startPosition(GameType.MAKRUK, Side.WHITE)
        assertEquals("rnsmksnr/8/pppppppp/8/8/PPPPPPPP/8/RNSKMSNR w - - 0 1", board.toFen())
    }

    @Test
    fun chessStartFenMatchesStandard() {
        val board = BoardState.startPosition(GameType.CHESS, Side.WHITE)
        assertEquals("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1", board.toFen())
    }

    @Test
    fun thaiCheckersInitialCountsEightPerSide() {
        val board = BoardState.startPosition(GameType.THAI_CHECKERS, Side.WHITE)
        val (w, b) = board.countPieces()
        assertEquals(8, w)
        assertEquals(8, b)
        assertEquals(8, board.gridSize)
    }

    @Test
    fun internationalCheckersInitialCountsTwentyPerSide() {
        val board = BoardState.startPosition(GameType.INTERNATIONAL_CHECKERS, Side.WHITE)
        val (w, b) = board.countPieces()
        assertEquals(20, w)
        assertEquals(20, b)
        assertEquals(10, board.gridSize)
    }

    @Test
    fun parseUciMoveCoordinates() {
        val squares = BoardState.parseUciMoveSquares("e2e4", 8)
        assertEquals(listOf(SquareCoord(6, 4), SquareCoord(4, 4)), squares)
    }

    @Test
    fun trackerRequiresTwoMatchingFramesAndDetectsTurnFlip() {
        val tracker = BoardStateTracker()
        tracker.reset(Side.WHITE)

        val start = BoardState.startPosition(GameType.THAI_CHECKERS, Side.WHITE)
        assertNull(tracker.onFrameRecognized(start, autoDetectTurn = true))
        val stabilizedStart = tracker.onFrameRecognized(start, autoDetectTurn = true)
        assertNotNull(stabilizedStart)
        assertEquals(Side.WHITE, stabilizedStart!!.sideToMove)

        // Move white man from (6,1) to (5,2)
        val afterWhite = start
            .copyWith(6, 1, BoardPiece.EMPTY_CELL)
            .copyWith(5, 2, BoardPiece(Side.WHITE, PieceType.CHECKERS_MAN))

        assertNull(tracker.onFrameRecognized(afterWhite, autoDetectTurn = true))
        val stabilizedAfter = tracker.onFrameRecognized(afterWhite, autoDetectTurn = true)
        assertNotNull(stabilizedAfter)
        assertEquals(Side.BLACK, stabilizedAfter!!.sideToMove)
    }
}
