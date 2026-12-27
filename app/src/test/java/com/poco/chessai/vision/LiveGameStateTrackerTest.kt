package com.poco.chessai.vision

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveGameStateTrackerTest {

    @Test
    fun restoresBlackTurnWhenWhiteMovesAgainBeforeSuggestedReply() {
        val tracker = LiveGameStateTracker()
        tracker.setPlayerColor('b')

        tracker.observe(result(START), boardOrientation = 'w')

        val afterE4 = tracker.observe(
            result(AFTER_E4),
            highlightedSquares = setOf(52, 36), // e2-e4
            boardOrientation = 'w',
        )
        assertNotNull("Black should receive analysis after 1.e4", afterE4.analysisFen)

        val afterNf3 = tracker.observe(
            result(AFTER_E4_NF3),
            highlightedSquares = setOf(62, 45), // g1-f3
            boardOrientation = 'w',
        )

        assertNotNull("Tracker should recover Black's turn after the extra White move", afterNf3.analysisFen)
        assertTrue(afterNf3.message.contains("последнему ходу Chess.com"))
        assertTrue(afterNf3.analysisFen!!.contains(" b "))
        assertTrue(afterNf3.moves.isEmpty())
    }

    private fun result(placement: String) =
        ChessPieceRecognizer.Result(placement, 0.99f, 0.9f, 'w')

    private companion object {
        const val START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR"
        const val AFTER_E4 = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR"
        const val AFTER_E4_NF3 = "rnbqkbnr/pppp1ppp/8/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R"
    }
}
