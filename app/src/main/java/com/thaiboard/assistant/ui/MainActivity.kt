package com.thaiboard.assistant.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 28, 20, 28)
            setBackgroundColor(Color.rgb(25, 21, 55))
        }
        content.addView(TextView(this).apply {
            text = "ThaiBoard Assistant"
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))
        content.addView(TextView(this).apply {
            text = "ผู้ช่วยอ่านภาพกระดานและฝึกเล่น"
            textSize = 15f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 18)
        }, LinearLayout.LayoutParams(-1, -2))
        content.addView(TextView(this).apply {
            text = "สถานะพร้อม\nเลือกโหมดด้านล่างเพื่อเริ่มต้น"
            textSize = 14f
            setTextColor(Color.rgb(190, 255, 220))
            setPadding(16, 14, 16, 14)
            setBackgroundColor(Color.rgb(43, 38, 78))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 14 })
        addMenu(content, "อ่านกระดานจากภาพ", "เลือกภาพที่บันทึกไว้ • ตรวจกรอบ • ดู confidence", ScreenshotTestActivity::class.java)
        addMenu(content, "กระดานฝึกเล่น", "เล่นกับเอนจินภายในแอป", PracticeActivity::class.java)
        addMenu(content, "ตั้งค่า", "กติกา ระดับความยาก และเวลาคิด", SettingsActivity::class.java)
        content.addView(TextView(this).apply {
            text = "โหมดนี้ใช้สำหรับภาพหลังเกม กระดานฝึก และการศึกษาส่วนตัว ไม่แสดงคำแนะนำทับการแข่งขันออนไลน์สด"
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(4, 18, 4, 0)
        })
        setContentView(ScrollView(this).apply { addView(content) })
    }

    private fun addMenu(root: LinearLayout, title: String, subtitle: String, target: Class<*>) {
        val button = Button(this).apply {
            text = "$title\n$subtitle"
            isAllCaps = false
            textSize = 16f
            setOnClickListener { startActivity(Intent(this@MainActivity, target)) }
        }
        root.addView(button, LinearLayout.LayoutParams(-1, 72).apply { bottomMargin = 10 })
    }
}
