package com.thaiboard.assistant.vision

import android.graphics.Bitmap
import android.graphics.Rect
import com.thaiboard.assistant.model.BoardPiece
import com.thaiboard.assistant.model.BoardProfile
import com.thaiboard.assistant.model.BoardState
import com.thaiboard.assistant.model.GameType
import com.thaiboard.assistant.model.PieceType
import com.thaiboard.assistant.model.Side
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class CellFeatures(
    val screenRow: Int,
    val screenCol: Int,
    val fgVec: FloatArray,
    val edgeVec: FloatArray,
    val fgMeanRgb: FloatArray,
    val fgRatio: Float,
    val centerEdgeRatio: Float,
    val maxDiff: Float
)

data class RecognitionResult(
    val boardState: BoardState,
    val occupiedCount: Int,
    val usedTemplates: Boolean,
    val averageConfidence: Float,
    val warningMessage: String? = null
)

class BoardRecognizer(private val templateStore: PieceTemplateStore) {

    fun recognize(
        screenshot: Bitmap,
        profile: BoardProfile,
        sideToMove: Side
    ): RecognitionResult {
        val gridSize = profile.gameType.gridSize
        val cells = extractAllCellFeatures(screenshot, profile, gridSize)
        val templates = templateStore.loadTemplates(profile.id)

        val canonicalCells = Array(gridSize * gridSize) { BoardPiece.EMPTY_CELL }
        var occupiedCount = 0
        var confidenceSum = 0f

        if (templates.isNotEmpty()) {
            val whiteTemplates = templates.filter { it.pieceCode.startsWith("w") }
            val blackTemplates = templates.filter { it.pieceCode.startsWith("b") }
            val whiteRgb = averageRgb(whiteTemplates)
            val blackRgb = averageRgb(blackTemplates)
            val hasManWhiteKingFallback = profile.gameType.isCheckers &&
                whiteTemplates.any { it.pieceCode == "wC" } &&
                whiteTemplates.none { it.pieceCode == "wH" }
            val hasManBlackKingFallback = profile.gameType.isCheckers &&
                blackTemplates.any { it.pieceCode == "bC" } &&
                blackTemplates.none { it.pieceCode == "bH" }

            val manWhiteEdgeRef = whiteTemplates.filter { it.pieceCode == "wC" }
                .map { it.centerEdgeRatio }.average().takeIf { !it.isNaN() }?.toFloat() ?: 1.0f
            val manBlackEdgeRef = blackTemplates.filter { it.pieceCode == "bC" }
                .map { it.centerEdgeRatio }.average().takeIf { !it.isNaN() }?.toFloat() ?: 1.0f

            for (cf in cells) {
                if (profile.gameType.isCheckers && ((cf.screenRow + cf.screenCol) and 1) == 0) {
                    continue
                }
                if (!isCellOccupied(cf)) continue
                occupiedCount++

                val predictedSide = classifySideByRgb(cf.fgMeanRgb, whiteRgb, blackRgb)
                val candidates = when (predictedSide) {
                    Side.WHITE -> whiteTemplates.ifEmpty { templates }
                    Side.BLACK -> blackTemplates.ifEmpty { templates }
                    null -> templates
                }

                var bestTemplate: PieceTemplate? = null
                var bestScore = -10f
                for (tmpl in candidates) {
                    val fgSim = dot(cf.fgVec, tmpl.fgVec)
                    val edgeSim = dot(cf.edgeVec, tmpl.edgeVec)
                    val rgbDist = rgbDistance(cf.fgMeanRgb, tmpl.fgMeanRgb) / 442f
                    val score = 0.60f * fgSim + 0.40f * edgeSim - 0.30f * rgbDist
                    if (score > bestScore) {
                        bestScore = score
                        bestTemplate = tmpl
                    }
                }

                // Also verify against opposite side in case color distance was ambiguous
                if (bestScore < 0.48f && candidates.size != templates.size) {
                    for (tmpl in templates) {
                        val fgSim = dot(cf.fgVec, tmpl.fgVec)
                        val edgeSim = dot(cf.edgeVec, tmpl.edgeVec)
                        val rgbDist = rgbDistance(cf.fgMeanRgb, tmpl.fgMeanRgb) / 442f
                        val score = 0.60f * fgSim + 0.40f * edgeSim - 0.35f * rgbDist
                        if (score > bestScore) {
                            bestScore = score
                            bestTemplate = tmpl
                        }
                    }
                }

                var piece = bestTemplate?.let {
                    BoardPiece.fromKeyCode(it.pieceCode, profile.gameType)
                } ?: BoardPiece.EMPTY_CELL

                // Checkers King heuristic if user hasn't taught a King template yet
                if (piece.type == PieceType.CHECKERS_MAN) {
                    if (piece.side == Side.WHITE && hasManWhiteKingFallback &&
                        cf.centerEdgeRatio > manWhiteEdgeRef * 1.55f
                    ) {
                        piece = BoardPiece(Side.WHITE, PieceType.CHECKERS_KING)
                    } else if (piece.side == Side.BLACK && hasManBlackKingFallback &&
                        cf.centerEdgeRatio > manBlackEdgeRef * 1.55f
                    ) {
                        piece = BoardPiece(Side.BLACK, PieceType.CHECKERS_KING)
                    }
                }

                val (cr, cc) = screenToCanonical(cf.screenRow, cf.screenCol, gridSize, profile.bottomColor)
                canonicalCells[cr * gridSize + cc] = piece
                confidenceSum += bestScore.coerceIn(0f, 1f)
            }

            val avgConf = if (occupiedCount > 0) confidenceSum / occupiedCount else 1f
            return RecognitionResult(
                boardState = BoardState(profile.gameType, canonicalCells, sideToMove),
                occupiedCount = occupiedCount,
                usedTemplates = true,
                averageConfidence = avgConf,
                warningMessage = if (occupiedCount == 0) "ไม่พบตัวหมากในกรอบกระดาน ลองปรับกรอบอีกครั้ง" else null
            )
        }

        // Zero-template fallback
        if (profile.gameType.isCheckers) {
            return recognizeCheckersZeroTemplate(cells, profile, sideToMove)
        }

        // Chess / Makruk without templates: never pretend that the live board is
        // the starting position. Sending a guessed start position to the engine
        // produces confident but completely wrong recommendations.
        for (cf in cells) {
            if (!isCellOccupied(cf)) continue
            occupiedCount++
        }
        return RecognitionResult(
            boardState = BoardState(
                profile.gameType,
                Array(gridSize * gridSize) { BoardPiece.EMPTY_CELL },
                sideToMove
            ),
            occupiedCount = occupiedCount,
            usedTemplates = false,
            averageConfidence = 0f,
            warningMessage = "กรุณากด 'จำหมากเริ่มต้น' 1 ครั้งตอนเริ่มเกม เพื่อให้ระบบจำหน้าตาหมากรุกของแอปนี้"
        )
    }

    /**
     * Learns all piece templates from a screenshot of the initial starting position.
     */
    fun learnFromStartBoard(screenshot: Bitmap, profile: BoardProfile): List<PieceTemplate> {
        val gridSize = profile.gameType.gridSize
        val cells = extractAllCellFeatures(screenshot, profile, gridSize)
        val startBoard = BoardState.startPosition(profile.gameType, Side.WHITE)

        val templates = mutableListOf<PieceTemplate>()
        for (cf in cells) {
            val (cr, cc) = screenToCanonical(cf.screenRow, cf.screenCol, gridSize, profile.bottomColor)
            val expectedPiece = startBoard.get(cr, cc)
            if (expectedPiece.isEmpty) continue

            templates.add(
                PieceTemplate(
                    pieceCode = expectedPiece.keyCode(),
                    fgVec = cf.fgVec,
                    edgeVec = cf.edgeVec,
                    fgMeanRgb = cf.fgMeanRgb,
                    fgRatio = cf.fgRatio,
                    centerEdgeRatio = cf.centerEdgeRatio
                )
            )
        }

        if (templates.isNotEmpty()) {
            templateStore.saveTemplates(profile.id, templates)
        }
        return templates
    }

    /**
     * Learns a single square (for example teaching a Checkers King 'ฮอส' or Makruk 'เบี้ยหงาย').
     */
    fun learnSingleSquare(
        screenshot: Bitmap,
        profile: BoardProfile,
        canonicalRow: Int,
        canonicalCol: Int,
        piece: BoardPiece
    ): Int {
        if (piece.isEmpty) return templateStore.loadTemplates(profile.id).size
        val gridSize = profile.gameType.gridSize
        val (sr, sc) = screenToCanonical(canonicalRow, canonicalCol, gridSize, profile.bottomColor)
        val cells = extractAllCellFeatures(screenshot, profile, gridSize)
        val match = cells.firstOrNull { it.screenRow == sr && it.screenCol == sc } ?: return 0
        return templateStore.appendTemplate(
            profile.id,
            PieceTemplate(
                pieceCode = piece.keyCode(),
                fgVec = match.fgVec,
                edgeVec = match.edgeVec,
                fgMeanRgb = match.fgMeanRgb,
                fgRatio = match.fgRatio,
                centerEdgeRatio = match.centerEdgeRatio
            )
        )
    }

    /** Only bootstrap templates when occupied squares match the official start layout. */
    fun isLikelyStartingPosition(screenshot: Bitmap, profile: BoardProfile): Boolean {
        if (profile.gameType.isCheckers) return false
        val gridSize = profile.gameType.gridSize
        val features = extractAllCellFeatures(screenshot, profile, gridSize)
        val start = BoardState.startPosition(profile.gameType, Side.WHITE)
        var mismatches = 0
        for (cf in features) {
            val (cr, cc) = screenToCanonical(cf.screenRow, cf.screenCol, gridSize, profile.bottomColor)
            val expectedOccupied = !start.get(cr, cc).isEmpty
            if (isCellOccupied(cf) != expectedOccupied) mismatches++
        }
        return mismatches <= 1
    }

    private fun recognizeCheckersZeroTemplate(
        cells: List<CellFeatures>,
        profile: BoardProfile,
        sideToMove: Side
    ): RecognitionResult {
        val gridSize = profile.gameType.gridSize
        val oddOccupied = cells.filter { ((it.screenRow + it.screenCol) and 1) == 1 && isCellOccupied(it) }
        val evenOccupied = cells.filter { ((it.screenRow + it.screenCol) and 1) == 0 && isCellOccupied(it) }

        val activeCells = if (oddOccupied.size >= evenOccupied.size) oddOccupied else evenOccupied
        val needsColumnShift = evenOccupied.size > oddOccupied.size

        if (activeCells.isEmpty()) {
            return RecognitionResult(
                boardState = BoardState(profile.gameType, Array(gridSize * gridSize) { BoardPiece.EMPTY_CELL }, sideToMove),
                occupiedCount = 0,
                usedTemplates = false,
                averageConfidence = 0f,
                warningMessage = "ยังไม่พบตัวหมากฮอสในกรอบกระดาน"
            )
        }

        // 2-cluster K-means on RGB of occupied pieces
        val (c1, c2, assignments) = kMeans2Rgb(activeCells.map { it.fgMeanRgb })

        // Determine which cluster belongs to bottom side vs top side by average screenRow
        var sumRow0 = 0f
        var cnt0 = 0
        var sumRow1 = 0f
        var cnt1 = 0
        activeCells.forEachIndexed { idx, cf ->
            if (assignments[idx] == 0) {
                sumRow0 += cf.screenRow
                cnt0++
            } else {
                sumRow1 += cf.screenRow
                cnt1++
            }
        }
        val avgRow0 = if (cnt0 > 0) sumRow0 / cnt0 else gridSize / 2f
        val avgRow1 = if (cnt1 > 0) sumRow1 / cnt1 else gridSize / 2f

        // Higher screenRow = closer to bottom; tie-break by luminance (brighter = white)
        val lum0 = 0.299f * c1[0] + 0.587f * c1[1] + 0.114f * c1[2]
        val lum1 = 0.299f * c2[0] + 0.587f * c2[1] + 0.114f * c2[2]
        val cluster0IsBottom = if (abs(avgRow0 - avgRow1) > 0.35f) {
            avgRow0 > avgRow1
        } else {
            lum0 >= lum1
        }

        val edgeMedians = activeCells.map { it.centerEdgeRatio }.sorted()
        val medianEdge = edgeMedians[edgeMedians.size / 2].coerceAtLeast(0.15f)

        val canonicalCells = Array(gridSize * gridSize) { BoardPiece.EMPTY_CELL }
        activeCells.forEachIndexed { idx, cf ->
            val isBottomPiece = (assignments[idx] == 0) == cluster0IsBottom
            val side = if (isBottomPiece) profile.bottomColor else profile.bottomColor.opposite()
            val isKing = cf.centerEdgeRatio > medianEdge * 1.65f
            val piece = BoardPiece(side, if (isKing) PieceType.CHECKERS_KING else PieceType.CHECKERS_MAN)

            val adjCol = if (needsColumnShift) (cf.screenCol + 1).coerceAtMost(gridSize - 1) else cf.screenCol
            val (cr, cc) = screenToCanonical(cf.screenRow, adjCol, gridSize, profile.bottomColor)
            canonicalCells[cr * gridSize + cc] = piece
        }

        return RecognitionResult(
            boardState = BoardState(profile.gameType, canonicalCells, sideToMove),
            occupiedCount = activeCells.size,
            usedTemplates = false,
            averageConfidence = 0.72f,
            warningMessage = if (needsColumnShift) "สีช่องกระดานกลับด้าน แนะนำให้กด 'จำหมากเริ่มต้น' เพื่อความแม่นยำ" else null
        )
    }

    fun extractAllCellFeatures(screenshot: Bitmap, profile: BoardProfile, gridSize: Int): List<CellFeatures> {
        if (screenshot.width < 64 || screenshot.height < 64) return emptyList()
        val left = (profile.boardRectNorm.left * screenshot.width).roundToInt().coerceIn(0, screenshot.width - 16)
        val top = (profile.boardRectNorm.top * screenshot.height).roundToInt().coerceIn(0, screenshot.height - 16)
        val right = (profile.boardRectNorm.right * screenshot.width).roundToInt().coerceIn(left + 16, screenshot.width)
        val bottom = (profile.boardRectNorm.bottom * screenshot.height).roundToInt().coerceIn(top + 16, screenshot.height)

        val rect = Rect(left, top, right, bottom)
        val cropped = Bitmap.createBitmap(screenshot, rect.left, rect.top, rect.width(), rect.height())
        val cellPx = 48
        val targetSize = gridSize * cellPx
        val normalized = Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true)
        if (cropped !== screenshot) cropped.recycle()

        val allPixels = IntArray(targetSize * targetSize)
        normalized.getPixels(allPixels, 0, targetSize, 0, 0, targetSize, targetSize)
        normalized.recycle()

        val result = ArrayList<CellFeatures>(gridSize * gridSize)
        for (r in 0 until gridSize) {
            for (c in 0 until gridSize) {
                result.add(computeCellFeature(allPixels, targetSize, r, c, cellPx))
            }
        }
        return result
    }

    private fun computeCellFeature(
        pixels: IntArray,
        stride: Int,
        r: Int,
        c: Int,
        cellPx: Int
    ): CellFeatures {
        val x0 = c * cellPx
        val y0 = r * cellPx

        // Sample 4 corner patches inside margin [3..7] and [cellPx-8..cellPx-4] to estimate local tile color
        var bgR = 0f
        var bgG = 0f
        var bgB = 0f
        var bgSamples = 0
        val cornerOffsets = listOf(3..6, (cellPx - 7)..(cellPx - 4))
        for (ryRange in cornerOffsets) {
            for (rxRange in cornerOffsets) {
                for (py in ryRange) {
                    val rowIdx = (y0 + py) * stride
                    for (px in rxRange) {
                        val p = pixels[rowIdx + x0 + px]
                        bgR += (p shr 16) and 0xFF
                        bgG += (p shr 8) and 0xFF
                        bgB += p and 0xFF
                        bgSamples++
                    }
                }
            }
        }
        bgR /= bgSamples
        bgG /= bgSamples
        bgB /= bgSamples

        // Inner 32x32 region (margin 8px on all sides) downsampled 2x2 into 16x16 blocks
        val fgVec = FloatArray(256)
        val lum16 = FloatArray(256)
        var fgWeightSum = 0f
        var fgR = 0f
        var fgG = 0f
        var fgB = 0f
        var fgCount = 0
        var maxDiff = 0f

        for (by in 0 until 16) {
            for (bx in 0 until 16) {
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                for (dy in 0 until 2) {
                    val py = y0 + 8 + by * 2 + dy
                    val rowIdx = py * stride
                    for (dx in 0 until 2) {
                        val px = x0 + 8 + bx * 2 + dx
                        val p = pixels[rowIdx + px]
                        sumR += (p shr 16) and 0xFF
                        sumG += (p shr 8) and 0xFF
                        sumB += p and 0xFF
                    }
                }
                val mr = sumR * 0.25f
                val mg = sumG * 0.25f
                val mb = sumB * 0.25f
                val diff = abs(mr - bgR) + abs(mg - bgG) + abs(mb - bgB)

                val idx = by * 16 + bx
                fgVec[idx] = diff
                lum16[idx] = 0.299f * mr + 0.587f * mg + 0.114f * mb
                if (diff > maxDiff) maxDiff = diff

                if (diff > 42f) {
                    fgCount++
                    val w = diff
                    fgR += mr * w
                    fgG += mg * w
                    fgB += mb * w
                    fgWeightSum += w
                }
            }
        }

        val edgeVec = FloatArray(256)
        var centerEdgeSum = 0f
        var outerEdgeSum = 0f
        for (by in 0 until 16) {
            for (bx in 0 until 16) {
                val idx = by * 16 + bx
                val gx = if (bx < 15) abs(lum16[idx + 1] - lum16[idx]) else 0f
                val gy = if (by < 15) abs(lum16[idx + 16] - lum16[idx]) else 0f
                val e = gx + gy
                edgeVec[idx] = e
                if (bx in 5..10 && by in 5..10) {
                    centerEdgeSum += e
                } else if (bx in 2..13 && by in 2..13) {
                    outerEdgeSum += e
                }
            }
        }

        val centerAvg = centerEdgeSum / 36f
        val outerAvg = (outerEdgeSum / 108f).coerceAtLeast(1f)
        val centerEdgeRatio = centerAvg / outerAvg

        val meanRgb = if (fgWeightSum > 1f) {
            floatArrayOf(fgR / fgWeightSum, fgG / fgWeightSum, fgB / fgWeightSum)
        } else {
            floatArrayOf(bgR, bgG, bgB)
        }

        normalizeL2(fgVec)
        normalizeL2(edgeVec)

        return CellFeatures(
            screenRow = r,
            screenCol = c,
            fgVec = fgVec,
            edgeVec = edgeVec,
            fgMeanRgb = meanRgb,
            fgRatio = fgCount / 256f,
            centerEdgeRatio = centerEdgeRatio,
            maxDiff = maxDiff
        )
    }

    private fun isCellOccupied(cf: CellFeatures): Boolean {
        return cf.fgRatio >= 0.055f && cf.maxDiff >= 38f
    }

    private fun screenToCanonical(r: Int, c: Int, gridSize: Int, bottomColor: Side): Pair<Int, Int> {
        return if (bottomColor == Side.WHITE) {
            r to c
        } else {
            (gridSize - 1 - r) to (gridSize - 1 - c)
        }
    }

    private fun normalizeL2(v: FloatArray) {
        var sq = 0f
        for (x in v) sq += x * x
        val norm = sqrt(sq)
        if (norm > 1e-6f) {
            for (i in v.indices) v[i] /= norm
        }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        val len = min(a.size, b.size)
        var sum = 0f
        for (i in 0 until len) sum += a[i] * b[i]
        return sum
    }

    private fun averageRgb(list: List<PieceTemplate>): FloatArray? {
        if (list.isEmpty()) return null
        var r = 0f
        var g = 0f
        var b = 0f
        for (t in list) {
            r += t.fgMeanRgb[0]
            g += t.fgMeanRgb[1]
            b += t.fgMeanRgb[2]
        }
        val n = list.size.toFloat()
        return floatArrayOf(r / n, g / n, b / n)
    }

    private fun classifySideByRgb(rgb: FloatArray, whiteRef: FloatArray?, blackRef: FloatArray?): Side? {
        if (whiteRef == null || blackRef == null) return null
        val dw = rgbDistance(rgb, whiteRef)
        val db = rgbDistance(rgb, blackRef)
        return if (dw <= db) Side.WHITE else Side.BLACK
    }

    private fun rgbDistance(a: FloatArray, b: FloatArray): Float {
        val dr = a[0] - b[0]
        val dg = a[1] - b[1]
        val db = a[2] - b[2]
        return sqrt(dr * dr + dg * dg + db * db)
    }

    private fun kMeans2Rgb(points: List<FloatArray>): Triple<FloatArray, FloatArray, IntArray> {
        var idxA = 0
        var idxB = 0
        var maxDist = -1f
        for (i in points.indices) {
            for (j in i + 1 until points.size) {
                val d = rgbDistance(points[i], points[j])
                if (d > maxDist) {
                    maxDist = d
                    idxA = i
                    idxB = j
                }
            }
        }
        val c1 = points[idxA].clone()
        val c2 = points[idxB].clone()
        val assign = IntArray(points.size)

        repeat(6) {
            for (i in points.indices) {
                assign[i] = if (rgbDistance(points[i], c1) <= rgbDistance(points[i], c2)) 0 else 1
            }
            val sum1 = FloatArray(3)
            val sum2 = FloatArray(3)
            var cnt1 = 0
            var cnt2 = 0
            for (i in points.indices) {
                val p = points[i]
                if (assign[i] == 0) {
                    sum1[0] += p[0]; sum1[1] += p[1]; sum1[2] += p[2]; cnt1++
                } else {
                    sum2[0] += p[0]; sum2[1] += p[1]; sum2[2] += p[2]; cnt2++
                }
            }
            if (cnt1 > 0) {
                c1[0] = sum1[0] / cnt1; c1[1] = sum1[1] / cnt1; c1[2] = sum1[2] / cnt1
            }
            if (cnt2 > 0) {
                c2[0] = sum2[0] / cnt2; c2[1] = sum2[1] / cnt2; c2[2] = sum2[2] / cnt2
            }
        }
        return Triple(c1, c2, assign)
    }
}
