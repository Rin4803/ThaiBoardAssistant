package com.thaiboard.assistant.model

enum class Side {
    WHITE,
    BLACK;

    fun opposite(): Side = if (this == WHITE) BLACK else WHITE
}

enum class PieceType(
    val templateCode: String,
    val thaiShort: String
) {
    EMPTY(".", ""),

    // Western Chess
    CHESS_PAWN("P", "P"),
    CHESS_KNIGHT("N", "N"),
    CHESS_BISHOP("B", "B"),
    CHESS_ROOK("R", "R"),
    CHESS_QUEEN("Q", "Q"),
    CHESS_KING("K", "K"),

    // Makruk (Thai Chess) — matches Fairy-Stockfish piece letters
    MAKRUK_BIA("P", "บ"),
    MAKRUK_MA("N", "ม"),
    MAKRUK_KHON("S", "ค"),
    MAKRUK_RUA("R", "ร"),
    MAKRUK_MET("M", "ด"),
    MAKRUK_KHUN("K", "ข"),

    // Checkers (Thai / International / American)
    CHECKERS_MAN("C", "เบี้ย"),
    CHECKERS_KING("H", "ฮอส")
}

data class BoardPiece(
    val side: Side? = null,
    val type: PieceType = PieceType.EMPTY
) {
    val isEmpty: Boolean get() = type == PieceType.EMPTY || side == null

    fun keyCode(): String {
        if (isEmpty) return "."
        val prefix = if (side == Side.WHITE) "w" else "b"
        return prefix + type.templateCode
    }

    fun toFenChar(): Char {
        if (isEmpty) return '1'
        val base = when (type) {
            PieceType.CHESS_PAWN, PieceType.MAKRUK_BIA -> 'P'
            PieceType.CHESS_KNIGHT, PieceType.MAKRUK_MA -> 'N'
            PieceType.CHESS_BISHOP -> 'B'
            PieceType.MAKRUK_KHON -> 'S'
            PieceType.CHESS_ROOK, PieceType.MAKRUK_RUA -> 'R'
            PieceType.CHESS_QUEEN -> 'Q'
            PieceType.MAKRUK_MET -> 'M'
            PieceType.CHESS_KING, PieceType.MAKRUK_KHUN -> 'K'
            PieceType.CHECKERS_MAN -> 'C'
            PieceType.CHECKERS_KING -> 'H'
            PieceType.EMPTY -> '1'
        }
        return if (side == Side.WHITE) base else base.lowercaseChar()
    }

    fun displayLabel(): String {
        if (isEmpty) return ""
        return when (type) {
            PieceType.CHESS_KING -> if (side == Side.WHITE) "♔" else "♚"
            PieceType.CHESS_QUEEN -> if (side == Side.WHITE) "♕" else "♛"
            PieceType.CHESS_ROOK -> if (side == Side.WHITE) "♖" else "♜"
            PieceType.CHESS_BISHOP -> if (side == Side.WHITE) "♗" else "♝"
            PieceType.CHESS_KNIGHT -> if (side == Side.WHITE) "♘" else "♞"
            PieceType.CHESS_PAWN -> if (side == Side.WHITE) "♙" else "♟"
            PieceType.MAKRUK_KHUN -> "ข"
            PieceType.MAKRUK_MET -> "ม็"
            PieceType.MAKRUK_KHON -> "ค"
            PieceType.MAKRUK_MA -> "ม"
            PieceType.MAKRUK_RUA -> "ร"
            PieceType.MAKRUK_BIA -> "บ"
            PieceType.CHECKERS_MAN -> "●"
            PieceType.CHECKERS_KING -> "♛"
            PieceType.EMPTY -> ""
        }
    }

    companion object {
        val EMPTY_CELL = BoardPiece(null, PieceType.EMPTY)

        fun fromKeyCode(code: String, gameType: GameType): BoardPiece {
            if (code == "." || code.length < 2) return EMPTY_CELL
            val side = if (code[0] == 'w') Side.WHITE else Side.BLACK
            val p = code[1].uppercaseChar()
            val type = when {
                gameType == GameType.MAKRUK -> when (p) {
                    'P' -> PieceType.MAKRUK_BIA
                    'N' -> PieceType.MAKRUK_MA
                    'S' -> PieceType.MAKRUK_KHON
                    'R' -> PieceType.MAKRUK_RUA
                    'M' -> PieceType.MAKRUK_MET
                    'K' -> PieceType.MAKRUK_KHUN
                    else -> PieceType.EMPTY
                }
                gameType == GameType.CHESS -> when (p) {
                    'P' -> PieceType.CHESS_PAWN
                    'N' -> PieceType.CHESS_KNIGHT
                    'B' -> PieceType.CHESS_BISHOP
                    'R' -> PieceType.CHESS_ROOK
                    'Q' -> PieceType.CHESS_QUEEN
                    'K' -> PieceType.CHESS_KING
                    else -> PieceType.EMPTY
                }
                else -> when (p) {
                    'C' -> PieceType.CHECKERS_MAN
                    'H' -> PieceType.CHECKERS_KING
                    else -> PieceType.EMPTY
                }
            }
            return if (type == PieceType.EMPTY) EMPTY_CELL else BoardPiece(side, type)
        }
    }
}
