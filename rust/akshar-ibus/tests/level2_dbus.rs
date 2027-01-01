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

//! Level 2 tests: the real `akshar-ibus` engine speaking over a private `dbus-daemon`
//! to a scripted fake IBus daemon (never touching the user's real session bus).
//!
//! Includes:
//! - End-to-end D-Bus protocol tests against the spawned `ibus-engine-akshar` binary
//!   (stub mode under default features; full typing, lookup table, click, Backspace
//!   restore, shortcut, password/private fields, multi-context isolation, and slow-engine
//!   bounded wait tests under `--features dev-word-table-engine`).
//! - 20,000 seeded random key sequences over a real private D-Bus verifying zero lost,
//!   zero doubled, and zero reordered letters.

use std::fs;
use std::io::{BufRead, BufReader};
use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use akshar_core::traits::{
    EnglishLexiconStore, NepaliLexiconStore, OverlayView, TranslitContext, TransliteratorEngine,
};
use akshar_core::{
    AksharEngine, CancelCheck, Candidate, CandidateKind, CoreResult, EngineSubsystems,
};
use akshar_desktop::{build_engine, discover_assets, load_assets, DesktopSettings, LearningStore};
use akshar_ibus::keymap::{KEY_BACKSPACE, KEY_DOWN, KEY_ESCAPE, KEY_RETURN, KEY_TAB};
use akshar_ibus::protocol::{
    parse_ibus_text, IBUS_CAP_SURROUNDING_TEXT, IBUS_CONTROL_MASK, IBUS_FACTORY_PATH,
    IBUS_INPUT_HINT_PRIVATE, IBUS_INPUT_PURPOSE_EMAIL, IBUS_INPUT_PURPOSE_FREE_FORM,
    IBUS_INPUT_PURPOSE_NUMBER, IBUS_INPUT_PURPOSE_PASSWORD, IBUS_INPUT_PURPOSE_PIN,
    IBUS_INPUT_PURPOSE_TERMINAL, IBUS_INPUT_PURPOSE_URL, IBUS_MOD1_MASK, IBUS_RELEASE_MASK,
    PROP_KEY_LEARNING, PROP_KEY_MODE_MENU, PROP_KEY_MODE_ROMANIZED_MIXED,
    PROP_KEY_MODE_ROMANIZED_NEPALI, PROP_STATE_CHECKED,
};
use akshar_ibus::{serve_ibus_engine, EngineHub, EngineHubConfig, ServeOptions};
use tokio::sync::{mpsc, watch};
use zbus::zvariant::{OwnedObjectPath, OwnedValue, Value};
use zbus::{Connection, MatchRule, MessageStream};

static TEST_SEQ: AtomicU64 = AtomicU64::new(1);

fn scratch_dir(label: &str) -> PathBuf {
    let base = std::env::var_os("AKSHAR_SCRATCH")
        .map(PathBuf::from)
        .unwrap_or_else(std::env::temp_dir);
    let seq = TEST_SEQ.fetch_add(1, Ordering::Relaxed);
    let dir = base.join(format!("ib2-{label}-{}-{seq}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).expect("create level2 scratch dir");
    dir
}

/// Owns a private `dbus-daemon` instance on a Unix socket inside scratch space.
struct PrivateDbus {
    dir: PathBuf,
    address: String,
    child: Child,
}

impl PrivateDbus {
    fn start(label: &str) -> Self {
        let dir = scratch_dir(label);
        let sock = dir.join("b.sock");
        let addr_flag = format!("--address=unix:path={}", sock.display());
        let mut child = Command::new("dbus-daemon")
            .args([
                "--session",
                &addr_flag,
                "--print-address=1",
                "--nofork",
                "--nopidfile",
                "--nosyslog",
            ])
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .spawn()
            .expect("spawn private dbus-daemon");

        let stdout = child.stdout.take().expect("dbus-daemon stdout");
        let mut reader = BufReader::new(stdout);
        let mut address = String::new();
        reader
            .read_line(&mut address)
            .expect("read private dbus address");
        let address = address.trim().to_owned();
        if !address.starts_with("unix:path=") {
            let mut err_buf = String::new();
            if let Some(mut se) = child.stderr.take() {
                let _ = std::io::Read::read_to_string(&mut se, &mut err_buf);
            }
            panic!("unexpected dbus-daemon address: {address:?}, stderr: {err_buf:?}");
        }
        Self {
            dir,
            address,
            child,
        }
    }
}

impl Drop for PrivateDbus {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
        let _ = fs::remove_dir_all(&self.dir);
    }
}

/// Captured D-Bus signals emitted by `org.freedesktop.IBus.Engine`.
#[derive(Debug, Clone)]
#[allow(dead_code)]
enum CapturedSignal {
    CommitText(String),
    UpdatePreedit {
        text: String,
        cursor_pos: u32,
        visible: bool,
        mode: u32,
    },
    HidePreedit,
    UpdateAuxiliary {
        text: String,
        visible: bool,
    },
    HideAuxiliary,
    UpdateLookupTable {
        candidates: Vec<String>,
        labels: Vec<String>,
        cursor_pos: u32,
        visible: bool,
    },
    HideLookupTable,
    DeleteSurrounding {
        offset: i32,
        nchars: u32,
    },
    RequireSurrounding,
    RegisterProperties(Vec<String>),
    UpdateProperty {
        key: String,
        symbol: String,
        state: u32,
    },
}

fn parse_lookup_table_signal(val: &OwnedValue) -> Option<(Vec<String>, Vec<String>, u32)> {
    let inner: &Value<'_> = val;
    let Value::Structure(s) = inner else {
        return None;
    };
    let f = s.fields();
    if f.len() < 9 {
        return None;
    }
    let cursor_pos = match &f[3] {
        Value::U32(c) => *c,
        _ => return None,
    };
    let extract_texts = |v: &Value<'_>| -> Vec<String> {
        let Value::Array(arr) = v else {
            return Vec::new();
        };
        arr.iter()
            .filter_map(|item| {
                let inner_val = match item {
                    Value::Value(b) => b.as_ref(),
                    other => other,
                };
                let owned = OwnedValue::try_from(inner_val.try_clone().ok()?).ok()?;
                parse_ibus_text(&owned)
            })
            .collect()
    };
    Some((extract_texts(&f[7]), extract_texts(&f[8]), cursor_pos))
}

fn parse_property_summary(val: &Value<'_>) -> Option<(String, String, u32)> {
    let inner = match val {
        Value::Value(b) => b.as_ref(),
        other => other,
    };
    let Value::Structure(s) = inner else {
        return None;
    };
    let f = s.fields();
    if f.len() < 12 {
        return None;
    }
    let key = match &f[2] {
        Value::Str(k) => k.as_str().to_owned(),
        _ => return None,
    };
    let state = match &f[9] {
        Value::U32(st) => *st,
        _ => return None,
    };
    let sym_val = match &f[11] {
        Value::Value(b) => OwnedValue::try_from(b.as_ref().try_clone().ok()?).ok()?,
        other => OwnedValue::try_from(other.try_clone().ok()?).ok()?,
    };
    let symbol = parse_ibus_text(&sym_val).unwrap_or_default();
    Some((key, symbol, state))
}

fn parse_prop_list_keys(val: &OwnedValue) -> Vec<String> {
    let inner: &Value<'_> = val;
    let Value::Structure(s) = inner else {
        return Vec::new();
    };
    let f = s.fields();
    if f.len() < 3 {
        return Vec::new();
    }
    let Value::Array(arr) = &f[2] else {
        return Vec::new();
    };
    arr.iter()
        .filter_map(|item| parse_property_summary(item).map(|(k, _, _)| k))
        .collect()
}

struct ChildGuard(Child);
impl Drop for ChildGuard {
    fn drop(&mut self) {
        let _ = self.0.kill();
        let _ = self.0.wait();
    }
}

/// Scripted fake IBus daemon talking to one exported `org.freedesktop.IBus.Engine` object.
struct FakeIbusEngineClient {
    conn: Connection,
    bus_name: String,
    engine_path: OwnedObjectPath,
    sig_rx: mpsc::UnboundedReceiver<CapturedSignal>,
    _sig_task: tokio::task::JoinHandle<()>,
}

impl FakeIbusEngineClient {
    async fn attach(address: &str, bus_name: &str, engine_name: &str) -> Self {
        Self::attach_with_member(address, bus_name, engine_name, None).await
    }

    async fn attach_commits_only(address: &str, bus_name: &str, engine_name: &str) -> Self {
        Self::attach_with_member(address, bus_name, engine_name, Some("CommitText")).await
    }

    async fn attach_with_member(
        address: &str,
        bus_name: &str,
        engine_name: &str,
        member_filter: Option<&str>,
    ) -> Self {
        let conn = zbus::connection::Builder::address(address)
            .expect("valid private address")
            .build()
            .await
            .expect("connect fake daemon");

        // Wait up to 15s for the engine process to load assets and own bus_name
        // (debug builds under parallel test contention can take several seconds).
        let deadline = Instant::now() + Duration::from_secs(15);
        let engine_path: OwnedObjectPath = loop {
            match conn
                .call_method(
                    Some(bus_name),
                    IBUS_FACTORY_PATH,
                    Some("org.freedesktop.IBus.Factory"),
                    "CreateEngine",
                    &(engine_name,),
                )
                .await
            {
                Ok(reply) => break reply.body().deserialize().expect("engine path"),
                Err(_) if Instant::now() < deadline => {
                    tokio::time::sleep(Duration::from_millis(20)).await;
                }
                Err(err) => panic!("CreateEngine failed on {bus_name}: {err}"),
            }
        };

        let mut rule_builder = MatchRule::builder()
            .msg_type(zbus::message::Type::Signal)
            .interface("org.freedesktop.IBus.Engine")
            .expect("valid interface")
            .path(engine_path.as_str())
            .expect("valid path");
        if let Some(m) = member_filter {
            rule_builder = rule_builder.member(m).expect("valid member");
        }
        let rule = rule_builder.build();
        let mut stream = MessageStream::for_match_rule(rule, &conn, Some(4096))
            .await
            .expect("subscribe engine signals");

        let (sig_tx, sig_rx) = mpsc::unbounded_channel();
        let sig_task = tokio::spawn(async move {
            use futures_lite::StreamExt;
            while let Some(Ok(msg)) = stream.next().await {
                let header = msg.header();
                let Some(member) = header.member() else {
                    continue;
                };
                let parsed = match member.as_str() {
                    "CommitText" => msg
                        .body()
                        .deserialize::<(OwnedValue,)>()
                        .ok()
                        .and_then(|(v,)| parse_ibus_text(&v))
                        .map(CapturedSignal::CommitText),
                    "UpdatePreeditText" => msg
                        .body()
                        .deserialize::<(OwnedValue, u32, bool, u32)>()
                        .ok()
                        .and_then(|(v, cursor_pos, visible, mode)| {
                            Some(CapturedSignal::UpdatePreedit {
                                text: parse_ibus_text(&v)?,
                                cursor_pos,
                                visible,
                                mode,
                            })
                        }),
                    "HidePreeditText" => Some(CapturedSignal::HidePreedit),
                    "UpdateAuxiliaryText" => msg
                        .body()
                        .deserialize::<(OwnedValue, bool)>()
                        .ok()
                        .and_then(|(v, visible)| {
                            Some(CapturedSignal::UpdateAuxiliary {
                                text: parse_ibus_text(&v)?,
                                visible,
                            })
                        }),
                    "HideAuxiliaryText" => Some(CapturedSignal::HideAuxiliary),
                    "UpdateLookupTable" => msg
                        .body()
                        .deserialize::<(OwnedValue, bool)>()
                        .ok()
                        .and_then(|(v, visible)| {
                            let (candidates, labels, cursor_pos) = parse_lookup_table_signal(&v)?;
                            Some(CapturedSignal::UpdateLookupTable {
                                candidates,
                                labels,
                                cursor_pos,
                                visible,
                            })
                        }),
                    "HideLookupTable" => Some(CapturedSignal::HideLookupTable),
                    "DeleteSurroundingText" => {
                        msg.body()
                            .deserialize::<(i32, u32)>()
                            .ok()
                            .map(|(offset, nchars)| CapturedSignal::DeleteSurrounding {
                                offset,
                                nchars,
                            })
                    }
                    "RequireSurroundingText" => Some(CapturedSignal::RequireSurrounding),
                    "RegisterProperties" => {
                        msg.body().deserialize::<(OwnedValue,)>().ok().map(|(v,)| {
                            CapturedSignal::RegisterProperties(parse_prop_list_keys(&v))
                        })
                    }
                    "UpdateProperty" => {
                        msg.body()
                            .deserialize::<(OwnedValue,)>()
                            .ok()
                            .and_then(|(v,)| {
                                let val: &Value<'_> = &v;
                                let (key, symbol, state) = parse_property_summary(val)?;
                                Some(CapturedSignal::UpdateProperty { key, symbol, state })
                            })
                    }
                    _ => None,
                };
                if let Some(sig) = parsed {
                    if sig_tx.send(sig).is_err() {
                        break;
                    }
                }
            }
        });

        Self {
            conn,
            bus_name: bus_name.to_owned(),
            engine_path,
            sig_rx,
            _sig_task: sig_task,
        }
    }

    async fn call_void(&self, method: &str) {
        self.conn
            .call_method(
                Some(self.bus_name.as_str()),
                self.engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                method,
                &(),
            )
            .await
            .unwrap_or_else(|e| panic!("{method} failed: {e}"));
    }

    async fn enable(&self) {
        self.call_void("Enable").await;
    }

    #[allow(dead_code)]
    async fn disable(&self) {
        self.call_void("Disable").await;
    }

    async fn focus_in_id(&self, ic: &str, client: &str) {
        self.conn
            .call_method(
                Some(self.bus_name.as_str()),
                self.engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "FocusInId",
                &(ic, client),
            )
            .await
            .expect("FocusInId");
    }

    #[allow(dead_code)]
    async fn focus_out_id(&self, ic: &str) {
        self.conn
            .call_method(
                Some(self.bus_name.as_str()),
                self.engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "FocusOutId",
                &(ic,),
            )
            .await
            .expect("FocusOutId");
    }

    #[allow(dead_code)]
    async fn set_capabilities(&self, caps: u32) {
        self.conn
            .call_method(
                Some(self.bus_name.as_str()),
                self.engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "SetCapabilities",
                &(caps,),
            )
            .await
            .expect("SetCapabilities");
    }

    async fn set_content_type(&self, purpose: u32, hints: u32) {
        let val = Value::from((purpose, hints));
        self.conn
            .call_method(
                Some(self.bus_name.as_str()),
                self.engine_path.as_str(),
                Some("org.freedesktop.DBus.Properties"),
                "Set",
                &("org.freedesktop.IBus.Engine", "ContentType", val),
            )
            .await
            .expect("Set ContentType property");
    }

    async fn get_bool_prop(&self, prop: &str) -> bool {
        let reply = self
            .conn
            .call_method(
                Some(self.bus_name.as_str()),
                self.engine_path.as_str(),
                Some("org.freedesktop.DBus.Properties"),
                "Get",
                &("org.freedesktop.IBus.Engine", prop),
            )
            .await
            .expect("Get property");
        let (val,): (OwnedValue,) = reply.body().deserialize().expect("prop variant");
        let inner: &Value<'_> = &val;
        match inner {
            Value::Bool(b) => *b,
            other => panic!("expected bool for {prop}, got {other:?}"),
        }
    }

    #[allow(dead_code)]
    async fn set_surrounding_text(&self, text: &str, cursor_pos: u32, anchor_pos: u32) {
        self.conn
            .call_method(
                Some(self.bus_name.as_str()),
                self.engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "SetSurroundingText",
                &(
                    akshar_ibus::protocol::ibus_text_plain(text),
                    cursor_pos,
                    anchor_pos,
                ),
            )
            .await
            .expect("SetSurroundingText");
    }

    async fn process_key(&self, keyval: u32, keycode: u32, state: u32) -> bool {
        let reply = self
            .conn
            .call_method(
                Some(self.bus_name.as_str()),
                self.engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "ProcessKeyEvent",
                &(keyval, keycode, state),
            )
            .await
            .expect("ProcessKeyEvent");
        reply.body().deserialize().expect("bool reply")
    }

    async fn tap_key(&self, keyval: u32, keycode: u32, state: u32) -> bool {
        let handled = self.process_key(keyval, keycode, state).await;
        let _ = self
            .process_key(keyval, keycode, state | IBUS_RELEASE_MASK)
            .await;
        handled
    }

    #[allow(dead_code)]
    async fn candidate_clicked(&self, index: u32, button: u32, state: u32) {
        self.conn
            .call_method(
                Some(self.bus_name.as_str()),
                self.engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "CandidateClicked",
                &(index, button, state),
            )
            .await
            .expect("CandidateClicked");
    }

    #[allow(dead_code)]
    async fn property_activate(&self, name: &str, state: u32) {
        self.conn
            .call_method(
                Some(self.bus_name.as_str()),
                self.engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "PropertyActivate",
                &(name, state),
            )
            .await
            .expect("PropertyActivate");
    }

    async fn destroy_factory(&self) {
        let _ = self
            .conn
            .call_method(
                Some(self.bus_name.as_str()),
                IBUS_FACTORY_PATH,
                Some("org.freedesktop.IBus.Service"),
                "Destroy",
                &(),
            )
            .await;
    }

    async fn wait_signal_matching<F, T>(&mut self, timeout: Duration, mut pred: F) -> T
    where
        F: FnMut(&CapturedSignal) -> Option<T>,
    {
        let deadline = tokio::time::Instant::now() + timeout;
        let mut seen = Vec::new();
        loop {
            let rem = deadline.saturating_duration_since(tokio::time::Instant::now());
            if rem.is_zero() {
                panic!("timed out waiting for signal; seen={seen:?}");
            }
            match tokio::time::timeout(rem, self.sig_rx.recv()).await {
                Ok(Some(sig)) => {
                    if let Some(found) = pred(&sig) {
                        return found;
                    }
                    seen.push(sig);
                }
                Ok(None) => panic!("signal stream closed; seen={seen:?}"),
                Err(_) => panic!("timed out waiting for signal; seen={seen:?}"),
            }
        }
    }

    fn drain_signals(&mut self) -> Vec<CapturedSignal> {
        let mut out = Vec::new();
        while let Ok(sig) = self.sig_rx.try_recv() {
            out.push(sig);
        }
        out
    }
}

fn evdev_for_ascii(ch: char) -> u32 {
    match ch.to_ascii_lowercase() {
        'a' => 30,
        'b' => 48,
        'c' => 46,
        'd' => 32,
        'e' => 18,
        'f' => 33,
        'g' => 34,
        'h' => 35,
        'i' => 23,
        'j' => 36,
        'k' => 37,
        'l' => 38,
        'm' => 50,
        'n' => 49,
        'o' => 24,
        'p' => 25,
        'q' => 16,
        'r' => 19,
        's' => 31,
        't' => 20,
        'u' => 22,
        'v' => 47,
        'w' => 17,
        'x' => 45,
        'y' => 21,
        'z' => 44,
        ' ' => 57,
        ',' => 51,
        '.' => 52,
        '1' => 2,
        '2' => 3,
        '3' => 4,
        '4' => 5,
        '5' => 6,
        '0' => 11,
        _ => 0,
    }
}

/// Level 2 test against the real compiled `ibus-engine-akshar` binary running with default
/// (stub) core: verifies D-Bus registration, FocusId/ActiveSurroundingText properties,
/// graceful Roman fallback on `Unsupported`, password silence, and clean `Service.Destroy`.
#[tokio::test(flavor = "current_thread")]
async fn level2_spawned_default_binary_works_cleanly_over_private_dbus() {
    let bus = PrivateDbus::start("l2-default-bin");
    let cfg_dir = bus.dir.join("cfg");
    let state_dir = bus.dir.join("state");
    let bus_name = format!("org.freedesktop.IBus.AksharTest{}", std::process::id());

    let mut engine_proc = ChildGuard(
        Command::new(env!("CARGO_BIN_EXE_ibus-engine-akshar"))
            .args([
                "--ibus",
                "--address",
                &bus.address,
                "--bus-name",
                &bus_name,
                "--config-dir",
                cfg_dir.to_str().unwrap(),
                "--state-dir",
                state_dir.to_str().unwrap(),
            ])
            .stdout(Stdio::null())
            .stderr(Stdio::piped())
            .spawn()
            .expect("spawn ibus-engine-akshar"),
    );

    let mut client = FakeIbusEngineClient::attach(&bus.address, &bus_name, "akshar-ne").await;
    assert!(client.get_bool_prop("FocusId").await);
    assert!(client.get_bool_prop("ActiveSurroundingText").await);

    client.enable().await;
    client.focus_in_id("/ic/1", "test-app").await;

    // Default binary now runs the real AksharEngine and types real Nepali.
    for ch in "nepal".chars() {
        assert!(client.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
    }
    let _ = client
        .wait_signal_matching(Duration::from_secs(5), |s| match s {
            CapturedSignal::UpdateLookupTable {
                candidates,
                visible: true,
                ..
            } if !candidates.is_empty() && candidates[0] == "नेपाल" => Some(()),
            _ => None,
        })
        .await;
    assert!(client.tap_key(0x20, 57, 0).await);
    let committed = client
        .wait_signal_matching(Duration::from_secs(2), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    assert_eq!(committed, "नेपाल ");

    // Password field passes every key through untouched.
    client
        .set_content_type(IBUS_INPUT_PURPOSE_PASSWORD, 0)
        .await;
    assert!(!client.tap_key(u32::from(b's'), 31, 0).await);

    client.destroy_factory().await;
    let status = tokio::time::timeout(Duration::from_secs(3), async {
        loop {
            if let Some(st) = engine_proc.0.try_wait().expect("try_wait") {
                return st;
            }
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("engine exited cleanly on Factory.Destroy");
    assert!(status.success());
}

/// Bijective identity-tagged transliterator mapping any Roman word `W` -> `<W>` so every
/// single word and letter in 20,000+ randomized D-Bus sequences is checked unambiguously.
struct BijectiveTagTransliterator {
    delay_every_n: u64,
    delay: Duration,
    counter: AtomicU64,
}

impl TransliteratorEngine for BijectiveTagTransliterator {
    fn is_bypassed_token(
        &self,
        _token: &str,
        _lexicon: &dyn NepaliLexiconStore,
        _english: Option<&dyn EnglishLexiconStore>,
        _morphology: Option<&dyn akshar_core::traits::MorphologyAnalyzer>,
        _overlay: Option<&dyn OverlayView>,
    ) -> bool {
        false
    }

    fn learning_input_of(
        &self,
        token: &str,
        _lexicon: &dyn NepaliLexiconStore,
        _morphology: Option<&dyn akshar_core::traits::MorphologyAnalyzer>,
        _overlay: Option<&dyn OverlayView>,
    ) -> String {
        token.to_owned()
    }

    fn romanize_devanagari(&self, _word: &str) -> String {
        String::new()
    }

    fn curated_romanized_aliases(&self) -> Vec<String> {
        Vec::new()
    }

    fn direct_alias_candidates(&self, _lower_roman: &str) -> Option<Vec<String>> {
        None
    }

    fn transliterate(
        &self,
        ctx: &TranslitContext<'_>,
        _cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>> {
        let n = self.counter.fetch_add(1, Ordering::Relaxed);
        if self.delay_every_n > 0 && n.is_multiple_of(self.delay_every_n) {
            std::thread::sleep(self.delay);
        }
        Ok(vec![Candidate {
            text: format!("<{}>", ctx.romanized_word),
            secondary_text: None,
            raw_typed_text: Some(ctx.romanized_word.to_owned()),
            confidence: 0.99,
            kind: CandidateKind::Word,
            is_auto_commit: true,
            is_verbatim: false,
            is_eligible_for_user_removal: false,
        }])
    }

    fn devanagari_digits(&self, _raw: &str) -> Option<String> {
        None
    }

    fn number_digit_form(&self, _devanagari_word: &str) -> Option<String> {
        None
    }

    fn is_number_follower(&self, _devanagari_word: &str) -> bool {
        false
    }

    fn number_followers(&self, _previous_word: &str, _limit: usize) -> Vec<String> {
        Vec::new()
    }

    fn is_protected_number(&self, _word: &str) -> bool {
        false
    }
}

struct SplitMix64(u64);
impl SplitMix64 {
    fn next_u64(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }
    fn gen_range(&mut self, n: usize) -> usize {
        (self.next_u64() % (n as u64)) as usize
    }
}

/// Runs 20,000 seeded random key sequences through Level 2 over a real private D-Bus
/// across 4 concurrent isolated engine instances, verifying ZERO lost, ZERO doubled,
/// and ZERO reordered letters (including occasional slow replies triggering bounded timeout).
#[tokio::test(flavor = "multi_thread", worker_threads = 4)]
async fn level2_20000_random_key_sequences_zero_lost_doubled_or_reordered() {
    const TOTAL_SEQUENCES: usize = 20_000;
    const WORKERS: usize = 4;
    const PER_WORKER: usize = TOTAL_SEQUENCES / WORKERS;

    let bus = PrivateDbus::start("l2-rand20k");
    let bus_name = format!("org.freedesktop.IBus.AksharRand{}", std::process::id());

    let mut sub = EngineSubsystems::stub();
    sub.transliterator = Arc::new(BijectiveTagTransliterator {
        delay_every_n: 500,
        delay: Duration::from_millis(8),
        counter: AtomicU64::new(1),
    });
    let engine = Arc::new(AksharEngine::with_subsystems(sub));
    let settings = DesktopSettings {
        learning_enabled: false,
        engine_wait_timeout_ms: 5,
        ..DesktopSettings::default()
    };

    let hub = EngineHub::new(EngineHubConfig {
        engine,
        settings,
        learning: LearningStore::new(bus.dir.join("pers"), false, false),
    });

    let (shutdown_tx, shutdown_rx) = watch::channel(false);
    let serve_opts = ServeOptions {
        address: bus.address.clone(),
        bus_name: bus_name.clone(),
        register_component: false,
        exec_path: String::from("test"),
    };
    let server_handle = tokio::spawn(async move {
        serve_ibus_engine(hub, serve_opts, shutdown_rx)
            .await
            .expect("serve engine for 20k test");
    });

    let mut tasks = Vec::with_capacity(WORKERS);
    for worker_id in 0..WORKERS {
        let addr = bus.address.clone();
        let name = bus_name.clone();
        tasks.push(tokio::spawn(async move {
            let mut client =
                FakeIbusEngineClient::attach_commits_only(&addr, &name, "akshar-ne").await;
            client.enable().await;
            let ic_path = format!("/org/freedesktop/IBus/InputContext_{worker_id}");
            client.focus_in_id(&ic_path, "rand-editor").await;
            let _ = client.drain_signals();

            let mut rng = SplitMix64(0xD3B0_2027_0101_0000 ^ ((worker_id as u64 + 1) * 0x9E37));
            let mut total_words_verified = 0usize;
            let mut total_keys_sent = 0usize;

            for seq in 0..PER_WORKER {
                let word_count = 1 + usize::from(rng.gen_range(4) == 0);
                let mut doc = String::new();
                let mut expected: Vec<(String, char)> = Vec::with_capacity(word_count);

                for _ in 0..word_count {
                    let word_len = 1 + rng.gen_range(3);
                    let mut typed = String::with_capacity(word_len);
                    for _ in 0..word_len {
                        let ch = (b'a' + (rng.gen_range(26) as u8)) as char;
                        typed.push(ch);
                        let handled = client.process_key(u32::from(ch), evdev_for_ascii(ch), 0).await;
                        total_keys_sent += 1;
                        assert!(handled, "worker {worker_id} seq {seq}: letter must be swallowed");
                    }
                    // Occasionally press Backspace once while composing and verify the removed letter is gone!
                    if typed.len() > 1 && rng.gen_range(5) == 0 {
                        let handled = client.process_key(KEY_BACKSPACE, 14, 0).await;
                        total_keys_sent += 1;
                        assert!(handled, "composing backspace must be swallowed");
                        typed.pop();
                    }

                    // Pick terminator: Space (swallowed, appends ' '), Enter, Tab, or comma (pass-through).
                    let (term_kv, term_kc, sep, expect_swallowed) = match rng.gen_range(4) {
                        0 => (0x20, 57, ' ', true),
                        1 => (KEY_RETURN, 28, '\n', false),
                        2 => (KEY_TAB, 15, '\t', false),
                        _ => (u32::from(b','), 51, ',', false),
                    };
                    let handled = client.process_key(term_kv, term_kc, 0).await;
                    total_keys_sent += 1;
                    assert_eq!(
                        handled, expect_swallowed,
                        "worker {worker_id} seq {seq}: terminator handled mismatch for {sep:?}"
                    );
                    let committed = client
                        .wait_signal_matching(Duration::from_secs(2), |s| match s {
                            CapturedSignal::CommitText(t) => Some(t.clone()),
                            _ => None,
                        })
                        .await;
                    doc.push_str(&committed);
                    if !handled {
                        doc.push(sep);
                    }
                    expected.push((typed, sep));
                }

                // Verify exact word-by-word, letter-by-letter fidelity!
                let mut cursor = doc.as_str();
                for (roman, sep) in &expected {
                    let tagged = format!("<{roman}>");
                    if let Some(rest) = cursor.strip_prefix(&tagged) {
                        cursor = rest;
                    } else if let Some(rest) = cursor.strip_prefix(roman.as_str()) {
                        cursor = rest;
                    } else {
                        panic!(
                            "worker {worker_id} seq {seq}: lost/doubled/reordered letter! expected {tagged:?} or {roman:?}, got remaining {cursor:?} (full doc={doc:?})"
                        );
                    }
                    let Some(rest) = cursor.strip_prefix(*sep) else {
                        panic!(
                            "worker {worker_id} seq {seq}: missing/doubled separator {sep:?} in {doc:?}"
                        );
                    };
                    cursor = rest;
                    total_words_verified += 1;
                }
                assert!(
                    cursor.is_empty(),
                    "worker {worker_id} seq {seq}: unexpected trailing text {cursor:?} in {doc:?}"
                );
            }
            (total_words_verified, total_keys_sent)
        }));
    }

    let mut total_words = 0usize;
    let mut total_keys = 0usize;
    for t in tasks {
        let (w, k) = t.await.expect("worker succeeded");
        total_words += w;
        total_keys += k;
    }
    eprintln!(
        "level2 randomized: {TOTAL_SEQUENCES} sequences, {total_words} words, {total_keys} D-Bus key events verified with 0 lost/doubled/reordered letters"
    );
    assert!(total_words >= TOTAL_SEQUENCES);

    let _ = shutdown_tx.send(true);
    let _ = server_handle.await;
}

fn repo_ime_assets_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../app/src/main/assets/ime")
        .canonicalize()
        .expect("shipped ime assets directory exists")
}

/// Spawns the real default `ibus-engine-akshar` binary (WITHOUT `--dev-word-table-engine`)
/// pointing at the shipped linguistic assets and exercises every IBus feature end-to-end:
/// real Nepali typing, mixed English vs Nepali-only (`einstein`), Bikram Sambat date rows,
/// lookup list navigation and click, Backspace restore + rejection, mode-switch shortcut
/// (`Ctrl+Alt+Space`), protected/private fields, concurrent contexts, and learning persistence
/// across process restart.
#[tokio::test(flavor = "current_thread")]
async fn level2_real_engine_full_protocol_over_private_dbus() {
    let bus = PrivateDbus::start("l2-real-full");
    let cfg_dir = bus.dir.join("cfg");
    let state_dir = bus.dir.join("state");
    let data_dir = repo_ime_assets_dir();
    let bus_name = format!("org.freedesktop.IBus.AksharReal{}", std::process::id());

    let spawn_real_engine = |name: &str| {
        ChildGuard(
            Command::new(env!("CARGO_BIN_EXE_ibus-engine-akshar"))
                .args([
                    "--ibus",
                    "--data-dir",
                    data_dir.to_str().unwrap(),
                    "--address",
                    &bus.address,
                    "--bus-name",
                    name,
                    "--config-dir",
                    cfg_dir.to_str().unwrap(),
                    "--state-dir",
                    state_dir.to_str().unwrap(),
                ])
                .stdout(Stdio::null())
                .stderr(Stdio::piped())
                .spawn()
                .expect("spawn real ibus-engine-akshar"),
        )
    };

    let mut engine_proc = spawn_real_engine(&bus_name);

    let mut c1 = FakeIbusEngineClient::attach(&bus.address, &bus_name, "akshar-ne").await;
    c1.enable().await;
    let props = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::RegisterProperties(keys) => Some(keys.clone()),
            _ => None,
        })
        .await;
    assert!(props.iter().any(|k| k == PROP_KEY_MODE_MENU));
    assert!(props.iter().any(|k| k == PROP_KEY_LEARNING));

    // 1. Real Nepali typing with surrounding text enabled: "namaste" -> "नमस्ते ".
    c1.focus_in_id("/ic/real1", "gedit").await;
    c1.set_capabilities(IBUS_CAP_SURROUNDING_TEXT | 0x07).await;
    let _ = c1.drain_signals();

    for ch in "namaste".chars() {
        assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
    }
    let (rows, labels) = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::UpdateLookupTable {
                candidates,
                labels,
                visible: true,
                ..
            } if !candidates.is_empty() && candidates[0] == "नमस्ते" => {
                Some((candidates.clone(), labels.clone()))
            }
            _ => None,
        })
        .await;
    assert_eq!(rows[0], "नमस्ते");
    assert_ne!(labels[0], "1");

    assert!(c1.tap_key(0x20, 57, 0).await);
    let committed = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    assert_eq!(committed, "नमस्ते ");

    // 2. Backspace restore deletes "नमस्ते " and restores Roman "namaste", plus rejection suppresses auto-commit.
    c1.set_surrounding_text("नमस्ते ", 7, 7).await;
    let _ = c1.drain_signals();
    assert!(c1.tap_key(KEY_BACKSPACE, 14, 0).await);
    let (offset, nchars) = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::DeleteSurrounding { offset, nchars } => Some((*offset, *nchars)),
            _ => None,
        })
        .await;
    assert_eq!((offset, nchars), (-7, 7));

    assert!(c1.tap_key(KEY_ESCAPE, 1, 0).await);
    let esc_commit = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    assert_eq!(esc_commit, "namaste");

    // 3. Mixed English stays English ("hello", "einstein"); Nepali-only transliterates "einstein".
    let _ = c1.drain_signals();
    for ch in "hello".chars() {
        assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
    }
    assert!(c1.tap_key(0x20, 57, 0).await);
    let hello_out = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    assert_eq!(hello_out, "hello ");

    let _ = c1.drain_signals();
    for ch in "einstein".chars() {
        assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
    }
    assert!(c1.tap_key(0x20, 57, 0).await);
    let einstein_mixed = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    assert_eq!(einstein_mixed, "einstein ");

    // Switch to Nepali-only mode via PropertyActivate: "einstein" now produces Devanagari!
    c1.property_activate(PROP_KEY_MODE_ROMANIZED_NEPALI, PROP_STATE_CHECKED)
        .await;
    let _ = c1.drain_signals();
    for ch in "einstein".chars() {
        assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
    }
    let _ = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::UpdateLookupTable {
                candidates,
                visible: true,
                ..
            } if !candidates.is_empty()
                && candidates[0]
                    .chars()
                    .any(|c| ('\u{0900}'..='\u{097F}').contains(&c)) =>
            {
                Some(())
            }
            _ => None,
        })
        .await;
    assert!(c1.tap_key(0x20, 57, 0).await);
    let einstein_ne = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    assert!(
        einstein_ne
            .chars()
            .any(|c| ('\u{0900}'..='\u{097F}').contains(&c)),
        "Nepali-only mode must transliterate 'einstein' to Devanagari, got {einstein_ne:?}"
    );
    c1.property_activate(PROP_KEY_MODE_ROMANIZED_MIXED, PROP_STATE_CHECKED)
        .await;

    // 4. Date suggestions: "aaja" offers "आज" first followed by Bikram Sambat date rows.
    let _ = c1.drain_signals();
    for ch in "aaja".chars() {
        assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
    }
    let aaja_rows = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::UpdateLookupTable {
                candidates,
                visible: true,
                ..
            } if candidates.len() >= 2 && candidates[0] == "आज" => Some(candidates.clone()),
            _ => None,
        })
        .await;
    assert!(
        aaja_rows[1]
            .chars()
            .any(|c| ('\u{0966}'..='\u{096F}').contains(&c)),
        "expected BS date row after 'आज', got {aaja_rows:?}"
    );
    // Down + '2' picks the BS date row explicitly!
    assert!(c1.tap_key(KEY_DOWN, 108, 0).await);
    assert!(c1.tap_key(u32::from(b'2'), 3, 0).await);
    let picked_date = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    assert_eq!(picked_date, aaja_rows[1]);

    // 5. Learning persistence across restart: explicitly pick verbatim "ram" twice via CandidateClicked.
    for _ in 0..2 {
        let _ = c1.drain_signals();
        for ch in "ram".chars() {
            assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
        }
        let ram_rows = c1
            .wait_signal_matching(Duration::from_secs(3), |s| match s {
                CapturedSignal::UpdateLookupTable {
                    candidates,
                    visible: true,
                    ..
                } if candidates.iter().any(|c| c == "ram") => Some(candidates.clone()),
                _ => None,
            })
            .await;
        let idx = ram_rows
            .iter()
            .position(|c| c == "ram")
            .expect("verbatim 'ram' in lookup table");
        c1.candidate_clicked(idx as u32, 1, 0).await;
        let picked = c1
            .wait_signal_matching(Duration::from_secs(3), |s| match s {
                CapturedSignal::CommitText(t) => Some(t.clone()),
                _ => None,
            })
            .await;
        assert_eq!(picked, "ram");
    }

    // 6. Mode-switch shortcut (Ctrl+Alt+Space on Linux) + protected/private fields + two contexts.
    let _ = c1.drain_signals();
    assert!(
        c1.tap_key(0x20, 57, IBUS_CONTROL_MASK | IBUS_MOD1_MASK)
            .await
    );
    let sym_en = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::UpdateProperty { key, symbol, .. } if key == PROP_KEY_MODE_MENU => {
                Some(symbol.clone())
            }
            _ => None,
        })
        .await;
    assert_eq!(sym_en, "EN");
    assert!(!c1.tap_key(u32::from(b'a'), 30, 0).await);
    c1.property_activate(PROP_KEY_MODE_ROMANIZED_MIXED, PROP_STATE_CHECKED)
        .await;

    for protected_purpose in [
        IBUS_INPUT_PURPOSE_PASSWORD,
        IBUS_INPUT_PURPOSE_PIN,
        IBUS_INPUT_PURPOSE_NUMBER,
        IBUS_INPUT_PURPOSE_EMAIL,
        IBUS_INPUT_PURPOSE_URL,
    ] {
        c1.set_content_type(protected_purpose, 0).await;
        assert!(!c1.tap_key(u32::from(b'a'), 30, 0).await);
    }
    c1.set_content_type(IBUS_INPUT_PURPOSE_TERMINAL, 0).await;
    assert!(!c1.tap_key(u32::from(b'l'), 38, 0).await);

    // Two isolated input contexts typing concurrently must not cancel or mix each other.
    let mut c2 = FakeIbusEngineClient::attach(&bus.address, &bus_name, "akshar-ne").await;
    c2.enable().await;
    c2.focus_in_id("/ic/real2", "libreoffice").await;
    c1.set_content_type(IBUS_INPUT_PURPOSE_FREE_FORM, 0).await;
    let _ = c1.drain_signals();
    let _ = c2.drain_signals();

    for (ch1, ch2) in "nepal".chars().zip("ghar ".chars()) {
        assert!(c1.tap_key(u32::from(ch1), evdev_for_ascii(ch1), 0).await);
        if ch2 != ' ' {
            assert!(c2.tap_key(u32::from(ch2), evdev_for_ascii(ch2), 0).await);
        }
    }
    assert!(c1.tap_key(0x20, 57, 0).await);
    assert!(c2.tap_key(0x20, 57, 0).await);
    let out1 = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    let out2 = c2
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    assert_eq!(out1, "नेपाल ");
    assert_eq!(out2, "घर ");

    // Private hint ignores learned "ram" preference and stays on default "राम".
    c1.set_content_type(IBUS_INPUT_PURPOSE_FREE_FORM, IBUS_INPUT_HINT_PRIVATE)
        .await;
    let _ = c1.drain_signals();
    for ch in "ram".chars() {
        assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
    }
    assert!(c1.tap_key(0x20, 57, 0).await);
    let priv_ram = c1
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    assert_eq!(priv_ram, "राम ");

    // Clean shutdown flushes learned-v1.tsv; respawn fresh process and confirm "ram" leads!
    c1.focus_out_id("/ic/real1").await;
    c2.focus_out_id("/ic/real2").await;
    c1.destroy_factory().await;
    let status = tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            if let Some(st) = engine_proc.0.try_wait().expect("try_wait") {
                return st;
            }
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("first real engine exited cleanly");
    assert!(status.success());

    let bus_name2 = format!("org.freedesktop.IBus.AksharReal2_{}", std::process::id());
    let mut engine_proc2 = spawn_real_engine(&bus_name2);
    let mut c3 = FakeIbusEngineClient::attach(&bus.address, &bus_name2, "akshar-ne").await;
    c3.enable().await;
    c3.focus_in_id("/ic/real3", "gedit").await;
    let _ = c3.drain_signals();

    for ch in "ram".chars() {
        assert!(c3.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
    }
    let persisted_rows = c3
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::UpdateLookupTable {
                candidates,
                visible: true,
                ..
            } if !candidates.is_empty() && candidates[0] == "ram" => Some(candidates.clone()),
            _ => None,
        })
        .await;
    assert_eq!(
        persisted_rows[0], "ram",
        "learned verbatim preference must persist across restart"
    );
    assert!(c3.tap_key(0x20, 57, 0).await);
    let persisted_commit = c3
        .wait_signal_matching(Duration::from_secs(3), |s| match s {
            CapturedSignal::CommitText(t) => Some(t.clone()),
            _ => None,
        })
        .await;
    assert_eq!(persisted_commit, "ram ");

    c3.destroy_factory().await;
    let status2 = tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            if let Some(st) = engine_proc2.0.try_wait().expect("try_wait") {
                return st;
            }
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("second real engine exited cleanly");
    assert!(status2.success());
}

/// Runs 20,000 seeded random key sequences through Level 2 over a real private D-Bus
/// backed by the REAL `AksharEngine::from_assets` (shipped dictionaries + LM) across 4
/// concurrent isolated input contexts, verifying zero panics, zero deadlocks, zero lost
/// words/separators, and valid real-engine output on every sequence.
#[tokio::test(flavor = "multi_thread", worker_threads = 4)]
async fn level2_20000_random_key_sequences_with_real_engine() {
    const TOTAL_SEQUENCES: usize = 20_000;
    const WORKERS: usize = 4;
    const PER_WORKER: usize = TOTAL_SEQUENCES / WORKERS;

    const SEED_SYLLABLES: &[&str] = &[
        "na", "ma", "ka", "ga", "ra", "la", "pa", "ba", "sa", "ta", "da", "ha", "ne", "ko", "ho",
        "ch", "gh", "ar", "am", "in", "un", "an", "ee", "aa", "he", "lo", "ok", "hi", "go", "to",
    ];

    let bus = PrivateDbus::start("l2-real-rand20k");
    let bus_name = format!("org.freedesktop.IBus.AksharRealRand{}", std::process::id());

    let asset_paths = discover_assets(&[repo_ime_assets_dir()]);
    let loaded_assets = load_assets(&asset_paths).expect("load shipped assets");
    let engine = Arc::new(build_engine(&loaded_assets).expect("build real AksharEngine"));

    let settings = DesktopSettings {
        learning_enabled: false,
        engine_wait_timeout_ms: 15,
        ..DesktopSettings::default()
    };

    let hub = EngineHub::new(EngineHubConfig {
        engine,
        settings,
        learning: LearningStore::new(bus.dir.join("pers"), false, false),
    });

    let (shutdown_tx, shutdown_rx) = watch::channel(false);
    let serve_opts = ServeOptions {
        address: bus.address.clone(),
        bus_name: bus_name.clone(),
        register_component: false,
        exec_path: String::from("test"),
    };
    let server_handle = tokio::spawn(async move {
        serve_ibus_engine(hub, serve_opts, shutdown_rx)
            .await
            .expect("serve real engine for 20k test");
    });

    let mut tasks = Vec::with_capacity(WORKERS);
    for worker_id in 0..WORKERS {
        let addr = bus.address.clone();
        let name = bus_name.clone();
        tasks.push(tokio::spawn(async move {
            let mut client =
                FakeIbusEngineClient::attach_commits_only(&addr, &name, "akshar-ne").await;
            client.enable().await;
            let ic_path = format!("/org/freedesktop/IBus/RealRandIC_{worker_id}");
            client.focus_in_id(&ic_path, "real-rand-editor").await;
            let _ = client.drain_signals();

            let mut rng = SplitMix64(0xA5A5_2027_0101_0000 ^ ((worker_id as u64 + 1) * 0x517C));
            let mut total_words_verified = 0usize;
            let mut total_keys_sent = 0usize;
            let mut devanagari_commits = 0usize;

            for seq in 0..PER_WORKER {
                let word_count = 1 + usize::from(rng.gen_range(5) == 0);
                let mut doc = String::new();
                let mut expected: Vec<(String, char)> = Vec::with_capacity(word_count);

                for _ in 0..word_count {
                    let mut typed = String::new();
                    if rng.gen_range(3) != 0 {
                        // Syllable-based realistic Roman token (2-4 letters)
                        let syl = SEED_SYLLABLES[rng.gen_range(SEED_SYLLABLES.len())];
                        for ch in syl.chars() {
                            typed.push(ch);
                            let handled = client
                                .process_key(u32::from(ch), evdev_for_ascii(ch), 0)
                                .await;
                            total_keys_sent += 1;
                            assert!(
                                handled,
                                "worker {worker_id} seq {seq}: letter must be swallowed"
                            );
                        }
                        if rng.gen_range(3) == 0 {
                            let extra = (b'a' + (rng.gen_range(26) as u8)) as char;
                            typed.push(extra);
                            let handled = client
                                .process_key(u32::from(extra), evdev_for_ascii(extra), 0)
                                .await;
                            total_keys_sent += 1;
                            assert!(handled);
                        }
                    } else {
                        // Pure random 1-3 letter token
                        let word_len = 1 + rng.gen_range(3);
                        for _ in 0..word_len {
                            let ch = (b'a' + (rng.gen_range(26) as u8)) as char;
                            typed.push(ch);
                            let handled = client
                                .process_key(u32::from(ch), evdev_for_ascii(ch), 0)
                                .await;
                            total_keys_sent += 1;
                            assert!(handled);
                        }
                    }

                    // Occasionally press Backspace while composing
                    if typed.len() > 1 && rng.gen_range(5) == 0 {
                        let handled = client.process_key(KEY_BACKSPACE, 14, 0).await;
                        total_keys_sent += 1;
                        assert!(handled, "composing backspace must be swallowed");
                        typed.pop();
                    }

                    let (term_kv, term_kc, sep, expect_swallowed) = match rng.gen_range(4) {
                        0 => (0x20, 57, ' ', true),
                        1 => (KEY_RETURN, 28, '\n', false),
                        2 => (KEY_TAB, 15, '\t', false),
                        _ => (u32::from(b','), 51, ',', false),
                    };
                    let handled = client.process_key(term_kv, term_kc, 0).await;
                    total_keys_sent += 1;
                    assert_eq!(
                        handled, expect_swallowed,
                        "worker {worker_id} seq {seq}: terminator handled mismatch for {sep:?}"
                    );
                    let committed = client
                        .wait_signal_matching(Duration::from_secs(5), |s| match s {
                            CapturedSignal::CommitText(t) => Some(t.clone()),
                            _ => None,
                        })
                        .await;
                    let word_part = if expect_swallowed {
                        committed.strip_suffix(sep).unwrap_or_else(|| {
                            panic!(
                                "worker {worker_id} seq {seq}: Space commit {committed:?} missing trailing space"
                            )
                        })
                    } else {
                        committed.as_str()
                    };
                    assert!(
                        !word_part.is_empty(),
                        "worker {worker_id} seq {seq}: empty commit for {typed:?}"
                    );
                    assert!(
                        !word_part.chars().any(|c| matches!(c, ' ' | '\n' | '\t' | ',')),
                        "worker {worker_id} seq {seq}: commit {word_part:?} contains unexpected separator"
                    );
                    if word_part
                        .chars()
                        .any(|c| ('\u{0900}'..='\u{097F}').contains(&c))
                    {
                        devanagari_commits += 1;
                    } else {
                        assert_eq!(
                            word_part, typed,
                            "worker {worker_id} seq {seq}: non-Devanagari commit must match typed Roman word"
                        );
                    }
                    doc.push_str(&committed);
                    if !handled {
                        doc.push(sep);
                    }
                    expected.push((typed, sep));
                    total_words_verified += 1;
                }

                // Verify exact separator count and order in the assembled document.
                let mut sep_positions = Vec::with_capacity(expected.len());
                for ch in doc.chars() {
                    if matches!(ch, ' ' | '\n' | '\t' | ',') {
                        sep_positions.push(ch);
                    }
                }
                let expected_seps: Vec<char> = expected.iter().map(|(_, s)| *s).collect();
                assert_eq!(
                    sep_positions, expected_seps,
                    "worker {worker_id} seq {seq}: lost/doubled/reordered separators in {doc:?}"
                );
            }
            (total_words_verified, total_keys_sent, devanagari_commits)
        }));
    }

    let mut total_words = 0usize;
    let mut total_keys = 0usize;
    let mut total_deva = 0usize;
    for t in tasks {
        let (w, k, d) = t.await.expect("real-engine 20k worker succeeded");
        total_words += w;
        total_keys += k;
        total_deva += d;
    }
    eprintln!(
        "level2 real-engine randomized: {TOTAL_SEQUENCES} sequences, {total_words} words ({total_deva} Devanagari), {total_keys} D-Bus key events verified"
    );
    assert!(total_words >= TOTAL_SEQUENCES);
    assert!(
        total_deva > TOTAL_SEQUENCES / 2,
        "expected majority real Devanagari transliterations, got {total_deva}/{total_words}"
    );

    let _ = shutdown_tx.send(true);
    let _ = server_handle.await;
}

#[cfg(feature = "dev-word-table-engine")]
mod dev_engine_level2_tests {
    use super::*;
    use akshar_ibus::protocol::{PROP_KEY_MODE_ENGLISH, PROP_STATE_UNCHECKED};

    /// Spawns the real `ibus-engine-akshar --dev-word-table-engine` process on a private
    /// D-Bus and exercises every IBus feature end-to-end against a scripted fake IBus daemon.
    #[tokio::test(flavor = "current_thread")]
    async fn level2_full_protocol_with_dev_word_table_process() {
        let bus = PrivateDbus::start("l2-dev-full");
        let cfg_dir = bus.dir.join("cfg");
        let state_dir = bus.dir.join("state");
        let bus_name = format!("org.freedesktop.IBus.AksharDev{}", std::process::id());

        let mut engine_proc = ChildGuard(
            Command::new(env!("CARGO_BIN_EXE_ibus-engine-akshar"))
                .args([
                    "--ibus",
                    "--dev-word-table-engine",
                    "--address",
                    &bus.address,
                    "--bus-name",
                    &bus_name,
                    "--config-dir",
                    cfg_dir.to_str().unwrap(),
                    "--state-dir",
                    state_dir.to_str().unwrap(),
                ])
                .stdout(Stdio::null())
                .stderr(Stdio::piped())
                .spawn()
                .expect("spawn dev ibus-engine-akshar"),
        );

        let mut c1 = FakeIbusEngineClient::attach(&bus.address, &bus_name, "akshar-ne").await;
        c1.enable().await;
        let props = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::RegisterProperties(keys) => Some(keys.clone()),
                _ => None,
            })
            .await;
        assert!(props.iter().any(|k| k == "Akshar.Mode"));
        assert!(props.iter().any(|k| k == PROP_KEY_LEARNING));

        // 1. Focus in with surrounding text capability, type "namaste", verify preedit, aux, and 5-row lookup table.
        c1.focus_in_id("/ic/prose", "gedit").await;
        c1.set_capabilities(IBUS_CAP_SURROUNDING_TEXT | 0x07).await;
        let _ = c1.drain_signals();

        for ch in "namaste".chars() {
            assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
        }
        let aux_roman = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::UpdateAuxiliary {
                    text,
                    visible: true,
                } if text == "namaste" => Some(text.clone()),
                _ => None,
            })
            .await;
        assert_eq!(
            aux_roman, "namaste",
            "auxiliary text must show Roman letters"
        );
        let (rows, labels) = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::UpdateLookupTable {
                    candidates,
                    labels,
                    visible: true,
                    ..
                } if candidates.len() == 5 && candidates[0] == "नमस्ते" => {
                    Some((candidates.clone(), labels.clone()))
                }
                _ => None,
            })
            .await;
        assert_eq!(rows.len(), 5, "lookup table must show 5 rows");
        assert_eq!(rows[0], "नमस्ते");
        assert_eq!(rows[1], "नमस्कार");
        // Before pressing Down/Up, numeric 1..5 labels are NOT shown.
        assert_ne!(labels[0], "1");

        // Space commits top word + space.
        assert!(c1.tap_key(0x20, 57, 0).await);
        let committed = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::CommitText(t) => Some(t.clone()),
                _ => None,
            })
            .await;
        assert_eq!(committed, "नमस्ते ");

        // 2. Backspace restore works when program supports surrounding text.
        c1.set_surrounding_text("नमस्ते ", 7, 7).await;
        let _ = c1.drain_signals();
        assert!(c1.tap_key(KEY_BACKSPACE, 14, 0).await);
        let (offset, nchars) = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::DeleteSurrounding { offset, nchars } => Some((*offset, *nchars)),
                _ => None,
            })
            .await;
        assert_eq!((offset, nchars), (-7, 7));

        // Escape keeps Roman letters verbatim.
        assert!(c1.tap_key(KEY_ESCAPE, 1, 0).await);
        let esc_commit = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::CommitText(t) => Some(t.clone()),
                _ => None,
            })
            .await;
        assert_eq!(esc_commit, "namaste");

        // 3. List navigation (Down -> 1..5 badges appear -> '2' picks row 2).
        let _ = c1.drain_signals();
        for ch in "pani".chars() {
            assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
        }
        assert!(c1.tap_key(KEY_DOWN, 108, 0).await);
        let labels_after_down = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::UpdateLookupTable {
                    labels,
                    cursor_pos: 1,
                    ..
                } => Some(labels.clone()),
                _ => None,
            })
            .await;
        assert_eq!(labels_after_down[0], "1");
        assert_eq!(labels_after_down[1], "2");
        assert!(c1.tap_key(u32::from(b'2'), 3, 0).await);
        let picked2 = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::CommitText(t) => Some(t.clone()),
                _ => None,
            })
            .await;
        assert_eq!(picked2, "पनि");

        // 4. CandidateClicked on row 1 ("नेपाली" for "nepal").
        let _ = c1.drain_signals();
        for ch in "nepal".chars() {
            assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
        }
        let _ = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::UpdateLookupTable { candidates, .. }
                    if candidates.len() == 5 && candidates[0] == "नेपाल" =>
                {
                    Some(())
                }
                _ => None,
            })
            .await;
        c1.candidate_clicked(1, 1, 0).await;
        let clicked = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::CommitText(t) => Some(t.clone()),
                _ => None,
            })
            .await;
        assert_eq!(clicked, "नेपाली");

        // 5. Backspace restore stays OFF when IBUS_CAP_SURROUNDING_TEXT is unset.
        c1.set_capabilities(0x07).await;
        let _ = c1.drain_signals();
        for ch in "ghar".chars() {
            assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
        }
        assert!(c1.tap_key(0x20, 57, 0).await);
        let _ = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::CommitText(t) if t == "घर " => Some(()),
                _ => None,
            })
            .await;
        assert!(
            !c1.tap_key(KEY_BACKSPACE, 14, 0).await,
            "backspace must pass through when client lacks surrounding-text capability"
        );

        // 6. Mode-switch shortcut (Ctrl+Alt+Space on Linux) updates language bar property and passes keys in English.
        let _ = c1.drain_signals();
        assert!(
            c1.tap_key(0x20, 57, IBUS_CONTROL_MASK | IBUS_MOD1_MASK)
                .await
        );
        let sym_en = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::UpdateProperty { key, symbol, .. } if key == "Akshar.Mode" => {
                    Some(symbol.clone())
                }
                _ => None,
            })
            .await;
        assert_eq!(sym_en, "EN");
        assert!(!c1.tap_key(u32::from(b'a'), 30, 0).await);

        // Toggle back via PropertyActivate from the language bar.
        c1.property_activate(PROP_KEY_MODE_ROMANIZED_MIXED, PROP_STATE_CHECKED)
            .await;
        let sym_ne = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::UpdateProperty { key, symbol, .. } if key == "Akshar.Mode" => {
                    Some(symbol.clone())
                }
                _ => None,
            })
            .await;
        assert_eq!(sym_ne, "ने");

        // Switch via PropertyActivate to English and back.
        c1.property_activate(PROP_KEY_MODE_ENGLISH, PROP_STATE_CHECKED)
            .await;
        assert!(!c1.tap_key(u32::from(b'x'), 45, 0).await);
        c1.property_activate(PROP_KEY_MODE_ROMANIZED_MIXED, PROP_STATE_CHECKED)
            .await;

        // 7. Protected field kinds stay completely out; terminal defaults to English; private hint types without learning.
        for protected_purpose in [
            IBUS_INPUT_PURPOSE_PASSWORD,
            IBUS_INPUT_PURPOSE_PIN,
            IBUS_INPUT_PURPOSE_NUMBER,
            IBUS_INPUT_PURPOSE_EMAIL,
            IBUS_INPUT_PURPOSE_URL,
        ] {
            c1.set_content_type(protected_purpose, 0).await;
            assert!(!c1.tap_key(u32::from(b'a'), 30, 0).await);
        }
        c1.set_content_type(IBUS_INPUT_PURPOSE_TERMINAL, 0).await;
        assert!(!c1.tap_key(u32::from(b'l'), 38, 0).await);

        // Private hint: typing works normally, nothing personal is learned.
        c1.set_content_type(IBUS_INPUT_PURPOSE_FREE_FORM, IBUS_INPUT_HINT_PRIVATE)
            .await;
        for ch in "ma".chars() {
            assert!(c1.tap_key(u32::from(ch), evdev_for_ascii(ch), 0).await);
        }
        assert!(c1.tap_key(0x20, 57, 0).await);
        let priv_commit = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::CommitText(t) => Some(t.clone()),
                _ => None,
            })
            .await;
        assert_eq!(priv_commit, "म ");

        // 8. Two engine contexts simultaneously must never mix.
        let mut c2 = FakeIbusEngineClient::attach(&bus.address, &bus_name, "akshar-ne").await;
        c2.enable().await;
        c2.focus_in_id("/ic/other", "libreoffice").await;
        c1.set_content_type(IBUS_INPUT_PURPOSE_FREE_FORM, 0).await;

        assert!(c1.tap_key(u32::from(b'm'), 50, 0).await);
        assert!(c2.tap_key(u32::from(b'h'), 35, 0).await);
        assert!(c1.tap_key(u32::from(b'a'), 30, 0).await);
        assert!(c2.tap_key(u32::from(b'o'), 24, 0).await);

        assert!(c1.tap_key(0x20, 57, 0).await);
        assert!(c2.tap_key(0x20, 57, 0).await);
        let out1 = c1
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::CommitText(t) => Some(t.clone()),
                _ => None,
            })
            .await;
        let out2 = c2
            .wait_signal_matching(Duration::from_secs(2), |s| match s {
                CapturedSignal::CommitText(t) => Some(t.clone()),
                _ => None,
            })
            .await;
        assert_eq!(out1, "म ");
        assert_eq!(out2, "हो ");

        // Toggle learning off via language bar property and disable/destroy cleanly.
        c1.property_activate(PROP_KEY_LEARNING, PROP_STATE_UNCHECKED)
            .await;
        c1.focus_out_id("/ic/prose").await;
        c1.disable().await;
        c2.focus_out_id("/ic/other").await;
        c2.disable().await;
        c1.destroy_factory().await;

        let status = tokio::time::timeout(Duration::from_secs(3), async {
            loop {
                if let Some(st) = engine_proc.0.try_wait().expect("try_wait") {
                    return st;
                }
                tokio::time::sleep(Duration::from_millis(20)).await;
            }
        })
        .await
        .expect("dev engine exited cleanly");
        assert!(status.success());
    }

    /// Verifies that when the engine is slower than the bounded wait (60ms vs 25ms),
    /// Space falls back cleanly to Roman letters within the bounded wait and subsequent
    /// keys stay strictly ordered with zero lost or reordered letters.
    #[tokio::test(flavor = "current_thread")]
    async fn level2_slow_engine_bounds_wait_and_preserves_key_order() {
        let bus = PrivateDbus::start("l2-slow");
        let cfg_dir = bus.dir.join("cfg");
        let state_dir = bus.dir.join("state");
        let bus_name = format!("org.freedesktop.IBus.AksharSlow{}", std::process::id());

        let mut engine_proc = ChildGuard(
            Command::new(env!("CARGO_BIN_EXE_ibus-engine-akshar"))
                .args([
                    "--ibus",
                    "--dev-word-table-engine",
                    "--dev-delay-ms",
                    "80",
                    "--address",
                    &bus.address,
                    "--bus-name",
                    &bus_name,
                    "--config-dir",
                    cfg_dir.to_str().unwrap(),
                    "--state-dir",
                    state_dir.to_str().unwrap(),
                ])
                .stdout(Stdio::null())
                .stderr(Stdio::null())
                .spawn()
                .expect("spawn slow dev engine"),
        );

        let mut client = FakeIbusEngineClient::attach(&bus.address, &bus_name, "akshar-ne").await;
        client.enable().await;
        client.focus_in_id("/ic/slow", "editor").await;
        let _ = client.drain_signals();

        assert!(client.tap_key(u32::from(b'm'), 50, 0).await);
        assert!(client.tap_key(u32::from(b'a'), 30, 0).await);

        let t0 = Instant::now();
        assert!(client.tap_key(0x20, 57, 0).await);
        let wait_elapsed = t0.elapsed();
        assert!(
            wait_elapsed < Duration::from_millis(75),
            "bounded wait should time out near 25ms rather than waiting 80ms; got {wait_elapsed:?}"
        );
        let first = client
            .wait_signal_matching(Duration::from_secs(1), |s| match s {
                CapturedSignal::CommitText(t) => Some(t.clone()),
                _ => None,
            })
            .await;
        assert_eq!(first, "ma ", "timeout falls back cleanly to Roman letters");

        // Immediately type a second word before the slow first lookup finishes: order preserved!
        assert!(client.tap_key(u32::from(b'h'), 35, 0).await);
        assert!(client.tap_key(u32::from(b'o'), 24, 0).await);
        assert!(client.tap_key(0x20, 57, 0).await);
        let second = client
            .wait_signal_matching(Duration::from_secs(1), |s| match s {
                CapturedSignal::CommitText(t) => Some(t.clone()),
                _ => None,
            })
            .await;
        assert!(
            second == "ho " || second == "हो ",
            "second word preserved intact without mixing with first; got {second:?}"
        );

        client.destroy_factory().await;
        let _ = engine_proc.0.wait();
    }
}
