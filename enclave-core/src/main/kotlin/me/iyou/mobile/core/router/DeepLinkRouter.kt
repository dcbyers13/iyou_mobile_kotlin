package me.iyou.mobile.core.router

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.iyou.mobile.core.domain.models.AirlockInvite
import me.iyou.mobile.core.domain.models.AuthChallenge
import me.iyou.mobile.core.domain.models.CredentialImportProposal
import me.iyou.mobile.core.domain.models.CredentialPresentationRequest
import me.iyou.mobile.core.domain.models.EnclaveError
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
    data class UnrecognizedRoute(val uriString: String) : ParsedRoute()
}

class DeepLinkRouter {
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
                val relayStr = queryParams["relay"] ?: "wss://relay.iyou.me"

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

        if (scheme == "iyoupair" || (scheme == "iyouauth" && host == "pair")) {
            return ParsedRoute.PairingRoute(payload = uriString)
        }

        // 3. Custom Scheme: iyouauth://sign?ch=<uuid>&url=<origin>&next=<base64>
        if (scheme == "iyouauth") {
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

            var nextUrl: URI? = null
            queryParams["next"]?.let { nextParam ->
                nextUrl = try {
                    val decodedBytes = Base64.getDecoder().decode(nextParam)
                    val decodedStr = String(decodedBytes, StandardCharsets.UTF_8)
                    URI.create(decodedStr)
                } catch (_: Exception) {
                    try {
                        URI.create(nextParam)
                    } catch (_: Exception) {
                        null
                    }
                }
            }

            val challenge = AuthChallenge(
                challengeId = challengeUuid,
                idpOrigin = originUri,
                nextUrl = nextUrl,
                createdAtEpochMs = System.currentTimeMillis(),
                ttlSeconds = 300.0
            )
            return ParsedRoute.AuthChallengeRoute(challenge)
        }

        // 4. One-Tap Public Contact QR / Deep Link:
        // iyoucontact://add?did={did}&pubkey={pubkey}&name={name}&level={level}&ver=1
        // Universal Link: https://chat.iyou.me/?add={did}&... or https://chat.iyou.me/add?...
        if (scheme == "iyoucontact" || (host == "chat.iyou.me" && (queryParams.containsKey("did") || queryParams.containsKey("add")))) {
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

    private fun validateOrigin(uri: URI) {
        val scheme = uri.scheme?.lowercase() ?: throw EnclaveError.InvalidOrigin("Missing URL scheme")
        if (scheme == "https") return

        if (scheme == "http") {
            val allowedHosts = listOf("127.0.0.1", "localhost", "10.0.2.2")
            val host = uri.host?.lowercase()
            if (host != null && allowedHosts.contains(host)) {
                return
            }
            throw EnclaveError.InvalidOrigin("HTTP origins are forbidden: $uri. HTTPS required.")
        }

        throw EnclaveError.InvalidOrigin("Unsupported scheme: $scheme")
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
