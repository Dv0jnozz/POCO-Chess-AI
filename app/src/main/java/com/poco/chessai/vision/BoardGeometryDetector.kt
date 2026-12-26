package com.poco.chessai.vision

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

/**
 * Locates the large, axis-aligned 8x8 Chess.com board in portrait captures.
 * The initial device profile is 1220x2712; after downscaling, the board
 * normally spans almost the entire frame width.
 */
class BoardGeometryDetector(
    private val minBoardWidthRatio: Float = 0.88f,
    private val coarseStep: Int = 3,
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

    private data class Candidate(val left: Int, val top: Int, val square: Int, val score: Double)

    fun detect(bitmap: Bitmap): BoardBounds? {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 160 || height < 160) return null

        val maxSquare = min(width, height) / 8
        val minSquare = max(18, (maxSquare * minBoardWidthRatio).toInt())
        if (maxSquare < minSquare) return null

        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        var best: Candidate? = null

        // Chess.com board fills almost all of the portrait screen width.
        // Search only plausible near-full-width board sizes, not arbitrary squares.
        var square = maxSquare
        while (square >= minSquare) {
            val maxLeft = width - square * 8
            val maxTop = height - square * 8
            var top = 0
            while (top <= maxTop) {
                var left = 0
                while (left <= maxLeft) {
                    val score = checkerScore(pixels, width, left, top, square)
                    if (best == null || score > best!!.score) best = Candidate(left, top, square, score)
                    left += coarseStep
                }
                top += coarseStep
            }
            square--
        }

        val coarse = best ?: return null
        var refined = coarse
        val sizeStart = (coarse.square - 2).coerceAtLeast(minSquare)
        val sizeEnd = (coarse.square + 2).coerceAtMost(maxSquare)
        for (size in sizeStart..sizeEnd) {
            val maxLeft = width - size * 8
            val maxTop = height - size * 8
            for (top in (coarse.top - coarseStep).coerceAtLeast(0)..(coarse.top + coarseStep).coerceAtMost(maxTop)) {
                for (left in (coarse.left - coarseStep).coerceAtLeast(0)..(coarse.left + coarseStep).coerceAtMost(maxLeft)) {
                    val score = checkerScore(pixels, width, left, top, size)
                    if (score > refined.score) refined = Candidate(left, top, size, score)
                }
            }
        }

        return refined.takeIf { it.score >= MIN_CONFIDENCE }?.let {
            BoardBounds(it.left, it.top, it.square, it.score.coerceIn(0.0, 1.0).toFloat())
        }
    }

    private fun checkerScore(pixels: IntArray, stride: Int, left: Int, top: Int, square: Int): Double {
        val offsets = intArrayOf(20, 80)
        val means = Array(2) { DoubleArray(3) }
        val cell = Array(64) { DoubleArray(3) }

        for (row in 0 until 8) for (col in 0 until 8) {
            val index = row * 8 + col
            for (oy in offsets) for (ox in offsets) {
                val x = left + col * square + square * ox / 100
                val y = top + row * square + square * oy / 100
                val pixel = pixels[y * stride + x]
                cell[index][0] += (pixel ushr 16 and 0xff) / 4.0
                cell[index][1] += (pixel ushr 8 and 0xff) / 4.0
                cell[index][2] += (pixel and 0xff) / 4.0
            }
            val parity = (row + col) and 1
            for (channel in 0..2) means[parity][channel] += cell[index][channel] / 32.0
        }

        var separation = 0.0
        for (channel in 0..2) {
            val delta = means[0][channel] - means[1][channel]
            separation += delta * delta
        }
        separation /= 3.0

        var within = 0.0
        for (index in 0 until 64) {
            val parity = ((index / 8) + (index % 8)) and 1
            for (channel in 0..2) {
                val delta = cell[index][channel] - means[parity][channel]
                within += delta * delta
            }
        }
        within /= 192.0
        return separation / (separation + within + 625.0)
    }

    companion object {
        private const val MIN_CONFIDENCE = 0.18
    }
}
