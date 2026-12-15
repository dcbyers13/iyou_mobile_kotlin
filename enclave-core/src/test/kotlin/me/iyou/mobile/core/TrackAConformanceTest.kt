package me.iyou.mobile.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import me.iyou.mobile.core.crypto.DeterministicMockDidRustBridge
import me.iyou.mobile.core.crypto.InMemorySeedStore
import me.iyou.mobile.core.crypto.PairedVaultManifest
import me.iyou.mobile.core.crypto.PairingManifestPersona
import me.iyou.mobile.core.crypto.SecureSeedBuffer
import me.iyou.mobile.core.domain.models.EnclaveError
import me.iyou.mobile.core.domain.models.PeerContact
import me.iyou.mobile.core.domain.models.PeerTrustLevel
import me.iyou.mobile.core.domain.models.SyncItemKind
import me.iyou.mobile.core.domain.state.EnclaveIntent
import me.iyou.mobile.core.domain.state.EnclaveStatus
import me.iyou.mobile.core.domain.state.EnclaveStore
import me.iyou.mobile.core.domain.usecases.DefaultManualSignChallengeUseCase
import me.iyou.mobile.core.network.DefaultHomeSyncFlushService
import me.iyou.mobile.core.network.DefaultIdpVerifyClient
import me.iyou.mobile.core.router.DeepLinkRouter
import me.iyou.mobile.core.router.DependentProvisioningBundle
import me.iyou.mobile.core.router.ParsedRoute
import me.iyou.mobile.core.storage.EnclavePreferencesStore
import me.iyou.mobile.core.storage.FileContactStore
import me.iyou.mobile.core.storage.FileEnclavePreferencesStore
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

/**
 * End-to-end Track A conformance suite locking down `OMNI-ENCLAVE-SPEC-V1` §7
 * and strict Release HTTPS/WSS fail-closed invariants (1:1 parity with
 * `iyou_mobile_swift` `TrackAConformanceTests`).
 *
 * Headless JVM adaptation: the pure-JVM mock bridge cannot perform the live
 * X25519 seal/decrypt round-trip Swift exercises through CryptoKit + Rust
 * UniFFI, so test 1 hydrates the equivalent `PairingManifestV2` DTO (real
 * seal round-trip remains covered by the Rust `cargo test` suite) and then
 * runs the identical store hydration + outbound-delta assertions.
 */
class TrackAConformanceTest {

    private data class Fixture(
        val tempDir: File,
        val store: EnclaveStore,
        val seedStore: InMemorySeedStore,
        val contactStore: FileContactStore,
        val contactsFile: File,
        val personaCache: FilePersonaCacheStore,
        val outbox: FileHomeSyncOutboxStore,
        val preferencesStore: EnclavePreferencesStore,
        val bridge: DeterministicMockDidRustBridge
    )

    private fun tempDir(label: String): File =
        File.createTempFile("tracka_${label}_${UUID.randomUUID().toString().take(8)}", ".marker")
            .also { it.deleteOnExit() }

    private fun tempFile(label: String): File =
        File.createTempFile("tracka_${label}_${UUID.randomUUID().toString().take(8)}", ".json")
            .also { it.deleteOnExit() }

    private fun makeFixture(
        strictTransport: Boolean = false,
        preferencesStore: EnclavePreferencesStore? = null
    ): Fixture {
        val dir = tempDir("fixture")
        val contactsFile = tempFile("contacts")
        val contactStore = FileContactStore(contactsFile)
        val personaCache = FilePersonaCacheStore(tempFile("personas"))
        val outbox = FileHomeSyncOutboxStore(tempFile("outbox"))
        val bridge = DeterministicMockDidRustBridge()
        val seedStore = InMemorySeedStore()
        val prefs = preferencesStore ?: InMemoryEnclavePreferencesStore()
        val store = EnclaveStore(
            seedStore = seedStore,
            cryptoBridge = bridge,
            deepLinkRouter = DeepLinkRouter(allowLoopbackHttp = !strictTransport),
            contactStore = contactStore,
            personaCacheStore = personaCache,
            homeSyncOutboxStore = outbox,
            preferencesStore = prefs,
            homeSyncFlushService = DefaultHomeSyncFlushService(outbox, bridge)
        )
        return Fixture(dir, store, seedStore, contactStore, contactsFile, personaCache, outbox, prefs, bridge)
    }

    /** Distinct deterministic seed bytes (mock `generateRootSeed` is fixed). */
    private fun distinctSeed(tag: Int): ByteArray =
        ByteArray(32) { i -> ((i * 7 + tag * 13 + 5) % 256).toByte() }

    // MARK: - 1. PairingManifestV2 + @handle/nip05 Roundtrip

    @Test
    fun testPairingManifestV2AndHandleDeltaRoundtrip() = runBlocking {
        val fixture = makeFixture()
        val bridge = fixture.bridge
        val rootSeed = bridge.generateRootSeed()
        val rootBuffer = SecureSeedBuffer(rootSeed)
        val expectedL1 = bridge.derivePersona(rootBuffer, 1)
        val expectedL2 = bridge.derivePersona(rootBuffer, 2)
        val expectedL5 = bridge.derivePersona(rootBuffer, 5)

        val peerSeed = distinctSeed(41)
        val peerL1 = bridge.derivePersona(SecureSeedBuffer(peerSeed), 1)

        // Frame 1/3 parse sanity (seal decryption itself is Rust-only; see class doc).
        val frame3Uri = "iyouhome://pair-sealed?frame_id=tracka-frame&did=did%3Akey%3Az6MkMobileCompanionTrackA&iv=dGVzdF9pdl8xMg%3D%3D&ct=dGVzdF9jdF8zMg%3D%3D&ver=2"
        val parsedRoute = DeepLinkRouter().parse(frame3Uri)
        assertTrue(parsedRoute is ParsedRoute.PairingFrame3Route)
        assertEquals("tracka-frame", parsedRoute.sealed.frameId)
        assertEquals("did:key:z6MkMobileCompanionTrackA", parsedRoute.sealed.deviceDid)

        val peerContactJson = Json.encodeToString(
            PeerContact(
                peerId = peerL1.didKey,
                displayName = "Bob Inner Circle",
                trustLevel = PeerTrustLevel.LEVEL0,
                disclosedAliases = listOf(peerL1.didKey),
                isMutual = true,
                nostrPubkeyHex = peerL1.nostrPubkeyHex,
                handle = "bob_trusted",
                nip05 = "bob_trusted@iyou.me"
            )
        )
        val manifest = PairedVaultManifest(
            rootSeed = rootSeed,
            personas = listOf(
                // Level 0 entry must be strictly excluded during mobile hydration.
                PairingManifestPersona(
                    profileId = "anchor", name = "Root Anchor", level = 0, derivationIndex = 0,
                    active = false, handle = "forbidden_root", nip05 = "forbidden_root@iyou.me"
                ),
                PairingManifestPersona(
                    profileId = "default-persona", name = "Alice Sovereign", level = 1, derivationIndex = 1,
                    active = true, handle = "@alice_main", nip05 = "alice_main@iyou.me"
                ),
                PairingManifestPersona(
                    profileId = "burner-market", name = "Marketplace Persona", level = 2, derivationIndex = 2,
                    active = false, handle = "alice_market", nip05 = "alice_market@iyou.me"
                ),
                PairingManifestPersona(
                    profileId = "burner-civic", name = "Civic Contributor", level = 2, derivationIndex = 5,
                    active = false, handle = "alice_civic", nip05 = "alice_civic@iyou.me"
                )
            ),
            contactsJson = listOf(peerContactJson),
            credentialsJson = emptyList()
        )

        val desktopHomeDid = "did:key:z6MkDesktopHomeTrackA"
        fixture.store.dispatch(
            EnclaveIntent.ImportManifest(manifest = manifest, pairedHomeDeviceDid = desktopHomeDid)
        )

        val hydratedState = fixture.store.getState()
        assertNull(hydratedState.error)
        assertTrue(hydratedState.isUnlocked)
        assertEquals(desktopHomeDid, hydratedState.pairedHomeDeviceDid)
        assertTrue(hydratedState.availablePersonas.all { !it.isRootAnchor && it.index > 0L })
        assertEquals(listOf(1L, 2L, 5L), hydratedState.availablePersonas.map { it.index })

        val hydratedL1 = hydratedState.availablePersonas.first { it.index == 1L }
        assertEquals(expectedL1.didKey, hydratedL1.didKey)
        assertEquals("Alice Sovereign", hydratedL1.label)
        assertEquals("alice_main", hydratedL1.handle)
        assertEquals("alice_main@iyou.me", hydratedL1.nip05)

        val hydratedL2 = hydratedState.availablePersonas.first { it.index == 2L }
        assertEquals(expectedL2.didKey, hydratedL2.didKey)
        assertEquals("alice_market", hydratedL2.handle)
        assertEquals("alice_market@iyou.me", hydratedL2.nip05)

        val hydratedL5 = hydratedState.availablePersonas.first { it.index == 5L }
        assertEquals(expectedL5.didKey, hydratedL5.didKey)
        assertEquals("Civic Contributor", hydratedL5.label)
        assertEquals("alice_civic", hydratedL5.handle)
        assertEquals("alice_civic@iyou.me", hydratedL5.nip05)
        assertEquals("burner-civic", hydratedL5.profileId)

        // Contacts hydrated into ContactStore.
        val hydratedContact = fixture.contactStore.contact(peerL1.didKey)
        assertNotNull(hydratedContact)
        assertEquals("Bob Inner Circle", hydratedContact.displayName)
        assertEquals(PeerTrustLevel.LEVEL0, hydratedContact.trustLevel)
        assertEquals("bob_trusted", hydratedContact.handle)
        assertEquals("bob_trusted@iyou.me", hydratedContact.nip05)
        assertFalse(hydratedContact.isRevoked)

        // Mutate custom L2+ persona (index 5); verify outbound PendingSyncItem delta.
        fixture.store.dispatch(
            EnclaveIntent.UpdatePersonaProfile(
                didKey = hydratedL5.didKey,
                newLabel = "Civic Assembly",
                handle = "@alice_assembly"
            )
        )
        val afterUpdate = fixture.store.getState()
        assertNull(afterUpdate.error)
        assertEquals(1, afterUpdate.pendingSyncCount)

        val pendingItems = fixture.outbox.listPendingItems()
        assertEquals(1, pendingItems.size)
        val delta = pendingItems.first()
        assertEquals(SyncItemKind.PERSONA_UPDATE, delta.kind)
        val deltaObj = Json.parseToJsonElement(delta.payloadJson).jsonObject
        assertEquals("burner-civic", deltaObj["profile_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(5L, deltaObj["derivation_index"]?.jsonPrimitive?.long)
        assertEquals("Civic Assembly", deltaObj["label"]?.jsonPrimitive?.contentOrNull)
        assertEquals("alice_assembly", deltaObj["handle"]?.jsonPrimitive?.contentOrNull)
        assertEquals("alice_assembly@iyou.me", deltaObj["nip05"]?.jsonPrimitive?.contentOrNull)

        // Offline QR signs the outbound delta (device key, index 1).
        val offlineUri = DefaultHomeSyncFlushService(fixture.outbox, bridge)
            .generateOfflineSyncQrPayload(fixture.store.sessionManager.getUnlockedSeed(), 1L)
        assertNotNull(offlineUri)
        assertTrue(offlineUri.startsWith("iyouhome://sync?delta="))
        val encodedDelta = offlineUri.substringAfter("delta=")
        val bundleJson = String(Base64.getUrlDecoder().decode(encodedDelta), Charsets.UTF_8)
        val signedArray = Json.parseToJsonElement(bundleJson).jsonArray
        assertEquals(1, signedArray.size)
        val signed0 = signedArray[0].jsonObject
        assertEquals("sync_delta", signed0["type"]?.jsonPrimitive?.contentOrNull)
        assertEquals(expectedL1.didKey, signed0["device_did"]?.jsonPrimitive?.contentOrNull)
        assertTrue(!signed0["signature"]?.jsonPrimitive?.contentOrNull.isNullOrEmpty())
    }

    // MARK: - 2. 2-of-3 Inner Circle Shamir Recovery

    @Test
    fun testInnerCircleShamirRecoveryConformance() = runBlocking {
        val issuer = makeFixture()
        issuer.store.dispatch(EnclaveIntent.CreateNewEnclave)
        val originalSeed = issuer.store.sessionManager.getUnlockedSeed().copyBytes()
        val originalL1 = issuer.store.getState().activePersona
        assertEquals(32, originalSeed.size)

        // Provision 3 verified Level 0 Inner Circle contacts.
        for (idx in 1..3) {
            val guardianSeed = distinctSeed(100 + idx)
            val guardianL1 = issuer.bridge.derivePersona(SecureSeedBuffer(guardianSeed), 1)
            issuer.contactStore.addContact(
                PeerContact(
                    peerId = guardianL1.didKey,
                    displayName = "Guardian $idx",
                    trustLevel = PeerTrustLevel.LEVEL0,
                    isMutual = true,
                    nostrPubkeyHex = guardianL1.nostrPubkeyHex
                )
            )
        }

        issuer.store.dispatch(EnclaveIntent.IssueRecoveryShards())
        val issuerState = issuer.store.getState()
        assertNull(issuerState.error)
        assertEquals(3, issuerState.recoveryShardBundles.size)

        val router = DeepLinkRouter()
        val uris = issuerState.recoveryShardBundles.map { it.shareUri }
        for (bundle in issuerState.recoveryShardBundles) {
            assertTrue(bundle.shareUri.startsWith("iyourecover://shard?bundle="))
            assertTrue(bundle.encryptedBundle.isNotEmpty())
            val parsed = router.parse(bundle.shareUri)
            assertTrue(parsed is ParsedRoute.RecoveryShardRoute)
            assertTrue(parsed.bundle.isNotEmpty())
        }

        // Reject a single shard on a fresh uninitialized store.
        val singleShardStore = makeFixture().store
        singleShardStore.dispatch(EnclaveIntent.Bootstrap)
        assertEquals(EnclaveStatus.Uninitialized, singleShardStore.getState().status)
        assertFailsWith<EnclaveError> {
            runBlocking { singleShardStore.recoverFromShards(listOf(uris[0])) }
        }
        assertEquals(EnclaveStatus.Uninitialized, singleShardStore.getState().status)

        // Reject a malformed shard (invalid share index byte 0xff).
        val malformedBundle = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(byteArrayOf(0xFF.toByte()) + ByteArray(32) { 0xAA.toByte() })
        assertFailsWith<EnclaveError> {
            runBlocking {
                singleShardStore.recoverFromShards(
                    listOf(uris[0], "iyourecover://shard?bundle=$malformedBundle")
                )
            }
        }
        assertEquals(EnclaveStatus.Uninitialized, singleShardStore.getState().status)

        // Reject a bit-flipped tampered shard in a 3-shard consistency check.
        val parsedShard1 = (router.parse(uris[1]) as ParsedRoute.RecoveryShardRoute).bundle
        val decodedText = String(Base64.getUrlDecoder().decode(parsedShard1), Charsets.UTF_8)
        val lastChar = decodedText.last()
        val tamperedText = decodedText.dropLast(1) + if (lastChar == '0') '1' else '0'
        val tamperedBundle = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(tamperedText.toByteArray(Charsets.UTF_8))
        assertFailsWith<EnclaveError> {
            runBlocking {
                singleShardStore.recoverFromShards(
                    listOf(uris[0], "iyourecover://shard?bundle=$tamperedBundle", uris[2])
                )
            }
        }
        assertEquals(EnclaveStatus.Uninitialized, singleShardStore.getState().status)

        // Reconstruct the exact seed on a fresh store from EVERY 2-of-3 pair.
        for (pair in listOf(0 to 1, 0 to 2, 1 to 2)) {
            val fresh = makeFixture().store
            fresh.dispatch(EnclaveIntent.Bootstrap)
            assertEquals(EnclaveStatus.Uninitialized, fresh.getState().status)

            fresh.dispatch(EnclaveIntent.RecoverFromShards(listOf(uris[pair.first], uris[pair.second])))
            val recoveredState = fresh.getState()
            assertNull(recoveredState.error)
            assertTrue(recoveredState.isUnlocked)
            assertEquals(originalL1.didKey, recoveredState.activePersona.didKey)

            val recoveredSeed = fresh.sessionManager.getUnlockedSeed().copyBytes()
            assertTrue(recoveredSeed.contentEquals(originalSeed))
        }
    }

    // MARK: - 3. Kind 9113 Attestation Revocation

    @Test
    fun testKind9113AttestationRevocation() = runBlocking {
        val fixture = makeFixture()
        fixture.store.dispatch(EnclaveIntent.CreateNewEnclave)

        val peerSeed = distinctSeed(77)
        val peerSeedBuffer = SecureSeedBuffer(peerSeed)
        val peerL1 = fixture.bridge.derivePersona(peerSeedBuffer, 1)
        val peerPubkeyHex = peerL1.nostrPubkeyHex
        assertNotNull(peerPubkeyHex)
        val cardJson = fixture.bridge.signDisclosureCard(
            rootSeed = peerSeedBuffer,
            trustTier = "Level0_5",
            disclosedIndices = listOf(2L),
            recipientDid = fixture.store.getState().activePersona.didKey
        )
        val receiptId = Json.parseToJsonElement(cardJson).jsonObject["id"]
            ?.jsonPrimitive?.contentOrNull ?: "urn:uuid:test-receipt"

        fixture.contactStore.addContact(
            PeerContact(
                peerId = peerL1.didKey,
                displayName = "Mallory Revocable",
                trustLevel = PeerTrustLevel.LEVEL0_5,
                disclosedAliases = listOf(peerL1.didKey),
                attestationReceipt = cardJson,
                isMutual = true,
                nostrPubkeyHex = peerPubkeyHex
            )
        )
        assertFalse(fixture.contactStore.contact(peerL1.didKey)!!.isRevoked)

        // Fail closed on wrong Nostr kind (kind: 1 note must not revoke).
        val wrongKindSigned = fixture.bridge.signNostrEvent(
            rootSeed = peerSeedBuffer,
            derivationIndex = 1,
            unsignedEventJson = """{"kind":1,"created_at":1765650100,"tags":[["d","${peerL1.didKey}"]],"content":"regular note"}"""
        )
        assertFailsWith<EnclaveError> {
            runBlocking { fixture.store.ingestRevocationEvent(wrongKindSigned) }
        }
        assertFalse(fixture.contactStore.contact(peerL1.didKey)!!.isRevoked)

        // Fail closed on unsigned / malformed kind: 9113 event.
        val unsignedRevocation =
            """{"kind":9113,"created_at":1765650200,"pubkey":"$peerPubkeyHex","tags":[["d","${peerL1.didKey}"]],"content":"{}"}"""
        assertFailsWith<EnclaveError> {
            runBlocking { fixture.store.ingestRevocationEvent(unsignedRevocation) }
        }
        assertFalse(fixture.contactStore.contact(peerL1.didKey)!!.isRevoked)

        // Sign authentic kind: 9113 revocation event via the bridge.
        val revocationTimestamp = 1765650300L
        val revocationContent = kotlinx.serialization.json.buildJsonObject {
            put("reason", kotlinx.serialization.json.JsonPrimitive("device_compromise"))
            put("receipt_id", kotlinx.serialization.json.JsonPrimitive(receiptId))
            put("revoked_did", kotlinx.serialization.json.JsonPrimitive(peerL1.didKey))
        }.toString()
        val unsigned9113 = kotlinx.serialization.json.buildJsonObject {
            put("kind", kotlinx.serialization.json.JsonPrimitive(9113))
            put("created_at", kotlinx.serialization.json.JsonPrimitive(revocationTimestamp))
            put(
                "tags",
                kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.buildJsonArray {
                        add(kotlinx.serialization.json.JsonPrimitive("d"))
                        add(kotlinx.serialization.json.JsonPrimitive(peerL1.didKey))
                    })
                    add(kotlinx.serialization.json.buildJsonArray {
                        add(kotlinx.serialization.json.JsonPrimitive("e"))
                        add(kotlinx.serialization.json.JsonPrimitive(receiptId))
                    })
                }
            )
            put("content", kotlinx.serialization.json.JsonPrimitive(revocationContent))
        }.toString()
        val signed9113 = fixture.bridge.signNostrEvent(
            rootSeed = peerSeedBuffer,
            derivationIndex = 1,
            unsignedEventJson = unsigned9113
        )
        // Builder escape guard: content must remain a JSON string after signing.
        assertTrue(signed9113.contains("\"kind\":9113"))

        fixture.store.dispatch(EnclaveIntent.IngestRevocationEvent(signed9113))
        val state = fixture.store.getState()
        assertNull(state.error)

        val revoked = fixture.contactStore.contact(peerL1.didKey)
        assertNotNull(revoked)
        assertTrue(revoked.isRevoked)
        assertEquals(revocationTimestamp, revoked.revokedAt)

        // Persistence across cold reload of ContactStore from disk.
        val reloaded = FileContactStore(fixture.contactsFile).contact(peerL1.didKey)
        assertNotNull(reloaded)
        assertTrue(reloaded.isRevoked)
        assertEquals(revocationTimestamp, reloaded.revokedAt)
    }

    // MARK: - 4. RFC-005 Dependent Custody Leaf Lockout

    @Test
    fun testDependentCustodyLeafLockout() = runBlocking {
        val fixture = makeFixture()
        val dependentBundle = DependentProvisioningBundle(
            dependentId = "m/iyou/dependent/0",
            petname = "Jordan Dependent",
            did = "did:key:z6MkDependentLeafTrackA000",
            ed25519PrivateKeyB58 = "leafKeyOnlyNoRoot",
            nostrPrivateKeyHex = "1".repeat(64),
            nostrPubkeyHex = "2".repeat(64),
            guardianDid = "did:key:z6MkGuardianRootAnchor000",
            custodyStage = 1,
            allowedRelays = listOf("wss://relay.iyou.me")
        )

        fixture.store.dispatch(EnclaveIntent.ImportDependentLeaf(dependentBundle))
        val leafState = fixture.store.getState()
        assertTrue(leafState.isDependentLeaf)
        assertEquals(dependentBundle.guardianDid, leafState.guardianDid)
        assertEquals(dependentBundle.did, leafState.activePersona.didKey)
        assertTrue(leafState.activePersona.isDependentLeaf)

        // 4a. Fail closed on Level 0 disclosure card signing.
        assertFailsWith<EnclaveError.RootAnchorRestricted> {
            runBlocking {
                fixture.store.signDisclosureCard(
                    trustTier = "Level0",
                    disclosedIndices = listOf(1L),
                    recipientDid = "did:key:z6MkSomePeer"
                )
            }
        }

        // 4b. Fail closed on master seed export (.iyoubackup) & shard issuance.
        assertFailsWith<EnclaveError.RootAnchorRestricted> {
            runBlocking { fixture.store.exportVaultBackup(passphrase = "correct-horse-battery-staple") }
        }
        assertFailsWith<EnclaveError.RootAnchorRestricted> {
            runBlocking { fixture.store.issueRecoveryShards(passphrase = null) }
        }

        // 4c. Fail closed on full root consolidation (manifest, seed, pairing).
        val foreignRootSeed = distinctSeed(201)
        val consolidationManifest = PairedVaultManifest(
            rootSeed = foreignRootSeed,
            personas = listOf(
                PairingManifestPersona(
                    profileId = "default-persona", name = "Foreign Root", level = 1,
                    derivationIndex = 1, active = true, handle = "foreign", nip05 = "foreign@iyou.me"
                )
            ),
            contactsJson = emptyList(),
            credentialsJson = emptyList()
        )
        fixture.store.dispatch(
            EnclaveIntent.ImportManifest(
                manifest = consolidationManifest,
                pairedHomeDeviceDid = "did:key:z6MkForeignHome"
            )
        )
        assertEquals(EnclaveError.RootAnchorRestricted, fixture.store.getState().error)
        assertTrue(fixture.store.getState().isDependentLeaf)
        assertEquals(dependentBundle.did, fixture.store.getState().activePersona.didKey)

        fixture.store.dispatch(EnclaveIntent.ImportSeedBytes(foreignRootSeed))
        assertEquals(EnclaveError.RootAnchorRestricted, fixture.store.getState().error)

        val encryptedPairingUri = fixture.bridge.encryptPairingPayload(seed = foreignRootSeed, pin = "123456")
        fixture.store.dispatch(EnclaveIntent.PairDesktop(payloadUri = encryptedPairingUri, pin = "123456"))
        val afterPairAttempt = fixture.store.getState()
        assertEquals(EnclaveError.RootAnchorRestricted, afterPairAttempt.error)
        assertTrue(afterPairAttempt.isDependentLeaf)
        assertEquals(dependentBundle.did, afterPairAttempt.activePersona.didKey)

        // Zero root seed leaked into the SeedStore.
        assertFalse(fixture.seedStore.hasSeed())
    }

    // MARK: - 5. Strict Release HTTPS / WSS Transport Hardening

    @Test
    fun testStrictReleaseHttpsAndWssEnforcement() = runBlocking {
        val strictRouter = DeepLinkRouter(allowLoopbackHttp = false)
        val challengeId = UUID.randomUUID().toString().lowercase()

        // 5a. iyouauth://sign rejects loopback/plaintext origins and insecure next.
        for (badOrigin in listOf("http://127.0.0.1:8000", "http://localhost:8000", "http://10.0.2.2:8000", "http://idp.evil.test")) {
            assertFailsWith<EnclaveError> {
                strictRouter.parse("iyouauth://sign?ch=$challengeId&url=$badOrigin")
            }
        }
        val badNextB64 = Base64.getEncoder().encodeToString("http://127.0.0.1:3000/callback".toByteArray())
        assertFailsWith<EnclaveError> {
            strictRouter.parse("iyouauth://sign?ch=$challengeId&url=https://idp.iyou.me&next=$badNextB64")
        }
        val goodNextB64 = Base64.getEncoder().encodeToString("https://iyou.me/dashboard".toByteArray())
        val validSign = strictRouter.parse(
            "iyouauth://sign?ch=$challengeId&url=https://idp.iyou.me&next=$goodNextB64"
        )
        assertTrue(validSign is ParsedRoute.AuthChallengeRoute)
        assertEquals("https://idp.iyou.me", validSign.challenge.idpOrigin.toString())
        assertEquals("https://iyou.me/dashboard", validSign.challenge.nextUrl?.toString())

        // 5b. sign-event rejects loopback return_url and ws:// relay under strict policy.
        val eventJson = """{"kind":1,"created_at":1765650000,"tags":[],"content":"hello"}"""
        val eventB64Url = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(eventJson.toByteArray(Charsets.UTF_8))
        assertFailsWith<EnclaveError> {
            strictRouter.parse("iyouauth://sign-event?event=$eventB64Url&return_url=http://127.0.0.1:8000/feed")
        }
        assertFailsWith<EnclaveError> {
            strictRouter.parse("iyouauth://sign-event?event=$eventB64Url&relay=ws://127.0.0.1:7777")
        }
        val validSignEvent = strictRouter.parse(
            "iyouauth://sign-event?event=$eventB64Url&return_url=https://wun.iyou.me/post&relay=wss://relay.iyou.me"
        )
        assertTrue(validSignEvent is ParsedRoute.SignEventRoute)
        assertEquals("https://wun.iyou.me/post", validSignEvent.request.returnUrl?.toString())
        assertEquals("wss://relay.iyou.me", validSignEvent.request.relayUrl?.toString())

        // 5c. Credential presentation callback + pairing Frame 1 relay rejection.
        assertFailsWith<EnclaveError> {
            strictRouter.parse("iyoucred://present?challenge=abc&type=AgeOver18&callback=http://localhost:8080/verify")
        }
        assertFailsWith<EnclaveError> {
            strictRouter.parse(
                "iyouhome://pair?frame_id=f1&x25519=${"a".repeat(64)}&nonce=${"b".repeat(24)}&relay=ws://127.0.0.1:7777"
            )
        }

        // 5d. Manual signer rejects loopback deep links under strict policy.
        val strictManual = DefaultManualSignChallengeUseCase(
            sessionManager = fixtureSessionManager(),
            cryptoBridge = DeterministicMockDidRustBridge(),
            idpClient = DefaultIdpVerifyClient(),
            deepLinkRouter = strictRouter
        )
        assertFailsWith<EnclaveError> {
            strictManual.parseManualChallengeInput("iyouauth://sign?ch=$challengeId&url=http://localhost:8000")
        }
        val validManual = strictManual.parseManualChallengeInput(
            "iyouauth://sign?ch=$challengeId&url=https://idp.iyou.me"
        )
        assertEquals("https://idp.iyou.me", validManual.idpOrigin?.toString())

        // 5e. Preferences store rejects ws:// relays on save and strips stale
        // ws:// relays on Release hydration.
        val prefsFile = tempFile("prefs_strict")
        val strictPrefs = FileEnclavePreferencesStore(prefsFile, allowLoopbackHttp = false)
        assertFailsWith<EnclaveError> {
            runBlocking { strictPrefs.saveRelayEndpoints(listOf("ws://127.0.0.1:7777")) }
        }
        assertFailsWith<EnclaveError> {
            runBlocking { strictPrefs.saveRelayEndpoints(listOf("ws://relay.evil.test")) }
        }

        prefsFile.writeText(
            """{"simple_mode":true,"relay_endpoints":["ws://127.0.0.1:7777","ws://localhost:8080"]}"""
        )
        val rehydrated = FileEnclavePreferencesStore(prefsFile, allowLoopbackHttp = false)
        assertEquals(listOf("wss://relay.iyou.me"), rehydrated.getRelayEndpoints())
    }

    private fun fixtureSessionManager() =
        me.iyou.mobile.core.crypto.EnclaveSessionManager(
            me.iyou.mobile.core.domain.state.GraceWindowDuration.FIVE_MINUTES
        )

    // MARK: - 5b. Debug allowance positive control

    @Test
    fun testDebugLoopbackAllowancePositiveControl() {
        val debugRouter = DeepLinkRouter(allowLoopbackHttp = true)
        val challengeId = UUID.randomUUID().toString().lowercase()
        val route = debugRouter.parse("iyouauth://sign?ch=$challengeId&url=http://127.0.0.1:8000")
        assertTrue(route is ParsedRoute.AuthChallengeRoute)
        // Non-loopback plaintext still fails even in debug mode.
        assertFailsWith<EnclaveError> {
            debugRouter.parse("iyouauth://sign?ch=$challengeId&url=http://idp.evil.test")
        }
    }
}
