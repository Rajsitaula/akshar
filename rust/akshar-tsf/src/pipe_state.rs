// Copyright (C) 2026 The Akshar Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

//! Pure bounded-wait pipe client state machine and `OnTestKeyDown` / `OnKeyDown`
//! decision synchronizer.
//!
//! Guarantees:
//! - Every wait is bounded (`CONNECT_TIMEOUT_MS`, `RPC_TIMEOUT_MS`).
//! - When the host is missing, slow, or restarted, keys pass through untouched with
//!   zero lost, doubled, or reordered characters, and reconnects automatically after
//!   bounded exponential backoff.
//! - `OnTestKeyDown` and `OnKeyDown` (and `OnTestKeyUp` / `OnKeyUp`) always agree on
//!   `pfEaten`, including when a commit-before-passthrough key (Enter, Tab, punctuation,
//!   arrows, Ctrl shortcuts) closes a composition before passing through to the app.

use akshar_win_proto::{ProtoKeyPhase, SessionSnapshot};

/// Maximum milliseconds to wait when opening the named pipe.
pub const CONNECT_TIMEOUT_MS: u32 = 25;

/// Maximum milliseconds to wait for one host RPC response (keystroke budget).
pub const RPC_TIMEOUT_MS: u32 = 30;

/// Initial reconnect backoff after a failed pipe connection or RPC timeout.
pub const INITIAL_BACKOFF_MS: u64 = 100;

/// Maximum reconnect backoff so recovery after host restart stays prompt.
pub const MAX_BACKOFF_MS: u64 = 1_500;

/// Minimum interval between on-demand `akshar-win-host.exe` spawn attempts.
pub const LAUNCH_COOLDOWN_MS: u64 = 2_000;

/// Connection health state of the DLL's pipe client.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LinkState {
    Disconnected,
    Connected,
    Backoff {
        until_ms: u64,
        consecutive_failures: u32,
    },
    /// Elevated (Administrator) process: permanently fail-open without touching the Medium-IL pipe.
    ElevatedDisabled,
}

/// Cached result from `OnTestKeyDown` / `OnTestKeyUp` so the matching `OnKeyDown` /
/// `OnKeyUp` always yields the exact same `pfEaten` answer.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct CachedKeyDecision {
    pub context_id: u64,
    pub wparam: usize,
    pub lparam: isize,
    pub phase: ProtoKeyPhase,
    pub eaten: bool,
    /// True when `OnTestKeyDown` already executed a commit-before-passthrough action
    /// so a redundant `OnKeyDown` (if fired) must not re-send `ProcessKey`.
    pub committed_in_test: bool,
}

/// Action the Windows pipe wrapper should perform before issuing an RPC.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConnectPlan {
    /// Already connected; proceed with bounded RPC.
    UseExisting,
    /// Attempt a bounded pipe connect (and launch host on demand if `may_launch_host`).
    TryConnect { may_launch_host: bool },
    /// Skip RPC immediately and pass the key through untouched (backoff or elevated).
    FailOpenImmediate,
}

/// Pure state machine governing DLL-to-host pipe lifecycle and key-sink consistency.
#[derive(Debug, Clone)]
pub struct PipeClientState {
    link: LinkState,
    last_launch_ms: Option<u64>,
    is_app_container: bool,
    next_seq: u64,
    pub last_snapshot: SessionSnapshot,
    cached_decision: Option<CachedKeyDecision>,
}

impl PipeClientState {
    /// Creates a new state machine configured for this process's elevation and sandbox status.
    pub fn new(is_elevated: bool, is_app_container: bool) -> Self {
        let link = if is_elevated {
            LinkState::ElevatedDisabled
        } else {
            LinkState::Disconnected
        };
        Self {
            link,
            last_launch_ms: None,
            is_app_container,
            next_seq: 1,
            last_snapshot: SessionSnapshot::default(),
            cached_decision: None,
        }
    }

    pub const fn link_state(&self) -> LinkState {
        self.link
    }

    pub const fn is_connected(&self) -> bool {
        matches!(self.link, LinkState::Connected)
    }

    pub const fn is_elevated_disabled(&self) -> bool {
        matches!(self.link, LinkState::ElevatedDisabled)
    }

    /// Allocates the next monotonic request sequence number.
    pub fn next_seq(&mut self) -> u64 {
        let s = self.next_seq;
        self.next_seq = self.next_seq.wrapping_add(1).max(1);
        s
    }

    /// Decides whether the caller should use an existing pipe, attempt a bounded
    /// reconnect, or fail open immediately without waiting.
    pub fn plan_connect(&self, now_ms: u64) -> ConnectPlan {
        match self.link {
            LinkState::ElevatedDisabled => ConnectPlan::FailOpenImmediate,
            LinkState::Connected => ConnectPlan::UseExisting,
            LinkState::Disconnected => ConnectPlan::TryConnect {
                may_launch_host: self.can_launch_host(now_ms),
            },
            LinkState::Backoff { until_ms, .. } => {
                if now_ms >= until_ms {
                    ConnectPlan::TryConnect {
                        may_launch_host: self.can_launch_host(now_ms),
                    }
                } else {
                    ConnectPlan::FailOpenImmediate
                }
            }
        }
    }

    /// Records that a host process launch was attempted at `now_ms`.
    pub fn note_launch_attempt(&mut self, now_ms: u64) {
        self.last_launch_ms = Some(now_ms);
    }

    /// Marks the pipe connected and resets failure backoff.
    pub fn on_connected(&mut self, snapshot: SessionSnapshot) {
        if !self.is_elevated_disabled() {
            self.link = LinkState::Connected;
            self.last_snapshot = snapshot;
        }
    }

    /// Updates cached non-text session state from any successful host response.
    pub fn on_snapshot(&mut self, snapshot: SessionSnapshot) {
        self.last_snapshot = snapshot;
    }

    /// Transitions to bounded exponential backoff after any connect/read/write timeout
    /// or broken pipe, invalidating stale decision state.
    pub fn on_transport_failure(&mut self, now_ms: u64) {
        if self.is_elevated_disabled() {
            return;
        }
        let failures = match self.link {
            LinkState::Backoff {
                consecutive_failures,
                ..
            } => consecutive_failures.saturating_add(1),
            _ => 1,
        };
        let shift = failures.saturating_sub(1).min(4);
        let delay = (INITIAL_BACKOFF_MS.saturating_mul(1u64 << shift)).min(MAX_BACKOFF_MS);
        self.link = LinkState::Backoff {
            until_ms: now_ms.saturating_add(delay),
            consecutive_failures: failures,
        };
        self.cached_decision = None;
    }

    /// Stores the `OnTestKeyDown` / `OnTestKeyUp` decision for the upcoming real key event.
    pub fn record_test_decision(&mut self, decision: CachedKeyDecision) {
        self.cached_decision = Some(decision);
    }

    /// Consumes a matching cached test decision if `(context_id, wparam, lparam, phase)` matches.
    pub fn take_matching_test_decision(
        &mut self,
        context_id: u64,
        wparam: usize,
        lparam: isize,
        phase: ProtoKeyPhase,
    ) -> Option<CachedKeyDecision> {
        let matched = self.cached_decision.is_some_and(|d| {
            d.context_id == context_id
                && d.wparam == wparam
                && d.lparam == lparam
                && d.phase == phase
        });
        if matched {
            self.cached_decision.take()
        } else {
            self.cached_decision = None;
            None
        }
    }

    /// Clears any cached test decision (called on focus change or deactivation).
    pub fn clear_cached_decision(&mut self) {
        self.cached_decision = None;
    }

    fn can_launch_host(&self, now_ms: u64) -> bool {
        // AppContainer and elevated processes never launch the Medium-IL host executable.
        if self.is_app_container || self.is_elevated_disabled() {
            return false;
        }
        match self.last_launch_ms {
            None => true,
            Some(prev) => now_ms.saturating_sub(prev) >= LAUNCH_COOLDOWN_MS,
        }
    }
}
