package me.iyou.mobile.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.crypto.MobilePairingSession
import me.iyou.mobile.core.crypto.SealedEnvelope
import me.iyou.mobile.core.domain.models.EnclaveError
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.time.Duration
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

interface PairingHandshakeService {
    suspend fun attemptRelayHandshake(
        relayUrl: String,
        frameId: String,
        session: MobilePairingSession,
        deviceDid: String,
        deviceName: String,
        verificationCode: String,
        timeoutSeconds: Double = 20.0,
        cryptoBridge: DidRustBridge
    ): SealedEnvelope
}

class DefaultPairingHandshakeService : PairingHandshakeService {

    companion object {
        /** Socket connect/send budget for publishing the kind: 24133 handshake event. */
        const val CONNECT_TIMEOUT_SECONDS: Double = 10.0

        /** Default sealed-envelope response wait after the EVENT is published. */
        const val DEFAULT_TIMEOUT_SECONDS: Double = 20.0

        /**
         * Canonical verification-code form shared by every pairing transport:
         * trimmed, hyphen separators removed, uppercased (6 characters).
         */
        fun normalizedVerificationCode(code: String): String =
            code.trim().replace("-", "").uppercase(Locale.US)
    }

    override suspend fun attemptRelayHandshake(
        relayUrl: String,
        frameId: String,
        session: MobilePairingSession,
        deviceDid: String,
        deviceName: String,
        verificationCode: String,
        timeoutSeconds: Double,
        cryptoBridge: DidRustBridge
    ): SealedEnvelope {
        // Defense-in-depth: normalize here so correctness never depends on
        // the caller (Rust FFI re-normalizes independently).
        val cleanCode = normalizedVerificationCode(verificationCode)
        if (cleanCode.length != 6) throw EnclaveError.InvalidPairingPin

        // Build the kind: 24133 relay event up front (crypto errors and the
        // normalized code surface before any socket work).
        val eventJson = cryptoBridge.buildPairingRelayEvent(
            frameId = frameId,
            mobileX25519PubHex = session.mobileX25519PubHex,
            deviceDid = deviceDid,
            deviceName = deviceName,
            verificationCode = cleanCode
        )

        // Split budget: a 10s socket connect/send phase, then a
        // `timeoutSeconds` (default 20s) sealed-response wait after the
        // EVENT is published. The connect/send deadline must never be
        // reused as the response window, which would drop the wait while
        // iyou_home seals and publishes back over VPN.
        val envelope = CompletableFuture<SealedEnvelope>()
        val frameBuffer = StringBuilder()
        val listener = object : WebSocket.Listener {
            override fun onOpen(webSocket: WebSocket) {
                webSocket.request(1)
            }

            override fun onText(
                webSocket: WebSocket,
                data: CharSequence,
                last: Boolean
            ): java.util.concurrent.CompletionStage<*> {
                frameBuffer.append(data)
                if (last) {
                    val text = frameBuffer.toString()
                    frameBuffer.clear()
                    if (text.contains("24133") && text.contains(frameId)) {
                        try {
                            envelope.complete(cryptoBridge.extractSealedEnvelopeFromRelayEvent(text))
                        } catch (_: Exception) {
                            // Not a sealed reply yet; keep waiting for the response window.
                        }
                    }
                }
                webSocket.request(1)
                return CompletableFuture.completedFuture(null)
            }

            override fun onError(webSocket: WebSocket, error: Throwable) {
                envelope.completeExceptionally(
                    EnclaveError.RelayUnreachable("Relay connect/send timed out after ${CONNECT_TIMEOUT_SECONDS}s")
                )
            }

            override fun onClose(
                webSocket: WebSocket,
                statusCode: Int,
                reason: String
            ): java.util.concurrent.CompletionStage<*> {
                envelope.completeExceptionally(
                    EnclaveError.RelayUnreachable("Relay connect/send timed out after ${CONNECT_TIMEOUT_SECONDS}s")
                )
                return CompletableFuture.completedFuture(null)
            }
        }

        val webSocket = withContext(Dispatchers.IO) {
            try {
                val client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis((CONNECT_TIMEOUT_SECONDS * 1000).toLong()))
                    .build()
                client.newWebSocketBuilder().buildAsync(URI.create(relayUrl), listener).join()
            } catch (_: Exception) {
                throw EnclaveError.RelayUnreachable(
                    "Relay connect/send timed out after ${CONNECT_TIMEOUT_SECONDS}s"
                )
            }
        }

        try {
            // Subscribe to the pair reply, then publish the handshake event:
            // ["REQ", "pair_<frameId>", {"kinds": [24133], "#d": [frameId]}]
            // followed by ["EVENT", event_json].
            val subId = "pair_$frameId"
            val reqMsg = "[\"REQ\",\"$subId\",{\"kinds\":[24133],\"#d\":[\"$frameId\"]}]"
            withContext(Dispatchers.IO) {
                webSocket.sendText(reqMsg, true).join()
                webSocket.sendText("[\"EVENT\",$eventJson]", true).join()
            }

            // Await iyou_home's sealed response within the response window.
            val timeoutMs = (timeoutSeconds * 1000).toLong().coerceAtLeast(100)
            try {
                return envelope.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                throw EnclaveError.RelayUnreachable(
                    "Relay pairing handshake timed out after ${formatTimeoutSeconds(timeoutSeconds)}s"
                )
            } catch (e: ExecutionException) {
                val cause = e.cause
                if (cause is EnclaveError) throw cause
                throw EnclaveError.RelayUnreachable(cause?.message ?: "Relay pairing handshake failed")
            }
        } finally {
            try {
                webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(1, TimeUnit.SECONDS)
            } catch (_: Exception) {
            }
        }
    }

    private fun formatTimeoutSeconds(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}

class DeterministicMockPairingHandshakeService(
    var mockEnvelope: SealedEnvelope = SealedEnvelope(
        frameId = "mock-frame",
        deviceDid = "did:key:z6MkDesktop",
        ivB64 = "dGVzdF9pdl8xMg==",
        ciphertextB64 = "dGVzdF9jdF8zMg=="
    ),
    var shouldFail: Boolean = false
) : PairingHandshakeService {
    override suspend fun attemptRelayHandshake(
        relayUrl: String,
        frameId: String,
        session: MobilePairingSession,
        deviceDid: String,
        deviceName: String,
        verificationCode: String,
        timeoutSeconds: Double,
        cryptoBridge: DidRustBridge
    ): SealedEnvelope {
        // Mock parity with the live service: normalize and reject non-6 codes
        // before any (simulated) network work.
        val cleanCode = DefaultPairingHandshakeService.normalizedVerificationCode(verificationCode)
        if (cleanCode.length != 6) throw EnclaveError.InvalidPairingPin
        if (shouldFail) {
            val label = if (timeoutSeconds == timeoutSeconds.toLong().toDouble()) {
                timeoutSeconds.toLong().toString()
            } else {
                timeoutSeconds.toString()
            }
            throw EnclaveError.RelayUnreachable("Relay pairing handshake timed out after ${label}s")
        }
        return mockEnvelope
    }
}
