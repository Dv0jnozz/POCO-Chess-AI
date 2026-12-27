package com.poco.chessai.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.poco.chessai.vision.BoardGeometryDetector
import com.poco.chessai.vision.ChessPieceRecognizer
import com.poco.chessai.vision.LiveGameStateTracker
import com.poco.chessai.overlay.OverlayService

/**
 * Owns the user-approved screen capture session.
 * Frames are sampled on a worker thread for an initial board-geometry pass.
 */
class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var visionThread: HandlerThread? = null
    private var visionHandler: Handler? = null
    private val boardDetector = BoardGeometryDetector()
    // Board geometry is effectively fixed during a game; avoid the expensive full-frame search on every capture.
    @Volatile private var cachedBoardBounds: BoardGeometryDetector.BoardBounds? = null
    private var previousBoardFingerprint: IntArray? = null
    private var pendingBoardFingerprint: IntArray? = null
    private var pendingStableFrames = 0
    private var lastFailedFingerprint: IntArray? = null
    private var lastRecognitionAttemptAt = 0L
    private var lastWaitingWatchdogAt = 0L
    private val pieceRecognizer by lazy { ChessPieceRecognizer(this) }
    private val gameStateTracker = LiveGameStateTracker()
    private var lastPiecePlacement: String? = null
    private var stablePlacementFrames = 0
    @Volatile private var lastAnalysisAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START) return START_NOT_STICKY

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, ActivityResultCode.RESULT_CANCELED)
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != ActivityResultCode.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Chess AI")
            .setContentText("Screen capture is active")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        startCapture(resultCode, resultData)
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val selectedColor = getSharedPreferences("poco_chess_settings", MODE_PRIVATE)
            .getString("player_color", "w")?.firstOrNull()?.takeIf { it == 'w' || it == 'b' } ?: 'w'
        gameStateTracker.setPlayerColor(selectedColor)
        projection = manager.getMediaProjection(resultCode, data)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)

        visionThread = HandlerThread("ChessBoardVision").also { it.start() }
        visionHandler = Handler(visionThread!!.looper)
        imageReader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, android.graphics.PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            val now = SystemClock.elapsedRealtime()
            if (now - lastAnalysisAt < ANALYSIS_INTERVAL_MS) {
                image.close()
            } else {
                lastAnalysisAt = now
                visionHandler?.post {
                    try {
                        analyzeFrame(image)
                    } catch (error: Exception) {
                        Log.e(TAG, "Frame analysis failed before a move could be produced", error)
                        val details = generateSequence(error as Throwable?) { it.cause }
                            .map { it.javaClass.simpleName + ": " + (it.message ?: "без сообщения") }
                            .joinToString(" <- ")
                        publishOverlayStatus("ОШИБКА ОБРАБОТКИ", details.take(500))
                    } finally {
                        image.close()
                    }
                } ?: image.close()
            }
        }, visionHandler)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopCapture()
                stopSelf()
            }
        }, visionHandler)
        virtualDisplay = projection?.createVirtualDisplay(
            "ChessAIScreen",
            metrics.widthPixels,
            metrics.heightPixels,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            visionHandler
        )
    }

    private fun analyzeFrame(image: Image) {
        val plane = image.planes.firstOrNull() ?: return
        val width = image.width
        val height = image.height
        Log.d(TAG, "Capture frame=${width}x${height}; target device profile=1220x2712")
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val buffer = plane.buffer
        val rowPadding = rowStride - pixelStride * width
        val paddedWidth = width + rowPadding / pixelStride
        val pixels = IntArray(paddedWidth * height)
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        for (y in 0 until height) {
            val rowStart = y * rowStride
            for (x in 0 until width) {
                val offset = rowStart + x * pixelStride
                val red = bytes[offset].toInt() and 0xff
                val green = bytes[offset + 1].toInt() and 0xff
                val blue = bytes[offset + 2].toInt() and 0xff
                val alpha = bytes[offset + 3].toInt() and 0xff
                pixels[y * paddedWidth + x] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        val paddedBitmap = Bitmap.createBitmap(pixels, paddedWidth, height, Bitmap.Config.ARGB_8888)
        // ImageReader rows can contain alignment padding. Never let that padding
        // become part of the screenshot or distort the board aspect ratio.
        val fullBitmap = if (paddedWidth != width) {
            Bitmap.createBitmap(paddedBitmap, 0, 0, width, height).also { paddedBitmap.recycle() }
        } else paddedBitmap
        val scale = minOf(1f, MAX_ANALYSIS_WIDTH.toFloat() / fullBitmap.width)
        val analysisBitmap = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                fullBitmap,
                (fullBitmap.width * scale).toInt().coerceAtLeast(1),
                (fullBitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else fullBitmap
        try {
            val bounds = cachedBoardBounds ?: boardDetector.detect(analysisBitmap)?.also { cachedBoardBounds = it }
            if (bounds != null) {
                Log.i(TAG, "Board candidate: frame=${width}x${height}, analysis=${analysisBitmap.width}x${analysisBitmap.height}, rect=(${bounds.left},${bounds.top})-${bounds.right},${bounds.bottom}, square=${bounds.squareSize}, confidence=${bounds.confidence}")
            }
            if (bounds != null &&
                bounds.left >= 0 && bounds.top >= 0 &&
                bounds.right <= analysisBitmap.width &&
                bounds.bottom <= analysisBitmap.height
            ) {
                val boardBitmap = Bitmap.createBitmap(
                    analysisBitmap,
                    bounds.left,
                    bounds.top,
                    bounds.squareSize * 8,
                    bounds.squareSize * 8
                )
                try {
                    // Compare a tiny board fingerprint first. Require two identical changed frames,
                    // then run the expensive neural model once for that stable position.
                    val fingerprint = boardFingerprint(boardBitmap)
                    val previous = previousBoardFingerprint
                    val now = SystemClock.elapsedRealtime()
                    val fingerprintUnchanged = previous != null &&
                        fingerprintDistance(fingerprint, previous) <= FINGERPRINT_SAME_THRESHOLD
                    val waitingWatchdogDue = fingerprintUnchanged &&
                        gameStateTracker.isWaitingForPlayerMove() &&
                        now - lastWaitingWatchdogAt >= WAITING_WATCHDOG_INTERVAL_MS
                    if (fingerprintUnchanged && !waitingWatchdogDue) {
                        pendingBoardFingerprint = null
                        pendingStableFrames = 0
                    } else {
                        if (waitingWatchdogDue) {
                            // The fast fingerprint can miss a subtle board update. The current
                            // frame is already stable against the committed baseline, so force
                            // one neural re-check without running it on every captured frame.
                            lastWaitingWatchdogAt = now
                            pendingBoardFingerprint = fingerprint
                            pendingStableFrames = 2
                            Log.i(TAG, "Waiting watchdog: rechecking a visually unchanged board")
                        } else {
                            val pending = pendingBoardFingerprint
                            if (pending != null && fingerprintDistance(fingerprint, pending) <= FINGERPRINT_SAME_THRESHOLD) {
                                pendingStableFrames++
                            } else {
                                pendingBoardFingerprint = fingerprint
                                pendingStableFrames = 1
                            }
                        }
                        if (pendingStableFrames >= 2) {
                            val sameFailedFrame = lastFailedFingerprint?.let { fingerprintDistance(it, fingerprint) <= FINGERPRINT_SAME_THRESHOLD } == true
                            if (!sameFailedFrame || now - lastRecognitionAttemptAt >= RECOGNITION_RETRY_INTERVAL_MS) {
                                lastRecognitionAttemptAt = now
                                pendingBoardFingerprint = null
                                pendingStableFrames = 0
                                val recognized = pieceRecognizer.recognize(boardBitmap)
                                if (recognized == null) {
                                    // Invalid crops are not committed as processed positions.
                                    // Retry at a bounded rate and reacquire the board geometry.
                                    lastFailedFingerprint = fingerprint
                                    cachedBoardBounds = null
                                    lastPiecePlacement = null
                                    stablePlacementFrames = 0
                                    Log.w(TAG, "Recognition rejected; retrying with fresh geometry: ${pieceRecognizer.lastFailureReason}")
                                    publishOverlayStatus("РАСПОЗНАВАНИЕ ФИГУР", "${pieceRecognizer.lastFailureReason}. Повторяю попытку.")
                                } else {
                                    lastPiecePlacement = recognized.piecePlacement;
                                stablePlacementFrames = 1
                                Log.i(TAG, "Recognized changed board: confidence=${recognized.confidence}, playerColor=${recognized.playerColor}, placement=${recognized.piecePlacement}")
                                val selectedColor = getSharedPreferences("poco_chess_settings", MODE_PRIVATE)
                                    .getString("player_color", "w")?.firstOrNull()?.takeIf { it == 'w' || it == 'b' } ?: 'w'
                                gameStateTracker.setPlayerColor(selectedColor)
                                val highlightedSquares = detectYellowHighlightedSquares(boardBitmap)
                                val update = gameStateTracker.observe(recognized, highlightedSquares)
                                Log.i(TAG, "Yellow last-move squares=${highlightedSquares.sorted()}")
                                if (update.accepted) {
                                    previousBoardFingerprint = fingerprint
                                    lastFailedFingerprint = null
                                    if (Settings.canDrawOverlays(this)) {
                                        startService(Intent(this, OverlayService::class.java).apply {
                                            action = OverlayService.ACTION_CLEAR_ARROW
                                        })
                                    }
                                } else {
                                    lastFailedFingerprint = fingerprint
                                    lastRecognitionAttemptAt = SystemClock.elapsedRealtime()
                                    Log.w(TAG, "Position transition rejected; retrying same frame: ${update.message}")
                                }
                                Log.i(TAG, update.message)
                                publishOverlayStatus(
                                    if (update.analysisFen != null) "ПОЗИЦИЯ РАСПОЗНАНА" else "ПОЗИЦИЯ ОТСЛЕЖИВАЕТСЯ",
                                    update.message
                                )
                                val fen = update.analysisFen
                                if (fen != null && Settings.canDrawOverlays(this)) {
                                    startService(Intent(this, OverlayService::class.java).apply {
                                        action = OverlayService.ACTION_ANALYZE
                                        putExtra(OverlayService.EXTRA_FEN, fen)
                                        putExtra(OverlayService.EXTRA_POSITION_BASE_FEN, update.positionBaseFen ?: fen)
                                        putExtra(OverlayService.EXTRA_MOVE_HISTORY, update.moves.joinToString(" "))
                                        putExtra(OverlayService.EXTRA_BOARD_LEFT, (bounds.left.toFloat() * width / analysisBitmap.width).toInt())
                                        putExtra(OverlayService.EXTRA_BOARD_TOP, (bounds.top.toFloat() * height / analysisBitmap.height).toInt())
                                        putExtra(OverlayService.EXTRA_BOARD_SIZE, (bounds.squareSize.toFloat() * 8 * width / analysisBitmap.width).toInt())
                                        putExtra(OverlayService.EXTRA_BOARD_FLIPPED, (recognized.playerColor ?: selectedColor) == 'b')
                                    })
                                }
                            }
                            }
                        }
                    }
                } finally {
                    boardBitmap.recycle()
                }
            } else {
                Log.d(TAG, "No confident board: capture=${width}x${height}, analysis=${analysisBitmap.width}x${analysisBitmap.height}, expected device profile=1220x2712")
                publishOverlayStatus("ПОИСК ШАХМАТНОЙ ДОСКИ", "Доска не найдена: кадр ${analysisBitmap.width}×${analysisBitmap.height}, захват ${width}×${height}.")
            }
        } finally {
            if (analysisBitmap !== fullBitmap) analysisBitmap.recycle()
            fullBitmap.recycle()
        }
    }


    /**
     * Chess.com paints the origin and destination squares of the last move
     * bright yellow. Sample a grid inside each square, away from borders;
     * require several yellow samples so yellow piece details alone do not
     * mark a square. Returns screen-order square indices (a8=0 ... h1=63).
     */
    private fun detectYellowHighlightedSquares(bitmap: Bitmap): Set<Int> {
        val result = mutableSetOf<Int>()
        for (row in 0 until 8) {
            for (file in 0 until 8) {
                var yellowSamples = 0
                var samples = 0
                for (gy in 0 until 5) {
                    for (gx in 0 until 5) {
                        val px = ((file + (gx + 1f) / 6f) * bitmap.width / 8f)
                            .toInt().coerceIn(0, bitmap.width - 1)
                        val py = ((row + (gy + 1f) / 6f) * bitmap.height / 8f)
                            .toInt().coerceIn(0, bitmap.height - 1)
                        val pixel = bitmap.getPixel(px, py)
                        val red = pixel ushr 16 and 0xff
                        val green = pixel ushr 8 and 0xff
                        val blue = pixel and 0xff
                        // Broad RGB gate for the lime/yellow last-move tint.
                        if (red >= 165 && green >= 145 && blue <= 150 &&
                            red - blue >= 45 && green - blue >= 35
                        ) yellowSamples++
                        samples++
                    }
                }
                if (yellowSamples >= 7 && yellowSamples * 100 / samples >= 28) {
                    result += row * 8 + file
                }
            }
        }
        return if (result.size == 2) result else emptySet()
    }

    /**
     * Sample every square independently. A coarse 24x24 grid can miss a piece
     * that moves between sample points (especially on animated boards). The
     * 5x5 interior grid per square gives 1,600 stable samples without running
     * the neural recognizer on every captured frame.
     */
    private fun boardFingerprint(bitmap: Bitmap): IntArray {
        val samples = IntArray(FINGERPRINT_SIDE * FINGERPRINT_SIDE)
        for (y in 0 until FINGERPRINT_SIDE) {
            val squareY = y / SAMPLES_PER_SQUARE
            val innerY = y % SAMPLES_PER_SQUARE
            val py = ((squareY + (innerY + 1f) / (SAMPLES_PER_SQUARE + 1f)) * bitmap.height / 8f)
                .toInt().coerceIn(0, bitmap.height - 1)
            for (x in 0 until FINGERPRINT_SIDE) {
                val squareX = x / SAMPLES_PER_SQUARE
                val innerX = x % SAMPLES_PER_SQUARE
                val px = ((squareX + (innerX + 1f) / (SAMPLES_PER_SQUARE + 1f)) * bitmap.width / 8f)
                    .toInt().coerceIn(0, bitmap.width - 1)
                val pixel = bitmap.getPixel(px, py)
                val red = pixel ushr 16 and 0xff
                val green = pixel ushr 8 and 0xff
                val blue = pixel and 0xff
                samples[y * FINGERPRINT_SIDE + x] = (red * 3 + green * 6 + blue) / 10
            }
        }
        return samples
    }

    /** Number of sample points whose luminance changed beyond capture noise. */
    private fun fingerprintDistance(first: IntArray, second: IntArray): Int {
        if (first.size != second.size) return Int.MAX_VALUE
        var changed = 0
        for (i in first.indices) {
            if (kotlin.math.abs(first[i] - second[i]) > FINGERPRINT_PIXEL_DELTA) changed++
        }
        return changed
    }

    private fun publishOverlayStatus(status: String, detail: String) {
        if (!Settings.canDrawOverlays(this)) return
        runCatching {
            startService(Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_STATUS
                putExtra(OverlayService.EXTRA_STATUS, status)
                putExtra(OverlayService.EXTRA_DETAIL, detail)
            })
        }.onFailure { Log.w(TAG, "Could not update overlay status", it) }
    }

    private fun stopCapture() {
        val activeProjection = projection
        projection = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null
        visionThread?.quitSafely()
        visionThread = null
        visionHandler = null
        activeProjection?.stop()
        if (Build.VERSION.SDK_INT >= 24) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Screen capture", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.poco.chessai.capture.START"
        const val ACTION_STOP = "com.poco.chessai.capture.STOP"
        const val EXTRA_RESULT_CODE = "capture_result_code"
        const val EXTRA_RESULT_DATA = "capture_result_data"
        private const val CHANNEL_ID = "screen_capture"
        private const val NOTIFICATION_ID = 41
        private const val TAG = "ChessAIVision"
        private const val ANALYSIS_INTERVAL_MS = 50L
        private const val RECOGNITION_RETRY_INTERVAL_MS = 200L
        private const val WAITING_WATCHDOG_INTERVAL_MS = 1_500L
        private const val SAMPLES_PER_SQUARE = 5
        private const val FINGERPRINT_SIDE = 8 * SAMPLES_PER_SQUARE
        private const val FINGERPRINT_PIXEL_DELTA = 14
        private const val FINGERPRINT_SAME_THRESHOLD = 24
        private const val MAX_ANALYSIS_WIDTH = 420
    }

    private object ActivityResultCode {
        const val RESULT_CANCELED = 0
        const val RESULT_OK = -1
    }
}
