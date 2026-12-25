package com.poco.chessai.vision

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

/**
 * Finds an axis-aligned 8x8 chessboard by looking for the alternating square
 * color pattern. It does not depend on the opponent type or chess app.
 *
 * This is a geometry stage only: it does not identify pieces or infer a FEN.
 */
class BoardGeometryDetector(
    private val minSquarePixels: Int = 24,
    private val scanStepPixels: Int = 6,
) {
    data class BoardBounds(
        val left: Int,
        val top: Int,
        val squareSize: Int,
        val confidence: Float,
    ) {
        val right: Int get() = left + squareSize * 8
        val bottom: Int get() = top + squareSize * 8
    }

    fun detect(bitmap: Bitmap): BoardBounds? {
        if (bitmap.width < minSquarePixels * 8 || bitmap.height < minSquarePixels * 8) return null

        val maxSquare = min(bitmap.width, bitmap.height) / 8
        val minSquare = min(minSquarePixels, maxSquare)
        var best: BoardBounds? = null
        var bestScore = 0.0

        var square = maxSquare
        while (square >= minSquare) {
            val maxLeft = bitmap.width - square * 8
            val maxTop = bitmap.height - square * 8
            var top = 0
            while (top <= maxTop) {
                var left = 0
                while (left <= maxLeft) {
                    val score = checkerScore(bitmap, left, top, square)
                    if (score > bestScore) {
                        bestScore = score
                        best = BoardBounds(left, top, square, score.coerceIn(0.0, 1.0).toFloat())
                    }
                    left += scanStepPixels
                }
                top += scanStepPixels
            }
            square -= max(2, scanStepPixels / 2)
        }
        return best?.takeIf { it.confidence >= MIN_CONFIDENCE }
    }

    private fun checkerScore(bitmap: Bitmap, left: Int, top: Int, square: Int): Double {
        // Four samples per cell, away from the piece silhouette and square borders.
        val offsets = floatArrayOf(0.18f, 0.82f)
        val cells = DoubleArray(64 * 3)
        var index = 0
        for (row in 0 until 8) {
            for (col in 0 until 8) {
                var red = 0.0
                var green = 0.0
                var blue = 0.0
                for (oy in offsets) for (ox in offsets) {
                    val x = (left + (col + ox) * square).toInt().coerceIn(0, bitmap.width - 1)
                    val y = (top + (row + oy) * square).toInt().coerceIn(0, bitmap.height - 1)
                    val pixel = bitmap.getPixel(x, y)
                    red += (pixel shr 16 and 0xff).toDouble()
                    green += (pixel shr 8 and 0xff).toDouble()
                    blue += (pixel and 0xff).toDouble()
                }
                cells[index++] = red / 4.0
                cells[index++] = green / 4.0
                cells[index++] = blue / 4.0
            }
        }

        val sums = Array(2) { DoubleArray(3) }
        val counts = IntArray(2)
        for (cell in 0 until 64) {
            val parity = ((cell / 8) + (cell % 8)) and 1
            counts[parity]++
            for (channel in 0..2) sums[parity][channel] += cells[cell * 3 + channel]
        }
        val means = Array(2) { parity ->
            DoubleArray(3) { channel -> sums[parity][channel] / counts[parity] }
        }

        var between = 0.0
        for (channel in 0..2) {
            val delta = means[0][channel] - means[1][channel]
            between += delta * delta
        }

        var within = 0.0
        for (cell in 0 until 64) {
            val parity = ((cell / 8) + (cell % 8)) and 1
            for (channel in 0..2) {
                val delta = cells[cell * 3 + channel] - means[parity][channel]
                within += delta * delta
            }
        }
        within /= 64.0
        val separation = between / 3.0
        // Normalize to 0..1. The threshold rejects flat backgrounds and weak patterns.
        return separation / (separation + within + 900.0)
    }

    companion object {
        private const val MIN_CONFIDENCE = 0.16
    }
}
