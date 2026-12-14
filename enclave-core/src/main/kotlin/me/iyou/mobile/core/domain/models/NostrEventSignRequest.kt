package me.iyou.mobile.core.domain.models

import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Inbound Nostr event signing request parsed from
 * `iyouauth://sign-event?event=<base64url_json>&return_url=<optional_https_url>&relay=<optional_wss_url>`.
 */
data class NostrEventSignRequest(
    val id: String = UUID.randomUUID().toString(),
    val kind: Int,
    val createdAt: Long? = null,
    val tags: List<List<String>> = emptyList(),
    val content: String = "",
    val unsignedEventJson: String,
    val returnUrl: URI? = null,
    val relayUrl: URI? = null,
    val rawUri: String
) {
    /** Human-readable event kind badge title for the approval ceremony UI. */
    val kindDisplayTitle: String
        get() = when (kind) {
            0 -> "Kind 0 · Profile Metadata"
            1 -> "Kind 1 · Social Note"
            3 -> "Kind 3 · Contact List"
            4 -> "Kind 4 · Direct Message"
            5 -> "Kind 5 · Event Deletion"
            7 -> "Kind 7 · Reaction"
            1112 -> "Kind 1112 · Governance Vote"
            24133 -> "Kind 24133 · Enclave Sync"
            30023 -> "Kind 30023 · Long-Form Article"
            30078 -> "Kind 30078 · App Data"
            else -> "Kind $kind · Nostr Event"
        }

    /** Appends `signed_event_id=<eventId>` to `returnUrl` while preserving existing query parameters. */
    fun returnUrlAppendingSignedEventId(eventId: String): URI? {
        val base = returnUrl ?: return null
        val encodedId = URLEncoder.encode(eventId, StandardCharsets.UTF_8.name())
        val existingQuery = base.rawQuery
        val filteredPairs = if (existingQuery.isNullOrEmpty()) {
            emptyList()
        } else {
            existingQuery.split("&").filter { pair ->
                pair.isNotEmpty() && pair.substringBefore("=") != "signed_event_id"
            }
        }
        val newQuery = (filteredPairs + "signed_event_id=$encodedId").joinToString("&")
        val baseStr = base.toString()
        val fragment = base.rawFragment?.let { "#$it" }.orEmpty()
        val beforeFragment = baseStr.substringBefore("#")
        val beforeQuery = beforeFragment.substringBefore("?")
        return try {
            URI.create("$beforeQuery?$newQuery$fragment")
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Output produced after signing and optionally publishing a Nostr event via `iyouauth://sign-event`.
 */
data class SignedNostrEventResult(
    val signedEventJson: String,
    val signedEventId: String,
    val returnUrl: URI?,
    val publishedToRelay: Boolean
)
