package com.thaiboard.assistant.model

data class MoveSuggestion(
    val rank: Int,                         // 1 = best, 2 = 2nd, 3 = 3rd
    val path: List<SquareCoord>,           // Canonical coordinates (2 for chess/makruk/quiet, >=2 for multi-jump checkers)
    val scoreCp: Int,                      // Centipawn score from White perspective (+ = White better, - = Black better)
    val mateIn: Int? = null,               // Non-null when mate detected (positive = White mates, negative = Black mates)
    val notation: String,
    val capturedCount: Int = 0,
    val isPromotion: Boolean = false
) {
    fun formatScoreTh(): String {
        mateIn?.let { m ->
            val sideText = if (m > 0) "ขาวรุกจนใน" else "ดำรุกจนใน"
            return "$sideText ${kotlin.math.abs(m)}"
        }
        val pawns = scoreCp / 100.0
        return if (scoreCp >= 0) String.format("+%.1f", pawns) else String.format("%.1f", pawns)
    }

    /** Normalized [0f..1f] where 1f = total White advantage, 0.5f = equal, 0f = total Black advantage */
    fun evalBarFraction(): Float {
        mateIn?.let { return if (it > 0) 0.98f else 0.02f }
        val clamped = scoreCp.coerceIn(-1200, 1200)
        return (0.5f + clamped / 2400f).coerceIn(0.04f, 0.96f)
    }
}

data class EngineResult(
    val gameType: GameType,
    val sideToMove: Side,
    val suggestions: List<MoveSuggestion>,
    val depth: Int,
    val engineName: String,
    val errorMessage: String? = null
)
