package me.iyou.mobile.core.domain.models

import kotlinx.serialization.Serializable

/**
 * Enclave Theme Mode.
 * - OBSIDIAN_DARK: Default ecosystem dark slate (#0B0F19 canvas, #111827 card).
 * - AUDITOR_DAYLIGHT: High-contrast daylight theme (#F8FAFC canvas, #FFFFFF card).
 */
@Serializable
enum class EnclaveThemeMode(val displayName: String) {
    OBSIDIAN_DARK("Obsidian Dark"),
    AUDITOR_DAYLIGHT("Auditor Daylight");

    val isDark: Boolean get() = this == OBSIDIAN_DARK
}

/**
 * Ecosystem Signature Accent Palette.
 */
@Serializable
enum class EnclaveAccentColor(val hex: Long, val displayName: String) {
    VIOLET(0xFF7C3AED, "Violet"),
    INDIGO(0xFF4F46E5, "Indigo"),
    EMERALD(0xFF059669, "Emerald"),
    TEAL(0xFF0D9488, "Teal"),
    AMBER(0xFFD97706, "Amber"),
    ROSE(0xFFE11D48, "Rose");
}
