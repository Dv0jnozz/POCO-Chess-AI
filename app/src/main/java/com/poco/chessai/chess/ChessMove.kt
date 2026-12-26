package com.poco.chessai.chess

/**
 * A move in UCI coordinate notation, for example e2e4 or e7e8q.
 * This is a transport/domain model; legality must be checked by the chess engine.
 */
data class ChessMove(
    val from: Square,
    val to: Square,
    val promotion: Promotion? = null,
) {
    fun toUci(): String = buildString {
        append(from.toUci())
        append(to.toUci())
        promotion?.let { append(it.uciChar) }
    }

    companion object {
        fun parseUci(value: String): ChessMove? {
            val text = value.trim().lowercase()
            if (text.length !in 4..5) return null
            val from = Square.parse(text.substring(0, 2)) ?: return null
            val to = Square.parse(text.substring(2, 4)) ?: return null
            val promotion = if (text.length == 5) {
                Promotion.entries.firstOrNull { it.uciChar == text[4] } ?: return null
            } else null
            return ChessMove(from, to, promotion)
        }
    }
}

data class Square(val file: Int, val rank: Int) {
    init {
        require(file in 0..7)
        require(rank in 1..8)
    }

    fun toUci(): String = "${('a'.code + file).toChar()}$rank"

    companion object {
        fun parse(value: String): Square? {
            if (value.length != 2) return null
            val file = value[0] - 'a'
            val rank = value[1].digitToIntOrNull() ?: return null
            if (file !in 0..7 || rank !in 1..8) return null
            return Square(file, rank)
        }
    }
}

enum class Promotion(val uciChar: Char) {
    QUEEN('q'),
    ROOK('r'),
    BISHOP('b'),
    KNIGHT('n'),
}

/** A suggested move plus optional engine metadata. */
data class MoveSuggestion(
    val move: ChessMove,
    val evaluationCentipawns: Int? = null,
    val depth: Int? = null,
    val principalVariation: List<ChessMove> = emptyList(),
)
