package com.poco.chessai.engine

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

data class EngineResult(val bestMove: String, val evaluation: String, val depth: Int)

class StockfishEngine(private val binary: File) {
    fun analyze(fen: String, moveTimeMs: Int = 1500): EngineResult {
        require(fen.split(" ").size == 6) { "FEN должен содержать 6 полей" }
        require(binary.exists()) { "Движок Stockfish не найден в APK" }
        binary.setExecutable(true, true)
        val process = ProcessBuilder(binary.absolutePath).redirectErrorStream(true).start()
        val input = BufferedWriter(OutputStreamWriter(process.outputStream))
        val output = BufferedReader(InputStreamReader(process.inputStream))
        fun send(command: String) {
            input.write(command)
            input.newLine()
            input.flush()
        }
        fun waitFor(token: String, timeoutMs: Long = 10000): String {
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) {
                if (!output.ready()) {
                    Thread.sleep(15)
                    continue
                }
                val line = output.readLine() ?: break
                if (line.contains(token)) return line
            }
            error("Stockfish не ответил: $token")
        }
        return try {
            send("uci")
            waitFor("uciok")
            send("isready")
            waitFor("readyok")
            send("setoption name Threads value 2")
            send("setoption name Hash value 64")
            send("position fen $fen")
            send("go movetime $moveTimeMs")
            var depth = 0
            var evaluation = "—"
            var bestMove: String? = null
            val end = System.currentTimeMillis() + moveTimeMs + 15000L
            while (System.currentTimeMillis() < end) {
                val line = output.readLine() ?: break
                if (line.startsWith("info ")) {
                    Regex("""\bdepth (\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { depth = it }
                    val cp = Regex("""\bscore cp (-?\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull()
                    val mate = Regex("""\bscore mate (-?\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull()
                    if (cp != null) evaluation = "%.2f".format(java.util.Locale.US, cp / 100.0)
                    if (mate != null) evaluation = "M$mate"
                }
                if (line.startsWith("bestmove ")) {
                    bestMove = line.split(" ").getOrNull(1)
                    break
                }
            }
            EngineResult(bestMove ?: error("Stockfish не вернул лучший ход"), evaluation, depth)
        } finally {
            runCatching { send("quit") }
            process.destroy()
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
