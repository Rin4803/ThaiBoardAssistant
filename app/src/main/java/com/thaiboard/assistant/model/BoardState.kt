package com.thaiboard.assistant.model

data class SquareCoord(
    val row: Int,
    val col: Int
) {
    fun flipped(gridSize: Int): SquareCoord = SquareCoord(gridSize - 1 - row, gridSize - 1 - col)

    fun toAlgebraic(gridSize: Int): String {
        val file = ('a'.code + col).toChar()
        val rank = gridSize - row
        return "$file$rank"
    }
}

data class BoardState(
    val gameType: GameType,
    val cells: Array<BoardPiece>, // Canonical orientation: row 0 = top (Black), row N-1 = bottom (White)
    val sideToMove: Side = Side.WHITE
) {
    val gridSize: Int get() = gameType.gridSize

    fun get(row: Int, col: Int): BoardPiece {
        if (row !in 0 until gridSize || col !in 0 until gridSize) return BoardPiece.EMPTY_CELL
        return cells[row * gridSize + col]
    }

    fun copyWith(row: Int, col: Int, piece: BoardPiece, nextSide: Side = sideToMove): BoardState {
        val cloned = cells.clone()
        cloned[row * gridSize + col] = piece
        return BoardState(gameType, cloned, nextSide)
    }

    fun pieceSignature(): String {
        val sb = StringBuilder(cells.size * 2)
        for (p in cells) {
            sb.append(p.keyCode()).append(',')
        }
        return sb.toString()
    }

    fun toFen(): String {
        val sb = StringBuilder()
        for (r in 0 until gridSize) {
            var emptyRun = 0
            for (c in 0 until gridSize) {
                val p = get(r, c)
                if (p.isEmpty) {
                    emptyRun++
                } else {
                    if (emptyRun > 0) {
                        sb.append(emptyRun)
                        emptyRun = 0
                    }
                    sb.append(p.toFenChar())
                }
            }
            if (emptyRun > 0) sb.append(emptyRun)
            if (r < gridSize - 1) sb.append('/')
        }
        val stm = if (sideToMove == Side.WHITE) "w" else "b"
        val castling = if (gameType == GameType.CHESS) inferChessCastling() else "-"
        return "$sb $stm $castling - 0 1"
    }

    private fun inferChessCastling(): String {
        val sb = StringBuilder()
        val wk = get(7, 4) == BoardPiece(Side.WHITE, PieceType.CHESS_KING)
        if (wk && get(7, 7) == BoardPiece(Side.WHITE, PieceType.CHESS_ROOK)) sb.append('K')
        if (wk && get(7, 0) == BoardPiece(Side.WHITE, PieceType.CHESS_ROOK)) sb.append('Q')
        val bk = get(0, 4) == BoardPiece(Side.BLACK, PieceType.CHESS_KING)
        if (bk && get(0, 7) == BoardPiece(Side.BLACK, PieceType.CHESS_ROOK)) sb.append('k')
        if (bk && get(0, 0) == BoardPiece(Side.BLACK, PieceType.CHESS_ROOK)) sb.append('q')
        return if (sb.isEmpty()) "-" else sb.toString()
    }

    fun toCheckersIntArray(): IntArray {
        val out = IntArray(gridSize * gridSize)
        for (i in cells.indices) {
            val p = cells[i]
            out[i] = when {
                p.isEmpty -> 0
                p.side == Side.WHITE && p.type == PieceType.CHECKERS_MAN -> 1
                p.side == Side.WHITE && p.type == PieceType.CHECKERS_KING -> 2
                p.side == Side.BLACK && p.type == PieceType.CHECKERS_MAN -> -1
                p.side == Side.BLACK && p.type == PieceType.CHECKERS_KING -> -2
                else -> 0
            }
        }
        return out
    }

    fun countPieces(): Pair<Int, Int> {
        var w = 0
        var b = 0
        for (p in cells) {
            if (p.side == Side.WHITE) w++
            else if (p.side == Side.BLACK) b++
        }
        return w to b
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BoardState) return false
        return gameType == other.gameType && sideToMove == other.sideToMove && cells.contentEquals(other.cells)
    }

    override fun hashCode(): Int {
        var res = gameType.hashCode()
        res = 31 * res + cells.contentHashCode()
        res = 31 * res + sideToMove.hashCode()
        return res
    }

    companion object {
        fun startPosition(gameType: GameType, sideToMove: Side = Side.WHITE): BoardState {
            val n = gameType.gridSize
            val cells = Array(n * n) { BoardPiece.EMPTY_CELL }

            when (gameType) {
                GameType.CHESS -> {
                    val back = listOf(
                        PieceType.CHESS_ROOK, PieceType.CHESS_KNIGHT, PieceType.CHESS_BISHOP,
                        PieceType.CHESS_QUEEN, PieceType.CHESS_KING,
                        PieceType.CHESS_BISHOP, PieceType.CHESS_KNIGHT, PieceType.CHESS_ROOK
                    )
                    for (c in 0 until 8) {
                        cells[0 * 8 + c] = BoardPiece(Side.BLACK, back[c])
                        cells[1 * 8 + c] = BoardPiece(Side.BLACK, PieceType.CHESS_PAWN)
                        cells[6 * 8 + c] = BoardPiece(Side.WHITE, PieceType.CHESS_PAWN)
                        cells[7 * 8 + c] = BoardPiece(Side.WHITE, back[c])
                    }
                }
                GameType.MAKRUK -> {
                    // Fairy-Stockfish startFen: rnsmksnr/8/pppppppp/8/8/PPPPPPPP/8/RNSKMSNR
                    val blackBack = listOf(
                        PieceType.MAKRUK_RUA, PieceType.MAKRUK_MA, PieceType.MAKRUK_KHON,
                        PieceType.MAKRUK_MET, PieceType.MAKRUK_KHUN,
                        PieceType.MAKRUK_KHON, PieceType.MAKRUK_MA, PieceType.MAKRUK_RUA
                    )
                    val whiteBack = listOf(
                        PieceType.MAKRUK_RUA, PieceType.MAKRUK_MA, PieceType.MAKRUK_KHON,
                        PieceType.MAKRUK_KHUN, PieceType.MAKRUK_MET,
                        PieceType.MAKRUK_KHON, PieceType.MAKRUK_MA, PieceType.MAKRUK_RUA
                    )
                    for (c in 0 until 8) {
                        cells[0 * 8 + c] = BoardPiece(Side.BLACK, blackBack[c])
                        cells[2 * 8 + c] = BoardPiece(Side.BLACK, PieceType.MAKRUK_BIA)
                        cells[5 * 8 + c] = BoardPiece(Side.WHITE, PieceType.MAKRUK_BIA)
                        cells[7 * 8 + c] = BoardPiece(Side.WHITE, whiteBack[c])
                    }
                }
                GameType.THAI_CHECKERS, GameType.INTERNATIONAL_CHECKERS, GameType.AMERICAN_CHECKERS -> {
                    val rowsPerSide = when (gameType) {
                        GameType.THAI_CHECKERS -> 2
                        GameType.AMERICAN_CHECKERS -> 3
                        GameType.INTERNATIONAL_CHECKERS -> 4
                        else -> 2
                    }
                    for (r in 0 until n) {
                        for (c in 0 until n) {
                            if ((r + c) % 2 != 1) continue
                            if (r < rowsPerSide) {
                                cells[r * n + c] = BoardPiece(Side.BLACK, PieceType.CHECKERS_MAN)
                            } else if (r >= n - rowsPerSide) {
                                cells[r * n + c] = BoardPiece(Side.WHITE, PieceType.CHECKERS_MAN)
                            }
                        }
                    }
                }
            }

            return BoardState(gameType, cells, sideToMove)
        }

        fun parseUciMoveSquares(uci: String, gridSize: Int = 8): List<SquareCoord> {
            if (uci.length < 4) return emptyList()
            val c1 = uci[0] - 'a'
            val r1 = gridSize - (uci[1] - '0')
            val c2 = uci[2] - 'a'
            val r2 = gridSize - (uci[3] - '0')
            if (c1 !in 0 until gridSize || r1 !in 0 until gridSize ||
                c2 !in 0 until gridSize || r2 !in 0 until gridSize) {
                return emptyList()
            }
            return listOf(SquareCoord(r1, c1), SquareCoord(r2, c2))
        }
    }
}
