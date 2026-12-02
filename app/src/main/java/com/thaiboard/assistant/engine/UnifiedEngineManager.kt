package com.thaiboard.assistant.engine

import android.content.Context
import com.thaiboard.assistant.model.AssistantSettings
import com.thaiboard.assistant.model.BoardState
import com.thaiboard.assistant.model.EngineResult
import com.thaiboard.assistant.model.GameType
import com.thaiboard.assistant.model.MoveSuggestion
import com.thaiboard.assistant.model.Side
import com.thaiboard.assistant.storage.ProfileRepository

class UnifiedEngineManager(
    context: Context,
    private val profileRepository: ProfileRepository
) {
    private val chessMakrukEngine = ChessMakrukEngine(context)
    private val checkersEngine = CheckersNativeEngine()

    fun analyze(board: BoardState, settings: AssistantSettings = profileRepository.loadSettings()): EngineResult {
        return if (board.gameType.isCheckers) {
            checkersEngine.analyze(
                board = board,
                maxDepth = settings.maxDepth,
                timeLimitMs = settings.thinkTimeMs,
                multiPv = settings.topMovesCount,
                majorityRuleOverride = if (board.gameType == GameType.INTERNATIONAL_CHECKERS) true
                else settings.thaiCheckersMajorityRule,
                immediateRemoval = if (board.gameType == GameType.THAI_CHECKERS) settings.thaiCheckersImmediateRemoval
                else false
            )
        } else {
            chessMakrukEngine.analyze(board, settings)
        }
    }

    fun legalCheckersMoves(board: BoardState): List<CheckersLegalMove> {
        val settings = profileRepository.loadSettings()
        return checkersEngine.legalMoves(
            board = board,
            majorityRuleOverride = if (board.gameType == GameType.INTERNATIONAL_CHECKERS) true
            else settings.thaiCheckersMajorityRule,
            immediateRemoval = if (board.gameType == GameType.THAI_CHECKERS) settings.thaiCheckersImmediateRemoval
            else false
        )
    }

    fun shutdown() {
        chessMakrukEngine.shutdown()
    }
}
