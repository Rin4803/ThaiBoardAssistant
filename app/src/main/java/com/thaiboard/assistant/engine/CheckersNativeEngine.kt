package com.thaiboard.assistant.engine

import com.thaiboard.assistant.model.BoardState
import com.thaiboard.assistant.model.EngineResult
import com.thaiboard.assistant.model.GameType
import com.thaiboard.assistant.model.MoveSuggestion
import com.thaiboard.assistant.model.Side
import com.thaiboard.assistant.model.SquareCoord

data class CheckersLegalMove(
    val path: List<SquareCoord>,
    val captured: List<SquareCoord>,
    val promotes: Boolean
)

class CheckersNativeEngine {

    private external fun nativeSearch(
        cellsArray: IntArray,
        sideToMove: Int,
        variantCode: Int,
        maxDepth: Int,
        timeLimitMs: Int,
        multiPv: Int,
        overrideMajorityRule: Boolean,
        immediateCaptureRemoval: Boolean
    ): String

    private external fun nativeLegalMoves(
        cellsArray: IntArray,
        sideToMove: Int,
        variantCode: Int,
        overrideMajorityRule: Boolean,
        immediateCaptureRemoval: Boolean
    ): String

    fun legalMoves(
        board: BoardState,
        majorityRuleOverride: Boolean = false,
        immediateRemoval: Boolean = true
    ): List<CheckersLegalMove> {
        if (!nativeLoaded || !board.gameType.isCheckers) return emptyList()
        val n = board.gridSize
        val sideInt = if (board.sideToMove == Side.WHITE) 1 else -1
        val raw = nativeLegalMoves(
            board.toCheckersIntArray(),
            sideInt,
            board.gameType.checkersVariantCode,
            majorityRuleOverride,
            immediateRemoval
        )
        if (raw.isBlank()) return emptyList()
        return raw.split(";").mapNotNull { entry ->
            val parts = entry.split("|")
            if (parts.size < 3) return@mapNotNull null
            val path = parts[0].split(",").mapNotNull { it.toIntOrNull() }
                .map { SquareCoord(it / n, it % n) }
            if (path.size < 2) return@mapNotNull null
            val promotes = parts[1] == "1"
            val captured = if (parts[2].isBlank()) emptyList() else {
                parts[2].split(",").mapNotNull { it.toIntOrNull() }
                    .map { SquareCoord(it / n, it % n) }
            }
            CheckersLegalMove(path, captured, promotes)
        }
    }

    fun analyze(
        board: BoardState,
        maxDepth: Int,
        timeLimitMs: Int,
        multiPv: Int,
        majorityRuleOverride: Boolean,
        immediateRemoval: Boolean
    ): EngineResult {
        if (!nativeLoaded) {
            return EngineResult(
                gameType = board.gameType,
                sideToMove = board.sideToMove,
                suggestions = emptyList(),
                depth = 0,
                engineName = "Checkers C++",
                errorMessage = "ไม่พบไลบรารี checkers_jni"
            )
        }
        val n = board.gridSize
        val sideInt = if (board.sideToMove == Side.WHITE) 1 else -1
        val raw = nativeSearch(
            board.toCheckersIntArray(),
            sideInt,
            board.gameType.checkersVariantCode,
            maxDepth.coerceIn(1, 18),
            timeLimitMs.coerceIn(100, 5000),
            multiPv.coerceIn(1, 3),
            majorityRuleOverride,
            immediateRemoval
        )
        if (raw == "ERR" || !raw.contains("|")) {
            return EngineResult(
                gameType = board.gameType,
                sideToMove = board.sideToMove,
                suggestions = emptyList(),
                depth = 0,
                engineName = "Checkers C++",
                errorMessage = "รูปแบบกระดานหมากฮอสไม่ถูกต้อง"
            )
        }

        val topParts = raw.split("|", limit = 3)
        val depth = topParts[0].toIntOrNull() ?: 0
        val linesRaw = topParts.getOrElse(2) { "" }
        if (linesRaw.isBlank()) {
            return EngineResult(
                gameType = board.gameType,
                sideToMove = board.sideToMove,
                suggestions = emptyList(),
                depth = depth,
                engineName = "Checkers C++"
            )
        }

        val suggestions = linesRaw.split(";").mapIndexedNotNull { idx, item ->
            val segs = item.split(":", limit = 4)
            if (segs.size < 3) return@mapIndexedNotNull null
            val rawScore = segs[0].toIntOrNull() ?: 0
            val whiteScore = if (board.sideToMove == Side.WHITE) rawScore else -rawScore
            val promotes = segs[1] == "1"
            val path = segs[2].split(",").mapNotNull { it.toIntOrNull() }
                .map { SquareCoord(it / n, it % n) }
            if (path.size < 2) return@mapIndexedNotNull null

            val capStr = segs.getOrElse(3) { "" }
            val capCount = if (capStr.isBlank()) 0 else capStr.split(",").size

            val isWinScore = kotlin.math.abs(whiteScore) >= 29000
            val mateIn = if (isWinScore) {
                val plies = (30000 - kotlin.math.abs(whiteScore)).coerceAtLeast(1)
                if (whiteScore > 0) (plies + 1) / 2 else -((plies + 1) / 2)
            } else null

            val notation = path.joinToString(if (capCount > 0) "x" else "-") { it.toAlgebraic(n) }
            MoveSuggestion(
                rank = idx + 1,
                path = path,
                scoreCp = whiteScore,
                mateIn = mateIn,
                notation = notation,
                capturedCount = capCount,
                isPromotion = promotes
            )
        }

        return EngineResult(
            gameType = board.gameType,
            sideToMove = board.sideToMove,
            suggestions = suggestions,
            depth = depth,
            engineName = when (board.gameType) {
                GameType.THAI_CHECKERS -> "Thai Checkers Engine"
                GameType.INTERNATIONAL_CHECKERS -> "International Draughts Engine"
                else -> "Checkers Engine"
            }
        )
    }

    companion object {
        val nativeLoaded: Boolean = try {
            System.loadLibrary("checkers_jni")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }
}
