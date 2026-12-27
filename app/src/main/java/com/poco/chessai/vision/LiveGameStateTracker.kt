package com.poco.chessai.vision

/**
 * Reconstructs the parts of FEN that can be tracked from successive stable
 * board images. A mid-game first frame has unknown turn/history and is never
 * sent to Stockfish until a subsequent single move is observed.
 */
class LiveGameStateTracker {
    private object LogTurnHint {
        fun record(mover: Char, next: Char) {
            android.util.Log.i("ChessTurnTracker", "Yellow last-move hint: mover=$mover, next=$next")
        }
    }

    data class Update(
        val analysisFen: String?,
        val message: String,
        val accepted: Boolean = true,
        val positionBaseFen: String? = null,
        val moves: List<String> = emptyList(),
    )

    private var previous: CharArray? = null
    private var playerColor: Char? = null
    private var sideToMove: Char? = null
    private var castling = "-"
    private var enPassant = "-"
    private var halfmove = 0
    private var fullmove = 1
    private var lastAnalyzedFen: String? = null
    private var rejectedPlacement: String? = null
    private var rejectedPlacementCount = 0
    private var historyBaseFen: String? = null
    private val observedMoves = mutableListOf<String>()

    @Synchronized
    fun setPlayerColor(color: Char) {
        require(color == 'w' || color == 'b')
        playerColor = color
    }

    @Synchronized
    fun isWaitingForPlayerMove(): Boolean {
        val ownColor = playerColor ?: return false
        val turn = sideToMove ?: return false
        return ownColor != turn
    }

    @Synchronized
    fun observe(
        recognition: ChessPieceRecognizer.Result,
        highlightedSquares: Set<Int> = emptySet(),
        boardOrientation: Char? = recognition.playerColor,
    ): Update {
        if (playerColor == null && recognition.playerColor != null) playerColor = recognition.playerColor
        val current = parsePlacement(recognition.piecePlacement)
            ?: return Update(null, "Некорректная расстановка фигур")

        val old = previous
        // Chess.com marks the last move with two yellow squares. When exactly
        // one is now empty and the other contains a piece, the destination
        // piece identifies the mover and therefore the next side to move.
        var hintedTurn: Char? = null
        // Highlight coordinates follow the actual on-screen board orientation,
        // which is independent of the side selected by the player.
        val normalizedHighlights = if (boardOrientation == 'b') {
            highlightedSquares.mapTo(mutableSetOf()) { 63 - it }
        } else highlightedSquares
        if (normalizedHighlights.size == 2 && boardOrientation != null) {
            val empty = normalizedHighlights.filter { current[it] == '.' }
            val occupied = normalizedHighlights.filter { current[it] != '.' }
            if (empty.size == 1 && occupied.size == 1) {
                val destinationPiece = current[occupied.single()]
                val mover = if (destinationPiece.isUpperCase()) 'w' else 'b'
                val inferredTurn = if (mover == 'w') 'b' else 'w'
                hintedTurn = inferredTurn
                LogTurnHint.record(mover, inferredTurn)
            }
        }
        if (old == null || old.contentEquals(current)) {
            if (hintedTurn != null) sideToMove = hintedTurn
        }
        if (old == null) {
            previous = current
            if (recognition.piecePlacement == START_PLACEMENT) {
                sideToMove = 'w'
                castling = "KQkq"
                enPassant = "-"
                halfmove = 0
                fullmove = 1
            } else if (hintedTurn != null) {
                // On the first captured frame there is no previous board to
                // compare. The two Chess.com highlights still reveal the last
                // mover, so use them immediately instead of waiting for another
                // recognition cycle with an unchanged position.
                sideToMove = hintedTurn
            }
            historyBaseFen = if (sideToMove != null) buildFen(recognition.piecePlacement) else null
            observedMoves.clear()
            return maybeAnalyze(
                recognition.piecePlacement,
                if (hintedTurn != null && recognition.piecePlacement != START_PLACEMENT)
                    "Очередь определена по жёлтой подсветке Chess.com; очередь $sideToMove"
                else "Начальная позиция сохранена"
            )
        }

        if (old.contentEquals(current)) {
            return maybeAnalyze(recognition.piecePlacement, "Позиция стабильна")
        }

        val changed = (0 until 64).filter { old[it] != current[it] }
        val emptyingSquares = changed.filter { old[it] != '.' && current[it] == '.' }
        val movingDestinations = changed.filter { current[it] != '.' && current[it] != old[it] }
        val expectedMover = sideToMove
        val matchingSources = emptyingSquares.filter { source ->
            movingDestinations.any { destination -> current[destination] == old[source] }
        }
        val fallbackSources = if (matchingSources.isNotEmpty()) matchingSources else emptyingSquares
        val expectedSources = if (expectedMover != null) {
            fallbackSources.filter { (if (old[it].isUpperCase()) 'w' else 'b') == expectedMover }
        } else emptyList()

        // Prefer Chess.com's current last-move marker when it identifies a
        // source that became empty and a destination that now contains a piece.
        // This is especially important when the player made an extra move while
        // the suggested reply was not physically played on the board.
        val hintedSource = normalizedHighlights.singleOrNull { old[it] != '.' && current[it] == '.' }
        val hintedDestination = normalizedHighlights.singleOrNull {
            current[it] != '.' && old[it] != current[it]
        }
        val hintIsCurrentTransition = hintedSource != null && hintedDestination != null &&
            hintedSource in changed && hintedDestination in changed &&
            hintedTurn != null
        val sources = if (hintIsCurrentTransition) listOf(hintedSource!!) else
            if (expectedSources.isNotEmpty()) expectedSources else fallbackSources
        val effectiveDestinations = if (hintIsCurrentTransition) listOf(hintedDestination!!) else movingDestinations
        val mover = if (hintIsCurrentTransition) {
            if (current[hintedDestination!!].isUpperCase()) 'w' else 'b'
        } else {
            sources.map { if (old[it].isUpperCase()) 'w' else 'b' }.distinct().singleOrNull()
        }

        // A single move (including castling/en-passant) is recoverable even
        // when the expected side was stale. More than four changed squares
        // means multiple frames/plies may have been skipped; retry once, then
        // rebase the tracker so it cannot remain stuck on an obsolete board.
        if (changed.size > 4 || sources.isEmpty() || mover == null) {
            if (hintedTurn != null) {
                previous = current
                sideToMove = hintedTurn
                castling = "-"
                enPassant = "-"
                halfmove = 0
                lastAnalyzedFen = null
                historyBaseFen = buildFen(recognition.piecePlacement)
                observedMoves.clear()
                return maybeAnalyze(
                    recognition.piecePlacement,
                    "Очередь определена по подсветке последнего хода Chess.com; очередь $sideToMove"
                )
            }
            return rejectOrResync(recognition.piecePlacement, current, "Переход позиции неоднозначен")
        }

        // Require the complete transition to match one legal chess move.
        // This validates captures, castling, en-passant and promotion as well.
        val validatedUciMove = LegalMoveTransitionValidator.findLegalMove(
            oldPlacement = placementFromBoard(old),
            currentPlacement = recognition.piecePlacement,
            mover = mover,
            castling = castling,
            enPassant = enPassant,
            halfmove = halfmove,
            fullmove = fullmove,
            sourceSquares = sources.toSet(),
            destinationSquares = effectiveDestinations.toSet(),
        )
        if (validatedUciMove == null) {
            if (hintIsCurrentTransition && hintedTurn != null) {
                // More than one ply may have happened between captured frames.
                // The current yellow marker identifies the latest move, so
                // rebase on the fully recognized board instead of inventing
                // an incomplete UCI history from the changed squares.
                previous = current
                sideToMove = hintedTurn
                castling = "-"
                enPassant = "-"
                halfmove = 0
                lastAnalyzedFen = null
                historyBaseFen = buildFen(recognition.piecePlacement)
                observedMoves.clear()
                return maybeAnalyze(
                    recognition.piecePlacement,
                    "Очередь восстановлена по последнему ходу Chess.com; очередь $sideToMove"
                )
            }
            return rejectOrResync(
                recognition.piecePlacement,
                current,
                "Изменение не совпало с легальным шахматным ходом"
            )
        }
        val uciMove = validatedUciMove

        val missedTransition = sideToMove != null && sideToMove != mover
        if (missedTransition) {
            // A capture frame was missed. Trust the detected mover and discard
            // historical rights that can no longer be reconstructed safely.
            castling = "-"
            enPassant = "-"
            halfmove = 0
            if (mover == 'b') fullmove++
        } else {
            updateCastlingRights(old, current)
            enPassant = findEnPassantTarget(old, current, sources)
            val capture = changed.any { old[it] != '.' && current[it] != '.' } ||
                emptyingSquares.any { (if (old[it].isUpperCase()) 'w' else 'b') != mover }
            val pawnMove = sources.any { old[it] == 'P' || old[it] == 'p' }
            halfmove = if (pawnMove || capture) 0 else halfmove + 1
            if (mover == 'b') fullmove++
        }

        sideToMove = if (hintIsCurrentTransition) hintedTurn!! else if (mover == 'w') 'b' else 'w'
        previous = current
        if (!missedTransition && uciMove != null && historyBaseFen != null) {
            observedMoves += uciMove
        } else {
            // Once one or more plies were skipped, the old UCI history no
            // longer describes the board. Start a fresh, internally consistent
            // root at the newly recognized position.
            historyBaseFen = buildFen(recognition.piecePlacement)
            observedMoves.clear()
        }
        val syncMessage = if (missedTransition) {
            "Очередь восстановлена после пропущенного кадра; очередь $sideToMove"
        } else "Ход распознан; очередь $sideToMove"
        return maybeAnalyze(recognition.piecePlacement, syncMessage)
    }

    private fun rejectOrResync(placement: String, current: CharArray, reason: String): Update {
        if (rejectedPlacement == placement) {
            rejectedPlacementCount++
        } else {
            rejectedPlacement = placement
            rejectedPlacementCount = 1
        }
        if (rejectedPlacementCount < 2) {
            return Update(null, "$reason; повторяю распознавание", accepted = false)
        }

        // Two identical recognitions confirm that the old baseline is stale.
        // We can safely rebase the board, but cannot infer whose turn it is
        // from piece placement alone. Do not invent a turn and send a wrong FEN:
        // wait for the next observed move or a Chess.com yellow-square hint.
        previous = current
        sideToMove = null
        castling = "-"
        enPassant = "-"
        halfmove = 0
        lastAnalyzedFen = null
        historyBaseFen = null
        observedMoves.clear()
        rejectedPlacement = null
        rejectedPlacementCount = 0
        return Update(null, "Позиция синхронизирована; определяю очередь по следующему ходу")
    }

    private fun maybeAnalyze(placement: String, message: String): Update {
        val ownColor = playerColor
        val turn = sideToMove
        if (ownColor == null || turn == null || ownColor != turn) {
            return Update(null, "$message; ожидаю ход своей стороны")
        }
        val fen = buildFen(placement)
        if (fen == lastAnalyzedFen) return Update(null, message)
        lastAnalyzedFen = fen
        return Update(
            fen,
            "$message; передаю позицию Stockfish",
            positionBaseFen = historyBaseFen ?: fen,
            moves = observedMoves.toList()
        )
    }

    private fun buildFen(placement: String): String {
        val turn = sideToMove ?: 'w'
        return "$placement $turn $castling $enPassant $halfmove $fullmove"
    }

    private fun placementFromBoard(board: CharArray): String = buildString {
        for (rank in 0 until 8) {
            var empty = 0
            for (file in 0 until 8) {
                val piece = board[rank * 8 + file]
                if (piece == '.') {
                    empty++
                } else {
                    if (empty > 0) append(empty)
                    empty = 0
                    append(piece)
                }
            }
            if (empty > 0) append(empty)
            if (rank != 7) append('/')
        }
    }

    private fun squareName(index: Int): String {
        val file = ('a'.code + index % 8).toChar()
        val rank = ('8'.code - index / 8).toChar()
        return "$file$rank"
    }

    private fun updateCastlingRights(old: CharArray, current: CharArray) {
        if (old[60] == 'K' && current[60] != 'K') removeRights("KQ")
        if (old[4] == 'k' && current[4] != 'k') removeRights("kq")
        if (old[56] == 'R' && current[56] != 'R') removeRights("Q")
        if (old[63] == 'R' && current[63] != 'R') removeRights("K")
        if (old[0] == 'r' && current[0] != 'r') removeRights("q")
        if (old[7] == 'r' && current[7] != 'r') removeRights("k")
        if (castling.isEmpty()) castling = "-"
    }

    private fun removeRights(rights: String) {
        castling = castling.filterNot { it in rights }
        if (castling.isEmpty()) castling = "-"
    }

    private fun findEnPassantTarget(old: CharArray, current: CharArray, sources: List<Int>): String {
        for (from in sources) {
            val piece = old[from]
            if (piece != 'P' && piece != 'p') continue
            val destination = (0 until 64).firstOrNull { index ->
                current[index] == piece && old[index] != piece &&
                    (index % 8) == (from % 8) && kotlin.math.abs(index / 8 - from / 8) == 2
            } ?: continue
            val middleRow = (from / 8 + destination / 8) / 2
            val file = ('a'.code + from % 8).toChar()
            val rank = ('8'.code - middleRow).toChar()
            return "$file$rank"
        }
        return "-"
    }

    private fun parsePlacement(placement: String): CharArray? {
        val rows = placement.split('/')
        if (rows.size != 8) return null
        val board = CharArray(64) { '.' }
        for (row in 0 until 8) {
            var file = 0
            for (symbol in rows[row]) {
                if (symbol in '1'..'8') {
                    file += symbol.digitToInt()
                } else if (symbol in "PNBRQKpnbrqk") {
                    if (file >= 8) return null
                    board[row * 8 + file] = symbol
                    file++
                } else return null
            }
            if (file != 8) return null
        }
        if (board.count { it == 'K' } != 1 || board.count { it == 'k' } != 1) return null
        return board
    }

    companion object {
        private const val START_PLACEMENT =
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR"
    }
}
