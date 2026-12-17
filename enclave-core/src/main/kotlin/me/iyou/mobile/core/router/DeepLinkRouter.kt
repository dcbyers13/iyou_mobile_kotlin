package me.iyou.mobile.core.router

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import me.iyou.mobile.core.domain.models.AirlockInvite
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.CredentialImportProposal
import me.iyou.mobile.core.domain.models.CredentialPresentationRequest
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.NostrEventSignRequest
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID

data class DesktopPairingFrame(
    val frameId: String,
    val desktopX25519Hex: String,
    val nonceHex: String,
    val relayUrl: String = "wss://relay.iyou.me",
    val rawUri: String
)

data class SealedPairingPayload(
    val frameId: String,
    val deviceDid: String,
    val ivB64: String,
    val ciphertextB64: String,
    val rawUri: String
)

data class InboundContactProposal(
    val did: String,
    val nostrPubkeyHex: String? = null,
    val name: String,
    val handle: String? = null,
    val nip05: String? = null,
    val level: Int = 1,
    val version: Int = 1,
    val rawUri: String
)

@Serializable
data class DependentProvisioningBundle(
    @SerialName("bundle_version") val bundleVersion: String = "1.0",
    @SerialName("dependent_id") val dependentId: String = "",
    val petname: String = "Dependent Leaf",
    val did: String,
    @SerialName("ed25519_private_key_b58") val ed25519PrivateKeyB58: String? = null,
    @SerialName("nostr_private_key_hex") val nostrPrivateKeyHex: String? = null,
    @SerialName("nostr_pubkey_hex") val nostrPubkeyHex: String? = null,
    @SerialName("guardian_did") val guardianDid: String? = null,
    @SerialName("custody_stage") val custodyStage: Int = 1,
    @SerialName("allowed_relays") val allowedRelays: List<String> = listOf("wss://relay.iyou.me"),
    @SerialName("raw_uri") val rawUri: String = ""
)

sealed class ParsedRoute {
    data class AuthChallengeRoute(val challenge: AuthChallenge) : ParsedRoute()
    data class SignEventRoute(val request: NostrEventSignRequest) : ParsedRoute()
    data class AirlockInviteRoute(val invite: AirlockInvite) : ParsedRoute()
    data class PairingRoute(val payload: String) : ParsedRoute()
    data class PairingFrame1Route(val frame: DesktopPairingFrame) : ParsedRoute()
    data class PairingFrame3Route(val sealed: SealedPairingPayload) : ParsedRoute()
    data class ContactAddRoute(val proposal: InboundContactProposal) : ParsedRoute()
    data class DisclosureCardRoute(val cardJson: String) : ParsedRoute()
    data class DependentLeafRoute(val bundle: DependentProvisioningBundle) : ParsedRoute()
    data class CredentialImportRoute(val proposal: CredentialImportProposal) : ParsedRoute()
    data class CredentialPresentRoute(val request: CredentialPresentationRequest) : ParsedRoute()
    data class ManifestSyncRoute(val payload: String) : ParsedRoute()
    data class RecoveryShardRoute(val bundle: String) : ParsedRoute()
    data class UnrecognizedRoute(val uriString: String) : ParsedRoute()
}

/**
 * Parses inbound `iyouauth://`, `iyouhome://`, `iyoucontact://`, `iyoucard://`,
 * `iyoucred://`, `iyourecover://`, and `https://iyou.me` Universal/App Links.
 *
 * Transport policy: `https://` origins and `wss://` relays are always accepted.
 * Loopback cleartext (`http://127.0.0.1`, `http://localhost`, `http://10.0.2.2`,
 * `ws://` equivalents) is accepted only when [allowLoopbackHttp] is `true`
 * (debug builds wire `BuildConfig.DEBUG`); it defaults to `false` so every
 * Release build fails closed on plaintext/loopback endpoints.
 */
class DeepLinkRouter(val allowLoopbackHttp: Boolean = false) {

    companion object {
        private val loopbackHosts = setOf("127.0.0.1", "localhost", "10.0.2.2")

        /**
         * Validates a WebSocket relay endpoint URL.
         *
         * `wss://` with a non-empty host is always accepted. Loopback `ws://`
         * is accepted only when [allowLoopbackHttp] is `true`. All other
         * cleartext relay endpoints fail closed.
         */
        fun validateRelayUrl(uri: URI, allowLoopbackHttp: Boolean = false) {
            val scheme = uri.scheme?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: throw EnclaveError.InvalidOrigin("Missing relay URL scheme")
            val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: throw EnclaveError.InvalidOrigin("Missing relay URL host: $uri")
            if (scheme == "wss") return
            if (scheme == "ws") {
                if (allowLoopbackHttp && loopbackHosts.contains(host)) return
                throw EnclaveError.InvalidOrigin("Insecure ws:// relay URLs are forbidden: $uri. WSS required.")
            }
            throw EnclaveError.InvalidOrigin("Unsupported relay scheme: $scheme")
        }

        /**
         * Validates an IdP, callback, or return origin URL.
         *
         * `https://` with a non-empty host is always accepted. Loopback
         * `http://` is accepted only when [allowLoopbackHttp] is `true`.
         * All other plaintext origins fail closed.
         */
        /**
         * Resolves the `next` return target of an `iyouauth://sign` challenge.
         *
         * Security invariants:
         * - Root-relative paths (`/...`, but never protocol-relative `//...`)
         *   resolve against the already-validated [idpOrigin] and must keep its host.
         * - Backslashes and control characters are rejected outright: URL parsers
         *   may normalize `\` to `/`, turning `/\evil.example` into an off-origin redirect.
         * - Absolute URLs (and every resolved URL) still pass [validateOrigin], so
         *   cleartext `http://` fails closed outside the debug loopback allowance.
         */
        fun resolveNextUrl(raw: String, idpOrigin: URI, allowLoopbackHttp: Boolean = false): URI? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null

            if (trimmed.contains('\\') || trimmed.any { it.code < 0x20 || it.code == 0x7F }) {
                throw EnclaveError.InvalidOrigin("Invalid characters in 'next' URL")
            }

            if (trimmed.startsWith("/") && !trimmed.startsWith("//")) {
                val resolved = try {
                    idpOrigin.resolve(trimmed)
                } catch (_: Exception) {
                    throw EnclaveError.InvalidOrigin("Malformed relative 'next' URL: $trimmed")
                }
                val resolvedHost = resolved.host?.lowercase()
                val originHost = idpOrigin.host?.lowercase()
                if (resolvedHost.isNullOrEmpty() || originHost.isNullOrEmpty() || resolvedHost != originHost) {
                    throw EnclaveError.InvalidOrigin("Relative 'next' URL escapes IdP origin: $trimmed")
                }
                validateOrigin(resolved, allowLoopbackHttp)
                return resolved
            }

            val absolute = try {
                URI.create(trimmed)
            } catch (_: Exception) {
                throw EnclaveError.InvalidOrigin("Malformed 'next' URL: $trimmed")
            }
            validateOrigin(absolute, allowLoopbackHttp)
            return absolute
        }

        fun validateOrigin(uri: URI, allowLoopbackHttp: Boolean = false) {
            val scheme = uri.scheme?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: throw EnclaveError.InvalidOrigin("Missing URL scheme")
            val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: throw EnclaveError.InvalidOrigin("Missing URL host: $uri")
            if (scheme == "https") return
            if (scheme == "http") {
                if (allowLoopbackHttp && loopbackHosts.contains(host)) return
                throw EnclaveError.InvalidOrigin("HTTP origins are forbidden: $uri. HTTPS required.")
            }
            throw EnclaveError.InvalidOrigin("Unsupported scheme: $scheme")
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun parse(uriString: String): ParsedRoute {
        val uri = try {
            URI.create(uriString.trim())
        } catch (e: Exception) {
            throw EnclaveError.InvalidChallengeUri("Malformed URI syntax: ${e.message}")
        }

        val scheme = uri.scheme?.lowercase() ?: throw EnclaveError.InvalidChallengeUri("Missing URI scheme")
        val host = uri.host?.lowercase()
        val queryParams = parseQueryParams(uri.rawQuery)

        // 1. Universal Link: https://iyou.me/airlock/?invite=<token>
        if (host == "iyou.me" && uri.path != null && uri.path.contains("airlock")) {
            validateOrigin(uri)
            val inviteToken = queryParams["invite"]
            if (inviteToken.isNullOrEmpty()) {
                throw EnclaveError.InvalidChallengeUri("Missing 'invite' parameter in airlock URL")
            }
            val invite = AirlockInvite(
                rawToken = inviteToken,
                sponsorDid = "did:key:pendingInspection",
                issuedAtEpochMs = System.currentTimeMillis(),
                expiresAtEpochMs = System.currentTimeMillis() + 86400_000L * 7
            )
            return ParsedRoute.AirlockInviteRoute(invite)
        }

        // 2. Desktop Pairing Scheme: iyouhome://pair, iyouhome://pair-sealed, or iyouhome://dependent
        if (scheme == "iyouhome") {
            // Offline manifest sync: iyouhome://manifest-sync?payload=<base64 envelope>
            val isManifestSync = host == "manifest-sync" || (uri.path?.contains("manifest-sync") == true)
            if (isManifestSync) {
                val payload = queryParams["payload"] ?: queryParams["envelope"]
                    ?: queryParams["data"] ?: queryParams["manifest"]
                if (!payload.isNullOrEmpty()) {
                    return ParsedRoute.ManifestSyncRoute(payload)
                }
                throw EnclaveError.InvalidChallengeUri("Missing 'payload' parameter in manifest-sync URL")
            }

            // Dependent Leaf Provisioning: iyouhome://dependent?bundle=...
            val isDependent = host == "dependent" || uri.path == "/dependent" || uri.path == "dependent"
            if (isDependent) {
                val bundleParam = queryParams["bundle"] ?: queryParams["data"] ?: queryParams["payload"]
                val bundle = if (!bundleParam.isNullOrEmpty()) {
                    try {
                        json.decodeFromString<DependentProvisioningBundle>(bundleParam).copy(rawUri = uriString)
                    } catch (_: Exception) {
                        try {
                            val decoded = String(Base64.getDecoder().decode(bundleParam), StandardCharsets.UTF_8)
                            json.decodeFromString<DependentProvisioningBundle>(decoded).copy(rawUri = uriString)
                        } catch (_: Exception) {
                            val did = queryParams["did"] ?: "did:key:pendingDependent"
                            val petname = queryParams["name"] ?: queryParams["petname"] ?: "Dependent Leaf"
                            val guardian = queryParams["guardian"] ?: queryParams["guardian_did"]
                            DependentProvisioningBundle(
                                dependentId = queryParams["dependent_id"].orEmpty(),
                                petname = petname,
                                did = did,
                                guardianDid = guardian,
                                rawUri = uriString
                            )
                        }
                    }
                } else {
                    val did = queryParams["did"] ?: throw EnclaveError.InvalidChallengeUri("Missing 'did' or 'bundle' in dependent link")
                    val petname = queryParams["name"] ?: queryParams["petname"] ?: "Dependent Leaf"
                    val guardian = queryParams["guardian"] ?: queryParams["guardian_did"]
                    DependentProvisioningBundle(
                        dependentId = queryParams["dependent_id"].orEmpty(),
                        petname = petname,
                        did = did,
                        guardianDid = guardian,
                        rawUri = uriString
                    )
                }
                return ParsedRoute.DependentLeafRoute(bundle)
            }

            val isSealed = host == "pair-sealed" || uri.path == "/pair-sealed" || uri.path == "pair-sealed"
            if (isSealed) {
                val frameId = queryParams["frame_id"].orEmpty()
                val did = queryParams["did"] ?: queryParams["device_did"].orEmpty()
                val iv = queryParams["iv"] ?: queryParams["iv_b64"].orEmpty()
                val ct = queryParams["ct"] ?: queryParams["ciphertext"] ?: queryParams["ciphertext_b64"].orEmpty()
                val payload = SealedPairingPayload(
                    frameId = frameId,
                    deviceDid = did,
                    ivB64 = iv,
                    ciphertextB64 = ct,
                    rawUri = uriString
                )
                return ParsedRoute.PairingFrame3Route(payload)
            }

            val isPair = host == "pair" || uri.path == "/pair" || uri.path == "pair"
            if (isPair) {
                val hasCiphertext = queryParams.containsKey("ct") || queryParams.containsKey("ciphertext") || queryParams.containsKey("ciphertext_b64")
                val frameId = queryParams["frame_id"].orEmpty()
                val x25519 = queryParams["x25519"] ?: queryParams["desktop_x25519"].orEmpty()
                val nonce = queryParams["nonce"].orEmpty()
                val relayCandidate = queryParams["relay"]?.trim()?.takeIf { it.isNotEmpty() }
                val relayStr = if (relayCandidate != null) {
                    val parsedRelay = try {
                        URI.create(relayCandidate)
                    } catch (_: Exception) {
                        throw EnclaveError.InvalidOrigin("Malformed pairing relay URL: $relayCandidate")
                    }
                    validateRelayUrl(parsedRelay)
                    parsedRelay.toString()
                } else {
                    "wss://relay.iyou.me"
                }

                if (!hasCiphertext && frameId.isNotEmpty() && x25519.isNotEmpty() && nonce.isNotEmpty()) {
                    val frame = DesktopPairingFrame(
                        frameId = frameId,
                        desktopX25519Hex = x25519,
                        nonceHex = nonce,
                        relayUrl = relayStr,
                        rawUri = uriString
                    )
                    return ParsedRoute.PairingFrame1Route(frame)
                }
                return ParsedRoute.PairingRoute(payload = uriString)
            }
        }

        // 2b. Inner Circle Recovery Shard: iyourecover://shard?bundle=<guardian_bundle>
        if (scheme == "iyourecover") {
            val bundle = queryParams["bundle"] ?: queryParams["data"] ?: queryParams["payload"]
            if (!bundle.isNullOrEmpty()) {
                return ParsedRoute.RecoveryShardRoute(bundle)
            }
            throw EnclaveError.InvalidChallengeUri("Missing 'bundle' parameter in recovery shard URL")
        }

        if (scheme == "iyoupair" || (scheme == "iyouauth" && host == "pair")) {
            return ParsedRoute.PairingRoute(payload = uriString)
        }

        // 3. Custom Scheme:
        //    - iyouauth://sign?ch=<uuid>&url=<origin>&next=<base64>
        //    - iyouauth://sign-event?event=<base64url_json>&return_url=<optional_https_url>&relay=<optional_wss_url>
        if (scheme == "iyouauth") {
            if (host == "sign-event") {
                return parseSignEventRoute(queryParams, uriString)
            }
            if (host != "sign") {
                throw EnclaveError.InvalidChallengeUri("Unsupported host: $host")
            }

            val chString = queryParams["ch"] ?: throw EnclaveError.InvalidChallengeUri("Missing or malformed 'ch' UUID parameter")
            val challengeUuid = try {
                // `iyou_idp` compares the challenge as a verbatim lowercase UUID string,
                // so normalize inbound casing/whitespace before it is stored or signed.
                UUID.fromString(chString.trim().lowercase())
            } catch (e: Exception) {
                throw EnclaveError.InvalidChallengeUri("Missing or malformed 'ch' UUID parameter")
            }

            val urlString = queryParams["url"] ?: throw EnclaveError.InvalidChallengeUri("Missing or malformed 'url' parameter")
            val originUri = try {
                URI.create(urlString)
            } catch (e: Exception) {
                throw EnclaveError.InvalidChallengeUri("Missing or malformed 'url' parameter")
            }

            validateOrigin(originUri)

            // Parse next URL (base64 / base64url encoded or direct URL) and enforce strict
            // origin policy. Satellites launched on subdomains (e.g. wun.iyou.me) send a
            // relative path (`/openid/authorize/?...`), which is resolved against the
            // already-validated `url` origin (never accepted as a scheme-less absolute URL).
            var nextUrl: URI? = null
            queryParams["next"]?.trim()?.takeIf { it.isNotEmpty() }?.let { nextParam ->
                var normalizedB64 = nextParam.replace('-', '+').replace('_', '/')
                while (normalizedB64.length % 4 != 0) normalizedB64 += "="
                val decodedNext: String? = try {
                    String(Base64.getDecoder().decode(normalizedB64), StandardCharsets.UTF_8)
                        .trim()
                        .takeIf { it.contains("://") || it.startsWith("/") }
                } catch (_: Exception) {
                    null
                }
                nextUrl = resolveNextUrl(decodedNext ?: nextParam, originUri, allowLoopbackHttp)
            }

            val isPwaSource = queryParams.any { (key, value) ->
                key.equals("source", ignoreCase = true) && value.equals("pwa", ignoreCase = true)
            }

            val challenge = AuthChallenge(
                challengeId = challengeUuid,
                idpOrigin = originUri,
                nextUrl = nextUrl,
                isStandalonePwaCaller = isPwaSource,
                createdAtEpochMs = System.currentTimeMillis(),
                ttlSeconds = 300.0
            )
            return ParsedRoute.AuthChallengeRoute(challenge)
        }

        // 4. One-Tap Public Contact QR / Deep Link:
        // iyoucontact://add?did={did}&pubkey={pubkey}&name={name}&level={level}&ver=1
        // Universal Link: https://chat.iyou.me/?add={did}&... or https://chat.iyou.me/add?...
        if (scheme == "iyoucontact" || (host == "chat.iyou.me" && (queryParams.containsKey("did") || queryParams.containsKey("add")))) {
            if (scheme != "iyoucontact") {
                validateOrigin(uri)
            }
            val did = queryParams["did"] ?: queryParams["add"].orEmpty()
            if (did.isNotEmpty()) {
                val name = queryParams["name"] ?: "Peer"
                val pubkey = queryParams["pubkey"]
                val handle = queryParams["handle"]
                val nip05 = queryParams["nip05"]
                val level = queryParams["level"]?.toIntOrNull() ?: 1
                val ver = queryParams["ver"]?.toIntOrNull() ?: 1
                val proposal = InboundContactProposal(
                    did = did,
                    nostrPubkeyHex = pubkey,
                    name = name,
                    handle = handle,
                    nip05 = nip05,
                    level = level,
                    version = ver,
                    rawUri = uriString
                )
                return ParsedRoute.ContactAddRoute(proposal)
            }
        }

        // 5. Project Zero Disclosure Card: iyoucard://claim?card=... or https://iyou.me/card?card=...
        if (scheme == "iyoucard" || (host == "iyou.me" && uri.path != null && uri.path.contains("card"))) {
            if (scheme != "iyoucard") {
                validateOrigin(uri)
            }
            val cardParam = queryParams["card"] ?: queryParams["data"]
            if (!cardParam.isNullOrEmpty()) {
                return ParsedRoute.DisclosureCardRoute(cardParam)
            }
        }

        // 6. Portable Verifiable Credential Pocket: iyoucred://import?vc=... and iyoucred://present?challenge=...
        if (scheme == "iyoucred") {
            if (host == "import" || queryParams.containsKey("vc")) {
                val vcParam = queryParams["vc"] ?: queryParams["data"] ?: queryParams["payload"].orEmpty()
                val decodedVc = try {
                    if (vcParam.trim().startsWith("{")) {
                        vcParam.trim()
                    } else {
                        // Attempt base64url / standard base64 decoding
                        val cleanB64 = vcParam.trim()
                        val bytes = try {
                            Base64.getUrlDecoder().decode(cleanB64)
                        } catch (_: Exception) {
                            Base64.getDecoder().decode(cleanB64)
                        }
                        String(bytes, StandardCharsets.UTF_8)
                    }
                } catch (_: Exception) {
                    vcParam
                }
                return ParsedRoute.CredentialImportRoute(
                    CredentialImportProposal(
                        vcJson = decodedVc,
                        rawUri = uriString
                    )
                )
            }

            if (host == "present" || queryParams.containsKey("challenge")) {
                val challenge = queryParams["challenge"] ?: queryParams["nonce"].orEmpty()
                val credType = queryParams["type"] ?: queryParams["credential_type"] ?: "generic.verifiable.credential"
                val callback = queryParams["callback"] ?: queryParams["callback_url"].orEmpty()
                if (callback.isNotEmpty()) {
                    val callbackUri = try {
                        URI.create(callback)
                    } catch (_: Exception) {
                        throw EnclaveError.InvalidChallengeUri("Malformed callback URL in presentation request")
                    }
                    validateOrigin(callbackUri)
                }
                return ParsedRoute.CredentialPresentRoute(
                    CredentialPresentationRequest(
                        challenge = challenge,
                        credentialType = credType,
                        callbackUrl = callback,
                        rawUri = uriString
                    )
                )
            }
        }

        return ParsedRoute.UnrecognizedRoute(uriString)
    }

    private fun parseSignEventRoute(
        queryParams: Map<String, String>,
        rawUri: String
    ): ParsedRoute {
        val rawEventParam = queryParams["event"]?.trim()
        if (rawEventParam.isNullOrEmpty()) {
            throw EnclaveError.InvalidChallengeUri("Missing 'event' parameter in sign-event URI")
        }

        val unsignedEventJson = if (rawEventParam.startsWith("{")) {
            rawEventParam
        } else {
            var base64 = rawEventParam.replace('-', '+').replace('_', '/')
            while (base64.length % 4 != 0) {
                base64 += "="
            }
            val decoded = try {
                String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
            } catch (_: Exception) {
                throw EnclaveError.InvalidChallengeUri("Malformed base64url 'event' JSON in sign-event URI")
            }
            if (!decoded.trim().startsWith("{")) {
                throw EnclaveError.InvalidChallengeUri("Malformed base64url 'event' JSON in sign-event URI")
            }
            decoded
        }

        val eventObj = try {
            Json.parseToJsonElement(unsignedEventJson.trim()) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: throw EnclaveError.InvalidChallengeUri("Unsigned Nostr event JSON must be a JSON object")

        val kindPrim = eventObj["kind"] as? JsonPrimitive
        val kind = if (kindPrim != null && !kindPrim.isString && kindPrim.booleanOrNull == null) {
            kindPrim.intOrNull
        } else {
            null
        }
        if (kind == null || kind < 0) {
            throw EnclaveError.InvalidChallengeUri("Unsigned Nostr event JSON must include a non-negative integer 'kind'")
        }

        val createdAt: Long? = eventObj["created_at"]?.let { el ->
            val prim = el as? JsonPrimitive
            if (prim != null && !prim.isString && prim.booleanOrNull == null) {
                prim.longOrNull
            } else {
                throw EnclaveError.InvalidChallengeUri("Invalid 'created_at' field in unsigned Nostr event JSON")
            }
        }

        val content: String = eventObj["content"]?.let { el ->
            val prim = el as? JsonPrimitive
            if (prim != null && prim.isString) {
                prim.content
            } else {
                throw EnclaveError.InvalidChallengeUri("Invalid 'content' field in unsigned Nostr event JSON")
            }
        } ?: ""

        val tags = mutableListOf<List<String>>()
        eventObj["tags"]?.let { rawTags ->
            val tagRows = rawTags as? JsonArray
                ?: throw EnclaveError.InvalidChallengeUri("Invalid 'tags' array in unsigned Nostr event JSON")
            for (rowEl in tagRows) {
                val row = rowEl as? JsonArray
                    ?: throw EnclaveError.InvalidChallengeUri("Invalid 'tags' row in unsigned Nostr event JSON")
                val parsedRow = mutableListOf<String>()
                for (elem in row) {
                    val prim = elem as? JsonPrimitive
                    if (prim == null || !prim.isString) {
                        throw EnclaveError.InvalidChallengeUri("All Nostr event tag entries must be strings")
                    }
                    parsedRow.add(prim.content)
                }
                tags.add(parsedRow)
            }
        }

        var returnUrl: URI? = null
        queryParams["return_url"]?.trim()?.takeIf { it.isNotEmpty() }?.let { returnParam ->
            val parsedReturn = try {
                URI.create(returnParam)
            } catch (_: Exception) {
                throw EnclaveError.InvalidChallengeUri("Malformed 'return_url' parameter in sign-event URI")
            }
            validateOrigin(parsedReturn)
            returnUrl = parsedReturn
        }

        var relayUrl: URI? = null
        queryParams["relay"]?.trim()?.takeIf { it.isNotEmpty() }?.let { relayParam ->
            val parsedRelay = try {
                URI.create(relayParam)
            } catch (_: Exception) {
                throw EnclaveError.InvalidChallengeUri("Malformed 'relay' parameter in sign-event URI")
            }
            validateRelayUrl(parsedRelay)
            relayUrl = parsedRelay
        }

        val request = NostrEventSignRequest(
            kind = kind,
            createdAt = createdAt,
            tags = tags,
            content = content,
            unsignedEventJson = unsignedEventJson,
            returnUrl = returnUrl,
            relayUrl = relayUrl,
            rawUri = rawUri
        )
        return ParsedRoute.SignEventRoute(request)
    }

    private fun validateRelayUrl(uri: URI) {
        Companion.validateRelayUrl(uri, allowLoopbackHttp)
    }

    private fun validateOrigin(uri: URI) {
        Companion.validateOrigin(uri, allowLoopbackHttp)
    }

    private fun parseQueryParams(query: String?): Map<String, String> {
        if (query.isNullOrEmpty()) return emptyMap()
        val result = mutableMapOf<String, String>()
        for (param in query.split("&")) {
            val pair = param.split("=", limit = 2)
            if (pair.isNotEmpty()) {
                val key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8.name())
                val value = if (pair.size > 1) URLDecoder.decode(pair[1], StandardCharsets.UTF_8.name()) else ""
                result[key] = value
            }
        }
        return result
    }
}
