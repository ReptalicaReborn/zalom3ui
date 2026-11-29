//! Privacy preferences the core needs to know about even when no screen is open (the background
//! service starts the core headless), so they live in `<data dir>/prefs.json` instead of the app.
//!
//! `GET`/`PUT /api/prefs` read and change them. A fresh install behaves like before: recalled
//! messages are wiped, "seen" is sent (unless the server was configured otherwise), typing is sent.

use std::path::{Path, PathBuf};
use std::sync::RwLock;

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::errors::HttpError;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PrefsData {
    /// Keep what someone recalled so it can still be shown (greyed out).
    pub keep_recalled: bool,
    /// Tell Zalo a chat was read ("seen"). Off means reading stays private.
    pub read_receipts: bool,
    /// Tell Zalo we are typing.
    pub send_typing: bool,
}

pub struct Prefs {
    path: PathBuf,
    data: RwLock<PrefsData>,
}

impl Prefs {
    /// Loads `prefs.json`; a missing or unreadable file, or a missing key, takes its default.
    /// `read_receipts_default` is the server's configured value (`READ_RECEIPTS`).
    pub fn load(data_dir: &Path, read_receipts_default: bool) -> Self {
        let path = data_dir.join("prefs.json");
        let mut data = PrefsData {
            keep_recalled: false,
            read_receipts: read_receipts_default,
            send_typing: true,
        };
        if let Some(v) = std::fs::read(&path)
            .ok()
            .and_then(|b| serde_json::from_slice::<Value>(&b).ok())
        {
            apply(&mut data, &v);
        }
        Self {
            path,
            data: RwLock::new(data),
        }
    }

    pub fn get(&self) -> PrefsData {
        self.data.read().map(|d| *d).unwrap_or(PrefsData {
            keep_recalled: false,
            read_receipts: true,
            send_typing: true,
        })
    }

    /// Applies the keys present in `patch` (others stay), saves the file and returns the result.
    pub fn update(&self, patch: &Value) -> Result<PrefsData, HttpError> {
        let obj = patch
            .as_object()
            .ok_or_else(|| HttpError::bad_request("Expected a JSON object"))?;
        for key in ["keepRecalled", "readReceipts", "sendTyping"] {
            if obj.get(key).is_some_and(|v| !v.is_boolean()) {
                return Err(HttpError::bad_request(format!("{key} must be true or false")));
            }
        }
        let mut guard = self
            .data
            .write()
            .map_err(|_| HttpError::new(500, "Preferences are unavailable"))?;
        let mut next = *guard;
        apply(&mut next, patch);
        // Write to a temp file first so a crash never leaves half a file behind.
        let tmp = self.path.with_extension("json.tmp");
        let bytes = serde_json::to_vec_pretty(&next).unwrap_or_default();
        if let Some(dir) = self.path.parent() {
            let _ = std::fs::create_dir_all(dir);
        }
        std::fs::write(&tmp, bytes)
            .and_then(|_| std::fs::rename(&tmp, &self.path))
            .map_err(|e| HttpError::new(500, format!("Couldn't save preferences: {e}")))?;
        *guard = next;
        Ok(next)
    }
}

fn apply(data: &mut PrefsData, v: &Value) {
    if let Some(b) = v.get("keepRecalled").and_then(Value::as_bool) {
        data.keep_recalled = b;
    }
    if let Some(b) = v.get("readReceipts").and_then(Value::as_bool) {
        data.read_receipts = b;
    }
    if let Some(b) = v.get("sendTyping").and_then(Value::as_bool) {
        data.send_typing = b;
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn tmp() -> PathBuf {
        std::env::temp_dir().join(format!("zalo-prefs-test-{:016x}", rand::random::<u64>()))
    }

    #[test]
    fn defaults_then_partial_updates_survive_a_reload() {
        let dir = tmp();
        let p = Prefs::load(&dir, true);
        assert_eq!(
            p.get(),
            PrefsData { keep_recalled: false, read_receipts: true, send_typing: true }
        );
        p.update(&json!({ "keepRecalled": true })).unwrap();
        p.update(&json!({ "readReceipts": false })).unwrap();
        let again = Prefs::load(&dir, true).get();
        assert!(again.keep_recalled && !again.read_receipts && again.send_typing);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn configured_default_applies_without_a_file_and_bad_input_is_refused() {
        let dir = tmp();
        let p = Prefs::load(&dir, false);
        assert!(!p.get().read_receipts);
        assert!(p.update(&json!({ "sendTyping": "no" })).is_err());
        assert!(p.update(&json!([1])).is_err());
        assert!(p.get().send_typing);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
