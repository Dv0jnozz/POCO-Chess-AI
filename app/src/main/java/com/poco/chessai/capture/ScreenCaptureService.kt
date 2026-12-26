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
            val bounds = boardDetector.detect(analysisBitmap)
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
                    val recognized = pieceRecognizer.recognize(boardBitmap)
                    if (recognized == null) {
                        lastPiecePlacement = null
                        stablePlacementFrames = 0
                        Log.d(TAG, "Board found, but piece recognition confidence or king validation was insufficient")
                        publishOverlayStatus("РАСПОЗНАВАНИЕ ФИГУР", "Доска найдена, но модель не уверена в фигурах. Проверяю следующий кадр.")
                    } else {
                        if (recognized.piecePlacement == lastPiecePlacement) {
                            stablePlacementFrames++
                        } else {
                            lastPiecePlacement = recognized.piecePlacement
                            stablePlacementFrames = 1
                        }
                        Log.i(
                            TAG,
                            "Piece map candidate: confidence=${recognized.confidence}, minSquare=${recognized.minSquareConfidence}, playerColor=${recognized.playerColor}, stableFrames=$stablePlacementFrames, placement=${recognized.piecePlacement}"
                        )
                        if (stablePlacementFrames >= REQUIRED_STABLE_FRAMES) {
                            val selectedColor = getSharedPreferences("poco_chess_settings", MODE_PRIVATE)
                                .getString("player_color", "w")?.firstOrNull()?.takeIf { it == 'w' || it == 'b' } ?: 'w'
                            gameStateTracker.setPlayerColor(selectedColor)
                            val update = gameStateTracker.observe(recognized)
                            Log.i(TAG, update.message)
                            publishOverlayStatus(
                                if (update.analysisFen != null) "ПОЗИЦИЯ РАСПОЗНАНА" else "ПОЗИЦИЯ ОТСЛЕЖИВАЕТСЯ",
                                update.message
                            )
                            val fen = update.analysisFen
                            if (fen != null) {
                                if (Settings.canDrawOverlays(this)) {
                                    startService(Intent(this, OverlayService::class.java).apply {
                                        action = OverlayService.ACTION_ANALYZE
                                        putExtra(OverlayService.EXTRA_FEN, fen)
                                    })
                                } else {
                                    Log.w(TAG, "It's the user's turn, but overlay permission is missing; Stockfish result cannot be shown.")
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
        private const val ANALYSIS_INTERVAL_MS = 900L
        private const val MAX_ANALYSIS_WIDTH = 420
        private const val REQUIRED_STABLE_FRAMES = 3
    }

    private object ActivityResultCode {
        const val RESULT_CANCELED = 0
        const val RESULT_OK = -1
    }
}
