package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.NostrEventSignRequest
import me.iyou.mobile.core.domain.state.DeepLinkAction
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStatus
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.network.HomeSyncFlushResult
import me.iyou.mobile.core.network.HomeSyncFlushService
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.router.ParsedRoute
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NostrEventSignTest {

    private data class BroadcastRecord(
        val eventJson: String,
        val relays: List<String>,
        val timeoutSeconds: Double
    )

    private class RecordingBroadcastFlushService(
        var shouldSucceed: Boolean = true
    ) : HomeSyncFlushService {
        val broadcasts = mutableListOf<BroadcastRecord>()

        override suspend fun flushOutbox(
            seed: SecureSeedBuffer,
            deviceDerivationIndex: Long,
            targetHomeDid: String,
            relayEndpoints: List<String>,
            timeoutSeconds: Double
        ): HomeSyncFlushResult = HomeSyncFlushResult(
            flushedCount = 0,
            remainingCount = 0,
            isOnlineSuccess = true,
            message = "Outbox empty"
        )

        override suspend fun generateOfflineSyncQrPayload(
            seed: SecureSeedBuffer,
            deviceDerivationIndex: Long,
            targetHomeDid: String
        ): String? = "iyouhome://sync?delta="

        override suspend fun broadcastEventAcrossRelays(
            eventJson: String,
            relayEndpoints: List<String>,
            timeoutSeconds: Double
        ): Boolean {
            broadcasts.add(BroadcastRecord(eventJson, relayEndpoints, timeoutSeconds))
            return shouldSucceed
        }
    }

    private fun tempFile(label: String): File =
        File.createTempFile("sign_event_${label}_${UUID.randomUUID().toString().take(8)}", ".json")
            .also { it.deleteOnExit() }

    private fun base64UrlEncode(text: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray(StandardCharsets.UTF_8))

    private fun makeStore(
        flushService: HomeSyncFlushService = RecordingBroadcastFlushService()
    ): EnclaveStore = EnclaveStore(
        seedStore = InMemorySeedStore(),
        cryptoBridge = DeterministicMockDidRustBridge(),
        personaCacheStore = FilePersonaCacheStore(tempFile("personas")),
        homeSyncOutboxStore = FileHomeSyncOutboxStore(tempFile("outbox")),
        preferencesStore = InMemoryEnclavePreferencesStore(),
        homeSyncFlushService = flushService
    )

    @Test
    fun testDeepLinkRouterParsesSignEventUri(): Unit {
        val unsignedJson = """{"kind":1112,"created_at":1765400500,"tags":[["e","prop-99"],["t","iyou-vote"]],"content":"aye"}"""
        val encoded = base64UrlEncode(unsignedJson)
        val uri = "iyouauth://sign-event?event=$encoded&return_url=https%3A%2F%2Fpoly.iyou.me%2Fvotes%3Ftab%3Dactive&relay=wss%3A%2F%2Frelay.iyou.me"

        val route = DeepLinkRouter().parse(uri)
        assertTrue(route is ParsedRoute.SignEventRoute)
        val request = route.request

        assertEquals(1112, request.kind)
        assertEquals("Kind 1112 · Governance Vote", request.kindDisplayTitle)
        assertEquals(1765400500L, request.createdAt)
        assertEquals("aye", request.content)
        assertEquals(listOf(listOf("e", "prop-99"), listOf("t", "iyou-vote")), request.tags)
        assertEquals("https://poly.iyou.me/votes?tab=active", request.returnUrl?.toString())
        assertEquals("wss://relay.iyou.me", request.relayUrl?.toString())

        val appended = request.returnUrlAppendingSignedEventId("deadbeef1234")
        assertNotNull(appended)
        assertTrue(appended.toString().contains("tab=active"))
        assertTrue(appended.toString().contains("signed_event_id=deadbeef1234"))
    }

    @Test
    fun testDeepLinkRouterRejectsMalformedOrInsecureSignEventUris(): Unit {
        val router = DeepLinkRouter()

        val missingKind = base64UrlEncode("""{"content":"hello"}""")
        assertFailsWith<EnclaveError.InvalidChallengeUri> {
            router.parse("iyouauth://sign-event?event=$missingKind")
        }

        val validEvent = base64UrlEncode("""{"kind":1,"content":"hello"}""")
        assertFailsWith<EnclaveError.InvalidOrigin> {
            router.parse("iyouauth://sign-event?event=$validEvent&return_url=http%3A%2F%2Fevil.example.com%2Fcb")
        }

        assertFailsWith<EnclaveError.InvalidOrigin> {
            router.parse("iyouauth://sign-event?event=$validEvent&relay=http%3A%2F%2Fevil.example.com")
        }
    }

    @Test
    fun testInlineUnlockSignPublishAndReturnUrlCallback(): Unit = runBlocking {
        val broadcaster = RecordingBroadcastFlushService()
        val store = makeStore(flushService = broadcaster)
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        // Lock enclave to verify inline biometric unlock during approval
        store.dispatch(EnclaveIntent.LockNow)
        assertTrue(store.getState().isLocked)

        val unsignedJson = """{"kind":1,"created_at":1765400600,"tags":[["t","iyou"]],"content":"Hello from iyou mobile!"}"""
        val encoded = base64UrlEncode(unsignedJson)
        val uri = "iyouauth://sign-event?event=$encoded&return_url=https%3A%2F%2Fsocial.iyou.me%2Fcompose&relay=wss%3A%2F%2Frelay.iyou.me"

        store.dispatch(EnclaveIntent.HandleScannedUri(uri))
        var state = store.getState()
        val pending = state.pendingEventSignRequest
        assertNotNull(pending)
        assertEquals(1, pending.kind)
        assertEquals("Kind 1 · Social Note", pending.kindDisplayTitle)

        val l1 = state.availablePersonas.first { it.isPublicPersona }
        store.dispatch(EnclaveIntent.ApproveEventSign(pending, l1))

        state = store.getState()
        assertNull(state.error)
        assertTrue(state.isUnlocked)
        assertNull(state.pendingEventSignRequest)

        val result = state.lastSignedEventResult
        assertNotNull(result)
        assertTrue(result.publishedToRelay)
        assertEquals(64, result.signedEventId.length)

        val signedObj = Json.parseToJsonElement(result.signedEventJson).jsonObject
        assertEquals(result.signedEventId, signedObj["id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(l1.nostrPubkeyHex, signedObj["pubkey"]?.jsonPrimitive?.contentOrNull)
        assertEquals(128, signedObj["sig"]?.jsonPrimitive?.contentOrNull?.length)
        assertEquals(1, signedObj["kind"]?.jsonPrimitive?.intOrNull)
        assertEquals("Hello from iyou mobile!", signedObj["content"]?.jsonPrimitive?.contentOrNull)
        assertEquals(
            "https://social.iyou.me/compose?signed_event_id=${result.signedEventId}",
            result.returnUrl?.toString()
        )

        assertEquals(1, broadcaster.broadcasts.size)
        assertEquals(listOf("wss://relay.iyou.me"), broadcaster.broadcasts[0].relays)
        assertEquals(4.0, broadcaster.broadcasts[0].timeoutSeconds)
        assertEquals(result.signedEventJson, broadcaster.broadcasts[0].eventJson)
    }

    @Test
    fun testLevel0AnchorAndArchivedPersonaStrictlyRejectedForEventSigning(): Unit = runBlocking {
        val broadcaster = RecordingBroadcastFlushService()
        val store = makeStore(flushService = broadcaster)
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        val seed = store.sessionManager.getUnlockedSeed()
        val l0 = store.cryptoBridge.derivePersona(seed, 0)
        val unsignedJson = """{"kind":30078,"content":"{\"key\":\"val\"}"}"""

        // Direct bridge rejects derivationIndex == 0 with RootAnchorRestricted
        assertFailsWith<EnclaveError.RootAnchorRestricted> {
            store.cryptoBridge.signNostrEvent(seed, 0L, unsignedJson)
        }

        // EnclaveStore rejects Level 0 persona and never broadcasts
        val req = NostrEventSignRequest(
            kind = 30078,
            content = """{"key":"val"}""",
            unsignedEventJson = unsignedJson,
            rawUri = "iyouauth://sign-event?event=test"
        )
        store.dispatch(EnclaveIntent.ApproveEventSign(req, l0))
        var state = store.getState()
        assertEquals(EnclaveError.RootAnchorRestricted, state.error)
        assertNull(state.lastSignedEventResult)
        assertTrue(broadcaster.broadcasts.isEmpty())

        // Archived L2 persona is also rejected
        val l2 = state.availablePersonas.first { it.index == 2L }
        store.dispatch(EnclaveIntent.ArchivePersona(l2.didKey))
        val archivedL2 = store.getState().availablePersonas.first { it.index == 2L }
        store.dispatch(EnclaveIntent.ApproveEventSign(req, archivedL2))
        state = store.getState()
        assertNotNull(state.error)
        assertNull(state.lastSignedEventResult)
        assertTrue(broadcaster.broadcasts.isEmpty())
    }

    @Test
    fun testUninitializedSignEventDeepLinkStashedAndAutoResumedAfterSetup(): Unit = runBlocking {
        val store = makeStore()
        store.dispatch(EnclaveIntent.Bootstrap)
        assertEquals(EnclaveStatus.Uninitialized, store.getState().status)

        val unsignedJson = """{"kind":30078,"content":"app-prefs"}"""
        val encoded = base64UrlEncode(unsignedJson)
        val uri = "iyouauth://sign-event?event=$encoded&return_url=https%3A%2F%2Fapp.iyou.me%2Fdone"

        store.dispatch(EnclaveIntent.HandleScannedUri(uri))
        var state = store.getState()
        assertNull(state.pendingEventSignRequest)
        assertNull(state.error)
        val stashed = state.pendingPostOnboardingDeepLink
        assertTrue(stashed is DeepLinkAction.SignEventAction)
        assertEquals(30078, stashed.request.kind)
        assertEquals("app-prefs", stashed.request.content)

        // Creating the enclave auto-resumes the stashed sign-event request
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        state = store.getState()
        assertNull(state.pendingPostOnboardingDeepLink)
        val resumed = state.pendingEventSignRequest
        assertNotNull(resumed)
        assertEquals(30078, resumed.kind)
        assertEquals("app-prefs", resumed.content)
        assertEquals("https://app.iyou.me/done", resumed.returnUrl?.toString())
    }
}
