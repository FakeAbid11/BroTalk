use base64::{engine::general_purpose::STANDARD, Engine};
use sha2::{Digest, Sha256};
use std::{fs, path::PathBuf};
use tauri::{ipc::{InvokeBody, Request}, Manager};

const PIN: &str = include_str!("../../../../ci/windows-update.json");
const LIMIT: usize = 128 * 1024 * 1024;
const INVALID: &str = "The BroTalk update could not be verified.";

fn version_number(version: &str) -> Option<[u32; 3]> {
    let mut fields = version.split('.');
    let mut parts = [0; 3];
    for part in &mut parts {
        let field = fields.next()?;
        if field.len() > 6 || !field.bytes().all(|n| n.is_ascii_digit())
            || (field.len() > 1 && field.starts_with('0')) {
            return None;
        }
        *part = field.parse().ok()?;
    }
    fields.next().is_none().then_some(parts)
}

fn update_dir(app: &tauri::AppHandle, version: &str) -> Result<PathBuf, String> {
    let next = version_number(version).ok_or(INVALID)?;
    if next <= version_number(env!("CARGO_PKG_VERSION")).ok_or(INVALID)? {
        return Err(INVALID.into());
    }
    let dir = app.path().app_cache_dir().map_err(|_| INVALID)?.join("updates");
    fs::create_dir_all(&dir).map_err(|_| "Unable to save the update.")?;
    Ok(dir)
}

#[cfg(windows)]
fn verify_signature(point: &[u8], digest: &[u8], signature: &[u8]) -> bool {
    use windows::Win32::Security::Cryptography::*;
    if point.len() != 64 || signature.len() != 64 { return false; }
    // BCRYPT_ECCKEY_BLOB header followed by the big-endian X and Y coordinates.
    let mut blob = BCRYPT_ECDSA_PUBLIC_P256_MAGIC.to_le_bytes().to_vec();
    blob.extend_from_slice(&32u32.to_le_bytes());
    blob.extend_from_slice(point);
    unsafe {
        let mut provider = BCRYPT_ALG_HANDLE::default();
        if BCryptOpenAlgorithmProvider(&mut provider, BCRYPT_ECDSA_P256_ALGORITHM,
            windows::core::PCWSTR::null(), BCRYPT_OPEN_ALGORITHM_PROVIDER_FLAGS(0)).is_err() {
            return false;
        }
        let mut key = BCRYPT_KEY_HANDLE::default();
        let imported = BCryptImportKeyPair(provider, None, BCRYPT_ECCPUBLIC_BLOB,
            &mut key, &blob, 0).is_ok();
        let verified = imported &&
            BCryptVerifySignature(key, None, digest, signature, BCRYPT_FLAGS(0)).is_ok();
        if imported { let _ = BCryptDestroyKey(key); }
        let _ = BCryptCloseAlgorithmProvider(provider, 0);
        verified
    }
}

#[cfg(not(windows))]
fn verify_signature(_: &[u8], _: &[u8], _: &[u8]) -> bool { false }

fn verify(version: &str, bytes: &[u8], signature: &str) -> Result<(), String> {
    if bytes.is_empty() || bytes.len() > LIMIT || signature.len() != 88 { return Err(INVALID.into()); }
    let pin: serde_json::Value = serde_json::from_str(PIN).map_err(|_| INVALID)?;
    let point = STANDARD.decode(pin["publicKey"].as_str().ok_or(INVALID)?).map_err(|_| INVALID)?;
    let signature = STANDARD.decode(signature).map_err(|_| INVALID)?;
    let hash: String = Sha256::digest(bytes).iter().map(|v| format!("{v:02x}")).collect();
    let digest = Sha256::digest(format!("BroTalk/windows/{version}/{hash}").as_bytes());
    verify_signature(&point, &digest, &signature).then_some(()).ok_or_else(|| INVALID.into())
}

#[tauri::command]
pub fn stage_update(app: tauri::AppHandle, request: Request<'_>) -> Result<(), String> {
    let version = request.headers().get("x-version").and_then(|h| h.to_str().ok()).ok_or(INVALID)?;
    let signature = request.headers().get("x-signature").and_then(|h| h.to_str().ok()).ok_or(INVALID)?;
    let InvokeBody::Raw(bytes) = request.body() else { return Err(INVALID.into()); };
    let dir = update_dir(&app, version)?;
    verify(version, bytes, signature)?;
    // Neither a path nor command-line arguments ever come from the webview.
    fs::write(dir.join("BroTalk-setup.exe"), bytes).map_err(|_| "Unable to save the installer.")?;
    fs::write(dir.join("BroTalk-setup.sig"), signature).map_err(|_| "Unable to save the signature.")?;
    Ok(())
}

#[tauri::command]
pub fn install_update(app: tauri::AppHandle, version: String) -> Result<(), String> {
    use std::io::Read;
    let dir = update_dir(&app, &version)?;
    let installer = dir.join("BroTalk-setup.exe");
    let mut options = fs::OpenOptions::new();
    options.read(true);
    #[cfg(windows)]
    {
        use std::os::windows::fs::OpenOptionsExt;
        // Keep the installer locked against modification and replacement through spawn.
        options.share_mode(1);
    }
    let file = options.open(&installer).map_err(|_| INVALID)?;
    let mut bytes = Vec::new();
    (&file).take(LIMIT as u64 + 1).read_to_end(&mut bytes).map_err(|_| INVALID)?;
    let signature = fs::read_to_string(dir.join("BroTalk-setup.sig")).map_err(|_| INVALID)?;
    verify(&version, &bytes, &signature)?;
    std::process::Command::new(&installer).spawn().map_err(|_| "Could not open the installer.")?;
    drop(file);
    app.exit(0);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn stable_versions_only() {
        assert!(version_number("1.10.0") > version_number("1.9.9"));
        for value in ["", "0.1", "0.1.02", "1.2.3-beta", "1.2.3.4", "../setup"] {
            assert_eq!(version_number(value), None);
        }
    }
    #[cfg(windows)]
    #[test]
    fn signature_binds_version_and_file() {
        let pin: serde_json::Value = serde_json::from_str(PIN).unwrap();
        let sig = pin["testSignature"].as_str().unwrap();
        let bytes = b"BroTalk update test";
        assert!(verify("1.2.3", bytes, sig).is_ok());
        assert!(verify("1.2.4", bytes, sig).is_err());
        assert!(verify("1.2.3", b"corrupted", sig).is_err());
    }
}
