package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.ManifestSyncPayload
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.crypto.PairingManifestPersona
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.PendingSyncItem
import me.iyou.mobile.core.domain.models.Persona
import me.iyou.mobile.core.domain.models.SyncItemKind
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.network.DefaultHomeSyncFlushService
import me.iyou.mobile.core.network.HomeSyncFlushResult
import me.iyou.mobile.core.network.HomeSyncFlushService
import me.iyou.mobile.core.network.ManifestPullOutcome
import me.iyou.mobile.core.network.SyncDeltaAckVerdict
import me.iyou.mobile.core.network.SyncDeltaDeliveryOutcome
import me.iyou.mobile.core.network.SyncDeltaRelaySender
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.router.ParsedRoute
import me.iyou.mobile.core.storage.FileHomeSyncOutboxStore
import me.iyou.mobile.core.storage.FilePersonaCacheStore
import me.iyou.mobile.core.storage.InMemoryEnclavePreferencesStore
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase2ManifestSyncTest {

    /** Configurable flush-service double for EnclaveStore push+pull tests. */
    private class StubFlushService(
        var flushResult: HomeSyncFlushResult,
        var pullOutcome: ManifestPullOutcome,
        var throwOnFlush: Boolean = false
    ) : HomeSyncFlushService {
        var flushCallCount: Int = 0
        var pullCallCount: Int = 0
        var lastFlushTimeoutSeconds: Double? = null
        var lastPullTimeoutSeconds: Double? = null

        override suspend fun flushOutbox(
            seed: SecureSeedBuffer,
            deviceDerivationIndex: Long,
            targetHomeDid: String,
            relayEndpoints: List<String>,
            timeoutSeconds: Double
        ): HomeSyncFlushResult {
            flushCallCount += 1
            lastFlushTimeoutSeconds = timeoutSeconds
            if (throwOnFlush) throw EnclaveError.RelayUnreachable("stub push failure")
            return flushResult
        }

        override suspend fun generateOfflineSyncQrPayload(
            seed: SecureSeedBuffer,
            deviceDerivationIndex: Long,
            targetHomeDid: String
        ): String? = "iyouhome://sync?delta="

        override suspend fun broadcastEventAcrossRelays(
            eventJson: String,
            relayEndpoints: List<String>,
            timeoutSeconds: Double
        ): Boolean = true

        override suspend fun pullLatestManifestSync(
            seed: SecureSeedBuffer,
            deviceDid: String,
            relayEndpoints: List<String>,
            timeoutSeconds: Double
        ): ManifestPullOutcome {
            pullCallCount += 1
            lastPullTimeoutSeconds = timeoutSeconds
            return pullOutcome
        }
    }

    private fun tempFile(label: String): File =
        File.createTempFile("phase2_${label}_${UUID.randomUUID().toString().take(8)}", ".json")
            .also { it.deleteOnExit() }

    private fun makeStore(
        flushService: HomeSyncFlushService? = null
    ): Triple<EnclaveStore, FilePersonaCacheStore, FileHomeSyncOutboxStore> {
        val personaCache = FilePersonaCacheStore(tempFile("personas"))
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox"))
        val bridge = DeterministicMockDidRustBridge()
        val store = EnclaveStore(
            seedStore = InMemorySeedStore(),
            cryptoBridge = bridge,
            personaCacheStore = personaCache,
            homeSyncOutboxStore = outbox,
            preferencesStore = InMemoryEnclavePreferencesStore(),
            homeSyncFlushService = flushService ?: DefaultHomeSyncFlushService(outbox, bridge)
        )
        return Triple(store, personaCache, outbox)
    }

    /**
     * Pairs the store with a desktop home DID against its existing root seed
     * (same-root manifest, so cached personas survive), so the push leg of
     * `Sync Now` is attempted instead of cleanly skipped.
     */
    private suspend fun pairExistingStore(
        store: EnclaveStore,
        homeDid: String = "did:key:z6MkDesktopHome"
    ) {
        val seed = store.sessionManager.getUnlockedSeed()
        store.dispatch(
            EnclaveIntent.ImportManifest(
                manifest = PairedVaultManifest(rootSeed = seed.copyBytes(), personas = emptyList()),
                pairedHomeDeviceDid = homeDid
            )
        )
    }

    private fun manifestPersona(
        profileId: String,
        name: String,
        index: Long,
        handle: String? = null,
        didKey: String? = null
    ) = PairingManifestPersona(
        profileId = profileId,
        name = name,
        level = 2,
        derivationIndex = index,
        active = false,
        handle = handle,
        nip05 = handle?.let { "$it@iyou.me" },
        didKey = didKey,
        nostrPubkeyHex = null
    )

    /** Seeds a store whose cache holds `[1, 2m]` where `2m` is the mobile-created tentative burner. */
    private suspend fun seedTentativeMobileBurner(
        store: EnclaveStore,
        cache: FilePersonaCacheStore,
        bridge: DeterministicMockDidRustBridge
    ): Persona {
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        val seed = store.sessionManager.getUnlockedSeed()
        val l1 = bridge.derivePersona(seed, 1)
        val l2Derived = bridge.derivePersona(seed, 2)
        val tentative = Persona(
            level = 2,
            index = 2,
            didKey = l2Derived.didKey,
            label = "Mobile Burner",
            nostrPubkeyHex = l2Derived.nostrPubkeyHex,
            handle = "mobileburner",
            nip05 = "mobileburner@iyou.me",
            profileId = "burner-uuid-m"
        )
        cache.saveCachedPersonas(
            listOf(
                Persona(level = 1, index = 1, didKey = l1.didKey, label = l1.label, active = true),
                tentative
            )
        )
        return tentative
    }

    @Test
    fun testStrictRelayOkVerdict() {
        val id = "abc123eventid"
        assertEquals(true, DefaultHomeSyncFlushService.relayOkVerdict("""["OK","$id",true,""]""", id))
        assertEquals(false, DefaultHomeSyncFlushService.relayOkVerdict("""["OK","$id",false,"rate-limited: slow down"]""", id))
        assertNull(DefaultHomeSyncFlushService.relayOkVerdict("""["OK","other-id",true,""]""", id))
        assertNull(DefaultHomeSyncFlushService.relayOkVerdict("""["NOTICE","ok true"]""", id))
        assertNull(DefaultHomeSyncFlushService.relayOkVerdict("OK true", id))
        assertNull(DefaultHomeSyncFlushService.relayOkVerdict("""["OK","$id","true",""]""", id))
    }

    @Test
    fun testPersonaUpdateWireCompatibility() {
        val item = PendingSyncItem.personaUpdate(
            derivationIndex = 4,
            level = 2,
            did = "did:key:z6MkBurner4",
            label = "Gaming",
            handle = "gaming",
            profileId = "burner-uuid-1"
        )
        val json = Json.parseToJsonElement(item.payloadJson).jsonObject
        assertEquals("burner-uuid-1", json["profile_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(false, json["active"]?.jsonPrimitive?.boolean)
        assertEquals("Gaming", json["name"]?.jsonPrimitive?.contentOrNull)
        assertEquals("Gaming", json["display_name"]?.jsonPrimitive?.contentOrNull)
        assertEquals("gaming", json["handle"]?.jsonPrimitive?.contentOrNull)
        assertEquals("gaming@iyou.me", json["nip05"]?.jsonPrimitive?.contentOrNull)
        assertEquals(4L, json["derivation_index"]?.jsonPrimitive?.long)
    }

    @Test
    fun testProfileIdPersistence() = runBlocking {
        val cache = FilePersonaCacheStore(tempFile("personas"))
        val burner = Persona(
            level = 2, index = 4, didKey = "did:key:z6MkBurner4", label = "Gaming",
            handle = "gaming", nip05 = "gaming@iyou.me", profileId = "burner-uuid-stable"
        )
        val primary = Persona(level = 1, index = 1, didKey = "did:key:z6MkPrimary", label = "Main", active = true)
        cache.saveCachedPersonas(listOf(primary, burner))

        val reloaded = cache.loadCachedPersonas()
        assertEquals("burner-uuid-stable", reloaded.first { it.index == 4L }.profileId)
        assertEquals("primary", reloaded.first { it.index == 1L }.profileId)
        assertEquals("anchor", Persona(level = 0, index = 0, didKey = "did:key:z6MkRoot", label = "Root").profileId)
    }

    @Test
    fun testFullManifestReindexConvergence() = runBlocking {
        val (store, cache, _) = makeStore()
        val bridge = DeterministicMockDidRustBridge()
        seedTentativeMobileBurner(store, cache, bridge)

        store.dispatch(
            EnclaveIntent.RefreshPersonasFromManifest(
                listOf(
                    manifestPersona(profileId = "primary", name = "Main", index = 1),
                    manifestPersona(profileId = "desktop-uuid-2", name = "Desktop Two", index = 2, handle = "desktwo"),
                    manifestPersona(profileId = "desktop-uuid-3", name = "Desktop Three", index = 3, handle = "deskthree"),
                    manifestPersona(profileId = "burner-uuid-m", name = "Mobile Burner", index = 4, handle = "mobileburner")
                )
            )
        )

        val state = store.getState()
        assertEquals(listOf(1L, 2L, 3L, 4L), state.availablePersonas.map { it.index })
        assertEquals("desktop-uuid-2", state.availablePersonas.first { it.index == 2L }.profileId)
        assertEquals("burner-uuid-m", state.availablePersonas.first { it.index == 4L }.profileId)
        assertEquals("mobileburner", state.availablePersonas.first { it.index == 4L }.handle)
        assertEquals("mobileburner@iyou.me", state.availablePersonas.first { it.index == 4L }.nip05)
        assertEquals(1, state.availablePersonas.count { it.profileId == "burner-uuid-m" })
    }

    @Test
    fun testIncrementalReindexConvergence() = runBlocking {
        val (store, cache, _) = makeStore()
        val bridge = DeterministicMockDidRustBridge()
        seedTentativeMobileBurner(store, cache, bridge)

        store.dispatch(
            EnclaveIntent.RefreshPersonasFromManifest(
                listOf(manifestPersona(profileId = "burner-uuid-m", name = "Mobile Burner", index = 4, handle = "mobileburner"))
            )
        )

        val state = store.getState()
        assertEquals(listOf(1L, 4L), state.availablePersonas.map { it.index })
        assertEquals("burner-uuid-m", state.availablePersonas.first { it.index == 4L }.profileId)
    }

    @Test
    fun testRemovedProfileIds() = runBlocking {
        val (store, cache, _) = makeStore()
        val bridge = DeterministicMockDidRustBridge()
        seedTentativeMobileBurner(store, cache, bridge)

        store.dispatch(
            EnclaveIntent.RefreshPersonasFromManifest(
                emptyList(),
                removedProfileIds = listOf("burner-uuid-m", "primary", "anchor")
            )
        )

        assertEquals(listOf(1L), store.getState().availablePersonas.map { it.index })
    }

    @Test
    fun testLockedSeedRefreshRetainsViaDidKey() = runBlocking {
        val (store, cache, _) = makeStore()
        val bridge = DeterministicMockDidRustBridge()
        seedTentativeMobileBurner(store, cache, bridge)
        store.dispatch(EnclaveIntent.LockNow)

        store.dispatch(
            EnclaveIntent.RefreshPersonasFromManifest(
                listOf(
                    manifestPersona(
                        profileId = "desktop-uuid-9", name = "Locked Burner", index = 9,
                        handle = "lockedburner", didKey = "did:key:z6MkManifestLocked9"
                    )
                )
            )
        )

        val retained = store.getState().availablePersonas.first { it.index == 9L }
        assertEquals("did:key:z6MkManifestLocked9", retained.didKey)
        assertEquals("desktop-uuid-9", retained.profileId)
        assertEquals("lockedburner", retained.handle)
    }

    @Test
    fun testFailedPushDoesNotAdvanceLastSyncedAt() = runBlocking {
        val stub = StubFlushService(
            flushResult = HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = 1,
                isOnlineSuccess = false,
                message = "Failed to sync 1 mutation(s)"
            ),
            pullOutcome = ManifestPullOutcome.NoManifest
        )
        val (store, _, _) = makeStore(flushService = stub)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        pairExistingStore(store)

        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)

        val state = store.getState()
        assertNull(state.lastSyncedAt)
        assertTrue(state.statusMessage?.contains("partial sync") == true)
        assertEquals(1, stub.flushCallCount)
        assertEquals(1, stub.pullCallCount)
        assertEquals(12.0, stub.lastFlushTimeoutSeconds)
        assertEquals(12.0, stub.lastPullTimeoutSeconds)
    }

    @Test
    fun testSuccessfulPushPullAdvancesLastSyncedAt() = runBlocking {
        val pulled = manifestPersona(profileId = "desktop-uuid-5", name = "Pulled Burner", index = 5, handle = "pulledfive")
        val stub = StubFlushService(
            flushResult = HomeSyncFlushResult(
                flushedCount = 1,
                remainingCount = 0,
                isOnlineSuccess = true,
                message = "Synchronized 1 delta(s) via Nostr relay."
            ),
            pullOutcome = ManifestPullOutcome.Applied(
                ManifestSyncPayload(ver = 1, exportedAt = 1765400000, personas = listOf(pulled), removedProfileIds = emptyList())
            )
        )
        val (store, _, _) = makeStore(flushService = stub)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        pairExistingStore(store)

        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)

        val state = store.getState()
        assertNotNull(state.lastSyncedAt)
        assertEquals("desktop-uuid-5", state.availablePersonas.first { it.index == 5L }.profileId)
        assertTrue(state.statusMessage?.contains("pulled manifest") == true)
        assertEquals(1, stub.flushCallCount)
        assertEquals(12.0, stub.lastFlushTimeoutSeconds)
        assertEquals(12.0, stub.lastPullTimeoutSeconds)
    }

    @Test
    fun testManifestSyncQrRoute() = runBlocking {
        val (store, _, _) = makeStore()
        store.dispatch(EnclaveIntent.CreateNewEnclave)

        val payloadJson = """{"ver":1,"exported_at":1765400000,"personas":[{"profile_id":"burner-qr-1","name":"QR Burner","level":2,"derivation_index":6,"active":false,"handle":"qrburner","nip05":"qrburner@iyou.me"}],"removed_profile_ids":[]}"""
        val envelopeJson = """{"ver":1,"device_did":"did:key:z6MkDevice","exported_at":1765400000,"nonce_b64":"AAAAAAAAAAAAAAAA","ciphertext_b64":"${Base64.getEncoder().encodeToString(payloadJson.toByteArray())}"}"""
        val payloadB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(envelopeJson.toByteArray())
        val uri = "iyouhome://manifest-sync?payload=$payloadB64"

        val route = DeepLinkRouter().parse(uri)
        assertTrue(route is ParsedRoute.ManifestSyncRoute)
        assertEquals(payloadB64, route.payload)

        store.dispatch(EnclaveIntent.HandleScannedUri(uri))

        val state = store.getState()
        assertEquals("burner-qr-1", state.availablePersonas.first { it.index == 6L }.profileId)
        assertEquals("qrburner", state.availablePersonas.first { it.index == 6L }.handle)
    }

    @Test
    fun testMockDecryptManifestSyncRoundTripAndGarbageRejection() {
        val bridge = DeterministicMockDidRustBridge()
        val payloadJson = """{"ver":1,"exported_at":1765400000,"personas":[{"profile_id":"burner-live-1","name":"Live Burner","level":2,"derivation_index":4,"active":false,"handle":"liveburner","nip05":"liveburner@iyou.me","did_key":"did:key:z6MkLive4","nostr_pubkey_hex":"AB12"}],"removed_profile_ids":["ghost-1"],"home_device_did":" did:key:z6MkDesktopHomeNode "}"""
        val envelopeJson = """{"ver":1,"device_did":"did:key:z6MkDeviceRoundTrip","exported_at":1765400000,"nonce_b64":"AAAAAAAAAAAAAAAA","ciphertext_b64":"${Base64.getEncoder().encodeToString(payloadJson.toByteArray())}"}"""
        val seedBuffer = SecureSeedBuffer(ByteArray(32) { (it * 11 + 5).toByte() })

        val payload = bridge.decryptManifestSync(seedBuffer, envelopeJson)
        assertEquals(1L, payload.ver)
        assertEquals(1765400000L, payload.exportedAt)
        assertEquals(1, payload.personas.size)
        assertEquals("burner-live-1", payload.personas[0].profileId)
        assertEquals(4L, payload.personas[0].derivationIndex)
        assertEquals("did:key:z6MkLive4", payload.personas[0].didKey)
        assertEquals("ab12", payload.personas[0].nostrPubkeyHex)
        assertEquals(listOf("ghost-1"), payload.removedProfileIds)
        assertEquals("did:key:z6MkDesktopHomeNode", payload.homeDeviceDid)

        // Real AES-256-GCM wrong-AAD rejection is covered by the Rust
        // `test_decrypt_manifest_sync_round_trip_and_wrong_aad_rejection` cargo test;
        // the mock must still fail closed on garbage envelopes.
        assertFailsWith<EnclaveError.PairingDecryptionFailed> {
            bridge.decryptManifestSync(seedBuffer, """{"not":"json"}""")
        }
    }

    @Test
    fun testFlushWireFormatAndRetentionWithUnreachableRelay() = runBlocking {
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox"))
        val bridge = DeterministicMockDidRustBridge()
        val service = DefaultHomeSyncFlushService(outbox, bridge)
        val item = PendingSyncItem.personaUpdate(
            derivationIndex = 4,
            level = 2,
            did = "did:key:z6MkBurner4",
            label = "Gaming",
            handle = "gaming",
            profileId = "burner-uuid-1"
        )
        outbox.enqueueItem(item)

        val result = service.flushOutbox(
            seed = SecureSeedBuffer(bridge.generateRootSeed()),
            deviceDerivationIndex = 1L,
            relayEndpoints = listOf("ws://127.0.0.1:1"),
            timeoutSeconds = 1.0
        )

        // No strict ["OK", id, true] acknowledgement: item retained, nothing flushed.
        assertEquals(0, result.flushedCount)
        assertEquals(1, result.remainingCount)
        assertEquals(1, outbox.listPendingItems().size)
        assertTrue(result.offlinePayloadUri!!.startsWith("iyouhome://sync?delta="))

        // Offline QR carries iyou_home's exact PendingSyncItem content shape.
        val delta = result.offlinePayloadUri!!.substringAfter("delta=").substringBefore("&target=")
        val bundleJson = String(Base64.getUrlDecoder().decode(delta), Charsets.UTF_8)
        val content = Json.parseToJsonElement(bundleJson).jsonArray[0].jsonObject
        assertEquals(item.id, content["item_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("sync_delta", content["type"]?.jsonPrimitive?.contentOrNull)
        assertEquals("batch", content["item_type"]?.jsonPrimitive?.contentOrNull)
        assertTrue(!content["device_did"]?.jsonPrimitive?.contentOrNull.isNullOrEmpty())
        assertTrue(!content["signature"]?.jsonPrimitive?.contentOrNull.isNullOrEmpty())
        assertEquals(item.createdAtEpoch, content["timestamp"]?.jsonPrimitive?.long)
        val payload = content["payload"]!!.jsonObject
        assertEquals("burner-uuid-1", payload["personas"]!!.jsonArray[0].jsonObject["profile_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(0, payload["contacts"]!!.jsonArray.size)
        assertEquals(SyncItemKind.PERSONA_UPDATE, item.kind)
    }

    /** Records outbox items observed during flushOutbox and returns configurable manifest pulls. */
    private class RecordingMergeFlushService(
        private val outboxStore: FileHomeSyncOutboxStore,
        var pullOutcomeProvider: (flushCount: Int, pushedProfileIds: List<String>) -> ManifestPullOutcome
    ) : HomeSyncFlushService {
        var flushCalls: Int = 0
        val pushedProfileIds = mutableListOf<String>()

        override suspend fun flushOutbox(
            seed: SecureSeedBuffer,
            deviceDerivationIndex: Long,
            targetHomeDid: String,
            relayEndpoints: List<String>,
            timeoutSeconds: Double
        ): HomeSyncFlushResult {
            flushCalls += 1
            val pending = outboxStore.listPendingItems()
            for (item in pending) {
                if (item.kind == SyncItemKind.PERSONA_UPDATE) {
                    val pid = Json.parseToJsonElement(item.payloadJson)
                        .jsonObject["profile_id"]?.jsonPrimitive?.contentOrNull
                    if (pid != null) pushedProfileIds.add(pid)
                }
                outboxStore.markItemDelivered(item.id)
            }
            return HomeSyncFlushResult(
                flushedCount = pending.size,
                remainingCount = 0,
                isOnlineSuccess = true,
                message = "Synchronized ${pending.size} delta(s) via Nostr relay."
            )
        }

        override suspend fun generateOfflineSyncQrPayload(
            seed: SecureSeedBuffer,
            deviceDerivationIndex: Long,
            targetHomeDid: String
        ): String? = "iyouhome://sync?delta="

        override suspend fun broadcastEventAcrossRelays(
            eventJson: String,
            relayEndpoints: List<String>,
            timeoutSeconds: Double
        ): Boolean = true

        override suspend fun pullLatestManifestSync(
            seed: SecureSeedBuffer,
            deviceDid: String,
            relayEndpoints: List<String>,
            timeoutSeconds: Double
        ): ManifestPullOutcome = pullOutcomeProvider(flushCalls, pushedProfileIds.toList())
    }

    /** Seeds a paired store holding `[1 (primary), 2m (profileId = "mob-1")]`. */
    private suspend fun seedPairedLocalMobileBurner(
        outbox: FileHomeSyncOutboxStore,
        flushService: HomeSyncFlushService,
        extraBurners: List<Triple<Long, String, String>> = listOf(Triple(2L, "mob-1", "Mobile Burner"))
    ): Triple<EnclaveStore, FilePersonaCacheStore, ByteArray> {
        val personaCache = FilePersonaCacheStore(tempFile("personas_merge"))
        val bridge = DeterministicMockDidRustBridge()
        val prefs = InMemoryEnclavePreferencesStore()
        val store = EnclaveStore(
            seedStore = InMemorySeedStore(),
            cryptoBridge = bridge,
            personaCacheStore = personaCache,
            homeSyncOutboxStore = outbox,
            preferencesStore = prefs,
            homeSyncFlushService = flushService
        )
        val rootSeed = bridge.generateRootSeed()
        val initialPersonas = listOf(
            PairingManifestPersona(
                profileId = "primary",
                name = "Public Persona",
                level = 1,
                derivationIndex = 1,
                active = true
            )
        ) + extraBurners.map { (idx, pid, label) ->
            PairingManifestPersona(
                profileId = pid,
                name = label,
                level = 2,
                derivationIndex = idx,
                active = false,
                handle = pid.replace("-", "_"),
                nip05 = "${pid.replace("-", "_")}@iyou.me"
            )
        }
        store.dispatch(
            EnclaveIntent.ImportManifest(
                manifest = PairedVaultManifest(rootSeed = rootSeed, personas = initialPersonas),
                pairedHomeDeviceDid = "did:key:z6MkDesktopHome"
            )
        )
        return Triple(store, personaCache, rootSeed)
    }

    @Test
    fun testNonDestructiveReconcilePreservesCollidingLocalBurnerInPendingMergeCandidates() = runBlocking {
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox_nondestructive"))
        val desktopManifest = listOf(
            PairingManifestPersona(profileId = "primary", name = "Public Persona", level = 1, derivationIndex = 1, active = true),
            manifestPersona(profileId = "desk-1", name = "Desk One", index = 2, handle = "deskone"),
            manifestPersona(profileId = "desk-2", name = "Desk Two", index = 3, handle = "desktwo")
        )
        val service = RecordingMergeFlushService(outbox) { _, _ ->
            ManifestPullOutcome.Applied(
                ManifestSyncPayload(ver = 1, exportedAt = 1765400100, personas = desktopManifest, removedProfileIds = emptyList())
            )
        }
        val (store, cache, _) = seedPairedLocalMobileBurner(outbox, service)

        // Sync Now pulls desktop manifest [1, 2d ("desk-1"), 3d ("desk-2")] while local has [1, 2m ("mob-1")].
        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)

        val state = store.getState()
        // "mob-1" MUST be preserved in pendingMergeCandidates without being overwritten by "desk-1".
        assertEquals(listOf("mob-1"), state.pendingMergeCandidates.map { it.profileId })
        assertEquals("Mobile Burner", state.pendingMergeCandidates.first().label)
        assertEquals("mob_1", state.pendingMergeCandidates.first().handle)
        assertTrue(state.pendingMergeCandidates.none { it.isRootAnchor || it.index == 0L || it.level == 0 })

        // Desktop personas [1, 2d, 3d] are adopted AND "mob-1" is preserved in cache.
        val cachedProfileIds = cache.loadCachedPersonas().map { it.profileId }
        assertTrue("primary" in cachedProfileIds)
        assertTrue("desk-1" in cachedProfileIds)
        assertTrue("desk-2" in cachedProfileIds)
        assertTrue("mob-1" in cachedProfileIds)
        assertEquals("desk-1", state.availablePersonas.first { it.index == 2L }.profileId)
    }

    @Test
    fun testConfirmPersonaMergeEnqueuesAndConvergesToThreeBurnersWithZeroDuplicates() = runBlocking {
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox_confirm_merge"))
        val initialDesktopManifest = listOf(
            PairingManifestPersona(profileId = "primary", name = "Public Persona", level = 1, derivationIndex = 1, active = true),
            manifestPersona(profileId = "desk-1", name = "Desk One", index = 2, handle = "deskone"),
            manifestPersona(profileId = "desk-2", name = "Desk Two", index = 3, handle = "desktwo")
        )
        val unifiedDesktopManifest = initialDesktopManifest + listOf(
            manifestPersona(profileId = "mob-1", name = "Mobile Burner", index = 4, handle = "mob_1")
        )
        val service = RecordingMergeFlushService(outbox) { _, pushedIds ->
            val manifest = if ("mob-1" in pushedIds) unifiedDesktopManifest else initialDesktopManifest
            ManifestPullOutcome.Applied(
                ManifestSyncPayload(ver = 1, exportedAt = 1765400200, personas = manifest, removedProfileIds = emptyList())
            )
        }
        val (store, cache, _) = seedPairedLocalMobileBurner(outbox, service)

        // 1. Initial Sync Now detects colliding local burner "mob-1".
        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)
        assertEquals(listOf("mob-1"), store.getState().pendingMergeCandidates.map { it.profileId })
        assertTrue(service.pushedProfileIds.isEmpty())

        // Pre-seed a duplicate pending item for "mob-1" to also verify profileId deduplication.
        val mobCandidate = store.getState().pendingMergeCandidates.first()
        outbox.enqueuePersonaUpdate(mobCandidate)
        assertEquals(1, outbox.listPendingItems().size)

        // 2. Confirm merge with "mob-1": deduplicates outbox, pushes "mob-1" once, pulls [1, 2d, 3d, 4m].
        store.dispatch(EnclaveIntent.ConfirmPersonaMerge(setOf("mob-1")))

        val state = store.getState()
        assertEquals(listOf("mob-1"), service.pushedProfileIds)
        assertEquals(0, outbox.listPendingItems().size)
        assertTrue(state.pendingMergeCandidates.isEmpty())
        assertNotNull(state.lastSyncedAt)

        // Converged cleanly to [1, 2, 3, 4] -> all 3 burners (2, 3, 4) with zero duplicates.
        assertEquals(listOf(1L, 2L, 3L, 4L), state.availablePersonas.map { it.index })
        assertEquals(listOf("primary", "desk-1", "desk-2", "mob-1"), state.availablePersonas.map { it.profileId })
        assertEquals(1, state.availablePersonas.count { it.profileId == "mob-1" })
        assertEquals(3, state.availablePersonas.count { it.index >= 2L })
        assertEquals(listOf(1L, 2L, 3L, 4L), cache.loadCachedPersonas().map { it.index })
    }

    @Test
    fun testUncheckingCandidateRemovesItCleanlyWithoutPushingToDesktop() = runBlocking {
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox_uncheck"))
        val desktopManifest = listOf(
            PairingManifestPersona(profileId = "primary", name = "Public Persona", level = 1, derivationIndex = 1, active = true),
            manifestPersona(profileId = "desk-1", name = "Desk One", index = 2, handle = "deskone"),
            manifestPersona(profileId = "desk-2", name = "Desk Two", index = 3, handle = "desktwo")
        )
        val service = RecordingMergeFlushService(outbox) { _, _ ->
            ManifestPullOutcome.Applied(
                ManifestSyncPayload(ver = 1, exportedAt = 1765400300, personas = desktopManifest, removedProfileIds = emptyList())
            )
        }
        val (store, cache, _) = seedPairedLocalMobileBurner(outbox, service)

        // 1. Sync Now detects "mob-1" as a pending merge candidate.
        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)
        assertEquals(listOf("mob-1"), store.getState().pendingMergeCandidates.map { it.profileId })
        val flushCountAfterPull = service.flushCalls

        // Pre-seed a stale outbox delta for "mob-1" to verify unchecking also strips it before push.
        outbox.enqueuePersonaUpdate(store.getState().pendingMergeCandidates.first())

        // 2. Uncheck "mob-1" / Keep Desktop Only -> ConfirmPersonaMerge(emptySet()).
        store.dispatch(EnclaveIntent.ConfirmPersonaMerge(emptySet()))

        val state = store.getState()
        assertTrue(state.pendingMergeCandidates.isEmpty())
        assertEquals(flushCountAfterPull, service.flushCalls)
        assertTrue(service.pushedProfileIds.isEmpty())
        assertEquals(0, outbox.listPendingItems().size)
        assertEquals(listOf(1L, 2L, 3L), state.availablePersonas.map { it.index })
        assertEquals(listOf("primary", "desk-1", "desk-2"), state.availablePersonas.map { it.profileId })
        assertFalse(cache.loadCachedPersonas().any { it.profileId == "mob-1" })
    }

    @Test
    fun testImportManifestPopulatesPendingMergeCandidatesOnSameRootAndDismissPreservesLocal() = runBlocking {
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox_import_merge"))
        val service = RecordingMergeFlushService(outbox) { _, _ -> ManifestPullOutcome.NoManifest }
        val (store, cache, rootSeed) = seedPairedLocalMobileBurner(outbox, service)

        // Re-import desktop manifest under the same root with colliding index 2 + index 3 + Level 0 (ignored).
        val desktopManifest = PairedVaultManifest(
            rootSeed = rootSeed,
            personas = listOf(
                PairingManifestPersona(profileId = "anchor", name = "Root Anchor", level = 0, derivationIndex = 0, active = false),
                PairingManifestPersona(profileId = "primary", name = "Public Persona", level = 1, derivationIndex = 1, active = true),
                manifestPersona(profileId = "desk-1", name = "Desk One", index = 2, handle = "deskone"),
                manifestPersona(profileId = "desk-2", name = "Desk Two", index = 3, handle = "desktwo")
            )
        )
        store.dispatch(
            EnclaveIntent.ImportManifest(
                manifest = desktopManifest,
                pairedHomeDeviceDid = "did:key:z6MkDesktopHome"
            )
        )

        var state = store.getState()
        assertEquals(listOf("mob-1"), state.pendingMergeCandidates.map { it.profileId })
        assertTrue(state.availablePersonas.none { it.isRootAnchor || it.index == 0L || it.level == 0 })

        // DismissPersonaMerge clears dialog state without destroying the local burner.
        store.dispatch(EnclaveIntent.DismissPersonaMerge)
        state = store.getState()
        assertTrue(state.pendingMergeCandidates.isEmpty())
        assertTrue(cache.loadCachedPersonas().any { it.profileId == "mob-1" })
    }

    @Test
    fun testPostReinstallSyncNowSelfHealsAndRestoresHomeDid() = runBlocking {
        val healed = manifestPersona(profileId = "desk-healed", name = "Healed Burner", index = 5, handle = "healedfive")
        val payload = ManifestSyncPayload(
            ver = 1,
            exportedAt = 1765400000,
            personas = listOf(healed),
            removedProfileIds = emptyList(),
            homeDeviceDid = "did:key:z6MkDesktopHomeNode"
        )
        val stub = StubFlushService(
            flushResult = HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = 0,
                isOnlineSuccess = true,
                message = "Outbox empty"
            ),
            pullOutcome = ManifestPullOutcome.Applied(payload)
        )
        val (store, _, _) = makeStore(flushService = stub)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        // Reinstall state: Keystore root seed survives, preferences (and the
        // paired home DID) are gone.
        assertNull(store.getState().pairedHomeDeviceDid)

        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)

        var state = store.getState()
        assertEquals("did:key:z6MkDesktopHomeNode", state.pairedHomeDeviceDid)
        assertEquals("desk-healed", state.availablePersonas.first { it.index == 5L }.profileId)
        // Push was skipped cleanly (never addressed to self); pull ran at 12s.
        assertEquals(0, stub.flushCallCount)
        assertEquals(1, stub.pullCallCount)
        assertEquals(12.0, stub.lastPullTimeoutSeconds)
        assertTrue(state.statusMessage?.contains("pulled manifest") == true)
        // Restored pairing is persisted for the next cold boot.
        assertEquals(
            "did:key:z6MkDesktopHomeNode",
            store.preferencesStore.loadPairedHomeDeviceDid()
        )

        // With the home DID restored, a subsequent Sync Now pushes again.
        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)
        assertEquals(1, stub.flushCallCount)
        assertEquals(12.0, stub.lastFlushTimeoutSeconds)
        state = store.getState()
        assertEquals("did:key:z6MkDesktopHomeNode", state.pairedHomeDeviceDid)
    }

    @Test
    fun testSyncNowPullContinuesWhenPushThrows() = runBlocking {
        val pulled = manifestPersona(profileId = "desk-after-throw", name = "After Throw", index = 6, handle = "afterthrow")
        val payload = ManifestSyncPayload(
            ver = 1,
            exportedAt = 1765400000,
            personas = listOf(pulled),
            removedProfileIds = emptyList(),
            homeDeviceDid = null
        )
        val stub = StubFlushService(
            flushResult = HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = 0,
                isOnlineSuccess = true,
                message = "unused"
            ),
            pullOutcome = ManifestPullOutcome.Applied(payload),
            throwOnFlush = true
        )
        val (store, _, _) = makeStore(flushService = stub)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        pairExistingStore(store)

        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)

        val state = store.getState()
        assertEquals(1, stub.flushCallCount)
        assertEquals(1, stub.pullCallCount)
        assertEquals("desk-after-throw", state.availablePersonas.first { it.index == 6L }.profileId)
        assertNull(state.lastSyncedAt)
        assertTrue(state.statusMessage?.contains("partial sync") == true)
    }

    @Test
    fun testFlushSkipsWhenNoTargetHomeDid() = runBlocking {
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox_skip"))
        val bridge = DeterministicMockDidRustBridge()
        val service = DefaultHomeSyncFlushService(outbox, bridge)
        outbox.enqueueItem(
            PendingSyncItem(kind = SyncItemKind.PERSONA_UPDATE, payloadJson = """{"derivation_index":2,"label":"Work"}""")
        )

        val result = service.flushOutbox(
            seed = SecureSeedBuffer(bridge.generateRootSeed()),
            deviceDerivationIndex = 1L,
            targetHomeDid = "   ",
            relayEndpoints = listOf("ws://127.0.0.1:1"),
            timeoutSeconds = 12.0
        )

        assertEquals(0, result.flushedCount)
        assertEquals(1, result.remainingCount)
        assertTrue(result.message.contains("Push skipped"))
        // Item stays queued for a later, correctly addressed push.
        assertEquals(1, outbox.listPendingItems().size)
    }

    @Test
    fun testVerificationCodeNormalization() = runBlocking {
        // Mock bridge parity (headless tests must not mask case bugs).
        val bridge = DeterministicMockDidRustBridge()
        val session = bridge.beginMobilePairing(
            frameId = "frame-norm-mock",
            deviceDid = "did:key:z6MkMobile123",
            deviceName = "Pixel 9 Pro",
            verificationCode = " a6-jd-3r "
        )
        assertTrue(session.ackUri.contains("code=A6JD3R"))

        val eventJson = bridge.buildPairingRelayEvent(
            frameId = "frame-norm-mock",
            mobileX25519PubHex = session.mobileX25519PubHex,
            deviceDid = "did:key:z6MkMobile123",
            deviceName = "Pixel 9 Pro",
            verificationCode = "a6JD-3r"
        )
        assertTrue(eventJson.contains("\"kind\":24133"))
        assertTrue(eventJson.contains("A6JD3R"))
        assertFalse(eventJson.contains("a6JD-3r"))

        // Handshake service canonical form + guard before any network work.
        assertEquals(
            "A6JD3R",
            me.iyou.mobile.core.network.DefaultPairingHandshakeService.normalizedVerificationCode(" a6-jd-3r ")
        )
        val guardSession = bridge.beginMobilePairing(
            frameId = "frame-service-guard",
            deviceDid = "did:key:z6MkMobile123",
            deviceName = "Pixel 9 Pro",
            verificationCode = "A6JD3R"
        )
        assertFailsWith<EnclaveError.InvalidPairingPin> {
            runBlocking {
                me.iyou.mobile.core.network.DefaultPairingHandshakeService().attemptRelayHandshake(
                    relayUrl = "wss://relay.iyou.me",
                    frameId = "frame-service-guard",
                    session = guardSession,
                    deviceDid = "did:key:z6MkMobile123",
                    deviceName = "Pixel 9 Pro",
                    verificationCode = "ab-12",
                    timeoutSeconds = 1.0,
                    cryptoBridge = bridge
                )
            }
        }
        // Split budget constants: 10s connect, 20s sealed-response default.
        assertEquals(
            10.0,
            me.iyou.mobile.core.network.DefaultPairingHandshakeService.CONNECT_TIMEOUT_SECONDS
        )
        assertEquals(
            20.0,
            me.iyou.mobile.core.network.DefaultPairingHandshakeService.DEFAULT_TIMEOUT_SECONDS
        )
    }

    // MARK: - Two-Phase iyou-sync-delta-ack Confirmation Tests

    @Test
    fun testSyncDeltaAckRequestMessageShape() {
        val message = DefaultHomeSyncFlushService.syncDeltaAckRequestMessage(itemId = "item-1", eventId = "evt-1")
        val frame = Json.parseToJsonElement(message).jsonArray
        assertEquals(3, frame.size)
        assertEquals("REQ", frame[0].jsonPrimitive.contentOrNull)
        assertEquals("ack_item-1", frame[1].jsonPrimitive.contentOrNull)
        val filter = frame[2].jsonObject
        assertEquals(24133L, filter["kinds"]!!.jsonArray[0].jsonPrimitive.long)
        assertEquals("iyou-sync-delta-ack", filter["#t"]!!.jsonArray[0].jsonPrimitive.contentOrNull)
        assertEquals("evt-1", filter["#e"]!!.jsonArray[0].jsonPrimitive.contentOrNull)
        assertEquals(1L, filter["limit"]!!.jsonPrimitive.long)
    }

    @Test
    fun testSyncDeltaAckVerdictVerification() {
        val author = "a".repeat(64)
        val eventId = "evt-1"
        val subscription = DefaultHomeSyncFlushService.syncDeltaAckSubscriptionId(itemId = "item-1")

        fun ackFrame(
            pubkey: String,
            kind: Long = 24133L,
            success: Boolean = true,
            error: String? = null,
            subscriptionOverride: String? = null,
            tags: List<List<String>>? = null
        ): String {
            val content = buildJsonObject {
                put("success", success)
                error?.let { put("error", it) }
            }.toString()
            val event = buildJsonObject {
                put("id", "ack-event-1")
                put("pubkey", pubkey)
                put("created_at", 1765400000L)
                put("kind", kind)
                put(
                    "tags",
                    buildJsonArray {
                        (tags ?: listOf(listOf("t", "iyou-sync-delta-ack"), listOf("e", eventId))).forEach { row ->
                            add(buildJsonArray { row.forEach { add(JsonPrimitive(it)) } })
                        }
                    }
                )
                put("content", content)
            }
            return buildJsonArray {
                add(JsonPrimitive("EVENT"))
                add(JsonPrimitive(subscriptionOverride ?: subscription))
                add(event)
            }.toString()
        }

        fun verdict(frame: String): SyncDeltaAckVerdict? =
            DefaultHomeSyncFlushService.syncDeltaAckVerdict(frame, subscription, eventId, author)

        // Valid ack (and case-insensitive author match) confirms.
        assertEquals(SyncDeltaAckVerdict.Confirmed, verdict(ackFrame(pubkey = author)))
        assertEquals(SyncDeltaAckVerdict.Confirmed, verdict(ackFrame(pubkey = author.uppercase())))
        // Explicit desktop rejection surfaces its error verbatim.
        assertEquals(
            SyncDeltaAckVerdict.Rejected("ERR_ENCLAVE_LOCKED"),
            verdict(ackFrame(pubkey = author, success = false, error = "ERR_ENCLAVE_LOCKED"))
        )
        assertEquals(
            SyncDeltaAckVerdict.Rejected("iyou_home rejected sync delta"),
            verdict(ackFrame(pubkey = author, success = false))
        )
        // Wrong author / kind / subscription are ignored (keep waiting).
        assertNull(verdict(ackFrame(pubkey = "b".repeat(64))))
        assertNull(verdict(ackFrame(pubkey = author, kind = 30078L)))
        assertNull(verdict(ackFrame(pubkey = author, subscriptionOverride = "ack_other-item")))
        // Missing correlation or ack tags are ignored.
        assertNull(verdict(ackFrame(pubkey = author, tags = listOf(listOf("t", "iyou-sync-delta-ack")))))
        assertNull(verdict(ackFrame(pubkey = author, tags = listOf(listOf("e", eventId)))))
        assertNull(verdict("""["OK","$eventId",true,""]"""))
    }

    /** Builds a real [DefaultHomeSyncFlushService] whose relay transport is scripted per item. */
    private fun makeAckSeamService(
        outbox: FileHomeSyncOutboxStore,
        outcome: SyncDeltaDeliveryOutcome
    ): Pair<DefaultHomeSyncFlushService, DeterministicMockDidRustBridge> {
        val bridge = DeterministicMockDidRustBridge()
        val service = DefaultHomeSyncFlushService(
            outbox,
            bridge,
            syncDeltaSender = SyncDeltaRelaySender { _, _, _, _, _ -> outcome }
        )
        return service to bridge
    }

    private suspend fun enqueueOnePersonaItem(outbox: FileHomeSyncOutboxStore) {
        outbox.enqueueItem(
            PendingSyncItem.personaUpdate(
                derivationIndex = 2,
                level = 2,
                did = "did:key:z6MkBurner2",
                label = "Work",
                handle = "work",
                profileId = "burner-uuid-2"
            )
        )
    }

    @Test
    fun testFlushRetainsItemWhenAwaitingDesktopAck() = runBlocking {
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox_ack_await"))
        // AwaitingDesktopAck is the transport outcome after ["OK", id, true]
        // arrived but no verified iyou-sync-delta-ack beat the timeout.
        val (service, bridge) = makeAckSeamService(outbox, SyncDeltaDeliveryOutcome.AwaitingDesktopAck)
        enqueueOnePersonaItem(outbox)

        val result = service.flushOutbox(
            seed = SecureSeedBuffer(bridge.generateRootSeed()),
            deviceDerivationIndex = 1L,
            targetHomeDid = "did:key:z6MkDesktopHome",
            relayEndpoints = listOf("ws://127.0.0.1:9"),
            timeoutSeconds = 0.5
        )

        assertEquals(0, result.flushedCount)
        assertEquals(1, result.awaitingAckCount)
        assertEquals(0, result.remainingCount)
        assertEquals(0, result.rejectedCount)
        assertTrue(result.message.contains("awaiting iyou_home confirmation"))
        assertTrue(result.message.contains("Offline Sync QR"))
        // Non-destructive retention: still queued for retry / QR export.
        assertEquals(1, outbox.listPendingItems().size)
        // Offline QR fallback remains available and now carries the target DID.
        assertNotNull(result.offlinePayloadUri)
        assertTrue(result.offlinePayloadUri!!.contains("&target=did%3Akey%3Az6MkDesktopHome"))

        val uri = service.generateOfflineSyncQrPayload(
            SecureSeedBuffer(bridge.generateRootSeed()), 1L, "did:key:z6MkDesktopHome"
        )
        assertNotNull(uri)
        assertTrue(uri.startsWith("iyouhome://sync?delta="))
        assertTrue(uri.contains("&target=did%3Akey%3Az6MkDesktopHome"))
        val encodedDelta = uri.substringAfter("delta=").substringBefore("&target=")
        val bundleJson = String(Base64.getUrlDecoder().decode(encodedDelta), Charsets.UTF_8)
        val bundle = Json.parseToJsonElement(bundleJson).jsonArray
        assertEquals(1, bundle.size)
        assertEquals("sync_delta", bundle[0].jsonObject["type"]?.jsonPrimitive?.contentOrNull)

        // No target DID -> no `target` parameter is appended.
        val untargeted = service.generateOfflineSyncQrPayload(
            SecureSeedBuffer(bridge.generateRootSeed()), 1L, "  "
        )
        assertNotNull(untargeted)
        assertFalse(untargeted.contains("&target="))
    }

    @Test
    fun testFlushDeletesItemOnConfirmedDesktopAck() = runBlocking {
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox_ack_ok"))
        val (service, bridge) = makeAckSeamService(outbox, SyncDeltaDeliveryOutcome.Confirmed)
        enqueueOnePersonaItem(outbox)

        val result = service.flushOutbox(
            seed = SecureSeedBuffer(bridge.generateRootSeed()),
            deviceDerivationIndex = 1L,
            targetHomeDid = "did:key:z6MkDesktopHome",
            relayEndpoints = listOf("ws://127.0.0.1:9"),
            timeoutSeconds = 0.5
        )

        assertEquals(1, result.flushedCount)
        assertEquals(0, result.awaitingAckCount)
        assertEquals(0, result.remainingCount)
        assertTrue(result.message.contains("Synchronized 1 delta(s) via Nostr relay."))
        assertTrue(outbox.listPendingItems().isEmpty())
        assertNull(result.offlinePayloadUri)

        // Nothing left to export.
        assertNull(
            service.generateOfflineSyncQrPayload(
                SecureSeedBuffer(bridge.generateRootSeed()), 1L, "did:key:z6MkDesktopHome"
            )
        )
    }

    @Test
    fun testFlushRetainsAndSurfacesOnDesktopRejection() = runBlocking {
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox_ack_reject"))
        val (service, bridge) = makeAckSeamService(
            outbox,
            SyncDeltaDeliveryOutcome.Rejected("ERR_ENCLAVE_LOCKED")
        )
        enqueueOnePersonaItem(outbox)

        val result = service.flushOutbox(
            seed = SecureSeedBuffer(bridge.generateRootSeed()),
            deviceDerivationIndex = 1L,
            targetHomeDid = "did:key:z6MkDesktopHome",
            relayEndpoints = listOf("ws://127.0.0.1:9"),
            timeoutSeconds = 0.5
        )

        assertEquals(0, result.flushedCount)
        assertEquals(1, result.rejectedCount)
        assertEquals(1, result.remainingCount)
        assertEquals("ERR_ENCLAVE_LOCKED", result.rejectionError)
        assertTrue(result.message.contains("ERR_ENCLAVE_LOCKED"))
        assertEquals(1, outbox.listPendingItems().size)
    }

    @Test
    fun testAwaitingAckDoesNotAdvanceLastSyncedAtButStillPulls() = runBlocking {
        val stub = StubFlushService(
            flushResult = HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = 0,
                isOnlineSuccess = false,
                message = "Sent to relay — awaiting iyou_home confirmation (keep desktop unlocked or use Offline Sync QR)",
                awaitingAckCount = 1
            ),
            pullOutcome = ManifestPullOutcome.NoManifest
        )
        val (store, _, _) = makeStore(flushService = stub)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        pairExistingStore(store)

        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)

        val state = store.getState()
        assertNull(state.lastSyncedAt)
        assertTrue(state.statusMessage?.contains("awaiting iyou_home confirmation") == true)
        assertTrue(state.statusMessage?.contains("Offline Sync QR") == true)
        assertTrue(state.statusMessage?.contains("partial sync") == true)
        // The kind-30078 manifest pull still executed after the push.
        assertEquals(1, stub.pullCallCount)
    }

    @Test
    fun testDesktopRejectionSurfacesErrorAndDoesNotAdvanceLastSyncedAt() = runBlocking {
        val stub = StubFlushService(
            flushResult = HomeSyncFlushResult(
                flushedCount = 0,
                remainingCount = 1,
                isOnlineSuccess = false,
                message = "iyou_home rejected 1 mutation(s): ERR_ENCLAVE_LOCKED",
                rejectedCount = 1,
                rejectionError = "ERR_ENCLAVE_LOCKED"
            ),
            pullOutcome = ManifestPullOutcome.NoManifest
        )
        val (store, _, _) = makeStore(flushService = stub)
        store.dispatch(EnclaveIntent.CreateNewEnclave)
        pairExistingStore(store)

        store.dispatch(EnclaveIntent.FlushHomeSyncOutbox)

        val state = store.getState()
        assertNull(state.lastSyncedAt)
        assertTrue(state.statusMessage?.contains("ERR_ENCLAVE_LOCKED") == true)
        assertTrue(state.statusMessage?.contains("partial sync") == true)
        assertEquals(1, stub.pullCallCount)
    }
}
