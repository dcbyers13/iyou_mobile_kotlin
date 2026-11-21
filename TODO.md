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
