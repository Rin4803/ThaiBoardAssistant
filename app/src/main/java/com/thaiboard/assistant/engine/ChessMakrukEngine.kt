package com.thaiboard.assistant.engine

import android.content.Context
import com.thaiboard.assistant.model.AssistantSettings
import com.thaiboard.assistant.model.BoardState
import com.thaiboard.assistant.model.EngineResult
import com.thaiboard.assistant.model.MoveSuggestion
import com.thaiboard.assistant.model.Side
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class ChessMakrukEngine(private val context: Context) {

    private val lock = ReentrantLock()
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null
    private var currentVariant: String = ""
    private var currentMultiPv: Int = -1

    fun analyze(board: BoardState, settings: AssistantSettings): EngineResult = lock.withLock {
        val variant = board.gameType.stockfishVariant
        val binary = File(context.applicationInfo.nativeLibraryDir, "libfairystockfish.so")
        if (!binary.exists()) {
            return EngineResult(
                gameType = board.gameType,
                sideToMove = board.sideToMove,
                suggestions = emptyList(),
                depth = 0,
                engineName = "Fairy-Stockfish",
                errorMessage = "ไม่พบไฟล์เอนจิน libfairystockfish.so (ต้อง build APK ผ่าน GitHub Actions หรือ NDK)"
            )
        }

        return try {
            ensureReady(binary, variant, settings.topMovesCount.coerceIn(1, 3))
            val fen = board.toFen()
            sendLine("position fen $fen")
            sendLine("go depth ${settings.maxDepth.coerceIn(1, 20)} movetime ${settings.thinkTimeMs.coerceIn(150, 5000)}")

            val pvMap = linkedMapOf<Int, ParsedInfo>()
            var bestMoveFallback: String? = null
            var highestDepth = 0

            while (true) {
                val line = reader?.readLine() ?: break
                if (line.startsWith("info ") && line.contains(" pv ")) {
                    val parsed = parseInfoLine(line, board.sideToMove)
                    if (parsed != null) {
                        pvMap[parsed.multiPv] = parsed
                        if (parsed.depth > highestDepth) highestDepth = parsed.depth
                    }
                } else if (line.startsWith("bestmove ")) {
                    bestMoveFallback = line.removePrefix("bestmove ").trim().split(" ").firstOrNull()
                    break
                }
            }

            val suggestions = pvMap.values
                .sortedBy { it.multiPv }
                .mapIndexedNotNull { idx, info ->
                    val coords = BoardState.parseUciMoveSquares(info.firstMove, board.gridSize)
                    if (coords.size < 2) return@mapIndexedNotNull null
                    MoveSuggestion(
                        rank = idx + 1,
                        path = coords,
                        scoreCp = info.whiteScoreCp,
                        mateIn = info.whiteMateIn,
                        notation = info.firstMove,
                        isPromotion = info.firstMove.length >= 5
                    )
                }.ifEmpty {
                    val bm = bestMoveFallback
                    if (!bm.isNullOrBlank() && bm != "(none)") {
                        val coords = BoardState.parseUciMoveSquares(bm, board.gridSize)
                        if (coords.size >= 2) {
                            listOf(
                                MoveSuggestion(
                                    rank = 1,
                                    path = coords,
                                    scoreCp = 0,
                                    notation = bm,
                                    isPromotion = bm.length >= 5
                                )
                            )
                        } else emptyList()
                    } else emptyList()
                }

            EngineResult(
                gameType = board.gameType,
                sideToMove = board.sideToMove,
                suggestions = suggestions,
                depth = highestDepth,
                engineName = "Fairy-Stockfish ($variant)"
            )
        } catch (e: Exception) {
            shutdownLocked()
            EngineResult(
                gameType = board.gameType,
                sideToMove = board.sideToMove,
                suggestions = emptyList(),
                depth = 0,
                engineName = "Fairy-Stockfish",
                errorMessage = "วิเคราะห์หมากรุกไม่สำเร็จ: ${e.message ?: "unknown error"}"
            )
        }
    }

    private fun ensureReady(binary: File, variant: String, multiPv: Int) {
        if (process == null || process?.isAlive != true) {
            val proc = ProcessBuilder(binary.absolutePath)
                .redirectErrorStream(true)
                .start()
            process = proc
            writer = BufferedWriter(OutputStreamWriter(proc.outputStream))
            reader = BufferedReader(InputStreamReader(proc.inputStream))
            currentVariant = ""
            currentMultiPv = -1

            sendLine("uci")
            readUntil("uciok")
            sendLine("setoption name Threads value 2")
            sendLine("setoption name Hash value 32")
        }

        if (currentVariant != variant) {
            sendLine("setoption name UCI_Variant value $variant")
            currentVariant = variant
        }
        if (currentMultiPv != multiPv) {
            sendLine("setoption name MultiPV value $multiPv")
            currentMultiPv = multiPv
        }
        sendLine("isready")
        readUntil("readyok")
    }

    private fun sendLine(cmd: String) {
        val w = writer ?: throw IllegalStateException("Engine writer is closed")
        w.write(cmd)
        w.newLine()
        w.flush()
    }

    private fun readUntil(marker: String) {
        val r = reader ?: throw IllegalStateException("Engine reader is closed")
        var count = 0
        while (count < 2000) {
            val line = r.readLine() ?: throw IllegalStateException("Engine exited while waiting for $marker")
            if (line.trim() == marker) return
            count++
        }
        throw IllegalStateException("Timeout waiting for $marker")
    }

    private data class ParsedInfo(
        val multiPv: Int,
        val depth: Int,
        val whiteScoreCp: Int,
        val whiteMateIn: Int?,
        val firstMove: String
    )

    private fun parseInfoLine(line: String, sideToMove: Side): ParsedInfo? {
        val tokens = line.trim().split(Regex("\\s+"))
        var depth = 0
        var multiPv = 1
        var cp: Int? = null
        var mate: Int? = null
        var firstMove: String? = null

        var i = 1
        while (i < tokens.size) {
            when (tokens[i]) {
                "depth" -> if (i + 1 < tokens.size) depth = tokens[++i].toIntOrNull() ?: 0
                "multipv" -> if (i + 1 < tokens.size) multiPv = tokens[++i].toIntOrNull() ?: 1
                "score" -> {
                    if (i + 2 < tokens.size) {
                        val kind = tokens[++i]
                        val value = tokens[++i].toIntOrNull() ?: 0
                        if (kind == "cp") {
                            cp = if (sideToMove == Side.WHITE) value else -value
                            mate = null
                        } else if (kind == "mate") {
                            mate = if (sideToMove == Side.WHITE) value else -value
                            cp = if ((mate ?: 0) > 0) 29000 else -29000
                        }
                    }
                }
                "pv" -> {
                    if (i + 1 < tokens.size) {
                        firstMove = tokens[i + 1]
                    }
                    break
                }
            }
            i++
        }

        val move = firstMove ?: return null
        if (cp == null && mate == null) return null
        return ParsedInfo(
            multiPv = multiPv,
            depth = depth,
            whiteScoreCp = cp ?: 0,
            whiteMateIn = mate,
            firstMove = move
        )
    }

    fun shutdown() = lock.withLock {
        shutdownLocked()
    }

    private fun shutdownLocked() {
        try {
            writer?.write("quit\n")
            writer?.flush()
        } catch (_: Exception) {
        }
        try {
            writer?.close()
        } catch (_: Exception) {
        }
        try {
            reader?.close()
        } catch (_: Exception) {
        }
        try {
            process?.destroy()
        } catch (_: Exception) {
        }
        writer = null
        reader = null
        process = null
        currentVariant = ""
        currentMultiPv = -1
    }
}
