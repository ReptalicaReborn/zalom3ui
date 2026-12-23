//! Thread-safe `ZaloSession` managing credentials, QR/cookie login, offline-resilient resume,
//! WebSocket listener ingestion, contact/group/poll/sticker/messaging operations, and live event
//! broadcasting (matching `src/session.ts`).

use std::collections::{HashMap, HashSet, VecDeque};
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Arc, RwLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde_json::{json, Map, Value};
use tokio::sync::{broadcast, mpsc, oneshot, watch, Notify};
use tokio::task::JoinHandle;
use tracing::{debug, info, warn};

use zalo_proto::{
    build_poll_view, poll_id_of_group_event, AddPollOptionsInput, CloseReason, CreateGroupOptions,
    CreatePollInput, Credentials, DeleteMessageTarget, ForwardMessagePayload, ForwardReference,
    LastMessageInfo, LoginQrEvent, MentionInput, MuteAction, MuteDuration, PollViewContext,
    ProtoError, QuoteInput, RawWsMessage, ReactionTarget, SeenMessageInput, SendMessageOptions,
    StickerParam, ThreadType, UndoTarget, UploadResult, UploadSource, VideoMeta, WsEvent, ZaloClient,
};

use crate::api::{ListenerControl, ListenerStart, ProtoLogin, ZaloApi, ZaloLogin};
use crate::errors::HttpError;
use crate::log::{create_dir_private, CallTrace};
use crate::replay::{BatchStats, ReplayHub};
use crate::prefs::Prefs;
use crate::socket_log::SocketLog;
use crate::store::{
    delete_sync_record, normalize_message, raw_is_undo_without_target, recalled_message_id,
    to_public_message, ChatStore, DeleteSync,
};
use crate::types::{
    reaction_code, reaction_code_for_emoji, MAX_CUSTOM_REACTION_CHARS, sanitize_remote_url, thread_key, AttachmentKind, BoardItem, ChatMessage,
    FoundUser, FriendRequest, GroupLinkInfo, GroupMember, MentionInfo, MessageSearchHit, Person,
    PollOptionView, PollView, PollVoter, SessionState, SessionStatus, StickerInfo, StoredMessage,
    ThreadInfo, ThreadKind, ThreadSummary, STICKER_IMAGE_URL,
};

/// Pre-serialized JSON event payload broadcast to all connected `/ws` clients.
pub type ServerBroadcastEvent = Arc<str>;

const GROUP_INFO_BATCH: usize = 50;
const MEMBER_INFO_BATCH: usize = 100;
const MEMBERS_CACHE_MS: i64 = 10 * 60_000;
const MAX_MEMBERS_CACHE: usize = 200;
const LAST_ONLINE_CACHE_TTL: Duration = Duration::from_secs(60);
const MAX_LAST_ONLINE_CACHE: usize = 256;
const GROUP_BOARD_CACHE_TTL: Duration = Duration::from_secs(60);
const MAX_GROUP_BOARD_CACHE: usize = 128;
const MAX_POLL_GROUPS_CACHE: usize = 500;
const MAX_LOOKED_UP_USERS: usize = 2_000;
/// Opening a group with fewer cached messages than this fetches its history from Zalo (once a session).
const GROUP_HISTORY_MIN_CACHED: usize = 20;
const MAX_GROUP_HISTORY_FETCHED: usize = 2_000;
/// The most `message` events one `messages` event carries (a long replay goes out in several).
const MAX_MESSAGE_BATCH: usize = 200;
const SEEN_RECEIPT_LIMIT: usize = 50;
const RESUME_RETRY_MIN_MS: u64 = 5_000;
/// Android wakes the loop itself when the network returns ([`ZaloSession::retry_now`]), so it can wait
/// longer to save battery. Nothing does that on a computer: retry often enough to not look stuck.
const RESUME_RETRY_MAX_MS: u64 = if cfg!(target_os = "android") { 60_000 } else { 10_000 };
/// The longest one saved-session login may take. The HTTP client only limits connecting, so on a
/// stalled network a request could otherwise wait forever and block every later retry.
const LOGIN_ATTEMPT_TIMEOUT: Duration = Duration::from_secs(30);
/// The longest the login waits for our own name and picture before going on without them.
const ACCOUNT_INFO_TIMEOUT: Duration = Duration::from_secs(10);
const RECONNECT_MIN_MS: u64 = 5_000;
const RECONNECT_MAX_MS: u64 = 5 * 60_000;
const SESSION_EXPIRED: &str = "Your Zalo session has ended. Log in again with the QR code.";
const LOGGED_OUT_ELSEWHERE_MSG: &str = "You were logged out on another device. Log in again.";
/// `status.logged_out_reason`: the live session was ended by Zalo (kicked / logged out elsewhere).
pub const LOGGED_OUT_ELSEWHERE: &str = "elsewhere";
/// `status.logged_out_reason`: the saved session was rejected at sign-in.
pub const LOGGED_OUT_EXPIRED: &str = "expired";
const STICKER_SEARCH_LIMIT: usize = 30;
const MAX_STICKERS_CACHE: usize = 500;
const MAX_GROUP_NAME: usize = 100;
const MAX_ALIAS_LENGTH: usize = 100;
const MAX_NOTE_TITLE: usize = 1000;
const MAX_TEXT_LENGTH: usize = 4000;
const MAX_TTL_MS: u64 = 2_592_000_000;
const MAX_FORWARD_TARGETS: usize = 20;
const VIEWING_TTL_MS: i64 = 90_000;
const NOTIFY_MAX_AGE_MS: i64 = 10 * 60_000;
/// A 501 frame with every list empty is Zalo saying "something changed" without the message: that
/// is how an Official Account OTP showed up on a web session. Zalỏ then asks for missed messages,
/// at most this often...
pub const POKE_PULL_MIN_INTERVAL_MS: i64 = 30_000;
/// ...and not this soon after connecting, so the reply can't be mistaken for the connect's replay.
pub const POKE_PULL_AFTER_CONNECT_MS: i64 = 30_000;
/// How long the next 1:1 replay reply counts as the answer to that request.
const POKE_REPLY_WAIT_MS: i64 = 15_000;
/// How long replayed messages in that answer may notify (they arrive as history otherwise).
const POKE_NOTIFY_TTL_MS: i64 = 60_000;
/// What the socket log says about a frame that made Zalỏ ask.
pub const POKE_PULL_NOTE: &str = "empty frame: asked Zalo for missed messages";
/// While a notify window is open, replayed messages notify when they are newer than the window's
/// trigger time minus this margin.
pub const NOTIFY_WINDOW_MARGIN_MS: i64 = 2 * 60_000;
/// A notify window closes by itself after at most this long without being extended, so a client
/// that forgets to close it cannot leave replayed history notifying forever.
pub const NOTIFY_WINDOW_MAX_TTL_MS: i64 = 10 * 60_000;
const PHOTO_EXTENSIONS: &[&str] = &["jpg", "jpeg", "png", "webp"];
const AUDIO_EXTENSIONS: &[&str] = &["m4a", "aac", "mp3", "ogg", "opus", "wav", "amr", "3gp", "webm"];

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// Backoff before the `attempt`-th (0-based) automatic listener reconnect, without jitter:
/// 5 s, doubling each time, capped at 5 min.
pub fn reconnect_base_delay(attempt: u32) -> Duration {
    let ms = RECONNECT_MIN_MS
        .saturating_mul(1u64 << attempt.min(16))
        .min(RECONNECT_MAX_MS);
    Duration::from_millis(ms)
}

/// [`reconnect_base_delay`] shortened by up to 10 % at random, so clients don't retry in lockstep
/// (and the cap is never exceeded).
fn reconnect_delay(attempt: u32) -> Duration {
    let base = reconnect_base_delay(attempt);
    base.mul_f64(1.0 - rand::random::<f64>() * 0.1)
}

/// A decoded 501 frame whose message lists are there but all empty: Zalo signalling that something
/// changed without sending it (seen when an Official Account OTP arrived on the phone).
pub fn is_empty_message_frame(r: &zalo_proto::framelog::FrameReport) -> bool {
    r.version == 1
        && r.cmd == 501
        && r.error.is_none()
        && r.arrays.iter().any(|a| a.name == "msgs" || a.name == "pageMsgs")
        && r.arrays.iter().all(|a| a.len == 0)
}

fn to_thread_type(kind: ThreadKind) -> ThreadType {
    match kind {
        ThreadKind::User => ThreadType::User,
        ThreadKind::Group => ThreadType::Group,
    }
}

fn from_thread_type(tt: ThreadType) -> ThreadKind {
    match tt {
        ThreadType::User => ThreadKind::User,
        ThreadType::Group => ThreadKind::Group,
    }
}

/// Uploaded photo or file payload accepted by `send_attachment`.
#[derive(Debug, Clone)]
pub struct UploadFile {
    pub data: Vec<u8>,
    pub filename: String,
    pub width: Option<u32>,
    pub height: Option<u32>,
    /// Video metadata for an `.mp4` (sent as a video message when complete).
    pub video: Option<VideoMeta>,
}

/// Supported mute durations matching `PUT /api/threads/:kind/:id/mute`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MuteOption {
    OneHour,
    FourHours,
    Until8Am,
    Forever,
}

impl MuteOption {
    pub fn parse(s: &str) -> Option<Self> {
        match s {
            "1h" => Some(Self::OneHour),
            "4h" => Some(Self::FourHours),
            "8am" => Some(Self::Until8Am),
            "forever" => Some(Self::Forever),
            _ => None,
        }
    }

    fn to_proto(self) -> MuteDuration {
        match self {
            Self::OneHour => MuteDuration::OneHour,
            Self::FourHours => MuteDuration::FourHours,
            Self::Until8Am => MuteDuration::Until8Am,
            Self::Forever => MuteDuration::Forever,
        }
    }
}

/// Computes when a mute set now with `option` expires in epoch milliseconds (`-1` = forever).
pub fn mute_until(option: MuteOption) -> i64 {
    match option {
        MuteOption::OneHour => now_ms() + 3_600_000,
        MuteOption::FourHours => now_ms() + 4 * 3_600_000,
        MuteOption::Forever => -1,
        MuteOption::Until8Am => zalo_proto::time_util::next_local_8am_epoch_ms(now_ms()),
    }
}

/// What [`ZaloSession::ingest_raw_into`] did with one raw message (the replay report counts these).
enum Ingested {
    Message {
        ts: i64,
        id: String,
        already_stored: bool,
    },
    /// A recall; it carries no timestamp of the message it recalls.
    Undo { already_stored: bool },
}

struct SessionInner {
    status: SessionStatus,
    client: Option<Arc<dyn ZaloApi>>,
    listener_handle: Option<Arc<dyn ListenerControl>>,
    listener_task: Option<JoinHandle<()>>,
    reconnect_task: Option<JoinHandle<()>>,
    /// Consecutive reconnect delays that have run out without a successful `Connected`.
    reconnect_attempts: u32,
    resume_task: Option<JoinHandle<()>>,
    qr_task: Option<JoinHandle<()>>,
    qr_abort_tx: Option<oneshot::Sender<()>>,
    generation: u64,
    /// The saved-session resume loop is running (see [`ZaloSession::start`]). Published to clients
    /// as `status.resuming`, see [`SessionInner::sync_resuming`].
    resuming: bool,
    members: HashMap<String, (i64, Vec<GroupMember>)>,
    /// Owner, deputies and permission settings of the groups in `members`, from the same fetch.
    group_roles: HashMap<String, GroupRoles>,
    group_member_ids: HashMap<String, HashSet<String>>,
    last_online_cache: HashMap<String, (Instant, Option<i64>)>,
    group_board_cache: HashMap<(String, Option<u32>, Option<u32>), (Instant, Vec<BoardItem>)>,
    poll_groups: HashMap<i64, String>,
    poll_group_order: VecDeque<i64>,
    friend_list: HashMap<String, Person>,
    stickers: HashMap<i64, StickerInfo>,
    sticker_order: VecDeque<i64>,
    viewing: Option<(String, i64)>,
    looked_up_users: HashSet<String>,
    /// Groups whose server history was fetched (or is being fetched) this session, so opening a
    /// small group does not ask Zalo again each time (see [`ZaloSession::get_messages`]).
    group_history_fetched: HashSet<String>,
    /// The chat listener is paused (or will be once the login in flight completes): no listener,
    /// no reconnects, credentials and login intact.
    pause_requested: bool,
    notify_window: Option<NotifyWindow>,
    /// When the chat socket last connected (epoch ms), for [`POKE_PULL_AFTER_CONNECT_MS`].
    connected_at: i64,
    /// When Zalỏ last asked for missed messages after an empty 501 (epoch ms), and whether that
    /// answer is still due.
    poke_pull_at: i64,
    poke_pull_pending: bool,
}

impl SessionInner {
    /// Brings `status.resuming` in line with the resume loop: set only while it runs *and* the
    /// state is still `logging_in`. Every write to `status` (see `ZaloSession::patch_status`) and
    /// every change of `resuming` runs this, so a status never claims a resume that has ended
    /// (logged in, rejected, logged out, replaced by a QR login) and a QR login never claims one.
    fn sync_resuming(&mut self) {
        self.status.resuming = self.resuming && self.status.state == SessionState::LoggingIn;
    }

    fn invalidate_group_board(&mut self, group_id: &str) {
        self.group_board_cache
            .retain(|(gid, _, _), _| gid != group_id);
    }

    fn remember_poll_group(&mut self, poll_id: i64, group_id: String) {
        if self.poll_groups.contains_key(&poll_id) {
            self.poll_groups.insert(poll_id, group_id);
            return;
        }
        self.poll_groups.insert(poll_id, group_id);
        self.poll_group_order.push_back(poll_id);
        while self.poll_groups.len() > MAX_POLL_GROUPS_CACHE {
            if let Some(oldest) = self.poll_group_order.pop_front() {
                self.poll_groups.remove(&oldest);
            } else {
                break;
            }
        }
    }
}

/// Who runs a group and what members may do there, as Zalo's group info (`getmg-v2`) reports it:
/// `creatorId`, `adminIds` (the deputies) and `setting` (e.g. `blockName`, `setTopicOnly`,
/// `lockCreatePost`, `lockCreatePoll`, `lockSendMsg`; 1 = members may not). Clients use it to offer
/// only the group actions Zalo will accept from this account.
#[derive(Debug, Clone, Default, PartialEq)]
struct GroupRoles {
    creator_id: String,
    deputy_ids: Vec<String>,
    settings: Value,
}

impl GroupRoles {
    fn from_group_info(info: &Value) -> Self {
        let creator_id = info.get("creatorId").map(val_to_string).unwrap_or_default();
        let deputy_ids = info
            .get("adminIds")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .map(val_to_string)
                    .filter(|id| !id.is_empty() && *id != creator_id)
                    .collect()
            })
            .unwrap_or_default();
        Self {
            creator_id,
            deputy_ids,
            settings: info.get("setting").cloned().unwrap_or(Value::Null),
        }
    }

    /// `owner`, `deputy` or `member` for `own_id`.
    fn role_of(&self, own_id: &str) -> &'static str {
        if !own_id.is_empty() && self.creator_id == own_id {
            "owner"
        } else if self.deputy_ids.iter().any(|id| id == own_id) {
            "deputy"
        } else {
            "member"
        }
    }
}

/// While open, replayed messages may notify (see [`ZaloSession::set_notify_window`]).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct NotifyWindow {
    /// The news that opened the window (epoch ms): the earliest trigger of a coalesced burst.
    pub trigger_ts: i64,
    /// When the window closes unless extended (epoch ms).
    pub expires_at: i64,
}

impl Default for SessionInner {
    fn default() -> Self {
        Self {
            status: SessionStatus::default(),
            client: None,
            listener_handle: None,
            listener_task: None,
            reconnect_task: None,
            reconnect_attempts: 0,
            resume_task: None,
            qr_task: None,
            qr_abort_tx: None,
            generation: 0,
            resuming: false,
            members: HashMap::new(),
            group_roles: HashMap::new(),
            group_member_ids: HashMap::new(),
            last_online_cache: HashMap::new(),
            group_board_cache: HashMap::new(),
            poll_groups: HashMap::new(),
            poll_group_order: VecDeque::new(),
            friend_list: HashMap::new(),
            stickers: HashMap::new(),
            sticker_order: VecDeque::new(),
            viewing: None,
            looked_up_users: HashSet::new(),
            group_history_fetched: HashSet::new(),
            pause_requested: false,
            notify_window: None,
            connected_at: 0,
            poke_pull_at: 0,
            poke_pull_pending: false,
        }
    }
}

/// An unexpected close of the chat-socket listener (see [`ZaloSession::subscribe_listener_closed`]).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ListenerClosed {
    pub code: u16,
    /// Zalo closed it because another web session took over (`DuplicateConnection` or
    /// `KickConnection`).
    pub kicked: bool,
}

/// Manages the Zalo login lifecycle, real-time WebSocket listener, message/contact caching,
/// and all REST chat/social/group/poll operations.
pub struct ZaloSession {
    store: ChatStore,
    call_trace: CallTrace,
    data_dir: PathBuf,
    socket_log: SocketLog,
    credentials_file: PathBuf,
    prefs: Prefs,
    inner: RwLock<SessionInner>,
    events_tx: broadcast::Sender<ServerBroadcastEvent>,
    state_tx: watch::Sender<SessionState>,
    voip_tx: broadcast::Sender<Value>,
    history_sync_tx: broadcast::Sender<Value>,
    listener_closed_tx: broadcast::Sender<ListenerClosed>,
    retry_notify: Arc<Notify>,
    /// Wakes a pending listener reconnect (`notify_waiters`, so no stale permit is left behind).
    reconnect_wake: Notify,
    login: Arc<dyn ZaloLogin>,
    replay: ReplayHub,
    /// Last labels fetched from Zalo (`None` until the app asks for them).
    labels: labels::LabelsCache,
}

/// What to send to Zalo for a custom reaction: the standard reaction when the emoji is one of
/// Zalo's own (so it shows the usual way), else the text itself, any emoji or a short text (see
/// `zalo_proto::api::messaging::custom_reaction_type`).
fn custom_reaction_code(icon: &str) -> Result<String, HttpError> {
    let custom = icon.trim();
    if let Some(code) = reaction_code_for_emoji(custom) {
        return Ok(code.to_string());
    }
    if custom.is_empty() || custom.chars().any(char::is_control) {
        return Err(HttpError::bad_request("A custom reaction needs an emoji or some text"));
    }
    if custom.chars().count() > MAX_CUSTOM_REACTION_CHARS {
        return Err(HttpError::bad_request(format!(
            "A custom reaction can have at most {MAX_CUSTOM_REACTION_CHARS} characters"
        )));
    }
    Ok(custom.to_string())
}

impl ZaloSession {
    pub fn new(store: ChatStore, data_dir: PathBuf, send_read_receipts: bool) -> Self {
        Self::with_login(store, data_dir, send_read_receipts, Arc::new(ProtoLogin))
    }

    /// Like [`Self::new`], with a custom login backend (tests use the fake in `crate::testing`).
    pub fn with_login(
        store: ChatStore,
        data_dir: PathBuf,
        send_read_receipts: bool,
        login: Arc<dyn ZaloLogin>,
    ) -> Self {
        let credentials_file = data_dir.join("credentials.json");
        // `send_read_receipts` is only the default; a saved preference wins.
        let prefs = Prefs::load(&data_dir, send_read_receipts);
        let call_trace = CallTrace::new(&data_dir);
        let replay = ReplayHub::open(&data_dir, now_ms());
        let socket_log = SocketLog::open(&data_dir);
        let (events_tx, _) = broadcast::channel(512);
        let (state_tx, _) = watch::channel(SessionState::LoggedOut);
        let (voip_tx, _) = broadcast::channel(16);
        let (history_sync_tx, _) = broadcast::channel(16);
        let (listener_closed_tx, _) = broadcast::channel(16);
        Self {
            store,
            call_trace,
            data_dir,
            socket_log,
            credentials_file,
            prefs,
            inner: RwLock::new(SessionInner::default()),
            events_tx,
            state_tx,
            voip_tx,
            history_sync_tx,
            listener_closed_tx,
            retry_notify: Arc::new(Notify::new()),
            reconnect_wake: Notify::new(),
            login,
            replay,
            labels: Default::default(),
        }
    }

    /// Privacy preferences (`/api/prefs`).
    pub fn prefs(&self) -> &Prefs {
        &self.prefs
    }

    pub fn store(&self) -> &ChatStore {
        &self.store
    }

    pub fn call_trace(&self) -> &CallTrace {
        &self.call_trace
    }

    /// Replay reports, replay mode and the listener clock (`/api/debug/replay-*`).
    pub fn replay(&self) -> &ReplayHub {
        &self.replay
    }

    /// The socket diagnostic log (`/api/debug/socket-log`).
    pub fn socket_log(&self) -> &SocketLog {
        &self.socket_log
    }

    pub fn data_dir(&self) -> &Path {
        &self.data_dir
    }

    pub fn get_status(&self) -> SessionStatus {
        self.inner
            .read()
            .map(|s| s.status.clone())
            .unwrap_or_default()
    }

    /// Remembers which group a poll lives in (polls only carry their creator), so voting and
    /// loading details can name its members. Live messages and imported history both call it.
    pub fn remember_poll_group(&self, poll_id: i64, group_id: &str) {
        if let Ok(mut s) = self.inner.write() {
            s.remember_poll_group(poll_id, group_id.to_string());
            s.invalidate_group_board(group_id);
        }
    }

    pub fn own_id(&self) -> Option<String> {
        self.inner
            .read()
            .ok()
            .and_then(|s| s.status.own_id.clone())
    }

    pub fn friend_name(&self, user_id: &str) -> Option<String> {
        self.inner
            .read()
            .ok()
            .and_then(|s| s.friend_list.get(user_id).map(|p| p.name.clone()))
    }

    /// Returns the active [`ZaloApi`], or `409 Conflict` when not logged in.
    pub fn api(&self) -> Result<Arc<dyn ZaloApi>, HttpError> {
        let s = self
            .inner
            .read()
            .map_err(|_| HttpError::internal("Session lock poisoned"))?;
        match (&s.client, s.status.state) {
            (
                Some(c),
                SessionState::Ready | SessionState::Disconnected | SessionState::Paused,
            ) => Ok(Arc::clone(c)),
            _ => Err(HttpError::conflict("Not logged in")),
        }
    }

    /// Returns the active concrete [`ZaloClient`] (for the call and history-sync managers), or
    /// `409 Conflict` when not logged in or when the session runs on a non-protocol API (tests).
    pub fn client(&self) -> Result<Arc<ZaloClient>, HttpError> {
        self.api()?
            .concrete()
            .ok_or_else(|| HttpError::conflict("No protocol client"))
    }

    /// Broadcasts a JSON event payload to all connected `/ws` clients, serializing once into
    /// a shared `Arc<str>` (skipping serialization entirely when no client is subscribed).
    pub fn broadcast_event(&self, event: Value) {
        if self.events_tx.receiver_count() == 0 {
            return;
        }
        let serialized: Arc<str> = event.to_string().into();
        let _ = self.events_tx.send(serialized);
    }

    /// A progress sink for one upload batch to `thread_id`: broadcasts throttled `upload_progress`
    /// events (see [`crate::upload_progress`]).
    fn upload_progress_sink(&self, kind: ThreadKind, thread_id: &str) -> zalo_proto::UploadProgressSink {
        let tx = self.events_tx.clone();
        crate::upload_progress::progress_sink(
            kind,
            thread_id,
            Arc::new(move |event: Value| {
                if tx.receiver_count() > 0 {
                    let _ = tx.send(event.to_string().into());
                }
            }),
        )
    }

    /// Subscribes to live server broadcast events for `/ws`.
    pub fn subscribe_events(&self) -> broadcast::Receiver<ServerBroadcastEvent> {
        self.events_tx.subscribe()
    }

    /// Subscribes to session lifecycle state transitions (`Ready`, `Disconnected`, `LoggedOut`, ...).
    pub fn subscribe_state(&self) -> watch::Receiver<SessionState> {
        self.state_tx.subscribe()
    }

    /// Subscribes to raw `voip` WebSocket controls (hook for Track 1 calls).
    pub fn subscribe_voip_controls(&self) -> broadcast::Receiver<Value> {
        self.voip_tx.subscribe()
    }

    /// Subscribes to raw history-sync WebSocket controls (hook for Track 2 history sync).
    pub fn subscribe_history_sync_controls(&self) -> broadcast::Receiver<Value> {
        self.history_sync_tx.subscribe()
    }

    /// Publishes one history-sync control (`{ actType, act, data, raw }`) to subscribers of
    /// [`Self::subscribe_history_sync_controls`]. Used for controls that arrive over the control
    /// poller rather than the chat socket.
    pub fn publish_history_sync_control(&self, control: Value) {
        let _ = self.history_sync_tx.send(control);
    }

    /// Subscribes to unexpected chat-socket listener closes (manual stops are not reported).
    /// Each close is sent before the status moves to `disconnected`, so a subscriber that also
    /// follows the status events always sees the close code first.
    pub fn subscribe_listener_closed(&self) -> broadcast::Receiver<ListenerClosed> {
        self.listener_closed_tx.subscribe()
    }

    // ---- Lifecycle: start / resume / QR login / retry / reconnect / logout / shutdown ----

    /// Attempts to resume from saved `<data_dir>/credentials.json` with offline-resilient backoff
    /// (`5s -> 10s`, on Android up to `60s`). If no credentials exist, stays `logged_out`.
    ///
    /// The status goes to `logging_in` with `resuming: true` before this returns and stays there
    /// (retry waits included) until the saved session is logged in, rejected (`logged_out` with
    /// the "session has ended" error), logged out, or replaced by a QR login. The chats are served
    /// from the local store the whole time, so a client can show them while this runs.
    pub fn start(self: &Arc<Self>) {
        let Some(creds) = self.read_credentials() else {
            return;
        };
        let (generation, snapshot) = {
            let Ok(mut s) = self.inner.write() else {
                return;
            };
            if s.resuming
                || matches!(
                    s.status.state,
                    SessionState::Ready | SessionState::Disconnected | SessionState::Paused
                )
            {
                return;
            }
            s.resuming = true;
            // The resume loop starts with the same patch; doing it here too leaves no window in
            // which the session looks `logged_out` (or not resuming) to a client that asks first.
            s.status.state = SessionState::LoggingIn;
            s.status.qr_image = None;
            s.status.scanned_by = None;
            s.status.error = None;
            s.status.logged_out_reason = None;
            s.status.retrying = false;
            s.sync_resuming();
            (s.generation, s.status.clone())
        };
        self.broadcast_status(&snapshot);
        let session = Arc::clone(self);
        let handle = tokio::spawn(async move {
            session.resume_loop(creds, generation).await;
        });
        if let Ok(mut s) = self.inner.write() {
            if s.generation == generation {
                s.resume_task = Some(handle);
            } else {
                handle.abort();
            }
        }
    }

    /// Logs in with the saved credentials, giving up after [`LOGIN_ATTEMPT_TIMEOUT`] (a transient
    /// error, never a rejected session).
    async fn login_saved(&self, creds: Credentials) -> zalo_proto::Result<Arc<dyn ZaloApi>> {
        tokio::time::timeout(LOGIN_ATTEMPT_TIMEOUT, self.login.login_cookie(creds))
            .await
            .unwrap_or_else(|_| Err(std::io::Error::from(std::io::ErrorKind::TimedOut).into()))
    }

    async fn resume_loop(self: &Arc<Self>, creds: Credentials, generation: u64) {
        let mut delay_ms = RESUME_RETRY_MIN_MS;
        loop {
            if !self.is_generation(generation) {
                break;
            }
            self.patch_status(|st| {
                st.state = SessionState::LoggingIn;
                st.qr_image = None;
                st.scanned_by = None;
                st.error = None;
                st.retrying = false;
            });

            match self.login_saved(creds.clone()).await {
                Ok(client) => {
                    if self.is_generation(generation) {
                        self.on_logged_in(client, generation).await;
                    }
                    break;
                }
                Err(err) => {
                    if !self.is_generation(generation) {
                        break;
                    }
                    if !is_transient_proto_error(&err) {
                        warn!("Saved Zalo session rejected: {err}");
                        self.patch_status(|st| {
                            st.state = SessionState::LoggedOut;
                            st.qr_image = None;
                            st.scanned_by = None;
                            st.retrying = false;
                            st.error = Some(SESSION_EXPIRED.to_string());
                            st.logged_out_reason = Some(LOGGED_OUT_EXPIRED.to_string());
                        });
                        break;
                    }
                    let secs = (delay_ms + 500) / 1000;
                    let desc = describe_proto_error(&err);
                    warn!("Can't reach Zalo ({desc}); retrying in {secs}s");
                    self.patch_status(|st| {
                        st.state = SessionState::LoggingIn;
                        st.retrying = true;
                        st.error = Some(format!("Can't reach Zalo ({desc}). Retrying in {secs} s…"));
                    });
                    let woken = tokio::select! {
                        _ = tokio::time::sleep(Duration::from_millis(delay_ms)) => false,
                        _ = self.retry_notify.notified() => true,
                    };
                    if !self.is_generation(generation) {
                        break;
                    }
                    if !woken {
                        delay_ms = (delay_ms * 2).min(RESUME_RETRY_MAX_MS);
                    }
                }
            }
        }

        if let Ok(mut s) = self.inner.write() {
            if s.generation == generation {
                s.resuming = false;
                s.resume_task = None;
                let was_published = s.status.retrying || s.status.resuming;
                s.status.retrying = false;
                s.sync_resuming();
                if was_published {
                    let snapshot = s.status.clone();
                    drop(s);
                    self.broadcast_status(&snapshot);
                }
            }
        }
    }

    /// Wakes a waiting offline-resume loop and a pending listener reconnect immediately, so they
    /// retry without waiting for backoff (the app calls this when the network comes back).
    pub fn retry_now(&self) {
        self.retry_notify.notify_one();
        self.reconnect_wake.notify_waiters();
    }

    /// Alias for [`Self::retry_now`].
    pub fn retry(&self) {
        self.retry_now();
    }

    /// Starts a new QR code login, aborting any prior QR login or offline resume attempt.
    pub fn start_qr_login(self: &Arc<Self>) {
        let generation = {
            let Ok(mut s) = self.inner.write() else {
                return;
            };
            if matches!(
                s.status.state,
                SessionState::Ready | SessionState::Disconnected | SessionState::Paused
            ) {
                return;
            }
            // Abort any prior QR attempt or offline resume loop
            s.generation = s.generation.wrapping_add(1);
            s.resuming = false;
            if let Some(tx) = s.qr_abort_tx.take() {
                let _ = tx.send(());
            }
            if let Some(task) = s.qr_task.take() {
                task.abort();
            }
            if let Some(task) = s.resume_task.take() {
                task.abort();
            }
            if let Some(task) = s.reconnect_task.take() {
                task.abort();
            }
            s.reconnect_attempts = 0;
            s.status.state = SessionState::LoggingIn;
            s.status.qr_image = None;
            s.status.scanned_by = None;
            s.status.error = None;
            s.status.retrying = false;
            // `s.resuming` was cleared above: a QR login is not a resume of the saved session.
            s.sync_resuming();
            let snapshot = s.status.clone();
            let gen = s.generation;
            drop(s);
            self.retry_notify.notify_one();
            self.broadcast_status(&snapshot);
            gen
        };

        let (event_tx, mut event_rx) = mpsc::unbounded_channel::<LoginQrEvent>();
        let (abort_tx, abort_rx) = oneshot::channel::<()>();

        let session_events = Arc::clone(self);
        tokio::spawn(async move {
            while let Some(ev) = event_rx.recv().await {
                if !session_events.is_generation(generation) {
                    break;
                }
                match ev {
                    LoginQrEvent::QrCodeGenerated { image_base64, .. } => {
                        let data_url = if image_base64.starts_with("data:") {
                            image_base64
                        } else {
                            format!("data:image/png;base64,{image_base64}")
                        };
                        session_events.patch_status(|st| {
                            st.state = SessionState::AwaitingQrScan;
                            st.qr_image = Some(data_url);
                            st.scanned_by = None;
                            st.error = None;
                        });
                    }
                    LoginQrEvent::QrCodeScanned { display_name, .. } => {
                        session_events.patch_status(|st| {
                            st.scanned_by = Some(display_name);
                        });
                    }
                    LoginQrEvent::QrCodeExpired => {
                        debug!("QR code expired; awaiting fresh code from login_qr");
                    }
                    LoginQrEvent::QrCodeDeclined => {
                        session_events.patch_status(|st| {
                            st.state = SessionState::LoggedOut;
                            st.qr_image = None;
                            st.scanned_by = None;
                            st.error = Some("Login was declined on the phone. Try again.".to_string());
                        });
                    }
                    LoginQrEvent::GotLoginInfo(creds) => {
                        if let Err(e) = session_events.write_credentials_async(creds).await {
                            warn!("Failed to persist credentials.json: {e}");
                        }
                        session_events.patch_status(|st| {
                            st.state = SessionState::LoggingIn;
                            st.qr_image = None;
                        });
                    }
                }
            }
        });

        let session = Arc::clone(self);
        let task = tokio::spawn(async move {
            match session.login.login_qr(event_tx, abort_rx).await {
                Ok((creds, client)) => {
                    if !session.is_generation(generation) {
                        return;
                    }
                    if let Err(e) = session.write_credentials_async(creds).await {
                        warn!("Failed to persist credentials.json: {e}");
                    }
                    session.on_logged_in(client, generation).await;
                }
                Err(ProtoError::QrDeclined) => {
                    if session.is_generation(generation) {
                        session.patch_status(|st| {
                            st.state = SessionState::LoggedOut;
                            st.qr_image = None;
                            st.scanned_by = None;
                            st.error = Some("Login was declined on the phone. Try again.".to_string());
                        });
                    }
                }
                Err(ProtoError::QrAborted) => {
                    if session.is_generation(generation) {
                        session.patch_status(|st| {
                            st.state = SessionState::LoggedOut;
                            st.qr_image = None;
                            st.scanned_by = None;
                            st.error = Some("Login was cancelled.".to_string());
                        });
                    }
                }
                Err(e) => {
                    if session.is_generation(generation) {
                        let reason = describe_proto_error(&e);
                        warn!("QR login failed: {reason}");
                        session.patch_status(|st| {
                            st.state = SessionState::LoggedOut;
                            st.qr_image = None;
                            st.scanned_by = None;
                            st.error = Some(reason);
                        });
                    }
                }
            }
            if let Ok(mut s) = session.inner.write() {
                if s.generation == generation {
                    s.qr_abort_tx = None;
                    s.qr_task = None;
                }
            }
        });

        if let Ok(mut s) = self.inner.write() {
            if s.generation == generation {
                s.qr_abort_tx = Some(abort_tx);
                s.qr_task = Some(task);
            } else {
                let _ = abort_tx.send(());
                task.abort();
            }
        }
    }

    /// Logs out: stops background tasks/listener, deletes `credentials.json`, clears store & call trace.
    pub async fn logout(&self) {
        {
            if let Ok(mut s) = self.inner.write() {
                s.generation = s.generation.wrapping_add(1);
                s.resuming = false;
                if let Some(tx) = s.qr_abort_tx.take() {
                    let _ = tx.send(());
                }
                if let Some(t) = s.qr_task.take() {
                    t.abort();
                }
                if let Some(t) = s.resume_task.take() {
                    t.abort();
                }
                if let Some(h) = s.listener_handle.take() {
                    h.stop();
                }
                if let Some(t) = s.listener_task.take() {
                    t.abort();
                }
                if let Some(t) = s.reconnect_task.take() {
                    t.abort();
                }
                s.reconnect_attempts = 0;
                s.pause_requested = false;
                s.notify_window = None;
                s.client = None;
                s.members.clear();
                s.group_roles.clear();
                s.group_member_ids.clear();
                s.last_online_cache.clear();
                s.group_board_cache.clear();
                s.poll_groups.clear();
                s.poll_group_order.clear();
                s.friend_list.clear();
                s.stickers.clear();
                s.sticker_order.clear();
                s.viewing = None;
                s.looked_up_users.clear();
                s.group_history_fetched.clear();
                s.status = SessionStatus::default();
            }
        }
        self.retry_notify.notify_one();
        self.reconnect_wake.notify_waiters();
        self.store.set_own_id(None);
        self.store.clear();
        self.replay.clear_cursor();
        let call_trace = self.call_trace.clone();
        let creds_file = self.credentials_file.clone();
        let store = self.store.clone();
        let _ = tokio::task::spawn_blocking(move || {
            call_trace.clear();
            let _ = fs::remove_file(&creds_file);
            store.flush();
        })
        .await;
        self.broadcast_status(&SessionStatus::default());
    }

    /// Stops background tasks and WebSocket listener without deleting credentials or message cache.
    pub fn shutdown(&self) {
        if let Ok(mut s) = self.inner.write() {
            let had_listener = s.listener_handle.is_some();
            s.generation = s.generation.wrapping_add(1);
            s.resuming = false;
            s.sync_resuming();
            if let Some(tx) = s.qr_abort_tx.take() {
                let _ = tx.send(());
            }
            if let Some(t) = s.qr_task.take() {
                t.abort();
            }
            if let Some(t) = s.resume_task.take() {
                t.abort();
            }
            if let Some(h) = s.listener_handle.take() {
                h.stop();
            }
            if let Some(t) = s.listener_task.take() {
                t.abort();
            }
            if let Some(t) = s.reconnect_task.take() {
                t.abort();
            }
            s.reconnect_attempts = 0;
            s.client = None;
            if had_listener {
                self.replay.note_disconnected(now_ms());
            }
        }
        self.retry_notify.notify_one();
        self.reconnect_wake.notify_waiters();
    }

    /// Restarts the real-time WebSocket listener now (returns `409 Conflict` if not logged in).
    /// Cancels any pending automatic reconnect and resets its backoff.
    pub fn reconnect(self: &Arc<Self>) -> Result<(), HttpError> {
        if self.get_status().state == SessionState::Paused {
            self.resume();
            return Ok(());
        }
        let (client, generation) = {
            let mut s = self
                .inner
                .write()
                .map_err(|_| HttpError::internal("Session lock poisoned"))?;
            let Some(c) = s.client.as_ref() else {
                return Err(HttpError::conflict("Not logged in"));
            };
            let client = Arc::clone(c);
            if let Some(t) = s.reconnect_task.take() {
                t.abort();
            }
            s.reconnect_attempts = 0;
            (client, s.generation)
        };
        self.start_listener(client, generation)
            .map_err(proto_to_http_error)
    }

    fn pause_inner(&self) -> bool {
        let paused_now = {
            let Ok(mut s) = self.inner.write() else {
                return false;
            };
            match s.status.state {
                SessionState::Ready | SessionState::Disconnected if s.client.is_some() => {
                    s.pause_requested = true;
                    if let Some(h) = s.listener_handle.take() {
                        h.stop();
                    }
                    if let Some(t) = s.listener_task.take() {
                        t.abort();
                    }
                    if let Some(t) = s.reconnect_task.take() {
                        t.abort();
                    }
                    s.reconnect_attempts = 0;
                    true
                }
                SessionState::LoggingIn if s.resuming => {
                    s.pause_requested = true;
                    false
                }
                _ => false,
            }
        };
        if paused_now {
            self.replay.note_disconnected(now_ms());
            self.patch_status(|st| {
                st.state = SessionState::Paused;
                st.error = None;
                st.retrying = false;
            });
        }
        paused_now
    }

    /// Pauses the chat listener without logging out: stops it, cancels any pending reconnect (so
    /// nothing reconnects while paused), flushes the store, and moves the status to `paused`.
    /// Credentials and login stay. REST calls (sending, marking read) still work. Does nothing
    /// when not logged in. If the saved login is still in flight, the pause applies once it
    /// completes. Undo with [`Self::resume`].
    pub fn pause(&self) {
        if self.pause_inner() {
            if let Ok(handle) = tokio::runtime::Handle::try_current() {
                let store = self.store.clone();
                handle.spawn_blocking(move || store.flush());
            } else {
                self.store.flush();
            }
        }
    }

    /// Async counterpart of [`Self::pause`] that awaits `store.flush()` on `spawn_blocking`
    /// so the Tokio worker never stalls while guaranteeing persistence before returning.
    pub async fn pause_async(&self) {
        if self.pause_inner() {
            let store = self.store.clone();
            let _ = tokio::task::spawn_blocking(move || store.flush()).await;
        }
    }

    /// Starts the chat listener again after [`Self::pause`]; `Connected` then triggers the replay
    /// and its report. Does nothing unless paused (a pause still waiting for the login in flight is
    /// cancelled).
    pub fn resume(self: &Arc<Self>) {
        let (client, generation) = {
            let Ok(mut s) = self.inner.write() else {
                return;
            };
            if !s.pause_requested {
                return;
            }
            s.pause_requested = false;
            match (s.client.as_ref(), s.status.state) {
                (Some(c), SessionState::Paused) => (Arc::clone(c), s.generation),
                _ => return,
            }
        };
        self.patch_status(|st| {
            st.state = SessionState::Ready;
            st.error = None;
        });
        if let Err(err) = self.start_listener(Arc::clone(&client), generation) {
            warn!("Failed to restart Zalo WebSocket listener: {err}");
            self.patch_status(|st| {
                st.state = SessionState::Disconnected;
                st.error = Some(describe_proto_error(&err));
            });
            self.schedule_reconnect(client, generation);
        }
    }

    // ---- Internal login completion & listener ----

    async fn on_logged_in(self: &Arc<Self>, client: Arc<dyn ZaloApi>, generation: u64) {
        if !self.is_generation(generation) {
            return;
        }
        let own_id = client.own_id();
        self.store.set_own_id(Some(own_id.clone()));

        if let Ok(mut s) = self.inner.write() {
            if s.generation != generation {
                return;
            }
            s.client = Some(Arc::clone(&client));
        }

        let mut own_name: Option<String> = None;
        let mut own_avatar: Option<String> = None;
        if let Ok(Ok(acc)) = tokio::time::timeout(ACCOUNT_INFO_TIMEOUT, client.fetch_account_info()).await {
            let profile = acc.get("profile").unwrap_or(&acc);
            own_name = non_empty_str(profile.get("displayName"))
                .or_else(|| non_empty_str(profile.get("zaloName")));
            own_avatar = non_empty_str(profile.get("avatar"));
        }

        if !self.is_generation_and_client(generation, &client) {
            return;
        }

        let start_paused = self
            .inner
            .read()
            .map(|s| s.pause_requested)
            .unwrap_or(false);
        self.patch_status(|st| {
            st.state = if start_paused {
                SessionState::Paused
            } else {
                SessionState::Ready
            };
            st.own_id = Some(own_id.clone());
            st.own_name = own_name;
            st.own_avatar = own_avatar;
            st.qr_image = None;
            st.scanned_by = None;
            st.error = None;
            st.retrying = false;
        });

        if !start_paused {
            if let Err(err) = self.start_listener(Arc::clone(&client), generation) {
                warn!("Failed to start Zalo WebSocket listener: {err}");
                self.patch_status(|st| {
                    st.state = SessionState::Disconnected;
                    st.error = Some(describe_proto_error(&err));
                });
            }
        }

        let session_contacts = Arc::clone(self);
        let client_contacts = Arc::clone(&client);
        tokio::spawn(async move {
            session_contacts.load_contacts(client_contacts, generation).await;
        });
    }

    fn start_listener(
        self: &Arc<Self>,
        client: Arc<dyn ZaloApi>,
        generation: u64,
    ) -> zalo_proto::Result<()> {
        let ListenerStart {
            events: mut event_rx,
            control: handle,
        } = client.start_listener()?;

        // Stop any previous listener before installing the new one
        if let Ok(mut s) = self.inner.write() {
            if s.generation != generation {
                handle.stop();
                return Ok(());
            }
            if let Some(old_h) = s.listener_handle.take() {
                old_h.stop();
            }
            if let Some(old_t) = s.listener_task.take() {
                old_t.abort();
            }
            s.listener_handle = Some(Arc::clone(&handle));
        }

        let session = Arc::clone(self);
        let client_loop = Arc::clone(&client);
        let handle_loop = Arc::clone(&handle);
        let task = tokio::spawn(async move {
            while let Some(ev) = event_rx.recv().await {
                if !session.is_generation_and_client(generation, &client_loop) {
                    break;
                }
                session
                    .handle_ws_event(ev, &client_loop, &handle_loop, generation)
                    .await;
            }
        });

        if let Ok(mut s) = self.inner.write() {
            if s.generation == generation {
                s.listener_task = Some(task);
            } else {
                task.abort();
            }
        }
        Ok(())
    }

    /// Saves how far the replay got, after the messages it covers are on disk.
    fn save_replay_cursor(self: &Arc<Self>) {
        let session = Arc::clone(self);
        let cursor = self.replay.cursor();
        tokio::task::spawn_blocking(move || {
            session.store.flush();
            // Unchanged unless a logout cleared it (or a later batch, which saves its own) meanwhile.
            if session.replay.cursor() == cursor {
                session.replay.save_cursor(&cursor);
            }
        });
    }

    async fn handle_ws_event(
        self: &Arc<Self>,
        event: WsEvent,
        client: &Arc<dyn ZaloApi>,
        handle: &Arc<dyn ListenerControl>,
        generation: u64,
    ) {
        if let WsEvent::Frame(mut report) = event {
            let now = now_ms();
            report.ts = now;
            if is_empty_message_frame(&report) && self.try_start_poke_pull(now) {
                // The replay reply is history; let recent messages in it notify for a minute.
                self.set_notify_window_at(now, POKE_NOTIFY_TTL_MS, now);
                handle.request_old_messages(ThreadType::User, self.replay.last_id(ThreadKind::User));
                report.note = Some(POKE_PULL_NOTE);
            }
            self.socket_log.record(report);
            return;
        }
        if !matches!(event, WsEvent::Closed { .. }) {
            self.replay.touch(now_ms());
        }
        match event {
            WsEvent::Frame(_) => {}
            WsEvent::Connected => {
                info!("Zalo WebSocket listener connected");
                self.call_trace.record(&json!({ "kind": "listening" }));
                if let Ok(mut s) = self.inner.write() {
                    s.reconnect_attempts = 0;
                    s.connected_at = now_ms();
                }
                self.patch_status(|st| {
                    st.state = SessionState::Ready;
                    st.error = None;
                });
                // Replay what we missed, and write the replay report for this connect.
                let plan = self.replay.begin(
                    now_ms(),
                    self.store.newest_message_of_kind(ThreadKind::User),
                    self.store.newest_message_of_kind(ThreadKind::Group),
                );
                handle.request_old_messages(ThreadType::User, plan.user_last_id);
                handle.request_old_messages(ThreadType::Group, plan.group_last_id);
                handle.request_old_reactions(ThreadType::User);
                handle.request_old_reactions(ThreadType::Group);
            }
            WsEvent::CipherKey(_) => {
                debug!("Received Zalo WebSocket cipher key");
            }
            WsEvent::Messages(msgs) => {
                self.ingest_batch(msgs, false, generation, |_| {});
            }
            WsEvent::OldMessages {
                thread_type,
                messages,
                page,
            } if thread_type == ThreadType::User && self.take_poke_reply(now_ms()) => {
                // The answer to an ask after an empty 501: stored as history (it may notify while
                // the notify window is open), and kept out of the connect's replay report.
                self.ingest_batch(messages, true, generation, |_| {});
                match self.replay.advance(ThreadKind::User, &page) {
                    Some(last_id) => {
                        if let Ok(mut s) = self.inner.write() {
                            s.poke_pull_at = now_ms();
                            s.poke_pull_pending = true;
                        }
                        handle.request_old_messages(ThreadType::User, Some(last_id));
                    }
                    None => self.save_replay_cursor(),
                }
            }
            WsEvent::OldMessages {
                thread_type,
                messages,
                page,
            } => {
                let mut stats = BatchStats {
                    page,
                    ..Default::default()
                };
                self.ingest_batch(messages, true, generation, |ingested| match ingested {
                    Ingested::Message {
                        ts,
                        id,
                        already_stored,
                    } => stats.add(ts, &id, already_stored),
                    Ingested::Undo { already_stored } => stats.add_untimed(already_stored),
                });
                let kind = from_thread_type(thread_type);
                if let Some(last_id) = self.replay.record_batch(now_ms(), kind, stats) {
                    handle.request_old_messages(thread_type, Some(last_id));
                } else {
                    self.save_replay_cursor();
                }
            }
            WsEvent::OldPageMessages(msgs) => {
                // History pageMsgs outside the paged replay: stored, never notify, no replay stats.
                self.ingest_batch(msgs, true, generation, |_| {});
            }
            WsEvent::Undo(undo) => {
                let global_id = undo
                    .data
                    .get("content")
                    .and_then(|c| c.get("globalMsgId"))
                    .map(val_to_string)
                    .unwrap_or_default();
                if !global_id.is_empty() {
                    let keep = self.prefs.get().keep_recalled;
                    let updated = if !undo.thread_id.is_empty() {
                        let kind = from_thread_type(undo.thread_type);
                        self.store.apply_undo_keeping_in_thread(
                            kind,
                            &undo.thread_id,
                            &global_id,
                            keep,
                        )
                    } else {
                        self.store.apply_undo_keeping(&global_id, keep)
                    };
                    if let Some(updated) = updated {
                        self.broadcast_message_updated(&updated);
                    }
                }
            }
            WsEvent::Reactions {
                thread_type,
                reactions,
                ..
            } => {
                let mut changed = Vec::new();
                for r in reactions {
                    self.handle_reaction_event(thread_type, &r, &mut changed);
                }
                self.broadcast_messages_updated(changed);
            }
            WsEvent::Typing {
                thread_type,
                thread_id,
                uid,
                ..
            } => {
                let kind = from_thread_type(thread_type);
                let name = match kind {
                    ThreadKind::User => self
                        .store
                        .get_thread(ThreadKind::User, &uid)
                        .map(|t| t.name)
                        .unwrap_or_default(),
                    ThreadKind::Group => self
                        .inner
                        .read()
                        .ok()
                        .and_then(|s| {
                            s.members
                                .get(&thread_id)
                                .and_then(|(_, list)| list.iter().find(|m| m.id == uid))
                                .map(|m| m.name.clone())
                        })
                        .or_else(|| self.store.get_thread(ThreadKind::User, &uid).map(|t| t.name))
                        .unwrap_or_default(),
                };
                self.broadcast_event(json!({
                    "type": "typing",
                    "threadKind": kind,
                    "threadId": thread_id,
                    "uid": uid,
                    "name": name,
                }));
            }
            WsEvent::Delivered { thread_type, data } => {
                self.handle_delivered_event(thread_type, &data);
            }
            WsEvent::Seen { thread_type, data } => {
                self.handle_seen_event(thread_type, &data);
            }
            WsEvent::GroupEvent(ev) => {
                let thread_id = ev
                    .get("threadId")
                    .map(val_to_string)
                    .unwrap_or_default();
                if thread_id.is_empty() {
                    return;
                }
                if let Some(poll_id) = poll_id_of_group_event(&ev) {
                    if let Ok(mut s) = self.inner.write() {
                        s.remember_poll_group(poll_id, thread_id.clone());
                    }
                    self.broadcast_event(json!({
                        "type": "poll",
                        "pollId": poll_id,
                    }));
                }
                if let Ok(mut s) = self.inner.write() {
                    s.members.remove(&thread_id);
                    s.invalidate_group_board(&thread_id);
                }
                let session = Arc::clone(self);
                let c = Arc::clone(client);
                tokio::spawn(async move {
                    session.load_groups(&c, &[thread_id], generation).await;
                    if session.is_generation_and_client(generation, &c) {
                        session.broadcast_event(json!({ "type": "threads" }));
                    }
                });
            }
            WsEvent::FriendEvent(_) => {
                debug!("Received Zalo friend event");
            }
            WsEvent::VoipControl {
                cmd,
                sub_cmd,
                control,
            } => {
                let act = control
                    .get("act")
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                self.call_trace.record(&json!({
                    "kind": "control",
                    "source": "socket",
                    "cmd": cmd,
                    "subCmd": sub_cmd,
                    "act": act,
                    "control": control,
                }));
                let _ = self.voip_tx.send(control);
            }
            WsEvent::HistorySyncControl {
                cmd,
                sub_cmd,
                control,
            } => {
                debug!(cmd, sub_cmd, act = ?control.get("act"), "Received history sync control");
                let _ = self.history_sync_tx.send(control);
            }
            WsEvent::RawFrame { cmd, sub_cmd, .. } => {
                debug!(cmd, sub_cmd, "Unhandled raw WebSocket frame");
            }
            WsEvent::Closed { code, reason } => {
                if code == CloseReason::ManualClosure as u16 {
                    return;
                }
                let kicked = code == CloseReason::DuplicateConnection as u16
                    || code == CloseReason::KickConnection as u16;
                let error = if kicked {
                    "Zalo Web was opened somewhere else. Only one web session can listen at a time."
                        .to_string()
                } else if reason.is_empty() {
                    format!("Connection closed ({code})")
                } else {
                    format!("Connection closed ({code}: {reason})")
                };
                warn!(code, %reason, kicked, "Zalo WebSocket listener closed");
                self.replay.note_disconnected(now_ms());
                let _ = self.listener_closed_tx.send(ListenerClosed { code, kicked });
                self.patch_status(|st| {
                    st.state = SessionState::Disconnected;
                    st.error = Some(error);
                });
                if !kicked {
                    self.schedule_reconnect(Arc::clone(client), generation);
                } else if code == CloseReason::KickConnection as u16 {
                    // A kick may mean the session itself was ended: check, so the app shows the
                    // login screen rather than a dead "Disconnected".
                    let session = Arc::clone(self);
                    let client = Arc::clone(client);
                    tokio::spawn(async move {
                        if session.verify_saved_session().await == SessionCheck::Rejected
                            && session.is_generation_and_client(generation, &client)
                        {
                            session.mark_logged_out(generation, LOGGED_OUT_ELSEWHERE);
                        }
                    });
                }
            }
            WsEvent::Error(err) => {
                warn!("Zalo listener error: {err}");
            }
        }
    }

    /// Schedules the one automatic listener reconnect that follows an unexpected close: waits the
    /// current backoff delay (or until [`Self::retry_now`]), then restarts the listener. Replaces
    /// any reconnect already pending, so at most one such task exists; logout, a new login and a
    /// manual [`Self::reconnect`] cancel it. The backoff resets on the next `Connected`.
    fn schedule_reconnect(self: &Arc<Self>, client: Arc<dyn ZaloApi>, generation: u64) {
        let session = Arc::clone(self);
        let task_client = Arc::clone(&client);
        let task = tokio::spawn(async move {
            session.reconnect_loop(task_client, generation).await;
        });
        if let Ok(mut s) = self.inner.write() {
            if s.generation == generation {
                if let Some(old) = s.reconnect_task.replace(task) {
                    old.abort();
                }
                return;
            }
        }
        task.abort();
    }

    /// Re-logs in with the saved credentials to learn whether Zalo still honours the session.
    /// `Unknown` when there are no credentials or the check failed for any reason but a rejection
    /// (offline, 5xx, garbage), so a network drop is never taken for a logout.
    async fn verify_saved_session(&self) -> SessionCheck {
        let Some(creds) = self.read_credentials() else {
            return SessionCheck::Unknown;
        };
        match self.login_saved(creds).await {
            Ok(_) => SessionCheck::Valid,
            Err(err) if is_session_rejected(&err) => {
                warn!("Zalo rejected the saved session: {err}");
                SessionCheck::Rejected
            }
            Err(err) => {
                debug!("Could not verify the Zalo session ({err}); assuming it is still valid");
                SessionCheck::Unknown
            }
        }
    }

    /// Zalo ended the session while Zalỏ was running: stops the listener and every reconnect,
    /// drops the live client and goes `logged_out` with `reason` (and no `resuming`). The chat
    /// cache and `credentials.json` stay on disk; only a new login or an explicit logout changes
    /// them. A no-op when `generation` is stale (a logout or new login already won).
    fn mark_logged_out(&self, generation: u64, reason: &str) {
        {
            let Ok(mut s) = self.inner.write() else {
                return;
            };
            if s.generation != generation {
                return;
            }
            s.generation = s.generation.wrapping_add(1);
            s.resuming = false;
            if let Some(h) = s.listener_handle.take() {
                h.stop();
            }
            if let Some(t) = s.listener_task.take() {
                t.abort();
            }
            if let Some(t) = s.reconnect_task.take() {
                t.abort();
            }
            s.reconnect_attempts = 0;
            s.client = None;
        }
        self.replay.note_disconnected(now_ms());
        self.retry_notify.notify_one();
        self.reconnect_wake.notify_waiters();
        let message = if reason == LOGGED_OUT_ELSEWHERE {
            LOGGED_OUT_ELSEWHERE_MSG
        } else {
            SESSION_EXPIRED
        };
        warn!(reason, "Zalo session ended; showing the login screen");
        self.patch_status(|st| {
            st.state = SessionState::LoggedOut;
            st.qr_image = None;
            st.scanned_by = None;
            st.retrying = false;
            st.error = Some(message.to_string());
            st.logged_out_reason = Some(reason.to_string());
        });
    }

    async fn reconnect_loop(self: &Arc<Self>, client: Arc<dyn ZaloApi>, generation: u64) {
        loop {
            if self.verify_saved_session().await == SessionCheck::Rejected {
                if self.is_generation_and_client(generation, &client)
                    && self.get_status().state == SessionState::Disconnected
                {
                    self.mark_logged_out(generation, LOGGED_OUT_ELSEWHERE);
                }
                return;
            }
            let attempt = self
                .inner
                .read()
                .map(|s| s.reconnect_attempts)
                .unwrap_or(0);
            let delay = reconnect_delay(attempt);
            // Created before sleeping so a wake in between is not lost.
            let wake = self.reconnect_wake.notified();
            let woken = tokio::select! {
                _ = tokio::time::sleep(delay) => false,
                _ = wake => true,
            };
            if !self.is_generation_and_client(generation, &client)
                || self.get_status().state != SessionState::Disconnected
            {
                return;
            }
            if !woken {
                if let Ok(mut s) = self.inner.write() {
                    s.reconnect_attempts = s.reconnect_attempts.saturating_add(1);
                }
            }
            info!(attempt, woken, "Reconnecting Zalo WebSocket listener");
            match self.start_listener(Arc::clone(&client), generation) {
                Ok(()) => {
                    if let Ok(mut s) = self.inner.write() {
                        if s.generation == generation {
                            s.reconnect_task = None;
                        }
                    }
                    return;
                }
                Err(err) => warn!("Could not restart the Zalo WebSocket listener: {err}"),
            }
        }
    }

    /// Ingests many messages that arrived together and sends their `message` events as one
    /// `messages` event (see [`Self::flush_message_batch`]), so a client updates once per batch,
    /// not once per message, and a burst cannot overrun the event channel.
    fn ingest_batch(
        self: &Arc<Self>,
        raws: Vec<RawWsMessage>,
        is_old: bool,
        generation: u64,
        mut on_ingested: impl FnMut(Ingested),
    ) {
        let mut batch = Vec::new();
        for raw in raws {
            on_ingested(self.ingest_raw_into(raw, is_old, generation, Some(&mut batch)));
        }
        self.flush_message_batch(&mut batch);
    }

    /// Broadcasts the collected `message` events: one stays a plain `message` event, more go out
    /// as `{"type":"messages","events":[...]}` in order.
    fn flush_message_batch(&self, batch: &mut Vec<Value>) {
        match batch.len() {
            0 => {}
            1 => {
                if let Some(event) = batch.pop() {
                    self.broadcast_event(event);
                }
            }
            _ => self.broadcast_event(json!({
                "type": "messages",
                "events": std::mem::take(batch),
            })),
        }
    }

    /// Stores one message from Zalo and tells clients; with `batch`, its `message` event is
    /// collected there instead of broadcast. Anything that changes an earlier message (a recall, a delete) first sends what
    /// was collected, so clients see the events in the order they happened.
    fn ingest_raw_into(
        self: &Arc<Self>,
        raw: RawWsMessage,
        is_old: bool,
        generation: u64,
        mut batch: Option<&mut Vec<Value>>,
    ) -> Ingested {
        if raw_is_undo_without_target(&raw.data) {
            // A recall/delete record naming no message (e.g. the echo of a delete-for-me): never
            // turn it into a "Message recalled" placeholder of its own.
            return Ingested::Undo { already_stored: false };
        }
        let kind = from_thread_type(raw.thread_type);
        if let Some(recalled_id) = recalled_message_id(&raw.data) {
            if let Some(b) = batch.as_mut() {
                self.flush_message_batch(b);
            }
            let keep = self.prefs.get().keep_recalled;
            let already_stored = if !raw.thread_id.is_empty() {
                self.store
                    .has_message_in_thread(kind, &raw.thread_id, &recalled_id)
            } else {
                self.store.has_message(&recalled_id)
            };
            let updated = if !raw.thread_id.is_empty() {
                self.store
                    .apply_undo_keeping_in_thread(kind, &raw.thread_id, &recalled_id, keep)
            } else {
                self.store.apply_undo_keeping(&recalled_id, keep)
            };
            if let Some(updated) = updated {
                self.broadcast_message_updated(&updated);
            }
            return Ingested::Undo { already_stored };
        }
        let own_id = self.own_id();
        if let Some(sync) = delete_sync_record(&raw.data, raw.is_self, own_id.as_deref()) {
            if let Some(b) = batch.as_mut() {
                self.flush_message_batch(b);
            }
            // Our own "Delete for me" echoed to this device: remove the referenced messages (the
            // record itself is never a bubble, even when it names no target).
            self.apply_delete_sync(kind, &raw.thread_id, &raw.data, &sync);
            return Ingested::Undo { already_stored: false };
        }
        let msg = normalize_message(&raw.data, kind, &raw.thread_id, raw.is_self, own_id.as_deref());
        if kind == ThreadKind::User
            && is_official_account_message(&raw.data, &msg.msg_type, msg.is_self)
            && self.store.mark_official_account(&raw.thread_id)
        {
            self.broadcast_event(json!({ "type": "threads" }));
        }

        if let Some(ref poll) = msg.attachment.as_ref().and_then(|a| a.poll.as_ref()) {
            if msg.thread_kind == ThreadKind::Group {
                self.remember_poll_group(poll.poll_id, &msg.thread_id);
            }
            if poll.event.is_some() {
                self.broadcast_event(json!({
                    "type": "poll",
                    "pollId": poll.poll_id,
                }));
            }
        }

        let already_stored = self
            .store
            .has_message_in_thread(msg.thread_kind, &msg.thread_id, &msg.id);
        let outcome = Ingested::Message {
            ts: msg.ts,
            id: msg.id.clone(),
            already_stored,
        };
        let public_msg = if already_stored {
            None
        } else {
            Some(to_public_message(&msg, own_id.as_deref()))
        };
        if self.store.add_message(msg) {
            let public_msg = public_msg.or_else(|| {
                if let Ingested::Message { ref id, .. } = outcome {
                    self.store
                        .find_message_in_thread(kind, &raw.thread_id, id)
                        .map(|m| to_public_message(&m, own_id.as_deref()))
                } else {
                    None
                }
            });
            if let Some(public_msg) = public_msg {
                let thread_kind = public_msg.thread_kind;
                let thread_id = public_msg.thread_id.clone();
                let notify = self.should_notify(&public_msg, is_old);
                let mut payload = json!({
                    "type": "message",
                    "message": public_msg,
                    "notify": notify,
                });
                // Muted is the only reason not to notify: the app may still alert on a keyword.
                let muted_only = !notify && self.muted_only_at(&public_msg, is_old, now_ms());
                if muted_only {
                    payload["muted"] = Value::Bool(true);
                }
                if notify || muted_only {
                    if let Some(obj) = payload.as_object_mut() {
                        obj.insert(
                            "threadName".to_string(),
                            Value::String(self.thread_name(thread_kind, &thread_id)),
                        );
                    }
                }
                match batch {
                    Some(b) => {
                        b.push(payload);
                        if b.len() >= MAX_MESSAGE_BATCH {
                            self.flush_message_batch(b);
                        }
                    }
                    None => self.broadcast_event(payload),
                }

                if thread_kind == ThreadKind::User {
                    let thread = self.store.get_thread(ThreadKind::User, &thread_id);
                    if thread
                        .as_ref()
                        .is_none_or(|t| t.name.is_empty() || t.name == t.id)
                    {
                        self.resolve_user_thread(thread_id, generation);
                    }
                }
            }
        }
        outcome
    }

    /// Applies a delete-for-me sync record (see `store::delete_sync_record`): tombstones and
    /// removes each referenced message in the thread, broadcasting `message_deleted` like
    /// `delete_message`, and tombstones the record's own id so it can never come back as a bubble.
    fn apply_delete_sync(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        raw_data: &Value,
        sync: &DeleteSync,
    ) {
        let mut targets: Vec<String> = sync.global_ids.clone();
        for id in self.store.ids_by_cli_msg_id(kind, thread_id, &sync.cli_ids) {
            if !targets.contains(&id) {
                targets.push(id);
            }
        }
        for id in targets {
            if self.store.delete_for_me(kind, thread_id, &id).is_some() {
                self.broadcast_event(json!({
                    "type": "message_deleted",
                    "threadKind": kind,
                    "threadId": thread_id,
                    "id": id,
                }));
            }
        }
        let own_record = ["msgId", "globalMsgId", "cliMsgId"]
            .iter()
            .map(|k| raw_data.get(*k).map(val_to_string).unwrap_or_default())
            .find(|s| !s.is_empty() && s != "0");
        if let Some(id) = own_record {
            let _ = self.store.delete_for_me(kind, thread_id, &id);
        }
    }

    fn resolve_user_thread(self: &Arc<Self>, user_id: String, generation: u64) {
        if user_id.is_empty() || user_id == "0" {
            return;
        }
        let client = {
            let Ok(mut s) = self.inner.write() else {
                return;
            };
            if s.generation != generation {
                return;
            }
            if s.looked_up_users.len() >= MAX_LOOKED_UP_USERS {
                s.looked_up_users.clear();
            }
            if !s.looked_up_users.insert(user_id.clone()) {
                return;
            }
            match s.client.as_ref() {
                Some(c) => Arc::clone(c),
                None => return,
            }
        };

        let session = Arc::clone(self);
        tokio::spawn(async move {
            let res = match client.get_user_info(std::slice::from_ref(&user_id), None).await {
                Ok(res) => res,
                Err(err) => {
                    if is_transient_proto_error(&err) {
                        if let Ok(mut s) = session.inner.write() {
                            if s.generation == generation {
                                s.looked_up_users.remove(&user_id);
                            }
                        }
                    }
                    return;
                }
            };
            if !session.is_generation_and_client(generation, &client) {
                return;
            }
            let mut changed = false;
            for key in ["changed_profiles", "unchanged_profiles"] {
                if let Some(map) = res.get(key).and_then(|v| v.as_object()) {
                    for (raw_id, prof) in map {
                        let name = non_empty_str(prof.get("displayName"))
                            .or_else(|| non_empty_str(prof.get("zaloName")));
                        let avatar = non_empty_str(prof.get("avatar")).unwrap_or_default();
                        let clean_id = raw_id.split('_').next().unwrap_or(raw_id).to_string();
                        if profile_is_official_account(prof) {
                            session.store.mark_official_account(&clean_id);
                            changed = true;
                        }
                        if name.is_none() && avatar.is_empty() {
                            continue;
                        }
                        session.store.upsert_thread(ThreadInfo {
                            id: clean_id.clone(),
                            kind: ThreadKind::User,
                            name: name.unwrap_or(clean_id),
                            avatar,
                        });
                        changed = true;
                    }
                }
            }
            if changed {
                session.broadcast_event(json!({ "type": "threads" }));
            }
        });
    }

    /// Applies one reaction record; the messages it changed are added to `changed`.
    fn handle_reaction_event(
        &self,
        thread_type: ThreadType,
        r: &Value,
        changed: &mut Vec<StoredMessage>,
    ) {
        let Some(data) = r.get("data") else {
            return;
        };
        let uid_from = data.get("uidFrom").map(val_to_string).unwrap_or_default();
        let Some(content) = data.get("content") else {
            return;
        };
        let r_icon = content
            .get("rIcon")
            .and_then(|v| v.as_str())
            .unwrap_or("");
        // Each record is one tap (or a removal, with an empty icon). Its id tells a replay of a
        // record we already counted from a new one.
        let own = r.get("isSelf").and_then(|v| v.as_bool()).unwrap_or(false);
        let ts = data.get("ts").map(val_to_string).unwrap_or_default();
        let record_id = match data.get("actionId").map(val_to_string) {
            Some(id) if !id.is_empty() => Some(id),
            _ if !ts.is_empty() => Some(format!("{ts}:{uid_from}:{r_icon}")),
            _ => None,
        };
        let kind = from_thread_type(thread_type);
        let thread_id = r
            .get("threadId")
            .map(val_to_string)
            .filter(|s| !s.is_empty() && s != "0");
        if let Some(arr) = content.get("rMsg").and_then(|v| v.as_array()) {
            for target in arr {
                let g_msg_id = target
                    .get("gMsgID")
                    .or_else(|| target.get("gMsgId"))
                    .map(val_to_string)
                    .unwrap_or_default();
                if !g_msg_id.is_empty() {
                    // The same record can hit several messages, so the id is per message.
                    let updated = if let Some(ref tid) = thread_id {
                        self.store.apply_reaction_record_in_thread(
                            kind,
                            tid,
                            &g_msg_id,
                            &uid_from,
                            r_icon,
                            record_id.as_deref(),
                            own,
                        )
                    } else {
                        self.store.apply_reaction_record(
                            &g_msg_id,
                            &uid_from,
                            r_icon,
                            record_id.as_deref(),
                            own,
                        )
                    };
                    if let Some(updated) = updated {
                        changed.push(updated);
                    }
                }
            }
        }
    }

    fn handle_delivered_event(&self, thread_type: ThreadType, data: &Value) {
        let Some(arr) = data.as_array() else {
            return;
        };
        let kind = from_thread_type(thread_type);
        let own_id = self.own_id();
        let mut changed = Vec::new();
        for item in arr {
            let msg_id = item
                .get("msgId")
                .or_else(|| item.get("realMsgId"))
                .map(val_to_string)
                .unwrap_or_default();
            if msg_id.is_empty() {
                continue;
            }
            let delivered = extract_uids_excluding(item.get("deliveredUids"), own_id.as_deref());
            let seen = extract_uids_excluding(item.get("seenUids"), own_id.as_deref());
            let thread_id = match kind {
                ThreadKind::Group => item
                    .get("groupId")
                    .or_else(|| item.get("grid"))
                    .or_else(|| item.get("idTo"))
                    .map(val_to_string)
                    .filter(|s| !s.is_empty()),
                ThreadKind::User => item
                    .get("idTo")
                    .or_else(|| item.get("uidFrom"))
                    .map(val_to_string)
                    .filter(|s| !s.is_empty() && s != "0" && own_id.as_deref() != Some(s.as_str()))
                    .or_else(|| delivered.first().cloned()),
            }
            .or_else(|| self.store.find_message(&msg_id).map(|m| m.thread_id));
            if let Some(tid) = thread_id {
                // In a 1:1 chat one receipt covers every earlier message we sent: often dozens.
                changed.extend(self.store.apply_receipt(kind, &tid, &msg_id, &delivered, &seen));
            }
        }
        self.broadcast_messages_updated(changed);
    }

    fn handle_seen_event(&self, thread_type: ThreadType, data: &Value) {
        let Some(arr) = data.as_array() else {
            return;
        };
        let own_id = self.own_id();
        let mut changed = Vec::new();
        for item in arr {
            let msg_id = item
                .get("msgId")
                .or_else(|| item.get("realMsgId"))
                .map(val_to_string)
                .unwrap_or_default();
            match thread_type {
                ThreadType::Group => {
                    let thread_id = item
                        .get("groupId")
                        .or_else(|| item.get("grid"))
                        .or_else(|| item.get("idTo"))
                        .map(val_to_string)
                        .filter(|s| !s.is_empty())
                        .or_else(|| self.store.find_message(&msg_id).map(|m| m.thread_id));
                    let Some(tid) = thread_id else {
                        continue;
                    };
                    let raw_seen: Vec<String> = item
                        .get("seenUids")
                        .and_then(|v| v.as_array())
                        .map(|a| a.iter().map(val_to_string).collect())
                        .unwrap_or_default();
                    let is_self = item
                        .get("isSelf")
                        .and_then(|v| v.as_bool())
                        .unwrap_or_else(|| {
                            own_id
                                .as_deref()
                                .is_some_and(|oid| raw_seen.iter().any(|u| u == oid))
                        });
                    let seen_by: Vec<String> = raw_seen
                        .into_iter()
                        .filter(|u| own_id.as_deref() != Some(u.as_str()))
                        .collect();
                    if !msg_id.is_empty() && !seen_by.is_empty() {
                        changed.extend(self.store.apply_seen(ThreadKind::Group, &tid, &msg_id, &seen_by));
                    }
                    if is_self {
                        if let Some(msg) =
                            self.store
                                .find_message_in_thread(ThreadKind::Group, &tid, &msg_id)
                        {
                            self.store.mark_read(ThreadKind::Group, &tid, Some(msg.ts));
                            self.broadcast_event(json!({
                                "type": "read",
                                "threadKind": ThreadKind::Group,
                                "threadId": tid,
                            }));
                            self.broadcast_event(json!({ "type": "threads" }));
                        }
                    }
                }
                ThreadType::User => {
                    let thread_id = item
                        .get("idTo")
                        .or_else(|| item.get("uidFrom"))
                        .map(val_to_string)
                        .filter(|s| !s.is_empty() && s != "0")
                        .or_else(|| self.store.find_message(&msg_id).map(|m| m.thread_id));
                    let Some(tid) = thread_id else {
                        continue;
                    };
                    let is_self = item
                        .get("isSelf")
                        .and_then(|v| v.as_bool())
                        .unwrap_or(false);
                    if is_self {
                        let ts = self
                            .store
                            .find_message_in_thread(ThreadKind::User, &tid, &msg_id)
                            .map(|m| m.ts)
                            .unwrap_or_else(now_ms);
                        self.store.mark_read(ThreadKind::User, &tid, Some(ts));
                        self.broadcast_event(json!({
                            "type": "read",
                            "threadKind": ThreadKind::User,
                            "threadId": tid,
                        }));
                        self.broadcast_event(json!({ "type": "threads" }));
                    } else if !msg_id.is_empty() {
                        changed.extend(self.store.apply_seen(
                            ThreadKind::User,
                            &tid,
                            &msg_id,
                            std::slice::from_ref(&tid),
                        ));
                    }
                }
            }
        }
        self.broadcast_messages_updated(changed);
    }

    async fn load_contacts(&self, client: Arc<dyn ZaloApi>, generation: u64) {
        if let Err(err) = self.load_friends(&client, generation).await {
            warn!("Could not load friends: {err}");
        }
        if !self.is_generation_and_client(generation, &client) {
            return;
        }
        if let Ok(all_groups) = client.get_all_groups().await {
            if !self.is_generation_and_client(generation, &client) {
                return;
            }
            if let Some(map) = all_groups.get("gridVerMap").and_then(|v| v.as_object()) {
                let ids: Vec<String> = map.keys().cloned().collect();
                self.load_groups(&client, &ids, generation).await;
            }
        }
        if !self.is_generation_and_client(generation, &client) {
            return;
        }
        let _ = self.resolve_unnamed_threads().await;
        if !self.is_generation_and_client(generation, &client) {
            return;
        }

        // Pinned conversations
        match client.get_pin_conversations().await {
            Ok(pins) => {
                if !self.is_generation_and_client(generation, &client) {
                    return;
                }
                let keys: Vec<String> = pins
                    .get("conversations")
                    .and_then(|v| v.as_array())
                    .map(|arr| {
                        arr.iter()
                            .filter_map(|item| item.as_str())
                            .filter(|s| s.len() > 1)
                            .map(|c| {
                                let kind = if c.starts_with('g') {
                                    ThreadKind::Group
                                } else {
                                    ThreadKind::User
                                };
                                thread_key(kind, &c[1..])
                            })
                            .collect()
                    })
                    .unwrap_or_default();
                self.store.set_pinned_set(keys);
            }
            Err(err) => warn!("Could not load pinned chats: {err}"),
        }

        // Muted conversations
        match client.get_mute().await {
            Ok(mute) => {
                if !self.is_generation_and_client(generation, &client) {
                    return;
                }
                let mut entries: Vec<(String, i64)> = Vec::new();
                for (kind, field) in [
                    (ThreadKind::User, "chatEntries"),
                    (ThreadKind::Group, "groupChatEntries"),
                ] {
                    if let Some(list) = mute.get(field).and_then(|v| v.as_array()) {
                        for e in list {
                            let id = e.get("id").map(val_to_string).unwrap_or_default();
                            if id.is_empty() {
                                continue;
                            }
                            let duration = val_to_i64(e.get("duration"));
                            let start_time = val_to_i64(e.get("startTime"));
                            let until = if duration == -1 {
                                -1
                            } else {
                                (start_time + duration) * 1000
                            };
                            entries.push((thread_key(kind, &id), until));
                        }
                    }
                }
                self.store.set_mutes(entries);
            }
            Err(err) => warn!("Could not load muted chats: {err}"),
        }

        if self.is_generation_and_client(generation, &client) {
            self.broadcast_event(json!({ "type": "threads" }));
        }
    }

    async fn load_friends(&self, client: &Arc<dyn ZaloApi>, generation: u64) -> Result<(), ProtoError> {
        let raw = client.get_all_friends(None, None, None).await?;
        if !self.is_generation_and_client(generation, client) {
            return Ok(());
        }
        let arr = match raw {
            Value::Array(a) => a,
            _ => Vec::new(),
        };
        let mut map = HashMap::new();
        for f in arr {
            let id = f.get("userId").map(val_to_string).unwrap_or_default();
            if id.is_empty() {
                continue;
            }
            let name = non_empty_str(f.get("displayName"))
                .or_else(|| non_empty_str(f.get("zaloName")))
                .unwrap_or_else(|| id.clone());
            let avatar = non_empty_str(f.get("avatar")).unwrap_or_default();
            self.store.upsert_thread(ThreadInfo {
                id: id.clone(),
                kind: ThreadKind::User,
                name: name.clone(),
                avatar: avatar.clone(),
            });
            map.insert(id.clone(), Person { id, name, avatar });
        }
        if let Ok(mut s) = self.inner.write() {
            if s.generation == generation {
                s.friend_list = map;
            }
        }
        Ok(())
    }

    async fn load_groups(&self, client: &Arc<dyn ZaloApi>, group_ids: &[String], generation: u64) {
        for chunk in group_ids.chunks(GROUP_INFO_BATCH) {
            let Ok(info) = client.get_group_info(chunk).await else {
                continue;
            };
            if !self.is_generation_and_client(generation, client) {
                return;
            }
            if let Some(grid_map) = info.get("gridInfoMap").and_then(|v| v.as_object()) {
                let mut member_sets: Vec<(String, HashSet<String>)> = Vec::new();
                for (id, g) in grid_map {
                    let name = non_empty_str(g.get("name")).unwrap_or_default();
                    let avatar = non_empty_str(g.get("avt")).unwrap_or_default();
                    self.store.upsert_thread(ThreadInfo {
                        id: id.clone(),
                        kind: ThreadKind::Group,
                        name,
                        avatar,
                    });
                    let ids = extract_group_member_ids(g);
                    if !ids.is_empty() {
                        member_sets.push((id.clone(), ids));
                    }
                }
                if !member_sets.is_empty() {
                    if let Ok(mut s) = self.inner.write() {
                        if s.generation == generation {
                            for (gid, ids) in member_sets {
                                s.group_member_ids.insert(gid, ids);
                            }
                        }
                    }
                }
            }
        }
    }

    /// Resolves unnamed threads (migrating plain mobile IDs via `/api/znoise` and looking up profiles).
    pub async fn resolve_unnamed_threads(&self) -> bool {
        let Ok(client) = self.api() else {
            return false;
        };
        let generation = self.inner.read().map(|s| s.generation).unwrap_or(0);
        let mut changed = false;

        let initial_unnamed = self.store.unnamed_threads();
        let plain_users: Vec<String> = initial_unnamed
            .iter()
            .filter(|t| {
                t.kind == ThreadKind::User
                    && is_plain_numeric_id(&t.id)
                    && self.store.has_only_history(ThreadKind::User, &t.id)
            })
            .map(|t| t.id.clone())
            .collect();
        let plain_groups: Vec<String> = initial_unnamed
            .iter()
            .filter(|t| {
                t.kind == ThreadKind::Group
                    && is_plain_numeric_id(&t.id)
                    && self.store.has_only_history(ThreadKind::Group, &t.id)
            })
            .map(|t| t.id.clone())
            .collect();

        if !plain_users.is_empty() || !plain_groups.is_empty() {
            let max_len = plain_users.len().max(plain_groups.len());
            for i in (0..max_len).step_by(100) {
                let u = if i < plain_users.len() {
                    &plain_users[i..(i + 100).min(plain_users.len())]
                } else {
                    &[]
                };
                let g = if i < plain_groups.len() {
                    &plain_groups[i..(i + 100).min(plain_groups.len())]
                } else {
                    &[]
                };
                if u.is_empty() && g.is_empty() {
                    continue;
                }
                if let Ok(res) = client.get_znoise(u, g).await {
                    if !self.is_generation_and_client(generation, &client) {
                        return changed;
                    }
                    for (plain, noised) in res.users {
                        if self.store.migrate_plain_thread(ThreadKind::User, &plain, &noised) {
                            changed = true;
                        }
                    }
                    for (plain, noised) in res.groups {
                        if self.store.migrate_plain_thread(ThreadKind::Group, &plain, &noised) {
                            changed = true;
                        }
                    }
                }
            }
        }

        let unnamed = self.store.unnamed_threads();
        let users: Vec<String> = unnamed
            .iter()
            .filter(|t| t.kind == ThreadKind::User)
            .map(|t| t.id.clone())
            .collect();
        for chunk in users.chunks(GROUP_INFO_BATCH) {
            if let Ok(res) = client.get_user_info(chunk, None).await {
                if !self.is_generation_and_client(generation, &client) {
                    return changed;
                }
                for key in ["changed_profiles", "unchanged_profiles"] {
                    if let Some(map) = res.get(key).and_then(|v| v.as_object()) {
                        for (raw_id, p) in map {
                            if profile_is_official_account(p) {
                                let oa_id = raw_id.split('_').next().unwrap_or(raw_id);
                                self.store.mark_official_account(oa_id);
                                changed = true;
                            }
                            let Some(name) = non_empty_str(p.get("displayName"))
                                .or_else(|| non_empty_str(p.get("zaloName")))
                            else {
                                continue;
                            };
                            let clean_id = raw_id.split('_').next().unwrap_or(raw_id).to_string();
                            let avatar = non_empty_str(p.get("avatar")).unwrap_or_default();
                            self.store.upsert_thread(ThreadInfo {
                                id: clean_id,
                                kind: ThreadKind::User,
                                name,
                                avatar,
                            });
                            changed = true;
                        }
                    }
                }
            }
        }

        let groups: Vec<String> = unnamed
            .iter()
            .filter(|t| t.kind == ThreadKind::Group)
            .map(|t| t.id.clone())
            .collect();
        for chunk in groups.chunks(GROUP_INFO_BATCH) {
            if let Ok(info) = client.get_group_info(chunk).await {
                if !self.is_generation_and_client(generation, &client) {
                    return changed;
                }
                if let Some(grid_map) = info.get("gridInfoMap").and_then(|v| v.as_object()) {
                    for (id, g) in grid_map {
                        let Some(name) = non_empty_str(g.get("name")) else {
                            continue;
                        };
                        let avatar = non_empty_str(g.get("avt")).unwrap_or_default();
                        self.store.upsert_thread(ThreadInfo {
                            id: id.clone(),
                            kind: ThreadKind::Group,
                            name,
                            avatar,
                        });
                        changed = true;
                    }
                }
            }
        }

        changed
    }

    // ---- Conversations & Presence ----

    pub fn list_threads(&self) -> Vec<ThreadSummary> {
        self.store.list_threads()
    }

    pub async fn thread_info(&self, kind: ThreadKind, id: &str) -> Result<Value, HttpError> {
        match kind {
            ThreadKind::User => {
                let last_online = match self.last_online(id).await {
                    Ok(v) => v,
                    Err(e) if e.status == 409 => return Err(e),
                    Err(_) => None,
                };
                let common_groups = self.common_groups(id);
                Ok(json!({
                    "lastOnline": last_online,
                    "commonGroups": common_groups,
                }))
            }
            ThreadKind::Group => {
                let members = self.group_members(id).await?;
                let mut info = json!({ "members": members });
                // `group_members` just stored the roles from the same fetch (or its cached one).
                let roles = self.inner.read().ok().and_then(|s| s.group_roles.get(id).cloned());
                if let Some(roles) = roles {
                    let own_id = self.own_id().unwrap_or_default();
                    info["ownRole"] = json!(roles.role_of(&own_id));
                    if !roles.creator_id.is_empty() {
                        info["creatorId"] = json!(roles.creator_id);
                    }
                    info["deputies"] = json!(roles.deputy_ids);
                    info["settings"] = roles.settings;
                }
                Ok(info)
            }
        }
    }

    /// Computes cached groups that contain `user_id` (from loaded group info and member lists).
    pub fn common_groups(&self, user_id: &str) -> Vec<ThreadInfo> {
        if user_id.is_empty() {
            return Vec::new();
        }
        let mut group_ids: HashSet<String> = HashSet::new();
        if let Ok(s) = self.inner.read() {
            for (gid, ids) in &s.group_member_ids {
                if ids.contains(user_id) {
                    group_ids.insert(gid.clone());
                }
            }
            for (gid, (_, list)) in &s.members {
                if list.iter().any(|m| m.id == user_id) {
                    group_ids.insert(gid.clone());
                }
            }
        }
        let mut out: Vec<ThreadInfo> = group_ids
            .into_iter()
            .filter_map(|gid| self.store.get_thread(ThreadKind::Group, &gid))
            .collect();
        out.sort_by(|a, b| {
            a.name
                .to_lowercase()
                .cmp(&b.name.to_lowercase())
                .then_with(|| a.name.cmp(&b.name))
                .then_with(|| a.id.cmp(&b.id))
        });
        out
    }

    pub async fn last_online(&self, user_id: &str) -> Result<Option<i64>, HttpError> {
        let client = self.api()?;
        if let Ok(s) = self.inner.read() {
            if let Some(&(at, value)) = s.last_online_cache.get(user_id) {
                if at.elapsed() < LAST_ONLINE_CACHE_TTL {
                    return Ok(value);
                }
            }
        }
        let res = client.last_online(user_id).await.map_err(proto_to_http_error)?;
        let show = res
            .get("settings")
            .and_then(|s| s.get("show_online_status"))
            .map(js_truthy)
            .unwrap_or(false);
        let ts = res.get("lastOnline").map(|v| val_to_i64(Some(v))).unwrap_or(0);
        let value = if show && ts > 0 { Some(ts) } else { None };
        if let Ok(mut s) = self.inner.write() {
            let now = Instant::now();
            if s.last_online_cache.len() >= MAX_LAST_ONLINE_CACHE
                && !s.last_online_cache.contains_key(user_id)
            {
                s.last_online_cache
                    .retain(|_, (at, _)| at.elapsed() < LAST_ONLINE_CACHE_TTL);
                if s.last_online_cache.len() >= MAX_LAST_ONLINE_CACHE {
                    if let Some(oldest_key) = s
                        .last_online_cache
                        .iter()
                        .min_by_key(|(_, (at, _))| *at)
                        .map(|(k, _)| k.clone())
                    {
                        s.last_online_cache.remove(&oldest_key);
                    }
                }
            }
            s.last_online_cache
                .insert(user_id.to_string(), (now, value));
        }
        Ok(value)
    }

    pub async fn group_members(&self, group_id: &str) -> Result<Vec<GroupMember>, HttpError> {
        let now = now_ms();
        if let Ok(s) = self.inner.read() {
            if let Some((at, list)) = s.members.get(group_id) {
                if now - *at < MEMBERS_CACHE_MS {
                    return Ok(list.clone());
                }
            }
        }

        let client = self.api()?;
        let res = client
            .get_group_info(&[group_id.to_string()])
            .await
            .map_err(proto_to_http_error)?;
        let info = res
            .get("gridInfoMap")
            .and_then(|m| m.get(group_id))
            .ok_or_else(|| HttpError::not_found("Group not found"))?;
        let roles = GroupRoles::from_group_info(info);
        let mut member_id_set = extract_group_member_ids(info);

        let mut list: Vec<GroupMember> = info
            .get("currentMems")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .map(|m| GroupMember {
                        id: m.get("id").map(val_to_string).unwrap_or_default(),
                        name: non_empty_str(m.get("dName"))
                            .or_else(|| non_empty_str(m.get("zaloName")))
                            .unwrap_or_default(),
                    })
                    .filter(|m| !m.id.is_empty())
                    .collect()
            })
            .unwrap_or_default();

        if list.is_empty() {
            let ids: Vec<String> = info
                .get("memVerList")
                .or_else(|| info.get("memberIds"))
                .and_then(|v| v.as_array())
                .map(|arr| {
                    arr.iter()
                        .map(|v| {
                            let s = val_to_string(v);
                            s.split('_').next().unwrap_or(&s).to_string()
                        })
                        .filter(|s| !s.is_empty())
                        .collect()
                })
                .unwrap_or_default();

            for chunk in ids.chunks(MEMBER_INFO_BATCH) {
                let profiles_res = client
                    .get_group_members_info(chunk)
                    .await
                    .map_err(proto_to_http_error)?;
                if let Some(profiles) = profiles_res.get("profiles").and_then(|v| v.as_object()) {
                    for (id, p) in profiles {
                        let name = non_empty_str(p.get("displayName"))
                            .or_else(|| non_empty_str(p.get("zaloName")))
                            .unwrap_or_default();
                        list.push(GroupMember {
                            id: id.clone(),
                            name,
                        });
                    }
                }
            }
        }

        for m in &list {
            member_id_set.insert(m.id.clone());
        }
        let own_id = self.own_id();
        list.retain(|m| own_id.as_deref() != Some(m.id.as_str()));
        list.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()).then_with(|| a.name.cmp(&b.name)));

        if let Ok(mut s) = self.inner.write() {
            let now = now_ms();
            s.members.retain(|_, (at, _)| now - *at < MEMBERS_CACHE_MS);
            while s.members.len() >= MAX_MEMBERS_CACHE && !s.members.contains_key(group_id) {
                let oldest = s
                    .members
                    .iter()
                    .min_by_key(|(_, (at, _))| *at)
                    .map(|(k, _)| k.clone());
                if let Some(k) = oldest {
                    s.members.remove(&k);
                } else {
                    break;
                }
            }
            s.members.insert(group_id.to_string(), (now, list.clone()));
            // Roles live and die with the members entry (deputy changes drop both).
            let inner = &mut *s;
            let members = &inner.members;
            inner.group_roles.retain(|k, _| members.contains_key(k));
            inner.group_roles.insert(group_id.to_string(), roles);
            if !member_id_set.is_empty() {
                s.group_member_ids.insert(group_id.to_string(), member_id_set);
            }
        }
        Ok(list)
    }

    pub async fn get_messages(
        self: &Arc<Self>,
        kind: ThreadKind,
        id: &str,
        before: Option<i64>,
        limit: Option<usize>,
    ) -> Result<(Option<ThreadInfo>, Vec<ChatMessage>), HttpError> {
        if kind == ThreadKind::Group && before.is_none() {
            let cached = self.store.message_count(kind, id);
            if cached < GROUP_HISTORY_MIN_CACHED && self.claim_group_history(id) {
                if cached == 0 {
                    // Nothing to show yet: wait for the history, the chat would open empty otherwise.
                    if let Err(err) = self.fetch_group_history(id, Some(50)).await {
                        warn!("Group history failed for {id}: {err}");
                        self.release_group_history(id);
                    }
                } else {
                    // Answer with what is cached now; the fetched messages arrive as message events.
                    // Waiting here held the chat open for as long as Zalo took (seconds on a slow link).
                    let session = Arc::clone(self);
                    let group_id = id.to_string();
                    tokio::spawn(async move {
                        if let Err(err) = session.fetch_group_history(&group_id, Some(50)).await {
                            warn!("Group history failed for {group_id}: {err}");
                            session.release_group_history(&group_id);
                        }
                    });
                }
            }
        }
        Ok((
            self.store.get_thread(kind, id),
            self.store.get_messages(kind, id, before, limit),
        ))
    }

    /// Marks `group_id`'s history as fetched this session; false when it already was.
    fn claim_group_history(&self, group_id: &str) -> bool {
        let Ok(mut s) = self.inner.write() else {
            return true;
        };
        if s.group_history_fetched.len() >= MAX_GROUP_HISTORY_FETCHED {
            s.group_history_fetched.clear();
        }
        s.group_history_fetched.insert(group_id.to_string())
    }

    /// The fetch failed: the next open of the chat tries again.
    fn release_group_history(&self, group_id: &str) {
        if let Ok(mut s) = self.inner.write() {
            s.group_history_fetched.remove(group_id);
        }
    }

    pub async fn fetch_group_history(
        self: &Arc<Self>,
        group_id: &str,
        count: Option<u32>,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        let generation = self.inner.read().map(|s| s.generation).unwrap_or(0);
        let res = client
            .get_group_chat_history(group_id, count)
            .await
            .map_err(proto_to_http_error)?;
        let arr = res
            .get("groupMsgs")
            .and_then(|v| v.as_array())
            .cloned()
            .unwrap_or_default();
        let had_msgs = !arr.is_empty();
        let raws: Vec<RawWsMessage> = arr
            .into_iter()
            .map(|item| {
                let thread_id = item
                    .get("threadId")
                    .map(val_to_string)
                    .filter(|s| !s.is_empty())
                    .unwrap_or_else(|| group_id.to_string());
                let is_self = item.get("isSelf").and_then(|v| v.as_bool()).unwrap_or(false);
                let data = item.get("data").cloned().unwrap_or(item);
                RawWsMessage {
                    thread_type: ThreadType::Group,
                    thread_id,
                    is_self,
                    data,
                }
            })
            .collect();
        self.ingest_batch(raws, true, generation, |_| {});
        if had_msgs {
            self.broadcast_event(json!({ "type": "threads" }));
        }
        Ok(())
    }

    pub fn search_messages(&self, query: &str, limit: Option<usize>) -> Vec<MessageSearchHit> {
        self.store.search_messages(query, limit)
    }

    pub async fn mark_read(&self, kind: ThreadKind, thread_id: &str) -> Result<(), HttpError> {
        let unread = self.store.unread_messages(kind, thread_id);
        let has_unread = !unread.is_empty()
            || self
                .store
                .list_threads()
                .iter()
                .any(|t| t.kind == kind && t.id == thread_id && t.unread > 0);
        if !has_unread {
            return Ok(());
        }
        let was_marked_unread = self.store.mark_read(kind, thread_id, None);
        self.broadcast_event(json!({
            "type": "read",
            "threadKind": kind,
            "threadId": thread_id,
        }));

        let Ok(client) = self.api() else {
            return Ok(());
        };

        if self.prefs.get().read_receipts {
            let with_raw: Vec<&StoredMessage> =
                unread.iter().filter(|m| m.raw.is_some()).collect();
            if !with_raw.is_empty() {
                let start = with_raw.len().saturating_sub(SEEN_RECEIPT_LIMIT);
                let params: Vec<SeenMessageInput> = with_raw[start..]
                    .iter()
                    .filter_map(|m| {
                        let raw = m.raw.as_deref()?;
                        Some(SeenMessageInput {
                            msg_id: m.id.clone(),
                            cli_msg_id: m.cli_msg_id.clone(),
                            uid_from: raw.resolved_uid_from(m).to_string(),
                            id_to: raw.resolved_id_to(m).to_string(),
                            msg_type: raw.resolved_msg_type(m).to_string(),
                            st: Some(raw.st),
                            at: Some(raw.at),
                            cmd: Some(raw.cmd),
                            ts: raw.resolved_ts_i64(m),
                        })
                    })
                    .collect();
                if !params.is_empty() {
                    if let Err(err) = client.send_seen_event(&params, to_thread_type(kind)).await {
                        warn!("sendSeenEvent failed: {err}");
                    }
                }
            }
        }
        if was_marked_unread {
            let _ = client
                .remove_unread_mark(thread_id, to_thread_type(kind))
                .await;
        }
        Ok(())
    }

    pub async fn mark_unread(&self, kind: ThreadKind, thread_id: &str) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .add_unread_mark(thread_id, to_thread_type(kind))
            .await
            .map_err(proto_to_http_error)?;
        self.store.mark_unread(kind, thread_id);
        self.broadcast_event(json!({ "type": "threads" }));
        Ok(())
    }

    pub async fn set_pinned(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        pinned: bool,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .set_pinned_conversations(pinned, &[thread_id.to_string()], to_thread_type(kind))
            .await
            .map_err(proto_to_http_error)?;
        self.store.set_pinned(kind, thread_id, pinned);
        self.broadcast_event(json!({ "type": "threads" }));
        Ok(())
    }

    pub async fn set_muted(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        option: Option<MuteOption>,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        match option {
            None => {
                client
                    .set_mute(
                        MuteAction::Unmute,
                        MuteDuration::Forever,
                        thread_id,
                        to_thread_type(kind),
                    )
                    .await
                    .map_err(proto_to_http_error)?;
                self.store.set_muted(kind, thread_id, None);
            }
            Some(opt) => {
                client
                    .set_mute(
                        MuteAction::Mute,
                        opt.to_proto(),
                        thread_id,
                        to_thread_type(kind),
                    )
                    .await
                    .map_err(proto_to_http_error)?;
                self.store.set_muted(kind, thread_id, Some(mute_until(opt)));
            }
        }
        self.broadcast_event(json!({ "type": "threads" }));
        Ok(())
    }

    pub async fn send_typing(&self, kind: ThreadKind, thread_id: &str) -> Result<(), HttpError> {
        // Typing is off: report success without telling Zalo (a web UI is covered too).
        if !self.prefs.get().send_typing {
            return Ok(());
        }
        let client = self.api()?;
        client
            .send_typing_event(thread_id, to_thread_type(kind), None)
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    pub async fn delete_thread(&self, kind: ThreadKind, thread_id: &str) -> Result<(), HttpError> {
        let client = self.api()?;
        if let Some(last) = self.store.last_message(kind, thread_id) {
            if let Some(raw) = last.raw.as_deref() {
                let info = LastMessageInfo {
                    owner_id: raw.resolved_uid_from(&last).to_string(),
                    cli_msg_id: last.cli_msg_id,
                    global_msg_id: last.id,
                };
                client
                    .delete_chat(&info, thread_id, to_thread_type(kind))
                    .await
                    .map_err(proto_to_http_error)?;
            }
        }
        self.store.clear_thread_messages(kind, thread_id);
        if kind == ThreadKind::Group {
            if let Ok(mut s) = self.inner.write() {
                s.invalidate_group_board(thread_id);
            }
        }
        self.broadcast_event(json!({ "type": "threads" }));
        Ok(())
    }

    /// Sets which chat the user is currently viewing (90s TTL), or clears it when `None`.
    pub fn set_presence(&self, kind: Option<ThreadKind>, thread_id: Option<&str>) {
        self.set_presence_at(kind, thread_id, now_ms());
    }

    /// [`Self::set_presence`] with the current time (epoch ms) passed in.
    pub fn set_presence_at(&self, kind: Option<ThreadKind>, thread_id: Option<&str>, now: i64) {
        if let Ok(mut s) = self.inner.write() {
            s.viewing = match (kind, thread_id) {
                (Some(k), Some(id)) if !id.is_empty() => {
                    Some((thread_key(k, id), now + VIEWING_TTL_MS))
                }
                _ => None,
            };
        }
    }

    pub fn should_notify(&self, msg: &ChatMessage, is_old: bool) -> bool {
        self.should_notify_at(msg, is_old, now_ms())
    }

    /// [`Self::should_notify`] with the current time (epoch ms) passed in.
    ///
    /// Live messages notify unless they are ours, recalled, older than 10 minutes, in a muted
    /// chat, or in the chat on screen. Replayed ("old") messages never notify, except while a
    /// notify window is open ([`Self::set_notify_window`]): then the replay is the news, and a
    /// replayed message notifies when it is newer than the window's trigger minus
    /// [`NOTIFY_WINDOW_MARGIN_MS`] and its chat's read marker does not already cover it (plus the
    /// same not-ours / not-muted / not-on-screen rules).
    pub fn should_notify_at(&self, msg: &ChatMessage, is_old: bool, now: i64) -> bool {
        self.notify_rules_at(msg, is_old, now, false)
    }

    /// True when the mute is the only thing keeping `msg` from notifying: it would notify in an
    /// unmuted chat. The app uses it for keyword and mention alerts in muted chats.
    pub fn muted_only_at(&self, msg: &ChatMessage, is_old: bool, now: i64) -> bool {
        self.store.is_muted_at(msg.thread_kind, &msg.thread_id, now)
            && self.notify_rules_at(msg, is_old, now, true)
    }

    fn notify_rules_at(&self, msg: &ChatMessage, is_old: bool, now: i64, ignore_mute: bool) -> bool {
        if msg.is_self || msg.recalled {
            return false;
        }
        if is_old {
            let Some(window) = self.notify_window_at(now) else {
                return false;
            };
            if msg.ts < window.trigger_ts - NOTIFY_WINDOW_MARGIN_MS
                || self
                    .store
                    .is_read_at(msg.thread_kind, &msg.thread_id, msg.ts)
            {
                return false;
            }
        } else if now - msg.ts > NOTIFY_MAX_AGE_MS {
            return false;
        }
        if !ignore_mute && self.store.is_muted_at(msg.thread_kind, &msg.thread_id, now) {
            return false;
        }
        let key = thread_key(msg.thread_kind, &msg.thread_id);
        let viewing_this = self
            .inner
            .read()
            .ok()
            .and_then(|s| s.viewing.clone())
            .is_some_and(|(vkey, until)| vkey == key && until > now);
        !viewing_this
    }

    /// Whether to ask for missed messages after an empty 501 now: not within
    /// [`POKE_PULL_AFTER_CONNECT_MS`] of connecting (the connect's own replay is still arriving),
    /// and at most once per [`POKE_PULL_MIN_INTERVAL_MS`]. Marks the answer as due when it says yes.
    fn try_start_poke_pull(&self, now: i64) -> bool {
        let Ok(mut s) = self.inner.write() else {
            return false;
        };
        if now - s.connected_at < POKE_PULL_AFTER_CONNECT_MS
            || now - s.poke_pull_at < POKE_PULL_MIN_INTERVAL_MS
        {
            return false;
        }
        s.poke_pull_at = now;
        s.poke_pull_pending = true;
        true
    }

    /// Whether a 1:1 replay batch arriving now is the answer to the last ask after an empty 501.
    /// Counts once, and only within [`POKE_REPLY_WAIT_MS`] of asking.
    fn take_poke_reply(&self, now: i64) -> bool {
        let Ok(mut s) = self.inner.write() else {
            return false;
        };
        let due = s.poke_pull_pending && now - s.poke_pull_at <= POKE_REPLY_WAIT_MS;
        s.poke_pull_pending = false;
        due
    }

    /// Opens (or extends) the notify window: for `ttl_ms` (clamped to 1 s .. 10 min) replayed
    /// messages newer than `trigger_ts` minus 2 minutes may notify. Called while the app is
    /// brought online by a notification from the official Zalo app. A burst coalesces: while a
    /// window is open, a new call keeps the earliest trigger and pushes the expiry out.
    pub fn set_notify_window(&self, trigger_ts: i64, ttl_ms: i64) -> NotifyWindow {
        self.set_notify_window_at(trigger_ts, ttl_ms, now_ms())
    }

    /// [`Self::set_notify_window`] with the current time (epoch ms) passed in.
    pub fn set_notify_window_at(&self, trigger_ts: i64, ttl_ms: i64, now: i64) -> NotifyWindow {
        let ttl = ttl_ms.clamp(1_000, NOTIFY_WINDOW_MAX_TTL_MS);
        let mut window = NotifyWindow {
            trigger_ts,
            expires_at: now + ttl,
        };
        if let Ok(mut s) = self.inner.write() {
            if let Some(existing) = s.notify_window.filter(|w| w.expires_at > now) {
                window.trigger_ts = window.trigger_ts.min(existing.trigger_ts);
                window.expires_at = window.expires_at.max(existing.expires_at);
            }
            s.notify_window = Some(window);
        }
        window
    }

    /// Closes the notify window now.
    pub fn clear_notify_window(&self) {
        if let Ok(mut s) = self.inner.write() {
            s.notify_window = None;
        }
    }

    /// The notify window if one is open at `now`.
    pub fn notify_window_at(&self, now: i64) -> Option<NotifyWindow> {
        self.inner
            .read()
            .ok()
            .and_then(|s| s.notify_window)
            .filter(|w| w.expires_at > now)
    }

    pub fn thread_name(&self, kind: ThreadKind, thread_id: &str) -> String {
        self.store
            .get_thread(kind, thread_id)
            .map(|t| t.name)
            .unwrap_or_else(|| thread_id.to_string())
    }

    // ---- Messages, attachments, voice, stickers, reactions ----

    pub async fn send_text(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        text: &str,
        quote_id: Option<&str>,
        mentions: Option<Vec<MentionInfo>>,
    ) -> Result<Option<String>, HttpError> {
        self.send_text_with_ttl(kind, thread_id, text, quote_id, mentions, None)
            .await
    }

    pub async fn send_text_with_ttl(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        text: &str,
        quote_id: Option<&str>,
        mentions: Option<Vec<MentionInfo>>,
        ttl: Option<u64>,
    ) -> Result<Option<String>, HttpError> {
        let trimmed = text.trim();
        if trimmed.is_empty() {
            return Err(HttpError::bad_request("text is required"));
        }
        if trimmed.chars().count() > MAX_TEXT_LENGTH {
            return Err(HttpError::bad_request(format!(
                "text is longer than {MAX_TEXT_LENGTH} characters"
            )));
        }
        if let Some(ms) = ttl {
            if ms > MAX_TTL_MS {
                return Err(HttpError::bad_request(format!(
                    "ttl must be at most {MAX_TTL_MS} milliseconds"
                )));
            }
        }
        let client = self.api()?;
        let quote = if let Some(qid) = quote_id.filter(|s| !s.is_empty()) {
            let (q, raw) = self.require_message(kind, thread_id, qid)?;
            if q.recalled {
                return Err(HttpError::bad_request("Can't reply to a recalled message"));
            }
            Some(QuoteInput {
                uid_from: raw.resolved_uid_from(&q).to_string(),
                msg_id: q.id.clone(),
                cli_msg_id: q.cli_msg_id.clone(),
                msg_type: raw.resolved_msg_type(&q).to_string(),
                ts: Value::String(raw.resolved_ts(&q)),
                content: raw.content_for_quote(&q),
                property_ext: raw.property_ext.as_deref().cloned(),
                ttl: Some(raw.ttl),
            })
        } else {
            None
        };
        let proto_mentions: Vec<MentionInput> = if kind == ThreadKind::Group {
            mentions
                .unwrap_or_default()
                .into_iter()
                .filter(|m| m.pos >= 0 && m.len > 0)
                .map(|m| MentionInput {
                    pos: m.pos as usize,
                    uid: m.uid,
                    len: m.len as usize,
                })
                .collect()
        } else {
            Vec::new()
        };

        let opts = SendMessageOptions {
            msg: trimmed.to_string(),
            attachments: Vec::new(),
            mentions: proto_mentions,
            quote,
            ttl,
            urgency: None,
            progress: None,
        };
        let res = client
            .send_message(opts, thread_id, to_thread_type(kind))
            .await
            .map_err(proto_to_http_error)?;
        let msg_id = res
            .message
            .as_ref()
            .and_then(|m| m.get("msgId"))
            .map(val_to_string)
            .filter(|s| !s.is_empty());
        Ok(msg_id)
    }

    pub async fn send_card(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        user_id: &str,
        phone: Option<&str>,
        ttl: Option<u64>,
    ) -> Result<(), HttpError> {
        let uid = user_id.trim();
        if uid.is_empty() {
            return Err(HttpError::bad_request("userId is required"));
        }
        if let Some(ms) = ttl {
            if ms > MAX_TTL_MS {
                return Err(HttpError::bad_request(format!(
                    "ttl must be at most {MAX_TTL_MS} milliseconds"
                )));
            }
        }
        let client = self.api()?;
        let clean_phone = phone.map(str::trim).filter(|s| !s.is_empty());
        client
            .send_card(uid, clean_phone, thread_id, to_thread_type(kind), ttl)
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    pub async fn send_link(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        link: &str,
        message: Option<&str>,
        ttl: Option<u64>,
    ) -> Result<(), HttpError> {
        let Some(clean_link) = sanitize_remote_url(link) else {
            return Err(HttpError::bad_request("link must be a valid http(s) URL"));
        };
        let clean_msg = message.map(str::trim).filter(|s| !s.is_empty());
        if let Some(m) = clean_msg {
            if m.chars().count() > MAX_TEXT_LENGTH {
                return Err(HttpError::bad_request(format!(
                    "message is longer than {MAX_TEXT_LENGTH} characters"
                )));
            }
        }
        if let Some(ms) = ttl {
            if ms > MAX_TTL_MS {
                return Err(HttpError::bad_request(format!(
                    "ttl must be at most {MAX_TTL_MS} milliseconds"
                )));
            }
        }
        let client = self.api()?;
        client
            .send_link(&clean_link, clean_msg, thread_id, to_thread_type(kind), ttl)
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    pub async fn send_attachment(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        file: UploadFile,
    ) -> Result<Vec<String>, HttpError> {
        let client = self.api()?;
        let ext = file
            .filename
            .rsplit_once('.')
            .map(|(_, e)| e.to_ascii_lowercase())
            .unwrap_or_default();
        if ext.is_empty() {
            return Err(HttpError::bad_request("The file needs a name with an extension"));
        }
        if ext == "gif" {
            return Err(HttpError::bad_request("GIFs can't be sent yet"));
        }
        if file.data.is_empty() {
            return Err(HttpError::bad_request("The file is empty"));
        }
        let is_photo = PHOTO_EXTENSIONS.contains(&ext.as_str());
        if is_photo && !(file.width.is_some_and(|w| w > 0) && file.height.is_some_and(|h| h > 0)) {
            return Err(HttpError::bad_request("Photos need their width and height"));
        }
        let opts = SendMessageOptions {
            msg: String::new(),
            attachments: vec![UploadSource {
                filename: file.filename,
                data: file.data,
                width: if is_photo { file.width } else { None },
                height: if is_photo { file.height } else { None },
                video: if ext == "mp4" { file.video } else { None },
            }],
            progress: Some(self.upload_progress_sink(kind, thread_id)),
            ..Default::default()
        };
        let res = client
            .send_message(opts, thread_id, to_thread_type(kind))
            .await
            .map_err(proto_to_http_error)?;
        let msg_ids = res
            .attachment
            .iter()
            .filter_map(|a| a.get("msgId").map(val_to_string))
            .filter(|s| !s.is_empty())
            .collect();
        Ok(msg_ids)
    }

    pub async fn send_voice(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        data: Vec<u8>,
        original_name: &str,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        if data.is_empty() {
            return Err(HttpError::bad_request("The voice recording is empty"));
        }
        let raw_name = Path::new(original_name.trim())
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("");
        let base_name = if !raw_name.is_empty()
            && raw_name != "."
            && raw_name != ".."
            && !raw_name.starts_with('.')
        {
            raw_name
        } else {
            "voice.m4a"
        };
        let ext = base_name
            .rsplit_once('.')
            .map(|(_, e)| e.to_ascii_lowercase())
            .unwrap_or_default();
        let filename = if AUDIO_EXTENSIONS.contains(&ext.as_str()) {
            base_name.to_string()
        } else {
            format!("{base_name}.m4a")
        };

        let uploaded = client
            .upload_attachment_progress(
                &[UploadSource {
                    filename,
                    data,
                    width: None,
                    height: None,
                    video: None,
                }],
                thread_id,
                to_thread_type(kind),
                Some(self.upload_progress_sink(kind, thread_id)),
            )
            .await
            .map_err(proto_to_http_error)?;

        let voice_url = uploaded
            .first()
            .and_then(|u| match u {
                UploadResult::Video { file_url, .. } | UploadResult::Others { file_url, .. } => {
                    Some(file_url.clone())
                }
                UploadResult::Image { .. } => None,
            })
            .filter(|s| !s.is_empty())
            .ok_or_else(|| HttpError::new(502, "Failed to upload voice recording"))?;

        client
            .send_voice(&voice_url, None, thread_id, to_thread_type(kind))
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    pub async fn search_stickers(&self, keyword: &str) -> Result<Vec<StickerInfo>, HttpError> {
        let client = self.api()?;
        let mut ids = client
            .get_stickers(keyword)
            .await
            .map_err(proto_to_http_error)?;
        ids.truncate(STICKER_SEARCH_LIMIT);

        let missing: Vec<i64> = {
            let s = self
                .inner
                .read()
                .map_err(|_| HttpError::internal("Session lock poisoned"))?;
            ids.iter()
                .copied()
                .filter(|id| !s.stickers.contains_key(id))
                .collect()
        };
        if !missing.is_empty() {
            let details = client
                .get_stickers_detail(&missing)
                .await
                .map_err(proto_to_http_error)?;
            for d in details {
                self.remember_sticker(&d);
            }
        }
        let s = self
            .inner
            .read()
            .map_err(|_| HttpError::internal("Session lock poisoned"))?;
        Ok(ids
            .iter()
            .filter_map(|id| s.stickers.get(id).cloned())
            .collect())
    }

    pub async fn send_sticker(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        sticker_id: i64,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        let cached = self
            .inner
            .read()
            .ok()
            .and_then(|s| s.stickers.get(&sticker_id).cloned());
        let sticker = match cached {
            Some(s) => s,
            None => {
                let details = client
                    .get_stickers_detail(&[sticker_id])
                    .await
                    .unwrap_or_default();
                for d in details {
                    self.remember_sticker(&d);
                }
                self.inner
                    .read()
                    .ok()
                    .and_then(|s| s.stickers.get(&sticker_id).cloned())
                    .ok_or_else(|| HttpError::not_found("Sticker not found"))?
            }
        };
        client
            .send_sticker(
                &StickerParam {
                    id: sticker.id,
                    cate_id: sticker.cat_id,
                    sticker_type: sticker.sticker_type as i64,
                },
                thread_id,
                to_thread_type(kind),
            )
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    pub async fn set_reaction(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        msg_id: &str,
        reaction: Option<&str>,
    ) -> Result<(), HttpError> {
        let code: &str = match reaction {
            None | Some("") => "",
            Some(key) => reaction_code(key)
                .ok_or_else(|| HttpError::bad_request(format!("Unknown reaction: {key}")))?,
        };
        self.send_reaction(kind, thread_id, msg_id, code).await
    }

    /// Reacts with any emoji or short text (a "custom reaction"); see [`custom_reaction_code`].
    pub async fn set_custom_reaction(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        msg_id: &str,
        icon: &str,
    ) -> Result<(), HttpError> {
        let code = custom_reaction_code(icon)?;
        self.send_reaction(kind, thread_id, msg_id, &code).await
    }

    /// Sends `code` (empty removes our reaction) and applies it to the stored message at once.
    async fn send_reaction(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        msg_id: &str,
        code: &str,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        let (msg, _raw) = self.require_message(kind, thread_id, msg_id)?;
        client
            .add_reaction(
                code,
                &ReactionTarget {
                    thread_id: thread_id.to_string(),
                    thread_type: to_thread_type(kind),
                    msg_id: msg.id.clone(),
                    cli_msg_id: msg.cli_msg_id.clone(),
                },
            )
            .await
            .map_err(proto_to_http_error)?;
        let own = self.own_id().unwrap_or_default();
        if let Some(updated) = self.store.apply_own_reaction(&msg.id, &own, code) {
            self.broadcast_message_updated(&updated);
        }
        Ok(())
    }

    pub async fn recall_message(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        msg_id: &str,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        let (msg, _raw) = self.require_message(kind, thread_id, msg_id)?;
        if !msg.is_self {
            return Err(HttpError::forbidden("You can only recall your own messages"));
        }
        client
            .undo(
                &UndoTarget {
                    msg_id: msg.id.clone(),
                    cli_msg_id: msg.cli_msg_id.clone(),
                },
                thread_id,
                to_thread_type(kind),
            )
            .await
            .map_err(proto_to_http_error)?;
        if let Some(updated) = self.store.apply_undo(&msg.id) {
            self.broadcast_message_updated(&updated);
        }
        Ok(())
    }

    pub async fn delete_message(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        msg_id: &str,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        let (msg, raw) = match self.require_message(kind, thread_id, msg_id) {
            Ok(found) => found,
            // Already gone locally: make sure it stays gone and report success.
            Err(_) if self.store.is_deleted_for_me(kind, thread_id, msg_id) => return Ok(()),
            Err(e) => return Err(e),
        };
        let result = client
            .delete_message(
                &DeleteMessageTarget {
                    thread_id: thread_id.to_string(),
                    thread_type: to_thread_type(kind),
                    msg_id: msg.id.clone(),
                    cli_msg_id: msg.cli_msg_id.clone(),
                    uid_from: raw.resolved_uid_from(&msg).to_string(),
                },
                true,
            )
            .await;
        // Zalo may refuse to delete an already-recalled message; the local removal still stands.
        if let Err(err) = result {
            if !msg.recalled {
                return Err(proto_to_http_error(err));
            }
        }
        if self.store.delete_for_me(kind, thread_id, &msg.id).is_some() {
            self.broadcast_event(json!({
                "type": "message_deleted",
                "threadKind": kind,
                "threadId": thread_id,
                "id": msg.id,
            }));
        }
        Ok(())
    }

    pub async fn forward_message(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        msg_id: &str,
        targets: &[(ThreadKind, String)],
    ) -> Result<(), HttpError> {
        if targets.is_empty() {
            return Err(HttpError::bad_request("to must be a non-empty array"));
        }
        let mut seen = HashSet::new();
        let mut unique: Vec<(ThreadKind, String)> = Vec::new();
        for (k, id) in targets {
            if id.is_empty() {
                return Err(HttpError::bad_request("each target needs an id"));
            }
            let key = thread_key(*k, id);
            if seen.insert(key) {
                unique.push((*k, id.clone()));
                if unique.len() > MAX_FORWARD_TARGETS {
                    return Err(HttpError::bad_request(format!(
                        "Cannot forward to more than {MAX_FORWARD_TARGETS} chats at once"
                    )));
                }
            }
        }
        let client = self.api()?;
        let (msg, raw) = self.require_message(kind, thread_id, msg_id)?;
        if msg.recalled {
            return Err(HttpError::bad_request("Can't forward a recalled message"));
        }

        // 1. Plain text message: batch by thread kind via Zalo's mforward endpoint.
        if let Some(text) = raw.plain_text(&msg).filter(|s| !s.is_empty()) {
            return self
                .forward_text_batch(&client, text, Some(&msg), &unique)
                .await;
        }

        // 2. Non-text / media / attachment messages.
        let att = msg.attachment.as_ref();
        let att_kind = att.and_then(|a| a.kind);
        let remote_href = att
            .and_then(|a| a.href.as_deref())
            .and_then(sanitize_remote_url)
            .or_else(|| {
                raw.content
                    .as_deref()
                    .and_then(|c| c.get("href"))
                    .and_then(|v| v.as_str())
                    .and_then(sanitize_remote_url)
            })
            .or_else(|| {
                att.and_then(|a| a.thumb.as_deref())
                    .and_then(sanitize_remote_url)
            });

        // Voice clip with remote URL -> send_voice to each target.
        if att_kind == Some(AttachmentKind::Voice) {
            if let Some(voice_url) = remote_href.as_deref() {
                for (tkind, tid) in &unique {
                    client
                        .send_voice(voice_url, None, tid, to_thread_type(*tkind))
                        .await
                        .map_err(proto_to_http_error)?;
                }
                return Ok(());
            }
        }

        // Contact card -> send_card to each target.
        if att_kind == Some(AttachmentKind::Contact) {
            if let Some(uid) = att
                .and_then(|a| a.user_id.as_deref())
                .filter(|s| !s.is_empty())
            {
                for (tkind, tid) in &unique {
                    client
                        .send_card(uid, None, tid, to_thread_type(*tkind), None)
                        .await
                        .map_err(proto_to_http_error)?;
                }
                return Ok(());
            }
        }

        // Sticker -> send_sticker to each target.
        if att_kind == Some(AttachmentKind::Sticker) {
            if let Some(st) = att.and_then(|a| a.sticker.as_ref()) {
                let param = StickerParam {
                    id: st.id,
                    cate_id: st.cat_id,
                    sticker_type: st.sticker_type as i64,
                };
                for (tkind, tid) in &unique {
                    client
                        .send_sticker(&param, tid, to_thread_type(*tkind))
                        .await
                        .map_err(proto_to_http_error)?;
                }
                return Ok(());
            }
        }

        // Caption/title metadata for link or photo/video/file fallback.
        let caption = att
            .and_then(|a| a.title.as_deref().or(a.description.as_deref()))
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .or_else(|| {
                let t = msg.text.trim();
                if t.is_empty() || (t.starts_with('[') && t.ends_with(']')) {
                    None
                } else {
                    Some(t)
                }
            });

        // Link or Photo/Video/File/Gif/Other with remote URL: send_link with clean text/URL fallback.
        if let Some(url) = remote_href.as_deref() {
            let fallback_text = match caption {
                Some(cap) if !cap.contains(url) => format!("{cap}\n{url}"),
                Some(cap) => cap.to_string(),
                None => url.to_string(),
            };
            for (tkind, tid) in &unique {
                let send_res = client
                    .send_link(url, caption, tid, to_thread_type(*tkind), None)
                    .await;
                if send_res.is_err() {
                    self.forward_text_batch(
                        &client,
                        &fallback_text,
                        None,
                        &[(*tkind, tid.clone())],
                    )
                    .await?;
                }
            }
            return Ok(());
        }

        // Final text fallback for any remaining attachment with readable text/title/description.
        let fallback = caption
            .map(str::to_string)
            .or_else(|| {
                let t = msg.text.trim();
                if t.is_empty() {
                    None
                } else {
                    Some(t.to_string())
                }
            })
            .ok_or_else(|| HttpError::bad_request("This message has no forwardable content"))?;
        self.forward_text_batch(&client, &fallback, Some(&msg), &unique)
            .await
    }

    async fn forward_text_batch(
        &self,
        client: &Arc<dyn ZaloApi>,
        text: &str,
        reference_msg: Option<&StoredMessage>,
        unique: &[(ThreadKind, String)],
    ) -> Result<(), HttpError> {
        let payload = ForwardMessagePayload {
            message: text.to_string(),
            ttl: None,
            reference: reference_msg.map(|m| ForwardReference {
                id: m.id.clone(),
                ts: m.ts,
                fw_lvl: 1,
            }),
        };
        for target_kind in [ThreadKind::User, ThreadKind::Group] {
            let ids: Vec<String> = unique
                .iter()
                .filter(|(k, _)| *k == target_kind)
                .map(|(_, id)| id.clone())
                .collect();
            if ids.is_empty() {
                continue;
            }
            let res = client
                .forward_message(&payload, &ids, to_thread_type(target_kind))
                .await
                .map_err(proto_to_http_error)?;
            let fail_len = res
                .get("fail")
                .and_then(|v| v.as_array())
                .map(Vec::len)
                .unwrap_or(0);
            if fail_len > 0 {
                return Err(HttpError::new(
                    502,
                    format!("Forwarding failed for {fail_len} chat(s)"),
                ));
            }
        }
        Ok(())
    }

    // ---- Friends ----

    pub fn friends(&self) -> Vec<Person> {
        let Ok(s) = self.inner.read() else {
            return Vec::new();
        };
        if s.client.is_none() {
            return Vec::new();
        }
        let mut out: Vec<Person> = s.friend_list.values().cloned().collect();
        out.sort_by(|a, b| {
            a.name
                .to_lowercase()
                .cmp(&b.name.to_lowercase())
                .then_with(|| a.name.cmp(&b.name))
        });
        out
    }

    pub async fn friend_requests(&self) -> Result<Vec<FriendRequest>, HttpError> {
        let client = self.api()?;
        let res = client
            .get_friend_recommendations()
            .await
            .map_err(proto_to_http_error)?;
        let out = res
            .get("recommItems")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .filter_map(|item| item.get("dataInfo"))
                    .filter(|d| val_to_i64(d.get("recommType")) == 2)
                    .map(|d| {
                        let id = d.get("userId").map(val_to_string).unwrap_or_default();
                        let name = non_empty_str(d.get("displayName"))
                            .or_else(|| non_empty_str(d.get("zaloName")))
                            .unwrap_or_else(|| id.clone());
                        FriendRequest {
                            id,
                            name,
                            avatar: non_empty_str(d.get("avatar")).unwrap_or_default(),
                            message: d
                                .get("recommInfo")
                                .and_then(|ri| non_empty_str(ri.get("message")))
                                .unwrap_or_default(),
                            time: val_to_i64(d.get("recommTime")),
                        }
                    })
                    .collect()
            })
            .unwrap_or_default();
        Ok(out)
    }

    pub async fn sent_friend_requests(&self) -> Result<Vec<FriendRequest>, HttpError> {
        let client = self.api()?;
        let sent = client
            .get_sent_friend_request()
            .await
            .unwrap_or_else(|_| Value::Object(Map::new()));
        let mut out: Vec<FriendRequest> = sent
            .as_object()
            .map(|map| {
                map.iter()
                    .map(|(key, d)| {
                        let id = d
                            .get("userId")
                            .map(val_to_string)
                            .filter(|s| !s.is_empty())
                            .unwrap_or_else(|| key.clone());
                        let name = non_empty_str(d.get("displayName"))
                            .or_else(|| non_empty_str(d.get("zaloName")))
                            .unwrap_or_else(|| id.clone());
                        let f_req = d.get("fReqInfo");
                        FriendRequest {
                            id,
                            name,
                            avatar: non_empty_str(d.get("avatar")).unwrap_or_default(),
                            message: f_req
                                .and_then(|fr| non_empty_str(fr.get("message")))
                                .unwrap_or_default(),
                            time: val_to_i64(f_req.and_then(|fr| fr.get("time"))),
                        }
                    })
                    .collect()
            })
            .unwrap_or_default();
        out.sort_by(|a, b| b.time.cmp(&a.time));
        Ok(out)
    }

    pub async fn accept_friend_request(&self, user_id: &str) -> Result<(), HttpError> {
        let client = self.api()?;
        let generation = self.inner.read().map(|s| s.generation).unwrap_or(0);
        client
            .accept_friend_request(user_id)
            .await
            .map_err(proto_to_http_error)?;
        let _ = self.load_friends(&client, generation).await;
        self.broadcast_event(json!({ "type": "threads" }));
        Ok(())
    }

    pub async fn reject_friend_request(&self, user_id: &str) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .reject_friend_request(user_id)
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    pub async fn send_friend_request(
        &self,
        user_id: &str,
        message: &str,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .send_friend_request(message, user_id)
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    pub async fn undo_friend_request(&self, user_id: &str) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .undo_friend_request(user_id)
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    pub async fn find_user(&self, phone: &str) -> Result<FoundUser, HttpError> {
        let client = self.api()?;
        let user = client.find_user(phone, None).await.ok();
        let uid = user
            .as_ref()
            .and_then(|u| u.get("uid"))
            .map(val_to_string)
            .filter(|s| !s.is_empty())
            .ok_or_else(|| HttpError::not_found("No Zalo account uses this phone number"))?;
        let user_val = user.unwrap_or(Value::Null);
        let requested = client
            .get_sent_friend_request()
            .await
            .ok()
            .and_then(|m| m.as_object().map(|o| o.contains_key(&uid)))
            .unwrap_or(false);
        let is_friend = self
            .inner
            .read()
            .ok()
            .is_some_and(|s| s.friend_list.contains_key(&uid));
        let name = non_empty_str(user_val.get("display_name"))
            .or_else(|| non_empty_str(user_val.get("zalo_name")))
            .unwrap_or_else(|| uid.clone());
        let avatar = non_empty_str(user_val.get("avatar")).unwrap_or_default();
        Ok(FoundUser {
            id: uid,
            name,
            avatar,
            is_friend,
            requested,
        })
    }

    pub async fn set_friend_alias(&self, user_id: &str, alias: &str) -> Result<(), HttpError> {
        let trimmed: String = alias.trim().chars().take(MAX_ALIAS_LENGTH).collect();
        if trimmed.is_empty() {
            return Err(HttpError::bad_request("alias is required"));
        }
        let client = self.api()?;
        client
            .change_friend_alias(&trimmed, user_id)
            .await
            .map_err(proto_to_http_error)?;
        let mut avatar = self
            .store
            .get_thread(ThreadKind::User, user_id)
            .map(|t| t.avatar)
            .unwrap_or_default();
        if let Ok(mut s) = self.inner.write() {
            if let Some(person) = s.friend_list.get_mut(user_id) {
                person.name = trimmed.clone();
                if avatar.is_empty() {
                    avatar = person.avatar.clone();
                }
            }
        }
        self.store.upsert_thread(ThreadInfo {
            id: user_id.to_string(),
            kind: ThreadKind::User,
            name: trimmed,
            avatar,
        });
        self.broadcast_event(json!({ "type": "threads" }));
        Ok(())
    }

    pub async fn remove_friend_alias(&self, user_id: &str) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .remove_friend_alias(user_id)
            .await
            .map_err(proto_to_http_error)?;
        if let Ok(res) = client
            .get_user_info(&[user_id.to_string()], None)
            .await
        {
            for key in ["changed_profiles", "unchanged_profiles"] {
                if let Some(map) = res.get(key).and_then(|v| v.as_object()) {
                    for (raw_id, p) in map {
                        let clean_id = raw_id.split('_').next().unwrap_or(raw_id);
                        if clean_id != user_id {
                            continue;
                        }
                        let Some(name) = non_empty_str(p.get("displayName"))
                            .or_else(|| non_empty_str(p.get("zaloName")))
                        else {
                            continue;
                        };
                        let avatar = non_empty_str(p.get("avatar")).unwrap_or_else(|| {
                            self.store
                                .get_thread(ThreadKind::User, user_id)
                                .map(|t| t.avatar)
                                .unwrap_or_default()
                        });
                        if let Ok(mut s) = self.inner.write() {
                            if let Some(person) = s.friend_list.get_mut(user_id) {
                                person.name = name.clone();
                                if !avatar.is_empty() {
                                    person.avatar = avatar.clone();
                                }
                            }
                        }
                        self.store.upsert_thread(ThreadInfo {
                            id: user_id.to_string(),
                            kind: ThreadKind::User,
                            name,
                            avatar,
                        });
                    }
                }
            }
        }
        self.broadcast_event(json!({ "type": "threads" }));
        Ok(())
    }

    pub async fn remove_friend(&self, user_id: &str) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .remove_friend(user_id)
            .await
            .map_err(proto_to_http_error)?;
        if let Ok(mut s) = self.inner.write() {
            s.friend_list.remove(user_id);
        }
        self.broadcast_event(json!({ "type": "threads" }));
        Ok(())
    }

    pub async fn block_user(&self, user_id: &str) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .block_user(user_id)
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    pub async fn unblock_user(&self, user_id: &str) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .unblock_user(user_id)
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    // ---- Groups ----

    pub async fn create_group(
        &self,
        name: &str,
        member_ids: &[String],
    ) -> Result<(String, Vec<String>), HttpError> {
        let client = self.api()?;
        let own_id = self.own_id();
        let generation = self.inner.read().map(|s| s.generation).unwrap_or(0);
        let mut seen = HashSet::new();
        let members: Vec<String> = member_ids
            .iter()
            .filter(|id| own_id.as_deref() != Some(id.as_str()))
            .filter(|id| seen.insert((*id).clone()))
            .cloned()
            .collect();
        if members.len() < 2 {
            return Err(HttpError::bad_request(
                "A group needs at least 2 other people",
            ));
        }
        let trimmed: String = name.trim().chars().take(MAX_GROUP_NAME).collect();
        let res = client
            .create_group(&CreateGroupOptions {
                name: if trimmed.is_empty() {
                    None
                } else {
                    Some(trimmed.clone())
                },
                members,
            })
            .await
            .map_err(proto_to_http_error)?;
        let group_id = res
            .get("groupId")
            .map(val_to_string)
            .filter(|s| !s.is_empty())
            .ok_or_else(|| HttpError::new(502, "Zalo did not return a groupId"))?;

        self.load_groups(&client, std::slice::from_ref(&group_id), generation)
            .await;
        if self.store.get_thread(ThreadKind::Group, &group_id).is_none() {
            self.store.upsert_thread(ThreadInfo {
                id: group_id.clone(),
                kind: ThreadKind::Group,
                name: if trimmed.is_empty() {
                    "New group".to_string()
                } else {
                    trimmed
                },
                avatar: String::new(),
            });
        }
        self.broadcast_event(json!({ "type": "threads" }));
        let failed = res
            .get("errorMembers")
            .and_then(|v| v.as_array())
            .map(|a| a.iter().map(val_to_string).collect())
            .unwrap_or_default();
        Ok((group_id, failed))
    }

    pub async fn add_group_members(
        &self,
        group_id: &str,
        member_ids: &[String],
    ) -> Result<Vec<String>, HttpError> {
        let client = self.api()?;
        let own_id = self.own_id();
        let mut seen = HashSet::new();
        let ids: Vec<String> = member_ids
            .iter()
            .filter(|id| own_id.as_deref() != Some(id.as_str()))
            .filter(|id| seen.insert((*id).clone()))
            .cloned()
            .collect();
        if ids.is_empty() {
            return Err(HttpError::bad_request("Pick someone to add"));
        }
        let res = client
            .add_user_to_group(&ids, group_id)
            .await
            .map_err(proto_to_http_error)?;
        let failed: Vec<String> = res
            .get("errorMembers")
            .and_then(|v| v.as_array())
            .map(|a| a.iter().map(val_to_string).collect())
            .unwrap_or_default();
        if let Ok(mut s) = self.inner.write() {
            s.members.remove(group_id);
            let failed_set: HashSet<&str> = failed.iter().map(String::as_str).collect();
            let entry = s
                .group_member_ids
                .entry(group_id.to_string())
                .or_default();
            for id in &ids {
                if !failed_set.contains(id.as_str()) {
                    entry.insert(id.clone());
                }
            }
        }
        Ok(failed)
    }

    pub async fn remove_group_member(
        &self,
        group_id: &str,
        member_id: &str,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        let res = client
            .remove_user_from_group(&[member_id.to_string()], group_id)
            .await
            .map_err(proto_to_http_error)?;
        if let Ok(mut s) = self.inner.write() {
            s.members.remove(group_id);
        }
        let has_err = res
            .get("errorMembers")
            .and_then(|v| v.as_array())
            .is_some_and(|a| !a.is_empty());
        if has_err {
            return Err(HttpError::forbidden(
                "Only the group's owner and deputies can remove members",
            ));
        }
        if let Ok(mut s) = self.inner.write() {
            if let Some(set) = s.group_member_ids.get_mut(group_id) {
                set.remove(member_id);
            }
        }
        Ok(())
    }

    pub async fn rename_group(&self, group_id: &str, name: &str) -> Result<(), HttpError> {
        let trimmed: String = name.trim().chars().take(MAX_GROUP_NAME).collect();
        if trimmed.is_empty() {
            return Err(HttpError::bad_request("The group needs a name"));
        }
        let client = self.api()?;
        client
            .change_group_name(&trimmed, group_id)
            .await
            .map_err(proto_to_http_error)?;
        let avatar = self
            .store
            .get_thread(ThreadKind::Group, group_id)
            .map(|t| t.avatar)
            .unwrap_or_default();
        self.store.upsert_thread(ThreadInfo {
            id: group_id.to_string(),
            kind: ThreadKind::Group,
            name: trimmed,
            avatar,
        });
        self.broadcast_event(json!({ "type": "threads" }));
        Ok(())
    }

    pub async fn leave_group(&self, group_id: &str, silent: bool) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .leave_group(group_id, silent)
            .await
            .map_err(proto_to_http_error)?;
        if let Ok(mut s) = self.inner.write() {
            s.members.remove(group_id);
            s.group_member_ids.remove(group_id);
            s.invalidate_group_board(group_id);
        }
        self.store.delete_thread(ThreadKind::Group, group_id);
        self.broadcast_event(json!({ "type": "threads" }));
        Ok(())
    }

    pub async fn get_group_link(&self, group_id: &str) -> Result<GroupLinkInfo, HttpError> {
        let client = self.api()?;
        let res = client
            .get_group_link_detail(group_id)
            .await
            .map_err(proto_to_http_error)?;
        Ok(parse_group_link_info(&res, false))
    }

    pub async fn enable_group_link(&self, group_id: &str) -> Result<GroupLinkInfo, HttpError> {
        let client = self.api()?;
        let res = client
            .enable_group_link(group_id)
            .await
            .map_err(proto_to_http_error)?;
        Ok(parse_group_link_info(&res, true))
    }

    pub async fn disable_group_link(&self, group_id: &str) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .disable_group_link(group_id)
            .await
            .map_err(proto_to_http_error)?;
        Ok(())
    }

    pub async fn join_group_link(&self, link: &str) -> Result<Option<String>, HttpError> {
        let trimmed = link.trim();
        if trimmed.is_empty() {
            return Err(HttpError::bad_request("link is required"));
        }
        let client = self.api()?;
        let generation = self.inner.read().map(|s| s.generation).unwrap_or(0);
        let existing_groups: HashSet<String> = self
            .store
            .list_threads()
            .into_iter()
            .filter(|t| t.kind == ThreadKind::Group)
            .map(|t| t.id)
            .collect();

        let res = client
            .join_group_link(trimmed)
            .await
            .map_err(proto_to_http_error)?;
        let mut group_id = res
            .get("groupId")
            .or_else(|| res.get("grid"))
            .map(val_to_string)
            .filter(|s| !s.is_empty());

        if let Ok(all) = client.get_all_groups().await {
            if let Some(map) = all.get("gridVerMap").and_then(|v| v.as_object()) {
                let all_ids: Vec<String> = map.keys().cloned().collect();
                let new_ids: Vec<String> = all_ids
                    .iter()
                    .filter(|id| !existing_groups.contains(*id))
                    .cloned()
                    .collect();
                if group_id.is_none() {
                    group_id = new_ids.first().cloned();
                }
                let to_load = if !new_ids.is_empty() {
                    new_ids
                } else if let Some(ref gid) = group_id {
                    vec![gid.clone()]
                } else {
                    Vec::new()
                };
                if !to_load.is_empty() {
                    self.load_groups(&client, &to_load, generation).await;
                }
            }
        } else if let Some(ref gid) = group_id {
            self.load_groups(&client, std::slice::from_ref(gid), generation)
                .await;
        }

        self.broadcast_event(json!({ "type": "threads" }));
        Ok(group_id)
    }

    pub async fn add_group_deputy(
        &self,
        group_id: &str,
        user_id: &str,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .add_group_deputy(user_id, group_id)
            .await
            .map_err(proto_to_http_error)?;
        if let Ok(mut s) = self.inner.write() {
            s.members.remove(group_id);
        }
        Ok(())
    }

    pub async fn remove_group_deputy(
        &self,
        group_id: &str,
        user_id: &str,
    ) -> Result<(), HttpError> {
        let client = self.api()?;
        client
            .remove_group_deputy(user_id, group_id)
            .await
            .map_err(proto_to_http_error)?;
        if let Ok(mut s) = self.inner.write() {
            s.members.remove(group_id);
        }
        Ok(())
    }

    pub async fn get_group_board(
        &self,
        group_id: &str,
        page: Option<u32>,
        count: Option<u32>,
    ) -> Result<Vec<BoardItem>, HttpError> {
        let client = self.api()?;
        let cache_key = (group_id.to_string(), page, count);
        if let Ok(s) = self.inner.read() {
            if let Some((at, items)) = s.group_board_cache.get(&cache_key) {
                if at.elapsed() < GROUP_BOARD_CACHE_TTL {
                    return Ok(items.clone());
                }
            }
        }
        let res = client
            .get_list_board(group_id, page, count)
            .await
            .map_err(proto_to_http_error)?;
        let items: Vec<BoardItem> = res
            .get("items")
            .and_then(|v| v.as_array())
            .map(|arr| arr.iter().filter_map(parse_board_item).collect())
            .unwrap_or_default();
        if let Ok(mut s) = self.inner.write() {
            let now = Instant::now();
            if s.group_board_cache.len() >= MAX_GROUP_BOARD_CACHE
                && !s.group_board_cache.contains_key(&cache_key)
            {
                s.group_board_cache
                    .retain(|_, (at, _)| at.elapsed() < GROUP_BOARD_CACHE_TTL);
                if s.group_board_cache.len() >= MAX_GROUP_BOARD_CACHE {
                    if let Some(oldest_key) = s
                        .group_board_cache
                        .iter()
                        .min_by_key(|(_, (at, _))| *at)
                        .map(|(k, _)| k.clone())
                    {
                        s.group_board_cache.remove(&oldest_key);
                    }
                }
            }
            s.group_board_cache.insert(cache_key, (now, items.clone()));
        }
        Ok(items)
    }

    pub async fn create_group_note(
        &self,
        group_id: &str,
        title: &str,
        pin: bool,
    ) -> Result<BoardItem, HttpError> {
        let trimmed = title.trim();
        if trimmed.is_empty() {
            return Err(HttpError::bad_request("title is required"));
        }
        if trimmed.chars().count() > MAX_NOTE_TITLE {
            return Err(HttpError::bad_request(format!(
                "title is longer than {MAX_NOTE_TITLE} characters"
            )));
        }
        let client = self.api()?;
        let res = client
            .create_note(group_id, trimmed, pin)
            .await
            .map_err(proto_to_http_error)?;
        if let Ok(mut s) = self.inner.write() {
            s.invalidate_group_board(group_id);
        }
        let id = res.get("id").map(val_to_string).unwrap_or_default();
        let resolved_title = extract_board_title(&res).unwrap_or_else(|| trimmed.to_string());
        let creator_id = non_empty_str(res.get("creatorId"))
            .or_else(|| self.own_id())
            .unwrap_or_default();
        let create_time = {
            let ct = val_to_i64(res.get("createTime"));
            if ct > 0 { ct } else { now_ms() }
        };
        Ok(BoardItem {
            id,
            kind: "note".to_string(),
            title: resolved_title,
            creator_id,
            create_time,
            pinned: pin,
        })
    }

    // ---- Polls ----

    pub async fn create_poll(
        &self,
        group_id: &str,
        input: CreatePollInput,
    ) -> Result<PollView, HttpError> {
        let client = self.api()?;
        let detail = client
            .create_poll(&input, group_id)
            .await
            .map_err(proto_to_http_error)?;
        if let Ok(mut s) = self.inner.write() {
            s.invalidate_group_board(group_id);
        }
        let poll_id = val_to_i64(detail.get("poll_id"));
        if poll_id > 0 {
            if let Ok(mut s) = self.inner.write() {
                s.remember_poll_group(poll_id, group_id.to_string());
            }
            self.broadcast_event(json!({ "type": "poll", "pollId": poll_id }));
        }
        self.poll_view_with_names(&detail).await
    }

    pub async fn get_poll(&self, poll_id: i64) -> Result<PollView, HttpError> {
        let client = self.api()?;
        let detail = client
            .get_poll_detail(poll_id)
            .await
            .map_err(proto_to_http_error)?;
        self.poll_view_with_names(&detail).await
    }

    pub async fn vote_poll(
        &self,
        poll_id: i64,
        option_ids: &[i64],
    ) -> Result<PollView, HttpError> {
        let client = self.api()?;
        let detail = client
            .get_poll_detail(poll_id)
            .await
            .map_err(proto_to_http_error)?;
        let expired_time = val_to_i64(detail.get("expired_time"));
        let closed = detail
            .get("closed")
            .map(js_truthy)
            .unwrap_or(false)
            || (expired_time > 0 && expired_time <= now_ms());
        if closed {
            return Err(HttpError::conflict("This poll is closed"));
        }
        let known: HashSet<i64> = detail
            .get("options")
            .and_then(|v| v.as_array())
            .map(|arr| arr.iter().map(|o| val_to_i64(o.get("option_id"))).collect())
            .unwrap_or_default();
        if option_ids.iter().any(|id| !known.contains(id)) {
            return Err(HttpError::bad_request("Unknown option"));
        }
        let allow_multi = detail
            .get("allow_multi_choices")
            .map(js_truthy)
            .unwrap_or(false);
        if !allow_multi && option_ids.len() > 1 {
            return Err(HttpError::bad_request("This poll takes one choice"));
        }
        client
            .vote_poll(poll_id, option_ids)
            .await
            .map_err(proto_to_http_error)?;
        self.refreshed_poll(poll_id).await
    }

    pub async fn add_poll_options(
        &self,
        poll_id: i64,
        options: &[String],
    ) -> Result<PollView, HttpError> {
        let client = self.api()?;
        let detail = client
            .get_poll_detail(poll_id)
            .await
            .map_err(proto_to_http_error)?;
        if detail.get("closed").map(js_truthy).unwrap_or(false) {
            return Err(HttpError::conflict("This poll is closed"));
        }
        let allow_add = detail
            .get("allow_add_new_option")
            .map(js_truthy)
            .unwrap_or(false);
        let creator = detail.get("creator").map(val_to_string).unwrap_or_default();
        let own = self.own_id().unwrap_or_default();
        if !allow_add && creator != own {
            return Err(HttpError::forbidden("This poll doesn't take new options"));
        }
        let voted_option_ids: Vec<i64> = detail
            .get("options")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .filter(|o| o.get("voted").map(js_truthy).unwrap_or(false))
                    .map(|o| val_to_i64(o.get("option_id")))
                    .collect()
            })
            .unwrap_or_default();
        client
            .add_poll_options(&AddPollOptionsInput {
                poll_id,
                options: options.to_vec(),
                voted_option_ids,
            })
            .await
            .map_err(proto_to_http_error)?;
        self.refreshed_poll(poll_id).await
    }

    pub async fn lock_poll(&self, poll_id: i64) -> Result<PollView, HttpError> {
        let client = self.api()?;
        let detail = client
            .get_poll_detail(poll_id)
            .await
            .map_err(proto_to_http_error)?;
        let view = self.poll_view_with_names(&detail).await?;
        if !view.can_close {
            return Err(HttpError::forbidden(
                "Only the creator or a group admin can close a poll",
            ));
        }
        client
            .lock_poll(poll_id)
            .await
            .map_err(proto_to_http_error)?;
        self.refreshed_poll(poll_id).await
    }

    async fn refreshed_poll(&self, poll_id: i64) -> Result<PollView, HttpError> {
        if let Ok(mut s) = self.inner.write() {
            if let Some(gid) = s.poll_groups.get(&poll_id).cloned() {
                s.invalidate_group_board(&gid);
            }
        }
        let view = self.get_poll(poll_id).await?;
        self.broadcast_event(json!({ "type": "poll", "pollId": poll_id }));
        Ok(view)
    }

    async fn is_group_admin(&self, group_id: Option<&str>) -> bool {
        let (Some(gid), Some(own_id)) = (group_id, self.own_id()) else {
            return false;
        };
        let Ok(client) = self.api() else {
            return false;
        };
        let Ok(res) = client.get_group_info(&[gid.to_string()]).await else {
            return false;
        };
        let Some(info) = res.get("gridInfoMap").and_then(|m| m.get(gid)) else {
            return false;
        };
        if info.get("creatorId").map(val_to_string).as_deref() == Some(own_id.as_str()) {
            return true;
        }
        info.get("adminIds")
            .and_then(|v| v.as_array())
            .is_some_and(|arr| arr.iter().any(|x| val_to_string(x) == own_id))
    }

    async fn poll_view_with_names(&self, detail: &Value) -> Result<PollView, HttpError> {
        let poll_id = val_to_i64(detail.get("poll_id"));
        let group_id = self
            .inner
            .read()
            .ok()
            .and_then(|s| s.poll_groups.get(&poll_id).cloned());
        let mut names = HashMap::new();
        if let Some(ref gid) = group_id {
            if let Ok(members) = self.group_members(gid).await {
                for m in members {
                    names.insert(m.id, m.name);
                }
            }
        }
        let status = self.get_status();
        if let Some(own_id) = status.own_id.as_deref() {
            names.insert(
                own_id.to_string(),
                status.own_name.unwrap_or_else(|| "You".to_string()),
            );
        }
        let is_admin = self.is_group_admin(group_id.as_deref()).await;
        let proto_view = build_poll_view(
            detail,
            &PollViewContext {
                own_id: status.own_id.as_deref(),
                is_admin,
                now: now_ms(),
                names: Some(&names),
            },
        );
        Ok(convert_poll_view(proto_view))
    }

    // ---- Internal helpers ----

    fn require_message(
        &self,
        kind: ThreadKind,
        thread_id: &str,
        msg_id: &str,
    ) -> Result<(StoredMessage, crate::types::RawRef), HttpError> {
        let msg = self
            .store
            .find_message_in_thread(kind, thread_id, msg_id)
            .ok_or_else(|| HttpError::not_found("Message not found"))?;
        let raw = msg
            .raw
            .as_deref()
            .cloned()
            .ok_or_else(|| HttpError::bad_request("This message is too old to act on"))?;
        Ok((msg, raw))
    }

    fn remember_sticker(&self, d: &Value) -> Option<StickerInfo> {
        let id = val_to_i64(d.get("id"));
        if id <= 0 {
            return None;
        }
        let cat_id = val_to_i64(d.get("cateId").or_else(|| d.get("catId")));
        let sticker_type = val_to_i64(d.get("type")) as i32;
        let info = StickerInfo {
            id,
            cat_id,
            sticker_type,
            url: format!("{STICKER_IMAGE_URL}{id}"),
        };
        if let Ok(mut s) = self.inner.write() {
            if s.stickers.contains_key(&id) {
                s.sticker_order.retain(|&x| x != id);
            }
            s.stickers.insert(id, info.clone());
            s.sticker_order.push_back(id);
            while s.stickers.len() > MAX_STICKERS_CACHE {
                if let Some(oldest) = s.sticker_order.pop_front() {
                    s.stickers.remove(&oldest);
                } else {
                    break;
                }
            }
        }
        Some(info)
    }

    fn is_generation(&self, generation: u64) -> bool {
        self.inner
            .read()
            .map(|s| s.generation == generation)
            .unwrap_or(false)
    }

    fn is_generation_and_client(&self, generation: u64, client: &Arc<dyn ZaloApi>) -> bool {
        self.inner
            .read()
            .map(|s| {
                s.generation == generation
                    && s.client.as_ref().is_some_and(|c| Arc::ptr_eq(c, client))
            })
            .unwrap_or(false)
    }

    fn patch_status(&self, f: impl FnOnce(&mut SessionStatus)) {
        let snapshot = {
            let Ok(mut s) = self.inner.write() else {
                return;
            };
            f(&mut s.status);
            if s.status.state != SessionState::LoggedOut {
                s.status.logged_out_reason = None;
            }
            // `resuming` is derived, never set by the callers (see `SessionInner::sync_resuming`).
            s.sync_resuming();
            s.status.clone()
        };
        self.broadcast_status(&snapshot);
    }

    fn broadcast_status(&self, status: &SessionStatus) {
        self.state_tx.send_replace(status.state);
        self.broadcast_event(json!({
            "type": "status",
            "status": status,
        }));
    }

    fn broadcast_message_updated(&self, msg: &StoredMessage) {
        self.broadcast_event(json!({
            "type": "message_updated",
            "message": self.store.to_public(msg),
        }));
    }

    /// Messages changed together (receipts, reactions): one stays a `message_updated` event, more
    /// go out as `{"type":"messages_updated","messages":[...]}` (up to [`MAX_MESSAGE_BATCH`] each),
    /// in order, each message once with its latest state.
    fn broadcast_messages_updated(&self, changed: Vec<StoredMessage>) {
        let mut latest: Vec<StoredMessage> = Vec::with_capacity(changed.len());
        let mut index: HashMap<String, usize> = HashMap::new();
        for m in changed {
            match index.get(&m.id) {
                Some(&i) => latest[i] = m,
                None => {
                    index.insert(m.id.clone(), latest.len());
                    latest.push(m);
                }
            }
        }
        if let [only] = latest.as_slice() {
            self.broadcast_message_updated(only);
            return;
        }
        for chunk in latest.chunks(MAX_MESSAGE_BATCH) {
            let messages: Vec<Value> = chunk
                .iter()
                .map(|m| serde_json::to_value(self.store.to_public(m)).unwrap_or(Value::Null))
                .collect();
            self.broadcast_event(json!({
                "type": "messages_updated",
                "messages": messages,
            }));
        }
    }

    fn read_credentials(&self) -> Option<Credentials> {
        let text = fs::read_to_string(&self.credentials_file).ok()?;
        serde_json::from_str::<Credentials>(&text).ok()
    }

    async fn write_credentials_async(&self, creds: Credentials) -> std::io::Result<()> {
        let path = self.credentials_file.clone();
        tokio::task::spawn_blocking(move || write_credentials_to(&path, &creds))
            .await
            .map_err(|e| std::io::Error::other(format!("credentials writer task failed: {e}")))?
    }
}

fn write_credentials_to(path: &Path, creds: &Credentials) -> std::io::Result<()> {
    if let Some(parent) = path.parent() {
        create_dir_private(parent)?;
    }
    let tmp = path.with_extension("json.tmp");
    let payload = serde_json::to_vec(creds)
        .map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidData, e))?;
    let mut opts = OpenOptions::new();
    opts.create(true).write(true).truncate(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        opts.mode(0o600);
    }
    let mut f = opts.open(&tmp)?;
    f.write_all(&payload)?;
    f.sync_all()?;
    drop(f);
    fs::rename(&tmp, path)
}

/// Hooks for tests (`testing` feature): skip the login and drive the listener loop directly.
#[cfg(any(test, feature = "testing"))]
impl ZaloSession {
    /// Makes `api` the signed-in client without logging in: state `ready`, own id from the API.
    /// Starts no listener and loads no contacts.
    pub fn testing_attach(&self, api: Arc<dyn ZaloApi>) {
        let own_id = api.own_id();
        self.store.set_own_id(Some(own_id.clone()));
        if let Ok(mut s) = self.inner.write() {
            s.client = Some(api);
        }
        self.patch_status(|st| {
            st.state = SessionState::Ready;
            st.own_id = Some(own_id);
        });
    }

    /// Starts the listener on the attached API, as a completed login does.
    pub fn testing_start_listener(self: &Arc<Self>) -> Result<(), HttpError> {
        let (client, generation) = {
            let s = self
                .inner
                .read()
                .map_err(|_| HttpError::internal("Session lock poisoned"))?;
            let client = s
                .client
                .as_ref()
                .map(Arc::clone)
                .ok_or_else(|| HttpError::conflict("Not logged in"))?;
            (client, s.generation)
        };
        self.start_listener(client, generation)
            .map_err(proto_to_http_error)
    }

    /// Runs one event through the handler the listener loop uses, and waits for it.
    pub async fn testing_dispatch(self: &Arc<Self>, event: WsEvent) {
        struct Noop;
        impl ListenerControl for Noop {
            fn request_old_messages(&self, _: ThreadType, _: Option<String>) {}
            fn request_old_reactions(&self, _: ThreadType) {}
            fn stop(&self) {}
        }
        let (client, handle, generation) = {
            let Ok(s) = self.inner.read() else { return };
            let Some(client) = s.client.as_ref().map(Arc::clone) else {
                return;
            };
            let handle = s
                .listener_handle
                .as_ref()
                .map(Arc::clone)
                .unwrap_or_else(|| Arc::new(Noop) as Arc<dyn ListenerControl>);
            (client, handle, s.generation)
        };
        self.handle_ws_event(event, &client, &handle, generation).await;
    }
}

fn convert_poll_view(v: zalo_proto::PollView) -> PollView {
    PollView {
        poll_id: v.poll_id,
        question: v.question,
        creator_id: v.creator_id,
        creator_name: v.creator_name,
        closed: v.closed,
        expired: v.expired,
        expires_at: v.expires_at,
        created_at: v.created_at,
        allow_multiple: v.allow_multiple,
        allow_add_options: v.allow_add_options,
        anonymous: v.anonymous,
        results_hidden: v.results_hidden,
        total_votes: v.total_votes as usize,
        voter_count: v.voter_count,
        my_votes: v.my_votes,
        can_vote: v.can_vote,
        can_add_options: v.can_add_options,
        can_close: v.can_close,
        options: v
            .options
            .into_iter()
            .map(|o| PollOptionView {
                id: o.id,
                text: o.text,
                votes: o.votes as usize,
                voted: o.voted,
                voters: o
                    .voters
                    .into_iter()
                    .map(|vt| PollVoter {
                        id: vt.id,
                        name: vt.name,
                    })
                    .collect(),
            })
            .collect(),
    }
}

fn is_transient_proto_error(err: &ProtoError) -> bool {
    match err {
        ProtoError::Http(_) | ProtoError::Io(_) | ProtoError::WebSocket(_) => true,
        ProtoError::HttpStatus { status, .. } => is_transient_http_status(*status),
        // `login_cookie` reports a bad HTTP status as `Login(status, ..)`.
        ProtoError::Login(code, _) => is_transient_http_status(*code),
        _ => false,
    }
}

fn is_transient_http_status(status: impl TryInto<u16>) -> bool {
    matches!(status.try_into(), Ok(s) if s >= 500 || s == 408 || s == 429)
}

/// Result of re-checking the saved session with a fresh login (see `verify_saved_session`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum SessionCheck {
    Valid,
    /// Zalo answered and refused the session (error code / 401 / 403): it is gone.
    Rejected,
    /// No credentials, or no clear answer (offline, 5xx, unreadable reply).
    Unknown,
}

/// True only for a clear Zalo "this session is not valid" answer: an error code from the login
/// endpoints, a Zalo API error, or HTTP 401/403. Network failures, 5xx/408/429 and undecodable
/// replies are not, so a plain connection drop never logs the user out.
fn is_session_rejected(err: &ProtoError) -> bool {
    match err {
        ProtoError::Login(code, _) => !is_transient_http_status(*code),
        ProtoError::Api { .. } => true,
        ProtoError::HttpStatus { status, .. } => *status == 401 || *status == 403,
        _ => false,
    }
}

fn describe_proto_error(err: &ProtoError) -> String {
    match err {
        ProtoError::Http(e) => describe_network_error(e, e.is_timeout(), e.is_connect()),
        ProtoError::Io(e) => describe_network_error(e, e.kind() == std::io::ErrorKind::TimedOut, false),
        other => other.to_string(),
    }
}

/// A short, human-readable reason for a failed request, like `describeError` in `src/session.ts`:
/// an unresolvable host is "no internet connection", a refused or reset connection is
/// "connection refused", and a timeout is "connection timed out". Looks through the whole source
/// chain, since the cause is usually an `io::Error` several layers down.
fn describe_network_error(
    err: &(dyn std::error::Error + 'static),
    timed_out: bool,
    connect_failed: bool,
) -> String {
    let (mut timeout, mut refused, mut dns) = (timed_out, false, false);
    let mut cur: Option<&(dyn std::error::Error + 'static)> = Some(err);
    while let Some(e) = cur {
        if let Some(io) = e.downcast_ref::<std::io::Error>() {
            match io.kind() {
                std::io::ErrorKind::ConnectionRefused | std::io::ErrorKind::ConnectionReset => {
                    refused = true
                }
                std::io::ErrorKind::TimedOut => timeout = true,
                _ => {}
            }
        }
        let text = e.to_string().to_lowercase();
        if ["dns error", "failed to lookup address", "name or service not known", "no address associated", "temporary failure in name resolution"]
            .iter()
            .any(|needle| text.contains(needle))
        {
            dns = true;
        }
        cur = e.source();
    }
    if timeout {
        "connection timed out".to_string()
    } else if dns {
        "no internet connection".to_string()
    } else if refused {
        "connection refused".to_string()
    } else if connect_failed {
        "no internet connection".to_string()
    } else {
        err.to_string()
    }
}

fn proto_to_http_error(err: ProtoError) -> HttpError {
    match err {
        ProtoError::InvalidArg(m) => HttpError::bad_request(m),
        ProtoError::Api { message, .. } => HttpError::new(502, message),
        other => HttpError::new(502, other.to_string()),
    }
}

fn is_plain_numeric_id(id: &str) -> bool {
    !id.is_empty() && id.len() <= 11 && id.bytes().all(|b| b.is_ascii_digit())
}

/// Whether a raw incoming message proves its 1:1 sender is an Official Account: it arrived via
/// `pageMsgs` (marked `isPage` by the listener), or it is an OA-only card type from the peer.
fn is_official_account_message(data: &Value, msg_type: &str, is_self: bool) -> bool {
    if data.get("isPage").and_then(Value::as_bool) == Some(true) {
        return true;
    }
    !is_self && matches!(msg_type, "chat.webcontent" | "chat.webcontent.v2")
}

/// Whether a Zalo `getUserInfo` profile describes an Official Account: a non-empty `oaInfo`
/// object, or an explicit `isOA` flag.
fn profile_is_official_account(prof: &Value) -> bool {
    let truthy = |v: Option<&Value>| match v {
        Some(Value::Bool(b)) => *b,
        Some(Value::Number(n)) => n.as_i64().is_some_and(|n| n != 0),
        Some(Value::Object(o)) => !o.is_empty(),
        _ => false,
    };
    truthy(prof.get("oaInfo")) || truthy(prof.get("isOA")) || truthy(prof.get("is_oa"))
}

fn non_empty_str(v: Option<&Value>) -> Option<String> {
    match v {
        Some(Value::String(s)) if !s.is_empty() => Some(s.clone()),
        _ => None,
    }
}

fn val_to_string(v: &Value) -> String {
    match v {
        Value::String(s) => s.clone(),
        Value::Number(n) => n.to_string(),
        Value::Bool(b) => b.to_string(),
        _ => String::new(),
    }
}

fn val_to_i64(v: Option<&Value>) -> i64 {
    match v {
        Some(Value::Number(n)) => n
            .as_i64()
            .or_else(|| n.as_u64().map(|u| u as i64))
            .or_else(|| n.as_f64().filter(|f| f.is_finite()).map(|f| f as i64))
            .unwrap_or(0),
        Some(Value::String(s)) => s
            .trim()
            .parse::<f64>()
            .ok()
            .filter(|f| f.is_finite())
            .map(|f| f as i64)
            .unwrap_or(0),
        _ => 0,
    }
}

fn js_truthy(v: &Value) -> bool {
    match v {
        Value::Null => false,
        Value::Bool(b) => *b,
        Value::Number(n) => n.as_f64().map(|f| f != 0.0 && !f.is_nan()).unwrap_or(false),
        Value::String(s) => !s.is_empty(),
        Value::Array(_) | Value::Object(_) => true,
    }
}

fn extract_uids_excluding(v: Option<&Value>, exclude: Option<&str>) -> Vec<String> {
    v.and_then(|x| x.as_array())
        .map(|arr| {
            arr.iter()
                .map(val_to_string)
                .filter(|s| !s.is_empty() && exclude != Some(s.as_str()))
                .collect()
        })
        .unwrap_or_default()
}

fn extract_group_member_ids(info: &Value) -> HashSet<String> {
    let mut ids = HashSet::new();
    if let Some(arr) = info.get("currentMems").and_then(|v| v.as_array()) {
        for m in arr {
            let id = m.get("id").map(val_to_string).unwrap_or_default();
            if !id.is_empty() {
                ids.insert(id);
            }
        }
    }
    for key in ["memVerList", "memberIds"] {
        if let Some(arr) = info.get(key).and_then(|v| v.as_array()) {
            for item in arr {
                let raw = val_to_string(item);
                let clean = raw.split('_').next().unwrap_or(&raw);
                if !clean.is_empty() {
                    ids.insert(clean.to_string());
                }
            }
        }
    }
    ids
}

fn parse_group_link_info(res: &Value, default_enabled_if_link: bool) -> GroupLinkInfo {
    let link = non_empty_str(res.get("link"));
    let enabled = match res.get("enabled") {
        Some(v) => js_truthy(v),
        None => default_enabled_if_link && link.is_some(),
    };
    let expiration_date = res
        .get("expiration_date")
        .or_else(|| res.get("expirationDate"))
        .and_then(|v| {
            let n = val_to_i64(Some(v));
            if n > 0 { Some(n) } else { None }
        });
    GroupLinkInfo {
        link,
        enabled,
        expiration_date,
    }
}

fn extract_board_title(detail: &Value) -> Option<String> {
    let parsed_params = match detail.get("params") {
        Some(Value::String(s)) => serde_json::from_str::<Value>(s).ok(),
        Some(other @ Value::Object(_)) => Some(other.clone()),
        _ => None,
    };
    if let Some(ref p) = parsed_params {
        if let Some(t) = non_empty_str(p.get("title"))
            .or_else(|| non_empty_str(p.get("content")))
            .or_else(|| non_empty_str(p.get("msg")))
        {
            return Some(t);
        }
    }
    non_empty_str(detail.get("title"))
        .or_else(|| non_empty_str(detail.get("question")))
        .or_else(|| non_empty_str(detail.get("content")))
}

fn parse_board_item(item: &Value) -> Option<BoardItem> {
    let board_type = val_to_i64(item.get("boardType"));
    let data = item.get("data").unwrap_or(item);
    let kind = match board_type {
        1 => "note",
        2 => "pinned_message",
        3 => "poll",
        _ => "other",
    };
    let id = data
        .get("id")
        .or_else(|| data.get("poll_id"))
        .map(val_to_string)
        .unwrap_or_default();
    let title = extract_board_title(data).unwrap_or_default();
    let creator_id = data
        .get("creatorId")
        .or_else(|| data.get("creator"))
        .map(val_to_string)
        .unwrap_or_default();
    let create_time = val_to_i64(
        data.get("createTime")
            .or_else(|| data.get("created_time")),
    );
    let pinned = if board_type == 2 {
        true
    } else {
        data.get("pinAct")
            .or_else(|| data.get("isPinned"))
            .or_else(|| data.get("pinned"))
            .map(js_truthy)
            .unwrap_or(false)
    };
    if id.is_empty() && title.is_empty() {
        return None;
    }
    Some(BoardItem {
        id,
        kind: kind.to_string(),
        title,
        creator_id,
        create_time,
        pinned,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn official_account_detection_signals() {
        use serde_json::json;
        assert!(is_official_account_message(&json!({"isPage": true}), "webchat", false));
        assert!(is_official_account_message(&json!({}), "chat.webcontent", false));
        assert!(!is_official_account_message(&json!({}), "chat.webcontent", true));
        assert!(!is_official_account_message(&json!({}), "webchat", false));
        assert!(profile_is_official_account(&json!({"oaInfo": {"oaId": "1"}})));
        assert!(profile_is_official_account(&json!({"isOA": 1})));
        assert!(!profile_is_official_account(&json!({"oaInfo": null, "isOA": 0})));
        assert!(!profile_is_official_account(&json!({"displayName": "A"})));
    }

    #[test]
    fn mute_until_values_are_sensible() {
        let now = now_ms();
        let one_h = mute_until(MuteOption::OneHour);
        assert!(one_h >= now + 3_599_000 && one_h <= now + 3_601_000);
        assert_eq!(mute_until(MuteOption::Forever), -1);
        let eight_am = mute_until(MuteOption::Until8Am);
        assert!(eight_am > now && eight_am <= now + 24 * 3_600_000 + 60_000);
    }

    #[test]
    fn presence_suppresses_notifications_for_open_thread() {
        let dir = std::env::temp_dir().join(format!("zalo-sess-test-{:016x}", rand::random::<u64>()));
        let store = ChatStore::in_memory();
        let session = ZaloSession::new(store, dir.clone(), true);

        let msg = ChatMessage {
            id: "1".into(),
            cli_msg_id: "1".into(),
            thread_id: "u1".into(),
            thread_kind: ThreadKind::User,
            from_id: "u1".into(),
            from_name: "Alice".into(),
            is_self: false,
            ts: now_ms(),
            msg_type: "webchat".into(),
            text: "hi".into(),
            attachment: None,
            quote: None,
            mentions: vec![],
            recalled: false,
            recalled_text: None,
            recalled_attachment: None,
            reactions: vec![],
            mentions_me: false,
            status: None,
            seen_count: None,
            otp: None,
        };

        assert!(session.should_notify(&msg, false));
        assert!(!session.should_notify(&msg, true));

        session.set_presence(Some(ThreadKind::User), Some("u1"));
        assert!(!session.should_notify(&msg, false));

        session.set_presence(None, None);
        assert!(session.should_notify(&msg, false));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn muted_only_flags_just_the_mute() {
        let dir = std::env::temp_dir().join(format!("zalo-sess-test-{:016x}", rand::random::<u64>()));
        let store = ChatStore::in_memory();
        let session = ZaloSession::new(store.clone(), dir.clone(), true);
        let now = now_ms();
        let mut msg = ChatMessage {
            id: "1".into(),
            cli_msg_id: "1".into(),
            thread_id: "u1".into(),
            thread_kind: ThreadKind::User,
            from_id: "u1".into(),
            from_name: "Alice".into(),
            is_self: false,
            ts: now,
            msg_type: "webchat".into(),
            text: "hi".into(),
            attachment: None,
            quote: None,
            mentions: vec![],
            recalled: false,
            reactions: vec![],
            mentions_me: false,
            status: None,
            seen_count: None,
            otp: None,
            recalled_text: None,
            recalled_attachment: None,
        };
        // Not muted: it notifies, so there is nothing to flag.
        assert!(!session.muted_only_at(&msg, false, now));
        store.set_muted(ThreadKind::User, "u1", Some(-1));
        assert!(!session.should_notify_at(&msg, false, now));
        assert!(session.muted_only_at(&msg, false, now));
        // Old history, own messages and the open chat stay quiet even when muted.
        assert!(!session.muted_only_at(&msg, true, now));
        session.set_presence(Some(ThreadKind::User), Some("u1"));
        assert!(!session.muted_only_at(&msg, false, now));
        session.set_presence(None, None);
        msg.is_self = true;
        assert!(!session.muted_only_at(&msg, false, now));

        let _ = fs::remove_dir_all(&dir);
    }
}

pub mod labels;

#[cfg(test)]
mod reconnect_tests;
#[cfg(test)]
mod session_tests;
#[cfg(test)]
mod login_tests;
#[cfg(test)]
mod features_tests;
#[cfg(test)]
mod replay_tests;
#[cfg(test)]
mod test_support;
