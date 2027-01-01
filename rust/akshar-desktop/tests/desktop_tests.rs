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
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Instant;

use akshar_core::{
    AksharEngine, FieldPolicy, InputMode, OverlayMutation, PrivacyMode, SuggestionRequest,
};
use akshar_desktop::{
    build_engine, build_engine_or_stub, discover_assets, format_shortcut, load_assets,
    parse_shortcut, AksharPaths, DesktopError, DesktopMode, DesktopSettings, EngineKind,
    FlushOutcome, LearningStore, ListTheme, LoadOutcome, SettingsLoadStatus, SettingsStore,
};
use akshar_session::{
    Action, DirectLayout, EngineAnswer, FieldKind, FocusContext, HostCapabilities, InlineDisplay,
    KeyEvent, Modifiers, PhysicalKey, Session, SessionClock, SessionEvent, SessionSettings,
    Shortcut, TypingMode,
};

static DIR_COUNTER: AtomicU64 = AtomicU64::new(1);

fn temp_test_dir(label: &str) -> PathBuf {
    let base = std::env::var_os("AKSHAR_SCRATCH")
        .map(PathBuf::from)
        .unwrap_or_else(std::env::temp_dir)
        .join("akshar-desktop-tests");
    let seq = DIR_COUNTER.fetch_add(1, Ordering::Relaxed);
    let pid = std::process::id();
    let dir = base.join(format!("{label}-{pid}-{seq}"));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).expect("create temp test dir");
    dir
}

struct DirGuard(PathBuf);
impl Drop for DirGuard {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

#[test]
fn discovers_and_mmaps_real_shipped_assets_readonly() {
    let repo_ime_dir = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../app/src/main/assets/ime")
        .canonicalize()
        .expect("repo shipped assets dir exists");

    let paths = discover_assets(&[repo_ime_dir]);
    assert!(paths.nepali_akd.is_some(), "expected akshar_ne_v1.akd");
    assert!(paths.nepali_aliases_tsv.is_some(), "expected aliases tsv");
    assert!(paths.nepali_roman_tsv.is_some(), "expected roman tsv");
    assert!(paths.english_tsv.is_some(), "expected english tsv");
    assert!(paths.mixed_case_names.is_some(), "expected names list");
    assert!(
        !paths.language_model_aklm.is_empty(),
        "expected bundled open-sa aklm"
    );

    let assets = load_assets(&paths).expect("mmap shipped assets");
    let akd = assets.nepali_akd.as_ref().expect("akd mapped");
    assert!(akd.len() > 1024);
    assert_eq!(&akd[..4], b"AKD1", "AKD1 magic header intact");

    let direct_engine = build_engine(&assets).expect("real core engine builds from shipped assets");
    let (engine, kind) = build_engine_or_stub(&assets).expect("real engine returned");
    assert_eq!(kind, EngineKind::RealCore);
    let req = SuggestionRequest {
        mode: InputMode::RomanizedNepali,
        composing: String::from("namaste"),
        text_before_cursor: String::from("namaste"),
        text_after_cursor: String::new(),
        previous_word: None,
        previous_previous_word: None,
        max_candidates: 5,
        privacy: PrivacyMode::Normal,
        can_use_personal_data: false,
        field: FieldPolicy::default(),
        epoch_day: 20_818,
        generation: 0,
    };
    let resp = engine.suggest(&req, None).expect("real engine suggests");
    assert_eq!(resp.candidates[0].text, "नमस्ते");
    let resp2 = direct_engine
        .suggest(&req, None)
        .expect("direct real engine suggests");
    assert_eq!(resp2.candidates[0].text, "नमस्ते");
}

#[test]
fn settings_round_trip_and_unknown_keys_preserved() {
    let dir = DirGuard(temp_test_dir("settings-rt"));
    let file_path = dir.0.join("settings.toml");
    let initial = r#"# User customized header comment
future_flag = true
mode = "direct"
layout = "preeti_half_shift"
shortcut = "Alt+Backquote"
nepali_digits = true
inline_display = "roman"
learning_enabled = false
list_size = 7
theme = "dark"
custom_key = "keep me verbatim"

[future_section]
something = 42
"#;
    fs::write(&file_path, initial).expect("seed settings");

    let mut store = SettingsStore::new(&file_path);
    let loaded = store.load();
    assert_eq!(loaded.status, SettingsLoadStatus::Loaded);
    assert_eq!(loaded.settings.mode, DesktopMode::Direct);
    assert_eq!(loaded.settings.layout, DirectLayout::PreetiHalfShift);
    assert_eq!(
        loaded.settings.shortcut,
        Shortcut::validated(PhysicalKey::Backquote, false, true, false, false)
    );
    assert!(loaded.settings.nepali_digits);
    assert_eq!(loaded.settings.inline_display, InlineDisplay::Roman);
    assert!(!loaded.settings.learning_enabled);
    assert_eq!(loaded.settings.list_size, 7);
    assert_eq!(loaded.settings.theme, ListTheme::Dark);

    let session_settings = loaded.settings.to_session_settings();
    assert_eq!(
        session_settings.mode,
        TypingMode::Direct(DirectLayout::PreetiHalfShift)
    );
    assert_eq!(session_settings.max_candidates, 7);

    // Modify one known key and save; unknown keys, comments, and sections must survive!
    let mut updated = loaded.settings;
    updated.mode = DesktopMode::RomanizedNepaliOnly;
    updated.list_size = 5;
    store.save(&updated).expect("save updated settings");

    let written = fs::read_to_string(&file_path).expect("read written settings");
    assert!(written.contains("# User customized header comment"));
    assert!(written.contains("future_flag = true"));
    assert!(written.contains("custom_key = \"keep me verbatim\""));
    assert!(written.contains("[future_section]"));
    assert!(written.contains("something = 42"));
    assert!(written.contains("mode = \"romanized_nepali_only\""));
    assert!(written.contains("list_size = 5"));

    // Reloading must parse cleanly with the updated values.
    let mut reload_store = SettingsStore::new(&file_path);
    let reloaded = reload_store.load();
    assert_eq!(reloaded.status, SettingsLoadStatus::Loaded);
    assert_eq!(reloaded.settings.mode, DesktopMode::RomanizedNepaliOnly);
    assert_eq!(reloaded.settings.list_size, 5);
}

#[test]
fn damaged_settings_never_crash_and_never_overwrite_silently() {
    let dir = DirGuard(temp_test_dir("settings-damaged"));
    let file_path = dir.0.join("settings.toml");
    let broken =
        "this is not valid\nmode = \"unknown_mode\"\nshortcut = \"Ctrl+Space\"\nlist_size = 999\n";
    fs::write(&file_path, broken).expect("write broken settings");

    let mut store = SettingsStore::new(&file_path);
    let outcome = store.load();
    assert!(store.is_damaged());
    match outcome.status {
        SettingsLoadStatus::Damaged { warnings } => {
            assert!(
                warnings.len() >= 4,
                "expected warnings for each broken line"
            );
        }
        other => panic!("expected Damaged status, got {other:?}"),
    }
    // Safe defaults used for damaged keys.
    assert_eq!(outcome.settings.mode, DesktopMode::RomanizedMixed);
    assert_eq!(outcome.settings.list_size, 5);

    // Normal save MUST refuse so the user's broken file is never silently clobbered.
    let save_err = store
        .save(&outcome.settings)
        .expect_err("must refuse silent overwrite");
    assert!(matches!(
        save_err,
        DesktopError::SettingsDamagedWillNotOverwrite { .. }
    ));
    assert_eq!(fs::read_to_string(&file_path).unwrap(), broken);

    // Invalid UTF-8 bytes also never crash and never overwrite.
    fs::write(&file_path, [0xFF, 0xFE, 0x00, 0x80]).expect("write invalid utf8");
    let outcome2 = store.load();
    assert!(matches!(
        outcome2.status,
        SettingsLoadStatus::Damaged { .. }
    ));
    assert!(store.save(&outcome2.settings).is_err());
    assert_eq!(fs::read(&file_path).unwrap(), vec![0xFF, 0xFE, 0x00, 0x80]);

    // Explicit user reset succeeds.
    store
        .save_replacing_damaged(&DesktopSettings::default())
        .expect("explicit reset succeeds");
    assert!(!store.is_damaged());
    assert_eq!(store.load().status, SettingsLoadStatus::Loaded);
}

#[test]
fn shortcut_parser_validates_os_reserved_shortcuts() {
    let default_str = format_shortcut(Shortcut::DEFAULT_MODE_SWITCH);
    #[cfg(target_os = "windows")]
    assert_eq!(default_str, "Alt+Backquote");
    #[cfg(target_os = "macos")]
    assert_eq!(default_str, "Ctrl+Shift+Semicolon");
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    assert_eq!(default_str, "Ctrl+Alt+Space");
    assert_eq!(
        parse_shortcut(&default_str).unwrap(),
        Some(Shortcut::DEFAULT_MODE_SWITCH)
    );
    // All three per-OS defaults must round-trip cleanly.
    for (shortcut, expected) in [
        (Shortcut::DEFAULT_WINDOWS_MODE_SWITCH, "Alt+Backquote"),
        (Shortcut::DEFAULT_MACOS_MODE_SWITCH, "Ctrl+Shift+Semicolon"),
        (Shortcut::DEFAULT_LINUX_MODE_SWITCH, "Ctrl+Alt+Space"),
    ] {
        assert_eq!(format_shortcut(shortcut), expected);
        assert_eq!(parse_shortcut(expected).unwrap(), Some(shortcut));
    }
    assert_eq!(parse_shortcut("none").unwrap(), None);
    // Reserved OS shortcuts must be rejected cleanly.
    assert!(parse_shortcut("Ctrl+Space").is_err());
    assert!(parse_shortcut("Super+Space").is_err());
    assert!(parse_shortcut("Alt+Tab").is_err());
    assert!(parse_shortcut("Ctrl+C").is_err());
}

#[test]
fn learning_off_never_reads_or_writes_disk() {
    let dir = DirGuard(temp_test_dir("learning-off"));
    let pers_dir = dir.0.join("personalization");
    let engine = AksharEngine::stub();

    let mut store = LearningStore::new(&pers_dir, false, false);
    assert_eq!(
        store.load_if_enabled(&engine).unwrap(),
        LoadOutcome::Disabled
    );
    store.mark_dirty(Instant::now());
    assert!(!store.is_dirty());
    assert_eq!(store.flush_now(&engine).unwrap(), FlushOutcome::Disabled);
    assert!(
        !pers_dir.exists(),
        "disabled learning store must not even create directory"
    );
}

#[test]
fn paths_helper_builds_expected_locations() {
    let paths = AksharPaths::from_roots("/tmp/cfg", "/tmp/state", vec![PathBuf::from("/tmp/data")]);
    assert_eq!(
        paths.settings_file(),
        PathBuf::from("/tmp/cfg/settings.toml")
    );
    assert_eq!(
        paths.learned_file(),
        PathBuf::from("/tmp/state/personalization/learned-v1.tsv")
    );
}

#[test]
fn windows_path_resolution_precedence() {
    let env = akshar_desktop::WindowsPathEnv {
        appdata: Some("C:/Users/Alice/AppData/Roaming"),
        local_appdata: Some("C:/Users/Alice/AppData/Local"),
        userprofile: Some("C:/Users/Alice"),
        program_files: Some("C:/Program Files"),
        program_files_x86: Some("C:/Program Files (x86)"),
        program_data: Some("C:/ProgramData"),
        akshar_data_dir: Some("D:/CustomData"),
        exe_dir: Some(Path::new("C:/Program Files/Akshar/bin")),
        extra_data_dir: Some(Path::new("E:/Override")),
    };
    let paths = akshar_desktop::resolve_windows_paths(&env).expect("resolves paths");
    assert_eq!(
        paths.config_dir,
        PathBuf::from("C:/Users/Alice/AppData/Roaming/Akshar")
    );
    assert_eq!(
        paths.state_dir,
        PathBuf::from("C:/Users/Alice/AppData/Local/Akshar")
    );
    assert_eq!(paths.data_search_dirs[0], PathBuf::from("E:/Override"));
    assert_eq!(paths.data_search_dirs[1], PathBuf::from("D:/CustomData"));
    assert!(paths
        .data_search_dirs
        .contains(&PathBuf::from("C:/Program Files/Akshar/data")));
    assert!(paths
        .data_search_dirs
        .contains(&PathBuf::from("C:/Program Files (x86)/Akshar/data")));
    assert!(paths
        .data_search_dirs
        .contains(&PathBuf::from("C:/ProgramData/Akshar/data")));

    // Empty env returns None cleanly without panicking.
    assert!(
        akshar_desktop::resolve_windows_paths(&akshar_desktop::WindowsPathEnv::default()).is_none()
    );
}

#[test]
fn damaged_learning_file_reports_error_without_crashing() {
    let dir = DirGuard(temp_test_dir("learning-damaged"));
    let pers_dir = dir.0.join("personalization");
    fs::create_dir_all(&pers_dir).unwrap();
    let file_path = pers_dir.join("learned-v1.tsv");
    let engine = AksharEngine::stub();

    // Missing header
    fs::write(&file_path, "not a header\nroman_pref\ta\tb\n").unwrap();
    let mut store = LearningStore::new(&pers_dir, true, false);
    assert!(matches!(
        store.load_if_enabled(&engine),
        Err(DesktopError::DamagedLearningFile { .. })
    ));

    // Invalid UTF-8
    fs::write(&file_path, b"# akshar-user-lexicon v1\n\xff\xfe\n").unwrap();
    assert!(matches!(
        store.load_if_enabled(&engine),
        Err(DesktopError::DamagedLearningFile { .. })
    ));
}

#[test]
fn real_engine_session_learning_lifecycle_and_privacy_gates() {
    let repo_ime_dir = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../app/src/main/assets/ime")
        .canonicalize()
        .expect("repo shipped assets dir exists");
    let asset_paths = discover_assets(&[repo_ime_dir]);
    let loaded_assets = load_assets(&asset_paths).expect("load shipped assets");

    let dir = DirGuard(temp_test_dir("real-session-learning"));
    let pers_dir = dir.0.join("personalization");

    let engine = build_engine(&loaded_assets).expect("real core engine builds");
    let mut learning = LearningStore::new(&pers_dir, true, false);

    let key_char = |c: char| {
        let physical = match c.to_ascii_lowercase() {
            'a' => PhysicalKey::KeyA,
            'b' => PhysicalKey::KeyB,
            'c' => PhysicalKey::KeyC,
            'd' => PhysicalKey::KeyD,
            'e' => PhysicalKey::KeyE,
            'f' => PhysicalKey::KeyF,
            'g' => PhysicalKey::KeyG,
            'h' => PhysicalKey::KeyH,
            'i' => PhysicalKey::KeyI,
            'j' => PhysicalKey::KeyJ,
            'k' => PhysicalKey::KeyK,
            'l' => PhysicalKey::KeyL,
            'm' => PhysicalKey::KeyM,
            'n' => PhysicalKey::KeyN,
            'o' => PhysicalKey::KeyO,
            'p' => PhysicalKey::KeyP,
            'q' => PhysicalKey::KeyQ,
            'r' => PhysicalKey::KeyR,
            's' => PhysicalKey::KeyS,
            't' => PhysicalKey::KeyT,
            'u' => PhysicalKey::KeyU,
            'v' => PhysicalKey::KeyV,
            'w' => PhysicalKey::KeyW,
            'x' => PhysicalKey::KeyX,
            'y' => PhysicalKey::KeyY,
            'z' => PhysicalKey::KeyZ,
            _ => PhysicalKey::Space,
        };
        let s = c.to_string();
        KeyEvent::press(physical, Some(&s), Modifiers::NONE)
    };
    let key_special = |k: PhysicalKey| {
        let text = if k == PhysicalKey::Space {
            Some(" ")
        } else {
            None
        };
        KeyEvent::press(k, text, Modifiers::NONE)
    };

    let drive = |session: &mut Session,
                 eng: &AksharEngine,
                 store: &mut LearningStore,
                 event: SessionEvent,
                 committed: &mut String,
                 last_list: &mut Vec<String>,
                 learn_count: &mut usize| {
        let mut queue = session.handle(event);
        let mut idx = 0;
        while idx < queue.len() {
            let act = queue[idx].clone();
            idx += 1;
            match act {
                Action::CommitText(s) => committed.push_str(&s),
                Action::ShowCandidates(list) | Action::UpdateCandidates(list) => {
                    *last_list = list.rows.into_iter().map(|r| r.text).collect();
                }
                Action::HideCandidates => last_list.clear(),
                Action::RequestEngine(req) => {
                    let ans = eng.suggest(&req.request, None);
                    let more = session.handle(SessionEvent::EngineAnswer(EngineAnswer {
                        generation: req.generation,
                        result: ans,
                    }));
                    queue.extend(more);
                }
                Action::WaitForEngine { generation, .. } => {
                    let more = session.handle(SessionEvent::EngineWaitTimedOut { generation });
                    queue.extend(more);
                }
                Action::Learn(learn_action) => {
                    *learn_count += 1;
                    let mut mutated = false;
                    for m in learn_action.into_overlay_mutations() {
                        if eng.mutate_overlay(m).unwrap_or(false) {
                            mutated = true;
                        }
                    }
                    if mutated {
                        store.mark_dirty(Instant::now());
                    }
                }
                _ => {}
            }
        }
    };

    let mut settings = SessionSettings {
        mode: TypingMode::RomanizedMixed,
        learning_enabled: true,
        use_personal_data: true,
        max_candidates: 5,
        ..SessionSettings::default()
    };
    let mut session = Session::new(settings.clone());
    let normal_ctx = FocusContext::of(FieldKind::Text).with_capabilities(HostCapabilities {
        can_delete_before_caret: true,
        tracks_caret_moves: true,
    });
    let mut committed = String::new();
    let mut last_list = Vec::new();
    let mut learn_count = 0usize;

    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::SetClock(SessionClock {
            epoch_day: 20_587,
            now_ms: 1_000,
        }),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::FocusIn(normal_ctx),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );

    // 1. Type "ram": default top candidate is "राम", verbatim "ram" is also offered.
    for c in "ram".chars() {
        drive(
            &mut session,
            &engine,
            &mut learning,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    assert_eq!(last_list.first().map(String::as_str), Some("राम"));
    let verbatim_idx = last_list
        .iter()
        .position(|w| w == "ram")
        .expect("verbatim 'ram' offered");

    // Pick verbatim "ram" explicitly twice so the preference promotes "ram" to top rank.
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::CandidateClicked {
            index: verbatim_idx,
        },
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    assert!(committed.ends_with("ram"));
    assert!(learn_count >= 1);

    for c in "ram".chars() {
        drive(
            &mut session,
            &engine,
            &mut learning,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    let verbatim_idx2 = last_list
        .iter()
        .position(|w| w == "ram")
        .expect("verbatim 'ram' offered on 2nd pass");
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::CandidateClicked {
            index: verbatim_idx2,
        },
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );

    // Verify 3rd typing of "ram" now ranks "ram" first!
    for c in "ram".chars() {
        drive(
            &mut session,
            &engine,
            &mut learning,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    assert_eq!(
        last_list.first().map(String::as_str),
        Some("ram"),
        "confirmed verbatim preference must promote 'ram' to #1, got {last_list:?}"
    );
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::Key(key_special(PhysicalKey::Escape)),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );

    // 2. Backspace restore + rejection after auto-commit of "namaste" suppresses future auto-commit.
    for c in "namaste".chars() {
        drive(
            &mut session,
            &engine,
            &mut learning,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    assert_eq!(last_list.first().map(String::as_str), Some("नमस्ते"));
    committed.clear();
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::Key(key_special(PhysicalKey::Space)),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    assert_eq!(committed, "नमस्ते ");
    let prev_learn = learn_count;
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::Key(key_special(PhysicalKey::Backspace)),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    assert!(
        learn_count > prev_learn,
        "Backspace restore must emit rejection learning action"
    );
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::Key(key_special(PhysicalKey::Escape)),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    for c in "namaste".chars() {
        drive(
            &mut session,
            &engine,
            &mut learning,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    committed.clear();
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::Key(key_special(PhysicalKey::Space)),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    assert_eq!(
        committed, "namaste ",
        "rejected auto-commit must stay verbatim on Space"
    );

    // 3. Blocking a candidate via CandidateRemoved removes it from future suggestions.
    for c in "ghar".chars() {
        drive(
            &mut session,
            &engine,
            &mut learning,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    let blocked_word = last_list[0].clone();
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::CandidateRemoved { index: 0 },
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::Key(key_special(PhysicalKey::Escape)),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    for c in "ghar".chars() {
        drive(
            &mut session,
            &engine,
            &mut learning,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    assert!(
        !last_list.contains(&blocked_word),
        "blocked word {blocked_word:?} must not reappear in {last_list:?}"
    );
    drive(
        &mut session,
        &engine,
        &mut learning,
        SessionEvent::Key(key_special(PhysicalKey::Escape)),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );

    // 4. Flush to disk and reload into a brand-new real engine + session: persistence survives!
    assert_eq!(learning.flush_now(&engine).unwrap(), FlushOutcome::Written);
    let engine2 = build_engine(&loaded_assets).expect("second real core engine");
    let mut learning2 = LearningStore::new(&pers_dir, true, false);
    assert_eq!(
        learning2.load_if_enabled(&engine2).unwrap(),
        LoadOutcome::Loaded
    );
    let mut session2 = Session::new(settings.clone());
    drive(
        &mut session2,
        &engine2,
        &mut learning2,
        SessionEvent::SetClock(SessionClock {
            epoch_day: 20_587,
            now_ms: 2_000,
        }),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    drive(
        &mut session2,
        &engine2,
        &mut learning2,
        SessionEvent::FocusIn(normal_ctx),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    for c in "ram".chars() {
        drive(
            &mut session2,
            &engine2,
            &mut learning2,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    assert_eq!(
        last_list.first().map(String::as_str),
        Some("ram"),
        "persisted preference must survive engine reload"
    );

    // 5. Privacy gate: private session hides personal preference and emits zero learning actions.
    let private_ctx = FocusContext::of(FieldKind::Text)
        .with_private_session(true)
        .with_capabilities(normal_ctx.capabilities);
    drive(
        &mut session2,
        &engine2,
        &mut learning2,
        SessionEvent::FocusIn(private_ctx),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    let before_priv_learn = learn_count;
    for c in "ram".chars() {
        drive(
            &mut session2,
            &engine2,
            &mut learning2,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    assert_eq!(
        last_list.first().map(String::as_str),
        Some("राम"),
        "private session must ignore personal preference"
    );
    drive(
        &mut session2,
        &engine2,
        &mut learning2,
        SessionEvent::Key(key_special(PhysicalKey::Space)),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    assert_eq!(
        learn_count, before_priv_learn,
        "private session must emit zero learning actions"
    );

    // 6. Privacy gate: learning_enabled = false emits zero learning actions.
    settings.learning_enabled = false;
    drive(
        &mut session2,
        &engine2,
        &mut learning2,
        SessionEvent::FocusIn(normal_ctx),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    drive(
        &mut session2,
        &engine2,
        &mut learning2,
        SessionEvent::UpdateSettings(settings),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    let before_off_learn = learn_count;
    for c in "nepal".chars() {
        drive(
            &mut session2,
            &engine2,
            &mut learning2,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    drive(
        &mut session2,
        &engine2,
        &mut learning2,
        SessionEvent::Key(key_special(PhysicalKey::Space)),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    assert_eq!(
        learn_count, before_off_learn,
        "learning_enabled = false must emit zero learning actions"
    );

    // 7. Privacy gate: password field never composes or learns, and engine refuses sensitive writes.
    drive(
        &mut session2,
        &engine2,
        &mut learning2,
        SessionEvent::FocusIn(
            FocusContext::of(FieldKind::Password).with_capabilities(normal_ctx.capabilities),
        ),
        &mut committed,
        &mut last_list,
        &mut learn_count,
    );
    for c in "secret".chars() {
        drive(
            &mut session2,
            &engine2,
            &mut learning2,
            SessionEvent::Key(key_char(c)),
            &mut committed,
            &mut last_list,
            &mut learn_count,
        );
    }
    assert!(last_list.is_empty());
    assert_eq!(learn_count, before_off_learn);
    assert!(!engine2
        .mutate_overlay(OverlayMutation::RecordCommit {
            word: String::from("secret"),
            previous_word: None,
            privacy: PrivacyMode::SensitiveField,
        })
        .unwrap());
}

#[cfg(feature = "dev-word-table-engine")]
mod dev_engine_and_learning_tests {
    use super::*;
    use std::time::Duration;

    use akshar_core::OverlayMutation;
    use akshar_desktop::{build_dev_word_table_engine, LEARNED_TSV_HEADER};

    #[test]
    fn learning_file_permissions_quiet_flush_reload_and_clear() {
        let dir = DirGuard(temp_test_dir("learning-e2e"));
        let pers_dir = dir.0.join("personalization");
        let engine = build_dev_word_table_engine();

        let mut store =
            LearningStore::new(&pers_dir, true, false).with_debounce(Duration::from_millis(50));
        assert_eq!(
            store.load_if_enabled(&engine).unwrap(),
            LoadOutcome::NotFound
        );
        assert!(!pers_dir.exists());

        engine
            .mutate_overlay(OverlayMutation::RecordRomanizedPreference {
                roman_input: String::from("pani"),
                target_word: String::from("पनि"),
                is_verbatim: false,
                is_auto_committed: false,
                epoch_day: 20_818,
                privacy: PrivacyMode::Normal,
            })
            .unwrap();
        engine
            .mutate_overlay(OverlayMutation::RecordRomanizedPreference {
                roman_input: String::from("pani"),
                target_word: String::from("पनि"),
                is_verbatim: false,
                is_auto_committed: false,
                epoch_day: 20_818,
                privacy: PrivacyMode::Normal,
            })
            .unwrap();

        let t0 = Instant::now();
        store.mark_dirty(t0);
        // Before quiet debounce elapses, nothing is written.
        assert_eq!(
            store
                .flush_if_quiet(t0 + Duration::from_millis(10), &engine)
                .unwrap(),
            FlushOutcome::SkippedNotDue
        );
        assert!(!store.file_path().exists());

        // After quiet debounce elapses, atomic write succeeds.
        assert_eq!(
            store
                .flush_if_quiet(t0 + Duration::from_millis(60), &engine)
                .unwrap(),
            FlushOutcome::Written
        );
        assert!(store.file_path().is_file());

        // Check Unix permissions: folder 0700, file 0600!
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let dir_mode = fs::metadata(&pers_dir).unwrap().permissions().mode() & 0o777;
            let file_mode = fs::metadata(store.file_path())
                .unwrap()
                .permissions()
                .mode()
                & 0o777;
            assert_eq!(dir_mode, 0o700, "folder must be mode 0700");
            assert_eq!(file_mode, 0o600, "learned file must be mode 0600");
        }

        let content = fs::read_to_string(store.file_path()).unwrap();
        assert!(content.starts_with(LEARNED_TSV_HEADER));
        assert!(content.contains("roman_pref\tpani\tपनि\t0\t2\t0\t20818"));

        // Reload into a brand-new engine and verify the learned choice promotes "पनि" to #1!
        let engine2 = build_dev_word_table_engine();
        let mut store2 = LearningStore::new(&pers_dir, true, false);
        assert_eq!(
            store2.load_if_enabled(&engine2).unwrap(),
            LoadOutcome::Loaded
        );

        let resp = engine2
            .suggest(
                &SuggestionRequest {
                    mode: InputMode::RomanizedNepali,
                    composing: String::from("pani"),
                    text_before_cursor: String::from("pani"),
                    text_after_cursor: String::new(),
                    previous_word: None,
                    previous_previous_word: None,
                    max_candidates: 5,
                    privacy: PrivacyMode::Normal,
                    can_use_personal_data: true,
                    field: FieldPolicy::default(),
                    epoch_day: 20_818,
                    generation: 0,
                },
                None,
            )
            .unwrap();
        assert_eq!(resp.candidates[0].text, "पनि");

        // Clear removes the file on disk and resets learned state.
        store2.clear(&engine2).unwrap();
        assert!(!store2.file_path().exists());
    }

    #[test]
    fn two_concurrent_processes_do_not_corrupt_learning_file() {
        // If invoked as a worker subprocess, run the concurrent write loop and exit.
        if let Ok(worker_dir) = std::env::var("AKSHAR_LEARN_WORKER_DIR") {
            let worker_id = std::env::var("AKSHAR_LEARN_WORKER_ID").unwrap_or_default();
            let engine = build_dev_word_table_engine();
            let mut store = LearningStore::new(&worker_dir, true, false);
            for i in 0..40 {
                let roman = format!("w{worker_id}k{i}");
                let target = format!("शब्द{worker_id}_{i}");
                for _ in 0..2 {
                    engine
                        .mutate_overlay(OverlayMutation::RecordRomanizedPreference {
                            roman_input: roman.clone(),
                            target_word: target.clone(),
                            is_verbatim: false,
                            is_auto_committed: false,
                            epoch_day: 20_818,
                            privacy: PrivacyMode::Normal,
                        })
                        .unwrap();
                }
                store.mark_dirty(Instant::now());
                store.flush_now(&engine).expect("worker flush succeeds");
            }
            return;
        }

        let dir = DirGuard(temp_test_dir("learning-multiprocess"));
        let pers_dir = dir.0.join("personalization");
        let exe = std::env::current_exe().expect("current test exe");

        let mut c1 = std::process::Command::new(&exe)
            .arg("--exact")
            .arg("dev_engine_and_learning_tests::two_concurrent_processes_do_not_corrupt_learning_file")
            .env("AKSHAR_LEARN_WORKER_DIR", &pers_dir)
            .env("AKSHAR_LEARN_WORKER_ID", "a")
            .spawn()
            .expect("spawn worker a");
        let mut c2 = std::process::Command::new(&exe)
            .arg("--exact")
            .arg("dev_engine_and_learning_tests::two_concurrent_processes_do_not_corrupt_learning_file")
            .env("AKSHAR_LEARN_WORKER_DIR", &pers_dir)
            .env("AKSHAR_LEARN_WORKER_ID", "b")
            .spawn()
            .expect("spawn worker b");

        assert!(c1.wait().expect("wait worker a").success());
        assert!(c2.wait().expect("wait worker b").success());

        // Validate resulting TSV is intact, has valid header, and contains entries from BOTH processes!
        let final_path = pers_dir.join("learned-v1.tsv");
        let content = fs::read_to_string(&final_path).expect("read final learned file");
        assert!(content.starts_with(LEARNED_TSV_HEADER));
        let lines: Vec<&str> = content.lines().collect();
        assert!(
            lines.iter().any(|l| l.starts_with("roman_pref\twak39\t")),
            "worker a entries must survive merge"
        );
        assert!(
            lines.iter().any(|l| l.starts_with("roman_pref\twbk39\t")),
            "worker b entries must survive merge"
        );
        // Every non-header line must be well-formed 7-column roman_pref row.
        for line in &lines[1..] {
            let cols: Vec<&str> = line.split('\t').collect();
            assert_eq!(cols.len(), 7, "corrupted TSV row: {line}");
            assert_eq!(cols[0], "roman_pref");
        }
        // No leftover temp files.
        let leftover_temps = fs::read_dir(&pers_dir)
            .unwrap()
            .flatten()
            .filter(|e| e.file_name().to_string_lossy().ends_with(".tmp"))
            .count();
        assert_eq!(leftover_temps, 0, "no stale .tmp files left behind");
    }
}
