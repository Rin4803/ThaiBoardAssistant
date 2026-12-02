package com.thaiboard.assistant.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.thaiboard.assistant.databinding.ActivityScreenshotTestBinding
import com.thaiboard.assistant.engine.UnifiedEngineManager
import com.thaiboard.assistant.model.BoardPiece
import com.thaiboard.assistant.model.BoardProfile
import com.thaiboard.assistant.model.BoardState
import com.thaiboard.assistant.model.PieceType
import com.thaiboard.assistant.model.Side
import com.thaiboard.assistant.model.SquareCoord
import com.thaiboard.assistant.storage.ProfileRepository
import com.thaiboard.assistant.vision.BoardDetector
import com.thaiboard.assistant.vision.BoardRecognizer
import com.thaiboard.assistant.vision.PieceTemplateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Allows picking a screenshot of WePlay, Chess.com, or any Thai board app
 * to calibrate the grid, learn starting pieces, test recognition, and teach individual squares (e.g. King/ฮอส).
 */
class ScreenshotTestActivity : AppCompatActivity() {

    private lateinit var binding: ActivityScreenshotTestBinding
    private lateinit var profileRepo: ProfileRepository
    private lateinit var templateStore: PieceTemplateStore
    private lateinit var recognizer: BoardRecognizer
    private lateinit var engineManager: UnifiedEngineManager

    private var profiles: MutableList<BoardProfile> = mutableListOf()
    private var activeProfile: BoardProfile? = null
    private var loadedBitmap: Bitmap? = null
    private var lastRecognizedBoard: BoardState? = null
    private var currentSide = Side.WHITE

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) loadImageFromUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityScreenshotTestBinding.inflate(layoutInflater)
        setContentView(binding.root)

        profileRepo = ProfileRepository(this)
        templateStore = PieceTemplateStore(this)
        recognizer = BoardRecognizer(templateStore)
        engineManager = UnifiedEngineManager(this, profileRepo)

        setupProfilesSpinner()
        setupButtons()
    }

    private fun setupProfilesSpinner() {
        profiles = profileRepo.loadProfiles()
        val cur = profileRepo.getActiveProfile()
        activeProfile = cur

        binding.spinnerTestProfile.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            profiles.map { "${it.name} (${it.templateCount})" }
        )
        val idx = profiles.indexOfFirst { it.id == cur.id }.coerceAtLeast(0)
        binding.spinnerTestProfile.setSelection(idx)
        binding.spinnerTestProfile.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                activeProfile = profiles.getOrNull(pos)
                activeProfile?.let {
                    profileRepo.setActiveProfileId(it.id)
                    updateCropLabel(it)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun setupButtons() {
        binding.btnPickScreenshot.setOnClickListener { pickImageLauncher.launch("image/*") }

        binding.btnTestAutoDetect.setOnClickListener {
            val bmp = loadedBitmap ?: return@setOnClickListener
            val prof = activeProfile ?: return@setOnClickListener
            lifecycleScope.launch {
                val detected = withContext(Dispatchers.Default) {
                    BoardDetector.detectBoardRect(bmp, prof.gameType.gridSize)
                }
                if (detected != null) {
                    val updated = prof.copy(boardRectNorm = detected)
                    activeProfile = updated
                    profileRepo.upsertProfile(updated)
                    updateCropLabel(updated)
                    Toast.makeText(this@ScreenshotTestActivity, "ตรวจจับตารางกระดานสำเร็จ", Toast.LENGTH_SHORT).show()
                    runRecognitionAndAnalyze()
                } else {
                    Toast.makeText(this@ScreenshotTestActivity, "ยังไม่พบกรอบอัตโนมัติ ลองปรับค่าตำแหน่งด้านล่างหรือใช้กล่องปรับบน Overlay", Toast.LENGTH_LONG).show()
                }
            }
        }

        binding.btnTestLearnStart.setOnClickListener {
            val bmp = loadedBitmap ?: return@setOnClickListener
            val prof = activeProfile ?: return@setOnClickListener
            lifecycleScope.launch {
                val learned = withContext(Dispatchers.Default) {
                    recognizer.learnFromStartBoard(bmp, prof)
                }
                val updated = prof.copy(templateCount = learned.size)
                activeProfile = updated
                profileRepo.upsertProfile(updated)
                Toast.makeText(this@ScreenshotTestActivity, "บันทึกรูปแบบหมาก ${learned.size} ตัวอย่างแล้ว", Toast.LENGTH_SHORT).show()
                runRecognitionAndAnalyze()
            }
        }

        binding.btnTestAnalyze.setOnClickListener {
            runRecognitionAndAnalyze()
        }

        binding.btnTestFlipTurn.setOnClickListener {
            currentSide = currentSide.opposite()
            runRecognitionAndAnalyze()
        }

        binding.btnTestFlipSide.setOnClickListener {
            val prof = activeProfile ?: return@setOnClickListener
            val updated = prof.copy(bottomColor = prof.bottomColor.opposite())
            activeProfile = updated
            profileRepo.upsertProfile(updated)
            updateCropLabel(updated)
            runRecognitionAndAnalyze()
        }

        binding.previewBoardView.onSquareClicked = { coord ->
            showTeachSquareDialog(coord)
        }
    }

    private fun loadImageFromUri(uri: Uri) {
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val bmp = BitmapFactory.decodeStream(stream)
                loadedBitmap?.recycle()
                loadedBitmap = bmp
                binding.imgScreenshotPreview.setImageBitmap(bmp)
                runRecognitionAndAnalyze()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "โหลดภาพไม่สำเร็จ: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun runRecognitionAndAnalyze() {
        val bmp = loadedBitmap ?: return
        val prof = activeProfile ?: return
        binding.txtTestResult.text = "กำลังอ่านกระดานและวิเคราะห์..."

        lifecycleScope.launch {
            val (recog, engineRes) = withContext(Dispatchers.Default) {
                val r = recognizer.recognize(bmp, prof, currentSide)
                val e = engineManager.analyze(r.boardState)
                r to e
            }
            lastRecognizedBoard = recog.boardState
            binding.previewBoardView.setState(recog.boardState, engineRes.suggestions)

            val top = engineRes.suggestions.firstOrNull()
            val msg = buildString {
                append("ตรวจพบ ${recog.occupiedCount} ตัว")
                append(if (recog.usedTemplates) " (ใช้เทมเพลต)" else " (โหมดอัตโนมัติ)")
                append("\n")
                if (top != null) {
                    append("แนะนำ: ${top.notation} (${top.formatScoreTh()}) | ลึก ${engineRes.depth}")
                } else {
                    append(engineRes.errorMessage ?: recog.warningMessage ?: "ไม่พบตาเดิน")
                }
                recog.warningMessage?.let { append("\nหมายเหตุ: $it") }
            }
            binding.txtTestResult.text = msg
        }
    }

    private fun showTeachSquareDialog(coord: SquareCoord) {
        val bmp = loadedBitmap ?: return
        val prof = activeProfile ?: return
        val choices = if (prof.gameType.isCheckers) {
            listOf(
                "เบี้ยขาว (White Man)" to BoardPiece(Side.WHITE, PieceType.CHECKERS_MAN),
                "ฮอสขาว (White King)" to BoardPiece(Side.WHITE, PieceType.CHECKERS_KING),
                "เบี้ยดำ (Black Man)" to BoardPiece(Side.BLACK, PieceType.CHECKERS_MAN),
                "ฮอสดำ (Black King)" to BoardPiece(Side.BLACK, PieceType.CHECKERS_KING)
            )
        } else {
            val sideOptions = listOf(Side.WHITE, Side.BLACK)
            val types = if (prof.gameType.name == "MAKRUK") {
                listOf(
                    PieceType.MAKRUK_BIA, PieceType.MAKRUK_MA, PieceType.MAKRUK_KHON,
                    PieceType.MAKRUK_RUA, PieceType.MAKRUK_MET, PieceType.MAKRUK_KHUN
                )
            } else {
                listOf(
                    PieceType.CHESS_PAWN, PieceType.CHESS_KNIGHT, PieceType.CHESS_BISHOP,
                    PieceType.CHESS_ROOK, PieceType.CHESS_QUEEN, PieceType.CHESS_KING
                )
            }
            sideOptions.flatMap { s ->
                val sideLabel = if (s == Side.WHITE) "ขาว" else "ดำ"
                types.map { t -> "${t.thaiShort} ($sideLabel)" to BoardPiece(s, t) }
            }
        }

        AlertDialog.Builder(this)
            .setTitle("สอนหน้าตาตัวหมากที่ช่อง ${coord.toAlgebraic(prof.gameType.gridSize)}")
            .setItems(choices.map { it.first }.toTypedArray()) { _, which ->
                val chosenPiece = choices[which].second
                val total = recognizer.learnSingleSquare(bmp, prof, coord.row, coord.col, chosenPiece)
                val updated = prof.copy(templateCount = total)
                activeProfile = updated
                profileRepo.upsertProfile(updated)
                Toast.makeText(this, "เพิ่มเทมเพลต ${chosenPiece.keyCode()} แล้ว", Toast.LENGTH_SHORT).show()
                runRecognitionAndAnalyze()
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    private fun updateCropLabel(prof: BoardProfile) {
        val r: RectF = prof.boardRectNorm
        val sideStr = if (prof.bottomColor == Side.WHITE) "ขาวล่าง" else "ดำล่าง"
        binding.txtCropInfo.text = String.format(
            "กรอบกระดาน: (%.2f, %.2f) - (%.2f, %.2f) | %s",
            r.left, r.top, r.right, r.bottom, sideStr
        )
    }

    override fun onDestroy() {
        loadedBitmap?.recycle()
        engineManager.shutdown()
        super.onDestroy()
    }
}
