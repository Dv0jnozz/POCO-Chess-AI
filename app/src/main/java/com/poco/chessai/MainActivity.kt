package com.poco.chessai

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.poco.chessai.capture.ScreenCaptureService
import com.poco.chessai.overlay.OverlayService

class MainActivity : Activity() {
    private lateinit var status: TextView
    private var showOverlayAfterPermission = false
    private lateinit var whiteSideButton: Button
    private lateinit var blackSideButton: Button

    private val bg = Color.rgb(12, 18, 30)
    private val card = Color.rgb(24, 34, 51)
    private val accent = Color.rgb(111, 190, 210)
    private val textMain = Color.rgb(239, 244, 250)
    private val textMuted = Color.rgb(165, 180, 198)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0

        status = TextView(this).apply {
            text = "Готово к работе. Включи плавающую панель или запусти захват экрана."
            textSize = 14f
            setTextColor(textMain)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(card, 16)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(28))
        }
        content.addView(TextView(this).apply {
            text = "♞  POCO CHESS AI"
            textSize = 27f
            setTextColor(textMain)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }, params(bottom = 4))
        content.addView(TextView(this).apply {
            text = "Шахматный помощник"
            textSize = 14f
            setTextColor(accent)
        }, params(bottom = 18))
        content.addView(sectionTitle("СОСТОЯНИЕ"), params(bottom = 8))
        content.addView(status, params(bottom = 18))

        val sideCard = cardLayout()
        sideCard.addView(sectionTitle("МОЯ СТОРОНА"), params(bottom = 8))
        sideCard.addView(bodyText("Выбери цвет своих фигур. Приложение будет ждать очередь именно этой стороны."), params(bottom = 10))
        val sideRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        whiteSideButton = secondaryButton("♔  Белые") { savePlayerColor('w') }
        blackSideButton = secondaryButton("♚  Чёрные") { savePlayerColor('b') }
        sideRow.addView(whiteSideButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(6) })
        sideRow.addView(blackSideButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(6) })
        sideCard.addView(sideRow)
        content.addView(sideCard, params(bottom = 14))
        refreshPlayerColorButtons()

        val captureCard = cardLayout()
        captureCard.addView(sectionTitle("ТРАНСЛЯЦИЯ ЭКРАНА"), params(bottom = 5))
        captureCard.addView(bodyText("Захват экрана распознаёт доску и фигуры на устройстве. После подтверждения устойчивой позиции приложение отслеживает ход и запускает Stockfish для твоей стороны."), params(bottom = 12))
        captureCard.addView(actionButton("Начать захват экрана") {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE)
        }, params(bottom = 8))
        captureCard.addView(secondaryButton("Остановить захват") {
            stopService(Intent(this, ScreenCaptureService::class.java))
            status.text = "Захват экрана остановлен."
        })
        content.addView(captureCard, params(bottom = 14))

        val overlayCard = cardLayout()
        overlayCard.addView(sectionTitle("ПЛАВАЮЩАЯ ПАНЕЛЬ"), params(bottom = 12))
        overlayCard.addView(actionButton("Показать панель") { enableOverlay() }, params(bottom = 8))
        overlayCard.addView(secondaryButton("Скрыть панель") {
            stopService(Intent(this, OverlayService::class.java).apply { action = OverlayService.ACTION_STOP })
            status.text = "Плавающая панель скрыта."
        })
        content.addView(overlayCard, params(bottom = 14))

        val autoCard = cardLayout()
        autoCard.addView(sectionTitle("АВТОМАТИЧЕСКИЙ АНАЛИЗ"), params(bottom = 8))
        autoCard.addView(bodyText("FEN вручную вводить не нужно. Запусти захват экрана и оставь шахматную доску видимой. Приложение должно само определить фигуры и передать подтверждённую позицию Stockfish."), params(bottom = 4))
        content.addView(autoCard)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            addView(content)
        }
        setContentView(scroll)
    }

    private fun savePlayerColor(color: Char) {
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit().putString(KEY_PLAYER_COLOR, color.toString()).apply()
        refreshPlayerColorButtons()
        status.text = if (color == 'w') "Выбрана игра белыми." else "Выбрана игра чёрными."
    }

    private fun refreshPlayerColorButtons() {
        val selected = getSharedPreferences(PREFERENCES, MODE_PRIVATE).getString(KEY_PLAYER_COLOR, "w")
        val selectedBackground = rounded(accent, 13)
        val normalBackground = rounded(Color.rgb(43, 57, 77), 13)
        whiteSideButton.background = if (selected == "w") selectedBackground else normalBackground
        blackSideButton.background = if (selected == "b") selectedBackground else normalBackground
        whiteSideButton.setTextColor(if (selected == "w") Color.rgb(8, 24, 35) else textMain)
        blackSideButton.setTextColor(if (selected == "b") Color.rgb(8, 24, 35) else textMain)
    }

    private fun enableOverlay() {
        if (Settings.canDrawOverlays(this)) {
            startService(Intent(this, OverlayService::class.java))
            status.text = "Панель включена. Перетаскивай её за заголовок."
        } else {
            showOverlayAfterPermission = true
            status.text = "Разреши отображение поверх других приложений и вернись сюда."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
    }

    override fun onResume() {
        super.onResume()
        if (showOverlayAfterPermission && Settings.canDrawOverlays(this)) {
            showOverlayAfterPermission = false
            startService(Intent(this, OverlayService::class.java))
            status.text = "Панель включена."
        }
    }

    @Deprecated("Uses the platform activity result callback for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CAPTURE) return
        if (resultCode == RESULT_OK && data != null) {
            startForegroundService(Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
            })
            status.text = "Захват и распознавание запущены. Включи плавающую панель, чтобы видеть подсказку Stockfish."
        } else status.text = "Разрешение на захват экрана не выдано."
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun params(bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(bottom) }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun cardLayout() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = rounded(card, 18)
    }
    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value; textSize = 11f; letterSpacing = 0.08f
        setTextColor(accent); typeface = Typeface.DEFAULT_BOLD
    }
    private fun bodyText(value: String) = TextView(this).apply {
        text = value; textSize = 13f; setTextColor(textMuted); setLineSpacing(dp(2).toFloat(), 1f)
    }
    private fun actionButton(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 14f; isAllCaps = false; setTextColor(Color.rgb(8, 24, 35))
        background = rounded(accent, 13); setOnClickListener { action() }
    }
    private fun secondaryButton(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 14f; isAllCaps = false; setTextColor(textMain)
        background = rounded(Color.rgb(43, 57, 77), 13); setOnClickListener { action() }
    }

    companion object {
        private const val REQUEST_CAPTURE = 1001
        const val PREFERENCES = "poco_chess_settings"
        const val KEY_PLAYER_COLOR = "player_color"
    }
}
