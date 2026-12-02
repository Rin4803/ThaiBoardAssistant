package com.thaiboard.assistant.model

enum class GameType(
    val displayNameTh: String,
    val shortNameTh: String,
    val gridSize: Int,
    val isCheckers: Boolean,
    val stockfishVariant: String,
    val checkersVariantCode: Int
) {
    MAKRUK(
        displayNameTh = "หมากรุกไทย (Makruk)",
        shortNameTh = "หมากรุกไทย",
        gridSize = 8,
        isCheckers = false,
        stockfishVariant = "makruk",
        checkersVariantCode = -1
    ),
    CHESS(
        displayNameTh = "หมากรุกสากล (Chess)",
        shortNameTh = "หมากรุกสากล",
        gridSize = 8,
        isCheckers = false,
        stockfishVariant = "chess",
        checkersVariantCode = -1
    ),
    THAI_CHECKERS(
        displayNameTh = "หมากฮอสไทย (8x8)",
        shortNameTh = "หมากฮอสไทย",
        gridSize = 8,
        isCheckers = true,
        stockfishVariant = "",
        checkersVariantCode = 0
    ),
    INTERNATIONAL_CHECKERS(
        displayNameTh = "หมากฮอสสากล (10x10)",
        shortNameTh = "ฮอสสากล 10x10",
        gridSize = 10,
        isCheckers = true,
        stockfishVariant = "",
        checkersVariantCode = 1
    ),
    AMERICAN_CHECKERS(
        displayNameTh = "หมากฮอสอเมริกัน (8x8)",
        shortNameTh = "ฮอสอเมริกัน",
        gridSize = 8,
        isCheckers = true,
        stockfishVariant = "",
        checkersVariantCode = 2
    );

    companion object {
        fun fromName(name: String?): GameType {
            return entries.firstOrNull { it.name == name } ?: THAI_CHECKERS
        }
    }
}
