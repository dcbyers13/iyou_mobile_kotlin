package me.iyou.mobile.core.domain.models

import kotlinx.serialization.Serializable
import java.net.URI
import java.util.UUID

/**
 * Out-of-band challenge payload parsed from `iyouauth://sign` URI.
 *
 * Wire specification:
 * `iyouauth://sign?ch=<challenge_uuid>&url=<idp_origin>&next=<base64(next_url)>`
 * - 300s default TTL
 * - Single-use consumption
 */
@Serializable
data class AuthChallenge(
    val challengeIdString: String,
    val idpOriginString: String,
    val nextUrlString: String? = null,
    /**
     * `true` when the request came from a Home Screen PWA
     * (`iyouauth://sign?...&source=pwa`). Standalone PWAs have an isolated
     * cookie jar from the system browser and are already polling
     * `/auth/challenge-status/<uuid>/`, so the app must not yank the user into
     * a browser after approval; the return URL stays available as a manual
     * fallback instead. Legacy payloads default to `false`.
     */
    val isStandalonePwaCaller: Boolean = false,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val ttlSeconds: Double = 300.0
) {
    constructor(
        challengeId: UUID,
        idpOrigin: URI,
        nextUrl: URI? = null,
        isStandalonePwaCaller: Boolean = false,
        createdAtEpochMs: Long = System.currentTimeMillis(),
        ttlSeconds: Double = 300.0
    ) : this(
        challengeIdString = challengeId.toString(),
        idpOriginString = idpOrigin.toString(),
        nextUrlString = nextUrl?.toString(),
        isStandalonePwaCaller = isStandalonePwaCaller,
        createdAtEpochMs = createdAtEpochMs,
        ttlSeconds = ttlSeconds
    )

    val challengeId: UUID get() = UUID.fromString(challengeIdString)
    val id: UUID get() = challengeId
    val idpOrigin: URI get() = URI.create(idpOriginString)
    val nextUrl: URI? get() = nextUrlString?.let { URI.create(it) }

    /**
     * Whether the UI may auto-launch the browser return URL after approval.
     * Standalone PWA callers are already polling on their own origin, so the
     * return link is offered manually ("Open in Browser") instead.
     */
    val shouldAutoOpenReturnAfterApproval: Boolean get() = !isStandalonePwaCaller

    fun isExpired(referenceEpochMs: Long = System.currentTimeMillis()): Boolean {
        val elapsedSeconds = (referenceEpochMs - createdAtEpochMs) / 1000.0
        return elapsedSeconds > ttlSeconds
    }

    fun remainingTtl(referenceEpochMs: Long = System.currentTimeMillis()): Double {
        val elapsedSeconds = (referenceEpochMs - createdAtEpochMs) / 1000.0
        return maxOf(0.0, ttlSeconds - elapsedSeconds)
    }
}
