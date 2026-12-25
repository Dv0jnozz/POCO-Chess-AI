package com.poco.chessai.vision

/**
 * Output expected from the future board-recognition pipeline.
 * The recognizer must produce a validated FEN before analysis is requested.
 */
data class BoardPosition(
    val fen: String,
    val confidence: Float,
    val detectedAtMillis: Long,
) {
    init {
        require(confidence in 0f..1f)
        require(fen.isNotBlank())
    }
}
