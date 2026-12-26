package com.poco.chessai.engine

import com.poco.chessai.chess.ChessMove
import com.poco.chessai.chess.MoveSuggestion

/**
 * Engine boundary. The first implementation will wrap a local Stockfish process.
 * Calls should run off the main thread.
 */
interface ChessEngine {
    suspend fun analyse(fen: String, depth: Int): MoveSuggestion
}

/** Small parser for the UCI 'bestmove' response. */
object UciResponseParser {
    fun parseBestMove(line: String): ChessMove? {
        val tokens = line.trim().split(Regex("\\s+"))
        if (tokens.size < 2 || tokens[0] != "bestmove" || tokens[1] == "(none)") {
            return null
        }
        return ChessMove.parseUci(tokens[1])
    }
}
