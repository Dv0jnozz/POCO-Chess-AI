package com.poco.chessai.engine

import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.BufferedReader
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

data class EngineResult(val bestMove: String, val evaluation: String, val depth: Int)

/**
 * Keeps one UCI process alive for the lifetime of the service.
 * Hash and UCI initialization are retained between positions.
 */
class StockfishEngine(private val binary: File) {
    private var process: Process? = null
    private var input: BufferedWriter? = null
    private var lines = LinkedBlockingQueue<String>()
    private var readerThread: Thread? = null
    private var configured = false
    private var searchActive = false

    @Synchronized
    fun analyze(
        fen: String,
        moveTimeMs: Int = 50,
        positionBaseFen: String = fen,
        moves: List<String> = emptyList(),
    ): EngineResult {
        require(fen.split(" ").size == 6) { "FEN должен содержать 6 полей" }
        require(positionBaseFen.split(" ").size == 6) { "Начальная FEN истории должна содержать 6 полей" }
        require(moves.all { it.matches(Regex("[a-h][1-8][a-h][1-8][qrbn]?")) }) { "Некорректная история ходов UCI" }
        require(moveTimeMs in 10..10000) { "Некорректное время анализа" }
        ensureStarted()
        val writer = input ?: error("Stockfish не запущен")
        try {
            // If an older search was interrupted, finish stopping it before
            // issuing a new position to the same UCI process.
            if (searchActive) {
                writer.write("stop"); writer.newLine(); writer.flush()
                val stopped = drainUntilBestMove(2500L, allowMissing = true)
                searchActive = false
                if (!stopped) {
                    // Never send a new position while the previous UCI search may still run.
                    restart()
                    ensureStarted()
                }
            }

            // Supplying the move list is essential: a bare current FEN loses
            // repetition history, so Stockfish may keep checking with the queen
            // without realizing that the same position has already repeated.
            val positionCommand = buildString {
                append("position fen ")
                append(positionBaseFen)
                if (moves.isNotEmpty()) append(" moves ").append(moves.joinToString(" "))
            }
            writer.write(positionCommand); writer.newLine()
            writer.write("go movetime $moveTimeMs"); writer.newLine()
            writer.flush()
            searchActive = true

            var depth = 0
            var evaluation = "—"
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(moveTimeMs + 5000L)
            while (System.nanoTime() < deadline) {
                val line = lines.poll(250, TimeUnit.MILLISECONDS) ?: continue
                if (line.startsWith("info ")) {
                    Regex("""\bdepth (\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { depth = it }
                    val cp = Regex("""\bscore cp (-?\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull()
                    val mate = Regex("""\bscore mate (-?\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull()
                    if (cp != null) evaluation = "%.2f".format(java.util.Locale.US, cp / 100.0)
                    if (mate != null) evaluation = "M$mate"
                }
                if (line.startsWith("bestmove ")) {
                    val move = line.split(" ").getOrNull(1)
                    searchActive = false
                    if (!move.isNullOrBlank() && move != "(none)") return EngineResult(move, evaluation, depth)
                    // A terminal position is not an engine failure.
                    return EngineResult("0000", evaluation, depth)
                }
            }
            restart()
            error("Тайм-аут анализа Stockfish")
        } catch (interrupted: InterruptedException) {
            // InterruptedException clears the flag, but poll() can throw after another
            // interrupt. Explicitly clear it while draining the UCI stop response.
            Thread.interrupted()
            runCatching { writer.write("stop"); writer.newLine(); writer.flush() }
            val stopped = runCatching {
                drainUntilBestMove(2500L, allowMissing = true)
            }.getOrDefault(false)
            searchActive = false
            if (!stopped) restart()
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (failure: Exception) {
            // A protocol/search failure can leave unread UCI output even while
            // the native process is alive. Restart to avoid poisoning the next
            // opening-position analysis with stale lines or search state.
            restart()
            throw failure
        }
    }

    private fun ensureStarted() {
        if (process?.isAlive == true && configured) return
        restart()
        require(binary.exists()) { "Движок Stockfish не найден в APK" }
        binary.setExecutable(true, true)
        val p = ProcessBuilder(binary.absolutePath).redirectErrorStream(true).start()
        process = p
        input = BufferedWriter(OutputStreamWriter(p.outputStream))
        lines = LinkedBlockingQueue()
        val reader = BufferedReader(InputStreamReader(p.inputStream))
        readerThread = Thread({
            try {
                while (true) {
                    val line = reader.readLine() ?: break
                    lines.offer(line)
                }
            } catch (_: Exception) { }
        }, "StockfishOutput").apply { isDaemon = true; start() }
        send("uci")
        waitForToken("uciok", 10000)
        val cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        send("setoption name Threads value $cpuThreads")
        send("setoption name Hash value 256")
        send("isready")
        waitForToken("readyok", 10000)
        configured = true
    }

    private fun send(command: String) {
        val writer = input ?: error("Stockfish stdin недоступен")
        writer.write(command); writer.newLine(); writer.flush()
    }

    private fun waitForToken(token: String, timeoutMs: Long) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            val line = lines.poll(200, TimeUnit.MILLISECONDS) ?: continue
            if (line.contains(token)) return
        }
        restart()
        error("Stockfish не ответил: $token")
    }

    private fun drainUntilBestMove(timeoutMs: Long, allowMissing: Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            val line = lines.poll(100, TimeUnit.MILLISECONDS) ?: continue
            if (line.startsWith("bestmove ")) return true
        }
        if (!allowMissing) error("Stockfish не завершил поиск")
        return false
    }

    @Synchronized
    fun close() {
        runCatching { send("quit") }
        restart()
    }

    private fun restart() {
        runCatching { input?.close() }
        process?.let { p ->
            runCatching { p.destroy() }
            if (p.isAlive) runCatching { p.destroyForcibly() }
        }
        process = null
        input = null
        configured = false
        searchActive = false
        readerThread = null
        lines = LinkedBlockingQueue()
    }
}
