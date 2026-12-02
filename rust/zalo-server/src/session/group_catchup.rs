//! Group catch-up after time offline.
//!
//! On every connect the session asks Zalo to replay what it missed (see `replay.rs`). For groups
//! that replay is one answer for all of them, and Zalo cuts it off, so a busy group can come back
//! with only its newest messages and a hole before them. Unlike 1:1 chats, groups also have a
//! history endpoint (`/api/group/history`, the newest [`GROUP_HISTORY_COUNT`] messages), so after a
//! connect the session fetches it, in the background and one group at a time, for:
//!
//! * each group in a replayed batch whose newest stored message (before the batch) is older than
//!   the oldest message of the batch: the replay starts after what we had of that group, so
//!   messages in between may be missing (a group we had nothing of counts too), and
//! * when the group replay as a whole does not reach back to the newest group message we had, the
//!   groups most recently active before the connect: their missed messages may have been cut off
//!   the replay entirely.
//!
//! At most [`MAX_CATCHUP_GROUPS`] groups per connect. A connect also forgets which groups had their
//! history fetched, so opening a group fetches it once more (see `ZaloSession::get_messages`); a
//! group fetched by the catch-up is not fetched again when opened during the same connect.

use std::collections::{HashSet, VecDeque};
use std::sync::Arc;
use std::time::Duration;

use tracing::warn;

use super::ZaloSession;
use crate::types::ThreadKind;

/// Wait between `Connected` (or the first queued group) and the first fetch, so the replay and
/// its pages land first.
pub(super) const CATCHUP_SETTLE: Duration = Duration::from_secs(3);
/// Pause between two history fetches.
pub(super) const CATCHUP_SPACING: Duration = Duration::from_millis(250);
/// Most groups the catch-up fetches per connect.
pub(super) const MAX_CATCHUP_GROUPS: usize = 30;
/// Groups most recently active before the connect, checked when the group replay was cut off.
pub(super) const RECENT_GROUPS_CHECKED: usize = 10;
/// Messages asked for per group (the same as opening a group asks for).
pub(super) const GROUP_HISTORY_COUNT: u32 = 50;

/// The catch-up of the current connect.
#[derive(Debug, Default)]
pub(super) struct GroupCatchup {
    /// Bumped on every connect; a worker from an older connect stops.
    connect: u64,
    /// Groups queued (or already fetched) this connect.
    queued: HashSet<String>,
    queue: VecDeque<String>,
    worker_running: bool,
    /// The groups most recently active before this connect's replay, newest first.
    recent_before: Vec<String>,
}

/// Groups of one replayed batch that may have a hole before it: those whose newest stored message
/// (before the batch) is older than the batch's oldest message, or that had nothing stored.
/// `before` holds each group of the batch with that newest stored timestamp, in batch order.
pub(super) fn groups_with_possible_gap(
    before: Vec<(String, Option<i64>)>,
    batch_oldest_ts: Option<i64>,
) -> Vec<String> {
    let Some(oldest) = batch_oldest_ts else {
        return Vec::new();
    };
    before
        .into_iter()
        .filter(|(_, newest)| newest.is_none_or(|ts| ts < oldest))
        .map(|(id, _)| id)
        .collect()
}

impl ZaloSession {
    /// A new connect: forget the last connect's catch-up and history fetches, note the groups most
    /// recently active before the replay, and once the replay has had time to land, queue them if
    /// it did not reach back to what we had.
    pub(super) fn begin_group_catchup(self: &Arc<Self>, generation: u64) {
        let recent = self.store.recent_groups(RECENT_GROUPS_CHECKED);
        let connect = {
            let Ok(mut s) = self.inner.write() else {
                return;
            };
            s.group_history_fetched.clear();
            let c = &mut s.catchup;
            c.connect += 1;
            c.queued.clear();
            c.queue.clear();
            c.worker_running = false;
            c.recent_before = recent;
            c.connect
        };
        let session = Arc::clone(self);
        tokio::spawn(async move {
            tokio::time::sleep(CATCHUP_SETTLE).await;
            if session.replay.reaches_back(ThreadKind::Group) != Some(false) {
                return;
            }
            let recent = {
                let Ok(s) = session.inner.read() else {
                    return;
                };
                if s.generation != generation || s.catchup.connect != connect {
                    return;
                }
                s.catchup.recent_before.clone()
            };
            session.queue_group_catchup(recent, generation);
        });
    }

    /// Queues groups for a history fetch this connect and starts the worker if it is idle.
    pub(super) fn queue_group_catchup(
        self: &Arc<Self>,
        groups: impl IntoIterator<Item = String>,
        generation: u64,
    ) {
        let start = {
            let Ok(mut s) = self.inner.write() else {
                return;
            };
            if s.generation != generation {
                return;
            }
            let c = &mut s.catchup;
            for group in groups {
                if c.queued.len() >= MAX_CATCHUP_GROUPS {
                    break;
                }
                if c.queued.insert(group.clone()) {
                    c.queue.push_back(group);
                }
            }
            if c.queue.is_empty() || c.worker_running {
                None
            } else {
                c.worker_running = true;
                Some(c.connect)
            }
        };
        if let Some(connect) = start {
            let session = Arc::clone(self);
            tokio::spawn(async move { session.run_group_catchup(connect, generation).await });
        }
    }

    /// Fetches the queued groups' history one at a time until the queue is empty, the connect is
    /// replaced or the session changes.
    async fn run_group_catchup(self: Arc<Self>, connect: u64, generation: u64) {
        tokio::time::sleep(CATCHUP_SETTLE).await;
        loop {
            let next = {
                let Ok(mut s) = self.inner.write() else {
                    return;
                };
                if s.generation != generation || s.catchup.connect != connect {
                    return;
                }
                match s.catchup.queue.pop_front() {
                    Some(group) => group,
                    None => {
                        s.catchup.worker_running = false;
                        return;
                    }
                }
            };
            // Opened (and fetched) meanwhile: nothing to do.
            if !self.claim_group_history(&next) {
                continue;
            }
            if let Err(err) = self
                .fetch_group_history(&next, Some(GROUP_HISTORY_COUNT))
                .await
            {
                warn!("Group catch-up failed for {next}: {err}");
                self.release_group_history(&next);
            }
            tokio::time::sleep(CATCHUP_SPACING).await;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_group_has_a_possible_gap_when_the_batch_starts_after_what_we_had() {
        let before = vec![
            ("old".to_string(), Some(100)),
            ("covered".to_string(), Some(500)),
            ("edge".to_string(), Some(300)),
            ("unknown".to_string(), None),
        ];
        assert_eq!(
            groups_with_possible_gap(before.clone(), Some(300)),
            vec!["old".to_string(), "unknown".to_string()]
        );
        assert!(
            groups_with_possible_gap(before, None).is_empty(),
            "nothing timed in the batch"
        );
    }
}
