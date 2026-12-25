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
import android.net.Uri

/** A movable, collapsible on-screen status panel. Analysis values remain placeholders until vision/UCI are connected. */
class OverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var panel: View? = null
    private var body: LinearLayout? = null
    private var collapsed = false
    private var params: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            removePanel()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (panel == null) showPanel()
        return START_STICKY
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Float, stroke: Int = Color.TRANSPARENT) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius.toInt()).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(2), dp(3), dp(2), dp(3))
        }

    private fun showPanel() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val white = Color.rgb(238, 243, 250)
        val muted = Color.rgb(155, 172, 194)
        val cyan = Color.rgb(52, 205, 255)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.rgb(13, 22, 38), 16f, Color.rgb(43, 119, 160))
            setPadding(dp(12), dp(9), dp(12), dp(10))
            elevation = dp(12).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(label("♞  CHESS AI", 14f, cyan, true), LinearLayout.LayoutParams(0, -2, 1f))
        val fold = label("—", 22f, white, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(8), 0)
            setOnClickListener {
                collapsed = !collapsed
                body?.visibility = if (collapsed) View.GONE else View.VISIBLE
                text = if (collapsed) "+" else "—"
            }
        }
        header.addView(fold)
        val close = label("×", 22f, white, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(2), 0)
            setOnClickListener { stopSelf() }
        }
        header.addView(close)
        root.addView(header)

        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(7), 0, 0)
        }
        body?.apply {
            addView(label("СТАТУС  •  ОЖИДАНИЕ ДОСКИ", 10f, cyan, true))
            addView(label("Лучший ход", 11f, muted))
            addView(label("—  →  —", 23f, white, true))
            addView(label("Оценка       —", 12f, white))
            addView(label("Глубина       — ply", 12f, white))
            addView(label("Распознавание ещё не подключено", 10f, muted))
        }
        root.addView(body)
        val lp = WindowManager.LayoutParams(
            dp(236), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(110)
        }
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        header.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    touchX = event.rawX; touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (startX - (event.rawX - touchX)).toInt()
                    lp.y = (startY + (event.rawY - touchY)).toInt()
                    windowManager?.updateViewLayout(root, lp)
                    true
                }
                else -> false
            }
        }
        params = lp
        panel = root
        windowManager?.addView(root, lp)
    }

    private fun removePanel() {
        panel?.let { view -> runCatching { windowManager?.removeView(view) } }
        panel = null
        body = null
    }

    override fun onDestroy() {
        removePanel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.poco.chessai.overlay.STOP"
    }
}
