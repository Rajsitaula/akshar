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

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, OnceLock};
use std::thread;
use std::time::Duration;

use akshar_core::AksharEngine;
use akshar_desktop::{
    build_engine, discover_assets, load_assets, DesktopSettings, EngineKind, LearningStore,
};
use akshar_win_host::transport::{
    serve_listener, InMemoryClient, InMemoryConnector, InMemoryListener,
};
use akshar_win_host::{HostConfig, HostService};
#[cfg(unix)]
use akshar_win_host::{UnixClient, UnixListenerTransport};
use akshar_win_proto::{
    ClientArch, ProtoAction, ProtoCandidateList, ProtoFieldKind, ProtoFocusContext,
    ProtoHostCapabilities, ProtoKeyEvent, ProtoKeyPhase, ProtoModifiers, ProtoPhysicalKey,
    ProtoTypingMode, Request, Response,
};

static DIR_SEQ: AtomicU64 = AtomicU64::new(1);

fn scratch_dir(label: &str) -> PathBuf {
    // Keep path short so Unix domain sockets stay well within Linux's 108-byte sun_path limit.
    let base = std::env::var_os("AKSHAR_SCRATCH")
        .map(PathBuf::from)
        .unwrap_or_else(std::env::temp_dir)
        .join("wh");
    let seq = DIR_SEQ.fetch_add(1, Ordering::Relaxed);
    let dir = base.join(format!("{label}-{}-{seq}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).expect("create scratch dir");
    dir
}

struct DirGuard(PathBuf);
impl Drop for DirGuard {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

fn shared_real_engine() -> Arc<AksharEngine> {
    static ENGINE: OnceLock<Arc<AksharEngine>> = OnceLock::new();
    Arc::clone(ENGINE.get_or_init(|| {
        let repo_ime_dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../app/src/main/assets/ime")
            .canonicalize()
            .expect("shipped assets dir exists");
        let paths = discover_assets(&[repo_ime_dir]);
        let assets = load_assets(&paths).expect("load shipped assets");
        Arc::new(build_engine(&assets).expect("build real AksharEngine"))
    }))
}

fn make_service(
    pers_dir: &Path,
    settings: DesktopSettings,
    simulated_delay: Duration,
) -> Arc<HostService> {
    let engine = shared_real_engine();
    let learning = LearningStore::new(
        pers_dir,
        settings.learning_enabled,
        settings.persist_usage_history,
    );
    HostService::new(HostConfig {
        engine,
        engine_kind: EngineKind::RealCore,
        settings,
        learning,
        allow_remote_shutdown: true,
        simulated_engine_delay: simulated_delay,
    })
}

fn key_press(physical: ProtoPhysicalKey, text: Option<&str>) -> ProtoKeyEvent {
    ProtoKeyEvent {
        physical,
        text: text.map(str::to_owned),
        is_dead_key: false,
        modifiers: ProtoModifiers::NONE,
        repeat: false,
        phase: ProtoKeyPhase::Press,
        text_before_caret: None,
        text_after_caret: None,
    }
}

fn key_release(physical: ProtoPhysicalKey) -> ProtoKeyEvent {
    ProtoKeyEvent {
        physical,
        text: None,
        is_dead_key: false,
        modifiers: ProtoModifiers::NONE,
        repeat: false,
        phase: ProtoKeyPhase::Release,
        text_before_caret: None,
        text_after_caret: None,
    }
}

fn char_to_physical(c: char) -> ProtoPhysicalKey {
    match c.to_ascii_lowercase() {
        'a' => ProtoPhysicalKey::KeyA,
        'b' => ProtoPhysicalKey::KeyB,
        'c' => ProtoPhysicalKey::KeyC,
        'd' => ProtoPhysicalKey::KeyD,
        'e' => ProtoPhysicalKey::KeyE,
        'f' => ProtoPhysicalKey::KeyF,
        'g' => ProtoPhysicalKey::KeyG,
        'h' => ProtoPhysicalKey::KeyH,
        'i' => ProtoPhysicalKey::KeyI,
        'j' => ProtoPhysicalKey::KeyJ,
        'k' => ProtoPhysicalKey::KeyK,
        'l' => ProtoPhysicalKey::KeyL,
        'm' => ProtoPhysicalKey::KeyM,
        'n' => ProtoPhysicalKey::KeyN,
        'o' => ProtoPhysicalKey::KeyO,
        'p' => ProtoPhysicalKey::KeyP,
        'q' => ProtoPhysicalKey::KeyQ,
        'r' => ProtoPhysicalKey::KeyR,
        's' => ProtoPhysicalKey::KeyS,
        't' => ProtoPhysicalKey::KeyT,
        'u' => ProtoPhysicalKey::KeyU,
        'v' => ProtoPhysicalKey::KeyV,
        'w' => ProtoPhysicalKey::KeyW,
        'x' => ProtoPhysicalKey::KeyX,
        'y' => ProtoPhysicalKey::KeyY,
        'z' => ProtoPhysicalKey::KeyZ,
        ' ' => ProtoPhysicalKey::Space,
        '0' => ProtoPhysicalKey::Digit0,
        '1' => ProtoPhysicalKey::Digit1,
        '2' => ProtoPhysicalKey::Digit2,
        '3' => ProtoPhysicalKey::Digit3,
        '4' => ProtoPhysicalKey::Digit4,
        '5' => ProtoPhysicalKey::Digit5,
        '6' => ProtoPhysicalKey::Digit6,
        '7' => ProtoPhysicalKey::Digit7,
        '8' => ProtoPhysicalKey::Digit8,
        '9' => ProtoPhysicalKey::Digit9,
        '.' => ProtoPhysicalKey::Period,
        ',' => ProtoPhysicalKey::Comma,
        _ => ProtoPhysicalKey::Other(c as u32),
    }
}

/// Scripted fake TSF document & composition state verifying all edit invariants.
#[derive(Default)]
struct FakeTsfDoc {
    document: String,
    preedit: String,
    candidates: Option<ProtoCandidateList>,
    mode: ProtoTypingMode,
}

impl FakeTsfDoc {
    fn apply_actions(&mut self, actions: &[ProtoAction]) {
        for act in actions {
            match act {
                ProtoAction::SetPreedit { text, .. } => {
                    self.preedit = text.clone();
                }
                ProtoAction::ClearPreedit => {
                    self.preedit.clear();
                }
                ProtoAction::DeleteBeforeCaret(n_utf16) => {
                    assert!(
                        self.preedit.is_empty(),
                        "DeleteBeforeCaret must never arrive with active preedit"
                    );
                    let mut rem = *n_utf16;
                    while rem > 0 {
                        let Some(ch) = self.document.pop() else {
                            break;
                        };
                        rem = rem.saturating_sub(ch.len_utf16() as u32);
                    }
                }
                ProtoAction::CommitText(t) => {
                    assert!(
                        self.preedit.is_empty(),
                        "CommitText must never arrive with active preedit"
                    );
                    self.document.push_str(t);
                }
                ProtoAction::ShowCandidates(list) | ProtoAction::UpdateCandidates(list) => {
                    self.candidates = Some(list.clone());
                }
                ProtoAction::HideCandidates => {
                    self.candidates = None;
                }
                ProtoAction::ModeChanged(m) => {
                    self.mode = *m;
                }
            }
        }
    }

    fn apply_passthrough(&mut self, key: &ProtoKeyEvent) {
        if key.phase != ProtoKeyPhase::Press
            || key.modifiers.ctrl
            || key.modifiers.alt
            || key.modifiers.meta
        {
            return;
        }
        if key.physical == ProtoPhysicalKey::Backspace {
            let _ = self.document.pop();
        } else if let Some(ref t) = key.text {
            self.document.push_str(t);
        } else if key.physical == ProtoPhysicalKey::Enter {
            self.document.push('\n');
        }
    }

    fn fail_open_reset(&mut self) {
        if !self.preedit.is_empty() {
            let committed = std::mem::take(&mut self.preedit);
            self.document.push_str(&committed);
        }
        self.candidates = None;
    }
}

#[cfg(unix)]
#[test]
fn real_engine_over_unix_socket_scripted_tsf_typing() {
    let dir = DirGuard(scratch_dir("unix-socket"));
    let sock_path = dir.0.join("akshar.sock");
    let pers_dir = dir.0.join("personalization");

    let settings = DesktopSettings {
        learning_enabled: false,
        ..DesktopSettings::default()
    };
    let service = make_service(&pers_dir, settings, Duration::ZERO);
    let mut listener = UnixListenerTransport::bind(&sock_path).expect("bind unix socket");
    let shutdown = Arc::new(AtomicBool::new(false));
    let shutdown_server = Arc::clone(&shutdown);
    let svc_server = Arc::clone(&service);

    let server_thread = thread::spawn(move || {
        serve_listener(svc_server, &mut listener, shutdown_server);
    });

    let mut client = UnixClient::connect(&sock_path, Duration::from_secs(2)).expect("connect");

    let hello = client
        .call(Request::Hello {
            client_pid: 100,
            client_arch: ClientArch::X64,
            client_name: String::from("notepad.exe"),
        })
        .expect("hello");
    assert!(matches!(hello, Response::HelloAck { .. }));

    let mut doc = FakeTsfDoc::default();
    let ctx_id = 1u64;
    let focus = ProtoFocusContext {
        field_kind: ProtoFieldKind::Text,
        private_session: false,
        capabilities: ProtoHostCapabilities {
            can_delete_before_caret: true,
            tracks_caret_moves: true,
        },
        app_id: String::from("notepad.exe"),
    };
    let resp = client
        .call(Request::FocusIn {
            context_id: ctx_id,
            focus,
        })
        .expect("focus in");
    if let Response::Actions { actions, .. } = resp {
        doc.apply_actions(&actions);
    }

    // Type "namaste " checking TestKey == ProcessKey on every keystroke.
    for ch in "namaste ".chars() {
        let mut ev = key_press(char_to_physical(ch), Some(&ch.to_string()));
        ev.text_before_caret = Some(doc.document.clone());

        let test_resp = client
            .call(Request::TestKey {
                context_id: ctx_id,
                key: ev.clone(),
            })
            .expect("test key");
        let (test_swallow, _) = match test_resp {
            Response::KeyTest {
                swallow,
                commits_before_passthrough,
                ..
            } => (swallow, commits_before_passthrough),
            other => panic!("unexpected test resp: {other:?}"),
        };

        let proc_resp = client
            .call(Request::ProcessKey {
                context_id: ctx_id,
                key: ev.clone(),
            })
            .expect("process key");
        let proc_swallow = match proc_resp {
            Response::KeyHandled {
                swallow, actions, ..
            } => {
                doc.apply_actions(&actions);
                swallow
            }
            other => panic!("unexpected proc resp: {other:?}"),
        };
        assert_eq!(
            test_swallow, proc_swallow,
            "TestKey and ProcessKey must agree for {ch:?}"
        );
        if !proc_swallow {
            doc.apply_passthrough(&ev);
        }

        // Balance release key check too
        let rel = key_release(char_to_physical(ch));
        let test_rel = client
            .call(Request::TestKey {
                context_id: ctx_id,
                key: rel.clone(),
            })
            .expect("test rel");
        let proc_rel = client
            .call(Request::ProcessKey {
                context_id: ctx_id,
                key: rel,
            })
            .expect("proc rel");
        match (test_rel, proc_rel) {
            (Response::KeyTest { swallow: a, .. }, Response::KeyHandled { swallow: b, .. }) => {
                assert_eq!(a, b, "TestKeyUp and KeyUp must agree");
            }
            other => panic!("unexpected release resp: {other:?}"),
        }
    }

    assert_eq!(doc.document, "नमस्ते ");
    assert!(doc.preedit.is_empty());

    // Backspace immediately after commit restores Roman letters "namaste"!
    let mut bksp = key_press(ProtoPhysicalKey::Backspace, None);
    bksp.text_before_caret = Some(doc.document.clone());
    let test_bksp = client
        .call(Request::TestKey {
            context_id: ctx_id,
            key: bksp.clone(),
        })
        .expect("test bksp");
    assert!(matches!(test_bksp, Response::KeyTest { swallow: true, .. }));
    let proc_bksp = client
        .call(Request::ProcessKey {
            context_id: ctx_id,
            key: bksp,
        })
        .expect("proc bksp");
    if let Response::KeyHandled {
        swallow, actions, ..
    } = proc_bksp
    {
        assert!(swallow);
        doc.apply_actions(&actions);
    }
    assert_eq!(doc.document, "");
    assert_eq!(doc.preedit, "namaste");

    // Escape commits verbatim Roman "namaste".
    let esc = key_press(ProtoPhysicalKey::Escape, None);
    let proc_esc = client
        .call(Request::ProcessKey {
            context_id: ctx_id,
            key: esc,
        })
        .expect("proc esc");
    if let Response::KeyHandled { actions, .. } = proc_esc {
        doc.apply_actions(&actions);
    }
    assert_eq!(doc.document, "namaste");
    assert!(doc.preedit.is_empty());

    // Protected password field: stay completely out.
    let _ = client
        .call(Request::FocusIn {
            context_id: 2,
            focus: ProtoFocusContext {
                field_kind: ProtoFieldKind::Password,
                private_session: true,
                capabilities: ProtoHostCapabilities::default(),
                app_id: String::from("msedge.exe"),
            },
        })
        .expect("focus password");
    let pw_key = key_press(ProtoPhysicalKey::KeyA, Some("a"));
    let pw_test = client
        .call(Request::TestKey {
            context_id: 2,
            key: pw_key.clone(),
        })
        .expect("test pw");
    assert!(matches!(
        pw_test,
        Response::KeyTest {
            swallow: false,
            commits_before_passthrough: false,
            ..
        }
    ));
    let pw_proc = client
        .call(Request::ProcessKey {
            context_id: 2,
            key: pw_key,
        })
        .expect("proc pw");
    match pw_proc {
        Response::KeyHandled {
            swallow, actions, ..
        } => {
            assert!(!swallow);
            assert!(actions.is_empty());
        }
        other => panic!("unexpected password response: {other:?}"),
    }

    // Ping & clean remote shutdown
    let pong = client.call(Request::Ping).expect("ping");
    assert!(matches!(
        pong,
        Response::Pong {
            engine_kind: akshar_win_proto::ProtoEngineKind::RealCore,
            ..
        }
    ));
    let _ = client.call(Request::Shutdown).expect("shutdown");
    shutdown.store(true, Ordering::Release);
    server_thread.join().expect("server thread exits cleanly");
}

#[test]
fn multiple_contexts_at_once_stay_isolated() {
    let dir = DirGuard(scratch_dir("multi-ctx"));
    let pers_dir = dir.0.join("personalization");
    let settings = DesktopSettings {
        learning_enabled: false,
        ..DesktopSettings::default()
    };

    let service = make_service(&pers_dir, settings, Duration::ZERO);
    let (mut listener, connector) = InMemoryListener::new();
    let shutdown = Arc::new(AtomicBool::new(false));
    let shutdown_srv = Arc::clone(&shutdown);
    let svc_srv = Arc::clone(&service);
    let server = thread::spawn(move || serve_listener(svc_srv, &mut listener, shutdown_srv));

    let mut c1 = connector.connect().expect("connect c1");
    let mut c2 = connector.connect().expect("connect c2");
    let t = Duration::from_secs(2);

    // Context 10: Romanized Notepad; Context 20: Password; Context 30: Terminal (English default)
    let _ = c1
        .call(
            Request::FocusIn {
                context_id: 10,
                focus: ProtoFocusContext {
                    field_kind: ProtoFieldKind::Text,
                    private_session: false,
                    capabilities: ProtoHostCapabilities {
                        can_delete_before_caret: true,
                        tracks_caret_moves: true,
                    },
                    app_id: String::from("notepad.exe"),
                },
            },
            t,
        )
        .unwrap();
    let _ = c1
        .call(
            Request::FocusIn {
                context_id: 20,
                focus: ProtoFocusContext {
                    field_kind: ProtoFieldKind::Password,
                    private_session: true,
                    capabilities: ProtoHostCapabilities::default(),
                    app_id: String::from("browser.exe"),
                },
            },
            t,
        )
        .unwrap();
    let _ = c2
        .call(
            Request::FocusIn {
                context_id: 30,
                focus: ProtoFocusContext {
                    field_kind: ProtoFieldKind::Terminal,
                    private_session: false,
                    capabilities: ProtoHostCapabilities::default(),
                    app_id: String::from("WindowsTerminal.exe"),
                },
            },
            t,
        )
        .unwrap();

    let mut doc10 = FakeTsfDoc::default();
    // Interleave typing "nepal" in ctx 10 with keys in password ctx 20 and terminal ctx 30.
    for ch in "nepal".chars() {
        if let Response::KeyHandled {
            swallow, actions, ..
        } = c1
            .call(
                Request::ProcessKey {
                    context_id: 10,
                    key: key_press(char_to_physical(ch), Some(&ch.to_string())),
                },
                t,
            )
            .unwrap()
        {
            assert!(swallow);
            doc10.apply_actions(&actions);
        }

        // Password field must always pass through untouched.
        if let Response::KeyHandled {
            swallow, actions, ..
        } = c1
            .call(
                Request::ProcessKey {
                    context_id: 20,
                    key: key_press(ProtoPhysicalKey::KeyX, Some("x")),
                },
                t,
            )
            .unwrap()
        {
            assert!(!swallow);
            assert!(actions.is_empty());
        }

        // Terminal defaults to English passthrough.
        if let Response::KeyHandled {
            swallow, actions, ..
        } = c2
            .call(
                Request::ProcessKey {
                    context_id: 30,
                    key: key_press(ProtoPhysicalKey::KeyL, Some("l")),
                },
                t,
            )
            .unwrap()
        {
            assert!(!swallow);
            assert!(actions.is_empty());
        }
    }

    // Commit ctx 10 with Space -> must produce "नेपाल " untouched by ctx 20 or ctx 30.
    if let Response::KeyHandled {
        swallow, actions, ..
    } = c1
        .call(
            Request::ProcessKey {
                context_id: 10,
                key: key_press(ProtoPhysicalKey::Space, Some(" ")),
            },
            t,
        )
        .unwrap()
    {
        assert!(swallow);
        doc10.apply_actions(&actions);
    }
    assert_eq!(doc10.document, "नेपाल ");

    shutdown.store(true, Ordering::Release);
    drop(c1);
    drop(c2);
    server.join().unwrap();
}

#[test]
fn fuzz_20000_random_key_sequences_slow_dying_restarting_host() {
    let dir = DirGuard(scratch_dir("fuzz-20k"));
    let pers_dir = dir.0.join("personalization");

    struct RunningHost {
        connector: InMemoryConnector,
        shutdown: Arc<AtomicBool>,
        handle: Option<thread::JoinHandle<()>>,
    }

    impl RunningHost {
        fn spawn(pers_dir: &Path, delay: Duration, wait_timeout_ms: u32) -> Self {
            let settings = DesktopSettings {
                learning_enabled: false,
                engine_wait_timeout_ms: wait_timeout_ms,
                ..DesktopSettings::default()
            };
            let service = make_service(pers_dir, settings, delay);
            let (mut listener, connector) = InMemoryListener::new();
            let shutdown = Arc::new(AtomicBool::new(false));
            let shutdown_srv = Arc::clone(&shutdown);
            let handle =
                thread::spawn(move || serve_listener(service, &mut listener, shutdown_srv));
            Self {
                connector,
                shutdown,
                handle: Some(handle),
            }
        }

        fn kill(mut self) {
            self.connector.kill_host();
            self.shutdown.store(true, Ordering::Release);
            if let Some(h) = self.handle.take() {
                let _ = h.join();
            }
        }
    }

    let mut host = Some(RunningHost::spawn(&pers_dir, Duration::ZERO, 20));
    let mut client: Option<InMemoryClient> = host.as_ref().unwrap().connector.connect().ok();
    let mut docs = [
        FakeTsfDoc::default(),
        FakeTsfDoc::default(),
        FakeTsfDoc::default(),
    ];
    let field_kinds = [
        ProtoFieldKind::Text,
        ProtoFieldKind::Text,
        ProtoFieldKind::Password,
    ];

    let focus_all = |client: &mut InMemoryClient| {
        for (i, &fk) in field_kinds.iter().enumerate() {
            let _ = client.call(
                Request::FocusIn {
                    context_id: (i as u64) + 1,
                    focus: ProtoFocusContext {
                        field_kind: fk,
                        private_session: fk == ProtoFieldKind::Password,
                        capabilities: ProtoHostCapabilities {
                            can_delete_before_caret: i == 0,
                            tracks_caret_moves: i == 0,
                        },
                        app_id: format!("app-{i}.exe"),
                    },
                },
                Duration::from_millis(500),
            );
        }
    };
    focus_all(client.as_mut().unwrap());

    let mut rng = 0xD1B5_4A32_D192_ED03u64;
    let mut next = || -> u64 {
        rng ^= rng << 13;
        rng ^= rng >> 7;
        rng ^= rng << 17;
        rng
    };

    let letters: &[char] = &[
        'a', 'b', 'c', 'd', 'e', 'g', 'h', 'i', 'j', 'k', 'l', 'm', 'n', 'o', 'p', 'r', 's', 't',
        'u', 'w', 'y',
    ];
    let mut agreed_checks = 0usize;
    let mut fail_open_keys = 0usize;
    let mut restarts = 0usize;

    // 20,000 randomized key steps across 3 contexts with periodic slow, dying, and restarting host.
    for step in 0..20_000usize {
        // Periodically simulate dying host, slow host, and clean restart.
        if step > 0 && step % 5_000 == 0 {
            if let Some(h) = host.take() {
                h.kill();
            }
            client = None;
            for d in &mut docs {
                d.fail_open_reset();
            }
        } else if step > 0 && step % 5_000 == 120 {
            // Restart host: alternate normal fast host and slightly slow host (4 ms delay vs 2 ms wait)
            let is_slow = restarts.is_multiple_of(2);
            let (delay, wait_ms) = if is_slow {
                (Duration::from_millis(4), 1)
            } else {
                (Duration::ZERO, 20)
            };
            host = Some(RunningHost::spawn(&pers_dir, delay, wait_ms));
            client = host.as_ref().unwrap().connector.connect().ok();
            if let Some(ref mut c) = client {
                focus_all(c);
            }
            restarts += 1;
        }

        let ctx_idx = (next() as usize) % docs.len();
        let ctx_id = (ctx_idx as u64) + 1;

        let pick = next() % 100;
        let mut key = if pick < 55 {
            let ch = letters[(next() as usize) % letters.len()];
            key_press(char_to_physical(ch), Some(&ch.to_string()))
        } else if pick < 68 {
            key_press(ProtoPhysicalKey::Space, Some(" "))
        } else if pick < 76 {
            key_press(ProtoPhysicalKey::Backspace, None)
        } else if pick < 81 {
            key_press(ProtoPhysicalKey::ArrowDown, None)
        } else if pick < 85 {
            key_press(ProtoPhysicalKey::ArrowUp, None)
        } else if pick < 89 {
            let d = char::from(b'1' + ((next() % 5) as u8));
            key_press(char_to_physical(d), Some(&d.to_string()))
        } else if pick < 93 {
            key_press(ProtoPhysicalKey::Enter, None)
        } else if pick < 96 {
            key_press(ProtoPhysicalKey::Escape, None)
        } else if pick < 98 {
            key_press(ProtoPhysicalKey::Period, Some("."))
        } else {
            // Mode-switch shortcut Alt+Backquote
            ProtoKeyEvent {
                physical: ProtoPhysicalKey::Backquote,
                text: None,
                is_dead_key: false,
                modifiers: ProtoModifiers {
                    alt: true,
                    ..ProtoModifiers::NONE
                },
                repeat: false,
                phase: ProtoKeyPhase::Press,
                text_before_caret: None,
                text_after_caret: None,
            }
        };
        // Like real akshar-tsf, only forward a bounded suffix before the caret (<= 256 bytes).
        let doc_str = &docs[ctx_idx].document;
        let tail = if doc_str.len() <= 256 {
            doc_str.as_str()
        } else {
            let mut s = doc_str.len() - 256;
            while s < doc_str.len() && !doc_str.is_char_boundary(s) {
                s += 1;
            }
            &doc_str[s..]
        };
        key.text_before_caret = Some(tail.to_owned());

        let call_timeout = Duration::from_millis(250);
        if let Some(ref mut c) = client {
            let test_res = c.call(
                Request::TestKey {
                    context_id: ctx_id,
                    key: key.clone(),
                },
                call_timeout,
            );
            let proc_res = c.call(
                Request::ProcessKey {
                    context_id: ctx_id,
                    key: key.clone(),
                },
                call_timeout,
            );

            match (test_res, proc_res) {
                (
                    Ok(Response::KeyTest {
                        swallow: test_sw, ..
                    }),
                    Ok(Response::KeyHandled {
                        swallow: proc_sw,
                        actions,
                        ..
                    }),
                ) => {
                    assert_eq!(
                        test_sw, proc_sw,
                        "step {step} ctx {ctx_id}: TestKey ({test_sw}) != ProcessKey ({proc_sw}) for {key:?}"
                    );
                    agreed_checks += 1;
                    if field_kinds[ctx_idx] == ProtoFieldKind::Password {
                        assert!(!proc_sw, "password field must never swallow keys");
                        assert!(actions.is_empty(), "password field must emit zero actions");
                    }
                    docs[ctx_idx].apply_actions(&actions);
                    if !proc_sw {
                        docs[ctx_idx].apply_passthrough(&key);
                    }
                }
                _ => {
                    // Host failed or timed out: fail open cleanly, zero lost keys!
                    client = None;
                    for d in &mut docs {
                        d.fail_open_reset();
                    }
                    docs[ctx_idx].apply_passthrough(&key);
                    fail_open_keys += 1;
                }
            }
        } else {
            // Host is currently dead: keys pass straight through as typed!
            let before_len = docs[ctx_idx].document.len();
            docs[ctx_idx].apply_passthrough(&key);
            if key.text.is_some()
                && !key.modifiers.alt
                && !key.modifiers.ctrl
                && key.physical != ProtoPhysicalKey::Backspace
            {
                assert!(
                    docs[ctx_idx].document.len() > before_len,
                    "key must pass through verbatim when host is down"
                );
            }
            fail_open_keys += 1;
        }
    }

    assert!(
        agreed_checks > 18_000,
        "expected >18k verified TestKey==ProcessKey steps, got {agreed_checks}"
    );
    assert!(
        fail_open_keys > 200,
        "expected fail-open pass-through steps during downtime, got {fail_open_keys}"
    );
    assert!(
        restarts >= 3,
        "expected at least 3 host restarts, got {restarts}"
    );

    if let Some(h) = host.take() {
        h.kill();
    }
}

#[test]
fn random_and_truncated_messages_over_transport_never_crash_host() {
    let dir = DirGuard(scratch_dir("malformed-transport"));
    let pers_dir = dir.0.join("personalization");
    let settings = DesktopSettings {
        learning_enabled: false,
        ..DesktopSettings::default()
    };
    let service = make_service(&pers_dir, settings, Duration::ZERO);
    let (mut listener, connector) = InMemoryListener::new();
    let shutdown = Arc::new(AtomicBool::new(false));
    let shutdown_srv = Arc::clone(&shutdown);
    let server = thread::spawn(move || serve_listener(service, &mut listener, shutdown_srv));

    let mut rng = 0x1234_5678_9ABC_DEF0u64;
    let mut next = || -> u64 {
        rng ^= rng << 13;
        rng ^= rng >> 7;
        rng ^= rng << 17;
        rng
    };

    // Send 200 malformed/random/truncated frames over fresh connections.
    for i in 0..200usize {
        let mut c = connector.connect().expect("connect");
        let bad_bytes = if i % 4 == 0 {
            // Valid length header, random garbage payload
            let body_len = 16 + ((next() as usize) % 48);
            let mut v = Vec::with_capacity(4 + body_len);
            v.extend_from_slice(&(body_len as u32).to_le_bytes());
            for _ in 0..body_len {
                v.push((next() & 0xFF) as u8);
            }
            v
        } else if i % 4 == 1 {
            // Truncated frame (header promises 100 bytes, only 10 delivered)
            let mut v = Vec::new();
            v.extend_from_slice(&100u32.to_le_bytes());
            v.extend_from_slice(b"AKWP\x01\x00\x01\x00\x00\x00");
            v
        } else if i % 4 == 2 {
            // Oversized length prefix (10 MiB)
            (10u32 * 1024 * 1024).to_le_bytes().to_vec()
        } else {
            // Zero-length frame
            0u32.to_le_bytes().to_vec()
        };
        let _ = c.send_raw_bytes(bad_bytes);
        let _ = c.recv_response(Duration::from_millis(50));
    }

    // Host must still be completely healthy and translate "nepal " -> "नेपाल "!
    let mut healthy = connector.connect().expect("healthy client connects");
    let t = Duration::from_secs(2);
    let _ = healthy
        .call(
            Request::FocusIn {
                context_id: 99,
                focus: ProtoFocusContext::default(),
            },
            t,
        )
        .expect("focus in");
    let mut doc = FakeTsfDoc::default();
    for ch in "nepal ".chars() {
        if let Response::KeyHandled { actions, .. } = healthy
            .call(
                Request::ProcessKey {
                    context_id: 99,
                    key: key_press(char_to_physical(ch), Some(&ch.to_string())),
                },
                t,
            )
            .expect("healthy process key")
        {
            doc.apply_actions(&actions);
        }
    }
    assert_eq!(doc.document, "नेपाल ");

    shutdown.store(true, Ordering::Release);
    drop(healthy);
    server.join().unwrap();
}
