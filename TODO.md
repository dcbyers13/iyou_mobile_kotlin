# MILESTONE ROADMAP: iyou_mobile_kotlin

---

## Milestone 1: Phase 1 Scaffolding & Core Foundations (COMPLETE)
- [x] **Headless Core Architecture (`:enclave-core`):**
  - [x] Multi-module Gradle configuration (`settings.gradle.kts`, `build.gradle.kts`, Gradle Wrapper).
  - [x] Pure Kotlin JVM domain models: `Persona`, `AuthChallenge`, `AirlockInvite`, `VerifiablePresentation`, `PeerContact`, `PendingSyncItem`, `EnclaveError`.
  - [x] Platform-agnostic MVI state & intent definitions (`EnclaveViewState`, `EnclaveIntent`, `GraceWindowDuration`, `RelayStatus`).
- [x] **Hardware Custody & Memory Zeroization:**
  - [x] `SecureSeedBuffer` volatile 32-byte seed container with explicit volatile zeroization (`Arrays.fill`).
  - [x] `SeedStore` & `BiometricAuthenticator` abstractions.
  - [x] `EnclaveSessionManager` managing `0m` / `5m` / `15m` grace windows, background memory purges, and biometric authentication gating.
- [x] **Inbound Routing & Outbound Handshake:**
  - [x] `DeepLinkRouter` parsing `iyouauth://sign` (with 300s TTL and HTTPS validation), `https://iyou.me/airlock/?invite=...`, `iyouhome://pair`, and `iyouhome://pair-sealed`.
  - [x] `IdpVerifyClient` enforcing strict HTTP status code mappings (`SEC-001`: 200, 400, 401, 403).
  - [x] `SignChallengeUseCase` enforcing Level 0 Root Anchor restrictions.
- [x] **Android Application Shell (`:app`):**
  - [x] Dark slate ecosystem theme tokens (`#0B0F19` canvas, slate-100 text, blue/violet enclave accents).
  - [x] `KeystoreSeedStore` with `AES-256-GCM`, StrongBox hardware HSM backing, and automatic TEE fallback.
  - [x] `AndroidBiometricAuthenticator` integrating `BiometricPrompt`.
  - [x] `VaultDashboardScreen`, `QRScannerScreen` (CameraX + ZXing bundled barcode decoder), `ChallengeApprovalDialog`, `DesktopPairingDialog`.
  - [x] `AndroidManifest.xml` intent-filters, `allowBackup="false"`, data extraction rules, and `FLAG_SECURE`.
- [x] **Comprehensive Test Suite:**
  - [x] `DeepLinkRouterTest` verifying URL validation, TTL expiry, and malformed inputs.
  - [x] `EnclaveSessionManagerTest` verifying 0m/5m/15m grace windows, background purge, and memory zeroization.
  - [x] `SignChallengeUseCaseTest` verifying Level 0 block, Level 1 sign, and HTTP 200/400/401/403 mapping.

---

## Milestone 2: `did_rust` UniFFI Parity & Persona Derivation (COMPLETE)
- [x] **Submodule Pinning (`SEC-003`):**
  - [x] `vendor/did_rust` git submodule pinned to exact commit `1a7034a0965d53eeced6d1b1ff384de587ac9e0c`.
- [x] **UniFFI Bridge Crate (`rust/did_rust_uniffi`):**
  - [x] Shared `.udl` schema with `iyou_mobile_swift`.
  - [x] Key derivation (`SHA-256(root_seed || LE(N))`), multicodec `did:key:` (`0xed01`), JCS payload canonicalization, and VP construction.
  - [x] Level 0 Root Anchor structural domain guard.
  - [x] Passphrase envelope wrapping/unwrapping (`wrap_seed_with_passphrase`, `unwrap_seed_with_passphrase`).
  - [x] RFC-002 Airlock invitation token parsing.
- [x] **Automated Android Build Pipeline:**
  - [x] `scripts/build_did_rust_android.sh` verifying commit pin, generating Kotlin UniFFI bindings into `app/src/main/java/uniffi/`, and cross-compiling for `arm64-v8a` and `x86_64` when NDK is present.
- [x] **Live Kotlin Integration:**
  - [x] `LiveDidRustBridge` implementing `DidRustBridge` via generated UniFFI bindings.
  - [x] `DeterministicMockDidRustBridge` for pure JVM headless testing without JNI dependencies.

---

## Milestone 3: End-to-End Scanner, Universal Links & Live IdP Handshake (COMPLETE)
- [x] Implement live `CameraX` preview with bundled offline barcode decoding (zero Google Play Services runtime dependency).
- [x] First-boot `OnboardingScreen` presenting Sovereign Enclave initialization and desktop linking.
- [x] Out-of-band `ChallengeApprovalDialog` with TTL countdown, HTTPS origin badge, and biometric confirmation.
- [x] RFC-002 `AirlockInviteDialog` for invitation token inspection and browser redemption.
- [x] `EnclaveStore` state machine handling lifecycle (`Booting`, `Uninitialized`, `Locked`, `Unlocked`, `ChallengeSuccess`).

---

## Milestone 4: Desktop Pairing, Sovereign Contacts & Relay Telemetry (COMPLETE)
- [x] Implement dual-mode `iyou_home` desktop pairing:
  - [x] Nostr `kind: 24133` relay signaling with 4s timeout.
  - [x] Air-gapped `iyouhome://pair-ack` QR/URI fallback.
  - [x] Seal decrypted 32-byte root seed into Android Keystore (StrongBox/TEE).
- [x] Local Sovereign Contact Enclave:
  - [x] `PeerContact` & `PeerTrustLevel` (`Level0`, `Level0_5`, `Level1`) with 1:1 schema parity to `contacts.json`.
  - [x] File-backed thread-safe `FileContactStore` with mutual filtering and import/export.
- [x] Real-time `wss://relay.iyou.me` telemetry:
  - [x] `RelayProber` connectivity & latency probing.
  - [x] Live latency HUD pill on dashboard with manual tap refresh.
- [x] `MultiModeUnlockAndSettingsTest`, `DualModePairingTest`, and `ColdBootHydrationTest`.

---

## Milestone 5: V2 Pairing Manifest, Multi-L2 Personas, Project Zero Disclosure Cards, Vault Backup & My QR (COMPLETE)
- [x] **UniFFI Schema & Rust Parity:**
  - [x] Synchronized `did_rust_uniffi.udl`, `lib.rs`, and `Cargo.toml` with `complete_mobile_pairing` returning `PairedVaultManifestFfi`, `sign_disclosure_card`, `verify_disclosure_card`, `export_vault_backup`, `import_vault_backup`.
  - [x] Regenerated Kotlin UniFFI bindings in `app/src/main/java/uniffi/did_rust_uniffi/did_rust_uniffi.kt`.
- [x] **Dynamic Multi-L2 Persona Management:**
  - [x] Hydrate arbitrary persona derivation indices from pairing manifest v2 (strictly excluding Level 0 index 0).
  - [x] Local "+ New Contextual Persona (L2)" creation (`max(derivationIndex) + 1`), queuing `PendingSyncItem` deltas in `HomeSyncOutboxStore`.
  - [x] Enforce Level 0 exclusion from routine signing pickers and challenge verification.
- [x] **Project Zero Contact Enclave & Identity Cards:**
  - [x] Upgraded `PeerContact` / `ContactStore` with `nostrPubkeyHex`, `revokedAt`, `isRevoked`, and `revokeContact(peerId)`.
  - [x] `ShareIdentityCardDialog` supporting Level 0 Inner Circle vs Level 0.5 Trusted Alliance selective disclosure.
  - [x] Deep link routing for `iyoucard://claim?card=...` and inbound card claim confirmation.
- [x] **Vault Backup & Phone-to-Phone Transfer:**
  - [x] Passphrase-protected `export_vault_backup` generating encrypted QR and armored `.iyoubackup` export.
  - [x] `import_vault_backup` restoring paired vault manifest v2 and hydrating enclave state.
- [x] **One-Tap Public Contact QR ("My QR"):**
  - [x] "My QR" shortcut placed directly alongside "Scan QR" on main dashboard in standard and Simple Mode (zero prompt required).
  - [x] `MyContactQrDialog` encoding `iyoucontact://add?did={did}&pubkey={pubkey}&name={name}&level={level}&ver=1` with persona switcher pill (L1 default, L2+ selectable, L0 excluded) and copy link button.
  - [x] Inbound contact scan handling with one-tap confirmation banner and automatic home sync queueing.
- [x] **Parity Tests (`enclave-core/src/test/`):**
  - [x] `MultiPersonaAndBackupTest`, updated `DeepLinkRouterTest`, and `ContactStoreTest`.

---

## Milestone 6: Tablet Split-Cockpit, Camera Toggle, Universal Accessibility & Dependent Leaf Import (COMPLETE)
- [x] **Responsive Tablet Split-Cockpit (`VaultDashboardScreen.kt`):**
  - [x] Adaptive layout via `BoxWithConstraints` (`maxWidth >= 600.dp`).
  - [x] Compact screens retain single-column mobile flow and bottom navigation tabs.
  - [x] Expanded tablet/foldable screens render two-column split-cockpit:
    - [x] Left Pane (~380.dp): Enclave status header, active signer card, dynamic persona selector, biometric grace window pills, and Scan QR / My QR action bar.
    - [x] Right Detail Pane: Defaults to ready-to-scan My Contact QR card + key inspector; swaps inline between Contacts, Share Identity Card, Desktop Pairing, Enclave Settings, and Vault Backup.
  - [x] Hardware keyboard shortcuts: `Enter` to confirm PIN/code inputs, `Escape` to dismiss dialogs.
- [x] **Front / Rear Camera Toggle in QR Scanner (`QRScannerScreen.kt`):**
  - [x] CameraX preview controller toggles between `CameraSelector.DEFAULT_BACK_CAMERA` and `DEFAULT_FRONT_CAMERA`.
  - [x] Accessible camera-flip icon button in header with semantic content descriptions.
- [x] **Universal Accessibility & Font Scaling:**
  - [x] Grace window pills, persona selector cards, and action buttons support dynamic wrapping at `2.0f` Android font scale without truncation.
  - [x] TalkBack semantic descriptions on all interactive buttons, camera preview, and status badges.
  - [x] Dismissible **Unbacked Vault Banner** alerting users to back up or pair newly generated vaults, opening `VaultBackupDialog`.
- [x] **Dependent Leaf Provisioning Import (`DeepLinkRouter.kt` & `EnclaveStore.kt`):**
  - [x] Parse `iyouhome://dependent?bundle=...` (JSON and query-parameter encoding) in `DeepLinkRouter`.
  - [x] Handle `EnclaveIntent.ImportDependentLeaf` in `EnclaveStore`: provision single delegated leaf persona, mark `isDependentLeaf = true`, bypass unbacked warning, and enforce zero root seed derivation guard (`CreateContextualPersona` restricted).
  - [x] Unit test coverage in `DeepLinkRouterTest` and `MultiPersonaAndBackupTest`.

---

## Milestone 7: Final Conformance Pass — OMNI-ENCLAVE-SPEC-V1 & OMNI-ENCLAVE-UI-V1 (COMPLETE)
- [x] **Argon2id `ver: 2` Local Gate Wrapping (`rust/did_rust_uniffi`):**
  - [x] Added `argon2 = "0.5"` with memory-hard parameters (`m_cost = 65536`, `t_cost = 3`, `p_cost = 1`) + `HKDF-SHA256` + `AES-256-GCM` authenticated encryption.
  - [x] Backward compatibility unwrapping legacy `"ver": 1` HKDF envelopes.
  - [x] Auto-upgrade legacy `"ver": 1` envelopes to `"ver": 2` Argon2id on next successful unlock in `EnclaveSessionManager`.
  - [x] All 4 unit tests passing in `rust/did_rust_uniffi` (`cargo test`).
  - [x] Regenerated Kotlin UniFFI bindings via `./scripts/build_did_rust_android.sh`.
- [x] **Visual Conformance: Lock Posture Pulse & 4-Button Action Bar (`OMNI-ENCLAVE-UI-V1` §3.2–3.3):**
  - [x] Posture Header with Lock Posture Pulse dot:
    - [x] Emerald dot (`0xFF10B981`) + `"Unlocked · {remaining}m left"`.
    - [x] Amber dot (`0xFFF59E0B`) + `"Enclave Locked"`.
    - [x] Crimson dot (`0xFFEF4444`) + `"Hardware Isolated"` on error/panic.
  - [x] High-visibility one-tap **"Lock Now"** trigger button and settings gear icon.
  - [x] Canonical 4-Button Quick Action Bar across both compact phone (<600dp) and tablet split-cockpit (>=600dp):
    - [x] **Scan QR** (primary action).
    - [x] **My QR** (instant sovereign contact card).
    - [x] **Pair Device** (desktop companion pairing).
    - [x] **Contacts** (sovereign contact book).
  - [x] Updated Simple Mode with all 4 canonical quick actions.
- [x] **Dependent Leaf Persistence (`OMNI-ENCLAVE-SPEC-V1` §4.2):**
  - [x] Updated `PersonaCacheStore` to serialize `persona_cache.json` under `cached_personas` envelope with `is_dependent_leaf` boolean flag.
  - [x] Cold-boot hydration restores `isDependentLeaf` posture from cache without unsealing root seed.
  - [x] Tested in `MultiPersonaAndBackupTest`.

---

## Milestone 8: Horizontal Persona Swipe in Simple Mode (COMPLETE)
- [x] **HorizontalPager Integration in Simple Mode (`SimpleModeCard`):**
  - [x] Replaced static persona card with Compose `HorizontalPager` over `state.personas` (all signable `Level 1` and `Level 2+` personas, strictly excluding `Level 0` / `derivationIndex == 0`).
  - [x] Two-way synchronization: `pagerState.settledPage` dispatches `EnclaveIntent.SelectPersona` with subtle `LocalHapticFeedback` on swipe, and external selection changes trigger `pagerState.animateScrollToPage`.
  - [x] Minimal high-contrast page indicator dots (`0xFFFFFFFF` active, `0xFF334155` inactive) rendered when `signablePersonas.size > 1` alongside `"Swipe card to switch identity"` caption.
  - [x] TalkBack accessibility support with `CustomAccessibilityAction` ("Next identity" and "Previous identity").
  - [x] Parity with `iyou_mobile_swift`'s `TabView` simple mode implementation.

---

## Milestone 9: Remove Duplicate Grace Selector & First-Use Auto-Lock Modal (COMPLETE)
- [x] **Remove Duplicate Grace Window Selector From Main Dashboard (`VaultDashboardScreen.kt`):**
  - [x] Removed `BIOMETRIC GRACE WINDOW` from compact handset layout so the entire dashboard—from posture header down through Panic Lock—fits cleanly on screen without scrolling.
  - [x] Retained Grace Window selector inside `EnclaveSettingsDialog` / `SettingsScreen` under Unlock Gate & Security.
- [x] **First-Use Grace Setup Persistence (`:enclave-core`):**
  - [x] Added `hasCompletedGraceWindowSetup` flag to `EnclavePreferencesStore`, `InMemoryEnclavePreferencesStore`, `FileEnclavePreferencesStore`, and `EnclaveViewState`.
  - [x] Added `EnclaveIntent.CompleteInitialGraceWindowSetup` updating active grace window, setting `hasCompletedGraceWindowSetup = true`, and persisting to file storage.
- [x] **First-Use Auto-Lock Modal (`FirstUseGraceWindowDialog.kt`):**
  - [x] Displayed automatically when enclave is unlocked and `!state.hasCompletedGraceWindowSetup`.
  - [x] Styled per `OMNI-ENCLAVE-UI-V1` with `0xFF0B0F19` canvas, `0xFF7C3AED` accent, timer emblem, skip button, and three accessible option cards (`Immediate (0m)`, `5 Minutes` recommended, `15 Minutes`).
  - [x] TalkBack semantics, `2.0f` font-scale wrapping, and hardware `Enter` / `Escape` keyboard handling.
- [x] **Lifecycle Unit Tests:**
  - [x] `testFirstUseGraceWindowSetupPersistence` in `MultiModeUnlockAndSettingsTest.kt` verifying default false, store update, file re-hydration, and `EnclaveStore` integration.

---

## Milestone 10: Theme Switching, Ecosystem Accent Palette & Frosted Background Wallpaper (COMPLETE)
- [x] **Theme, Accent & Wallpaper State (`:enclave-core`):**
  - [x] Created `EnclaveThemeMode` (`OBSIDIAN_DARK`, `AUDITOR_DAYLIGHT`) and `EnclaveAccentColor` (`VIOLET`, `INDIGO`, `EMERALD`, `TEAL`, `AMBER`, `ROSE`) in `EnclaveAppearance.kt`.
  - [x] Extended `EnclavePreferencesStore`, `EnclavePreferencesModel`, and `FileEnclavePreferencesStore` to persist `themeMode`, `accentColor`, and `backgroundImageFilename` with `saveBackgroundImageData()` and `clearBackgroundImage()`.
  - [x] Extended `EnclaveViewState` and `EnclaveIntent` (`SetThemeMode`, `SetAccentColor`, `SetBackgroundImage`, `SetBackgroundImageData`, `ClearBackgroundImage`).
  - [x] Integrated appearance persistence into `EnclaveStore` bootstrap and intent dispatch machine.
- [x] **Paired Semantic Palette & Wallpaper Scrim (`Theme.kt`, `MainActivity.kt`, `VaultDashboardScreen.kt`):**
  - [x] Defined `EnclaveColorScheme` with paired semantic tokens for Obsidian Dark and Auditor Daylight, exposed via `LocalEnclaveColors`.
  - [x] Preserved pure white (`0xFFFFFFFF`) background and pure black modules for `QRCodeView.kt` across both themes.
  - [x] Rendered custom background wallpaper (`ContentScale.Crop`) behind adaptive scrim (`0xAD0B0F19` dark, `0xBDF8FAFC` daylight) with translucent cards (`0.88f` surface alpha + `1.dp` hairline border).
  - [x] Updated `MainActivity.kt` system bar appearance dynamically to match `themeMode` while preserving `WindowManager.LayoutParams.FLAG_SECURE`.
- [x] **Appearance & Personalization Section (`SettingsScreen.kt`):**
  - [x] High-contrast pill selector for Obsidian Dark vs. Auditor Daylight.
  - [x] 6-swatch ecosystem accent color selector with active ring, checkmark, and TalkBack descriptions.
  - [x] Photo picker launcher (`ActivityResultContracts.PickVisualMedia(ImageOnly)`) to set custom background photo, with clear button when set.
- [x] **Lifecycle Unit Tests:**
  - [x] `testAppearanceAndWallpaperLifecycle` in `MultiModeUnlockAndSettingsTest.kt` verifying defaults, preferences store persistence, file re-hydration, and `EnclaveStore` dispatch lifecycle.

---

## Milestone 11: Outbox Sync Flush & Universal Handles RFC-006 (COMPLETE)
- [x] **Universal Handle & NIP-05 Metadata (`RFC-006`):**
  - [x] Extended `Persona`, `PersonaCacheStore` (`CachedPersonaItem`), and `PeerContact` in `:enclave-core` with optional `handle: String?` and `nip05: String?`.
  - [x] Displayed `@handle` badges on active signer cards (`VaultDashboardScreen.kt`), Simple Mode pager cards, `MyContactQrDialog.kt`, and `ContactsDialog.kt`.
  - [x] Encoded `&handle=...&nip05=...` query parameters into `iyoucontact://add` QR links across inline panes and modal dialogs.
  - [x] Updated `DeepLinkRouter.kt` to parse `handle` and `nip05` query parameters from both custom scheme (`iyoucontact://add`) and universal link (`https://chat.iyou.me/`).
- [x] **Sync Rust UniFFI `sign_sync_delta` & Kotlin Bindings (`rust/did_rust_uniffi/`):**
  - [x] Mirrored `did_rust_uniffi` (`SignedSyncDeltaFfi`, `sign_sync_delta`, `build_sync_delta_relay_event`, and `PairingManifestPersonaFfi` handle/nip05 fields).
  - [x] Ran `cargo test` verifying all 5 test suites pass.
  - [x] Regenerated Kotlin UniFFI bindings in `app/src/main/java/uniffi/did_rust_uniffi/did_rust_uniffi.kt` via `./scripts/build_did_rust_android.sh`.
- [x] **Outbox Sync Service & Settings UI (`:enclave-core` & `SettingsScreen.kt`):**
  - [x] Implemented `HomeSyncFlushService.kt` in `:enclave-core` (`DefaultHomeSyncFlushService` and `DeterministicMockHomeSyncFlushService`) signing queued items via `DidRustBridge.signSyncDelta`, building `kind: 24133` Nostr relay events, publishing to `relayEndpoints` (4-second timeout), and clearing delivered items.
  - [x] Handled offline fallback by constructing `iyouhome://sync?delta=...` payload URIs.
  - [x] Wired `EnclaveIntent.FlushHomeSyncOutbox`, `EnclaveIntent.GenerateOfflineSyncQr`, and `EnclaveIntent.DismissOfflineSyncQr` in `EnclaveStore.kt`.
  - [x] Added **Desktop Pairing & Outbox Sync** section in `SettingsScreen.kt` with "Sync Now" and "Offline Sync QR" actions and modal offline delta QR dialog.
- [x] **Verification & Unit Tests:**
  - [x] `UniversalHandleAndOutboxSyncTest.kt` verifying RFC-006 handle/nip05 persistence, deep-link router parsing, online outbox flush drain, offline QR generation, and `EnclaveStore` MVI dispatching.

---

## Milestone 12: Portable Verifiable Credential Pocket & Remote Web Session Kill-Switch (COMPLETE)
- [x] **Portable Verifiable Credential Storage & Manifest Sync (`:enclave-core`):**
  - [x] Implemented `StoredCredential` model and parser from W3C VC JSON format with validity calculation (`isExpired`, `formattedValidity`).
  - [x] Implemented `FileCredentialStore` in `:enclave-core` persisting to `credentials.json` with strict Level 0 Air-Gap invariant enforcement (`AirGapViolation` thrown if Level 0 master anchor DID is bound as credential subject).
  - [x] Updated `PairedVaultManifest` and `EnclaveStore.importManifest(...)` to hydrate credentials from `PairingManifestV2`.
  - [x] Extended `DeepLinkRouter.kt` to parse `iyoucred://import?vc=...` (supporting base64url and raw JSON) and `iyoucred://present?challenge=...&type=...&callback=...`.
  - [x] Declared `iyoucred://` scheme in `app/src/main/AndroidManifest.xml`.
- [x] **Sync Rust UniFFI Credential Presentation & Session Kill-Switch (`rust/did_rust_uniffi/`):**
  - [x] Mirrored `did_rust_uniffi` (`sign_credential_presentation` with Level 0 fail-closed guard, `build_session_kill_switch_event`, `credentials_json` in `PairedVaultManifestFfi`, and `AirGapViolation` in `DidFfiError`).
  - [x] Ran `cargo test` verifying all 7 test suites pass cleanly.
  - [x] Regenerated Kotlin UniFFI bindings in `app/src/main/java/uniffi/did_rust_uniffi/did_rust_uniffi.kt` via `./scripts/build_did_rust_android.sh`.
  - [x] Updated `LiveDidRustBridge.kt` and `DeterministicMockDidRustBridge.kt` implementing VP signing and kill-switch Nostr event building.
- [x] **Credentials Pocket UI & Remote Session Kill-Switch (`:app`):**
  - [x] Created `CredentialsDialog.kt` (accessible from `SettingsScreen.kt` and tablet split-cockpit `DetailPaneTab.CREDENTIALS`) displaying stored W3C credentials, type badges, issuer DIDs, validity pills, and deletion controls.
  - [x] Created `CredentialPresentationDialog.kt` and `CredentialImportDialog` mounted in `MainAppScreen.kt` for selective presentation approvals and inbound credential imports.
  - [x] Added **"Revoke Active Web Sessions"** kill-switch button in `SettingsScreen.kt` requiring confirmation before signing and broadcasting `kind: 24133` Nostr revocation events and queuing a `PendingSyncItem(kind = SESSION_REVOCATION)` into outbox.
- [x] **Comprehensive Verification & Unit Tests:**
  - [x] `CredentialAndKillSwitchTest.kt` verifying `StoredCredential` parsing/expiry, `FileCredentialStore` persistence and Level 0 air-gap rejection, `DeepLinkRouter` `iyoucred://` import/present parsing, `DeterministicMockDidRustBridge` crypto guards, and `EnclaveStore` end-to-end MVI flow.

---

## Milestone 13: Full-App Accent Immersion & Dynamic Launcher Icon Switching (COMPLETE)
- [x] **Full-App Accent Immersion (`:app` UI Audit & Migration):**
  - [x] Audited and migrated all hardcoded `PrimaryBlue` / `0xFF2563EB` interactive buttons, confirm actions, links, checkmarks, and badges to `LocalEnclaveColors.current.accent` across all screens:
    - [x] `VaultDashboardScreen.kt`: Active Signer card with subtle `colors.accent.copy(alpha = 0.10f)` ambient tint, `1.5.dp` `colors.accent.copy(alpha = 0.35f)` border highlight, and `ACTIVE SIGNER` eyebrow text; `QuickActionButton` primary container & non-primary icons; `SimpleModeCard` border, tier badge, hero icon tint, and handle badge; `+ New (L2)` and `+ New Persona (L2)` action buttons; `InlineMyContactQrPane`, `InlineContactsPane`, and `InlineDesktopPairingPane`.
    - [x] `SettingsScreen.kt`: "Match App Icon to Accent" switch track tint, share identity card icon, grace window selection pills, persona label edit links and save buttons, passphrase unlock dialog buttons, and challenge completion buttons.
    - [x] `MyContactQrDialog.kt`: persona switcher pills, QR card handle badge & level subtitle, and Copy Contact Link primary button.
    - [x] `ContactsDialog.kt`: share identity card action, search input focus border, @handle badge, and Level 1 trust badge.
    - [x] `ShareIdentityCardDialog.kt`: Level 0.5 Trusted Alliance card border & active title, persona selection checkboxes `checkedColor`, and Copy Disclosure Card primary button.
    - [x] `VaultBackupDialog.kt`: tab switcher active container, export passphrase focused borders, encrypt & copy buttons, and restore passphrase focused borders.
    - [x] `FirstUseGraceWindowDialog.kt`: replaced hardcoded `EnclaveAccentViolet` with dynamic `LocalEnclaveColors.current.accent`, option card border & ambient tint, and primary confirm action.
    - [x] `ContactConfirmationDialog.kt`, `DisclosureCardClaimDialog.kt`, `ChallengeApprovalDialog.kt`, `AirlockInviteDialog.kt`, `OnboardingScreen.kt`, `QRScannerScreen.kt`, `QRCodeView.kt`, `DesktopPairingDialog.kt`, and `MainAppScreen.kt`.
    - [x] Preserved strict security lock posture tokens: Emerald (`0xFF10B981`) for unlocked status, Amber (`0xFFF59E0B`) for locked status, and Crimson (`0xFFEF4444`) for Panic Lock and error states.
- [x] **Dynamic Launcher Icon Switching (`<activity-alias>` & `PackageManager`):**
  - [x] Sourced color-tinted triskelion icons from `../iyou_icons/` (`sovereign_violet.png`, `royal_indigo.png`, `emerald_green.png`, `oceanic_teal.png`, `golden_amber.png`, `ruby_rose.png`) and generated assets across all density buckets (`drawable/`, `mipmap-mdpi/`, `mipmap-hdpi/`, `mipmap-xhdpi/`, `mipmap-xxhdpi/`, `mipmap-xxxhdpi/`) plus `mipmap-anydpi-v26/` adaptive XML definitions.
  - [x] Declared 6 `<activity-alias>` launcher components (`MainActivityViolet` [enabled=true default], `MainActivityIndigo`, `MainActivityEmerald`, `MainActivityTeal`, `MainActivityAmber`, `MainActivityRose`) targeting `.MainActivity` in `app/src/main/AndroidManifest.xml`.
  - [x] Implemented `LauncherIconManager.kt` using `PackageManager.setComponentEnabledSetting` with `DONT_KILL_APP`.
  - [x] Persisted `syncAppIconToTheme: Boolean` (default `true`) in `EnclavePreferencesStore` / `EnclaveViewState`, handled `EnclaveIntent.SetSyncAppIconToTheme`, and integrated reactive update in `MainActivity.kt`.
  - [x] Added **"Match App Icon to Accent"** switch in `SettingsScreen.kt` under Appearance & Personalization.
- [x] **Verification & Unit Tests:**
  - [x] `testSyncAppIconToThemePreferencesAndIntent` in `MultiModeUnlockAndSettingsTest.kt` verifying preferences persistence and MVI intent dispatching.

---

## Milestone 14: 7-Icon Opt-In Switch, Step-Up Panic Lock & §5.5 Safeguards (COMPLETE)
- [x] **Classic B&W Default Icon + Full 6-Color Launcher Icons (`AndroidManifest.xml`, `LauncherIconManager.kt`, `EnclavePreferencesStore.kt`):**
  - [x] Restored classic monochrome black-and-white yin-yang triskelion `ic_launcher` as default enabled launcher component via 7th `<activity-alias>` (`.MainActivityClassic`).
  - [x] Added 6 color-graded launcher variants (`.MainActivityViolet` with `@mipmap/ic_launcher_violet`, `.MainActivityIndigo`, `.MainActivityEmerald`, `.MainActivityTeal`, `.MainActivityAmber`, `.MainActivityRose`), all initially disabled (`android:enabled="false"`).
  - [x] Changed `syncAppIconToTheme` default to `false` in `EnclavePreferencesStore` and `EnclaveViewState`. When toggled ON in `SettingsScreen.kt`, active accent color enables matching color variant; when toggled OFF, restores `.MainActivityClassic`.
  - [x] Updated `LauncherIconManager.kt` with `CLASSIC_ALIAS` and 7-alias switching logic.
- [x] **Context-Aware Bottom Action & Step-Up Panic Lock (`EnclaveStore.kt`, `VaultDashboardScreen.kt`, `EnclaveSessionManager.kt`):**
  - [x] Added persisted `isStepUpLockActive: Boolean` (default `false`) and `hasConfiguredPin: Boolean` to `EnclavePreferencesStore`, `EnclaveViewState`, and `EnclaveStore`.
  - [x] When Unlocked: Tapping **Panic Lock** zeroizes volatile seed buffer, locks enclave, and activates `isStepUpLockActive = true` (requiring passphrase/PIN verification on next unlock when a passphrase/PIN is configured).
  - [x] When Locked: Replaced inactive bottom red button in `VaultDashboardScreen.kt` with interactive **Unlock Enclave** button. Surfaced **"Step-Up Protection Active — Passphrase Required"** amber badge when `isStepUpLockActive == true`, and one-tap **"Step-Up Lock (Require PIN)"** button when locked in `biometric_only` mode with a configured PIN.
- [x] **`OMNI-ENCLAVE-SPEC-V1` §5.5 Pairing Warnings, Consolidation & Companion Unpair (`:enclave-core` & `:app`):**
  - [x] **Full Root Seed Custody & Consolidation Gate (`DesktopPairingDialog.kt`):**
    - [x] Added custody distinction card contrasting `PairingManifestV2` full root seed mirroring against `m/iyou/dependent/<index>` leaf provisioning and `iyouauth://sign` login before ingesting a pairing manifest.
    - [x] On an already-initialized phone, surfaced **Consolidate with `iyou_home` Enclave** warning with one-tap **"Export `.iyoubackup` First"** button and confirmation checkbox.
  - [x] **Symmetrical "Unpair & Wipe This Companion" (`SettingsScreen.kt` & `EnclaveStore.kt`):**
    - [x] Added high-friction safeguard dialog requiring typing `UNPAIR` (case-insensitive) and local PIN/passphrase verification (if configured).
    - [x] Emitted signed Nostr `kind: 24133` self-revocation event (`["t", "iyou-device-unpair"]`, `["d", device_did]`) broadcast across relays.
    - [x] Zeroized session memory, wiped Keystore seed, contacts, persona cache, credentials, outbox, and reset back to onboarding (`EnclaveStatus.Uninitialized`).
- [x] **Verification & Unit Tests:**
  - [x] Unit tests in `MultiModeUnlockAndSettingsTest.kt` verifying `syncAppIconToTheme` default `false` and toggling, `isStepUpLockActive` activation on `PanicLock`, fail-closed unlock enforcement, and `UnpairAndWipeCompanion` state reset.
  - [x] Verified all 7 `did_rust_uniffi` Cargo tests pass cleanly.
  - [x] All 7 Rust UniFFI cryptographic test suites passed (`cargo test`).
