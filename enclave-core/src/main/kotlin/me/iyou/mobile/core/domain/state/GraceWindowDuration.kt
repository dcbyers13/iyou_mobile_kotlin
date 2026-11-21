package me.iyou.mobile.core.domain.state

import kotlinx.serialization.Serializable

/**
 * Biometric grace window duration before memory zeroization.
 */
@Serializable
enum class GraceWindowDuration(val seconds: Int, val displayName: String) {
    IMMEDIATE(0, "Immediate (0m)"),
    FIVE_MINUTES(300, "5 Minutes"),
    FIFTEEN_MINUTES(900, "15 Minutes")
}
