package com.thaiboard.assistant.ui

import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.thaiboard.assistant.databinding.ActivityPracticeBinding
import com.thaiboard.assistant.engine.CheckersLegalMove
import com.thaiboard.assistant.engine.UnifiedEngineManager
import com.thaiboard.assistant.model.BoardPiece
import com.thaiboard.assistant.model.BoardState
import com.thaiboard.assistant.model.GameType
import com.thaiboard.assistant.model.MoveSuggestion
import com.thaiboard.assistant.model.PieceType
import com.thaiboard.assistant.model.Side
import com.thaiboard.assistant.model.SquareCoord
import com.thaiboard.assistant.storage.ProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PracticeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPracticeBinding
    private lateinit var profileRepo: ProfileRepository
    private lateinit var engineManager: UnifiedEngineManager

    private var currentBoard: BoardState = BoardState.startPosition(GameType.THAI_CHECKERS)
    private var selected: SquareCoord? = null
    private var legalCheckers: List<CheckersLegalMove> = emptyList()
    private var lastSuggestions: List<MoveSuggestion> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPracticeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        profileRepo = ProfileRepository(this)
        engineManager = UnifiedEngineManager(this, profileRepo)

        val games = GameType.entries
        binding.spinnerPracticeGame.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            games.map { it.displayNameTh }
        )
        binding.spinnerPracticeGame.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                resetGame(games[pos])
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.practiceBoardView.onSquareClicked = { coord -> handleSquareTap(coord) }
        binding.btnPracticeReset.setOnClickListener { resetGame(currentBoard.gameType) }
        binding.btnPracticeAnalyze.setOnClickListener { runAnalysis() }
        binding.btnPracticeAiMove.setOnClickListener { runAnalysis(applyBestMove = true) }

        resetGame(GameType.THAI_CHECKERS)
    }

    private fun resetGame(type: GameType) {
        currentBoard = BoardState.startPosition(type, Side.WHITE)
        selected = null
        lastSuggestions = emptyList()
        refreshLegalMovesAndRedraw()
        binding.txtPracticeStatus.text = "เริ่มเกม ${type.displayNameTh} — ตาขาวเดิน"
    }

    private fun handleSquareTap(coord: SquareCoord) {
        val sel = selected
        val tappedPiece = currentBoard.get(coord.row, coord.col)

        if (sel == null) {
            if (!tappedPiece.isEmpty && tappedPiece.side == currentBoard.sideToMove) {
                selected = coord
                refreshLegalMovesAndRedraw()
            }
            return
        }

        if (sel == coord) {
            selected = null
            refreshLegalMovesAndRedraw()
            return
        }

        if (!tappedPiece.isEmpty && tappedPiece.side == currentBoard.sideToMove) {
            selected = coord
            refreshLegalMovesAndRedraw()
            return
        }

        if (currentBoard.gameType.isCheckers) {
            val matching = legalCheckers.firstOrNull {
                it.path.first() == sel && it.path.last() == coord
            }
            if (matching == null) {
                Toast.makeText(this, "ตาเดินไม่ถูกต้อง (ตรวจว่ามีตาบังคับกินหรือไม่)", Toast.LENGTH_SHORT).show()
                return
            }
            applyCheckersMove(matching)
        } else {
            applyChessOrMakrukMove(sel, coord)
        }
    }

    private fun applyCheckersMove(move: CheckersLegalMove) {
        val n = currentBoard.gridSize
        val cells = currentBoard.cells.clone()
        val from = move.path.first()
        val to = move.path.last()
        var piece = cells[from.row * n + from.col]
        cells[from.row * n + from.col] = BoardPiece.EMPTY_CELL
        for (cap in move.captured) {
            cells[cap.row * n + cap.col] = BoardPiece.EMPTY_CELL
        }
        if (move.promotes) {
            piece = BoardPiece(piece.side, PieceType.CHECKERS_KING)
        }
        cells[to.row * n + to.col] = piece

        currentBoard = BoardState(currentBoard.gameType, cells, currentBoard.sideToMove.opposite())
        selected = null
        lastSuggestions = emptyList()
        refreshLegalMovesAndRedraw()
        binding.txtPracticeStatus.text = "ตา${if (currentBoard.sideToMove == Side.WHITE) "ขาว" else "ดำ"}เดิน"
    }

    private fun applyChessOrMakrukMove(from: SquareCoord, to: SquareCoord) {
        val n = currentBoard.gridSize
        val cells = currentBoard.cells.clone()
        var piece = cells[from.row * n + from.col]
        cells[from.row * n + from.col] = BoardPiece.EMPTY_CELL

        // Auto-promote Pawn/Bia
        if (piece.type == PieceType.CHESS_PAWN && ((piece.side == Side.WHITE && to.row == 0) || (piece.side == Side.BLACK && to.row == 7))) {
            piece = BoardPiece(piece.side, PieceType.CHESS_QUEEN)
        } else if (piece.type == PieceType.MAKRUK_BIA && ((piece.side == Side.WHITE && to.row <= 2) || (piece.side == Side.BLACK && to.row >= 5))) {
            piece = BoardPiece(piece.side, PieceType.MAKRUK_MET)
        }
        cells[to.row * n + to.col] = piece

        currentBoard = BoardState(currentBoard.gameType, cells, currentBoard.sideToMove.opposite())
        selected = null
        lastSuggestions = emptyList()
        refreshLegalMovesAndRedraw()
        binding.txtPracticeStatus.text = "ตา${if (currentBoard.sideToMove == Side.WHITE) "ขาว" else "ดำ"}เดิน"
    }

    private fun refreshLegalMovesAndRedraw() {
        legalCheckers = if (currentBoard.gameType.isCheckers) {
            engineManager.legalCheckersMoves(currentBoard)
        } else emptyList()

        val targets = if (selected != null && currentBoard.gameType.isCheckers) {
            legalCheckers.filter { it.path.first() == selected }.map { it.path.last() }.toSet()
        } else emptySet()

        binding.practiceBoardView.setState(currentBoard, lastSuggestions, selected, targets)
    }

    private fun runAnalysis(applyBestMove: Boolean = false) {
        val snapshot = currentBoard
        binding.txtPracticeStatus.text = "กำลังวิเคราะห์..."
        lifecycleScope.launch {
            val res = withContext(Dispatchers.Default) {
                engineManager.analyze(snapshot)
            }
            if (res.errorMessage != null) {
                binding.txtPracticeStatus.text = res.errorMessage
                return@launch
            }
            if (res.suggestions.isEmpty()) {
                binding.txtPracticeStatus.text = "ไม่มีตาเดินเหลือแล้ว"
                return@launch
            }
            lastSuggestions = res.suggestions
            val top = res.suggestions.first()
            binding.txtPracticeStatus.text = "${res.engineName} (ลึก ${res.depth}): ${top.notation} (${top.formatScoreTh()})"

            if (applyBestMove && top.path.size >= 2) {
                if (snapshot.gameType.isCheckers) {
                    val match = legalCheckers.firstOrNull { it.path == top.path }
                        ?: legalCheckers.firstOrNull {
                            it.path.first() == top.path.first() && it.path.last() == top.path.last()
                        }
                    if (match != null) {
                        applyCheckersMove(match)
                        return@launch
                    }
                } else {
                    applyChessOrMakrukMove(top.path.first(), top.path.last())
                    return@launch
                }
            }
            refreshLegalMovesAndRedraw()
        }
    }

    override fun onDestroy() {
        engineManager.shutdown()
        super.onDestroy()
    }
}
