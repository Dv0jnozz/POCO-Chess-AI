package com.poco.chessai.vision

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.move.Move

/**
 * Confirms that a recognized board transition is exactly one legal chess move.
 * This prevents a visually plausible but impossible piece classification from
 * being sent to Stockfish as if it were a real move.
 */
internal object LegalMoveTransitionValidator {

    fun findLegalMove(
        oldPlacement: String,
        currentPlacement: String,
        mover: Char,
        castling: String,
        enPassant: String,
        halfmove: Int,
        fullmove: Int,
        sourceSquares: Set<Int>,
        destinationSquares: Set<Int>,
    ): String? {
        if (mover != 'w' && mover != 'b') return null
        if (sourceSquares.isEmpty() || destinationSquares.isEmpty()) return null

        return runCatching {
            val fen = "$oldPlacement $mover $castling $enPassant $halfmove $fullmove"
            val board = Board().apply { loadFromFen(fen) }
            val candidates = board.legalMoves().filter { move ->
                val uci = move.toString().lowercase()
                uci.length >= 4 &&
                    squareIndex(uci.substring(0, 2)) in sourceSquares &&
                    squareIndex(uci.substring(2, 4)) in destinationSquares
            }

            candidates.firstNotNullOfOrNull { move: Move ->
                val trial = Board().apply { loadFromFen(fen) }
                if (!trial.doMove(move)) {
                    null
                } else {
                    val resultingPlacement = trial.getFen().substringBefore(' ')
                    move.toString().lowercase().takeIf { resultingPlacement == currentPlacement }
                }
            }
        }.getOrNull()
    }

    private fun squareIndex(square: String): Int {
        if (square.length != 2 || square[0] !in 'a'..'h' || square[1] !in '1'..'8') {
            return -1
        }
        val file = square[0] - 'a'
        val rank = '8' - square[1]
        return rank * 8 + file
    }
}
