package com.poco.chessai.overlay

import android.app.Service
import android.content.Intent
import android.graphics.Color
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
    private var body: LinearLayout? = null
    private var statusView: TextView? = null
    private var moveView: TextView? = null
    private var evalView: TextView? = null
    private var depthView: TextView? = null
    private var detailView: TextView? = null
    private var collapsed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { removePanel(); stopSelf(); return START_NOT_STICKY }
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        if (panel == null) showPanel()
        if (intent?.action == ACTION_STATUS) {
            statusView?.text = intent.getStringExtra(EXTRA_STATUS).orEmpty()
            detailView?.text = intent.getStringExtra(EXTRA_DETAIL).orEmpty()
        }
        if (intent?.action == ACTION_ANALYZE) {
            val fen = intent.getStringExtra(EXTRA_FEN).orEmpty()
            analyze(fen)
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
        val white = Color.rgb(238, 243, 250)
        val muted = Color.rgb(155, 172, 194)
        val cyan = Color.rgb(126, 194, 210)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.rgb(22, 31, 47), 18)
            setPadding(dp(12), dp(9), dp(12), dp(10)); elevation = dp(12).toFloat()
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = label("♞  POCO CHESS AI", 13f, cyan, true)
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val fold = label("—", 21f, white, true).apply {
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { collapsed = !collapsed; body?.visibility = if (collapsed) View.GONE else View.VISIBLE; text = if (collapsed) "+" else "—" }
        }
        header.addView(fold)
        val close = label("×", 21f, white, true).apply { setOnClickListener { stopSelf() } }
        header.addView(close)
        root.addView(header)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(7), 0, 0) }
        statusView = label("АВТОАНАЛИЗ • ОЖИДАНИЕ ПОЗИЦИИ", 10f, cyan, true)
        moveView = label("—  →  —", 22f, white, true)
        evalView = label("Оценка: —", 12f, white)
        depthView = label("Глубина: —", 12f, white)
        detailView = label("Ожидаю устойчивую распознанную позицию и очередь твоего хода.", 10f, muted)
        body?.apply {
            addView(statusView); addView(label("ЛУЧШИЙ ХОД", 10f, muted)); addView(moveView)
            addView(evalView); addView(depthView); addView(detailView)
        }
        root.addView(body)
        val lp = WindowManager.LayoutParams(dp(240), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END; x = dp(12); y = dp(110) }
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

    private fun analyze(fen: String) {
        statusView?.text = "STOCKFISH • ПОЗИЦИЯ С ЭКРАНА"
        moveView?.text = "…"
        detailView?.text = "Вычисление позиции"
        Thread {
            try {
                val result = StockfishEngine(java.io.File(applicationInfo.nativeLibraryDir, "libstockfish.so")).analyze(fen)
                runOnMain {
                    statusView?.text = "STOCKFISH • ГОТОВО"
                    moveView?.text = result.bestMove
                    evalView?.text = "Оценка: ${result.evaluation}"
                    depthView?.text = "Глубина: ${result.depth} ply"
                    detailView?.text = "Автоматически распознанная позиция; ход твоей стороны"
                }
            } catch (error: Exception) {
                runOnMain {
                    statusView?.text = "АНАЛИЗ НЕ УДАЛСЯ"
                    moveView?.text = "—"
                    detailView?.text = error.message ?: "Неизвестная ошибка"
                }
            }
        }.start()
    }

    private fun runOnMain(action: () -> Unit) {
        android.os.Handler(mainLooper).post(action)
    }

    private fun removePanel() {
        panel?.let { view -> runCatching { windowManager?.removeView(view) } }
        panel = null; body = null; statusView = null; moveView = null; evalView = null; depthView = null; detailView = null
    }
    override fun onDestroy() { removePanel(); super.onDestroy() }

    companion object {
        const val ACTION_STOP = "com.poco.chessai.overlay.STOP"
        const val ACTION_ANALYZE = "com.poco.chessai.overlay.ANALYZE"
        const val ACTION_STATUS = "com.poco.chessai.overlay.STATUS"
        const val EXTRA_STATUS = "status"
        const val EXTRA_DETAIL = "detail"
        const val EXTRA_FEN = "fen"
    }
}
