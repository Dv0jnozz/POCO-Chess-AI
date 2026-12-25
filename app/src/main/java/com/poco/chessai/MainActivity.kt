package com.poco.chessai

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.poco.chessai.capture.ScreenCaptureService
import com.poco.chessai.overlay.OverlayService

class MainActivity : Activity() {
    private lateinit var status: TextView
    private var showOverlayAfterPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            text = "Сначала включи плавающую панель. Затем можно отдельно запустить трансляцию экрана."
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(24, 24, 24, 24)
        }
        val overlayButton = Button(this).apply {
            text = "Показать панель поверх экрана"
            setOnClickListener { enableOverlay() }
        }
        val hideOverlayButton = Button(this).apply {
            text = "Скрыть панель"
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java).apply {
                    action = OverlayService.ACTION_STOP
                })
                status.text = "Плавающая панель скрыта."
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
                status.text = "Трансляция экрана остановлена."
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
            setPadding(24, 24, 24, 24)
            addView(title)
            addView(status)
            addView(overlayButton)
            addView(hideOverlayButton)
            addView(startCaptureButton)
            addView(stopCaptureButton)
        })
    }

    private fun enableOverlay() {
        if (Settings.canDrawOverlays(this)) {
            startService(Intent(this, OverlayService::class.java))
            status.text = "Панель включена. Перетащи её за верхнюю строку; сверни кнопкой —."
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
            status.text = "Панель включена. Она появится поверх других приложений."
        }
    }

    @Deprecated("Uses the platform activity result callback for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CAPTURE) return
        if (resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
            }
            startForegroundService(serviceIntent)
            status.text = "Трансляция активна. Анализ доски пока не подключён."
        } else {
            status.text = "Разрешение на трансляцию не выдано."
        }
    }

    companion object {
        private const val REQUEST_CAPTURE = 1001
    }
}
