// The Zalo core for iOS (rust/zalo-ios), linked into the app as a static library.
//
// Everything here blocks the calling thread and may be called from any thread, so the app calls it from background
// threads (ios/Zaloo/Core/RustCore.swift). Strings are UTF-8 and NUL-terminated.

#ifndef ZALO_IOS_H
#define ZALO_IOS_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/// Bytes owned by the core. Give every one back with `zalo_bytes_free`, exactly once. `ptr` is NULL when `len` is 0.
typedef struct ZaloBytes {
    uint8_t *_Nullable ptr;
    size_t len;
} ZaloBytes;

void zalo_bytes_free(ZaloBytes bytes);

/// Starts the core with its files in `data_dir`; does nothing when it already runs. `log_file` may be empty (no log).
/// Returns 0, or 1 when it could not start (the reason is in the log).
int32_t zalo_core_start(const char *_Nonnull data_dir, const char *_Nonnull log_file);

/// Stops the core and saves everything. `zalo_core_start` works again afterwards.
void zalo_core_stop(void);

/// Runs one API request ("GET", "/api/threads?..."). Returns its HTTP status with the answer in `out`, or 0 when the
/// call itself failed (core not running, bad arguments), with the reason as text in `out`.
int32_t zalo_core_request(const char *_Nonnull method, const char *_Nonnull path_and_query,
                          const uint8_t *_Nullable body, size_t body_len, ZaloBytes *_Nonnull out);

/// Opens an event subscription. Returns its handle, or 0 when the core is not running.
int64_t zalo_events_open(void);

/// Waits up to `timeout_ms` for the next event. Returns 1 with its JSON in `out`, 0 on timeout, or -1 once the
/// subscription is over (closed, or the core stopped).
int32_t zalo_events_next(int64_t handle, int64_t timeout_ms, ZaloBytes *_Nonnull out);

/// Ends a subscription; a waiting `zalo_events_next` returns -1.
void zalo_events_close(int64_t handle);

#ifdef __cplusplus
}
#endif

#endif
