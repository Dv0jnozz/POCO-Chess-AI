package com.poco.chessai

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.poco.chessai.capture.ScreenCaptureService
import com.poco.chessai.overlay.OverlayService

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var fenInput: EditText
    private var showOverlayAfterPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            text = "Включи панель поверх приложений. Для проверки движка можно передать позицию в формате FEN."
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(16, 20, 16, 20)
        }
        fenInput = EditText(this).apply {
            setSingleLine(false)
            minLines = 2
            textSize = 12f
            setText("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")
            hint = "FEN позиции"
        }
        val overlayButton = Button(this).apply {
            text = "Показать плавающую панель"
            setOnClickListener { enableOverlay() }
        }
        val analyzeButton = Button(this).apply {
            text = "Анализировать FEN"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    enableOverlay()
                    status.text = "Сначала разреши отображение поверх других приложений."
                } else {
                    startService(Intent(this@MainActivity, OverlayService::class.java).apply {
                        action = OverlayService.ACTION_ANALYZE
                        putExtra(OverlayService.EXTRA_FEN, fenInput.text.toString().trim())
                    })
                    status.text = "Позиция отправлена Stockfish."
                }
            }
        }
        val hideOverlayButton = Button(this).apply {
            text = "Скрыть панель"
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java).apply { action = OverlayService.ACTION_STOP })
                status.text = "Панель скрыта."
            }
        }
        val startCaptureButton = Button(this).apply {
            text = "Запустить трансляцию экрана"
            setOnClickListener {
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                @Suppress("DEPRECATION")
                startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE)
            }
        }
        val stopCaptureButton = Button(this).apply {
            text = "Остановить трансляцию"
            setOnClickListener {
                stopService(Intent(this@MainActivity, ScreenCaptureService::class.java))
                status.text = "Трансляция остановлена."
            }
        }
        val title = TextView(this).apply {
            text = "♞  POCO CHESS AI"
            textSize = 25f
            gravity = Gravity.CENTER
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(20, 20, 20, 20)
            addView(title)
            addView(status)
            addView(overlayButton)
            addView(TextView(this@MainActivity).apply { text = "Тест движка: вставь FEN позиции" })
            addView(fenInput)
            addView(analyzeButton)
            addView(hideOverlayButton)
            addView(startCaptureButton)
            addView(stopCaptureButton)
        })
    }

    private fun enableOverlay() {
        if (Settings.canDrawOverlays(this)) {
            startService(Intent(this, OverlayService::class.java))
            status.text = "Панель включена. Её можно перетаскивать за заголовок."
        } else {
            showOverlayAfterPermission = true
            status.text = "Разреши «Отображение поверх других приложений», затем вернись сюда."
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
            status.text = "Трансляция активна. Автоматическое распознавание позиции пока в разработке."
        } else status.text = "Разрешение на трансляцию не выдано."
    }

    companion object { private const val REQUEST_CAPTURE = 1001 }
}
