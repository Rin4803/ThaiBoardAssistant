package com.thaiboard.assistant.ui

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.thaiboard.assistant.databinding.ActivitySettingsBinding
import com.thaiboard.assistant.model.AssistantSettings
import com.thaiboard.assistant.storage.ProfileRepository

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var profileRepo: ProfileRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        profileRepo = ProfileRepository(this)

        val current = profileRepo.loadSettings()

        val sideOptions = listOf(
            "BOTH" to "วิเคราะห์ทั้งสองฝั่ง",
            "WHITE" to "แนะนำเฉพาะตาขาว (ด้านล่าง)",
            "BLACK" to "แนะนำเฉพาะตาดำ (ด้านบน)"
        )
        binding.spinnerMySide.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            sideOptions.map { it.second }
        )
        binding.spinnerMySide.setSelection(
            sideOptions.indexOfFirst { it.first == current.mySideFilter }.coerceAtLeast(0)
        )

        binding.edtThinkTime.setText(current.thinkTimeMs.toString())
        binding.edtMaxDepth.setText(current.maxDepth.toString())
        binding.edtTopMoves.setText(current.topMovesCount.toString())
        binding.switchEvalBar.isChecked = current.showEvalBar
        binding.switchAutoTurn.isChecked = current.autoDetectTurn
        binding.switchMajorityRule.isChecked = current.thaiCheckersMajorityRule
        binding.switchImmediateRemoval.isChecked = current.thaiCheckersImmediateRemoval

        binding.btnSaveSettings.setOnClickListener {
            val thinkTime = binding.edtThinkTime.text.toString().toIntOrNull()?.coerceIn(150, 5000) ?: 600
            val maxDepth = binding.edtMaxDepth.text.toString().toIntOrNull()?.coerceIn(1, 18) ?: 12
            val topMoves = binding.edtTopMoves.text.toString().toIntOrNull()?.coerceIn(1, 3) ?: 2
            val sideFilter = sideOptions[binding.spinnerMySide.selectedItemPosition].first

            val saved = AssistantSettings(
                thinkTimeMs = thinkTime,
                maxDepth = maxDepth,
                topMovesCount = topMoves,
                showEvalBar = binding.switchEvalBar.isChecked,
                autoDetectTurn = binding.switchAutoTurn.isChecked,
                scanIntervalMs = current.scanIntervalMs,
                thaiCheckersMajorityRule = binding.switchMajorityRule.isChecked,
                thaiCheckersImmediateRemoval = binding.switchImmediateRemoval.isChecked,
                mySideFilter = sideFilter
            )
            profileRepo.saveSettings(saved)
            Toast.makeText(this, "บันทึกการตั้งค่าแล้ว", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
