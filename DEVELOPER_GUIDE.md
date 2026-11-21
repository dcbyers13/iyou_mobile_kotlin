# DEVELOPER GUIDE: iyou_mobile_kotlin

Welcome to `iyou_mobile_kotlin`, the native Android Pocket Enclave and Sovereign Companion for the `iyou` ecosystem. This guide provides comprehensive instructions for developers and systems engineers.

---

## 1. Prerequisites & Environment Setup

### Required Tools
- **macOS Sonoma (14.0+) / Sequoia (15.0+) or Linux (Ubuntu 22.04+)**
- **Java Development Kit (JDK 17 or 21):** OpenJDK or Temurin recommended.
- **Gradle 8.7+ (or use included `./gradlew`):**
  Install via Homebrew:
  ```bash
  brew install openjdk@17 gradle
  sudo ln -sfn /usr/local/opt/openjdk@17/libexec/openjdk.jdk /Library/Java/JavaVirtualMachines/openjdk-17.jdk
  ```
  Or via SDKMAN:
  ```bash
  sdk install java 17.0.12-tem
  sdk install gradle 8.11.1
  ```
- **Rust Toolchain (1.95+):** Installed via `rustup`.
  Ensure Android cross-compilation targets are added:
  ```bash
  rustup target add aarch64-linux-android x86_64-linux-android
  ```
- **Android Studio (Ladybug / Meerkat+) & Android NDK (r26b or r27c+):**
  Install Android SDK Platform 35 and NDK via Android Studio SDK Manager or CLI:
  ```bash
  $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --install "platforms;android-35" "build-tools;35.0.0" "ndk;27.0.12077973"
  ```
- **Environment Variables:**
  Add to your `~/.zshrc` or `~/.bash_profile`:
  ```bash
  export ANDROID_HOME="$HOME/Library/Android/sdk"
  export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.0.12077973"
  export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
  ```

---

## 2. Architecture & Multi-Module Structure

`iyou_mobile_kotlin` is strictly bifurcated into two modules:

```text
iyou_mobile_kotlin/
├── settings.gradle.kts              # Multi-module settings (:enclave-core, :app)
├── build.gradle.kts                 # Root build configuration
├── gradle.properties                # JVM & AndroidX build flags
├── gradlew                          # POSIX Gradle wrapper script
├── gradlew.bat                      # Windows Gradle wrapper script
├── scripts/
│   └── build_did_rust_android.sh   # SEC-003 UniFFI Android builder & NDK compiler
├── vendor/
│   └── did_rust/                    # Upstream cryptographic core (pinned to 1a7034a0965d53eeced6d1b1ff384de587ac9e0c)
├── rust/
│   └── did_rust_uniffi/             # UniFFI wrapper crate (identical .udl to iyou_mobile_swift)
├── enclave-core/                    # Pure JVM Kotlin library (0 Android UI dependencies)
│   ├── build.gradle.kts             # JVM Gradle spec
│   ├── src/main/kotlin/me/iyou/mobile/core/
│   │   ├── domain/models/           # Persona, AuthChallenge, AirlockInvite, PeerContact, PendingSyncItem
│   │   ├── domain/state/            # EnclaveStatus, EnclaveViewState, EnclaveIntent, EnclaveStore
│   │   ├── domain/usecases/         # SignChallengeUseCase, PairDesktopEnclaveUseCase, RedeemInviteUseCase
│   │   ├── crypto/                  # SecureSeedBuffer, SeedStore, EnclaveSessionManager, DidRustBridge
│   │   ├── network/                 # IdpVerifyClient, RelayProber, PairingHandshakeService
│   │   ├── storage/                 # ContactStore, PersonaCacheStore, HomeSyncOutboxStore, Preferences
│   │   └── router/                  # DeepLinkRouter
│   └── src/test/kotlin/me/iyou/mobile/core/
│       └── ...                      # Pure JVM unit & parity test suite (JUnit 5 + coroutines-test)
└── app/                             # Android Jetpack Compose Application Shell
    ├── build.gradle.kts             # Android application spec (Material 3, Biometrics, CameraX, JNA)
    └── src/main/
        ├── AndroidManifest.xml      # FLAG_SECURE, allowBackup=false, intent-filters
        ├── res/                     # Mipmap triskelion icons, backup rules, dark theme
        └── java/
            ├── me/iyou/mobile/      # MainActivity, AppEnvironment
            ├── me/iyou/mobile/crypto# KeystoreSeedStore (StrongBox + TEE fallback), LiveDidRustBridge
            ├── me/iyou/mobile/ui/   # Dark-slate theme, VaultDashboard, Scanner, Dialogs
            └── uniffi/              # Kotlin UniFFI bindings generated from did_rust_uniffi.udl
```

### Why Pure Headless `:enclave-core`?
- **100% CLI Verification:** `:enclave-core` compiles and runs complete test suites natively on host JVM without an Android emulator or device attached via `./gradlew :enclave-core:test`.
- **1:1 Swift Parity:** Every domain model, MVI state, intent, and use case mirrors directly with `iyou_enclave_core` in `../iyou_mobile_swift`.

---

## 3. Building & Cross-Compiling Rust UniFFI

### One-Step Automated Rust UniFFI Compilation
```bash
cd ~/CODE_BASE/iyou_mobile_kotlin
./scripts/build_did_rust_android.sh
```
This script:
1. Verifies `vendor/did_rust` is pinned to commit `1a7034a0965d53eeced6d1b1ff384de587ac9e0c` (`SEC-003`).
2. Generates Kotlin UniFFI bindings in `app/src/main/java/uniffi/did_rust_uniffi/did_rust_uniffi.kt`.
3. Detects Android NDK and cross-compiles shared libraries into:
   - `app/src/main/jniLibs/arm64-v8a/libdid_rust_uniffi.so` (Physical 64-bit ARM devices)
   - `app/src/main/jniLibs/x86_64/libdid_rust_uniffi.so` (Android Studio 64-bit x86_64 emulators)

---

## 4. Running Unit Tests from CLI

### Run Pure JVM Tests (Headless)
```bash
./gradlew :enclave-core:test
```
All unit tests execute under JUnit 5 and verify:
- `DeepLinkRouterTest`: Challenge UUID validation, HTTPS enforcement, 300s TTL expiry, RFC-002 links, and Frame 1/3 pairing URIs.
- `EnclaveSessionManagerTest`: Immediate (0m), 5m, and 15m biometric grace windows, background purge zeroization, and biometric gating.
- `SignChallengeUseCaseTest`: Strict Level 0 Root Anchor blocking, Level 1 signing, and HTTP 200/400/401/403 mappings.
- `PairDesktopEnclaveUseCaseTest`: Decryption, PIN enforcement, and seed persistence.
- `DualModePairingTest`: Nostr kind 24133 event structure and sync outbox queueing.
- `ContactStoreTest` & `ColdBootHydrationTest`: JSON storage parity and unprompted cached persona loading.

---

## 5. Running on Android Emulator & Physical Device

### Open in Android Studio
```bash
open -a "Android Studio" ~/CODE_BASE/iyou_mobile_kotlin
```

### CameraX QR Scanner Testing with Virtual Scene
When testing QR code scanning on an Android Studio Emulator:
1. Open **Virtual Device Manager** in Android Studio.
2. Edit your virtual device (e.g. Pixel 8 Pro).
3. Under **Advanced Settings > Camera**:
   - Set **Back Camera** to `VirtualScene`.
4. Launch the emulator.
5. In the emulator toolbar, open **Extended Controls (...) > Camera > Wall Poster**:
   - Add your QR code image (e.g. an `iyouauth://sign` or `iyouhome://pair` QR code).
6. In `iyou_`, tap **Scan QR**. Point the camera at the poster in the virtual room to scan automatically.
7. Alternatively, use the **manual entry bar** at the bottom of the scanner sheet to paste URIs directly.

### Testing Out-of-Band Flows via `adb` CLI
You can trigger deep links and Universal Links directly into a connected device or booted emulator using `adb`:

```bash
# 1. Trigger an out-of-band authentication challenge (iyouauth://sign)
CHALLENGE_UUID=$(uuidgen)
NEXT_B64=$(echo -n "https://iyou.me/dashboard" | base64)
adb shell am start -a android.intent.action.VIEW \
  -d "iyouauth://sign?ch=${CHALLENGE_UUID}&url=https://idp.iyou.me&next=${NEXT_B64}" \
  me.iyou.mobile

# 2. Trigger an RFC-002 Sovereign Airlock Universal Link
adb shell am start -a android.intent.action.VIEW \
  -d "https://iyou.me/airlock/?invite=inv_sampleAirlockToken123" \
  me.iyou.mobile

# 3. Trigger an iyou_home Desktop Pairing QR (iyouhome://pair)
adb shell am start -a android.intent.action.VIEW \
  -d "iyouhome://pair?frame_id=sample-frame-123&x25519=0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20&nonce=0102030405060708090a0b0c&relay=wss%3A%2F%2Frelay.iyou.me&ver=1" \
  me.iyou.mobile

# 4. Trigger sealed desktop pairing envelope (iyouhome://pair-sealed)
adb shell am start -a android.intent.action.VIEW \
  -d "iyouhome://pair-sealed?frame_id=sample-frame-123&did=did%3Akey%3Az6MkTest&iv=dGVzdF9pdl8xMg%3D%3D&ct=dGVzdF9jdF8zMg%3D%3D&ver=1" \
  me.iyou.mobile
```

---

## 6. Hardware Keystore & Security Details

### StrongBox + TEE Fallback Strategy
1. The app requests `AES-256-GCM` master key generation with `setIsStrongBoxBacked(true)` inside the dedicated Hardware Security Module (HSM).
2. If the host device does not feature a dedicated StrongBox chip, Android throws `StrongBoxUnavailableException`.
3. The keystore provider catches this exception and falls back cleanly to the hardware-backed Trusted Execution Environment (TEE), guaranteeing compatibility across Pixel, Samsung Galaxy, Motorola, and de-googled devices (GrapheneOS / CalyxOS).

### Volatile Memory Zeroization
- All decrypted root seeds are wrapped in `SecureSeedBuffer`.
- On lock, grace window timer expiry, or `Lifecycle.Event.ON_STOP`, the seed byte array is zeroed with `Arrays.fill(bytes, 0.toByte())` and purged from memory.
