package com.thaiboard.assistant.storage

import android.content.Context
import android.graphics.RectF
import com.thaiboard.assistant.model.AssistantSettings
import com.thaiboard.assistant.model.BoardProfile
import com.thaiboard.assistant.model.GameType
import com.thaiboard.assistant.model.Side
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

class ProfileRepository(context: Context) {

    private val prefs = context.getSharedPreferences("thaiboard_prefs", Context.MODE_PRIVATE)

    fun loadProfiles(): MutableList<BoardProfile> {
        val raw = prefs.getString(KEY_PROFILES, null)
        if (raw.isNullOrBlank()) {
            val defaults = defaultProfiles()
            saveProfiles(defaults)
            return defaults
        }
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<BoardProfile>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val rectObj = obj.optJSONObject("rect")
                val rawRect = if (rectObj != null) {
                    RectF(
                        rectObj.optDouble("l", 0.04).toFloat(),
                        rectObj.optDouble("t", 0.24).toFloat(),
                        rectObj.optDouble("r", 0.96).toFloat(),
                        rectObj.optDouble("b", 0.72).toFloat()
                    )
                } else {
                    RectF(0.04f, 0.24f, 0.96f, 0.72f)
                }
                val rect = normalizeRect(rawRect)
                list.add(
                    BoardProfile(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        packageName = obj.optString("packageName", ""),
                        gameType = GameType.fromName(obj.optString("gameType")),
                        bottomColor = if (obj.optString("bottomColor") == "BLACK") Side.BLACK else Side.WHITE,
                        boardRectNorm = rect,
                        templateCount = obj.optInt("templateCount", 0)
                    )
                )
            }
            if (list.isEmpty()) defaultProfiles() else list
        } catch (_: Exception) {
            defaultProfiles()
        }
    }

    fun saveProfiles(profiles: List<BoardProfile>) {
        val arr = JSONArray()
        for (p in profiles) {
            val obj = JSONObject()
            obj.put("id", p.id)
            obj.put("name", p.name)
            obj.put("packageName", p.packageName)
            obj.put("gameType", p.gameType.name)
            obj.put("bottomColor", p.bottomColor.name)
            obj.put("templateCount", p.templateCount)
            val rect = JSONObject()
            val safeRect = normalizeRect(p.boardRectNorm)
            rect.put("l", safeRect.left.toDouble())
            rect.put("t", safeRect.top.toDouble())
            rect.put("r", safeRect.right.toDouble())
            rect.put("b", safeRect.bottom.toDouble())
            obj.put("rect", rect)
            arr.put(obj)
        }
        prefs.edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    fun getActiveProfile(): BoardProfile {
        val list = loadProfiles()
        val activeId = prefs.getString(KEY_ACTIVE_PROFILE_ID, null)
        return list.firstOrNull { it.id == activeId } ?: list.first()
    }

    fun setActiveProfileId(id: String) {
        prefs.edit().putString(KEY_ACTIVE_PROFILE_ID, id).apply()
    }

    fun upsertProfile(profile: BoardProfile) {
        val list = loadProfiles()
        val idx = list.indexOfFirst { it.id == profile.id }
        if (idx >= 0) {
            list[idx] = profile
        } else {
            list.add(profile)
        }
        saveProfiles(list)
        setActiveProfileId(profile.id)
    }

    fun findProfileByPackage(packageName: String): BoardProfile? {
        if (packageName.isBlank()) return null
        return loadProfiles().firstOrNull {
            it.packageName.isNotBlank() && it.packageName.equals(packageName, ignoreCase = true)
        }
    }

    fun loadSettings(): AssistantSettings {
        return AssistantSettings(
            thinkTimeMs = prefs.getInt("thinkTimeMs", 600),
            maxDepth = prefs.getInt("maxDepth", 12),
            topMovesCount = prefs.getInt("topMovesCount", 2),
            showEvalBar = prefs.getBoolean("showEvalBar", true),
            autoDetectTurn = prefs.getBoolean("autoDetectTurn", true),
            scanIntervalMs = prefs.getLong("scanIntervalMs", 380L),
            thaiCheckersMajorityRule = prefs.getBoolean("thaiCheckersMajorityRule", false),
            thaiCheckersImmediateRemoval = prefs.getBoolean("thaiCheckersImmediateRemoval", true),
            mySideFilter = prefs.getString("mySideFilter", "BOTH") ?: "BOTH"
        )
    }

    fun saveSettings(s: AssistantSettings) {
        prefs.edit()
            .putInt("thinkTimeMs", s.thinkTimeMs)
            .putInt("maxDepth", s.maxDepth)
            .putInt("topMovesCount", s.topMovesCount)
            .putBoolean("showEvalBar", s.showEvalBar)
            .putBoolean("autoDetectTurn", s.autoDetectTurn)
            .putLong("scanIntervalMs", s.scanIntervalMs)
            .putBoolean("thaiCheckersMajorityRule", s.thaiCheckersMajorityRule)
            .putBoolean("thaiCheckersImmediateRemoval", s.thaiCheckersImmediateRemoval)
            .putString("mySideFilter", s.mySideFilter)
            .apply()
    }

    private fun defaultProfiles(): MutableList<BoardProfile> = mutableListOf(
        BoardProfile(
            id = "weplay_checkers",
            name = "WePlay — หมากฮอสไทย",
            packageName = "com.wejoy.weplay",
            gameType = GameType.THAI_CHECKERS,
            bottomColor = Side.WHITE,
            boardRectNorm = RectF(0.02f, 0.198f, 0.98f, 0.470f)
        ),
        BoardProfile(
            id = "weplay_chess",
            name = "WePlay — หมากรุกสากล",
            packageName = "com.wejoy.weplay",
            gameType = GameType.CHESS,
            bottomColor = Side.WHITE,
            boardRectNorm = RectF(0.02f, 0.198f, 0.98f, 0.493f)
        ),
        BoardProfile(
            id = "chesscom",
            name = "Chess.com — หมากรุกสากล",
            packageName = "com.chess",
            gameType = GameType.CHESS,
            // The supplied Chess.com screenshot is shown from Black's side:
            // rank 8 and files h..a are at the bottom of the screen.
            bottomColor = Side.BLACK,
            boardRectNorm = RectF(0.02f, 0.198f, 0.98f, 0.493f)
        ),
        BoardProfile(
            id = "makruk_generic",
            name = "หมากรุกไทย (แอปทั่วไป)",
            packageName = "",
            gameType = GameType.MAKRUK,
            bottomColor = Side.WHITE,
            boardRectNorm = RectF(0.02f, 0.198f, 0.98f, 0.493f)
        ),
        BoardProfile(
            id = "intl_checkers_generic",
            name = "หมากฮอสสากล 10x10 (แอปทั่วไป)",
            packageName = "",
            gameType = GameType.INTERNATIONAL_CHECKERS,
            bottomColor = Side.WHITE,
            boardRectNorm = RectF(0.02f, 0.198f, 0.98f, 0.470f)
        )
    )

    /** Keep persisted calibration usable even after an interrupted or old edit. */
    private fun normalizeRect(input: RectF): RectF {
        val left = input.left.coerceIn(0f, 0.95f)
        val top = input.top.coerceIn(0f, 0.95f)
        val right = input.right.coerceIn(left + 0.05f, 1f)
        val bottom = input.bottom.coerceIn(top + 0.05f, 1f)
        return RectF(
            min(left, right - 0.05f),
            min(top, bottom - 0.05f),
            max(right, left + 0.05f),
            max(bottom, top + 0.05f)
        )
    }

    companion object {
        private const val KEY_PROFILES = "board_profiles_v1"
        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
    }
}
