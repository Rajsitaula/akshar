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

//! Multi-context Windows host service owning `AksharEngine`, per-context
//! `akshar-session` state machines, settings, and cross-process-locked learning.
//!
//! Privacy guarantee: typed text is never logged.

use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{mpsc, Arc, Mutex, RwLock};
use std::thread;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use akshar_core::{AksharEngine, CancelToken, CoreError, SuggestionRequest};
use akshar_desktop::{DesktopSettings, EngineKind, LearningStore};
use akshar_session::{
    Action, EngineAnswer, EngineUnicodeAdapter, KeyEvent, Session, SessionClock, SessionEvent,
    TypingMode,
};
use akshar_win_proto::{
    ProtoAction, ProtoFocusContext, ProtoKeyEvent, ProtoTypingMode, Request, Response,
    SessionSnapshot, MAX_ACTIONS,
};

use crate::convert::{
    action_to_proto, engine_kind_to_proto, focus_context_from_proto, key_event_from_proto,
    physical_to_proto, shortcut_to_proto, theme_to_proto, typing_mode_from_proto,
    typing_mode_to_proto,
};
use crate::predict::SessionShadow;

/// Upper bound on concurrent live contexts to guard against misbehaving clients.
const MAX_ACTIVE_CONTEXTS: usize = 256;

/// Configuration for building a [`HostService`].
pub struct HostConfig {
    pub engine: Arc<AksharEngine>,
    pub engine_kind: EngineKind,
    pub settings: DesktopSettings,
    pub learning: LearningStore,
    /// When `true`, `Request::Shutdown` is accepted (used by automated tests).
    pub allow_remote_shutdown: bool,
    /// Optional artificial engine delay for testing slow-host bounded waits.
    pub simulated_engine_delay: Duration,
}

struct WorkerJob {
    session_generation: u64,
    latest_generation: Arc<AtomicU64>,
    cancel: Arc<CancelToken>,
    cancel_generation: u64,
    request: SuggestionRequest,
    reply_tx: mpsc::Sender<EngineAnswer>,
}

struct ContextState {
    session: Session,
    shadow: SessionShadow,
    answer_tx: mpsc::Sender<EngineAnswer>,
    answer_rx: mpsc::Receiver<EngineAnswer>,
    latest_generation: Arc<AtomicU64>,
    cancel: Arc<CancelToken>,
    app_id: String,
    is_english_default_field: bool,
    owner_connection_id: u64,
}

/// Process-wide host service shared across all connected TSF clients.
pub struct HostService {
    engine: Arc<AksharEngine>,
    engine_kind: EngineKind,
    settings: RwLock<DesktopSettings>,
    learning: Mutex<LearningStore>,
    contexts: Mutex<HashMap<u64, ContextState>>,
    app_mode_overrides: Mutex<HashMap<String, TypingMode>>,
    worker_tx: mpsc::Sender<WorkerJob>,
    started_at: Instant,
    allow_remote_shutdown: bool,
    shutdown_requested: AtomicBool,
}

impl HostService {
    /// Creates the host service and spawns its dedicated background engine worker thread.
    pub fn new(config: HostConfig) -> Arc<Self> {
        let engine = config.engine;
        let worker_engine = Arc::clone(&engine);
        let delay = config.simulated_engine_delay;
        let (worker_tx, worker_rx) = mpsc::channel::<WorkerJob>();

        let _ = thread::Builder::new()
            .name(String::from("akshar-win-engine"))
            .spawn(move || {
                while let Ok(job) = worker_rx.recv() {
                    if job.latest_generation.load(Ordering::Acquire) != job.session_generation {
                        continue;
                    }
                    if !delay.is_zero() {
                        thread::sleep(delay);
                        if job.latest_generation.load(Ordering::Acquire) != job.session_generation {
                            continue;
                        }
                    }
                    let check = job.cancel.check_for(job.cancel_generation);
                    let result = worker_engine.suggest(&job.request, Some(check));
                    let _ = job.reply_tx.send(EngineAnswer {
                        generation: job.session_generation,
                        result,
                    });
                }
            });

        Arc::new(Self {
            engine,
            engine_kind: config.engine_kind,
            settings: RwLock::new(config.settings),
            learning: Mutex::new(config.learning),
            contexts: Mutex::new(HashMap::new()),
            app_mode_overrides: Mutex::new(HashMap::new()),
            worker_tx,
            started_at: Instant::now(),
            allow_remote_shutdown: config.allow_remote_shutdown,
            shutdown_requested: AtomicBool::new(false),
        })
    }

    /// Returns `true` if a shutdown was requested.
    pub fn is_shutdown_requested(&self) -> bool {
        self.shutdown_requested.load(Ordering::Acquire)
    }

    /// Marks shutdown requested and flushes learning state immediately.
    pub fn request_shutdown(&self) {
        self.shutdown_requested.store(true, Ordering::Release);
        self.flush_learning_now();
    }

    /// Flushes dirty learning state immediately.
    pub fn flush_learning_now(&self) {
        if let Ok(mut store) = self.learning.lock() {
            let _ = store.flush_now(&self.engine);
        }
    }

    /// Flushes dirty learning state if the quiet debounce period has elapsed.
    pub fn flush_learning_if_quiet(&self) {
        if let Ok(mut store) = self.learning.lock() {
            let _ = store.flush_if_quiet(Instant::now(), &self.engine);
        }
    }

    /// Cleans up all contexts owned by a disconnected client connection.
    pub fn cleanup_connection(&self, connection_id: u64) {
        let mut removed_any = false;
        if let Ok(mut map) = self.contexts.lock() {
            map.retain(|_, ctx| {
                if ctx.owner_connection_id == connection_id {
                    ctx.cancel.cancel_and_bump();
                    removed_any = true;
                    false
                } else {
                    true
                }
            });
        }
        if removed_any {
            self.engine.end_input_session();
            self.flush_learning_if_quiet();
        }
    }

    /// Handles a single decoded protocol [`Request`] for `connection_id`.
    pub fn handle_request(&self, connection_id: u64, request: Request) -> Response {
        match request {
            Request::Hello { .. } => Response::HelloAck {
                host_pid: std::process::id(),
                snapshot: self.default_snapshot(),
            },
            Request::FocusIn { context_id, focus } => {
                self.handle_focus_in(connection_id, context_id, &focus)
            }
            Request::UpdateContext { context_id, focus } => {
                self.handle_update_context(connection_id, context_id, &focus)
            }
            Request::FocusOut { context_id } => self.handle_focus_out(connection_id, context_id),
            Request::CaretMoved { context_id } => {
                self.handle_caret_moved(connection_id, context_id)
            }
            Request::CompositionTerminated { context_id } => {
                self.handle_caret_moved(connection_id, context_id)
            }
            Request::TestKey { context_id, key } => {
                self.handle_test_key(connection_id, context_id, &key)
            }
            Request::ProcessKey { context_id, key } => {
                self.handle_process_key(connection_id, context_id, &key)
            }
            Request::CandidateClicked { context_id, index } => {
                self.handle_candidate_clicked(connection_id, context_id, index)
            }
            Request::CandidateRemoved { context_id, index } => {
                self.handle_candidate_removed(connection_id, context_id, index)
            }
            Request::SetMode { context_id, mode } => {
                self.handle_set_mode(connection_id, context_id, mode)
            }
            Request::ToggleMode { context_id } => {
                self.handle_toggle_mode(connection_id, context_id)
            }
            Request::SetLearningEnabled { enabled } => self.handle_set_learning_enabled(enabled),
            Request::PollPending { context_id } => {
                self.handle_poll_pending(connection_id, context_id)
            }
            Request::CloseContext { context_id } => {
                self.handle_close_context(context_id);
                Response::Ack
            }
            Request::Ping => {
                let active_contexts = self
                    .contexts
                    .lock()
                    .map(|m| u32::try_from(m.len()).unwrap_or(u32::MAX))
                    .unwrap_or(0);
                Response::Pong {
                    host_pid: std::process::id(),
                    engine_kind: engine_kind_to_proto(self.engine_kind),
                    active_contexts,
                    working_set_kib: current_working_set_kib(),
                }
            }
            Request::Shutdown => {
                if self.allow_remote_shutdown {
                    self.request_shutdown();
                    Response::Ack
                } else {
                    Response::Error { code: 403 }
                }
            }
        }
    }

    fn current_clock(&self) -> SessionClock {
        let epoch_day = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| (d.as_secs() / 86_400) as i64)
            .unwrap_or(0);
        let now_ms = u64::try_from(self.started_at.elapsed().as_millis()).unwrap_or(u64::MAX);
        SessionClock { epoch_day, now_ms }
    }

    fn current_desktop_settings(&self) -> DesktopSettings {
        self.settings
            .read()
            .map(|s| s.clone())
            .unwrap_or_else(|e| e.into_inner().clone())
    }

    fn default_snapshot(&self) -> SessionSnapshot {
        let desktop = self.current_desktop_settings();
        let session_settings = desktop.to_session_settings();
        SessionSnapshot {
            active_mode: typing_mode_to_proto(session_settings.mode),
            is_composing: false,
            candidates_visible: false,
            list_entered: false,
            has_restore: false,
            is_silent: false,
            learning_enabled: desktop.learning_enabled,
            nepali_digits: desktop.nepali_digits,
            theme: theme_to_proto(desktop.theme),
            mode_switch_shortcut: desktop.shortcut.map(shortcut_to_proto),
            swallowed_keys: Vec::new(),
        }
    }

    fn make_context_state(&self, connection_id: u64) -> ContextState {
        let desktop = self.current_desktop_settings();
        let unicode = Arc::new(EngineUnicodeAdapter::new(Arc::clone(&self.engine)));
        let mut session = Session::with_unicode_processor(desktop.to_session_settings(), unicode);
        let _ = session.handle(SessionEvent::SetClock(self.current_clock()));
        let (answer_tx, answer_rx) = mpsc::channel();
        ContextState {
            session,
            shadow: SessionShadow::default(),
            answer_tx,
            answer_rx,
            latest_generation: Arc::new(AtomicU64::new(0)),
            cancel: Arc::new(CancelToken::new()),
            app_id: String::new(),
            is_english_default_field: false,
            owner_connection_id: connection_id,
        }
    }

    fn snapshot_for(&self, ctx: &ContextState) -> SessionSnapshot {
        let desktop = self.current_desktop_settings();
        SessionSnapshot {
            active_mode: typing_mode_to_proto(ctx.session.active_mode()),
            is_composing: ctx.session.is_composing(),
            candidates_visible: ctx.shadow.candidates_visible,
            list_entered: ctx.shadow.list_entered,
            has_restore: ctx.shadow.restore_written.is_some(),
            is_silent: ctx.session.is_silent(),
            learning_enabled: desktop.learning_enabled,
            nepali_digits: desktop.nepali_digits,
            theme: theme_to_proto(desktop.theme),
            mode_switch_shortcut: ctx
                .session
                .settings()
                .mode_switch_shortcut
                .map(shortcut_to_proto),
            swallowed_keys: ctx
                .shadow
                .swallowed_keys
                .iter()
                .copied()
                .map(physical_to_proto)
                .collect(),
        }
    }

    fn get_or_insert_context<'a>(
        &self,
        map: &'a mut HashMap<u64, ContextState>,
        connection_id: u64,
        context_id: u64,
    ) -> &'a mut ContextState {
        if !map.contains_key(&context_id) && map.len() >= MAX_ACTIVE_CONTEXTS {
            if let Some(evict_id) = map.keys().next().copied() {
                if let Some(old) = map.remove(&evict_id) {
                    old.cancel.cancel_and_bump();
                }
            }
        }
        let ctx = map
            .entry(context_id)
            .or_insert_with(|| self.make_context_state(connection_id));
        ctx.owner_connection_id = connection_id;
        let _ = ctx
            .session
            .handle(SessionEvent::SetClock(self.current_clock()));
        ctx
    }

    fn lookup_app_mode_override(&self, app_id: &str) -> Option<TypingMode> {
        if app_id.is_empty() {
            return None;
        }
        self.app_mode_overrides
            .lock()
            .ok()
            .and_then(|m| m.get(app_id).copied())
    }

    fn record_app_mode_override(&self, app_id: &str, mode: TypingMode) {
        if app_id.is_empty() {
            return;
        }
        if let Ok(mut map) = self.app_mode_overrides.lock() {
            if mode.is_english() {
                map.remove(app_id);
            } else {
                if map.len() >= 128 && !map.contains_key(app_id) {
                    map.clear();
                }
                map.insert(app_id.to_owned(), mode);
            }
        }
    }

    fn handle_focus_in(
        &self,
        connection_id: u64,
        context_id: u64,
        focus: &ProtoFocusContext,
    ) -> Response {
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);
        let mode_override = self.lookup_app_mode_override(&focus.app_id);
        let session_focus = focus_context_from_proto(focus, mode_override);
        ctx.app_id = focus.app_id.clone();
        ctx.is_english_default_field = session_focus.field_kind.defaults_to_english();
        ctx.latest_generation.fetch_add(1, Ordering::AcqRel);
        ctx.cancel.cancel_and_bump();
        drain_answers(&ctx.answer_rx);

        // Ensure latest global settings are reflected before focus_in picks target mode.
        let desktop = self.current_desktop_settings();
        let _ = ctx
            .session
            .handle(SessionEvent::UpdateSettings(desktop.to_session_settings()));

        let raw = ctx.session.handle(SessionEvent::FocusIn(session_focus));
        ctx.shadow.on_focus_in(session_focus.capabilities);
        let mut proto_actions = Vec::new();
        let _ = self.process_action_batch(ctx, raw, None, false, false, &mut proto_actions);
        let snapshot = self.snapshot_for(ctx);
        Response::Actions {
            actions: proto_actions,
            snapshot,
        }
    }

    fn handle_update_context(
        &self,
        connection_id: u64,
        context_id: u64,
        focus: &ProtoFocusContext,
    ) -> Response {
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);
        let mode_override = self.lookup_app_mode_override(&focus.app_id);
        let session_focus = focus_context_from_proto(focus, mode_override);
        if !focus.app_id.is_empty() {
            ctx.app_id = focus.app_id.clone();
        }
        ctx.is_english_default_field = session_focus.field_kind.defaults_to_english();

        let was_composing = ctx.session.is_composing();
        let had_restore = ctx.shadow.restore_written.is_some();
        let raw = ctx
            .session
            .handle(SessionEvent::UpdateContext(session_focus));
        ctx.shadow
            .on_update_context(session_focus.capabilities, ctx.session.is_silent());
        let mut proto_actions = Vec::new();
        let _ = self.process_action_batch(
            ctx,
            raw,
            None,
            was_composing,
            had_restore,
            &mut proto_actions,
        );
        let snapshot = self.snapshot_for(ctx);
        Response::Actions {
            actions: proto_actions,
            snapshot,
        }
    }

    fn handle_focus_out(&self, connection_id: u64, context_id: u64) -> Response {
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);
        ctx.latest_generation.fetch_add(1, Ordering::AcqRel);
        ctx.cancel.cancel_and_bump();
        drain_answers(&ctx.answer_rx);

        let was_composing = ctx.session.is_composing();
        let had_restore = ctx.shadow.restore_written.is_some();
        let raw = ctx.session.handle(SessionEvent::FocusOut);
        let mut proto_actions = Vec::new();
        let _ = self.process_action_batch(
            ctx,
            raw,
            None,
            was_composing,
            had_restore,
            &mut proto_actions,
        );
        ctx.shadow.wipe();
        let snapshot = self.snapshot_for(ctx);
        drop(map);

        self.engine.end_input_session();
        self.flush_learning_if_quiet();
        Response::Actions {
            actions: proto_actions,
            snapshot,
        }
    }

    fn handle_caret_moved(&self, connection_id: u64, context_id: u64) -> Response {
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);
        let was_composing = ctx.session.is_composing();
        let had_restore = ctx.shadow.restore_written.is_some();
        let raw = ctx.session.handle(SessionEvent::CaretMoved);
        let mut proto_actions = Vec::new();
        let _ = self.process_action_batch(
            ctx,
            raw,
            None,
            was_composing,
            had_restore,
            &mut proto_actions,
        );
        ctx.shadow.on_caret_moved();
        let snapshot = self.snapshot_for(ctx);
        Response::Actions {
            actions: proto_actions,
            snapshot,
        }
    }

    fn handle_test_key(
        &self,
        connection_id: u64,
        context_id: u64,
        proto_key: &ProtoKeyEvent,
    ) -> Response {
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);
        // Drain any already-ready engine answers before evaluating TestKey so
        // candidate count / visibility is completely up to date.
        let mut unused_actions = Vec::new();
        self.drain_ready_answers_into_session(ctx, &mut unused_actions);

        let key = key_event_from_proto(proto_key);
        let settings = ctx.session.settings().clone();
        let outcome = ctx
            .shadow
            .predict_key(&ctx.session, &settings, &self.engine, &key);
        let snapshot = self.snapshot_for(ctx);
        Response::KeyTest {
            swallow: outcome.swallow,
            commits_before_passthrough: outcome.commits_before_passthrough,
            snapshot,
        }
    }

    fn handle_process_key(
        &self,
        connection_id: u64,
        context_id: u64,
        proto_key: &ProtoKeyEvent,
    ) -> Response {
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);
        let mut proto_actions = Vec::new();
        self.drain_ready_answers_into_session(ctx, &mut proto_actions);

        let mut key = key_event_from_proto(proto_key);
        if ctx.session.is_silent() {
            key.text_before_caret = None;
            key.text_after_caret = None;
        }
        let was_composing = ctx.session.is_composing();
        let had_restore = ctx.shadow.restore_written.is_some();

        let raw = ctx.session.handle(SessionEvent::Key(key.clone()));
        let swallow = self.process_action_batch(
            ctx,
            raw,
            Some(&key),
            was_composing,
            had_restore,
            &mut proto_actions,
        );
        let snapshot = self.snapshot_for(ctx);
        drop(map);
        self.flush_learning_if_quiet();

        Response::KeyHandled {
            swallow,
            actions: proto_actions,
            snapshot,
        }
    }

    fn handle_candidate_clicked(
        &self,
        connection_id: u64,
        context_id: u64,
        index: u16,
    ) -> Response {
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);
        let mut proto_actions = Vec::new();
        self.drain_ready_answers_into_session(ctx, &mut proto_actions);

        let was_composing = ctx.session.is_composing();
        let had_restore = ctx.shadow.restore_written.is_some();
        let raw = ctx.session.handle(SessionEvent::CandidateClicked {
            index: usize::from(index),
        });
        let _ = self.process_action_batch(
            ctx,
            raw,
            None,
            was_composing,
            had_restore,
            &mut proto_actions,
        );
        let snapshot = self.snapshot_for(ctx);
        drop(map);
        self.flush_learning_if_quiet();
        Response::Actions {
            actions: proto_actions,
            snapshot,
        }
    }

    fn handle_candidate_removed(
        &self,
        connection_id: u64,
        context_id: u64,
        index: u16,
    ) -> Response {
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);
        let mut proto_actions = Vec::new();
        self.drain_ready_answers_into_session(ctx, &mut proto_actions);

        let was_composing = ctx.session.is_composing();
        let had_restore = ctx.shadow.restore_written.is_some();
        let raw = ctx.session.handle(SessionEvent::CandidateRemoved {
            index: usize::from(index),
        });
        let _ = self.process_action_batch(
            ctx,
            raw,
            None,
            was_composing,
            had_restore,
            &mut proto_actions,
        );
        let snapshot = self.snapshot_for(ctx);
        drop(map);
        self.flush_learning_if_quiet();
        Response::Actions {
            actions: proto_actions,
            snapshot,
        }
    }

    fn handle_set_mode(
        &self,
        connection_id: u64,
        context_id: u64,
        mode: ProtoTypingMode,
    ) -> Response {
        let target_mode = typing_mode_from_proto(mode);
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);

        if ctx.is_english_default_field {
            self.record_app_mode_override(&ctx.app_id, target_mode);
        } else {
            let mut s = self.settings.write().unwrap_or_else(|e| e.into_inner());
            s.apply_typing_mode(target_mode);
        }
        let mut new_session_settings = self.current_desktop_settings().to_session_settings();
        new_session_settings.mode = target_mode;

        let was_composing = ctx.session.is_composing();
        let had_restore = ctx.shadow.restore_written.is_some();
        let raw = ctx
            .session
            .handle(SessionEvent::UpdateSettings(new_session_settings));
        let mut proto_actions = Vec::new();
        let _ = self.process_action_batch(
            ctx,
            raw,
            None,
            was_composing,
            had_restore,
            &mut proto_actions,
        );
        let snapshot = self.snapshot_for(ctx);
        Response::Actions {
            actions: proto_actions,
            snapshot,
        }
    }

    fn handle_toggle_mode(&self, connection_id: u64, context_id: u64) -> Response {
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);
        let next_mode = if ctx.session.active_mode().is_english() {
            let preferred = self.current_desktop_settings().to_session_settings().mode;
            if preferred.is_english() {
                TypingMode::RomanizedMixed
            } else {
                preferred
            }
        } else {
            TypingMode::English
        };
        drop(map);
        self.handle_set_mode(connection_id, context_id, typing_mode_to_proto(next_mode))
    }

    fn handle_set_learning_enabled(&self, enabled: bool) -> Response {
        {
            let mut s = self.settings.write().unwrap_or_else(|e| e.into_inner());
            s.learning_enabled = enabled;
        }
        if let Ok(mut store) = self.learning.lock() {
            store.set_enabled(enabled);
            if enabled {
                let _ = store.load_if_enabled(&self.engine);
            }
        }
        let base_settings = self.current_desktop_settings().to_session_settings();
        if let Ok(mut map) = self.contexts.lock() {
            for ctx in map.values_mut() {
                let mut per_ctx = base_settings.clone();
                per_ctx.mode = ctx.session.active_mode();
                let _ = ctx.session.handle(SessionEvent::UpdateSettings(per_ctx));
            }
        }
        Response::Actions {
            actions: Vec::new(),
            snapshot: self.default_snapshot(),
        }
    }

    fn handle_poll_pending(&self, connection_id: u64, context_id: u64) -> Response {
        let mut map = self.contexts.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = self.get_or_insert_context(&mut map, connection_id, context_id);
        let mut proto_actions = Vec::new();
        self.drain_ready_answers_into_session(ctx, &mut proto_actions);
        let snapshot = self.snapshot_for(ctx);
        Response::Actions {
            actions: proto_actions,
            snapshot,
        }
    }

    fn handle_close_context(&self, context_id: u64) {
        if let Ok(mut map) = self.contexts.lock() {
            if let Some(old) = map.remove(&context_id) {
                old.cancel.cancel_and_bump();
            }
        }
        self.flush_learning_if_quiet();
    }

    fn drain_ready_answers_into_session(
        &self,
        ctx: &mut ContextState,
        proto_actions: &mut Vec<ProtoAction>,
    ) {
        while let Ok(ans) = ctx.answer_rx.try_recv() {
            let was_composing = ctx.session.is_composing();
            let had_restore = ctx.shadow.restore_written.is_some();
            let followup = ctx.session.handle(SessionEvent::EngineAnswer(ans));
            let _ = self.process_action_batch(
                ctx,
                followup,
                None,
                was_composing,
                had_restore,
                proto_actions,
            );
        }
    }

    /// Processes a batch of `akshar-session` actions, running engine lookups and bounded
    /// waits synchronously inside the timeout budget so a single RPC returns complete UI
    /// updates in the common sub-millisecond case.
    fn process_action_batch(
        &self,
        ctx: &mut ContextState,
        actions: Vec<Action>,
        key: Option<&KeyEvent>,
        was_composing: bool,
        had_restore: bool,
        out_proto: &mut Vec<ProtoAction>,
    ) -> bool {
        ctx.shadow
            .observe_actions(&ctx.session, key, &actions, was_composing, had_restore);

        let mut swallowed = false;
        let inline_wait_ms = ctx.session.settings().engine_wait_timeout_ms;

        for action in actions {
            match action {
                Action::SwallowKey => {
                    swallowed = true;
                }
                Action::PassThroughKey => {
                    swallowed = false;
                }
                Action::Learn(learn_action) => {
                    let mut any_mutated = false;
                    for mutation in learn_action.into_overlay_mutations() {
                        match self.engine.mutate_overlay(mutation) {
                            Ok(true) => any_mutated = true,
                            Ok(false) | Err(CoreError::Unsupported { .. }) => {}
                            Err(_) => {}
                        }
                    }
                    if any_mutated {
                        if let Ok(mut store) = self.learning.lock() {
                            store.mark_dirty(Instant::now());
                        }
                    }
                }
                Action::ModeChanged(mode) => {
                    if ctx.is_english_default_field {
                        self.record_app_mode_override(&ctx.app_id, mode);
                    } else if !ctx.session.is_silent() {
                        let mut s = self.settings.write().unwrap_or_else(|e| e.into_inner());
                        s.apply_typing_mode(mode);
                    }
                    push_bounded_action(
                        out_proto,
                        ProtoAction::ModeChanged(typing_mode_to_proto(mode)),
                    );
                }
                Action::RequestEngine(req) => {
                    let generation = req.generation;
                    ctx.latest_generation.store(generation, Ordering::Release);
                    let cancel_generation = ctx.cancel.cancel_and_bump();
                    let _ = self.worker_tx.send(WorkerJob {
                        session_generation: generation,
                        latest_generation: Arc::clone(&ctx.latest_generation),
                        cancel: Arc::clone(&ctx.cancel),
                        cancel_generation,
                        request: req.request,
                        reply_tx: ctx.answer_tx.clone(),
                    });

                    // Fast-path inline wait within the configured keystroke timeout budget so
                    // normal sub-millisecond suggestions arrive in the same IPC round-trip.
                    if inline_wait_ms > 0 {
                        if let Some(ans) = wait_for_generation(
                            &ctx.answer_rx,
                            generation,
                            Duration::from_millis(u64::from(inline_wait_ms)),
                        ) {
                            let wc = ctx.session.is_composing();
                            let hr = ctx.shadow.restore_written.is_some();
                            let followup = ctx.session.handle(SessionEvent::EngineAnswer(ans));
                            let _ =
                                self.process_action_batch(ctx, followup, None, wc, hr, out_proto);
                        }
                    }
                }
                Action::WaitForEngine {
                    generation,
                    timeout_ms,
                } => {
                    let matched = wait_for_generation(
                        &ctx.answer_rx,
                        generation,
                        Duration::from_millis(u64::from(timeout_ms)),
                    );
                    let wc = ctx.session.is_composing();
                    let hr = ctx.shadow.restore_written.is_some();
                    let followup = match matched {
                        Some(ans) => ctx.session.handle(SessionEvent::EngineAnswer(ans)),
                        None => ctx
                            .session
                            .handle(SessionEvent::EngineWaitTimedOut { generation }),
                    };
                    if self.process_action_batch(ctx, followup, key, wc, hr, out_proto) {
                        swallowed = true;
                    }
                }
                other => {
                    if let Some(proto_act) = action_to_proto(&other) {
                        push_bounded_action(out_proto, proto_act);
                    }
                }
            }
        }

        swallowed
    }
}

fn push_bounded_action(out: &mut Vec<ProtoAction>, act: ProtoAction) {
    // Coalesce consecutive SetPreedit or Show/UpdateCandidates so rapid inline
    // updates never exceed MAX_ACTIONS.
    match (&mut out.last_mut(), &act) {
        (Some(ProtoAction::SetPreedit { .. }), ProtoAction::SetPreedit { .. }) => {
            *out.last_mut().expect("non-empty") = act;
            return;
        }
        (
            Some(ProtoAction::ShowCandidates(_)),
            ProtoAction::UpdateCandidates(new_list) | ProtoAction::ShowCandidates(new_list),
        ) => {
            *out.last_mut().expect("non-empty") = ProtoAction::ShowCandidates(new_list.clone());
            return;
        }
        (Some(ProtoAction::UpdateCandidates(_)), ProtoAction::UpdateCandidates(new_list)) => {
            *out.last_mut().expect("non-empty") = ProtoAction::UpdateCandidates(new_list.clone());
            return;
        }
        _ => {}
    }
    if out.len() < MAX_ACTIONS {
        out.push(act);
    }
}

fn wait_for_generation(
    rx: &mpsc::Receiver<EngineAnswer>,
    generation: u64,
    budget: Duration,
) -> Option<EngineAnswer> {
    let deadline = Instant::now() + budget;
    loop {
        let remaining = deadline.saturating_duration_since(Instant::now());
        if remaining.is_zero() {
            return None;
        }
        match rx.recv_timeout(remaining) {
            Ok(ans) if ans.generation == generation => return Some(ans),
            Ok(_stale) => continue,
            Err(_) => return None,
        }
    }
}

fn drain_answers(rx: &mpsc::Receiver<EngineAnswer>) {
    while rx.try_recv().is_ok() {}
}

fn current_working_set_kib() -> u64 {
    #[cfg(windows)]
    {
        crate::win_pipe::process_working_set_kib()
    }
    #[cfg(target_os = "linux")]
    {
        if let Ok(status) = std::fs::read_to_string("/proc/self/status") {
            for line in status.lines() {
                if let Some(rest) = line.strip_prefix("VmRSS:") {
                    if let Some(num) = rest.split_whitespace().next() {
                        if let Ok(kib) = num.parse::<u64>() {
                            return kib;
                        }
                    }
                }
            }
        }
        0
    }
    #[cfg(not(any(windows, target_os = "linux")))]
    {
        0
    }
}
