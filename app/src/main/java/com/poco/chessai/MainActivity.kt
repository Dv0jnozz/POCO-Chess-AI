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
import android.widget.ImageView
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.poco.chessai.capture.ScreenCaptureService
import com.poco.chessai.overlay.OverlayService

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var status: TextView
    private var showOverlayAfterPermission = false
    private var toneGenerator: ToneGenerator? = null

    private val bg = Color.rgb(8, 15, 27)
    private val card = Color.rgb(19, 31, 48)
    private val accent = Color.rgb(39, 210, 197)
    private val textMain = Color.rgb(239, 244, 250)
    private val textMuted = Color.rgb(155, 174, 193)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0
        toneGenerator = ToneGenerator(AudioManager.STREAM_SYSTEM, 40)

        root = FrameLayout(this)
        root.addView(ChessBackdropView(), FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        showWelcome()
    }

    private fun showWelcome() {
        if (root.childCount > 1) root.removeViews(1, root.childCount - 1)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(36))
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.chessai_avatar)
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent)
                setStroke(dp(3), accent)
            }
            clipToOutline = true
            elevation = dp(12).toFloat()
        }
        content.addView(icon, LinearLayout.LayoutParams(dp(116), dp(116)).apply { bottomMargin = dp(28) })
        content.addView(TextView(this).apply {
            text = "CHESS AI"
            textSize = 31f
            letterSpacing = 0.16f
            gravity = Gravity.CENTER
            setTextColor(textMain)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }, params(bottom = 8))
        content.addView(TextView(this).apply {
            text = "Умный анализ шахматных позиций"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(textMuted)
        }, params(bottom = 34))
        content.addView(actionButton("Включить CHESS AI") { showSetup() }, params(bottom = 14))
        content.addView(TextView(this).apply {
            text = "Режим для тренировок и разбора партий"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(126, 145, 164))
        })
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        content.alpha = 0f
        content.translationY = dp(14).toFloat()
        content.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun showSetup() {
        root.removeViews(1, root.childCount - 1)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(28))
        }
        content.addView(TextView(this).apply {
            text = "Настройка CHESS AI"
            textSize = 25f
            setTextColor(textMain)
            typeface = Typeface.DEFAULT_BOLD
        }, params(bottom = 6))
        content.addView(bodyText("Нужно выдать два разрешения. Это стандартные системные запросы Android."), params(bottom = 22))

        status = TextView(this).apply {
            text = "Шаг 1 из 2 · Разреши захват экрана"
            textSize = 13f
            setTextColor(textMain)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = rounded(Color.rgb(34, 49, 68), 14)
        }
        content.addView(status, params(bottom = 16))

        val captureCard = cardLayout()
        captureCard.addView(stepTitle("01", "Захват экрана"), params(bottom = 7))
        captureCard.addView(bodyText("Android покажет системное окно подтверждения. Захват нужен, чтобы распознать шахматную доску в тренировочной партии."), params(bottom = 12))
        captureCard.addView(actionButton("Разрешить захват экрана") {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE)
        })
        content.addView(captureCard, params(bottom = 14))

        val overlayCard = cardLayout()
        overlayCard.addView(stepTitle("02", "Плавающая панель"), params(bottom = 7))
        overlayCard.addView(bodyText("Разреши CHESS AI отображаться поверх других окон, чтобы видеть панель анализа."), params(bottom = 12))
        overlayCard.addView(actionButton("Разрешить плавающую панель") { enableOverlay() })
        content.addView(overlayCard, params(bottom = 14))

        content.addView(secondaryButton("Назад") { showWelcome() })
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        scroll.alpha = 0f
        scroll.translationY = dp(14).toFloat()
        scroll.animate().alpha(1f).translationY(0f).setDuration(280).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun enableOverlay() {
        if (Settings.canDrawOverlays(this)) {
            startService(Intent(this, OverlayService::class.java))
            status.text = "✓ Плавающая панель разрешена и включена."
        } else {
            showOverlayAfterPermission = true
            status.text = "Открой системные настройки и разреши показ поверх других приложений."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
    }

    override fun onResume() {
        super.onResume()
        if (showOverlayAfterPermission && Settings.canDrawOverlays(this)) {
            showOverlayAfterPermission = false
            startService(Intent(this, OverlayService::class.java))
            status.text = "✓ Плавающая панель разрешена и включена."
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
            status.text = "✓ Захват экрана включён. Шаг 2 из 2 · Разреши плавающую панель."
        } else status.text = "Разрешение на захват экрана не выдано."
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun params(bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(bottom) }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun cardLayout() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = rounded(card, 19)
        elevation = dp(3).toFloat()
    }
    private fun stepTitle(number: String, title: String) = TextView(this).apply {
        text = "$number   $title"; textSize = 16f
        setTextColor(textMain); typeface = Typeface.DEFAULT_BOLD
    }
    private fun bodyText(value: String) = TextView(this).apply {
        text = value; textSize = 13f; setTextColor(textMuted); setLineSpacing(dp(2).toFloat(), 1f)
    }
    private fun playClick() { toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP2, 60) }
    private fun animatePress(view: View) {
        view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(60).withEndAction {
            view.animate().scaleX(1f).scaleY(1f).setDuration(110).setInterpolator(DecelerateInterpolator()).start()
        }.start()
    }
    private fun actionButton(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 14f; isAllCaps = false; setTextColor(Color.rgb(8, 24, 35))
        background = rounded(accent, 14)
        setOnClickListener { playClick(); animatePress(this); action() }
    }
    private fun secondaryButton(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 14f; isAllCaps = false; setTextColor(textMain)
        background = rounded(Color.rgb(43, 57, 77), 14)
        setOnClickListener { playClick(); animatePress(this); action() }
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
    }
}
