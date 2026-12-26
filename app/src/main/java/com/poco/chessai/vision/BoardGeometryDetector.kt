package com.poco.chessai.vision

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

/**
 * Fast, scale-aware board locator for portrait phone captures.
 *
 * The first target device has a 1220x2712 display. Frames are reduced before
 * detection, so the board normally spans most of the analysis bitmap width.
 * Search is coarse-to-fine to avoid an expensive exhaustive pixel scan.
 */
class BoardGeometryDetector(
    private val minBoardWidthRatio: Float = 0.72f,
    private val coarseStep: Int = 5,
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
        if (bitmap.width < 160 || bitmap.height < 160) return null

        val maxSquare = min(bitmap.width, bitmap.height) / 8
        val minSquare = max(18, (maxSquare * minBoardWidthRatio).toInt())
        if (maxSquare < minSquare) return null

        // Read pixels once. Bitmap.getPixel() inside the candidate loop is too slow.
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

        var best = Candidate(0, 0, maxSquare, 0.0)
        var square = maxSquare
        while (square >= minSquare) {
            val maxLeft = bitmap.width - square * 8
            val maxTop = bitmap.height - square * 8
            var top = 0
            while (top <= maxTop) {
                var left = 0
                while (left <= maxLeft) {
                    val score = checkerScore(pixels, bitmap.width, left, top, square)
                    if (score > best.score) best = Candidate(left, top, square, score)
                    left += coarseStep
                }
                top += coarseStep
            }
            square -= 2
        }

        // Refine around the strongest coarse candidate at single-pixel precision.
        var refined = best
        for (size in (best.square - 2).coerceAtLeast(minSquare)..(best.square + 2).coerceAtMost(maxSquare)) {
            val maxLeft = bitmap.width - size * 8
            val maxTop = bitmap.height - size * 8
            for (top in (best.top - coarseStep).coerceAtLeast(0)..(best.top + coarseStep).coerceAtMost(maxTop)) {
                for (left in (best.left - coarseStep).coerceAtLeast(0)..(best.left + coarseStep).coerceAtMost(maxLeft)) {
                    val score = checkerScore(pixels, bitmap.width, left, top, size)
                    if (score > refined.score) refined = Candidate(left, top, size, score)
                }
            }
        }

        return refined.takeIf { it.score >= MIN_CONFIDENCE }?.let {
            BoardBounds(it.left, it.top, it.square, it.score.coerceIn(0.0, 1.0).toFloat())
        }
    }

    private fun checkerScore(
        pixels: IntArray,
        stride: Int,
        left: Int,
        top: Int,
        square: Int,
    ): Double {
        // Sample four inner corners of every cell, away from borders and piece centers.
        val offsets = intArrayOf(18, 82)
        val cellColors = DoubleArray(64 * 3)
        var index = 0
        for (row in 0 until 8) {
            for (col in 0 until 8) {
                var red = 0.0
                var green = 0.0
                var blue = 0.0
                for (oy in offsets) for (ox in offsets) {
                    val x = left + col * square + square * ox / 100
                    val y = top + row * square + square * oy / 100
                    val pixel = pixels[y * stride + x]
                    red += (pixel ushr 16 and 0xff).toDouble()
                    green += (pixel ushr 8 and 0xff).toDouble()
                    blue += (pixel and 0xff).toDouble()
                }
                cellColors[index++] = red / 4.0
                cellColors[index++] = green / 4.0
                cellColors[index++] = blue / 4.0
            }
        }

        val sums = Array(2) { DoubleArray(3) }
        for (cell in 0 until 64) {
            val parity = ((cell / 8) + (cell % 8)) and 1
            for (channel in 0..2) sums[parity][channel] += cellColors[cell * 3 + channel]
        }
        val means = Array(2) { parity -> DoubleArray(3) { channel -> sums[parity][channel] / 32.0 } }

        var separation = 0.0
        for (channel in 0..2) {
            val delta = means[0][channel] - means[1][channel]
            separation += delta * delta
        }
        separation /= 3.0

        var within = 0.0
        for (cell in 0 until 64) {
            val parity = ((cell / 8) + (cell % 8)) and 1
            for (channel in 0..2) {
                val delta = cellColors[cell * 3 + channel] - means[parity][channel]
                within += delta * delta
            }
        }
        within /= 192.0
        return separation / (separation + within + 900.0)
    }

    companion object {
        private const val MIN_CONFIDENCE = 0.12
    }
}
