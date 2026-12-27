package com.poco.chessai.overlay

import android.app.Service
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.provider.Settings
import com.poco.chessai.engine.StockfishEngine

class OverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var panel: View? = null
    private var arrowView: MoveArrowView? = null
    private var boardLeft = 0
    private var boardTop = 0
    private var boardSize = 0
    private var boardFlipped = false
    private var body: LinearLayout? = null
    private var moveView: TextView? = null
    private var whiteButton: TextView? = null
    private var blackButton: TextView? = null
    private var collapsed = false
    private val clickTone by lazy { ToneGenerator(AudioManager.STREAM_SYSTEM, 40) }
    private val analysisLock = Any()
    private val stockfish by lazy { StockfishEngine(java.io.File(applicationInfo.nativeLibraryDir, "libstockfish.so")) }
    @Volatile private var analysisThread: Thread? = null
    @Volatile private var analysisGeneration = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { removePanel(); stopSelf(); return START_NOT_STICKY }
        val preferences = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        if (intent?.action == ACTION_OPEN) {
            preferences.edit().putBoolean(KEY_PANEL_DISMISSED, false).apply()
        } else if (preferences.getBoolean(KEY_PANEL_DISMISSED, false)) {
            if (intent?.action == ACTION_CLEAR_ARROW) arrowView?.visibility = View.GONE
            return START_STICKY
        }
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        if (panel == null) showPanel()
        if (intent?.action == ACTION_STATUS) {
            val status = intent.getStringExtra(EXTRA_STATUS).orEmpty()
            val detail = intent.getStringExtra(EXTRA_DETAIL).orEmpty()
            moveView?.textSize = if (status.contains("ОШИБКА")) 13f else 19f
            moveView?.text = when {
                status.contains("ОШИБКА") -> "Сбой: ${detail.take(120)}"
                status.contains("ПОИСК") && detail.contains("Доска не найдена") -> "Нет доски • ${detail.substringAfter("кадр ").take(12)}"
                status.contains("ПОИСК") -> "Ищу доску…"
                status.contains("РАСПОЗНАВАНИЕ") -> detail.take(110)
                detail.contains("ожидаю ход своей стороны", ignoreCase = true) -> "Жду свой ход"
                detail.contains("очередь b", ignoreCase = true) -> "Жду ход чёрных"
                detail.contains("очередь w", ignoreCase = true) -> "Жду ход белых"
                detail.contains("Stockfish", ignoreCase = true) -> "Анализирую…"
                else -> "Синхронизирую позицию…"
            }
        }
        if (intent?.action == ACTION_CLEAR_ARROW) {
            // Clearing a stale arrow must never cancel an active Stockfish search.
            arrowView?.visibility = View.GONE
        }
        if (intent?.action == ACTION_ANALYZE) {
            val fen = intent.getStringExtra(EXTRA_FEN).orEmpty()
            val positionBaseFen = intent.getStringExtra(EXTRA_POSITION_BASE_FEN).orEmpty().ifBlank { fen }
            val moveHistory = intent.getStringExtra(EXTRA_MOVE_HISTORY).orEmpty()
                .split(' ').filter { it.isNotBlank() }
            boardLeft = intent.getIntExtra(EXTRA_BOARD_LEFT, 0)
            boardTop = intent.getIntExtra(EXTRA_BOARD_TOP, 0)
            boardSize = intent.getIntExtra(EXTRA_BOARD_SIZE, 0)
            boardFlipped = intent.getBooleanExtra(EXTRA_BOARD_FLIPPED, false)
            analyze(fen, positionBaseFen, moveHistory)
        }
        return START_STICKY
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); setStroke(dp(1), Color.rgb(43, 119, 160))
    }
    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(2), dp(3), dp(2), dp(3))
        }

    private fun showPanel() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val ink = Color.rgb(39, 51, 66)
        val muted = Color.rgb(112, 128, 145)
        val cyan = Color.rgb(104, 165, 184)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(218, 246, 249, 252))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.argb(210, 255, 255, 255))
            }
            setPadding(dp(13), dp(9), dp(13), dp(11))
            elevation = dp(18).toFloat()
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = label("♞  CHESS AI", 11f, cyan, true)
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val fold = label("−", 18f, ink, true).apply {
            setPadding(dp(6), 0, dp(6), 0)
            setOnClickListener { collapsed = !collapsed; body?.visibility = if (collapsed) View.GONE else View.VISIBLE; text = if (collapsed) "+" else "−" }
        }
        header.addView(fold)
        header.addView(label("×", 18f, ink, true).apply { setOnClickListener { dismissPanel() } })
        root.addView(header)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(3), 0, 0) }
        body?.addView(label("МОЯ СТОРОНА", 9f, muted, true))
        val sideRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val whiteChoice = sideChoice("♔ Белые", 'w')
        val blackChoice = sideChoice("♚ Чёрные", 'b')
        whiteButton = whiteChoice
        blackButton = blackChoice
        sideRow.addView(whiteChoice, LinearLayout.LayoutParams(0, dp(30), 1f).apply { rightMargin = dp(3) })
        sideRow.addView(blackChoice, LinearLayout.LayoutParams(0, dp(30), 1f).apply { leftMargin = dp(3) })
        body?.addView(sideRow)
        body?.addView(label("ЛУЧШИЙ ХОД", 9f, muted, true).apply { setPadding(0, dp(5), 0, 0) })
        moveView = label("—  →  —", 21f, ink, true).apply { setPadding(0, 0, 0, 0) }
        body?.addView(moveView)
        root.addView(body)
        refreshSideButtons()
        val lp = WindowManager.LayoutParams(dp(224), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(8); y = dp(90)
            }
        var startX = 0; var startY = 0; var touchX = 0f; var touchY = 0f
        title.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { startX = lp.x; startY = lp.y; touchX = event.rawX; touchY = event.rawY; true }
                MotionEvent.ACTION_MOVE -> { lp.x = (startX - (event.rawX - touchX)).toInt(); lp.y = (startY + (event.rawY - touchY)).toInt(); windowManager?.updateViewLayout(root, lp); true }
                else -> false
            }
        }
        panel = root
        windowManager?.addView(root, lp)
    }

    private fun sideChoice(value: String, color: Char) = TextView(this).apply {
        text = value; textSize = 10f; gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setOnClickListener {
            clickTone.startTone(ToneGenerator.TONE_PROP_BEEP2, 55)
            animate().scaleX(0.94f).scaleY(0.94f).setDuration(55).withEndAction { animate().scaleX(1f).scaleY(1f).setDuration(100).start() }.start()
            getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit().putString(KEY_PLAYER_COLOR, color.toString()).apply()
            refreshSideButtons()
        }
    }

    private fun inkColor(selected: Boolean) = if (selected) Color.rgb(35, 67, 82) else Color.rgb(67, 82, 98)

    private fun refreshSideButtons() {
        val selected = getSharedPreferences(PREFERENCES, MODE_PRIVATE).getString(KEY_PLAYER_COLOR, "w")
        val active = Color.rgb(183, 224, 232)
        val inactive = Color.rgb(229, 236, 242)
        whiteButton?.apply {
            background = GradientDrawable().apply {
                setColor(if (selected == "w") active else inactive)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.argb(190, 255, 255, 255))
            }
            setTextColor(inkColor(selected == "w"))
        }
        blackButton?.apply {
            background = GradientDrawable().apply {
                setColor(if (selected == "b") active else inactive)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.argb(190, 255, 255, 255))
            }
            setTextColor(inkColor(selected == "b"))
        }
    }

    private fun analyze(fen: String, positionBaseFen: String, moveHistory: List<String>) {
        val generation = synchronized(analysisLock) {
            analysisGeneration++
            analysisThread?.interrupt()
            analysisGeneration
        }
        moveView?.text = "…"
        val worker = Thread({
            try {
                val result = try {
                    stockfish.analyze(
                        fen,
                        positionBaseFen = positionBaseFen,
                        moves = moveHistory
                    )
                } catch (firstFailure: Exception) {
                    // Startup/native UCI failures can be transient. StockfishEngine
                    // resets its process after protocol errors, so retry this exact
                    // position once; never retry a cancelled obsolete analysis.
                    val failureMessage = firstFailure.message.orEmpty()
                    if (firstFailure is InterruptedException ||
                        Thread.currentThread().isInterrupted ||
                        failureMessage.contains("тайм-аут", ignoreCase = true) ||
                        failureMessage.contains("не ответил", ignoreCase = true)
                    ) {
                        // A timeout is already the bounded failure path. Repeating
                        // the same wait only leaves the user staring at an empty panel.
                        throw firstFailure
                    }
                    android.util.Log.w("ChessAIOverlay", "Retrying analysis once after transient failure", firstFailure)
                    stockfish.analyze(
                        fen,
                        positionBaseFen = positionBaseFen,
                        moves = moveHistory
                    )
                }
                runOnMain {
                    if (generation == analysisGeneration) {
                        moveView?.text = formatMove(result.bestMove)
                        showMoveArrow(result.bestMove)
                    }
                }
            } catch (error: Exception) {
                if (error !is InterruptedException) {
                    android.util.Log.e("ChessAIOverlay", "Stockfish analysis failed", error)
                    runOnMain {
                        if (generation == analysisGeneration) moveView?.text = "Ошибка анализа"
                    }
                }
            } finally {
                synchronized(analysisLock) {
                    if (generation == analysisGeneration) analysisThread = null
                }
            }
        }, "StockfishAnalysis")
        synchronized(analysisLock) { analysisThread = worker }
        worker.start()
    }

    private fun showMoveArrow(move: String) {
        if (getSharedPreferences(PREFERENCES, MODE_PRIVATE).getBoolean(KEY_PANEL_DISMISSED, false)) return
        if (move == "0000" || move.length < 4 || boardSize <= 0) return
        val wm = windowManager ?: return
        val view = arrowView ?: MoveArrowView().also { created ->
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START }
            runCatching { wm.addView(created, params) }
                .onSuccess { arrowView = created }
                .onFailure { android.util.Log.e("ChessAIOverlay", "Cannot show move arrow", it) }
        }
        view.update(boardLeft, boardTop, boardSize, boardFlipped, move)
    }

    private inner class MoveArrowView : View(this@OverlayService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(255, 183, 44)
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private var left = 0
        private var top = 0
        private var size = 0
        private var flipped = false
        private var move = ""

        fun update(boardLeft: Int, boardTop: Int, boardSize: Int, boardFlipped: Boolean, bestMove: String) {
            left = boardLeft; top = boardTop; size = boardSize
            flipped = boardFlipped; move = bestMove
            visibility = View.VISIBLE
            alpha = 0f
            animate().alpha(1f).setDuration(220).start()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (size <= 0 || move.length < 4) return
            // Overlay windows can have a non-zero screen origin on devices with
            // display cutouts/status bars. Convert screenshot coordinates to this View.
            val screenOrigin = IntArray(2)
            getLocationOnScreen(screenOrigin)
            fun point(square: String): Pair<Float, Float> {
                var file = square[0] - 'a'
                var rank = 8 - (square[1] - '0')
                if (flipped) { file = 7 - file; rank = 7 - rank }
                val cell = size / 8f
                return Pair(left - screenOrigin[0] + (file + 0.5f) * cell, top - screenOrigin[1] + (rank + 0.5f) * cell)
            }
            val (x1, y1) = point(move.substring(0, 2))
            val (x2, y2) = point(move.substring(2, 4))
            val cell = size / 8f
            val knight = (kotlin.math.abs(move[0] - move[2]) == 1 && kotlin.math.abs(move[1] - move[3]) == 2) ||
                (kotlin.math.abs(move[0] - move[2]) == 2 && kotlin.math.abs(move[1] - move[3]) == 1)
            val head = (cell * 0.43f).coerceAtLeast(19f)
            val shaft = (cell * 0.19f).coerceAtLeast(9f)
            val elbowX = if (kotlin.math.abs(x2 - x1) > kotlin.math.abs(y2 - y1)) x2 else x1
            val elbowY = if (elbowX == x1) y2 else y1
            val dx = x2 - if (knight) elbowX else x1
            val dy = y2 - if (knight) elbowY else y1
            val length = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
            val ux = dx / length
            val uy = dy / length
            val route = Path().apply {
                moveTo(x1, y1)
                if (knight) lineTo(elbowX, elbowY)
                lineTo(x2, y2)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = shaft
            paint.alpha = 85
            canvas.drawPath(route, paint)
            paint.strokeWidth = shaft * 0.72f
            paint.alpha = 220
            canvas.drawPath(route, paint)
            val tip = Path().apply {
                moveTo(x2, y2)
                lineTo(x2 - ux * head - uy * head * 0.62f, y2 - uy * head + ux * head * 0.62f)
                lineTo(x2 - ux * head + uy * head * 0.62f, y2 - uy * head - ux * head * 0.62f)
                close()
            }
            paint.style = Paint.Style.FILL
            paint.alpha = 225
            canvas.drawPath(tip, paint)
        }
    }

    private fun formatMove(move: String): String {
        if (move == "0000") return "Нет легальных ходов"
        if (move.length < 4) return move
        val from = move.substring(0, 2)
        val to = move.substring(2, 4)
        val special = when (move) {
            "e1g1", "e8g8" -> " · O-O"
            "e1c1", "e8c8" -> " · O-O-O"
            else -> ""
        }
        val promotion = if (move.length > 4) {
            " = " + when (move.last().lowercaseChar()) {
                'q' -> "Ферзь"
                'r' -> "Ладья"
                'b' -> "Слон"
                'n' -> "Конь"
                else -> move.last().toString()
            }
        } else ""
        return "$from  →  $to$special$promotion"
    }

    private fun runOnMain(action: () -> Unit) {
        android.os.Handler(mainLooper).post(action)
    }

    private fun dismissPanel() {
        getSharedPreferences(PREFERENCES, MODE_PRIVATE)
            .edit().putBoolean(KEY_PANEL_DISMISSED, true).apply()
        removePanel()
    }

    private fun removePanel() {
        panel?.let { view -> runCatching { windowManager?.removeView(view) } }
        panel = null; body = null; moveView = null; whiteButton = null; blackButton = null
        arrowView?.let { view -> runCatching { windowManager?.removeView(view) } }
        arrowView = null
    }
    override fun onDestroy() {
        synchronized(analysisLock) { analysisGeneration++; analysisThread?.interrupt(); analysisThread = null }
        removePanel()
        clickTone.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.poco.chessai.overlay.STOP"
        const val ACTION_OPEN = "com.poco.chessai.overlay.OPEN"
        const val ACTION_ANALYZE = "com.poco.chessai.overlay.ANALYZE"
        const val ACTION_STATUS = "com.poco.chessai.overlay.STATUS"
        const val ACTION_CLEAR_ARROW = "com.poco.chessai.overlay.CLEAR_ARROW"
        const val EXTRA_STATUS = "status"
        const val EXTRA_DETAIL = "detail"
        const val EXTRA_FEN = "fen"
        const val EXTRA_POSITION_BASE_FEN = "position_base_fen"
        const val EXTRA_MOVE_HISTORY = "move_history"
        const val EXTRA_BOARD_LEFT = "board_left"
        const val EXTRA_BOARD_TOP = "board_top"
        const val EXTRA_BOARD_SIZE = "board_size"
        const val EXTRA_BOARD_FLIPPED = "board_flipped"
        private const val PREFERENCES = "poco_chess_settings"
        private const val KEY_PLAYER_COLOR = "player_color"
        private const val KEY_PANEL_DISMISSED = "overlay_panel_dismissed"
    }
}
