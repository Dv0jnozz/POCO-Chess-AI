package com.poco.chessai

import android.app.Activity
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.media.AudioManager
import android.media.ToneGenerator
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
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
    private var toneGenerator: ToneGenerator? = null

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

        toneGenerator = ToneGenerator(AudioManager.STREAM_SYSTEM, 45)
        status = TextView(this).apply {
            text = "Готово к работе. Включи плавающую панель или запусти захват экрана."
            textSize = 14f
            setTextColor(textMain)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(card, 16)
        }
        val content = LinearLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(28))
        }
        content.addView(TextView(this).apply {
            text = "♞  CHESS AI"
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

        val captureCard = cardLayout()
        captureCard.addView(sectionTitle("ТРАНСЛЯЦИЯ ЭКРАНА"), params(bottom = 5))
        captureCard.addView(bodyText("Захват экрана распознаёт доску и фигуры на устройстве. После подтверждения устойчивой позиции приложение отслеживает ход и запускает Stockfish для твоей стороны."), params(bottom = 12))
        captureCard.addView(actionButton("Запустить помощник") {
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
            setBackgroundColor(Color.TRANSPARENT)
            isFillViewport = true
            addView(content)
        }
        val root = FrameLayout(this)
        root.addView(ChessBackdropView(), FrameLayout.LayoutParams(-1, -1))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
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
            startService(Intent(this, OverlayService::class.java))
            status.text = "Помощник запущен. Оставь доску полностью видимой; первую позицию он синхронизирует по следующему ходу."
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
    private fun playClick() { toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP2, 65) }
    private fun animatePress(view: View) {
        view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(65).withEndAction {
            view.animate().scaleX(1f).scaleY(1f).setDuration(110).setInterpolator(DecelerateInterpolator()).start()
        }.start()
    }
    private fun actionButton(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 14f; isAllCaps = false; setTextColor(Color.rgb(8, 24, 35))
        background = rounded(accent, 13); setOnClickListener { playClick(); animatePress(this); action() }
    }
    private fun secondaryButton(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 14f; isAllCaps = false; setTextColor(textMain)
        background = rounded(Color.rgb(43, 57, 77), 13); setOnClickListener { playClick(); animatePress(this); action() }
    }

    override fun onDestroy() {
        toneGenerator?.release()
        toneGenerator = null
        super.onDestroy()
    }

    private inner class ChessBackdropView : View(this@MainActivity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(115, 177, 198)
            textSize = dp(42).toFloat()
            alpha = 22
            typeface = Typeface.create("serif", Typeface.BOLD)
        }
        private val glyphs = listOf("♞", "♟", "♜", "♝", "♛", "♙", "♘", "♗")
        private var phase = 0f
        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 18000L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
        }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); animator.start() }
        override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            glyphs.forEachIndexed { index, glyph ->
                val x = ((index * 137f + phase * 90f) % (w + dp(70))) - dp(35)
                val y = ((index * 211f + phase * h * 0.55f) % (h + dp(80))) - dp(40)
                paint.alpha = 12 + (index % 4) * 4
                canvas.save()
                canvas.rotate((phase * 30f + index * 17f) % 360f, x, y)
                canvas.drawText(glyph, x, y, paint)
                canvas.restore()
            }
        }
    }

    companion object {
        private const val REQUEST_CAPTURE = 1001
        const val PREFERENCES = "poco_chess_settings"
        const val KEY_PLAYER_COLOR = "player_color"
    }
}
