package com.poco.chessai.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LegalMoveTransitionValidatorTest {

    @Test
    fun acceptsLegalWhitePawnMove() {
        val result = LegalMoveTransitionValidator.findLegalMove(
            oldPlacement = START,
            currentPlacement = AFTER_E4,
            mover = 'w',
            castling = "KQkq",
            enPassant = "-",
            halfmove = 0,
            fullmove = 1,
            sourceSquares = setOf(52), // e2
            destinationSquares = setOf(36), // e4
        )
        assertEquals("e2e4", result)
    }

    @Test
    fun acceptsLegalBlackMoveAfterWhiteMove() {
        val result = LegalMoveTransitionValidator.findLegalMove(
            oldPlacement = AFTER_E4,
            currentPlacement = AFTER_E4_E5,
            mover = 'b',
            castling = "KQkq",
            enPassant = "e3",
            halfmove = 0,
            fullmove = 1,
            sourceSquares = setOf(12), // e7
            destinationSquares = setOf(28), // e5
        )
        assertEquals("e7e5", result)
    }

    @Test
    fun rejectsImpossiblePawnMove() {
        val result = LegalMoveTransitionValidator.findLegalMove(
            oldPlacement = START,
            currentPlacement = IMPOSSIBLE_E2_E5,
            mover = 'w',
            castling = "KQkq",
            enPassant = "-",
            halfmove = 0,
            fullmove = 1,
            sourceSquares = setOf(52), // e2
            destinationSquares = setOf(28), // e5
        )
        assertNull(result)
    }

    private companion object {
        const val START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR"
        const val AFTER_E4 = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR"
        const val AFTER_E4_E5 = "rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR"
        const val IMPOSSIBLE_E2_E5 = "rnbqkbnr/pppppppp/8/4P3/8/8/PPPP1PPP/RNBQKBNR"
    }
}
