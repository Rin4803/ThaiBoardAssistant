package com.thaiboard.assistant.model

import android.graphics.RectF

/**
 * Normalized [0..1] board bounds and recognition profile for an Android game app.
 */
data class BoardProfile(
    val id: String,
    val name: String,
    val packageName: String,          // e.g. "com.chess", "com.wejoy.weplay" (optional match)
    val gameType: GameType,
    val bottomColor: Side = Side.WHITE,
    val boardRectNorm: RectF = RectF(0.04f, 0.24f, 0.96f, 0.72f),
    val templateCount: Int = 0
)

data class AssistantSettings(
    val thinkTimeMs: Int = 600,
    val maxDepth: Int = 12,
    val topMovesCount: Int = 2,
    val showEvalBar: Boolean = true,
    val autoDetectTurn: Boolean = true,
    val scanIntervalMs: Long = 380L,
    val thaiCheckersMajorityRule: Boolean = false,
    val thaiCheckersImmediateRemoval: Boolean = true,
    val mySideFilter: String = "BOTH"   // "WHITE", "BLACK", or "BOTH"
)
