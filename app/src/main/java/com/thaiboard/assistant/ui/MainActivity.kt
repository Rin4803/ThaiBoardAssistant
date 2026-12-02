package com.thaiboard.assistant.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 40, 28, 28)
            setBackgroundColor(Color.rgb(25, 21, 55))
        }
        root.addView(TextView(this).apply {
            text = "ThaiBoard Assistant"
            textSize = 27f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = "วิเคราะห์หลังเกมและฝึกเล่นโดยไม่รบกวนการแข่งขันออนไลน์"
            textSize = 14f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 28)
        }, LinearLayout.LayoutParams(-1, -2))
        addMenu(root, "Screenshot Analysis", "อ่านตำแหน่งหมากจากภาพที่นำเข้า", ScreenshotTestActivity::class.java)
        addMenu(root, "Post-game Review", "ตรวจเกมที่จบแล้ว (อยู่ระหว่างพัฒนา)", null, enabled = false)
        addMenu(root, "Practice", "ฝึกเล่นกับ Engine ภายในแอป", PracticeActivity::class.java)
        addMenu(root, "Settings", "ตั้งค่าความยากและกติกา", SettingsActivity::class.java)
        setContentView(root)
    }

    private fun addMenu(root: LinearLayout, title: String, subtitle: String, target: Class<*>?, enabled: Boolean = true) {
        val button = Button(this).apply {
            text = "$title\n$subtitle"
            isAllCaps = false
            textSize = 16f
            isEnabled = enabled
            setOnClickListener { target?.let { startActivity(Intent(this@MainActivity, it)) } }
        }
        root.addView(button, LinearLayout.LayoutParams(-1, 76).apply { bottomMargin = 12 })
    }
}
