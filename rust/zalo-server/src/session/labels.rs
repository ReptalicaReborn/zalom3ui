//! Zalo chat labels ("phân loại"): conversions between Zalo's `LabelData` and the app's JSON, and
//! the session methods that fetch and replace them (`getLabels` / `updateLabels` in zca-js).
//!
//! Zalo stores labels as one list with a version number; an update replaces the whole list and is
//! rejected when its version is stale. Conversations inside a label are strings like `u123` or
//! `g456` (the same prefixes as pinned chats).

use std::sync::Mutex;

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

use super::*;

/// What the last fetch or update returned: Zalo's raw label objects plus the list version.
#[derive(Debug, Clone, Default)]
pub struct LabelsSnapshot {
    pub version: i64,
    pub last_update_time: i64,
    pub raw: Vec<Value>,
}

pub type LabelsCache = Mutex<Option<LabelsSnapshot>>;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ThreadRef {
    pub kind: ThreadKind,
    pub id: String,
}

/// A label as the app sees it. `id` 0 (or missing) means "new".
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub struct AppLabel {
    pub id: i64,
    pub text: String,
    pub color: String,
    pub emoji: String,
    pub text_key: String,
    pub offset: Option<i64>,
    pub create_time: Option<i64>,
    pub threads: Vec<ThreadRef>,
}

/// `u123` / `g456` to a thread ref. A bare id is a user chat.
pub fn parse_conversation(raw: &str) -> Option<ThreadRef> {
    let (kind, id) = match raw.as_bytes().first()? {
        b'g' => (ThreadKind::Group, &raw[1..]),
        b'u' => (ThreadKind::User, &raw[1..]),
        _ => (ThreadKind::User, raw),
    };
    (!id.is_empty()).then(|| ThreadRef {
        kind,
        id: id.to_string(),
    })
}

pub fn format_conversation(t: &ThreadRef) -> String {
    let prefix = match t.kind {
        ThreadKind::User => "u",
        ThreadKind::Group => "g",
    };
    format!("{prefix}{}", t.id)
}

fn value_i64(v: Option<&Value>) -> Option<i64> {
    v.and_then(|v| v.as_i64().or_else(|| v.as_str().and_then(|s| s.parse().ok())))
}

/// Zalo's label object to the app's.
pub fn to_app_label(raw: &Value) -> AppLabel {
    let str_of = |k: &str| {
        raw.get(k)
            .and_then(|v| v.as_str())
            .unwrap_or_default()
            .to_string()
    };
    let threads = raw
        .get("conversations")
        .and_then(|v| v.as_array())
        .map(|a| {
            a.iter()
                .filter_map(|c| c.as_str())
                .filter_map(parse_conversation)
                .collect()
        })
        .unwrap_or_default();
    AppLabel {
        id: value_i64(raw.get("id")).unwrap_or(0),
        text: str_of("text"),
        color: str_of("color"),
        emoji: str_of("emoji"),
        text_key: str_of("textKey"),
        offset: value_i64(raw.get("offset")),
        create_time: value_i64(raw.get("createTime")),
        threads,
    }
}

/// The app's label list to what `updateLabels` expects. Existing labels keep their other Zalo
/// fields and the original spelling of their conversation ids; new ones get the next free id.
pub fn to_wire_labels(labels: &[AppLabel], existing: &[Value], now: i64) -> Vec<Value> {
    let mut next_id = existing
        .iter()
        .filter_map(|l| value_i64(l.get("id")))
        .max()
        .unwrap_or(0)
        + 1;
    labels
        .iter()
        .enumerate()
        .map(|(index, l)| {
            let old = existing
                .iter()
                .find(|e| l.id != 0 && value_i64(e.get("id")) == Some(l.id));
            let id = if l.id != 0 {
                l.id
            } else {
                next_id += 1;
                next_id - 1
            };
            let old_convs: Vec<&str> = old
                .and_then(|o| o.get("conversations"))
                .and_then(|v| v.as_array())
                .map(|a| a.iter().filter_map(|c| c.as_str()).collect())
                .unwrap_or_default();
            let conversations: Vec<String> = l
                .threads
                .iter()
                .map(|t| {
                    old_convs
                        .iter()
                        .find(|c| parse_conversation(c).as_ref() == Some(t))
                        .map(|c| c.to_string())
                        .unwrap_or_else(|| format_conversation(t))
                })
                .collect();
            let mut out = old.cloned().unwrap_or_else(|| json!({}));
            let obj = out.as_object_mut().expect("label object");
            obj.insert("id".into(), json!(id));
            obj.insert("text".into(), json!(l.text));
            obj.insert("color".into(), json!(l.color));
            obj.insert("emoji".into(), json!(l.emoji));
            obj.insert("conversations".into(), json!(conversations));
            obj.entry("textKey").or_insert(json!(l.text_key));
            obj.entry("offset")
                .or_insert(json!(l.offset.unwrap_or(index as i64)));
            obj.entry("createTime")
                .or_insert(json!(l.create_time.unwrap_or(now)));
            out
        })
        .collect()
}

/// Reads a `PUT /api/labels` body.
pub fn parse_put_body(body: &[u8]) -> Result<(Vec<AppLabel>, Option<i64>), HttpError> {
    let val: Value = serde_json::from_slice(body)
        .map_err(|_| HttpError::bad_request("Body must be valid JSON"))?;
    let labels = serde_json::from_value(val.get("labels").cloned().unwrap_or(Value::Null))
        .map_err(|e| HttpError::bad_request(format!("labels must be a list of labels: {e}")))?;
    Ok((labels, val.get("version").and_then(|v| v.as_i64())))
}

fn snapshot_from_reply(reply: &Value) -> LabelsSnapshot {
    LabelsSnapshot {
        version: value_i64(reply.get("version")).unwrap_or(0),
        last_update_time: value_i64(reply.get("lastUpdateTime")).unwrap_or(0),
        raw: reply
            .get("labelData")
            .and_then(|v| v.as_array())
            .cloned()
            .unwrap_or_default(),
    }
}

fn snapshot_json(s: &LabelsSnapshot) -> Value {
    let labels: Vec<AppLabel> = s.raw.iter().map(to_app_label).collect();
    json!({
        "version": s.version,
        "lastUpdateTime": s.last_update_time,
        "labels": labels,
    })
}

impl ZaloSession {
    fn store_labels(&self, s: LabelsSnapshot) {
        *self.labels.lock().unwrap_or_else(|e| e.into_inner()) = Some(s);
    }

    /// Fetches the labels from Zalo (and caches them).
    pub async fn get_labels(&self) -> Result<Value, HttpError> {
        let client = self.api()?;
        let reply = client.get_labels().await.map_err(proto_to_http_error)?;
        let snap = snapshot_from_reply(&reply);
        let out = snapshot_json(&snap);
        self.store_labels(snap);
        Ok(out)
    }

    /// Replaces the label list. `version` is the one the client based its edit on; a version
    /// Zalo rejects makes us refetch the current one and retry once with the same list.
    pub async fn put_labels(
        &self,
        labels: Vec<AppLabel>,
        version: Option<i64>,
    ) -> Result<Value, HttpError> {
        let client = self.api()?;
        let cached = self
            .labels
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        let (mut base, mut version) = match cached {
            Some(c) => (c.raw, version.unwrap_or(c.version)),
            None => {
                let reply = client.get_labels().await.map_err(proto_to_http_error)?;
                let snap = snapshot_from_reply(&reply);
                (snap.raw, version.unwrap_or(snap.version))
            }
        };
        let mut retried = false;
        let reply = loop {
            let wire = to_wire_labels(&labels, &base, now_ms());
            match client.update_labels(&wire, version).await {
                Ok(r) => break r,
                Err(ProtoError::Api { .. }) if !retried => {
                    retried = true;
                    let fresh = client.get_labels().await.map_err(proto_to_http_error)?;
                    let snap = snapshot_from_reply(&fresh);
                    version = snap.version;
                    base = snap.raw;
                }
                Err(e) => return Err(proto_to_http_error(e)),
            }
        };
        let snap = snapshot_from_reply(&reply);
        let out = snapshot_json(&snap);
        self.store_labels(snap);
        self.broadcast_event(json!({ "type": "labels" }));
        Ok(out)
    }
}

#[cfg(test)]
mod tests {
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;

    use super::super::test_support::rig;
    use super::*;

    #[test]
    fn conversation_ids_map_both_ways() {
        let g = parse_conversation("g42").unwrap();
        assert_eq!((g.kind, g.id.as_str()), (ThreadKind::Group, "42"));
        assert_eq!(parse_conversation("u7").unwrap().kind, ThreadKind::User);
        assert_eq!(parse_conversation("7").unwrap().id, "7");
        assert!(parse_conversation("g").is_none());
        assert_eq!(format_conversation(&g), "g42");
    }

    #[test]
    fn wire_labels_keep_unknown_fields_and_assign_ids() {
        let existing = vec![json!({
            "id": 3, "text": "Old", "textKey": "k", "conversations": ["5", "g9"],
            "color": "#fff", "offset": 1, "emoji": "", "createTime": 10, "extra": true
        })];
        let labels = vec![
            AppLabel {
                id: 3,
                text: "New".into(),
                color: "#000".into(),
                threads: vec![
                    ThreadRef { kind: ThreadKind::User, id: "5".into() },
                    ThreadRef { kind: ThreadKind::User, id: "6".into() },
                ],
                ..Default::default()
            },
            AppLabel { text: "Fresh".into(), ..Default::default() },
        ];
        let wire = to_wire_labels(&labels, &existing, 99);
        assert_eq!(wire[0]["text"], "New");
        assert_eq!(wire[0]["extra"], true);
        assert_eq!(wire[0]["textKey"], "k");
        assert_eq!(wire[0]["conversations"], json!(["5", "u6"]));
        assert_eq!(wire[1]["id"], 4);
        assert_eq!(wire[1]["createTime"], 99);
    }

    fn reply(version: i64, labels: Value) -> Value {
        json!({ "labelData": labels, "version": version, "lastUpdateTime": 5 })
    }

    #[tokio::test]
    async fn fetch_maps_conversations_to_threads() {
        let r = rig();
        r.api.respond(
            "get_labels",
            reply(
                7,
                json!([{ "id": 1, "text": "Work", "color": "#f00", "emoji": "x",
                    "conversations": ["u1", "g2"], "textKey": "", "offset": 0, "createTime": 1 }]),
            ),
        );
        let out = r.session.get_labels().await.unwrap();
        assert_eq!(out["version"], 7);
        assert_eq!(out["labels"][0]["threads"][1], json!({ "kind": "group", "id": "2" }));
    }

    #[tokio::test]
    async fn update_sends_version_and_label_json() {
        let r = rig();
        r.api.respond("get_labels", reply(7, json!([])));
        r.api.on("update_labels", |args| Ok(reply(8, args[0].clone())));
        r.session.get_labels().await.unwrap();
        let out = r
            .session
            .put_labels(vec![AppLabel { text: "A".into(), ..Default::default() }], None)
            .await
            .unwrap();
        let calls = r.api.calls_to("update_labels");
        assert_eq!(calls.len(), 1);
        assert_eq!(calls[0][1], 7);
        assert_eq!(calls[0][0][0]["text"], "A");
        assert_eq!(out["version"], 8);
        assert_eq!(out["labels"][0]["text"], "A");
    }

    #[tokio::test]
    async fn stale_version_refetches_and_retries_once() {
        let r = rig();
        r.api.respond("get_labels", reply(9, json!([])));
        let n = Arc::new(AtomicUsize::new(0));
        let n2 = n.clone();
        r.api.on("update_labels", move |args| {
            if n2.fetch_add(1, Ordering::SeqCst) == 0 {
                Err(ProtoError::Api { code: 1, message: "version".into() })
            } else {
                Ok(reply(10, args[0].clone()))
            }
        });
        let out = r
            .session
            .put_labels(vec![AppLabel { text: "A".into(), ..Default::default() }], Some(3))
            .await
            .unwrap();
        let calls = r.api.calls_to("update_labels");
        assert_eq!(calls.len(), 2);
        assert_eq!(calls[0][1], 3);
        assert_eq!(calls[1][1], 9);
        assert_eq!(out["version"], 10);
    }

    #[tokio::test]
    async fn second_conflict_is_an_error() {
        let r = rig();
        r.api.respond("get_labels", reply(9, json!([])));
        r.api.fail("update_labels", || ProtoError::Api {
            code: 1,
            message: "version".into(),
        });
        assert!(r.session.put_labels(vec![], Some(3)).await.is_err());
        assert_eq!(r.api.calls_to("update_labels").len(), 2);
    }
}
