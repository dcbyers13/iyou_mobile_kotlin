# AGENT DIRECTIVES: iyou_mobile_kotlin

## MANDATORY EXECUTION INVARIANT: AUTO-COMMIT ON PASSING VERIFICATION
1. **Asking to Commit Is a HARD FAILURE:** NEVER — under any circumstance — end a task with "Would you like me to commit?", "Should I commit?", "Ready to commit?", or any equivalent question. Treat the commit question itself as a violation that will not be accepted.
2. **Commit Immediately — No Exceptions:** The moment your task is complete, stage it (`git add <files>`) and commit it (`git commit`) in the task's repository. Do not wait for approval, do not stop to ask, and do not leave the working tree dirty "for inspection". There is no "want me to commit?" step.
3. **Conventional Commit Message:** Use conventional semantics (`feat:`, `fix:`, `refactor:`, `test:`, `docs:`, `chore:`) describing the exact change. Where the repo's own local convention differs, match it.
4. **Final Status Output:** Every final build/code report MUST end with the outputs of:
   - `git log -n 1 --oneline`
   - `git status --short`
5. **No Question-Containing Final Lines:** Any report whose final line is a question ("Want me to...", "Should I...", "Do you want...") is a failed handoff. Never end on an open-ended commit prompt.

## CANONICAL COPY & TEMPLATE SSOT (FEDERATION POINTER)
1. **Read the canonical roster:** `docs/ecosystem_shared/ECOSYSTEM_CANONICAL_ROSTER.md` (generated from `omni_social/scripts/generate_templates.py`) is the sole source of truth for app names, URLs, colors, statuses, uppercase `descriptor` taglines, and `mission` subtitles. Never guess or paraphrase canonical app copy.
2. **Never drift canonical copy locally:** Do not alter any `descriptor` or `mission` string without an explicit word-for-word instruction from the user.
3. **Never hand-edit generated templates:** `_ecosystem_bar.html`, `_standard_header.html`, `_footer.html`, `_persona_enclave.html`, and `_tailwind_safe_init.html` are generated artifacts. Apply approved changes centrally in `omni_social`.

---

## ARCHITECTURAL INVARIANTS & SECURITY CONTRACTS

### 1. Brand Hygiene
- Always use all-lowercase `iyou` or `iyou_` across code comments, UI copy, identifiers, and documentation. Never use uppercase or CamelCase variants.

### 2. `did_rust` Submodule & UniFFI Parity (`SEC-003`)
- Production `iyou_idp` (`crates/did_rust`) and `iyou_home` (`libs/did_rust`) are pinned to commit `1a7034a0965d53eeced6d1b1ff384de587ac9e0c`.
- `iyou_mobile_kotlin` must generate Kotlin UniFFI bindings from this exact commit (`did_rust_uniffi.udl`).
- **Zero Custom Crypto:** Never hand-roll Ed25519 key derivation (`SHA-256(root_seed || LE(N))`), multicodec `did:key:` (`0xed01`) encoding, or RFC 8785 JCS canonical JSON serialization in Kotlin. All cryptographic primitives and W3C Verifiable Presentation (VP) construction cross the UniFFI boundary into `did_rust`.

### 3. Android Hardware Keystore Boundary (StrongBox + TEE Fallback & Memory Custody)
- Android Keystore co-processors store the master key wrapping the 32-byte Ed25519 root seed using AES-256-GCM.
- Attempt `setIsStrongBoxBacked(true)` and catch `StrongBoxUnavailableException` (or `ProviderException`) to fall back cleanly to hardware-backed TEE so both modern flagships and older/budget devices work seamlessly.
- Implement a `SecureSeedBuffer` wrapper with explicit volatile zeroization via `Arrays.fill(bytes, 0.toByte())` on wipe/close.
- Enforce seed custody via `EnclaveSessionManager` with user-configurable biometric grace window (`0m` immediate lock, `5m`, or `15m`) that zeroes and purges the in-memory seed immediately on timer expiry, manual panic lock, or application background transition (`Lifecycle.Event.ON_STOP`).
- Set `WindowManager.LayoutParams.FLAG_SECURE` on `MainActivity` to prevent Android's Recents task-switcher or background screen recorders from capturing sensitive enclave views.
- Configure `android:allowBackup="false"` and explicit `android:dataExtractionRules` / `android:fullBackupContent` exclusions to block cloud backup leaks.

### 4. Project Zero (`iyou_zero`) Persona Hierarchy & Desktop Pairing
- Mirror `iyou_home` deterministic derivation paths inside `did_rust`:
  - **Level 0 (Index 0 — Root Anchor):** Air-gapped master anchor; enforce structural domain guard (`EnclaveError.RootAnchorRestricted`) that strictly refuses routine OOB challenge signing with Level 0.
  - **Level 1 (Index 1 — Public Persona):** Default active signer for `iyouauth://sign` OOB challenges, `iyou_poly`, and `iyou_name`.
  - **Level 2+ (Index 2..N — Contextual Personas):** Derived pseudonymous personas for `iyou_wun`, `iyou_chat`, etc.
- Support dual-mode desktop pairing QR scan ("Link Mobile Enclave") from `iyou_home`: Nostr `kind: 24133` relay signaling with 4s timeout + air-gapped `iyouhome://pair-ack` QR/URI fallback.

### 5. Level 2 OOB QR, Universal Link & Airlock Handshake (`iyouauth://sign` → `/auth/mobile-verify/`)
- **Inbound Challenge URI:** Parse `iyouauth://sign?ch=<challenge_uuid>&url=<idp_origin>&next=<base64(next_url)>` (300s TTL, single-use). Validate scheme (`iyouauth`), host (`sign`), non-empty `ch` UUID, HTTPS `url` origin (allowing `http://127.0.0.1`, `http://localhost`, `http://10.0.2.2` only in debug builds), and `createdAt` + 300s expiry.
- **Inbound RFC-002 Airlock Invite Links:** Parse App/Universal Links formatted as `https://iyou.me/airlock/?invite=<base64url_token>` to inspect sponsor DID/expiry locally via `did_rust` and redeem access.
- **Outbound Verification Request (`POST {idp_origin}/auth/mobile-verify/`):** Strict HTTP status code mapping (`SEC-001`): 200 (solved), 400 (expired/replayed), 401 (signature mismatch), 403 (Sovereign Airlock active).

### 6. Service Enclave Scope & Swift Parity
- **Zero WebView Wrapper:** Never embed WebViews wrapping satellite web applications; satellites remain standalone PWAs in Chrome/Firefox.
- **Clean Architecture / MVI Parity:** Keep `:enclave-core` 100% free of Android UI frameworks (`androidx.compose.*`, `android.view.*`) so `./gradlew :enclave-core:test` executes natively on pure JVM and every model, state enum, intent, and use case mirrors 1:1 with `iyou_mobile_swift`.

### 7. CLI Build & Test Commands
```bash
# Build pure JVM core library
./gradlew :enclave-core:build

# Run complete test suite on pure JVM
./gradlew :enclave-core:test

# Generate Kotlin UniFFI bindings & cross-compile native Android libraries
./scripts/build_did_rust_android.sh
```
