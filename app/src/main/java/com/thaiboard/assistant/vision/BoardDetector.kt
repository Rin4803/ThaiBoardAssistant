package com.thaiboard.assistant.vision

import android.graphics.Bitmap
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds the most probable square grid (8x8 or 10x10) inside a mobile screenshot
 * by evaluating alternating tile variance and periodic grid boundaries.
 */
object BoardDetector {

    fun detectBoardRect(bitmap: Bitmap, gridSize: Int): RectF? {
        val targetW = 280
        val scale = targetW.toFloat() / bitmap.width.coerceAtLeast(1)
        val w = targetW
        val h = (bitmap.height * scale).roundToInt().coerceAtLeast(100)
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)

        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) scaled.recycle()

        val lum = FloatArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            lum[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        // Compute horizontal and vertical gradient profiles
        val rowGrad = FloatArray(h)
        val colGrad = FloatArray(w)
        for (y in 1 until h - 1) {
            var rSum = 0f
            val rowOff = y * w
            for (x in 1 until w - 1) {
                val dy = abs(lum[rowOff + x + w] - lum[rowOff + x - w])
                val dx = abs(lum[rowOff + x + 1] - lum[rowOff + x - 1])
                rSum += dy
                colGrad[x] += dx
            }
            rowGrad[y] = rSum / w
        }
        for (x in 0 until w) {
            colGrad[x] = colGrad[x] / h.toFloat()
        }

        // Candidate square board width between 65% and 100% of screen width
        var bestScore = -1f
        var bestRect: RectF? = null

        val minSize = (min(w, h) * 0.60f).roundToInt()
        val maxSize = min(w, h)
        val stepSize = (maxSize - minSize).coerceAtLeast(8) / 14 + 1

        var size = minSize
        while (size <= maxSize) {
            val cell = size.toFloat() / gridSize
            val maxLeft = (w - size).coerceAtLeast(0)
            val leftStep = (maxLeft / 6).coerceAtLeast(4)
            val topMin = (h * 0.08f).roundToInt()
            val topMax = (h - size - h * 0.06f).roundToInt().coerceAtLeast(topMin)
            val topStep = ((topMax - topMin) / 24).coerceAtLeast(4)

            var left = 0
            while (left <= maxLeft) {
                var top = topMin
                while (top <= topMax) {
                    val gridScore = scoreCandidateGrid(lum, w, h, left, top, size, gridSize, cell)
                    if (gridScore > bestScore) {
                        bestScore = gridScore
                        bestRect = RectF(
                            left.toFloat() / w,
                            top.toFloat() / h,
                            (left + size).toFloat() / w,
                            (top + size).toFloat() / h
                        )
                    }
                    top += topStep
                }
                left += leftStep
            }
            size += stepSize
        }

        return if (bestScore > 6.5f) bestRect else null
    }

    private fun scoreCandidateGrid(
        lum: FloatArray,
        imgW: Int,
        imgH: Int,
        left: Int,
        top: Int,
        size: Int,
        gridSize: Int,
        cell: Float
    ): Float {
        if (left + size > imgW || top + size > imgH) return -1f

        // Measure checkerboard alternation between parity 0 and parity 1 corner backgrounds
        var evenSum = 0f
        var oddSum = 0f
        var evenCount = 0
        var oddCount = 0
        var interiorSmoothness = 0f

        for (r in 0 until gridSize) {
            for (c in 0 until gridSize) {
                val cx = (left + (c + 0.14f) * cell).roundToInt().coerceIn(0, imgW - 1)
                val cy = (top + (r + 0.14f) * cell).roundToInt().coerceIn(0, imgH - 1)
                val cx2 = (left + (c + 0.86f) * cell).roundToInt().coerceIn(0, imgW - 1)
                val cy2 = (top + (r + 0.86f) * cell).roundToInt().coerceIn(0, imgH - 1)

                val l1 = lum[cy * imgW + cx]
                val l2 = lum[cy2 * imgW + cx2]
                val avg = 0.5f * (l1 + l2)
                interiorSmoothness += abs(l1 - l2)

                if (((r + c) and 1) == 0) {
                    evenSum += avg
                    evenCount++
                } else {
                    oddSum += avg
                    oddCount++
                }
            }
        }

        val evenMean = evenSum / evenCount.coerceAtLeast(1)
        val oddMean = oddSum / oddCount.coerceAtLeast(1)
        val checkerboardContrast = abs(evenMean - oddMean)
        val avgCornerNoise = interiorSmoothness / (gridSize * gridSize)

        // Check consistency within same-parity squares
        var parityVariance = 0f
        for (r in 0 until gridSize) {
            for (c in 0 until gridSize) {
                val cx = (left + (c + 0.14f) * cell).roundToInt().coerceIn(0, imgW - 1)
                val cy = (top + (r + 0.14f) * cell).roundToInt().coerceIn(0, imgH - 1)
                val target = if (((r + c) and 1) == 0) evenMean else oddMean
                parityVariance += abs(lum[cy * imgW + cx] - target)
            }
        }
        parityVariance /= (gridSize * gridSize)

        // Also reward clear edge boundary along outer box
        var borderEnergy = 0f
        val samples = 24
        for (i in 0 until samples) {
            val sx = (left + i * size / samples).coerceIn(1, imgW - 2)
            val sy = (top + i * size / samples).coerceIn(1, imgH - 2)
            if (top > 1 && top + size < imgH - 1) {
                borderEnergy += abs(lum[(top + 1) * imgW + sx] - lum[(top - 1) * imgW + sx])
                borderEnergy += abs(lum[(top + size - 1) * imgW + sx] - lum[(top + size + 1) * imgW + sx])
            }
            if (left > 1 && left + size < imgW - 1) {
                borderEnergy += abs(lum[sy * imgW + left + 1] - lum[sy * imgW + left - 1])
                borderEnergy += abs(lum[sy * imgW + left + size - 1] - lum[sy * imgW + left + size + 1])
            }
        }
        borderEnergy /= (samples * 4f)

        // Combine: strong checkerboard contrast + low same-parity noise + crisp outer boundary
        return checkerboardContrast * 1.4f + borderEnergy * 0.4f - parityVariance * 0.9f - avgCornerNoise * 0.35f
    }
}
