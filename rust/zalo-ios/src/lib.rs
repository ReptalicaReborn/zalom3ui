//! iOS bridge (`libzalo_ios.a`): the Zalo core running in-process, called by the Swift app through
//! the C functions declared in `include/zalo_ios.h`.
//!
//! The counterpart of `zalo-android`: no socket, port or token, and Rust never calls into Swift. The
//! app makes blocking calls from its own background threads:
//! - [`zalo_core_start`] (idempotent) and [`zalo_core_stop`];
//! - [`zalo_core_request`]: one request through the in-process router;
//! - [`zalo_events_open`] / [`zalo_events_next`] / [`zalo_events_close`]: the `/ws` event stream.
//!
//! Nothing panics across the C boundary: every entry point catches panics and turns errors into
//! return values.

use std::collections::HashMap;
use std::ffi::{c_char, CStr};
use std::io::{self, Write};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::PathBuf;
use std::ptr;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard, Once};
use std::time::Duration;

use tokio::runtime::Runtime;
use tracing::{error, info, Level};
use zalo_server::embedded::{Body, EmbeddedConfig, EmbeddedCore, EmbeddedEvents, EventPoll};
use zalo_server::log::RotatingFileLogger;

/// Longest wait one [`zalo_events_next`] call may make.
const MAX_WAIT_MS: i64 = 60_000;

const EVENT_READY: i32 = 1;
const EVENT_TIMEOUT: i32 = 0;
const EVENT_CLOSED: i32 = -1;

// ---- Logging ----

static LOGGER_INIT: Once = Once::new();
static LOG_FILE: Mutex<Option<Arc<RotatingFileLogger>>> = Mutex::new(None);

/// Writes each log line to the log file of the running core, and to stderr for Xcode's console.
struct LogWriter;

impl Write for LogWriter {
    fn write(&mut self, line: &[u8]) -> io::Result<usize> {
        if let Some(file) = lock(&LOG_FILE).as_ref() {
            file.write_raw(line);
        }
        let _ = io::stderr().write_all(line);
        Ok(line.len())
    }

    fn flush(&mut self) -> io::Result<()> {
        Ok(())
    }
}

fn init_logging() {
    LOGGER_INIT.call_once(|| {
        let _ = tracing_subscriber::fmt()
            .with_max_level(Level::INFO)
            .with_ansi(false)
            .with_writer(|| LogWriter)
            .try_init();
    });
}

// ---- Process-wide state ----

/// The running core and the runtime that drives it. A new runtime per start, so a restart in the
/// same process begins with no leftover tasks.
#[derive(Clone)]
struct Running {
    rt: Arc<Runtime>,
    core: Arc<EmbeddedCore>,
}

/// An event subscription together with the runtime it waits on (which it keeps alive).
struct Subscription {
    rt: Arc<Runtime>,
    events: EmbeddedEvents,
}

static RUNNING: Mutex<Option<Running>> = Mutex::new(None);
static SUBSCRIPTIONS: Mutex<Option<HashMap<i64, Arc<Subscription>>>> = Mutex::new(None);
static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);

fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

fn running() -> Option<Running> {
    lock(&RUNNING).clone()
}

/// Runs `f`, returning `default` if it panics.
fn guard<R>(default: R, f: impl FnOnce() -> R) -> R {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or_else(|_| {
        error!("Panic caught at the C boundary");
        default
    })
}

// ---- Bytes and strings ----

/// Bytes handed to Swift, see `ZaloBytes` in the header.
#[repr(C)]
pub struct ZaloBytes {
    ptr: *mut u8,
    len: usize,
}

impl ZaloBytes {
    const EMPTY: Self = Self {
        ptr: ptr::null_mut(),
        len: 0,
    };

    fn new(data: Vec<u8>) -> Self {
        if data.is_empty() {
            return Self::EMPTY;
        }
        let data = data.into_boxed_slice();
        let len = data.len();
        Self {
            ptr: Box::into_raw(data).cast::<u8>(),
            len,
        }
    }
}

/// # Safety
/// `bytes` must come from this library and must not be used or freed again.
#[no_mangle]
pub unsafe extern "C" fn zalo_bytes_free(bytes: ZaloBytes) {
    if !bytes.ptr.is_null() {
        // SAFETY: `ptr` and `len` are the boxed slice `ZaloBytes::new` gave away.
        drop(unsafe { Box::from_raw(ptr::slice_from_raw_parts_mut(bytes.ptr, bytes.len)) });
    }
}

/// # Safety
/// `s` must be null or a NUL-terminated string that outlives the call.
unsafe fn read_str<'a>(s: *const c_char, what: &str) -> Result<&'a str, String> {
    if s.is_null() {
        return Err(format!("{what} is null"));
    }
    // SAFETY: not null, and NUL-terminated by this function's contract.
    unsafe { CStr::from_ptr(s) }
        .to_str()
        .map_err(|_| format!("{what} is not UTF-8"))
}

/// # Safety
/// `out` must be null or point to a writable `ZaloBytes`.
unsafe fn write_out(out: *mut ZaloBytes, data: Vec<u8>) {
    if !out.is_null() {
        // SAFETY: writable by this function's contract; `write` does not read the old value.
        unsafe { out.write(ZaloBytes::new(data)) };
    }
}

// ---- Start and stop ----

fn start_core(data_dir: &str, log_file: &str) -> Result<(), String> {
    let mut running = lock(&RUNNING);
    if running.is_some() {
        return Ok(());
    }
    let log_file = log_file.trim();
    *lock(&LOG_FILE) =
        (!log_file.is_empty()).then(|| Arc::new(RotatingFileLogger::new(PathBuf::from(log_file))));
    init_logging();

    if data_dir.trim().is_empty() {
        return Err("data_dir must not be empty".to_string());
    }
    let rt = tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .max_blocking_threads(8)
        .thread_stack_size(512 * 1024)
        .enable_all()
        .thread_name("zalocore")
        .build()
        .map(Arc::new)
        .map_err(|e| format!("Failed to build the Tokio runtime: {e}"))?;
    let config = EmbeddedConfig {
        data_dir: PathBuf::from(data_dir),
        read_receipts: true,
    };
    let core = Arc::new(rt.block_on(async move { EmbeddedCore::start(config) }));
    *running = Some(Running { rt, core });
    info!("Zalỏ core started");
    Ok(())
}

fn stop_core() {
    let Some(r) = lock(&RUNNING).take() else {
        return;
    };
    for sub in lock(&SUBSCRIPTIONS).take().unwrap_or_default().values() {
        sub.events.close();
    }
    {
        let _enter = r.rt.enter();
        r.core.shutdown();
    }
    drop(r.core);
    // A call still in flight keeps the runtime until it returns; it then drops it.
    if let Ok(rt) = Arc::try_unwrap(r.rt) {
        rt.shutdown_timeout(Duration::from_secs(2));
    }
    info!("Zalỏ core stopped");
}

/// # Safety
/// `data_dir` and `log_file` must be NUL-terminated strings.
#[no_mangle]
pub unsafe extern "C" fn zalo_core_start(data_dir: *const c_char, log_file: *const c_char) -> i32 {
    guard(1, || {
        // SAFETY: by this function's contract.
        let args = unsafe { (read_str(data_dir, "data_dir"), read_str(log_file, "log_file")) };
        let started = match args {
            (Ok(dir), Ok(log)) => start_core(dir, log),
            (Err(e), _) | (_, Err(e)) => Err(e),
        };
        match started {
            Ok(()) => 0,
            Err(e) => {
                error!("{e}");
                1
            }
        }
    })
}

#[no_mangle]
pub extern "C" fn zalo_core_stop() {
    guard((), stop_core)
}

// ---- Requests ----

fn run_request(method: &str, path_and_query: &str, body: Vec<u8>) -> Result<(u16, Vec<u8>), String> {
    let r = running().ok_or("The Zalo core is not running")?;
    // No content type: the API only looks at it for multipart uploads, which the app never sends.
    let res = r
        .rt
        .block_on(r.core.request(method, path_and_query, None, Body::from(body)))?;
    Ok((res.status, Vec::from(res.body)))
}

/// # Safety
/// `method` and `path_and_query` must be NUL-terminated strings, `body` must be null or hold
/// `body_len` bytes, and `out` must be writable.
#[no_mangle]
pub unsafe extern "C" fn zalo_core_request(
    method: *const c_char,
    path_and_query: *const c_char,
    body: *const u8,
    body_len: usize,
    out: *mut ZaloBytes,
) -> i32 {
    // Set first, so a panic below still leaves something Swift can free.
    // SAFETY: by this function's contract.
    unsafe { write_out(out, Vec::new()) };
    let result = guard(Err("Native error".to_string()), || {
        // SAFETY: by this function's contract.
        let method = unsafe { read_str(method, "method") }?;
        // SAFETY: by this function's contract.
        let path = unsafe { read_str(path_and_query, "path_and_query") }?;
        let body = if body.is_null() || body_len == 0 {
            Vec::new()
        } else {
            // SAFETY: `body` holds `body_len` bytes by this function's contract.
            unsafe { std::slice::from_raw_parts(body, body_len) }.to_vec()
        };
        run_request(method, path, body)
    });
    let (status, data) = match result {
        Ok((status, data)) => (i32::from(status), data),
        Err(message) => (0, message.into_bytes()),
    };
    // SAFETY: by this function's contract; the value written above was empty, so nothing leaks.
    unsafe { write_out(out, data) };
    status
}

// ---- Events ----

#[no_mangle]
pub extern "C" fn zalo_events_open() -> i64 {
    guard(0, || {
        let Some(r) = running() else {
            return 0;
        };
        let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
        let sub = Subscription {
            events: r.core.events(),
            rt: r.rt,
        };
        lock(&SUBSCRIPTIONS)
            .get_or_insert_with(HashMap::new)
            .insert(handle, Arc::new(sub));
        handle
    })
}

fn next_event(handle: i64, timeout_ms: i64) -> EventPoll {
    let sub = lock(&SUBSCRIPTIONS)
        .as_ref()
        .and_then(|m| m.get(&handle).cloned());
    match sub {
        Some(sub) => {
            let timeout = Duration::from_millis(timeout_ms.clamp(0, MAX_WAIT_MS) as u64);
            sub.rt.block_on(sub.events.next(timeout))
        }
        None => EventPoll::Closed,
    }
}

/// # Safety
/// `out` must be writable.
#[no_mangle]
pub unsafe extern "C" fn zalo_events_next(handle: i64, timeout_ms: i64, out: *mut ZaloBytes) -> i32 {
    let (result, data) = match guard(EventPoll::Closed, || next_event(handle, timeout_ms)) {
        EventPoll::Event(text) => (EVENT_READY, text.into_bytes()),
        EventPoll::Timeout => (EVENT_TIMEOUT, Vec::new()),
        EventPoll::Closed => (EVENT_CLOSED, Vec::new()),
    };
    // SAFETY: by this function's contract.
    unsafe { write_out(out, data) };
    result
}

#[no_mangle]
pub extern "C" fn zalo_events_close(handle: i64) {
    guard((), || {
        let sub = lock(&SUBSCRIPTIONS)
            .as_mut()
            .and_then(|m| m.remove(&handle));
        if let Some(sub) = sub {
            sub.events.close();
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::ffi::CString;

    fn take(bytes: ZaloBytes) -> String {
        let text = if bytes.ptr.is_null() {
            String::new()
        } else {
            // SAFETY: the bytes come from this library.
            let data = unsafe { std::slice::from_raw_parts(bytes.ptr, bytes.len) };
            String::from_utf8(data.to_vec()).unwrap()
        };
        // SAFETY: freed once, right here.
        unsafe { zalo_bytes_free(bytes) };
        text
    }

    fn request(method: &str, path: &str, body: &str) -> (i32, String) {
        let (method, path) = (CString::new(method).unwrap(), CString::new(path).unwrap());
        let mut out = ZaloBytes::EMPTY;
        // SAFETY: all pointers are valid for the call.
        let status = unsafe {
            zalo_core_request(method.as_ptr(), path.as_ptr(), body.as_ptr(), body.len(), &mut out)
        };
        (status, take(out))
    }

    fn next(handle: i64, timeout_ms: i64) -> (i32, String) {
        let mut out = ZaloBytes::EMPTY;
        // SAFETY: `out` is writable.
        let result = unsafe { zalo_events_next(handle, timeout_ms, &mut out) };
        (result, take(out))
    }

    /// One test, because the core is process-wide state.
    #[test]
    fn the_core_answers_streams_and_restarts_through_the_c_functions() {
        let dir = std::env::temp_dir().join(format!("zalo-ios-test-{}", std::process::id()));
        let data_dir = CString::new(dir.join("data").to_str().unwrap()).unwrap();
        let log_path = dir.join("core.log");
        let log_file = CString::new(log_path.to_str().unwrap()).unwrap();
        // SAFETY: both are NUL-terminated.
        let start = || unsafe { zalo_core_start(data_dir.as_ptr(), log_file.as_ptr()) };

        // Before start: failure values, never a crash.
        assert_eq!(request("GET", "/api/status", "").0, 0);
        assert_eq!(zalo_events_open(), 0);
        assert_eq!(next(42, 0).0, EVENT_CLOSED);
        // SAFETY: null strings are allowed to fail.
        assert_eq!(unsafe { zalo_core_start(ptr::null(), ptr::null()) }, 1);

        for _ in 0..2 {
            assert_eq!(start(), 0);
            assert_eq!(start(), 0, "start is idempotent");

            let (status, body) = request("GET", "/api/status", "");
            assert_eq!(status, 200);
            assert!(body.contains("\"logged_out\""), "{body}");

            // A JSON body goes through, and HTTP errors keep their status and message.
            let (status, body) = request("PUT", "/api/prefs", r#"{"sendTyping":false}"#);
            assert_eq!(status, 200);
            assert!(body.contains("\"sendTyping\":false"), "{body}");
            let (status, body) = request("POST", "/api/threads/user/1/messages", "{}");
            assert_eq!(status, 400);
            assert!(body.contains("text is required"), "{body}");
            assert_eq!(request("GET", "not a path", "").0, 0);

            let events = zalo_events_open();
            assert!(events > 0);
            let (result, text) = next(events, 1_000);
            assert_eq!(result, EVENT_READY);
            assert!(text.contains("\"status\""), "{text}");
            assert_eq!(next(events, 10).0, EVENT_TIMEOUT);

            let closed = zalo_events_open();
            zalo_events_close(closed);
            assert_eq!(next(closed, 1_000).0, EVENT_CLOSED);

            zalo_core_stop();
            assert_eq!(next(events, 1_000).0, EVENT_CLOSED);
            assert_eq!(request("GET", "/api/status", "").0, 0);
        }

        let log = std::fs::read_to_string(&log_path).unwrap();
        assert!(log.contains("core started"), "{log}");
        let _ = std::fs::remove_dir_all(&dir);
    }
}
