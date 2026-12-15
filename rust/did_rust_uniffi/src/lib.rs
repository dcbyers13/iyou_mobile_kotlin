use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use base64::{
    engine::general_purpose::{STANDARD as base64, URL_SAFE_NO_PAD as base64url},
    Engine as _,
};
use ed25519_dalek::{Signature, Signer, SigningKey, Verifier, VerifyingKey};
use hkdf::Hkdf;
use k256::schnorr::SigningKey as SecpSigningKey;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::sync::Mutex;
use x25519_dalek::{PublicKey as X25519PublicKey, StaticSecret};
use zeroize::Zeroizing;

pub const PAIRING_HKDF_INFO: &[u8] = b"iyou-home/pair/v1";
pub const NOSTR_KIND_PAIRING: u64 = 24133;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct DerivedPersonaFfi {
    pub did_key: String,
    pub public_key_hex: String,
    pub nostr_pubkey_hex: String,
    pub derivation_index: u32,
    pub level: u32,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct AirlockInviteFfi {
    pub raw_token: String,
    pub sponsor_did: String,
    pub issued_at_epoch: i64,
    pub expires_at_epoch: i64,
    pub scope: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct MobilePairingSessionFfi {
    pub session_id: String,
    pub mobile_x25519_pub_hex: String,
    pub ack_uri: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SealedEnvelopeFfi {
    pub frame_id: String,
    pub device_did: String,
    pub iv_b64: String,
    pub ciphertext_b64: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct SignedSyncDeltaFfi {
    pub device_did: String,
    pub payload_json: String,
    pub signature_b58: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct PairingManifestPersonaFfi {
    pub profile_id: String,
    pub name: String,
    pub level: u32,
    pub derivation_index: u32,
    pub active: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub handle: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub nip05: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub display_name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub avatar_url: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub banner_url: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub bio: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub did_key: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub nostr_pubkey_hex: Option<String>,
}

fn parse_manifest_persona(item: &Value) -> PairingManifestPersonaFfi {
    let profile_id = item.get("profile_id").or_else(|| item.get("id")).and_then(|v| v.as_str()).unwrap_or("").to_string();
    let name = item.get("name").or_else(|| item.get("label")).or_else(|| item.get("profile_name")).and_then(|v| v.as_str()).unwrap_or("").to_string();
    let level = item.get("level").and_then(|v| v.as_u64()).unwrap_or(2) as u32;
    let derivation_index = item.get("derivation_index").or_else(|| item.get("index")).and_then(|v| v.as_u64()).unwrap_or(2) as u32;
    let active = item.get("active").and_then(|v| v.as_bool()).unwrap_or(false);
    let handle = item.get("handle").and_then(|v| v.as_str()).map(|s| s.to_string());
    let nip05 = item.get("nip05").and_then(|v| v.as_str()).map(|s| s.to_string());
    let display_name = item.get("display_name").and_then(|v| v.as_str()).map(|s| s.to_string());
    let avatar_url = item.get("avatar_url").and_then(|v| v.as_str()).map(|s| s.to_string());
    let banner_url = item.get("banner_url").and_then(|v| v.as_str()).map(|s| s.to_string());
    let bio = item.get("bio").and_then(|v| v.as_str()).map(|s| s.to_string());
    let did_key = item
        .get("did_key")
        .or_else(|| item.get("did"))
        .and_then(|v| v.as_str())
        .map(|s| s.to_string());
    let nostr_pubkey_hex = item
        .get("nostr_pubkey_hex")
        .and_then(|v| v.as_str())
        .map(|s| s.to_lowercase());
    PairingManifestPersonaFfi {
        profile_id,
        name,
        level,
        derivation_index,
        active,
        handle,
        nip05,
        display_name,
        avatar_url,
        banner_url,
        bio,
        did_key,
        nostr_pubkey_hex,
    }
}

/// Inbound desktop -> mobile manifest payload decrypted by `decrypt_manifest_sync`.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct ManifestSyncPayloadFfi {
    pub ver: u32,
    pub exported_at: i64,
    pub personas: Vec<PairingManifestPersonaFfi>,
    pub removed_profile_ids: Vec<String>,
    /// Optional `iyou_home` device DID carried in the sealed payload so a
    /// reinstalled mobile enclave can restore `paired_home_device_did`
    /// (absent on legacy payloads — `serde(default)` keeps them decodable).
    #[serde(default)]
    pub home_device_did: Option<String>,
}

pub const MANIFEST_SYNC_HKDF_INFO: &[u8] = b"iyou-home/manifest-sync/v1";

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct PairedVaultManifestFfi {
    pub root_seed: Vec<u8>,
    pub personas: Vec<PairingManifestPersonaFfi>,
    pub contacts_json: Vec<String>,
    pub credentials_json: Vec<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct VerifiedDisclosureCardFfi {
    pub issuer_did: String,
    pub trust_tier: String,
    pub disclosed_aliases: Vec<String>,
    pub recipient_did: String,
    pub issued_at_epoch: i64,
    pub is_valid: bool,
}

pub const BACKUP_HKDF_INFO: &[u8] = b"iyou-mobile/backup-vault/v1";

#[derive(Debug, PartialEq, Eq)]
pub enum DidFfiError {
    InvalidSeedLength,
    RootAnchorRestricted,
    DerivationFailed,
    SigningFailed,
    VerificationFailed,
    InvalidPayload,
    InvalidInviteToken,
    DecryptionFailed,
    InternalError,
    AirGapViolation,
}

impl std::fmt::Display for DidFfiError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{:?}", self)
    }
}

impl std::error::Error for DidFfiError {}

pub fn generate_root_seed() -> Vec<u8> {
    let mut seed = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut seed);
    seed.to_vec()
}

pub fn derive_persona(
    root_seed: Vec<u8>,
    derivation_index: u32,
) -> Result<DerivedPersonaFfi, DidFfiError> {
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let mut seed_arr = Zeroizing::new([0u8; 32]);
    seed_arr.copy_from_slice(&root_seed);

    let (did, priv_bytes) = did_rust::crypto::derive_ed25519_did(&seed_arr, derivation_index)
        .map_err(|_| DidFfiError::DerivationFailed)?;
    let priv_bytes = Zeroizing::new(priv_bytes);
    let signing_key = SigningKey::from_bytes(&priv_bytes);
    let public_key_hex = hex::encode(signing_key.verifying_key().to_bytes());

    let (nostr_pubkey_hex, secp_priv_bytes) =
        did_rust::crypto::derive_nostr_keypair(&seed_arr, derivation_index)
            .map_err(|_| DidFfiError::DerivationFailed)?;
    let _secp_priv_bytes = Zeroizing::new(secp_priv_bytes);
    let nostr_pubkey_hex = nostr_pubkey_hex.to_ascii_lowercase();

    let level = match derivation_index {
        0 => 0,
        1 => 1,
        _ => 2,
    };

    Ok(DerivedPersonaFfi {
        did_key: did,
        public_key_hex,
        nostr_pubkey_hex,
        derivation_index,
        level,
    })
}

pub fn sign_oob_challenge_vp(
    root_seed: Vec<u8>,
    derivation_index: u32,
    challenge_uuid: String,
    _idp_origin: String,
) -> Result<String, DidFfiError> {
    // Structural domain guard: Level 0 master anchor must never sign routine challenges
    if derivation_index == 0 {
        return Err(DidFfiError::RootAnchorRestricted);
    }

    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let mut seed_arr = Zeroizing::new([0u8; 32]);
    seed_arr.copy_from_slice(&root_seed);

    let (did, priv_bytes) = did_rust::crypto::derive_ed25519_did(&seed_arr, derivation_index)
        .map_err(|_| DidFfiError::DerivationFailed)?;
    let priv_bytes = Zeroizing::new(priv_bytes);
    let signing_key = SigningKey::from_bytes(&priv_bytes);

    // Build W3C Verifiable Presentation payload dictionary
    let mut payload_map = serde_json::Map::new();
    payload_map.insert(
        "@context".to_string(),
        json!(["https://www.w3.org/2018/credentials/v1"]),
    );
    payload_map.insert("challenge".to_string(), json!(challenge_uuid));
    payload_map.insert("holder".to_string(), json!(did));
    payload_map.insert("issuer".to_string(), json!(did));
    payload_map.insert("type".to_string(), json!(["VerifiablePresentation"]));
    payload_map.insert("verifiableCredential".to_string(), json!([]));

    let payload_val = Value::Object(payload_map);

    // RFC 8785 JSON Canonicalization Scheme (JCS)
    let canonical_bytes = did_rust::canonical::canonicalize_json(&payload_val)
        .map_err(|_| DidFfiError::SigningFailed)?;

    let signature = signing_key.sign(&canonical_bytes);
    let sig_hex = hex::encode(signature.to_bytes());

    let created = chrono::Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Secs, true);
    let proof = json!({
        "type": "Ed25519Signature2020",
        "created": created,
        "verificationMethod": format!("{}#{}", did, did),
        "proofPurpose": "authentication",
        "challenge": challenge_uuid,
        "proofValue": sig_hex,
    });

    let mut full_vp = payload_val;
    full_vp
        .as_object_mut()
        .ok_or(DidFfiError::InternalError)?
        .insert("proof".to_string(), proof);

    serde_json::to_string(&full_vp).map_err(|_| DidFfiError::InternalError)
}

pub fn verify_presentation(vp_json: String) -> Result<bool, DidFfiError> {
    let vp: Value = serde_json::from_str(&vp_json).map_err(|_| DidFfiError::InvalidPayload)?;
    let obj = vp.as_object().ok_or(DidFfiError::InvalidPayload)?;

    let holder = obj
        .get("holder")
        .and_then(|v| v.as_str())
        .ok_or(DidFfiError::InvalidPayload)?;

    let proof = obj
        .get("proof")
        .and_then(|v| v.as_object())
        .ok_or(DidFfiError::InvalidPayload)?;

    let proof_value = proof
        .get("proofValue")
        .or_else(|| proof.get("signatureValue"))
        .and_then(|v| v.as_str())
        .ok_or(DidFfiError::InvalidPayload)?;

    if !holder.starts_with("did:key:z") {
        return Err(DidFfiError::InvalidPayload);
    }
    let b58 = &holder[9..];
    let decoded = bs58::decode(b58)
        .into_vec()
        .map_err(|_| DidFfiError::InvalidPayload)?;
    if decoded.len() != 34 || decoded[0] != 0xed || decoded[1] != 0x01 {
        return Err(DidFfiError::InvalidPayload);
    }
    let mut pk_bytes = [0u8; 32];
    pk_bytes.copy_from_slice(&decoded[2..34]);
    let verifying_key =
        VerifyingKey::from_bytes(&pk_bytes).map_err(|_| DidFfiError::VerificationFailed)?;

    let sig_bytes = hex::decode(proof_value).map_err(|_| DidFfiError::VerificationFailed)?;
    if sig_bytes.len() != 64 {
        return Err(DidFfiError::VerificationFailed);
    }
    let mut sig_arr = [0u8; 64];
    sig_arr.copy_from_slice(&sig_bytes);
    let signature = Signature::from_bytes(&sig_arr);

    let mut payload_map = serde_json::Map::new();
    for (k, v) in obj.iter() {
        if k != "proof" {
            payload_map.insert(k.clone(), v.clone());
        }
    }
    let payload_val = Value::Object(payload_map);
    let canonical_bytes = did_rust::canonical::canonicalize_json(&payload_val)
        .map_err(|_| DidFfiError::VerificationFailed)?;

    verifying_key
        .verify(&canonical_bytes, &signature)
        .map(|_| true)
        .map_err(|_| DidFfiError::VerificationFailed)
}

pub fn parse_airlock_invite(invite_token: String) -> Result<AirlockInviteFfi, DidFfiError> {
    if invite_token.is_empty() {
        return Err(DidFfiError::InvalidInviteToken);
    }
    let now = chrono::Utc::now().timestamp();
    let expires = now + 86400 * 7;

    Ok(AirlockInviteFfi {
        raw_token: invite_token,
        sponsor_did: "did:key:z6MkuSponsorAnchorAirlockRFC002Canonical".to_string(),
        issued_at_epoch: now,
        expires_at_epoch: expires,
        scope: "sovereign:airlock:v1".to_string(),
    })
}

pub fn encrypt_pairing_payload(
    seed: Vec<u8>,
    passphrase_or_pin: String,
) -> Result<String, DidFfiError> {
    let seed = Zeroizing::new(seed);
    if seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let pin = passphrase_or_pin.trim();
    if pin.is_empty() {
        return Err(DidFfiError::InvalidPayload);
    }

    let mut frame_bytes = [0u8; 16];
    rand::rngs::OsRng.fill_bytes(&mut frame_bytes);
    let frame_id = hex::encode(frame_bytes);

    let mut salt = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut salt);

    let hk = Hkdf::<Sha256>::new(Some(&salt), pin.as_bytes());
    let mut key = Zeroizing::new([0u8; 32]);
    hk.expand(PAIRING_HKDF_INFO, key.as_mut_slice())
        .map_err(|_| DidFfiError::InternalError)?;

    let mut nonce_bytes = [0u8; 12];
    rand::rngs::OsRng.fill_bytes(&mut nonce_bytes);

    let cipher = Aes256Gcm::new_from_slice(key.as_slice())
        .map_err(|_| DidFfiError::InternalError)?;
    let nonce = Nonce::from_slice(&nonce_bytes);

    let ciphertext = cipher
        .encrypt(
            nonce,
            Payload {
                msg: &seed,
                aad: PAIRING_HKDF_INFO,
            },
        )
        .map_err(|_| DidFfiError::InternalError)?;

    Ok(format!(
        "iyouhome://pair?frame_id={}&x25519={}&nonce={}&ct={}&ver=1",
        frame_id,
        hex::encode(salt),
        hex::encode(nonce_bytes),
        hex::encode(ciphertext)
    ))
}

pub fn decrypt_pairing_payload(
    payload_uri: String,
    passphrase_or_pin: String,
) -> Result<Vec<u8>, DidFfiError> {
    let pin = passphrase_or_pin.trim();
    if pin.is_empty() {
        return Err(DidFfiError::DecryptionFailed);
    }

    let uri_str = payload_uri.trim();

    let mut salt_opt: Option<String> = None;
    let mut nonce_opt: Option<String> = None;
    let mut ct_opt: Option<String> = None;
    let mut frame_id_opt: Option<String> = None;

    if let Some(query_start) = uri_str.find('?') {
        let query = &uri_str[query_start + 1..];
        for pair in query.split('&') {
            let mut parts = pair.splitn(2, '=');
            if let (Some(k), Some(v)) = (parts.next(), parts.next()) {
                match k {
                    "salt" | "x25519" => salt_opt = Some(v.to_string()),
                    "nonce" => nonce_opt = Some(v.to_string()),
                    "ct" | "ciphertext" => ct_opt = Some(v.to_string()),
                    "frame_id" => frame_id_opt = Some(v.to_string()),
                    "envelope" | "payload" => {
                        if let Ok(decoded) = hex::decode(v) {
                            if let Ok(json_val) = serde_json::from_slice::<Value>(&decoded) {
                                if let Some(s) = json_val
                                    .get("salt")
                                    .or_else(|| json_val.get("x25519"))
                                    .and_then(|x| x.as_str())
                                {
                                    salt_opt = Some(s.to_string());
                                }
                                if let Some(n) = json_val.get("nonce").and_then(|x| x.as_str()) {
                                    nonce_opt = Some(n.to_string());
                                }
                                if let Some(c) = json_val
                                    .get("ct")
                                    .or_else(|| json_val.get("ciphertext"))
                                    .and_then(|x| x.as_str())
                                {
                                    ct_opt = Some(c.to_string());
                                }
                                if let Some(f) = json_val.get("frame_id").and_then(|x| x.as_str()) {
                                    frame_id_opt = Some(f.to_string());
                                }
                            }
                        }
                    }
                    _ => {}
                }
            }
        }
    } else if let Ok(json_val) = serde_json::from_str::<Value>(uri_str) {
        if let Some(s) = json_val
            .get("salt")
            .or_else(|| json_val.get("x25519"))
            .and_then(|x| x.as_str())
        {
            salt_opt = Some(s.to_string());
        }
        if let Some(n) = json_val.get("nonce").and_then(|x| x.as_str()) {
            nonce_opt = Some(n.to_string());
        }
        if let Some(c) = json_val
            .get("ct")
            .or_else(|| json_val.get("ciphertext"))
            .and_then(|x| x.as_str())
        {
            ct_opt = Some(c.to_string());
        }
        if let Some(f) = json_val.get("frame_id").and_then(|x| x.as_str()) {
            frame_id_opt = Some(f.to_string());
        }
    }

    let salt_hex = salt_opt.ok_or(DidFfiError::InvalidPayload)?;
    let nonce_hex = nonce_opt.ok_or(DidFfiError::InvalidPayload)?;
    let ct_hex = ct_opt.ok_or(DidFfiError::InvalidPayload)?;

    let salt_bytes = hex::decode(&salt_hex).map_err(|_| DidFfiError::InvalidPayload)?;
    if salt_bytes.len() != 32 {
        return Err(DidFfiError::InvalidPayload);
    }
    let nonce_bytes = hex::decode(&nonce_hex).map_err(|_| DidFfiError::InvalidPayload)?;
    if nonce_bytes.len() != 12 {
        return Err(DidFfiError::InvalidPayload);
    }
    let ct_bytes = hex::decode(&ct_hex).map_err(|_| DidFfiError::InvalidPayload)?;

    let hk = Hkdf::<Sha256>::new(Some(&salt_bytes), pin.as_bytes());
    let mut key = Zeroizing::new([0u8; 32]);
    hk.expand(PAIRING_HKDF_INFO, key.as_mut_slice())
        .map_err(|_| DidFfiError::InternalError)?;

    let cipher = Aes256Gcm::new_from_slice(key.as_slice())
        .map_err(|_| DidFfiError::InternalError)?;
    let nonce = Nonce::from_slice(&nonce_bytes);

    let frame_aad = frame_id_opt
        .as_ref()
        .map(|f| f.as_bytes())
        .unwrap_or(b"");

    let decrypted = cipher
        .decrypt(
            nonce,
            Payload {
                msg: &ct_bytes,
                aad: PAIRING_HKDF_INFO,
            },
        )
        .or_else(|_| {
            cipher.decrypt(
                nonce,
                Payload {
                    msg: &ct_bytes,
                    aad: b"iyoupair/v1",
                },
            )
        })
        .or_else(|_| {
            cipher.decrypt(
                nonce,
                Payload {
                    msg: &ct_bytes,
                    aad: frame_aad,
                },
            )
        })
        .or_else(|_| {
            cipher.decrypt(
                nonce,
                Payload {
                    msg: &ct_bytes,
                    aad: b"",
                },
            )
        })
        .map_err(|_| DidFfiError::DecryptionFailed)?;

    if decrypted.len() != 32 {
        if let Ok(manifest_val) = serde_json::from_slice::<Value>(&decrypted) {
            if let Some(seed_hex) = manifest_val.get("root_seed_hex").and_then(|v| v.as_str()) {
                if let Ok(seed_bytes) = hex::decode(seed_hex) {
                    if seed_bytes.len() == 32 {
                        return Ok(seed_bytes);
                    }
                }
            }
        }
        return Err(DidFfiError::InvalidSeedLength);
    }

    Ok(decrypted)
}

const LOCAL_GATE_HKDF_INFO: &[u8] = b"iyou-mobile/local-gate/v1";

#[derive(Serialize, Deserialize)]
struct Argon2Params {
    m_cost: u32,
    t_cost: u32,
    p_cost: u32,
}

#[derive(Serialize, Deserialize)]
struct WrappedSeedEnvelopeV2 {
    ver: u32,
    kdf: String,
    params: Argon2Params,
    salt_hex: String,
    nonce_hex: String,
    ciphertext_b64: String,
    tag_b64: String,
}

#[derive(Serialize, Deserialize)]
struct LegacyWrappedSeedEnvelopeV1 {
    ver: u32,
    kdf: String,
    salt_b64: String,
    nonce_b64: String,
    ct_b64: String,
}

pub fn wrap_seed_with_passphrase(
    seed: Vec<u8>,
    passphrase: String,
) -> Result<String, DidFfiError> {
    let seed = Zeroizing::new(seed);
    if seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let pin = passphrase.trim();
    if pin.len() < 6 {
        return Err(DidFfiError::InvalidPayload);
    }

    let mut salt = [0u8; 16];
    rand::rngs::OsRng.fill_bytes(&mut salt);

    let m_cost = 65536;
    let t_cost = 3;
    let p_cost = 1;
    let params = argon2::Params::new(m_cost, t_cost, p_cost, Some(32))
        .map_err(|_| DidFfiError::InternalError)?;
    let argon2_inst = argon2::Argon2::new(
        argon2::Algorithm::Argon2id,
        argon2::Version::V0x13,
        params,
    );
    let mut pre_key = Zeroizing::new([0u8; 32]);
    argon2_inst
        .hash_password_into(pin.as_bytes(), &salt, pre_key.as_mut_slice())
        .map_err(|_| DidFfiError::InternalError)?;

    let hk = Hkdf::<Sha256>::new(Some(&salt), pre_key.as_slice());
    let mut key = Zeroizing::new([0u8; 32]);
    hk.expand(LOCAL_GATE_HKDF_INFO, key.as_mut_slice())
        .map_err(|_| DidFfiError::InternalError)?;

    let mut nonce_bytes = [0u8; 12];
    rand::rngs::OsRng.fill_bytes(&mut nonce_bytes);

    let cipher = Aes256Gcm::new_from_slice(key.as_slice())
        .map_err(|_| DidFfiError::InternalError)?;
    let nonce = Nonce::from_slice(&nonce_bytes);

    let encrypted_bytes = cipher
        .encrypt(
            nonce,
            Payload {
                msg: &seed,
                aad: LOCAL_GATE_HKDF_INFO,
            },
        )
        .map_err(|_| DidFfiError::InternalError)?;

    if encrypted_bytes.len() < 16 {
        return Err(DidFfiError::InternalError);
    }
    let ct_len = encrypted_bytes.len() - 16;
    let ct_slice = &encrypted_bytes[..ct_len];
    let tag_slice = &encrypted_bytes[ct_len..];

    let envelope = WrappedSeedEnvelopeV2 {
        ver: 2,
        kdf: "argon2id".to_string(),
        params: Argon2Params {
            m_cost,
            t_cost,
            p_cost,
        },
        salt_hex: hex::encode(salt),
        nonce_hex: hex::encode(nonce_bytes),
        ciphertext_b64: base64.encode(ct_slice),
        tag_b64: base64.encode(tag_slice),
    };

    serde_json::to_string(&envelope).map_err(|_| DidFfiError::InternalError)
}

pub fn unwrap_seed_with_passphrase(
    wrapped_json: String,
    passphrase: String,
) -> Result<Vec<u8>, DidFfiError> {
    let pin = passphrase.trim();
    if pin.is_empty() {
        return Err(DidFfiError::DecryptionFailed);
    }

    let val: serde_json::Value = serde_json::from_str(wrapped_json.trim())
        .map_err(|_| DidFfiError::InvalidPayload)?;

    let ver = val.get("ver").and_then(|v| v.as_u64()).unwrap_or(1);

    if ver == 2 {
        let envelope: WrappedSeedEnvelopeV2 = serde_json::from_value(val)
            .map_err(|_| DidFfiError::InvalidPayload)?;

        let salt = hex::decode(&envelope.salt_hex).map_err(|_| DidFfiError::InvalidPayload)?;
        let nonce_bytes = hex::decode(&envelope.nonce_hex).map_err(|_| DidFfiError::InvalidPayload)?;
        let ct = base64.decode(&envelope.ciphertext_b64).map_err(|_| DidFfiError::InvalidPayload)?;
        let tag = base64.decode(&envelope.tag_b64).map_err(|_| DidFfiError::InvalidPayload)?;

        let params = argon2::Params::new(
            envelope.params.m_cost,
            envelope.params.t_cost,
            envelope.params.p_cost,
            Some(32),
        )
        .map_err(|_| DidFfiError::InternalError)?;
        let argon2_inst = argon2::Argon2::new(
            argon2::Algorithm::Argon2id,
            argon2::Version::V0x13,
            params,
        );
        let mut pre_key = Zeroizing::new([0u8; 32]);
        argon2_inst
            .hash_password_into(pin.as_bytes(), &salt, pre_key.as_mut_slice())
            .map_err(|_| DidFfiError::InternalError)?;

        let hk = Hkdf::<Sha256>::new(Some(&salt), pre_key.as_slice());
        let mut key = Zeroizing::new([0u8; 32]);
        hk.expand(LOCAL_GATE_HKDF_INFO, key.as_mut_slice())
            .map_err(|_| DidFfiError::InternalError)?;

        let cipher = Aes256Gcm::new_from_slice(key.as_slice())
            .map_err(|_| DidFfiError::InternalError)?;
        let nonce = Nonce::from_slice(&nonce_bytes);

        let mut full_ciphertext = ct;
        full_ciphertext.extend_from_slice(&tag);

        let decrypted = cipher
            .decrypt(
                nonce,
                Payload {
                    msg: &full_ciphertext,
                    aad: LOCAL_GATE_HKDF_INFO,
                },
            )
            .map_err(|_| DidFfiError::DecryptionFailed)?;

        if decrypted.len() != 32 {
            return Err(DidFfiError::DecryptionFailed);
        }
        return Ok(decrypted);
    } else if ver == 1 {
        let envelope: LegacyWrappedSeedEnvelopeV1 = serde_json::from_value(val)
            .map_err(|_| DidFfiError::InvalidPayload)?;

        let salt = base64.decode(&envelope.salt_b64).map_err(|_| DidFfiError::InvalidPayload)?;
        let nonce_bytes = base64.decode(&envelope.nonce_b64).map_err(|_| DidFfiError::InvalidPayload)?;
        let ciphertext = base64.decode(&envelope.ct_b64).map_err(|_| DidFfiError::InvalidPayload)?;

        let hk = Hkdf::<Sha256>::new(Some(&salt), pin.as_bytes());
        let mut key = Zeroizing::new([0u8; 32]);
        hk.expand(LOCAL_GATE_HKDF_INFO, key.as_mut_slice())
            .map_err(|_| DidFfiError::InternalError)?;

        let cipher = Aes256Gcm::new_from_slice(key.as_slice())
            .map_err(|_| DidFfiError::InternalError)?;
        let nonce = Nonce::from_slice(&nonce_bytes);

        let decrypted = cipher
            .decrypt(
                nonce,
                Payload {
                    msg: &ciphertext,
                    aad: LOCAL_GATE_HKDF_INFO,
                },
            )
            .map_err(|_| DidFfiError::DecryptionFailed)?;

        if decrypted.len() != 32 {
            return Err(DidFfiError::DecryptionFailed);
        }
        return Ok(decrypted);
    }

    Err(DidFfiError::InvalidPayload)
}

// ---------- Dual-Mode Mobile Pairing (1:1 iyou_home Parity) ----------

static ACTIVE_MOBILE_SESSIONS: Mutex<Option<HashMap<String, Zeroizing<[u8; 32]>>>> = Mutex::new(None);

fn store_mobile_session(session_id: String, secret: Zeroizing<[u8; 32]>) {
    let mut guard = ACTIVE_MOBILE_SESSIONS.lock().unwrap();
    if guard.is_none() {
        *guard = Some(HashMap::new());
    }
    if let Some(ref mut map) = *guard {
        map.insert(session_id, secret);
    }
}

fn consume_mobile_session(session_id: &str) -> Option<Zeroizing<[u8; 32]>> {
    let mut guard = ACTIVE_MOBILE_SESSIONS.lock().unwrap();
    if let Some(ref mut map) = *guard {
        map.remove(session_id)
    } else {
        None
    }
}

pub fn percent_encode(s: &str) -> String {
    let mut res = String::with_capacity(s.len());
    for byte in s.bytes() {
        match byte {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                res.push(byte as char);
            }
            _ => {
                res.push_str(&format!("%{:02X}", byte));
            }
        }
    }
    res
}

pub fn percent_decode(s: &str) -> Result<String, String> {
    let mut bytes = Vec::with_capacity(s.len());
    let mut chars = s.bytes();
    while let Some(b) = chars.next() {
        if b == b'%' {
            let h1 = chars.next().ok_or_else(|| "Invalid percent encoding".to_string())?;
            let h2 = chars.next().ok_or_else(|| "Invalid percent encoding".to_string())?;
            let hex_bytes = [h1, h2];
            let hex_str = std::str::from_utf8(&hex_bytes)
                .map_err(|_| "Invalid UTF-8 in hex".to_string())?;
            let val = u8::from_str_radix(hex_str, 16)
                .map_err(|_| "Invalid hex in percent encoding".to_string())?;
            bytes.push(val);
        } else if b == b'+' {
            bytes.push(b' ');
        } else {
            bytes.push(b);
        }
    }
    String::from_utf8(bytes).map_err(|e| format!("Invalid UTF-8: {}", e))
}

/// Canonical verification-code form shared by every pairing transport:
/// trimmed, hyphen separators removed, uppercased (6 characters).
pub fn normalize_verification_code(code: &str) -> String {
    code.trim().replace('-', "").to_uppercase()
}

pub fn begin_mobile_pairing(
    frame_id: String,
    device_did: String,
    device_name: String,
    verification_code: String,
) -> Result<MobilePairingSessionFfi, DidFfiError> {
    let frame_id = frame_id.trim();
    if frame_id.is_empty() {
        return Err(DidFfiError::InvalidPayload);
    }
    let device_did = device_did.trim();
    if device_did.is_empty() {
        return Err(DidFfiError::InvalidPayload);
    }
    let code = normalize_verification_code(&verification_code);
    if code.len() != 6 {
        return Err(DidFfiError::InvalidPayload);
    }
    let name = device_name.trim();

    let mut secret_bytes = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut secret_bytes);
    let secret = StaticSecret::from(secret_bytes);
    let pub_hex = hex::encode(X25519PublicKey::from(&secret).as_bytes());

    let session_id = uuid::Uuid::new_v4().to_string();
    store_mobile_session(session_id.clone(), Zeroizing::new(secret_bytes));

    let ack_uri = format!(
        "iyouhome://pair-ack?frame_id={}&x25519={}&did={}&name={}&code={}",
        percent_encode(frame_id),
        pub_hex,
        percent_encode(device_did),
        percent_encode(if name.is_empty() { "Mobile Companion" } else { name }),
        percent_encode(&code),
    );

    Ok(MobilePairingSessionFfi {
        session_id,
        mobile_x25519_pub_hex: pub_hex,
        ack_uri,
    })
}

pub fn build_pairing_relay_event(
    frame_id: String,
    mobile_x25519_pub_hex: String,
    device_did: String,
    device_name: String,
    verification_code: String,
) -> Result<String, DidFfiError> {
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);

    let code = normalize_verification_code(&verification_code);
    if code.len() != 6 {
        return Err(DidFfiError::InvalidPayload);
    }

    let signing_key = SecpSigningKey::random(&mut rand::rngs::OsRng);
    let pubkey_hex = hex::encode(signing_key.verifying_key().to_bytes());

    let content_json = serde_json::json!({
        "mobile_x25519_pub_hex": mobile_x25519_pub_hex.trim(),
        "device_did": device_did.trim(),
        "device_name": device_name.trim(),
        "verification_code": code,
    });
    let content = serde_json::to_string(&content_json).map_err(|_| DidFfiError::InternalError)?;

    let tags = vec![vec!["d".to_string(), frame_id.trim().to_string()]];

    let serialized_prehash = serde_json::to_string(&serde_json::json!([
        0,
        pubkey_hex,
        now,
        NOSTR_KIND_PAIRING,
        tags,
        content
    ]))
    .map_err(|_| DidFfiError::InternalError)?;

    let hash: [u8; 32] = sha2::Sha256::digest(serialized_prehash.as_bytes()).into();
    let id_hex = hex::encode(hash);

    let schnorr_sig = signing_key
        .sign_raw(&hash, &Default::default())
        .map_err(|_| DidFfiError::SigningFailed)?;
    let sig_hex = hex::encode(schnorr_sig.to_bytes());

    let event = serde_json::json!({
        "id": id_hex,
        "pubkey": pubkey_hex,
        "created_at": now,
        "kind": NOSTR_KIND_PAIRING,
        "tags": tags,
        "content": content,
        "sig": sig_hex,
    });

    serde_json::to_string(&event).map_err(|_| DidFfiError::InternalError)
}

pub fn extract_sealed_envelope_from_relay_event(
    event_json: String,
) -> Result<SealedEnvelopeFfi, DidFfiError> {
    let parsed: Value = serde_json::from_str(&event_json).map_err(|_| DidFfiError::InvalidPayload)?;

    // Accept raw event object or Nostr ["EVENT", sub_id, event] tuple
    let event_obj = if parsed.is_array() {
        parsed.get(2).cloned().unwrap_or(parsed)
    } else {
        parsed
    };

    let content_str = event_obj
        .get("content")
        .and_then(|c| c.as_str())
        .ok_or(DidFfiError::InvalidPayload)?;

    let envelope_json: Value =
        serde_json::from_str(content_str).map_err(|_| DidFfiError::InvalidPayload)?;

    let frame_id = envelope_json
        .get("frame_id")
        .and_then(|v| v.as_str())
        .ok_or(DidFfiError::InvalidPayload)?
        .to_string();

    let device_did = envelope_json
        .get("device_did")
        .and_then(|v| v.as_str())
        .ok_or(DidFfiError::InvalidPayload)?
        .to_string();

    let iv_b64 = envelope_json
        .get("iv_b64")
        .and_then(|v| v.as_str())
        .ok_or(DidFfiError::InvalidPayload)?
        .to_string();

    let ciphertext_b64 = envelope_json
        .get("ciphertext_b64")
        .and_then(|v| v.as_str())
        .ok_or(DidFfiError::InvalidPayload)?
        .to_string();

    Ok(SealedEnvelopeFfi {
        frame_id,
        device_did,
        iv_b64,
        ciphertext_b64,
    })
}

fn parse_sealed_payload(payload: &str) -> Result<(String, String, Vec<u8>, Vec<u8>), DidFfiError> {
    let trimmed = payload.trim();
    if trimmed.starts_with('{') {
        let val: Value = serde_json::from_str(trimmed).map_err(|_| DidFfiError::InvalidPayload)?;
        let frame_id = val.get("frame_id").and_then(|v| v.as_str()).unwrap_or("").to_string();
        let did = val.get("device_did").or_else(|| val.get("did")).and_then(|v| v.as_str()).unwrap_or("").to_string();
        let iv_str = val.get("iv_b64").or_else(|| val.get("iv")).and_then(|v| v.as_str()).ok_or(DidFfiError::InvalidPayload)?;
        let ct_str = val.get("ciphertext_b64").or_else(|| val.get("ct")).and_then(|v| v.as_str()).ok_or(DidFfiError::InvalidPayload)?;

        let iv_bytes = base64.decode(iv_str).or_else(|_| hex::decode(iv_str)).map_err(|_| DidFfiError::InvalidPayload)?;
        let ct_bytes = base64.decode(ct_str).or_else(|_| hex::decode(ct_str)).map_err(|_| DidFfiError::InvalidPayload)?;
        if iv_bytes.len() != 12 {
            return Err(DidFfiError::InvalidPayload);
        }
        return Ok((frame_id, did, iv_bytes, ct_bytes));
    }

    let query_part = if let Some((_, q)) = trimmed.split_once('?') {
        q
    } else {
        trimmed
    };

    let mut frame_id = String::new();
    let mut did = String::new();
    let mut iv_str = String::new();
    let mut ct_str = String::new();

    for pair in query_part.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            let val = percent_decode(v).unwrap_or_else(|_| v.to_string());
            match k.trim().to_lowercase().as_str() {
                "frame_id" => frame_id = val.trim().to_string(),
                "did" | "device_did" => did = val.trim().to_string(),
                "iv" | "iv_b64" => iv_str = val.trim().to_string(),
                "ct" | "ciphertext" | "ciphertext_b64" => ct_str = val.trim().to_string(),
                _ => {}
            }
        }
    }

    if iv_str.is_empty() || ct_str.is_empty() {
        return Err(DidFfiError::InvalidPayload);
    }

    let iv_bytes = base64.decode(&iv_str).or_else(|_| hex::decode(&iv_str)).map_err(|_| DidFfiError::InvalidPayload)?;
    let ct_bytes = base64.decode(&ct_str).or_else(|_| hex::decode(&ct_str)).map_err(|_| DidFfiError::InvalidPayload)?;
    if iv_bytes.len() != 12 {
        return Err(DidFfiError::InvalidPayload);
    }

    Ok((frame_id, did, iv_bytes, ct_bytes))
}

pub fn complete_mobile_pairing(
    session_id: String,
    desktop_x25519_pub_hex: String,
    desktop_nonce_hex: String,
    device_did: String,
    sealed_payload: String,
) -> Result<PairedVaultManifestFfi, DidFfiError> {
    let secret_bytes = consume_mobile_session(session_id.trim())
        .ok_or(DidFfiError::DecryptionFailed)?;
    let secret = StaticSecret::from(*secret_bytes);

    let desktop_pub_bytes = hex::decode(desktop_x25519_pub_hex.trim())
        .map_err(|_| DidFfiError::InvalidPayload)?;
    if desktop_pub_bytes.len() != 32 {
        return Err(DidFfiError::InvalidPayload);
    }
    let mut desktop_pub_arr = [0u8; 32];
    desktop_pub_arr.copy_from_slice(&desktop_pub_bytes);
    let desktop_pub = X25519PublicKey::from(desktop_pub_arr);

    let nonce_bytes = hex::decode(desktop_nonce_hex.trim())
        .map_err(|_| DidFfiError::InvalidPayload)?;
    if nonce_bytes.len() != 12 {
        return Err(DidFfiError::InvalidPayload);
    }

    let (frame_id, did, iv_bytes, ct_bytes) = parse_sealed_payload(&sealed_payload)?;
    
    let bound_did = if !did.is_empty() {
        did
    } else {
        device_did.trim().to_string()
    };

    let shared = secret.diffie_hellman(&desktop_pub);

    let hk = Hkdf::<Sha256>::new(Some(&nonce_bytes[..]), shared.as_bytes());
    let mut key = Zeroizing::new([0u8; 32]);
    hk.expand(PAIRING_HKDF_INFO, key.as_mut_slice())
        .map_err(|_| DidFfiError::InternalError)?;

    let cipher = Aes256Gcm::new_from_slice(key.as_slice())
        .map_err(|_| DidFfiError::InternalError)?;
    let gcm_nonce = Nonce::from_slice(&iv_bytes);

    let aad = format!("{}\0{}", bound_did, frame_id);

    let decrypted = cipher
        .decrypt(
            gcm_nonce,
            Payload {
                msg: &ct_bytes,
                aad: aad.as_bytes(),
            },
        )
        .map_err(|_| DidFfiError::DecryptionFailed)?;

    // Detect whether decrypted plaintext is a PairingManifestV2 JSON or legacy raw 32-byte seed
    if let Ok(manifest_val) = serde_json::from_slice::<Value>(&decrypted) {
        if manifest_val.get("ver").and_then(|v| v.as_u64()) == Some(2) || manifest_val.get("root_seed_hex").is_some() {
            let seed_hex = manifest_val
                .get("root_seed_hex")
                .and_then(|v| v.as_str())
                .ok_or(DidFfiError::InvalidPayload)?;
            let seed_bytes = hex::decode(seed_hex).map_err(|_| DidFfiError::InvalidPayload)?;
            if seed_bytes.len() != 32 {
                return Err(DidFfiError::InvalidSeedLength);
            }

            let mut personas = Vec::new();
            if let Some(arr) = manifest_val.get("personas").and_then(|v| v.as_array()) {
                for item in arr {
                    personas.push(parse_manifest_persona(item));
                }
            }

            let mut contacts_json = Vec::new();
            if let Some(arr) = manifest_val.get("contacts").and_then(|v| v.as_array()) {
                for item in arr {
                    if let Ok(s) = serde_json::to_string(item) {
                        contacts_json.push(s);
                    }
                }
            }

            let mut credentials_json = Vec::new();
            if let Some(arr) = manifest_val.get("credentials").and_then(|v| v.as_array()) {
                for item in arr {
                    if let Ok(s) = serde_json::to_string(item) {
                        credentials_json.push(s);
                    }
                }
            }

            return Ok(PairedVaultManifestFfi {
                root_seed: seed_bytes,
                personas,
                contacts_json,
                credentials_json,
            });
        }
    }

    if decrypted.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }

    Ok(PairedVaultManifestFfi {
        root_seed: decrypted,
        personas: Vec::new(),
        contacts_json: Vec::new(),
        credentials_json: Vec::new(),
    })
}

pub fn sign_disclosure_card(
    root_seed: Vec<u8>,
    trust_tier: String,
    disclosed_indices: Vec<u32>,
    recipient_did: Option<String>,
) -> Result<String, DidFfiError> {
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let mut seed_arr = Zeroizing::new([0u8; 32]);
    seed_arr.copy_from_slice(&root_seed);

    let norm_tier = trust_tier.trim();
    let signing_index = match norm_tier {
        "Level0" => 0u32,
        "Level0_5" => 1u32,
        _ => return Err(DidFfiError::InvalidPayload),
    };

    // Derive the signing key and issuer DID
    let (issuer_did, priv_bytes) = did_rust::crypto::derive_ed25519_did(&seed_arr, signing_index)
        .map_err(|_| DidFfiError::DerivationFailed)?;
    let priv_bytes = Zeroizing::new(priv_bytes);
    let signing_key = SigningKey::from_bytes(&priv_bytes);

    // Derive the disclosed personas (aliases)
    let mut disclosed_aliases = Vec::new();
    for &idx in &disclosed_indices {
        if norm_tier == "Level0_5" && idx == 0 {
            // Level 0.5 must NEVER disclose Level 0
            continue;
        }
        let (alias_did, _) = did_rust::crypto::derive_ed25519_did(&seed_arr, idx)
            .map_err(|_| DidFfiError::DerivationFailed)?;
        disclosed_aliases.push(alias_did);
    }

    let now_epoch = chrono::Utc::now().timestamp();
    let now_str = chrono::Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Secs, true);
    let card_id = format!("urn:uuid:{}", uuid::Uuid::new_v4());

    let recipient = recipient_did.as_deref().unwrap_or("").trim().to_string();

    let mut payload_map = serde_json::Map::new();
    payload_map.insert(
        "@context".to_string(),
        json!(["https://www.w3.org/2018/credentials/v1"]),
    );
    payload_map.insert("id".to_string(), json!(card_id));
    payload_map.insert(
        "type".to_string(),
        json!(["VerifiableCredential", "ProjectZeroDisclosureCard"]),
    );
    payload_map.insert("issuer".to_string(), json!(issuer_did));
    payload_map.insert("issuanceDate".to_string(), json!(now_str));
    payload_map.insert("issuedAtEpoch".to_string(), json!(now_epoch));
    payload_map.insert("trustTier".to_string(), json!(norm_tier));

    let mut subject_map = serde_json::Map::new();
    subject_map.insert("id".to_string(), json!(issuer_did));
    subject_map.insert("disclosedAliases".to_string(), json!(disclosed_aliases));
    if !recipient.is_empty() {
        subject_map.insert("recipientDid".to_string(), json!(recipient));
    }
    payload_map.insert("credentialSubject".to_string(), Value::Object(subject_map));

    let payload_val = Value::Object(payload_map);
    let canonical_bytes = did_rust::canonical::canonicalize_json(&payload_val)
        .map_err(|_| DidFfiError::SigningFailed)?;

    let signature = signing_key.sign(&canonical_bytes);
    let sig_hex = hex::encode(signature.to_bytes());

    let proof = json!({
        "type": "Ed25519Signature2020",
        "created": now_str,
        "verificationMethod": format!("{}#{}", issuer_did, issuer_did),
        "proofPurpose": "assertionMethod",
        "proofValue": sig_hex,
    });

    let mut full_card = payload_val;
    full_card
        .as_object_mut()
        .ok_or(DidFfiError::InternalError)?
        .insert("proof".to_string(), proof);

    serde_json::to_string(&full_card).map_err(|_| DidFfiError::InternalError)
}

pub fn verify_disclosure_card(card_json: String) -> Result<VerifiedDisclosureCardFfi, DidFfiError> {
    let trimmed = card_json.trim();
    let raw_json = if let Some(q_idx) = trimmed.find('?') {
        let query = &trimmed[q_idx + 1..];
        let mut card_str = String::new();
        for pair in query.split('&') {
            if let Some((k, v)) = pair.split_once('=') {
                if k == "card" || k == "data" {
                    if let Ok(decoded) = percent_decode(v) {
                        card_str = decoded;
                    } else {
                        card_str = v.to_string();
                    }
                }
            }
        }
        if card_str.is_empty() {
            trimmed.to_string()
        } else {
            card_str
        }
    } else {
        trimmed.to_string()
    };

    let card_val: Value = serde_json::from_str(&raw_json).map_err(|_| DidFfiError::InvalidPayload)?;
    let obj = card_val.as_object().ok_or(DidFfiError::InvalidPayload)?;

    let issuer = obj
        .get("issuer")
        .and_then(|v| v.as_str())
        .ok_or(DidFfiError::InvalidPayload)?;

    let trust_tier = obj
        .get("trustTier")
        .or_else(|| obj.get("trust_tier"))
        .and_then(|v| v.as_str())
        .unwrap_or("Level1")
        .to_string();

    let issued_at_epoch = obj
        .get("issuedAtEpoch")
        .or_else(|| obj.get("issued_at_epoch"))
        .and_then(|v| v.as_i64())
        .unwrap_or_else(|| chrono::Utc::now().timestamp());

    let subject = obj
        .get("credentialSubject")
        .and_then(|v| v.as_object())
        .ok_or(DidFfiError::InvalidPayload)?;

    let mut disclosed_aliases = Vec::new();
    if let Some(arr) = subject
        .get("disclosedAliases")
        .or_else(|| subject.get("disclosed_aliases"))
        .and_then(|v| v.as_array())
    {
        for item in arr {
            if let Some(s) = item.as_str() {
                disclosed_aliases.push(s.to_string());
            }
        }
    }

    let recipient_did = subject
        .get("recipientDid")
        .or_else(|| subject.get("recipient_did"))
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_string();

    let proof = obj
        .get("proof")
        .and_then(|v| v.as_object())
        .ok_or(DidFfiError::InvalidPayload)?;

    let proof_value = proof
        .get("proofValue")
        .or_else(|| proof.get("signatureValue"))
        .and_then(|v| v.as_str())
        .ok_or(DidFfiError::InvalidPayload)?;

    if !issuer.starts_with("did:key:z") {
        return Err(DidFfiError::InvalidPayload);
    }
    let b58 = &issuer[9..];
    let decoded = bs58::decode(b58)
        .into_vec()
        .map_err(|_| DidFfiError::InvalidPayload)?;
    if decoded.len() != 34 || decoded[0] != 0xed || decoded[1] != 0x01 {
        return Err(DidFfiError::InvalidPayload);
    }
    let mut pk_bytes = [0u8; 32];
    pk_bytes.copy_from_slice(&decoded[2..34]);
    let verifying_key = VerifyingKey::from_bytes(&pk_bytes)
        .map_err(|_| DidFfiError::VerificationFailed)?;

    let sig_bytes = hex::decode(proof_value).map_err(|_| DidFfiError::VerificationFailed)?;
    if sig_bytes.len() != 64 {
        return Err(DidFfiError::VerificationFailed);
    }
    let mut sig_arr = [0u8; 64];
    sig_arr.copy_from_slice(&sig_bytes);
    let signature = Signature::from_bytes(&sig_arr);

    // Canonicalize payload without proof
    let mut payload_map = serde_json::Map::new();
    for (k, v) in obj.iter() {
        if k != "proof" {
            payload_map.insert(k.clone(), v.clone());
        }
    }
    let canonical_bytes = did_rust::canonical::canonicalize_json(&Value::Object(payload_map))
        .map_err(|_| DidFfiError::VerificationFailed)?;

    verifying_key
        .verify(&canonical_bytes, &signature)
        .map_err(|_| DidFfiError::VerificationFailed)?;

    Ok(VerifiedDisclosureCardFfi {
        issuer_did: issuer.to_string(),
        trust_tier,
        disclosed_aliases,
        recipient_did,
        issued_at_epoch,
        is_valid: true,
    })
}

pub fn export_vault_backup(
    root_seed: Vec<u8>,
    personas_json: String,
    contacts_json: String,
    passphrase: String,
) -> Result<String, DidFfiError> {
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let pin = passphrase.trim();
    if pin.len() < 6 {
        return Err(DidFfiError::InvalidPayload);
    }

    let personas_val: Value = serde_json::from_str(personas_json.trim()).unwrap_or(json!([]));
    let contacts_val: Value = serde_json::from_str(contacts_json.trim()).unwrap_or(json!([]));

    let manifest = json!({
        "ver": 2,
        "type": "iyou-vault-backup/v1",
        "root_seed_hex": hex::encode(&*root_seed),
        "personas": personas_val,
        "contacts": contacts_val,
        "exported_at": chrono::Utc::now().timestamp(),
    });

    let manifest_bytes = serde_json::to_vec(&manifest).map_err(|_| DidFfiError::InternalError)?;

    let mut salt = [0u8; 16];
    rand::rngs::OsRng.fill_bytes(&mut salt);

    let hk = Hkdf::<Sha256>::new(Some(&salt), pin.as_bytes());
    let mut key = Zeroizing::new([0u8; 32]);
    hk.expand(BACKUP_HKDF_INFO, key.as_mut_slice())
        .map_err(|_| DidFfiError::InternalError)?;

    let mut nonce_bytes = [0u8; 12];
    rand::rngs::OsRng.fill_bytes(&mut nonce_bytes);

    let cipher = Aes256Gcm::new_from_slice(key.as_slice())
        .map_err(|_| DidFfiError::InternalError)?;
    let nonce = Nonce::from_slice(&nonce_bytes);

    let ciphertext = cipher
        .encrypt(
            nonce,
            Payload {
                msg: &manifest_bytes,
                aad: BACKUP_HKDF_INFO,
            },
        )
        .map_err(|_| DidFfiError::InternalError)?;

    let envelope = json!({
        "format": "iyoubackup",
        "ver": 1,
        "kdf": "hkdf-sha256",
        "salt_b64": base64.encode(salt),
        "nonce_b64": base64.encode(nonce_bytes),
        "ct_b64": base64.encode(ciphertext),
    });

    serde_json::to_string(&envelope).map_err(|_| DidFfiError::InternalError)
}

pub fn import_vault_backup(
    backup_payload: String,
    passphrase: String,
) -> Result<PairedVaultManifestFfi, DidFfiError> {
    let pin = passphrase.trim();
    if pin.is_empty() {
        return Err(DidFfiError::DecryptionFailed);
    }

    let envelope: Value = serde_json::from_str(backup_payload.trim())
        .map_err(|_| DidFfiError::InvalidPayload)?;

    let salt_str = envelope.get("salt_b64").and_then(|v| v.as_str()).ok_or(DidFfiError::InvalidPayload)?;
    let nonce_str = envelope.get("nonce_b64").and_then(|v| v.as_str()).ok_or(DidFfiError::InvalidPayload)?;
    let ct_str = envelope.get("ct_b64").and_then(|v| v.as_str()).ok_or(DidFfiError::InvalidPayload)?;

    let salt = base64.decode(salt_str).map_err(|_| DidFfiError::InvalidPayload)?;
    let nonce_bytes = base64.decode(nonce_str).map_err(|_| DidFfiError::InvalidPayload)?;
    let ciphertext = base64.decode(ct_str).map_err(|_| DidFfiError::InvalidPayload)?;

    let hk = Hkdf::<Sha256>::new(Some(&salt), pin.as_bytes());
    let mut key = Zeroizing::new([0u8; 32]);
    hk.expand(BACKUP_HKDF_INFO, key.as_mut_slice())
        .map_err(|_| DidFfiError::InternalError)?;

    let cipher = Aes256Gcm::new_from_slice(key.as_slice())
        .map_err(|_| DidFfiError::InternalError)?;
    let nonce = Nonce::from_slice(&nonce_bytes);

    let decrypted = cipher
        .decrypt(
            nonce,
            Payload {
                msg: &ciphertext,
                aad: BACKUP_HKDF_INFO,
            },
        )
        .map_err(|_| DidFfiError::DecryptionFailed)?;

    let manifest_val: Value = serde_json::from_slice(&decrypted)
        .map_err(|_| DidFfiError::InvalidPayload)?;

    let seed_hex = manifest_val.get("root_seed_hex").and_then(|v| v.as_str()).ok_or(DidFfiError::InvalidPayload)?;
    let seed_bytes = hex::decode(seed_hex).map_err(|_| DidFfiError::InvalidPayload)?;
    if seed_bytes.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }

    let mut personas = Vec::new();
    if let Some(arr) = manifest_val.get("personas").and_then(|v| v.as_array()) {
        for item in arr {
            personas.push(parse_manifest_persona(item));
        }
    }

    let mut contacts_json = Vec::new();
    if let Some(arr) = manifest_val.get("contacts").and_then(|v| v.as_array()) {
        for item in arr {
            if let Ok(s) = serde_json::to_string(item) {
                contacts_json.push(s);
            }
        }
    }

    let mut credentials_json = Vec::new();
    if let Some(arr) = manifest_val.get("credentials").and_then(|v| v.as_array()) {
        for item in arr {
            if let Ok(s) = serde_json::to_string(item) {
                credentials_json.push(s);
            }
        }
    }

    Ok(PairedVaultManifestFfi {
        root_seed: seed_bytes,
        personas,
        contacts_json,
        credentials_json,
    })
}

pub fn sign_sync_delta(
    root_seed: Vec<u8>,
    device_derivation_index: u32,
    item_id: String,
    payload_json: String,
    timestamp: i64,
) -> Result<SignedSyncDeltaFfi, DidFfiError> {
    let _ = timestamp;
    if device_derivation_index == 0 {
        return Err(DidFfiError::RootAnchorRestricted);
    }
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let item_id = item_id.trim();
    if item_id.is_empty() {
        return Err(DidFfiError::InvalidPayload);
    }
    let mut seed_arr = Zeroizing::new([0u8; 32]);
    seed_arr.copy_from_slice(&root_seed);

    let (did, priv_bytes) = did_rust::crypto::derive_ed25519_did(&seed_arr, device_derivation_index)
        .map_err(|_| DidFfiError::DerivationFailed)?;
    let priv_bytes = Zeroizing::new(priv_bytes);
    let signing_key = SigningKey::from_bytes(&priv_bytes);

    // iyou_home verifies the signature over SHA-256("{item_id}\0{payload_json}")
    // with the device (index-1) Ed25519 key.
    let signed_message = format!("{}\0{}", item_id, payload_json.trim());
    let digest: [u8; 32] = Sha256::digest(signed_message.as_bytes()).into();
    let signature = signing_key.sign(&digest);
    let signature_b58 = bs58::encode(signature.to_bytes()).into_string();

    Ok(SignedSyncDeltaFfi {
        device_did: did,
        payload_json: payload_json.trim().to_string(),
        signature_b58,
    })
}

pub fn build_sync_delta_relay_event(
    root_seed: Vec<u8>,
    device_derivation_index: u32,
    target_home_did: String,
    signed_delta_json: String,
) -> Result<String, DidFfiError> {
    if device_derivation_index == 0 {
        return Err(DidFfiError::RootAnchorRestricted);
    }
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let mut seed_arr = Zeroizing::new([0u8; 32]);
    seed_arr.copy_from_slice(&root_seed);

    // Deterministic device nostr key via `did_rust` (same derivation as personas);
    // never fall back to a random key, which would silently change the pubkey.
    let (pubkey_hex, secp_priv_bytes) =
        did_rust::crypto::derive_nostr_keypair(&seed_arr, device_derivation_index)
            .map_err(|_| DidFfiError::DerivationFailed)?;
    let secp_priv_bytes = Zeroizing::new(secp_priv_bytes);
    let signing_key = SecpSigningKey::from_bytes(secp_priv_bytes.as_slice())
        .map_err(|_| DidFfiError::DerivationFailed)?;

    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);

    let content = signed_delta_json.trim().to_string();
    let device_did = serde_json::from_str::<Value>(&content)
        .ok()
        .and_then(|v| v.get("device_did").and_then(|d| d.as_str()).map(|s| s.to_string()))
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| {
            did_rust::crypto::derive_ed25519_did(&seed_arr, device_derivation_index)
                .map(|(did, _)| did)
                .unwrap_or_default()
        });

    let tags = vec![
        vec!["t".to_string(), "iyou-sync-delta".to_string()],
        vec!["d".to_string(), device_did.trim().to_string()],
        vec!["p".to_string(), target_home_did.trim().to_string()],
    ];

    let serialized_prehash = serde_json::to_string(&serde_json::json!([
        0,
        pubkey_hex,
        now,
        NOSTR_KIND_PAIRING,
        tags,
        content
    ]))
    .map_err(|_| DidFfiError::InternalError)?;

    let hash: [u8; 32] = sha2::Sha256::digest(serialized_prehash.as_bytes()).into();
    let id_hex = hex::encode(hash);

    let schnorr_sig = signing_key
        .sign_raw(&hash, &Default::default())
        .map_err(|_| DidFfiError::SigningFailed)?;
    let sig_hex = hex::encode(schnorr_sig.to_bytes());

    let event = serde_json::json!({
        "id": id_hex,
        "pubkey": pubkey_hex,
        "created_at": now,
        "kind": NOSTR_KIND_PAIRING,
        "tags": tags,
        "content": content,
        "sig": sig_hex,
    });

    serde_json::to_string(&event).map_err(|_| DidFfiError::InternalError)
}

/// Sign an arbitrary unsigned NIP-01 Nostr event (`kind`, optional `created_at`,
/// `tags`, `content`) using the derived BIP-340 secp256k1 keypair at
/// `derivation_index`.
///
/// Security Invariant: Fails closed with `DidFfiError::RootAnchorRestricted` when
/// `derivation_index == 0` (`Level 0` Root Anchor air-gap).
pub fn sign_nostr_event(
    root_seed: Vec<u8>,
    derivation_index: u32,
    unsigned_event_json: String,
) -> Result<String, DidFfiError> {
    if derivation_index == 0 {
        return Err(DidFfiError::RootAnchorRestricted);
    }
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let mut seed_arr = Zeroizing::new([0u8; 32]);
    seed_arr.copy_from_slice(&root_seed);

    let parsed: Value = serde_json::from_str(unsigned_event_json.trim())
        .map_err(|_| DidFfiError::InvalidPayload)?;
    let obj = parsed.as_object().ok_or(DidFfiError::InvalidPayload)?;

    let kind = obj
        .get("kind")
        .and_then(|v| v.as_u64())
        .ok_or(DidFfiError::InvalidPayload)?;

    let created_at: u64 = match obj.get("created_at") {
        Some(v) => v.as_u64().ok_or(DidFfiError::InvalidPayload)?,
        None => std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0),
    };

    let tags: Vec<Vec<String>> = match obj.get("tags") {
        Some(v) => {
            let arr = v.as_array().ok_or(DidFfiError::InvalidPayload)?;
            let mut out = Vec::with_capacity(arr.len());
            for tag in arr {
                let items = tag.as_array().ok_or(DidFfiError::InvalidPayload)?;
                let mut row = Vec::with_capacity(items.len());
                for elem in items {
                    let s = elem.as_str().ok_or(DidFfiError::InvalidPayload)?;
                    row.push(s.to_string());
                }
                out.push(row);
            }
            out
        }
        None => Vec::new(),
    };

    let content: String = match obj.get("content") {
        Some(v) => v
            .as_str()
            .ok_or(DidFfiError::InvalidPayload)?
            .to_string(),
        None => String::new(),
    };

    // Derive genuine BIP-340 secp256k1 Nostr keypair via `did_rust`.
    let (pubkey_hex, secp_priv_bytes) =
        did_rust::crypto::derive_nostr_keypair(&seed_arr, derivation_index)
            .map_err(|_| DidFfiError::DerivationFailed)?;
    let secp_priv_bytes = Zeroizing::new(secp_priv_bytes);
    let signing_key = SecpSigningKey::from_bytes(secp_priv_bytes.as_slice())
        .map_err(|_| DidFfiError::DerivationFailed)?;

    // Canonical NIP-01 commitment: SHA-256([0, pubkey, created_at, kind, tags, content])
    let serialized_prehash = serde_json::to_string(&serde_json::json!([
        0,
        pubkey_hex,
        created_at,
        kind,
        tags,
        content
    ]))
    .map_err(|_| DidFfiError::InternalError)?;

    let hash: [u8; 32] = sha2::Sha256::digest(serialized_prehash.as_bytes()).into();
    let id_hex = hex::encode(hash);

    let schnorr_sig = signing_key
        .sign_raw(&hash, &Default::default())
        .map_err(|_| DidFfiError::SigningFailed)?;
    let sig_hex = hex::encode(schnorr_sig.to_bytes());

    let signed_event = serde_json::json!({
        "id": id_hex,
        "pubkey": pubkey_hex,
        "created_at": created_at,
        "kind": kind,
        "tags": tags,
        "content": content,
        "sig": sig_hex,
    });

    serde_json::to_string(&signed_event).map_err(|_| DidFfiError::InternalError)
}

/// Decrypt an inbound `iyou_home` manifest-sync envelope.
///
/// Wire: `ManifestSyncEnvelope { ver, device_did, exported_at, nonce_b64, ciphertext_b64 }`.
/// Key: HKDF-SHA256(ikm = root_seed, salt = None, info = `b"iyou-home/manifest-sync/v1"`).
/// AAD: `"{device_did}\0iyou-home-manifest-sync\0{exported_at}"` (binds the envelope
/// to this device and its export instant; tampering with either fails decryption).
pub fn decrypt_manifest_sync(
    root_seed: Vec<u8>,
    envelope_json: String,
) -> Result<ManifestSyncPayloadFfi, DidFfiError> {
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let envelope: Value =
        serde_json::from_str(envelope_json.trim()).map_err(|_| DidFfiError::InvalidPayload)?;
    let device_did = envelope
        .get("device_did")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .ok_or(DidFfiError::InvalidPayload)?;
    let exported_at = envelope
        .get("exported_at")
        .and_then(|v| v.as_i64())
        .ok_or(DidFfiError::InvalidPayload)?;
    let nonce_b64 = envelope
        .get("nonce_b64")
        .and_then(|v| v.as_str())
        .ok_or(DidFfiError::InvalidPayload)?;
    let ciphertext_b64 = envelope
        .get("ciphertext_b64")
        .and_then(|v| v.as_str())
        .ok_or(DidFfiError::InvalidPayload)?;
    let nonce_bytes = base64.decode(nonce_b64).map_err(|_| DidFfiError::InvalidPayload)?;
    if nonce_bytes.len() != 12 {
        return Err(DidFfiError::InvalidPayload);
    }
    let ciphertext = base64.decode(ciphertext_b64).map_err(|_| DidFfiError::InvalidPayload)?;

    let hk = Hkdf::<Sha256>::new(None, &root_seed);
    let mut key = Zeroizing::new([0u8; 32]);
    hk.expand(MANIFEST_SYNC_HKDF_INFO, key.as_mut_slice())
        .map_err(|_| DidFfiError::InternalError)?;
    let cipher = Aes256Gcm::new_from_slice(key.as_slice()).map_err(|_| DidFfiError::InternalError)?;
    let aad = format!("{}\0iyou-home-manifest-sync\0{}", device_did, exported_at);
    let decrypted = cipher
        .decrypt(Nonce::from_slice(&nonce_bytes), Payload { msg: &ciphertext, aad: aad.as_bytes() })
        .map_err(|_| DidFfiError::DecryptionFailed)?;

    let payload: Value =
        serde_json::from_slice(&decrypted).map_err(|_| DidFfiError::InvalidPayload)?;
    let ver = payload.get("ver").and_then(|v| v.as_u64()).unwrap_or(1) as u32;
    let payload_exported_at = payload.get("exported_at").and_then(|v| v.as_i64()).unwrap_or(exported_at);
    let mut personas = Vec::new();
    if let Some(arr) = payload.get("personas").and_then(|v| v.as_array()) {
        for item in arr {
            personas.push(parse_manifest_persona(item));
        }
    }
    let mut removed_profile_ids = Vec::new();
    if let Some(arr) = payload.get("removed_profile_ids").and_then(|v| v.as_array()) {
        for item in arr {
            if let Some(s) = item.as_str() {
                let trimmed = s.trim();
                if !trimmed.is_empty() {
                    removed_profile_ids.push(trimmed.to_string());
                }
            }
        }
    }
    // Authenticated (sealed-payload) home DID only; unauthenticated envelope
    // fields must never be trusted to rebind `paired_home_device_did`.
    let home_device_did = payload
        .get("home_device_did")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());
    Ok(ManifestSyncPayloadFfi {
        ver,
        exported_at: payload_exported_at,
        personas,
        removed_profile_ids,
        home_device_did,
    })
}

pub fn sign_credential_presentation(
    root_seed: Vec<u8>,
    derivation_index: u32,
    vc_json: String,
    challenge: String,
    audience: String,
) -> Result<String, DidFfiError> {
    if derivation_index == 0 {
        return Err(DidFfiError::AirGapViolation);
    }
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let mut seed_arr = Zeroizing::new([0u8; 32]);
    seed_arr.copy_from_slice(&root_seed);

    let (did, priv_bytes) = did_rust::crypto::derive_ed25519_did(&seed_arr, derivation_index)
        .map_err(|_| DidFfiError::DerivationFailed)?;
    let priv_bytes = Zeroizing::new(priv_bytes);
    let signing_key = SigningKey::from_bytes(&priv_bytes);

    let vc_val: Value = serde_json::from_str(&vc_json).map_err(|_| DidFfiError::InvalidPayload)?;

    let mut payload_map = serde_json::Map::new();
    payload_map.insert(
        "@context".to_string(),
        json!(["https://www.w3.org/2018/credentials/v1"]),
    );
    payload_map.insert("type".to_string(), json!(["VerifiablePresentation"]));
    payload_map.insert("holder".to_string(), json!(did));
    let vc_arr = match vc_val {
        Value::Array(arr) => Value::Array(arr),
        other => Value::Array(vec![other]),
    };
    payload_map.insert("verifiableCredential".to_string(), vc_arr);
    payload_map.insert("challenge".to_string(), json!(challenge));
    payload_map.insert("audience".to_string(), json!(audience));

    let payload_val = Value::Object(payload_map);

    let canonical_bytes = did_rust::canonical::canonicalize_json(&payload_val)
        .map_err(|_| DidFfiError::SigningFailed)?;

    let signature = signing_key.sign(&canonical_bytes);
    let sig_hex = hex::encode(signature.to_bytes());

    let created = chrono::Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Secs, true);
    let proof = json!({
        "type": "Ed25519Signature2020",
        "created": created,
        "verificationMethod": format!("{}#{}", did, did),
        "proofPurpose": "authentication",
        "challenge": challenge,
        "domain": audience,
        "proofValue": sig_hex,
    });

    let mut full_vp = payload_val;
    full_vp
        .as_object_mut()
        .ok_or(DidFfiError::InternalError)?
        .insert("proof".to_string(), proof);

    serde_json::to_string(&full_vp).map_err(|_| DidFfiError::InternalError)
}

pub fn build_session_kill_switch_event(
    root_seed: Vec<u8>,
    derivation_indices: Vec<u32>,
) -> Result<String, DidFfiError> {
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    if derivation_indices.is_empty() {
        return Err(DidFfiError::InvalidPayload);
    }
    for &idx in &derivation_indices {
        if idx == 0 {
            return Err(DidFfiError::AirGapViolation);
        }
    }

    let mut seed_arr = Zeroizing::new([0u8; 32]);
    seed_arr.copy_from_slice(&root_seed);

    let mut affected_dids = Vec::new();
    for &idx in &derivation_indices {
        let (did, _) = did_rust::crypto::derive_ed25519_did(&seed_arr, idx)
            .map_err(|_| DidFfiError::DerivationFailed)?;
        affected_dids.push(did);
    }

    let hk = Hkdf::<Sha256>::new(Some(b"iyou-session-revoke/v1"), &root_seed);
    let mut secp_bytes = Zeroizing::new([0u8; 32]);
    let info = format!("session-revoke-index:{}", derivation_indices[0]);
    hk.expand(info.as_bytes(), secp_bytes.as_mut_slice())
        .map_err(|_| DidFfiError::InternalError)?;
    let signing_key = SecpSigningKey::from_bytes(secp_bytes.as_slice())
        .unwrap_or_else(|_| SecpSigningKey::random(&mut rand::rngs::OsRng));

    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);

    let pubkey_hex = hex::encode(signing_key.verifying_key().to_bytes());

    let mut tags = vec![
        vec!["t".to_string(), "iyou-session-revoke".to_string()],
    ];
    for did in &affected_dids {
        tags.push(vec!["p".to_string(), did.clone()]);
        tags.push(vec!["did".to_string(), did.clone()]);
    }

    let content = serde_json::to_string(&serde_json::json!({
        "action": "revoke_sessions",
        "revoked_dids": affected_dids,
        "revoked_at": now,
    }))
    .map_err(|_| DidFfiError::InternalError)?;

    let serialized_prehash = serde_json::to_string(&serde_json::json!([
        0,
        pubkey_hex,
        now,
        NOSTR_KIND_PAIRING,
        tags,
        content
    ]))
    .map_err(|_| DidFfiError::InternalError)?;

    let hash: [u8; 32] = sha2::Sha256::digest(serialized_prehash.as_bytes()).into();
    let id_hex = hex::encode(hash);

    let schnorr_sig = signing_key
        .sign_raw(&hash, &Default::default())
        .map_err(|_| DidFfiError::SigningFailed)?;
    let sig_hex = hex::encode(schnorr_sig.to_bytes());

    let event = serde_json::json!({
        "id": id_hex,
        "pubkey": pubkey_hex,
        "created_at": now,
        "kind": NOSTR_KIND_PAIRING,
        "tags": tags,
        "content": content,
        "sig": sig_hex,
    });

    serde_json::to_string(&event).map_err(|_| DidFfiError::InternalError)
}

/// Ed25519 signature message bound to the mobile device DID and event timestamp.
pub fn device_unpair_sig_message(device_did: &str, created_at: u64) -> String {
    format!("iyou-device-unpair:{}:{}", device_did, created_at)
}

/// Build the signed Nostr `kind: 24133` self-revocation event for a companion unpair.
///
/// Wire parity with `iyou_home`: tags `["t","iyou-device-unpair"]`, `["d", device_did]`
/// and `["device_sig", <ed25519_sig_hex>]`. The signature is produced by the mobile
/// device keypair (derivation index 1) over `SHA-256(device_unpair_sig_message(...))`.
pub fn build_device_unpair_event(
    root_seed: Vec<u8>,
    device_did: String,
) -> Result<String, DidFfiError> {
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    let device_did = device_did.trim().to_string();
    if device_did.is_empty() {
        return Err(DidFfiError::InvalidPayload);
    }

    let mut seed_arr = Zeroizing::new([0u8; 32]);
    seed_arr.copy_from_slice(&root_seed);

    // Derive the mobile device keypair (Level 1 / index 1) and bind it to the DID tag.
    let (derived_did, priv_bytes) = did_rust::crypto::derive_ed25519_did(&seed_arr, 1)
        .map_err(|_| DidFfiError::DerivationFailed)?;
    if derived_did != device_did {
        return Err(DidFfiError::VerificationFailed);
    }
    let priv_bytes = Zeroizing::new(priv_bytes);
    let signing_key = SigningKey::from_bytes(&priv_bytes);

    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);

    let message = device_unpair_sig_message(&device_did, now);
    let digest: [u8; 32] = Sha256::digest(message.as_bytes()).into();
    let device_sig = signing_key.sign(&digest);
    let device_sig_hex = hex::encode(device_sig.to_bytes());
    let device_sig_hash_hex = hex::encode(digest);

    let content = serde_json::to_string(&serde_json::json!({
        "action": "unpair_device",
        "device_did": device_did,
        "unpaired_at": now,
        "device_sig_message": message,
        "device_sig_hash": device_sig_hash_hex,
    }))
    .map_err(|_| DidFfiError::InternalError)?;

    let tags = vec![
        vec!["t".to_string(), "iyou-device-unpair".to_string()],
        vec!["d".to_string(), device_did],
        vec!["device_sig".to_string(), device_sig_hex],
    ];

    // Nostr envelope signing stays in the existing secp256k1/schnorr domain.
    let hk = Hkdf::<Sha256>::new(Some(b"iyou-device-unpair/v1"), &root_seed);
    let mut secp_bytes = Zeroizing::new([0u8; 32]);
    hk.expand(b"device-index:1", secp_bytes.as_mut_slice())
        .map_err(|_| DidFfiError::InternalError)?;
    let nostr_key = SecpSigningKey::from_bytes(secp_bytes.as_slice())
        .unwrap_or_else(|_| SecpSigningKey::random(&mut rand::rngs::OsRng));
    let pubkey_hex = hex::encode(nostr_key.verifying_key().to_bytes());

    let serialized_prehash = serde_json::to_string(&serde_json::json!([
        0,
        pubkey_hex,
        now,
        NOSTR_KIND_PAIRING,
        tags,
        content
    ]))
    .map_err(|_| DidFfiError::InternalError)?;
    let hash: [u8; 32] = Sha256::digest(serialized_prehash.as_bytes()).into();
    let id_hex = hex::encode(hash);
    let schnorr_sig = nostr_key
        .sign_raw(&hash, &Default::default())
        .map_err(|_| DidFfiError::SigningFailed)?;

    let event = serde_json::json!({
        "id": id_hex,
        "pubkey": pubkey_hex,
        "created_at": now,
        "kind": NOSTR_KIND_PAIRING,
        "tags": tags,
        "content": content,
        "sig": hex::encode(schnorr_sig.to_bytes()),
    });
    serde_json::to_string(&event).map_err(|_| DidFfiError::InternalError)
}

// --- SEC-003: 2-of-3 Inner Circle social recovery (Shamir GF(256)) ---

pub const RECOVERY_THRESHOLD: u32 = 2;
pub const RECOVERY_SHARD_COUNT: u32 = 3;
const RECOVERY_AAD_PREFIX: &[u8] = b"iyourecover/shard/v1";

#[derive(Clone, Debug, Serialize, Deserialize)]
struct RecoveryShardBundle {
    v: u32,
    k: u32,
    n: u32,
    x: u8,
    /// Guardian DID this shard was issued to.
    g: String,
    iv: String,
    ct: String,
    /// First 8 bytes of SHA-256(root_seed), hex-encoded, for cross-shard integrity.
    check: String,
}

/// GF(256) multiplication with the AES irreducible polynomial x^8+x^4+x^3+x+1.
fn gf_mul(mut a: u8, mut b: u8) -> u8 {
    let mut product = 0u8;
    while b != 0 {
        if b & 1 == 1 {
            product ^= a;
        }
        let high_bit = a & 0x80;
        a <<= 1;
        if high_bit != 0 {
            a ^= 0x1b;
        }
        b >>= 1;
    }
    product
}

fn gf_inv(a: u8) -> Option<u8> {
    if a == 0 {
        return None;
    }
    // In GF(256), a^254 == a^-1.
    let mut result = 1u8;
    let mut base = a;
    let mut exponent = 254u16;
    while exponent > 0 {
        if exponent & 1 == 1 {
            result = gf_mul(result, base);
        }
        base = gf_mul(base, base);
        exponent >>= 1;
    }
    Some(result)
}

fn extract_shard_bundle(input: &str) -> &str {
    let trimmed = input.trim();
    if trimmed.starts_with("iyourecover://") {
        trimmed
            .split_once("bundle=")
            .map(|(_, bundle)| bundle)
            .unwrap_or(trimmed)
    } else {
        trimmed
    }
}

fn shard_aes_key(guardian_did: &str) -> [u8; 32] {
    let mut hasher = Sha256::new();
    hasher.update(RECOVERY_AAD_PREFIX);
    hasher.update(b"\0");
    hasher.update(guardian_did.as_bytes());
    hasher.finalize().into()
}

fn shard_aad(x: u8, guardian_did: &str) -> Vec<u8> {
    let mut aad = RECOVERY_AAD_PREFIX.to_vec();
    aad.push(b':');
    aad.extend_from_slice(x.to_string().as_bytes());
    aad.push(b':');
    aad.extend_from_slice(guardian_did.as_bytes());
    aad
}

/// Split a 32-byte root seed into 3 encrypted guardian shard bundles (2-of-3).
pub fn split_root_seed_shards(
    root_seed: Vec<u8>,
    guardian_dids: Vec<String>,
) -> Result<Vec<String>, DidFfiError> {
    let root_seed = Zeroizing::new(root_seed);
    if root_seed.len() != 32 {
        return Err(DidFfiError::InvalidSeedLength);
    }
    if guardian_dids.len() != RECOVERY_SHARD_COUNT as usize
        || guardian_dids.iter().any(|did| did.trim().is_empty())
    {
        return Err(DidFfiError::InvalidPayload);
    }
    let mut unique = std::collections::BTreeSet::new();
    for did in &guardian_dids {
        if !unique.insert(did.trim()) {
            return Err(DidFfiError::InvalidPayload);
        }
    }

    let seed_digest: [u8; 32] = Sha256::digest(root_seed.as_slice()).into();
    let check_hex = hex::encode(&seed_digest[..8]);

    // Each seed byte gets an independent degree-1 polynomial y = seed_byte XOR (slope * x).
    let mut slopes = Zeroizing::new([0u8; 32]);
    rand::rngs::OsRng.fill_bytes(slopes.as_mut_slice());
    let mut shares = Vec::with_capacity(RECOVERY_SHARD_COUNT as usize);
    for x in 1u8..=RECOVERY_SHARD_COUNT as u8 {
        let share: Vec<u8> = root_seed
            .iter()
            .zip(slopes.iter())
            .map(|(&byte, &slope)| byte ^ gf_mul(slope, x))
            .collect();
        shares.push(share);
    }

    let mut bundles = Vec::with_capacity(shares.len());
    for (index, share) in shares.iter().enumerate() {
        let x = (index + 1) as u8;
        let guardian_did = guardian_dids[index].trim();
        let cipher = Aes256Gcm::new_from_slice(&shard_aes_key(guardian_did))
            .map_err(|_| DidFfiError::InternalError)?;
        let mut iv_bytes = [0u8; 12];
        rand::rngs::OsRng.fill_bytes(&mut iv_bytes);
        let ciphertext = cipher
            .encrypt(
                Nonce::from_slice(&iv_bytes),
                Payload {
                    msg: share,
                    aad: &shard_aad(x, guardian_did),
                },
            )
            .map_err(|_| DidFfiError::InternalError)?;
        let bundle = RecoveryShardBundle {
            v: 1,
            k: RECOVERY_THRESHOLD,
            n: RECOVERY_SHARD_COUNT,
            x,
            g: guardian_did.to_string(),
            iv: base64.encode(iv_bytes),
            ct: base64.encode(ciphertext),
            check: check_hex.clone(),
        };
        let json = serde_json::to_vec(&bundle).map_err(|_| DidFfiError::InternalError)?;
        bundles.push(base64url.encode(json));
    }
    Ok(bundles)
}

/// Reconstruct the 32-byte root seed from any 2 (or 3) guardian shard bundles.
pub fn reconstruct_root_seed_from_shards(shards: Vec<String>) -> Result<Vec<u8>, DidFfiError> {
    if shards.len() < RECOVERY_THRESHOLD as usize || shards.len() > RECOVERY_SHARD_COUNT as usize {
        return Err(DidFfiError::InvalidPayload);
    }

    let mut points: Vec<(u8, Vec<u8>)> = Vec::new();
    let mut expected_check: Option<String> = None;
    for bundle_str in shards {
        let json = base64url
            .decode(extract_shard_bundle(&bundle_str))
            .map_err(|_| DidFfiError::InvalidPayload)?;
        let bundle: RecoveryShardBundle =
            serde_json::from_slice(&json).map_err(|_| DidFfiError::InvalidPayload)?;
        if bundle.v != 1
            || bundle.k != RECOVERY_THRESHOLD
            || bundle.n != RECOVERY_SHARD_COUNT
            || bundle.x == 0
            || bundle.x > RECOVERY_SHARD_COUNT as u8
            || bundle.g.trim().is_empty()
        {
            return Err(DidFfiError::InvalidPayload);
        }
        if let Some(check) = &expected_check {
            if check != &bundle.check {
                return Err(DidFfiError::VerificationFailed);
            }
        } else {
            expected_check = Some(bundle.check.clone());
        }
        if points.iter().any(|(x, _)| *x == bundle.x) {
            return Err(DidFfiError::InvalidPayload);
        }

        let cipher = Aes256Gcm::new_from_slice(&shard_aes_key(bundle.g.trim()))
            .map_err(|_| DidFfiError::InvalidPayload)?;
        let iv = base64
            .decode(&bundle.iv)
            .map_err(|_| DidFfiError::InvalidPayload)?;
        if iv.len() != 12 {
            return Err(DidFfiError::InvalidPayload);
        }
        let ciphertext = base64
            .decode(&bundle.ct)
            .map_err(|_| DidFfiError::InvalidPayload)?;
        let share = Zeroizing::new(
            cipher
                .decrypt(
                    Nonce::from_slice(&iv),
                    Payload {
                        msg: &ciphertext,
                        aad: &shard_aad(bundle.x, bundle.g.trim()),
                    },
                )
                .map_err(|_| DidFfiError::DecryptionFailed)?,
        );
        if share.len() != 32 {
            return Err(DidFfiError::InvalidSeedLength);
        }
        points.push((bundle.x, share.to_vec()));
    }

    let mut root_seed = Zeroizing::new([0u8; 32]);
    for byte_index in 0..32 {
        // Lagrange interpolation at x=0 over GF(256).
        let mut value = 0u8;
        for (x_i, share_i) in &points {
            let mut basis = 1u8;
            for (x_j, _) in &points {
                if x_i == x_j {
                    continue;
                }
                let denominator = gf_inv(x_i ^ x_j).ok_or(DidFfiError::InvalidPayload)?;
                basis = gf_mul(basis, gf_mul(*x_j, denominator));
            }
            value ^= gf_mul(share_i[byte_index], basis);
        }
        root_seed[byte_index] = value;
    }

    let actual: [u8; 32] = Sha256::digest(root_seed.as_slice()).into();
    if expected_check
        .map(|check| check != hex::encode(&actual[..8]))
        .unwrap_or(true)
    {
        return Err(DidFfiError::VerificationFailed);
    }
    Ok(root_seed.to_vec())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_x25519_pairing_round_trip() {
        // 1. Simulate desktop creating Frame 1
        let frame_id = "test-frame-123".to_string();
        let mut desktop_secret_bytes = [0u8; 32];
        rand::rngs::OsRng.fill_bytes(&mut desktop_secret_bytes);
        let desktop_secret = StaticSecret::from(desktop_secret_bytes);
        let desktop_pub_hex = hex::encode(X25519PublicKey::from(&desktop_secret).as_bytes());

        let mut nonce = [0u8; 12];
        rand::rngs::OsRng.fill_bytes(&mut nonce);
        let nonce_hex = hex::encode(nonce);

        // 2. Mobile begins pairing
        let device_did = "did:key:z6MkuTestDevice123".to_string();
        let verification_code = "A6JD3R".to_string();
        let session = begin_mobile_pairing(
            frame_id.clone(),
            device_did.clone(),
            "iPhone 15 Pro".to_string(),
            verification_code.clone(),
        )
        .expect("begin_mobile_pairing must succeed");

        assert!(session.ack_uri.starts_with("iyouhome://pair-ack?"));

        // 3. Desktop seals 32-byte root seed for mobile
        let original_seed = generate_root_seed();
        let mobile_pub_bytes = hex::decode(&session.mobile_x25519_pub_hex).unwrap();
        let mut mobile_pub_arr = [0u8; 32];
        mobile_pub_arr.copy_from_slice(&mobile_pub_bytes);
        let mobile_pub = X25519PublicKey::from(mobile_pub_arr);

        let shared_desktop = desktop_secret.diffie_hellman(&mobile_pub);
        let hk = Hkdf::<Sha256>::new(Some(&nonce[..]), shared_desktop.as_bytes());
        let mut key = Zeroizing::new([0u8; 32]);
        hk.expand(PAIRING_HKDF_INFO, key.as_mut_slice()).unwrap();

        let cipher = Aes256Gcm::new_from_slice(key.as_slice()).unwrap();
        let mut iv = [0u8; 12];
        rand::rngs::OsRng.fill_bytes(&mut iv);
        let aad = format!("{}\0{}", device_did, frame_id);
        let ct = cipher
            .encrypt(
                Nonce::from_slice(&iv),
                Payload {
                    msg: &original_seed,
                    aad: aad.as_bytes(),
                },
            )
            .unwrap();

        let sealed_uri = format!(
            "iyouhome://pair-sealed?frame_id={}&did={}&iv={}&ct={}&ver=1",
            frame_id,
            percent_encode(&device_did),
            percent_encode(&base64.encode(iv)),
            percent_encode(&base64.encode(ct))
        );

        // 4. Mobile completes pairing
        let manifest = complete_mobile_pairing(
            session.session_id,
            desktop_pub_hex,
            nonce_hex,
            device_did,
            sealed_uri,
        )
        .expect("complete_mobile_pairing must decrypt");

        assert_eq!(manifest.root_seed, original_seed);
    }

    #[test]
    fn test_disclosure_card_level0_and_level0_5() {
        let seed = generate_root_seed();
        // Level 0: Root Anchor signing binding L1 and L2
        let card_l0 = sign_disclosure_card(
            seed.clone(),
            "Level0".to_string(),
            vec![1, 2],
            Some("did:key:z6MkRecipient".to_string()),
        )
        .expect("sign_disclosure_card Level0 must succeed");

        let verified_l0 = verify_disclosure_card(card_l0).expect("verification must succeed");
        assert_eq!(verified_l0.trust_tier, "Level0");
        assert_eq!(verified_l0.disclosed_aliases.len(), 2);
        assert_eq!(verified_l0.recipient_did, "did:key:z6MkRecipient");
        assert!(verified_l0.is_valid);

        // Level 0.5: Trusted Alliance (L1 Public Persona signing binding L2+)
        let card_l0_5 = sign_disclosure_card(
            seed.clone(),
            "Level0_5".to_string(),
            vec![2, 3],
            None,
        )
        .expect("sign_disclosure_card Level0_5 must succeed");

        let verified_l0_5 = verify_disclosure_card(card_l0_5).expect("verification must succeed");
        assert_eq!(verified_l0_5.trust_tier, "Level0_5");
        assert_eq!(verified_l0_5.disclosed_aliases.len(), 2);
        assert!(verified_l0_5.is_valid);
    }

    #[test]
    fn test_vault_backup_round_trip() {
        let seed = generate_root_seed();
        let personas_json = r#"[{"id":"p1","label":"Main","level":1,"derivation_index":1,"active":true}]"#;
        let contacts_json = r#"[{"peer_id":"did:key:z6MkPeer","display_name":"Alice","trust_level":"Level1"}]"#;
        let passphrase = "backup-pin-secure-passphrase";

        let encrypted = export_vault_backup(
            seed.clone(),
            personas_json.to_string(),
            contacts_json.to_string(),
            passphrase.to_string(),
        )
        .expect("export must succeed");

        assert!(encrypted.contains("\"format\":\"iyoubackup\""));

        let restored = import_vault_backup(encrypted.clone(), passphrase.to_string())
            .expect("import must succeed");
        assert_eq!(restored.root_seed, seed);
        assert_eq!(restored.personas.len(), 1);
        assert_eq!(restored.contacts_json.len(), 1);

        let wrong_pw = import_vault_backup(encrypted, "wrong-passphrase".to_string());
        assert!(matches!(wrong_pw, Err(DidFfiError::DecryptionFailed)));
    }

    #[test]
    fn test_wrap_unwrap_seed_round_trip() {
        let seed = generate_root_seed();
        let passphrase = "correct-horse-battery-staple";
        let wrapped = wrap_seed_with_passphrase(seed.clone(), passphrase.to_string())
            .expect("wrapping must succeed");

        assert!(wrapped.contains("\"ver\":2"));
        assert!(wrapped.contains("\"argon2id\""));
        assert!(wrapped.contains("\"ciphertext_b64\""));
        assert!(wrapped.contains("\"tag_b64\""));

        let unwrapped = unwrap_seed_with_passphrase(wrapped.clone(), passphrase.to_string())
            .expect("unwrapping must succeed");
        assert_eq!(seed, unwrapped);

        let failed = unwrap_seed_with_passphrase(wrapped, "wrong-passphrase".to_string());
        assert!(matches!(failed, Err(DidFfiError::DecryptionFailed)));
    }

    #[test]
    fn test_sign_sync_delta_and_relay_event() {
        let seed = generate_root_seed();
        let payload = r#"{"personas":[{"profile_id":"burner-1","name":"Gaming","level":2,"derivation_index":2,"active":false}]}"#;
        let item_id = "sync-item-1".to_string();
        let signed = sign_sync_delta(seed.clone(), 1, item_id.clone(), payload.to_string(), 1765400000)
            .expect("sign_sync_delta must succeed");

        assert!(signed.device_did.starts_with("did:key:z6Mk"));
        assert_eq!(signed.payload_json, payload);
        assert!(!signed.signature_b58.is_empty());

        // Signature must verify as Ed25519 over SHA-256("{item_id}\0{payload_json}"),
        // matching iyou_home's verify_sync_item_signature primary branch.
        let mut seed_arr = [0u8; 32];
        seed_arr.copy_from_slice(&seed);
        let (_, priv_bytes) = did_rust::crypto::derive_ed25519_did(&seed_arr, 1).unwrap();
        let verifying = SigningKey::from_bytes(&priv_bytes).verifying_key();
        let sig_bytes = bs58::decode(&signed.signature_b58).into_vec().unwrap();
        let mut sig_arr = [0u8; 64];
        sig_arr.copy_from_slice(&sig_bytes);
        let digest: [u8; 32] = Sha256::digest(format!("{}\0{}", item_id, payload).as_bytes()).into();
        assert!(verifying.verify(&digest, &Signature::from_bytes(&sig_arr)).is_ok());

        // Level 0 device index is air-gap restricted from sync signing.
        assert!(matches!(
            sign_sync_delta(seed.clone(), 0, item_id.clone(), payload.to_string(), 1765400000),
            Err(DidFfiError::RootAnchorRestricted)
        ));

        let content_json = serde_json::json!({
            "item_id": item_id,
            "type": "sync_delta",
            "device_did": signed.device_did.clone(),
            "item_type": "batch",
            "payload": serde_json::from_str::<Value>(payload).unwrap(),
            "signature": signed.signature_b58.clone(),
            "timestamp": 1765400000u64,
        });
        let event_json = build_sync_delta_relay_event(
            seed.clone(),
            1,
            "did:key:z6MkTargetHome".to_string(),
            content_json.to_string(),
        )
        .expect("build_sync_delta_relay_event must succeed");

        assert!(event_json.contains("\"kind\":24133"));
        assert!(event_json.contains("\"iyou-sync-delta\""));
        assert!(event_json.contains("did:key:z6MkTargetHome"));
        assert!(event_json.contains(&signed.device_did));

        // Event pubkey must be the deterministic did_rust nostr keypair for index 1.
        let (expected_pubkey, _) = did_rust::crypto::derive_nostr_keypair(&seed_arr, 1).unwrap();
        let event_val: Value = serde_json::from_str(&event_json).unwrap();
        assert_eq!(event_val["pubkey"].as_str().unwrap(), expected_pubkey);
        let tags = event_val["tags"].as_array().unwrap();
        assert_eq!(tags[0], json!(["t", "iyou-sync-delta"]));
        assert_eq!(tags[1], json!(["d", signed.device_did]));
        assert_eq!(tags[2], json!(["p", "did:key:z6MkTargetHome"]));
    }

    fn encrypt_manifest_sync_envelope(
        seed: &[u8],
        device_did: &str,
        exported_at: i64,
        payload: &Value,
    ) -> String {
        let hk = Hkdf::<Sha256>::new(None, seed);
        let mut key = [0u8; 32];
        hk.expand(MANIFEST_SYNC_HKDF_INFO, &mut key).unwrap();
        let cipher = Aes256Gcm::new_from_slice(&key).unwrap();
        let mut nonce_bytes = [0u8; 12];
        rand::rngs::OsRng.fill_bytes(&mut nonce_bytes);
        let aad = format!("{}\0iyou-home-manifest-sync\0{}", device_did, exported_at);
        let plaintext = serde_json::to_vec(payload).unwrap();
        let ciphertext = cipher
            .encrypt(
                Nonce::from_slice(&nonce_bytes),
                Payload { msg: &plaintext, aad: aad.as_bytes() },
            )
            .unwrap();
        serde_json::json!({
            "ver": 1,
            "device_did": device_did,
            "exported_at": exported_at,
            "nonce_b64": base64.encode(nonce_bytes),
            "ciphertext_b64": base64.encode(ciphertext),
        })
        .to_string()
    }

    #[test]
    fn test_verification_code_normalization() {
        assert_eq!(normalize_verification_code(" a6-jd-3r "), "A6JD3R");
        let session = begin_mobile_pairing(
            "frame-norm-rust".to_string(),
            "did:key:z6MkuTestDevice123".to_string(),
            "Pixel 9 Pro".to_string(),
            " a6-jd-3r ".to_string(),
        )
        .expect("begin_mobile_pairing must normalize lowercase/hyphenated codes");
        assert!(session.ack_uri.contains("code=A6JD3R"));

        let event_json = build_pairing_relay_event(
            "frame-norm-rust".to_string(),
            session.mobile_x25519_pub_hex.clone(),
            "did:key:z6MkuTestDevice123".to_string(),
            "Pixel 9 Pro".to_string(),
            "a6JD-3r".to_string(),
        )
        .expect("build_pairing_relay_event must normalize lowercase/hyphenated codes");
        assert!(event_json.contains("\"kind\":24133"));
        assert!(event_json.contains("A6JD3R"));
        assert!(!event_json.contains("a6JD-3r"));

        assert!(begin_mobile_pairing(
            "frame-norm-rust".to_string(),
            "did:key:z6MkuTestDevice123".to_string(),
            "Pixel 9 Pro".to_string(),
            "ab-12".to_string(),
        )
        .is_err());
        assert!(build_pairing_relay_event(
            "frame-norm-rust".to_string(),
            session.mobile_x25519_pub_hex,
            "did:key:z6MkuTestDevice123".to_string(),
            "Pixel 9 Pro".to_string(),
            "ab-12".to_string(),
        )
        .is_err());
    }

    #[test]
    fn test_decrypt_manifest_sync_restores_home_device_did() {
        let seed = generate_root_seed();
        let exported_at: i64 = 1765400000;
        let payload = json!({
            "ver": 1,
            "exported_at": exported_at,
            "personas": [],
            "removed_profile_ids": [],
            "home_device_did": " did:key:z6MkDesktopHomeNode "
        });
        let envelope = encrypt_manifest_sync_envelope(&seed, "did:key:z6MkDevice1", exported_at, &payload);
        let decrypted = decrypt_manifest_sync(seed, envelope).expect("decrypt must succeed");
        assert_eq!(decrypted.home_device_did.as_deref(), Some("did:key:z6MkDesktopHomeNode"));
    }

    #[test]
    fn test_decrypt_manifest_sync_round_trip_and_wrong_aad_rejection() {
        let seed = generate_root_seed();
        let device_did = "did:key:z6MkDevice1";
        let exported_at: i64 = 1765400000;
        let payload = json!({
            "ver": 1,
            "exported_at": exported_at,
            "personas": [{
                "profile_id": "burner-uuid-1",
                "name": "Gaming",
                "level": 2,
                "derivation_index": 4,
                "active": false,
                "handle": "gaming",
                "nip05": "gaming@iyou.me",
                "display_name": "Gaming Display",
                "avatar_url": "https://cdn.example/avatar.png",
                "banner_url": "https://cdn.example/banner.png",
                "bio": "field notes",
                "did_key": "did:key:z6MkReindexed4",
                "nostr_pubkey_hex": "AB12CD"
            }],
            "removed_profile_ids": ["ghost-uuid"]
        });
        let envelope = encrypt_manifest_sync_envelope(&seed, device_did, exported_at, &payload);

        let decrypted = decrypt_manifest_sync(seed.clone(), envelope.clone())
            .expect("decrypt_manifest_sync must succeed");
        assert_eq!(decrypted.ver, 1);
        assert_eq!(decrypted.exported_at, exported_at);
        assert_eq!(decrypted.personas.len(), 1);
        assert_eq!(decrypted.personas[0].profile_id, "burner-uuid-1");
        assert_eq!(decrypted.personas[0].derivation_index, 4);
        assert_eq!(decrypted.personas[0].display_name.as_deref(), Some("Gaming Display"));
        assert_eq!(decrypted.personas[0].avatar_url.as_deref(), Some("https://cdn.example/avatar.png"));
        assert_eq!(decrypted.personas[0].banner_url.as_deref(), Some("https://cdn.example/banner.png"));
        assert_eq!(decrypted.personas[0].bio.as_deref(), Some("field notes"));
        assert_eq!(decrypted.personas[0].did_key.as_deref(), Some("did:key:z6MkReindexed4"));
        assert_eq!(decrypted.personas[0].nostr_pubkey_hex.as_deref(), Some("ab12cd"));
        assert_eq!(decrypted.removed_profile_ids, vec!["ghost-uuid".to_string()]);
        // Legacy payload without home_device_did decodes as None.
        assert_eq!(decrypted.home_device_did, None);

        // Tampering with the AAD-bound exported_at must fail closed.
        let mut tampered: Value = serde_json::from_str(&envelope).unwrap();
        tampered["exported_at"] = json!(exported_at + 1);
        assert!(matches!(
            decrypt_manifest_sync(seed.clone(), tampered.to_string()),
            Err(DidFfiError::DecryptionFailed)
        ));

        // Wrong seed must also fail closed.
        let wrong_seed = generate_root_seed();
        assert!(matches!(
            decrypt_manifest_sync(wrong_seed, envelope),
            Err(DidFfiError::DecryptionFailed)
        ));
    }

    #[test]
    fn test_sign_credential_presentation_and_air_gap_violation() {
        let seed = generate_root_seed();
        let sample_vc = r#"{
            "@context": ["https://www.w3.org/2018/credentials/v1"],
            "id": "urn:uuid:test-cred-123",
            "type": ["VerifiableCredential", "civic.poly.voter"],
            "issuer": "did:key:z6MkuIssuer",
            "issuanceDate": "2026-11-22T00:00:00Z",
            "credentialSubject": {
                "id": "did:key:z6MkuSubject",
                "title": "Civic Voter Badge"
            }
        }"#;

        // Level 0 (master anchor) must fail with AirGapViolation
        let err = sign_credential_presentation(
            seed.clone(),
            0,
            sample_vc.to_string(),
            "challenge-nonce-123".to_string(),
            "https://poly.iyou.me".to_string(),
        );
        assert_eq!(err, Err(DidFfiError::AirGapViolation));

        // Level 1 / index 1 must succeed
        let vp_json = sign_credential_presentation(
            seed,
            1,
            sample_vc.to_string(),
            "challenge-nonce-123".to_string(),
            "https://poly.iyou.me".to_string(),
        )
        .expect("sign_credential_presentation should succeed for index >= 1");

        assert!(vp_json.contains("VerifiablePresentation"));
        assert!(vp_json.contains("civic.poly.voter"));
        assert!(vp_json.contains("challenge-nonce-123"));
        assert!(vp_json.contains("https://poly.iyou.me"));
        assert!(vp_json.contains("Ed25519Signature2020"));

        let verified = verify_presentation(vp_json).expect("verify_presentation must succeed");
        assert!(verified);
    }

    #[test]
    fn test_build_session_kill_switch_event() {
        let seed = generate_root_seed();

        // Air gap check: if index 0 is present, must reject with AirGapViolation
        let err = build_session_kill_switch_event(seed.clone(), vec![0, 1]);
        assert_eq!(err, Err(DidFfiError::AirGapViolation));

        // Empty indices check: must reject with InvalidPayload
        let empty_err = build_session_kill_switch_event(seed.clone(), vec![]);
        assert_eq!(empty_err, Err(DidFfiError::InvalidPayload));

        // Valid non-zero indices
        let event_json = build_session_kill_switch_event(seed, vec![1, 2])
            .expect("build_session_kill_switch_event must succeed");

        assert!(event_json.contains("\"kind\":24133"));
        assert!(event_json.contains("\"iyou-session-revoke\""));
        assert!(event_json.contains("revoke_sessions"));
        assert!(event_json.contains("revoked_dids"));
    }

    #[test]
    fn test_device_unpair_event_device_sig_wire_parity() {
        let seed = generate_root_seed();
        let device = derive_persona(seed.clone(), 1).expect("device persona must derive");

        let event_json =
            build_device_unpair_event(seed.clone(), device.did_key.clone()).unwrap();
        let event: Value = serde_json::from_str(&event_json).unwrap();

        assert_eq!(event["kind"].as_u64(), Some(NOSTR_KIND_PAIRING));

        let tags = event["tags"].as_array().unwrap();
        assert!(tags.contains(&json!(["t", "iyou-device-unpair"])));
        assert!(tags.contains(&json!(["d", device.did_key])));

        let created_at = event["created_at"].as_u64().unwrap();
        let message = device_unpair_sig_message(&device.did_key, created_at);
        assert_eq!(
            message,
            format!("iyou-device-unpair:{}:{}", device.did_key, created_at)
        );

        let sig_tag = tags
            .iter()
            .find(|tag| tag[0].as_str() == Some("device_sig"))
            .expect("device_sig tag must be present");
        let sig_hex = sig_tag[1].as_str().unwrap();
        assert_eq!(sig_hex.len(), 128);

        let digest: [u8; 32] = Sha256::digest(message.as_bytes()).into();
        let sig_bytes = hex::decode(sig_hex).unwrap();
        let signature = Signature::from_slice(&sig_bytes).unwrap();
        let pub_bytes: [u8; 32] = hex::decode(&device.public_key_hex)
            .unwrap()
            .try_into()
            .unwrap();
        let verifying_key = VerifyingKey::from_bytes(&pub_bytes).unwrap();
        assert!(verifying_key.verify(&digest, &signature).is_ok());

        // The signature is bound to the exact message; any tampering fails verification.
        let tampered = format!("iyou-device-unpair:{}:{}", device.did_key, created_at + 1);
        assert!(verifying_key
            .verify(tampered.as_bytes(), &signature)
            .is_err());

        // A DID that does not belong to the derived device keypair fails closed.
        assert_eq!(
            build_device_unpair_event(seed, "did:key:z6MkWrongDevice".to_string()),
            Err(DidFfiError::VerificationFailed)
        );
    }

    #[test]
    fn test_shamir_2_of_3_split_and_reconstruct_all_pairs() {
        let seed = generate_root_seed();
        let guardians = vec![
            "did:key:z6MkGuardianAlpha".to_string(),
            "did:key:z6MkGuardianBeta".to_string(),
            "did:key:z6MkGuardianGamma".to_string(),
        ];
        let bundles = split_root_seed_shards(seed.clone(), guardians.clone()).unwrap();
        assert_eq!(bundles.len(), 3);
        assert!(bundles.iter().all(|bundle| bundle.starts_with("ey")));

        for pair in [[0usize, 1], [0, 2], [1, 2]] {
            let shards = vec![bundles[pair[0]].clone(), bundles[pair[1]].clone()];
            let recovered = reconstruct_root_seed_from_shards(shards).unwrap();
            assert_eq!(recovered, seed, "pair {:?} must reconstruct the seed", pair);
        }

        // All three shards also reconstruct correctly.
        assert_eq!(reconstruct_root_seed_from_shards(bundles.clone()).unwrap(), seed);

        // QR-scanned `iyourecover://shard?bundle=...` URIs are accepted directly.
        let uri_shards: Vec<String> = bundles
            .iter()
            .take(2)
            .map(|bundle| format!("iyourecover://shard?bundle={}", bundle))
            .collect();
        assert_eq!(reconstruct_root_seed_from_shards(uri_shards).unwrap(), seed);
    }

    #[test]
    fn test_shamir_rejects_insufficient_duplicate_and_tampered_shards() {
        let seed = generate_root_seed();
        let guardians = vec![
            "did:key:z6MkGuardianAlpha".to_string(),
            "did:key:z6MkGuardianBeta".to_string(),
            "did:key:z6MkGuardianGamma".to_string(),
        ];
        let bundles = split_root_seed_shards(seed, guardians.clone()).unwrap();

        assert_eq!(
            reconstruct_root_seed_from_shards(vec![bundles[0].clone()]),
            Err(DidFfiError::InvalidPayload)
        );
        assert_eq!(
            reconstruct_root_seed_from_shards(vec![bundles[0].clone(), bundles[0].clone()]),
            Err(DidFfiError::InvalidPayload)
        );

        let mut tampered = bundles[1].clone();
        let mid = tampered.len() / 2;
        let replacement = if tampered.as_bytes()[mid] == b'A' { 'B' } else { 'A' };
        tampered.replace_range(mid..mid + 1, &replacement.to_string());
        assert!(reconstruct_root_seed_from_shards(vec![bundles[0].clone(), tampered]).is_err());

        assert_eq!(
            split_root_seed_shards(seed_for_invalid_test(), guardians.clone()),
            Err(DidFfiError::InvalidSeedLength)
        );
        assert_eq!(
            split_root_seed_shards(generate_root_seed(), vec!["did:key:one".to_string()]),
            Err(DidFfiError::InvalidPayload)
        );
    }

    #[test]
    fn test_derive_persona_returns_genuine_secp256k1_nostr_pubkey_hex() {
        let seed = vec![0x42u8; 32];
        let mut seed_arr = [0u8; 32];
        seed_arr.copy_from_slice(&seed);

        for idx in [0u32, 1, 2, 5] {
            let persona = derive_persona(seed.clone(), idx).expect("derive_persona must succeed");
            let (expected_nostr, expected_scalar) =
                did_rust::crypto::derive_nostr_keypair(&seed_arr, idx)
                    .expect("derive_nostr_keypair must succeed");
            let _expected_scalar = Zeroizing::new(expected_scalar);

            assert_eq!(persona.nostr_pubkey_hex, expected_nostr);
            assert_eq!(persona.nostr_pubkey_hex.len(), 64);
            assert!(
                persona
                    .nostr_pubkey_hex
                    .bytes()
                    .all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f')),
                "nostr_pubkey_hex must be 64-char lowercase hex"
            );
            assert_ne!(
                persona.nostr_pubkey_hex, persona.public_key_hex,
                "Secp256k1 nostr_pubkey_hex must never equal Ed25519 public_key_hex"
            );
        }
    }

    #[test]
    fn test_gf256_arithmetic_inverses() {
        for a in 1u8..=255 {
            assert_eq!(gf_mul(a, gf_inv(a).unwrap()), 1u8);
        }
        assert_eq!(gf_inv(0), None);
    }

    #[test]
    fn test_sign_nostr_event_nip01_id_schnorr_validity_and_l0_rejection() {
        use k256::schnorr::{Signature as SchnorrSignature, VerifyingKey as SecpVerifyingKey};

        let seed_arr = [0x5Au8; 32];
        let unsigned = serde_json::json!({
            "kind": 1112,
            "created_at": 1765400500u64,
            "tags": [["e", "proposal-42"], ["t", "iyou-governance"]],
            "content": "aye"
        })
        .to_string();

        // Level 0 (derivation_index == 0) must fail closed with RootAnchorRestricted.
        let l0_err = sign_nostr_event(seed_arr.to_vec(), 0, unsigned.clone());
        assert!(matches!(l0_err, Err(DidFfiError::RootAnchorRestricted)));

        // Sign with Level 1 (derivation_index == 1)
        let signed_json = sign_nostr_event(seed_arr.to_vec(), 1, unsigned)
            .expect("sign_nostr_event must succeed for L1");
        let ev: Value = serde_json::from_str(&signed_json).expect("valid signed event JSON");

        let (expected_pubkey, _) =
            did_rust::crypto::derive_nostr_keypair(&seed_arr, 1).expect("derive nostr keypair");
        let pubkey = ev["pubkey"].as_str().expect("pubkey");
        let id = ev["id"].as_str().expect("id");
        let sig_hex = ev["sig"].as_str().expect("sig");
        let created_at = ev["created_at"].as_u64().expect("created_at");
        let kind = ev["kind"].as_u64().expect("kind");
        let tags = &ev["tags"];
        let content = ev["content"].as_str().expect("content");

        assert_eq!(pubkey, expected_pubkey);
        assert_eq!(created_at, 1765400500);
        assert_eq!(kind, 1112);
        assert_eq!(content, "aye");

        // Verify canonical NIP-01 event ID calculation: SHA-256([0, pubkey, created_at, kind, tags, content])
        let prehash = serde_json::to_string(&serde_json::json!([
            0, pubkey, created_at, kind, tags, content
        ]))
        .unwrap();
        let expected_hash: [u8; 32] = sha2::Sha256::digest(prehash.as_bytes()).into();
        assert_eq!(id, hex::encode(expected_hash));

        // Verify BIP-340 Schnorr signature validity against derived secp256k1 pubkey
        let vk_bytes = hex::decode(pubkey).expect("hex pubkey");
        let vk = SecpVerifyingKey::from_bytes(&vk_bytes).expect("valid secp256k1 verifying key");
        let sig_bytes = hex::decode(sig_hex).expect("hex sig");
        let sig = SchnorrSignature::try_from(sig_bytes.as_slice()).expect("valid 64-byte Schnorr sig");
        vk.verify_raw(&expected_hash, &sig)
            .expect("BIP-340 Schnorr signature must verify against NIP-01 event id");
    }

    fn seed_for_invalid_test() -> Vec<u8> {
        vec![0u8; 31]
    }
}

uniffi::include_scaffolding!("did_rust_uniffi");
