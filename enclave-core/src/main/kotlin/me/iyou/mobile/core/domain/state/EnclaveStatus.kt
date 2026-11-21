package me.iyou.mobile.core.domain.state

/**
 * Health and latency state for the ecosystem WebSocket relay (`wss://relay.iyou.me`).
 */
sealed class RelayStatus {
    data class Connected(val latencyMs: Double) : RelayStatus()
    data class Degraded(val latencyMs: Double) : RelayStatus()
    data class Offline(val reason: String) : RelayStatus()

    val isOnline: Boolean
        get() = this is Connected || this is Degraded

    val displayText: String
        get() = when (this) {
            is Connected -> "${latencyMs.toInt()}ms"
            is Degraded -> "degraded (${latencyMs.toInt()}ms)"
            is Offline -> "offline"
        }
}

/**
 * Lifecycle and session status of the Sovereign Pocket Enclave.
 */
sealed class EnclaveStatus {
    object Booting : EnclaveStatus()
    object Uninitialized : EnclaveStatus()
    object Locked : EnclaveStatus()
    data class Unlocked(val expiresAtEpochMs: Long?) : EnclaveStatus()
    data class ChallengeSuccess(val nextUrlString: String?) : EnclaveStatus()
}
