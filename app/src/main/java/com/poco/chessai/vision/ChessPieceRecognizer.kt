package com.poco.chessai.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import java.nio.FloatBuffer
import android.util.Log
import kotlin.math.exp

/**
 * On-device 64-square chess position recognizer.
 *
 * Model: ChessQ Lite V4 ViT-S ONNX INT8. The model is non-commercial
 * (PolyForm Noncommercial 1.0.0); see README and upstream model notice.
 */
class ChessPieceRecognizer(context: Context) {
    data class Result(
        val piecePlacement: String,
        val confidence: Float,
        val minSquareConfidence: Float,
        val playerColor: Char?,
    )

    @Volatile var lastFailureReason: String = "Ожидаю первый кадр"
        private set

    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession by lazy {
        val bytes = context.assets.open(MODEL_ASSET).use { it.readBytes() }
        Log.i(TAG, "Loading model: $MODEL_ASSET (${bytes.size} bytes), ONNX Runtime=${environment.version}")
        OrtSession.SessionOptions().use { options ->
            // Limit parallel allocations for this large vision model on mobile.
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            environment.createSession(bytes, options)
        }
    }
    private val inputName: String by lazy {
        session.inputNames.singleOrNull()
            ?: throw IllegalStateException("Ожидался один вход модели, получено: ${session.inputNames}")
    }

    @Synchronized
    fun recognize(board: Bitmap): Result? {
        var stage = "проверка изображения"
        try {
            require(board.width == board.height) {
                "Для модели нужна квадратная доска, получено ${board.width}×${board.height}"
            }
            stage = "подготовка входного тензора"
            val input = preprocess(board)
            val shape = longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
            Log.d(TAG, "ONNX inference: input=$inputName shape=${shape.contentToString()} values=${input.size}")

            stage = "создание ONNX-тензора"
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), shape).use { tensor ->
                stage = "выполнение session.run"
                session.run(mapOf(inputName to tensor)).use { outputs ->
                    stage = "чтение результата ONNX"
                    if (outputs.size() != 1) {
                        throw IllegalStateException("Модель вернула ${outputs.size()} выходов вместо одного")
                    }
                    val raw = outputs[0].value
                    @Suppress("UNCHECKED_CAST")
                    val batch = raw as? Array<Array<FloatArray>>
                        ?: throw IllegalStateException("Неожиданный формат выхода ONNX: ${raw?.javaClass?.name}")
                    if (batch.size != 1 || batch[0].size != 64) {
                        throw IllegalStateException("Неожиданный размер выхода ONNX: batch=${batch.size}, squares=${batch.firstOrNull()?.size}")
                    }
                    stage = "распознавание 64 клеток"
                    val result = decode(batch[0])
                    lastFailureReason = if (result == null) lastFailureReason else "Позиция распознана"
                    return result
                }
            }
        } catch (error: Exception) {
            val detail = "${error.javaClass.simpleName}: ${error.message ?: "без сообщения"}"
            Log.e(TAG, "Failed at stage '$stage': $detail", error)
            throw IllegalStateException("Этап: $stage. $detail", error)
        }
    }

    private fun preprocess(bitmap: Bitmap): FloatArray {
        val resized = Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        resized.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        if (resized !== bitmap) resized.recycle()

        val channelSize = INPUT_SIZE * INPUT_SIZE
        val output = FloatArray(channelSize * 3)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            val red = ((pixel shr 16) and 0xff) / 255f
            val green = ((pixel shr 8) and 0xff) / 255f
            val blue = (pixel and 0xff) / 255f
            output[i] = (red - MEAN[0]) / STD[0]
            output[channelSize + i] = (green - MEAN[1]) / STD[1]
            output[channelSize * 2 + i] = (blue - MEAN[2]) / STD[2]
        }
        return output
    }

    private fun decode(logits: Array<FloatArray>): Result? {
        if (logits.size != 64 || logits.any { it.size != PIECES.length }) {
            lastFailureReason = "Неверный размер выхода модели"
            Log.w(TAG, lastFailureReason)
            return null
        }
        val symbols = CharArray(64)
        val scores = FloatArray(64)
        for (square in 0 until 64) {
            val (index, confidence) = argmax(logits[square])
            symbols[square] = PIECES[index]
            scores[square] = confidence
        }

        // ChessQ returns squares in image reading order. If the board is shown
        // from Black's side, the bottom two ranks contain mostly black pieces.
        val topWhite = countColor(symbols, 0, 16, true)
        val topBlack = countColor(symbols, 0, 16, false)
        val bottomWhite = countColor(symbols, 48, 64, true)
        val bottomBlack = countColor(symbols, 48, 64, false)
        val playerColor = when {
            bottomWhite >= bottomBlack + 2 -> 'w'
            bottomBlack >= bottomWhite + 2 -> 'b'
            else -> null
        }

        if (topWhite > topBlack && bottomBlack > bottomWhite) {
            val rotated = symbols.reversedArray()
            val rotatedScores = scores.reversedArray()
            rotated.copyInto(symbols)
            rotatedScores.copyInto(scores)
        }

        val whiteKingSquares = symbols.indices.filter { symbols[it] == 'K' }
        val blackKingSquares = symbols.indices.filter { symbols[it] == 'k' }
        val whiteKingCandidates = logits.indices
            .sortedByDescending { logits[it].getOrNull(6) ?: Float.NEGATIVE_INFINITY }
            .take(5)
            .joinToString { "${squareName(it)}:${"%.3f".format(argmax(logits[it]).second)}" }
        val blackKingCandidates = logits.indices
            .sortedByDescending { logits[it].getOrNull(12) ?: Float.NEGATIVE_INFINITY }
            .take(5)
            .joinToString { "${squareName(it)}:${"%.3f".format(argmax(logits[it]).second)}" }
        if (whiteKingSquares.size != 1 || blackKingSquares.size != 1) {
            lastFailureReason = "Короли: белых ${whiteKingSquares.size}, чёрных ${blackKingSquares.size}"
            val grid = (0 until 8).joinToString("/") { rank ->
                (0 until 8).joinToString("") { file ->
                    val index = rank * 8 + file
                    "${symbols[index]}(${"%.2f".format(scores[index])})"
                }
            }
            Log.w(TAG, "$lastFailureReason; board=$grid; whiteKingCandidates=$whiteKingCandidates; blackKingCandidates=$blackKingCandidates")
            return null
        }

        val mean = scores.average().toFloat()
        val minimum = scores.minOrNull() ?: 0f
        if (mean < MIN_MEAN_CONFIDENCE || minimum < MIN_SQUARE_CONFIDENCE) {
            lastFailureReason = "Низкая уверенность: средняя ${"%.2f".format(mean)}, минимум ${"%.2f".format(minimum)}"
            Log.w(TAG, lastFailureReason)
            return null
        }

        val placement = buildString {
            for (rank in 0 until 8) {
                var empty = 0
                for (file in 0 until 8) {
                    val piece = symbols[rank * 8 + file]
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
        return Result(placement, mean, minimum, playerColor)
    }

    private fun squareName(index: Int): String {
        val file = ('a'.code + index % 8).toChar()
        val rank = ('8'.code - index / 8).toChar()
        return "$file$rank"
    }

    private fun countColor(board: CharArray, start: Int, end: Int, white: Boolean): Int =
        (start until end).count { index ->
            val piece = board[index]
            piece != '.' && piece.isUpperCase() == white
        }

    private fun argmax(values: FloatArray): Pair<Int, Float> {
        var bestIndex = 0
        var bestValue = values[0]
        for (i in 1 until values.size) {
            if (values[i] > bestValue) {
                bestValue = values[i]
                bestIndex = i
            }
        }
        var sum = 0f
        for (value in values) sum += exp(value - bestValue)
        return bestIndex to (1f / sum)
    }

    companion object {
        private const val TAG = "ChessAI_ONNX"
        private const val MODEL_ASSET = "models/chessq-lite-v4-int8.onnx"
        private const val INPUT_SIZE = 644
        private const val PIECES = ".PNBRQKpnbrqk"
        private const val MIN_MEAN_CONFIDENCE = 0.52f
        private const val MIN_SQUARE_CONFIDENCE = 0.10f
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}
