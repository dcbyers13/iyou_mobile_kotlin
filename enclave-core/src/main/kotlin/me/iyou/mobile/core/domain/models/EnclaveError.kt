package me.iyou.mobile.core.domain.models

/**
 * Typed domain & protocol error hierarchy for iyou enclave.
 */
sealed class EnclaveError(override val message: String) : Exception(message) {
    object RootAnchorRestricted : EnclaveError("Root Anchor (Level 0) cannot be used for routine authentication. Select Level 1 Public Persona or a contextual persona.")
    object AirGapViolation : EnclaveError("Air Gap Invariant Violation: Level 0 master anchor is strictly forbidden.")
    object SessionLocked : EnclaveError("Enclave session is locked. Biometric authentication required.")
    object SeedNotFound : EnclaveError("No root seed found in hardware-backed keychain.")
    data class InvalidChallengeUri(val reason: String) : EnclaveError("Invalid challenge URI: $reason")
    object ChallengeExpired : EnclaveError("Challenge expired (>300s TTL). Request a new QR code.")
    object ChallengeReplayed : EnclaveError("Challenge has already been consumed.")
    data class InvalidOrigin(val origin: String) : EnclaveError("Insecure or invalid IdP origin: $origin. HTTPS required.")
    object SignatureMismatch : EnclaveError("Cryptographic verification failed (HTTP 401): signature or canonical ordering mismatch.")
    data class AirlockBlocked(val reason: String) : EnclaveError("Access blocked by Sovereign Airlock gate (HTTP 403): $reason. Scan an RFC-002 invite.")
    object MissingPairingPayload : EnclaveError("Missing pairing QR payload. Please scan a valid iyou_home pairing QR code.")
    object InvalidPairingPin : EnclaveError("Invalid 6-character PIN. Please check the code displayed on iyou_home and try again.")
    data class PairingDecryptionFailed(val reason: String) : EnclaveError("Desktop pairing decryption failed: $reason. Check 6-character PIN.")
    data class IdpServerRejected(val statusCode: Int, val serverMessage: String) : EnclaveError("IdP server rejected request with HTTP $statusCode: $serverMessage")
    data class BiometricFailed(val reason: String) : EnclaveError("Biometric authentication failed: $reason")
    data class CryptoBridgeFailed(val reason: String) : EnclaveError("Crypto bridge failure: $reason")
    object ZeroizationFailed : EnclaveError("Failed to zeroize volatile memory.")
    data class RelayUnreachable(val reason: String) : EnclaveError("Relay unreachable: $reason")
    data class InvalidHandle(val reason: String) : EnclaveError("Invalid handle: $reason")
}
