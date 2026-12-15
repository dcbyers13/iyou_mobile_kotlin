# iyou_mobile_kotlin Release Checklist

> Track A Release Engineering & Security Verification Gate for `iyou_mobile_kotlin`
> (Kotlin 2.x, Jetpack Compose, UniFFI `did_rust` via JNA). Mirrors
> `iyou_mobile_swift/RELEASE_CHECKLIST.md` 1:1.

---

## 1. `did_rust` Submodule & UniFFI Native Verification (`SEC-003`)

Production `iyou_idp`, `iyou_home`, and `iyou_mobile_kotlin` must all generate
Kotlin UniFFI bindings from the exact pinned `did_rust` commit:

- **Pinned Commit:** `1a7034a0965d53eeced6d1b1ff384de587ac9e0c`

Run before every release build:

```bash
# 1. Verify vendor commit hash matches the SEC-003 pin exactly
git -C vendor/did_rust rev-parse HEAD
# Expected output: 1a7034a0965d53eeced6d1b1ff384de587ac9e0c

# 2. Regenerate Kotlin bindings + cross-compile jniLibs (.so)
./scripts/build_did_rust_android.sh
# Expected: "Verified: vendor/did_rust is pinned to 1a7034a..." and
# app/src/main/jniLibs/{arm64-v8a,x86_64}/libdid_rust_uniffi.so refreshed
```

- [ ] `vendor/did_rust` resolves to `1a7034a0965d53eeced6d1b1ff384de587ac9e0c` with a clean working tree.
- [ ] `app/src/main/java/uniffi/did_rust_uniffi/did_rust_uniffi.kt` is freshly generated from `rust/did_rust_uniffi/src/did_rust_uniffi.udl` (no hand edits).
- [ ] `libdid_rust_uniffi.so` present for every shipped ABI (`arm64-v8a` required; `x86_64` for emulators).
- [ ] Zero custom Kotlin cryptography exists in `:enclave-core` or `:app` (all Ed25519, BIP-340 secp256k1, X25519, HKDF, Argon2id, AES-256-GCM, and GF(256) Shamir math runs in Rust across the UniFFI boundary).

---

## 2. Release Transport & Packaging Audit

- [ ] **Strict HTTPS/WSS in Release:** Verify `allowLoopbackHttp` (`BuildConfig.DEBUG`) strictly gates loopback allowances (`http://127.0.0.1`, `http://localhost`, `http://10.0.2.2`, `ws://` equivalents) across:
  - `enclave-core/.../router/DeepLinkRouter.kt` (`iyouauth://sign` origin + `next`, `iyouauth://sign-event` return/relay, `iyoucred://present` callback, `iyouhome://pair` Frame 1 relay, Universal Links)
  - `enclave-core/.../domain/usecases/ManualSignChallengeUseCase.kt` (submit-origin re-validation)
  - `enclave-core/.../storage/EnclavePreferencesStore.kt` (both `saveRelayEndpoints` validation and cold-boot hydration filtering)
- [ ] **Cleartext lockdown (`app/src/main/AndroidManifest.xml`):**
  - `android:usesCleartextTraffic="false"` on `<application>`.
  - `android:networkSecurityConfig="@xml/network_security_config"` with `cleartextTrafficPermitted="false"`.
  - Debug override (`app/src/debug/res/xml/network_security_config.xml`) is packaged in debug builds only; verify it never leaks into the Release AAB (`bundletool dump manifest` / APK Analyzer).
- [ ] **Backup lockdown:** `android:allowBackup="false"` plus `dataExtractionRules` / `fullBackupContent` exclusions present.
- [ ] **R8 / ProGuard (`app/build.gradle.kts`, `app/proguard-rules.pro`):**
  - Release: `isMinifyEnabled = true`, `isShrinkResources = true`.
  - Keep rules preserve `uniffi.did_rust_uniffi.**`, `com.sun.jna.**`, native methods, and `kotlinx.serialization` generated serializers for `me.iyou.mobile.core.**` DTOs.
  - Confirm `:app:minifyReleaseWithR8` (via `assembleRelease`) completes with no missing-class or stripped-serializer errors.
- [ ] **`FLAG_SECURE`:** `MainActivity` sets `WindowManager.LayoutParams.FLAG_SECURE` (recents/task-switcher and screen-recording capture blocked); confirm on device (Section 5).
- [ ] **Brand Hygiene:** Confirm zero uppercase or mixed-case variants (`IYou` / `iYou`) across Kotlin, XML, Rust, docs, and Gradle files; branding is strictly lowercase `iyou` / `iyou_` / `iyou.me`.

---

## 3. Automated CLI Verification Gates

Run all gates and require zero errors:

```bash
export JAVA_HOME=<temurin-17>/Contents/Home   # provision Temurin JDK 17 if needed
export ANDROID_HOME=~/Library/Android/sdk

# 1. Headless core + Track A conformance suite (pure JVM)
./gradlew :enclave-core:test

# 2. Debug + Release Kotlin compilation
./gradlew :app:compileDebugKotlin :app:compileReleaseKotlin

# 3. Rust FFI unit tests
cargo test --manifest-path rust/did_rust_uniffi/Cargo.toml

# 4. Release packaging smoke (R8 minification + unsigned APK assembly)
./gradlew :app:assembleRelease
```

- [ ] `:enclave-core:test` passes 100%, including `TrackAConformanceTest` (PairingManifestV2 hydration + delta, 2-of-3 Shamir, kind `9113` revocation, RFC-005 dependent-leaf lockout, strict Release transport).
- [ ] Debug and Release Kotlin compilation succeed with zero errors.
- [ ] `assembleRelease` (R8) succeeds; inspect `app/build/outputs/mapping/release/mapping.txt` to confirm `uniffi.did_rust_uniffi` and JNA symbols survived.
- [ ] `cargo test` passes in `rust/did_rust_uniffi`.

---

## 4. Play Store App Bundle (`.aab`) Signing

1. **Identity & versioning (`app/build.gradle.kts`):**
   - `applicationId = "me.iyou.mobile"`, `namespace = "me.iyou.mobile"`.
   - Bump `versionName` (semantic release version) and increment `versionCode` (monotonic Play build number) before every upload.
2. **Upload key (never commit keystore material):**
   - Keep the upload keystore outside the repo (CI secret / hardware-backed vault); reference it only via Gradle properties or environment variables (`signingConfigs.release` with `storeFile` / `storePassword` / `keyAlias` / `keyPassword` from env, `enableV2Signing` default).
   - Enroll in **Play App Signing** (Google holds the final app signing key; the upload key only authenticates uploads).
   - Back up the upload key + passwords offline; losing the upload key requires a Play Console upload-key reset.
3. **Build & verify the bundle:**

```bash
./gradlew :app:bundleRelease
# Expected: app/build/outputs/bundle/release/app-release.aab

# Inspect signing + contents without installing
jarsigner -verify -certs app/build/outputs/bundle/release/app-release.aab
/opt/android-sdk/build-tools/<ver>/aapt2 dump badging app/build/outputs/bundle/release/app-release.aab
bundletool validate --bundle=app/build/outputs/bundle/release/app-release.aab
```

- [ ] `.aab` built from a clean tree at the pinned `did_rust` commit; `bundletool validate` passes.
- [ ] `aapt2 dump badging` shows the bumped `versionCode`/`versionName` and the expected ABI splits with `libdid_rust_uniffi.so`.
- [ ] Upload to Play Console **Internal testing** first; confirm the listing/encryption declarations match the strict-transport posture (`usesCleartextTraffic=false`, HTTPS/WSS-only release networking; confirm legal export classification before public distribution if encryption scope expands).

---

## 5. Physical Device Verification Gates (Android — Release Build)

Execute every check on a physical Android device (StrongBox-capable flagship preferred; TEE fallback device second) running a **Release** build installed from the signed `.aab`/APK:

1. **Cold Boot & Hardware Keystore Custody:**
   - [ ] Fresh install lands in Welcome Wizard (uninitialized) with zero biometric prompts.
   - [ ] Creating a new enclave stores the 32-byte seed under an Android Keystore master key (`setIsStrongBoxBacked(true)` attempted, TEE fallback clean on older devices).
   - [ ] App kill + cold relaunch renders cached personas with **0** biometric prompts; unlocking triggers at most **1** biometric prompt.
   - [ ] Grace Window `0m` + backgrounding immediately zeroizes RAM (`SecureSeedBuffer` wipe) and locks the enclave; `5m`/`15m` windows retain then expire.
   - [ ] Recents/task-switcher thumbnails and screen recording show blank (`FLAG_SECURE` enforced).
2. **Anti-Coercion Local Unlock Gates:**
   - [ ] Switch to passphrase-only (Argon2id `ver: 2`): biometrics are bypassed and unlocking requires the ≥ 6-char passphrase.
   - [ ] Switch to biometric-plus-passphrase: requires biometrics followed by passphrase.
   - [ ] Panic Lock enforces step-up lock immediately.
3. **OOB Authentication & Deep-Link Event Signing (`iyouauth://`):**
   - [ ] Scan a live `iyouauth://sign` QR from `iyou.me` / satellite PWA; verify Level 0 is excluded, Level 1 signs the VP, HTTP 200 promotes the session, and the browser returns to `next`.
   - [ ] Verify the Release build **rejects** `http://127.0.0.1:8000` and `ws://127.0.0.1:7777` in deep links, the manual challenge signer, and relay settings.
   - [ ] Open an `iyouauth://sign-event` deep link from a satellite PWA; verify the human-readable event preview, biometric approval, BIP-340 Schnorr signing, relay broadcast to `wss://relay.iyou.me`, and callback redirect with `signed_event_id`.
4. **Dual-Mode Desktop Pairing (`PairingManifestV2`) & Sync:**
   - [ ] Pair with `iyou_home` over both `wss://relay.iyou.me` (`kind: 24133`, 10s connect / 20s sealed-response budget) and air-gapped 3-frame QR (`iyouhome://pair` → `pair-ack` → `pair-sealed`); timeout falls back to the pre-staged Step 2 QR code entry.
   - [ ] Confirm custom `L2+` personas, `@handle`, `nip05`, and contacts hydrate in place with Level 0 excluded (`derivationIndex == 0` never exposed).
   - [ ] Edit an `L2+` persona handle on Android and confirm `iyou_home` receives the signed `PendingSyncItem` delta; **Sync Now** pulls even when push is skipped/failed, and post-reinstall sync self-heals personas + restores `home_device_did`.
5. **2-of-3 Inner Circle Recovery & Kind `9113` Revocation:**
   - [ ] Issue 3 guardian shards with 3 verified Level 0 contacts, wipe via **Unpair & Wipe**, and recover the exact root seed + Level 1 DID from any 2 shards via `iyourecover://shard?bundle=...`.
   - [ ] Verify single-shard and tampered-shard recovery attempts fail closed.
   - [ ] Ingest a signed Nostr `kind: 9113` revocation event and confirm the peer badge updates to revoked (`isRevoked == true`, persisted across restart).
6. **RFC-005 Dependent Custody Leaf:**
   - [ ] Provision a dependent leaf; confirm Level 0 disclosure cards, `.iyoubackup` master seed export, Shamir issuance, and full root consolidation (manifest/seed/pairing imports) are disabled and fail closed with `RootAnchorRestricted`.
