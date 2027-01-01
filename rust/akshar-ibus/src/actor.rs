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

//! Serialized per-engine actor loop and shared background engine worker.
//!
//! Guarantees:
//! - Every engine instance (`/org/freedesktop/IBus/Engine/<id>`) processes D-Bus
//!   calls strictly in FIFO order, even when the underlying engine is slow.
//! - Each `Action::WaitForEngine { generation, timeout_ms }` bounds waiting with
//!   a strict deadline before delivering `SessionEvent::EngineWaitTimedOut`.
//! - Multiple input contexts (both separate `CreateEngine` objects and multiple
//!   `FocusInId` contexts on a global engine) keep isolated state and never mix.
//! - Typed text is never logged.

use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, RwLock};
use std::thread;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use akshar_core::{AksharEngine, CoreError, SuggestionRequest};
use akshar_desktop::{DesktopSettings, LearningStore};
use akshar_session::{
    Action, CandidateList, EngineAnswer, EngineUnicodeAdapter, FocusContext, HostCapabilities,
    KeyEvent, Modifiers, PhysicalKey, Session, SessionClock, SessionEvent, TypingMode,
};
use tokio::sync::{mpsc, oneshot};
use zbus::zvariant::Value;

use crate::field::map_content_type;
use crate::keymap::{is_ignored_key_event, translate_key_event, RepeatTracker};
use crate::protocol::{
    build_engine_prop_list, build_learning_property, build_mode_menu_property,
    ibus_lookup_table_variant, ibus_text_plain, ibus_text_underlined, mode_for_property_key,
    sanitize_display_text, IBUS_CAP_SURROUNDING_TEXT, IBUS_ENGINE_PREEDIT_CLEAR,
    IBUS_ENGINE_PREEDIT_COMMIT, IBUS_INPUT_PURPOSE_FREE_FORM, PROP_KEY_LEARNING,
    PROP_STATE_CHECKED,
};

/// Signals emitted by an engine actor back onto its `org.freedesktop.IBus.Engine` D-Bus object.
#[derive(Debug)]
pub enum OutboundSignal {
    CommitText(Value<'static>),
    UpdatePreeditText {
        text: Value<'static>,
        cursor_pos: u32,
        visible: bool,
        mode: u32,
    },
    HidePreeditText,
    UpdateAuxiliaryText {
        text: Value<'static>,
        visible: bool,
    },
    HideAuxiliaryText,
    UpdateLookupTable {
        table: Value<'static>,
        visible: bool,
    },
    HideLookupTable,
    DeleteSurroundingText {
        offset: i32,
        nchars: u32,
    },
    RequireSurroundingText,
    RegisterProperties(Value<'static>),
    UpdateProperty(Value<'static>),
}

/// Sink that delivers [`OutboundSignal`]s synchronously over D-Bus before the
/// corresponding D-Bus method call returns.
pub type SignalSink = Arc<
    dyn Fn(OutboundSignal) -> std::pin::Pin<Box<dyn std::future::Future<Output = ()> + Send>>
        + Send
        + Sync,
>;

/// Commands sent into one `EngineInstance`'s strictly serialized FIFO queue.
pub enum EngineCmd {
    ProcessKeyEvent {
        keyval: u32,
        keycode: u32,
        state: u32,
        reply: oneshot::Sender<bool>,
    },
    FocusIn {
        ic_path: String,
        client: String,
        reply: oneshot::Sender<()>,
    },
    FocusOut {
        ic_path: Option<String>,
        reply: oneshot::Sender<()>,
    },
    Reset {
        reply: oneshot::Sender<()>,
    },
    Enable {
        reply: oneshot::Sender<()>,
    },
    Disable {
        reply: oneshot::Sender<()>,
    },
    SetCapabilities {
        caps: u32,
        reply: oneshot::Sender<()>,
    },
    SetContentType {
        purpose: u32,
        hints: u32,
        reply: oneshot::Sender<()>,
    },
    GetContentType {
        reply: oneshot::Sender<(u32, u32)>,
    },
    SetSurroundingText {
        text: String,
        cursor_pos: u32,
        anchor_pos: u32,
        reply: oneshot::Sender<()>,
    },
    CandidateClicked {
        index: u32,
        button: u32,
        reply: oneshot::Sender<()>,
    },
    CursorMove {
        delta: i8,
        reply: oneshot::Sender<()>,
    },
    PropertyActivate {
        name: String,
        state: u32,
        reply: oneshot::Sender<()>,
    },
    Destroy {
        reply: oneshot::Sender<()>,
    },
}

struct WorkerJob {
    session_generation: u64,
    latest_generation: Arc<AtomicU64>,
    request: SuggestionRequest,
    reply_tx: mpsc::UnboundedSender<EngineAnswer>,
}

/// Configuration used to construct an [`EngineHub`].
pub struct EngineHubConfig {
    pub engine: Arc<AksharEngine>,
    pub settings: DesktopSettings,
    pub learning: LearningStore,
}

/// Process-wide coordinator owning the shared `AksharEngine`, dedicated background
/// suggestion worker thread, settings, and learning persistence.
pub struct EngineHub {
    engine: Arc<AksharEngine>,
    settings: Arc<RwLock<DesktopSettings>>,
    learning: Arc<Mutex<LearningStore>>,
    worker_tx: std::sync::mpsc::Sender<WorkerJob>,
    next_instance_id: AtomicU64,
    started_at: Instant,
}

impl EngineHub {
    /// Creates a new process-wide hub and spawns its dedicated synchronous engine worker thread.
    pub fn new(config: EngineHubConfig) -> Arc<Self> {
        let engine = config.engine;
        let worker_engine = Arc::clone(&engine);
        let (worker_tx, worker_rx) = std::sync::mpsc::channel::<WorkerJob>();

        thread::Builder::new()
            .name(String::from("akshar-engine-worker"))
            .spawn(move || {
                while let Ok(job) = worker_rx.recv() {
                    // Drop requests already superseded by a newer keystroke for the same instance.
                    if job.latest_generation.load(Ordering::Acquire) != job.session_generation {
                        continue;
                    }
                    // Clear core_req.generation to 0 so shared AksharEngine::CancelToken does not
                    // collide with akshar-session's independent per-instance generation counter
                    // or cancel requests from another input context.
                    let mut core_req = job.request;
                    core_req.generation = 0;
                    let result = worker_engine.suggest(&core_req, None);
                    let _ = job.reply_tx.send(EngineAnswer {
                        generation: job.session_generation,
                        result,
                    });
                }
            })
            .expect("spawn akshar-engine-worker thread");

        Arc::new(Self {
            engine,
            settings: Arc::new(RwLock::new(config.settings)),
            learning: Arc::new(Mutex::new(config.learning)),
            worker_tx,
            next_instance_id: AtomicU64::new(1),
            started_at: Instant::now(),
        })
    }

    /// Allocates the next engine instance id (`1, 2, ...`).
    pub fn next_instance_id(&self) -> u64 {
        self.next_instance_id.fetch_add(1, Ordering::Relaxed)
    }

    /// Flushes any dirty learned state immediately (used on shutdown).
    pub fn flush_learning_now(&self) {
        if let Ok(mut store) = self.learning.lock() {
            let _ = store.flush_now(&self.engine);
        }
    }

    /// Spawns a new isolated per-engine actor loop and returns its FIFO command channel.
    pub fn spawn_engine_actor(
        self: &Arc<Self>,
        sink: SignalSink,
    ) -> mpsc::UnboundedSender<EngineCmd> {
        let (cmd_tx, cmd_rx) = mpsc::unbounded_channel();
        let (answer_tx, answer_rx) = mpsc::unbounded_channel();
        let hub = Arc::clone(self);

        tokio::spawn(async move {
            let mut actor = EngineActor::new(hub, sink, answer_tx);
            actor.run(cmd_rx, answer_rx).await;
        });

        cmd_tx
    }

    fn current_clock(&self) -> SessionClock {
        let epoch_day = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| (d.as_secs() / 86_400) as i64)
            .unwrap_or(0);
        let now_ms = u64::try_from(self.started_at.elapsed().as_millis()).unwrap_or(u64::MAX);
        SessionClock { epoch_day, now_ms }
    }
}

#[derive(Debug, Clone)]
struct InputContextMeta {
    capabilities: u32,
    purpose: u32,
    hints: u32,
    client: String,
    surrounding_before: Option<String>,
    surrounding_after: Option<String>,
    last_committed: Option<String>,
    mode_override: Option<TypingMode>,
    repeat_tracker: RepeatTracker,
}

impl InputContextMeta {
    fn new(default_caps: u32, client: String) -> Self {
        Self {
            capabilities: default_caps,
            purpose: IBUS_INPUT_PURPOSE_FREE_FORM,
            hints: 0,
            client,
            surrounding_before: None,
            surrounding_after: None,
            last_committed: None,
            mode_override: None,
            repeat_tracker: RepeatTracker::default(),
        }
    }

    fn supports_surrounding(&self) -> bool {
        (self.capabilities & IBUS_CAP_SURROUNDING_TEXT) != 0
    }

    fn focus_context(&self) -> FocusContext {
        let class = map_content_type(self.purpose, self.hints, &self.client);
        let caps = HostCapabilities {
            can_delete_before_caret: self.supports_surrounding(),
            tracks_caret_moves: self.supports_surrounding(),
        };
        let mut ctx = FocusContext::of(class.field_kind)
            .with_private_session(class.private_session)
            .with_capabilities(caps);
        if class.field_kind.defaults_to_english() {
            if let Some(ov) = self.mode_override {
                ctx = ctx.with_mode_override(ov);
            }
        }
        ctx
    }
}

struct EngineActor {
    hub: Arc<EngineHub>,
    sink: SignalSink,
    session: Session,
    answer_tx: mpsc::UnboundedSender<EngineAnswer>,
    latest_generation: Arc<AtomicU64>,
    contexts: HashMap<String, InputContextMeta>,
    active_ic: Option<String>,
    last_focus_ctx: Option<FocusContext>,
    default_capabilities: u32,
    enabled: bool,
    properties_registered: bool,
    list_size: u8,
}

impl EngineActor {
    fn new(
        hub: Arc<EngineHub>,
        sink: SignalSink,
        answer_tx: mpsc::UnboundedSender<EngineAnswer>,
    ) -> Self {
        let desktop_settings = hub.settings.read().map(|s| s.clone()).unwrap_or_default();
        let list_size = desktop_settings.list_size.clamp(1, 16);
        let unicode = Arc::new(EngineUnicodeAdapter::new(Arc::clone(&hub.engine)));
        let mut session =
            Session::with_unicode_processor(desktop_settings.to_session_settings(), unicode);
        let _ = session.handle(SessionEvent::SetClock(hub.current_clock()));

        Self {
            hub,
            sink,
            session,
            answer_tx,
            latest_generation: Arc::new(AtomicU64::new(0)),
            contexts: HashMap::new(),
            active_ic: None,
            last_focus_ctx: None,
            default_capabilities: 0,
            enabled: false,
            properties_registered: false,
            list_size,
        }
    }

    async fn run(
        &mut self,
        mut cmd_rx: mpsc::UnboundedReceiver<EngineCmd>,
        mut answer_rx: mpsc::UnboundedReceiver<EngineAnswer>,
    ) {
        let mut quiet_tick = tokio::time::interval(Duration::from_secs(1));
        quiet_tick.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);

        loop {
            tokio::select! {
                biased;

                maybe_cmd = cmd_rx.recv() => {
                    let Some(cmd) = maybe_cmd else {
                        break;
                    };
                    if self.handle_command(cmd, &mut answer_rx).await {
                        break;
                    }
                }

                maybe_answer = answer_rx.recv() => {
                    if let Some(answer) = maybe_answer {
                        let actions = self.session.handle(SessionEvent::EngineAnswer(answer));
                        let _ = self.apply_actions(actions, &mut answer_rx).await;
                    }
                }

                _ = quiet_tick.tick() => {
                    self.flush_learning_if_quiet();
                }
            }
        }

        self.hub.flush_learning_now();
    }

    /// Returns `true` when the actor should terminate (`Destroy`).
    async fn handle_command(
        &mut self,
        cmd: EngineCmd,
        answer_rx: &mut mpsc::UnboundedReceiver<EngineAnswer>,
    ) -> bool {
        let _ = self
            .session
            .handle(SessionEvent::SetClock(self.hub.current_clock()));

        match cmd {
            EngineCmd::ProcessKeyEvent {
                keyval,
                keycode,
                state,
                reply,
            } => {
                if is_ignored_key_event(state) {
                    let _ = reply.send(false);
                    return false;
                }
                let ic_key = self.ensure_active_ic();
                let mut key_ev = {
                    let meta = self.contexts.get_mut(&ic_key).expect("active ic exists");
                    let mut ev =
                        translate_key_event(keyval, keycode, state, &mut meta.repeat_tracker);
                    if meta.supports_surrounding() {
                        ev.text_before_caret = meta.surrounding_before.clone();
                        ev.text_after_caret = meta.surrounding_after.clone();
                    }
                    ev
                };

                // Keep clock updated before processing keystroke.
                if self.session.is_silent() {
                    key_ev.text_before_caret = None;
                    key_ev.text_after_caret = None;
                }

                let actions = self.session.handle(SessionEvent::Key(key_ev));
                let handled = self.apply_actions(actions, answer_rx).await;
                let _ = reply.send(handled.unwrap_or(false));
            }
            EngineCmd::FocusIn {
                ic_path,
                client,
                reply,
            } => {
                self.enabled = true;
                // If another context was active without FocusOut, wipe its ephemeral context cleanly.
                if let Some(prev_key) = self.active_ic.as_deref() {
                    if prev_key != ic_path {
                        if let Some(prev) = self.contexts.get_mut(prev_key) {
                            prev.repeat_tracker.clear();
                            prev.surrounding_before = None;
                            prev.surrounding_after = None;
                            prev.last_committed = None;
                        }
                    }
                }

                let default_caps = self.default_capabilities;
                let meta = self
                    .contexts
                    .entry(ic_path.clone())
                    .or_insert_with(|| InputContextMeta::new(default_caps, client.clone()));
                if !client.is_empty() {
                    meta.client = client;
                }
                meta.repeat_tracker.clear();
                meta.last_committed = None;
                let focus_ctx = meta.focus_context();
                let wants_surrounding = meta.supports_surrounding();

                self.active_ic = Some(ic_path);
                self.last_focus_ctx = Some(focus_ctx);

                let actions = self.session.handle(SessionEvent::FocusIn(focus_ctx));
                let _ = self.apply_actions(actions, answer_rx).await;
                self.register_properties_if_needed().await;
                if wants_surrounding {
                    self.emit(OutboundSignal::RequireSurroundingText).await;
                }
                let _ = reply.send(());
            }
            EngineCmd::FocusOut { ic_path, reply } => {
                // Ignore stale FocusOutId belonging to a context that already lost focus.
                if let Some(ref target_ic) = ic_path {
                    if self.active_ic.as_deref() != Some(target_ic.as_str()) {
                        let _ = reply.send(());
                        return false;
                    }
                }
                if let Some(key) = self.active_ic.take() {
                    if let Some(meta) = self.contexts.get_mut(&key) {
                        meta.repeat_tracker.clear();
                        meta.surrounding_before = None;
                        meta.surrounding_after = None;
                        meta.last_committed = None;
                    }
                }
                self.last_focus_ctx = None;
                self.latest_generation.fetch_add(1, Ordering::AcqRel);
                let actions = self.session.handle(SessionEvent::FocusOut);
                let _ = self.apply_actions(actions, answer_rx).await;
                self.hub.engine.end_input_session();
                self.flush_learning_if_quiet();
                let _ = reply.send(());
            }
            EngineCmd::Reset { reply } => {
                if let Some(key) = self.active_ic.as_deref() {
                    if let Some(meta) = self.contexts.get_mut(key) {
                        meta.repeat_tracker.clear();
                        meta.last_committed = None;
                    }
                }
                let actions = self.session.handle(SessionEvent::CaretMoved);
                let _ = self.apply_actions(actions, answer_rx).await;
                let _ = reply.send(());
            }
            EngineCmd::Enable { reply } => {
                self.enabled = true;
                self.properties_registered = false;
                self.register_properties_if_needed().await;
                self.emit(OutboundSignal::RequireSurroundingText).await;
                let _ = reply.send(());
            }
            EngineCmd::Disable { reply } => {
                self.enabled = false;
                if let Some(key) = self.active_ic.take() {
                    if let Some(meta) = self.contexts.get_mut(&key) {
                        meta.repeat_tracker.clear();
                        meta.surrounding_before = None;
                        meta.surrounding_after = None;
                        meta.last_committed = None;
                    }
                }
                self.last_focus_ctx = None;
                let actions = self.session.handle(SessionEvent::FocusOut);
                let _ = self.apply_actions(actions, answer_rx).await;
                self.hub.engine.end_input_session();
                self.hub.flush_learning_now();
                let _ = reply.send(());
            }
            EngineCmd::SetCapabilities { caps, reply } => {
                self.default_capabilities = caps;
                let ic_key = self.ensure_active_ic();
                if let Some(meta) = self.contexts.get_mut(&ic_key) {
                    meta.capabilities = caps;
                    if !meta.supports_surrounding() {
                        meta.surrounding_before = None;
                        meta.surrounding_after = None;
                    }
                }
                self.resync_focus_context_if_changed(answer_rx).await;
                if (caps & IBUS_CAP_SURROUNDING_TEXT) != 0 {
                    self.emit(OutboundSignal::RequireSurroundingText).await;
                }
                let _ = reply.send(());
            }
            EngineCmd::SetContentType {
                purpose,
                hints,
                reply,
            } => {
                let ic_key = self.ensure_active_ic();
                if let Some(meta) = self.contexts.get_mut(&ic_key) {
                    meta.purpose = purpose;
                    meta.hints = hints;
                }
                self.resync_focus_context_if_changed(answer_rx).await;
                let _ = reply.send(());
            }
            EngineCmd::GetContentType { reply } => {
                let val = self
                    .active_ic
                    .as_deref()
                    .and_then(|k| self.contexts.get(k))
                    .map(|m| (m.purpose, m.hints))
                    .unwrap_or((IBUS_INPUT_PURPOSE_FREE_FORM, 0));
                let _ = reply.send(val);
            }
            EngineCmd::SetSurroundingText {
                text,
                cursor_pos,
                anchor_pos,
                reply,
            } => {
                let ic_key = self.ensure_active_ic();
                let mut caret_jumped = false;
                if let Some(meta) = self.contexts.get_mut(&ic_key) {
                    if meta.supports_surrounding() {
                        let (before, after) = split_at_char_index(&text, cursor_pos as usize);
                        let has_selection = cursor_pos != anchor_pos;
                        if has_selection {
                            caret_jumped = true;
                        } else if let Some(ref committed) = meta.last_committed {
                            if !before.ends_with(committed.as_str()) {
                                caret_jumped = true;
                            }
                        }
                        meta.surrounding_before = Some(before);
                        meta.surrounding_after = Some(after);
                    }
                }
                if caret_jumped && !self.session.is_composing() {
                    let actions = self.session.handle(SessionEvent::CaretMoved);
                    let _ = self.apply_actions(actions, answer_rx).await;
                }
                let _ = reply.send(());
            }
            EngineCmd::CandidateClicked {
                index,
                button,
                reply,
            } => {
                // Only primary mouse button (1) or synthetic click (0) commits a candidate.
                if button == 0 || button == 1 {
                    let actions = self.session.handle(SessionEvent::CandidateClicked {
                        index: index as usize,
                    });
                    let _ = self.apply_actions(actions, answer_rx).await;
                }
                let _ = reply.send(());
            }
            EngineCmd::CursorMove { delta, reply } => {
                let phys = if delta > 0 {
                    PhysicalKey::ArrowDown
                } else {
                    PhysicalKey::ArrowUp
                };
                let ev = KeyEvent::press(phys, None, Modifiers::NONE);
                let actions = self.session.handle(SessionEvent::Key(ev));
                let _ = self.apply_actions(actions, answer_rx).await;
                let _ = reply.send(());
            }
            EngineCmd::PropertyActivate { name, state, reply } => {
                self.handle_property_activate(&name, state, answer_rx).await;
                let _ = reply.send(());
            }
            EngineCmd::Destroy { reply } => {
                let actions = self.session.handle(SessionEvent::FocusOut);
                let _ = self.apply_actions(actions, answer_rx).await;
                self.hub.engine.end_input_session();
                self.hub.flush_learning_now();
                let _ = reply.send(());
                return true;
            }
        }

        false
    }

    fn ensure_active_ic(&mut self) -> String {
        if let Some(ref active) = self.active_ic {
            return active.clone();
        }
        let default_key = String::new();
        let default_caps = self.default_capabilities;
        self.contexts
            .entry(default_key.clone())
            .or_insert_with(|| InputContextMeta::new(default_caps, String::new()));
        self.active_ic = Some(default_key.clone());
        default_key
    }

    async fn resync_focus_context_if_changed(
        &mut self,
        answer_rx: &mut mpsc::UnboundedReceiver<EngineAnswer>,
    ) {
        let Some(ref key) = self.active_ic else {
            return;
        };
        let Some(meta) = self.contexts.get(key) else {
            return;
        };
        let next_ctx = meta.focus_context();
        if self.last_focus_ctx == Some(next_ctx) {
            return;
        }
        self.last_focus_ctx = Some(next_ctx);
        let actions = self.session.handle(SessionEvent::FocusIn(next_ctx));
        let _ = self.apply_actions(actions, answer_rx).await;
    }

    async fn handle_property_activate(
        &mut self,
        name: &str,
        state: u32,
        answer_rx: &mut mpsc::UnboundedReceiver<EngineAnswer>,
    ) {
        if name == PROP_KEY_LEARNING {
            let new_enabled = state == PROP_STATE_CHECKED;
            let new_session_settings = {
                let mut s = self.hub.settings.write().unwrap_or_else(|e| e.into_inner());
                s.learning_enabled = new_enabled;
                s.to_session_settings()
            };
            if let Ok(mut store) = self.hub.learning.lock() {
                store.set_enabled(new_enabled);
                if new_enabled {
                    let _ = store.load_if_enabled(&self.hub.engine);
                }
            }
            let actions = self
                .session
                .handle(SessionEvent::UpdateSettings(new_session_settings));
            let _ = self.apply_actions(actions, answer_rx).await;
            self.emit(OutboundSignal::UpdateProperty(build_learning_property(
                new_enabled,
            )))
            .await;
            return;
        }

        if let Some(new_mode) = mode_for_property_key(name) {
            if state != PROP_STATE_CHECKED {
                return;
            }
            let new_session_settings = {
                let mut s = self.hub.settings.write().unwrap_or_else(|e| e.into_inner());
                s.apply_typing_mode(new_mode);
                s.to_session_settings()
            };
            let prev_active = self.session.active_mode();
            // Session::update_settings only switches active_mode when new_settings.mode differs
            // from self.settings.mode; if the user previously toggled to English via shortcut,
            // align through prev_active first so selecting new_mode from the menu always applies.
            if prev_active != new_mode && self.session.settings().mode == new_mode {
                let mut interim = new_session_settings.clone();
                interim.mode = prev_active;
                let _ = self.session.handle(SessionEvent::UpdateSettings(interim));
            }
            let actions = self
                .session
                .handle(SessionEvent::UpdateSettings(new_session_settings));
            let emitted_mode_change = actions.iter().any(|a| matches!(a, Action::ModeChanged(_)));
            let _ = self.apply_actions(actions, answer_rx).await;
            if !emitted_mode_change {
                self.emit(OutboundSignal::UpdateProperty(build_mode_menu_property(
                    self.session.active_mode(),
                )))
                .await;
            }
        }
    }

    async fn register_properties_if_needed(&mut self) {
        if self.properties_registered {
            return;
        }
        let learning_enabled = self
            .hub
            .settings
            .read()
            .map(|s| s.learning_enabled)
            .unwrap_or(true);
        let props = build_engine_prop_list(self.session.active_mode(), learning_enabled);
        self.emit(OutboundSignal::RegisterProperties(props)).await;
        self.properties_registered = true;
    }

    fn apply_actions<'a>(
        &'a mut self,
        actions: Vec<Action>,
        answer_rx: &'a mut mpsc::UnboundedReceiver<EngineAnswer>,
    ) -> std::pin::Pin<Box<dyn std::future::Future<Output = Option<bool>> + Send + 'a>> {
        Box::pin(async move {
            let mut key_handled: Option<bool> = None;

            for action in actions {
                match action {
                    Action::SetPreedit { text, caret_utf16 } => {
                        let cursor_chars = utf16_offset_to_char_offset(&text, caret_utf16);
                        let ibus_text = ibus_text_underlined(&text);
                        self.emit(OutboundSignal::UpdatePreeditText {
                            text: ibus_text,
                            cursor_pos: cursor_chars,
                            visible: true,
                            mode: IBUS_ENGINE_PREEDIT_COMMIT,
                        })
                        .await;
                    }
                    Action::ClearPreedit => {
                        self.emit(OutboundSignal::UpdatePreeditText {
                            text: ibus_text_plain(""),
                            cursor_pos: 0,
                            visible: false,
                            mode: IBUS_ENGINE_PREEDIT_CLEAR,
                        })
                        .await;
                        self.emit(OutboundSignal::HidePreeditText).await;
                    }
                    Action::DeleteBeforeCaret(n_utf16) => {
                        let n_chars = self.compute_delete_chars(n_utf16);
                        if n_chars > 0 {
                            let offset = -(i32::try_from(n_chars).unwrap_or(i32::MAX));
                            self.emit(OutboundSignal::DeleteSurroundingText {
                                offset,
                                nchars: n_chars,
                            })
                            .await;
                            self.trim_cached_surrounding(n_chars as usize);
                        }
                    }
                    Action::CommitText(text) => {
                        self.emit(OutboundSignal::CommitText(ibus_text_plain(&text)))
                            .await;
                        self.record_committed_in_context(&text);
                    }
                    Action::ShowCandidates(list) | Action::UpdateCandidates(list) => {
                        self.emit_candidates(&list).await;
                    }
                    Action::HideCandidates => {
                        self.emit(OutboundSignal::HideLookupTable).await;
                        self.emit(OutboundSignal::HideAuxiliaryText).await;
                    }
                    Action::RequestEngine(req) => {
                        self.latest_generation
                            .store(req.generation, Ordering::Release);
                        let _ = self.hub.worker_tx.send(WorkerJob {
                            session_generation: req.generation,
                            latest_generation: Arc::clone(&self.latest_generation),
                            request: req.request,
                            reply_tx: self.answer_tx.clone(),
                        });
                    }
                    Action::WaitForEngine {
                        generation,
                        timeout_ms,
                    } => {
                        let deadline = tokio::time::Instant::now()
                            + Duration::from_millis(u64::from(timeout_ms));
                        let matched = loop {
                            let remaining =
                                deadline.saturating_duration_since(tokio::time::Instant::now());
                            if remaining.is_zero() {
                                break None;
                            }
                            match tokio::time::timeout(remaining, answer_rx.recv()).await {
                                Ok(Some(ans)) if ans.generation == generation => break Some(ans),
                                Ok(Some(_stale)) => continue,
                                Ok(None) | Err(_) => break None,
                            }
                        };

                        let followup = match matched {
                            Some(ans) => self.session.handle(SessionEvent::EngineAnswer(ans)),
                            None => self
                                .session
                                .handle(SessionEvent::EngineWaitTimedOut { generation }),
                        };
                        if let Some(h) = self.apply_actions(followup, answer_rx).await {
                            key_handled = Some(h);
                        }
                    }
                    Action::SwallowKey => {
                        key_handled = Some(true);
                    }
                    Action::PassThroughKey => {
                        key_handled = Some(false);
                    }
                    Action::Learn(learn_action) => {
                        let mut any_mutated = false;
                        for mutation in learn_action.into_overlay_mutations() {
                            match self.hub.engine.mutate_overlay(mutation) {
                                Ok(true) => any_mutated = true,
                                Ok(false) | Err(CoreError::Unsupported { .. }) => {}
                                Err(_) => {}
                            }
                        }
                        if any_mutated {
                            if let Ok(mut store) = self.hub.learning.lock() {
                                store.mark_dirty(Instant::now());
                            }
                        }
                    }
                    Action::ModeChanged(mode) => {
                        let mut in_english_default_field = false;
                        if let Some(ref key) = self.active_ic {
                            if let Some(meta) = self.contexts.get_mut(key) {
                                if map_content_type(meta.purpose, meta.hints, &meta.client)
                                    .field_kind
                                    .defaults_to_english()
                                {
                                    in_english_default_field = true;
                                    meta.mode_override =
                                        if mode.is_english() { None } else { Some(mode) };
                                }
                            }
                        }
                        if !in_english_default_field && !self.session.is_silent() {
                            let synced_settings = {
                                let mut s =
                                    self.hub.settings.write().unwrap_or_else(|e| e.into_inner());
                                s.apply_typing_mode(mode);
                                s.to_session_settings()
                            };
                            if self.session.settings().mode != synced_settings.mode {
                                let _ = self
                                    .session
                                    .handle(SessionEvent::UpdateSettings(synced_settings));
                            }
                        }
                        self.emit(OutboundSignal::UpdateProperty(build_mode_menu_property(
                            mode,
                        )))
                        .await;
                    }
                }
            }

            key_handled
        })
    }

    async fn emit_candidates(&self, list: &CandidateList) {
        let roman = sanitize_display_text(&list.roman);
        if !roman.is_empty() {
            self.emit(OutboundSignal::UpdateAuxiliaryText {
                text: ibus_text_plain(&roman),
                visible: true,
            })
            .await;
        } else {
            self.emit(OutboundSignal::HideAuxiliaryText).await;
        }
        let table = ibus_lookup_table_variant(list, self.list_size);
        self.emit(OutboundSignal::UpdateLookupTable {
            table,
            visible: true,
        })
        .await;
    }

    async fn emit(&self, signal: OutboundSignal) {
        (self.sink)(signal).await;
    }

    fn compute_delete_chars(&self, n_utf16: u32) -> u32 {
        let Some(ref key) = self.active_ic else {
            return n_utf16;
        };
        let Some(meta) = self.contexts.get(key) else {
            return n_utf16;
        };
        let source = meta
            .surrounding_before
            .as_deref()
            .or(meta.last_committed.as_deref());
        let Some(text) = source else {
            return n_utf16;
        };

        let mut remaining_utf16 = n_utf16;
        let mut chars_count = 0u32;
        for ch in text.chars().rev() {
            if remaining_utf16 == 0 {
                break;
            }
            let w = u32::try_from(ch.len_utf16()).unwrap_or(1);
            remaining_utf16 = remaining_utf16.saturating_sub(w);
            chars_count = chars_count.saturating_add(1);
        }
        if remaining_utf16 > 0 {
            chars_count.saturating_add(remaining_utf16)
        } else {
            chars_count
        }
    }

    fn trim_cached_surrounding(&mut self, n_chars: usize) {
        if let Some(ref key) = self.active_ic {
            if let Some(meta) = self.contexts.get_mut(key) {
                meta.last_committed = None;
                if let Some(ref mut before) = meta.surrounding_before {
                    for _ in 0..n_chars {
                        if before.pop().is_none() {
                            break;
                        }
                    }
                }
            }
        }
    }

    fn record_committed_in_context(&mut self, text: &str) {
        if let Some(ref key) = self.active_ic {
            if let Some(meta) = self.contexts.get_mut(key) {
                meta.last_committed = Some(text.to_owned());
                if let Some(ref mut before) = meta.surrounding_before {
                    before.push_str(text);
                }
            }
        }
    }

    fn flush_learning_if_quiet(&self) {
        if let Ok(mut store) = self.hub.learning.lock() {
            let _ = store.flush_if_quiet(Instant::now(), &self.hub.engine);
        }
    }
}

fn utf16_offset_to_char_offset(text: &str, utf16_offset: u32) -> u32 {
    let mut seen_utf16 = 0u32;
    let mut chars = 0u32;
    for ch in text.chars() {
        if seen_utf16 >= utf16_offset {
            break;
        }
        seen_utf16 = seen_utf16.saturating_add(u32::try_from(ch.len_utf16()).unwrap_or(1));
        chars = chars.saturating_add(1);
    }
    chars
}

fn split_at_char_index(text: &str, char_idx: usize) -> (String, String) {
    let byte_idx = text
        .char_indices()
        .nth(char_idx)
        .map(|(idx, _)| idx)
        .unwrap_or(text.len());
    (text[..byte_idx].to_owned(), text[byte_idx..].to_owned())
}
