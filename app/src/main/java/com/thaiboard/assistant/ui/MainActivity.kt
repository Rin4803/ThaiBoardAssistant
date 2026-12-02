package com.thaiboard.assistant.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.thaiboard.assistant.databinding.ActivityMainBinding
import com.thaiboard.assistant.model.BoardProfile
import com.thaiboard.assistant.model.GameType
import com.thaiboard.assistant.model.Side
import com.thaiboard.assistant.service.BoardAccessibilityService
import com.thaiboard.assistant.service.OverlayService
import com.thaiboard.assistant.storage.ProfileRepository
import kotlinx.coroutines.launch
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var profileRepo: ProfileRepository
    private var profiles: MutableList<BoardProfile> = mutableListOf()

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, OverlayService::class.java).apply {
                putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(OverlayService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            Toast.makeText(this, "เริ่ม Overlay แล้ว เปิดแอปเกมได้เลย!", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "ยกเลิกสิทธิ์จับภาพหน้าจอ", Toast.LENGTH_SHORT).show()
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startAccessibilityOverlay()
        } else {
            Toast.makeText(this, "กรุณาอนุญาตการแจ้งเตือนเพื่อให้ Overlay ทำงานเบื้องหลังได้", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        profileRepo = ProfileRepository(this)

        setupClicks()
        observeStates()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionsAndProfiles()
    }

    private fun setupClicks() {
        binding.btnGrantOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        binding.btnGrantAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnToggleOverlay.setOnClickListener {
            if (OverlayService.isRunning.value) {
                stopService(Intent(this, OverlayService::class.java))
            } else {
                startOverlayFlow()
            }
        }

        binding.btnAddProfile.setOnClickListener {
            showAddProfileDialog()
        }

        binding.btnPractice.setOnClickListener {
            startActivity(Intent(this, PracticeActivity::class.java))
        }

        binding.btnScreenshotTest.setOnClickListener {
            startActivity(Intent(this, ScreenshotTestActivity::class.java))
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    private fun observeStates() {
        lifecycleScope.launch {
            OverlayService.isRunning.collect { running ->
                binding.btnToggleOverlay.text = if (running) "ปิดโหมด Overlay" else "เปิดโหมด Overlay (เริ่มใช้งาน)"
            }
        }
        lifecycleScope.launch {
            BoardAccessibilityService.isConnected.collect {
                refreshPermissionBadges()
            }
        }
    }

    private fun refreshPermissionsAndProfiles() {
        refreshPermissionBadges()
        profiles = profileRepo.loadProfiles()
        val active = profileRepo.getActiveProfile()
        val names = profiles.map { "${it.name} (${it.templateCount} รูปแบบ)" }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        binding.spinnerProfiles.adapter = adapter
        val idx = profiles.indexOfFirst { it.id == active.id }.coerceAtLeast(0)
        binding.spinnerProfiles.setSelection(idx)

        binding.spinnerProfiles.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, pos: Int, id: Long) {
                profiles.getOrNull(pos)?.let { profileRepo.setActiveProfileId(it.id) }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
    }

    private fun refreshPermissionBadges() {
        val overlayOk = Settings.canDrawOverlays(this)
        binding.txtOverlayStatus.text = if (overlayOk) "✓ สิทธิ์วาดทับหน้าจอ: พร้อม" else "✗ สิทธิ์วาดทับหน้าจอ: ยังไม่อนุญาต"
        binding.btnGrantOverlay.isEnabled = !overlayOk

        val accOk = BoardAccessibilityService.isConnected.value
        binding.txtAccessibilityStatus.text = if (accOk) {
            "✓ Accessibility: เชื่อมต่อแล้ว (สลับโปรไฟล์ตามแอปอัตโนมัติ)"
        } else {
            "○ Accessibility: ยังไม่เปิด (ไม่บังคับ — เปิดเพื่อให้สลับโปรไฟล์ WePlay/Chess.com อัตโนมัติ)"
        }
    }

    private fun startOverlayFlow() {
        if (!BoardAccessibilityService.isConnected.value) {
            Toast.makeText(this, "กรุณาเปิด Accessibility Service ก่อน เพื่ออ่านกระดานโดยไม่แชร์หน้าจอ", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "กรุณาอนุญาตสิทธิ์ 'แสดงทับแอปอื่น' ก่อนครับ", Toast.LENGTH_SHORT).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        startAccessibilityOverlay()
    }

    private fun startAccessibilityOverlay() {
        val serviceIntent = Intent(this, OverlayService::class.java).apply {
            putExtra(OverlayService.EXTRA_ACCESSIBILITY_MODE, true)
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        Toast.makeText(this, "เริ่มผู้ช่วยแบบ Accessibility แล้ว ไม่ต้องแชร์หน้าจอ", Toast.LENGTH_LONG).show()
    }

    private fun requestScreenCapture() {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(mgr.createScreenCaptureIntent())
    }

    private fun showAddProfileDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val edtName = EditText(this).apply { hint = "ชื่อโปรไฟล์ (เช่น หมากรุกไทย PlayOK)" }
        val edtPkg = EditText(this).apply { hint = "Package Name แอป (เว้นว่างได้ เช่น com.wejoy.weplay)" }
        val spnGame = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                GameType.entries.map { it.displayNameTh }
            )
        }
        container.addView(edtName)
        container.addView(edtPkg)
        container.addView(spnGame)

        AlertDialog.Builder(this)
            .setTitle("เพิ่มโปรไฟล์แอปใหม่")
            .setView(container)
            .setPositiveButton("บันทึก") { _, _ ->
                val game = GameType.entries[spnGame.selectedItemPosition]
                val name = edtName.text.toString().trim().ifEmpty { game.displayNameTh }
                val pkg = edtPkg.text.toString().trim()
                val newProf = BoardProfile(
                    id = "custom_${UUID.randomUUID().toString().take(8)}",
                    name = name,
                    packageName = pkg,
                    gameType = game,
                    bottomColor = Side.WHITE
                )
                profileRepo.upsertProfile(newProf)
                refreshPermissionsAndProfiles()
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }
}
