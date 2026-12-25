package com.poco.chessai

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val title = TextView(this).apply {
            text = "POCO Chess AI"
            textSize = 26f
            gravity = Gravity.CENTER
        }
        val status = TextView(this).apply {
            text = "Project scaffold is ready.\n\nNext: screen capture → board recognition → Stockfish → move overlay."
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(32, 24, 32, 24)
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(24, 24, 24, 24)
            addView(title)
            addView(status)
        })
    }
}
