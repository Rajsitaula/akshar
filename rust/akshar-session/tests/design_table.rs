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

//! Specification tests for every row of `DESKTOP-DESIGN.md`, async engine waits,
//! fallback on `Unsupported`, modifiers/AltGr/dead keys/repeat/focus changes,
//! protected fields, private sessions, and `Debug` redaction.

mod common;

use akshar_core::{CandidateKind, CoreError, PrivacyMode, SuggestionResponse};
use akshar_session::{
    Action, CandidateList, CandidateRow, DirectLayout, EngineAnswer, FieldKind, FocusContext,
    HostCapabilities, InlineDisplay, KeyEvent, LearningAction, Modifiers, PhysicalKey, Session,
    SessionClock, SessionEvent, SessionSettings, Shortcut, TypingMode,
};
use common::{key_char, word_cand, FakeEngine, FakeHost};

fn type_word(host: &mut FakeHost, session: &mut Session, engine: &FakeEngine, word: &str) {
    for ch in word.chars() {
        host.tap_sync(session, engine, key_char(ch));
    }
}

// -----------------------------------------------------------------------------
// 1. Key table rows from DESKTOP-DESIGN.md (composing + idle)
// -----------------------------------------------------------------------------

#[test]
fn letters_and_space_nepali_inline_default_and_roman_inline_setting() {
    let engine = FakeEngine::new();

    // Default: Nepali inline display, Roman shown in candidate list.
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();
    type_word(&mut host, &mut session, &engine, "namaste");
    assert_eq!(host.preedit_text(), Some("नमस्ते"));
    let list = host.candidates.as_ref().expect("list shown");
    assert_eq!(list.roman, "namaste");
    assert_eq!(list.rows[0].text, "नमस्ते");
    assert_eq!(list.highlighted, 0);
    assert!(!list.entered);

    // Space writes highlighted word + space and swallows Space.
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "नमस्ते ");
    assert!(host.preedit.is_none());
    assert!(host.candidates.is_none());

    // Idle Space passes through as ordinary space.
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "नमस्ते  ");

    // Roman inline display setting: Roman letters stay underlined, Space still writes Nepali.
    let mut roman_session = Session::new(SessionSettings {
        inline_display: InlineDisplay::Roman,
        ..SessionSettings::default()
    });
    let mut roman_host = FakeHost::new();
    type_word(&mut roman_host, &mut roman_session, &engine, "namaste");
    assert_eq!(roman_host.preedit_text(), Some("namaste"));
    assert_eq!(roman_host.candidates.as_ref().unwrap().rows[0].text, "नमस्ते");
    roman_host.tap_sync(
        &mut roman_session,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    assert_eq!(roman_host.document_text(), "नमस्ते ");
}

#[test]
fn enter_and_tab_commit_word_then_pass_key_through() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    type_word(&mut host, &mut session, &engine, "nepal");
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Enter, None, Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "नेपाल\n");
    assert!(host.preedit.is_none());

    // Idle Enter passes through directly.
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::NumpadEnter, None, Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "नेपाल\n\n");

    type_word(&mut host, &mut session, &engine, "ghar");
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Tab, None, Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "नेपाल\n\nघर\t");

    // Idle Tab passes through.
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Tab, None, Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "नेपाल\n\nघर\t\t");
}

#[test]
fn down_up_enter_list_and_enable_1_to_5_direct_pick() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    // Idle Down/Up pass through.
    let idle_down = KeyEvent::press(PhysicalKey::ArrowDown, None, Modifiers::NONE);
    assert_eq!(
        session.handle(SessionEvent::Key(idle_down)),
        vec![Action::PassThroughKey]
    );
    let idle_up = KeyEvent::press(PhysicalKey::ArrowUp, None, Modifiers::NONE);
    assert_eq!(
        session.handle(SessionEvent::Key(idle_up)),
        vec![Action::PassThroughKey]
    );

    // Before entering list, digit ends word and types digit.
    type_word(&mut host, &mut session, &engine, "pani");
    host.tap_sync(&mut session, &engine, key_char('2'));
    assert_eq!(host.document_text(), "पनि2");

    // After pressing Down, list is entered and 1..=5 pick directly!
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    type_word(&mut host, &mut session, &engine, "pani");
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::ArrowDown, None, Modifiers::NONE),
    );
    let list = host.candidates.as_ref().unwrap();
    assert!(list.entered);
    assert_eq!(list.highlighted, 1);
    assert_eq!(host.preedit_text(), Some("पानी"));

    // Press Up to wrap back to 0, then press '2' to pick row 1 ("पानी") directly.
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::ArrowUp, None, Modifiers::NONE),
    );
    assert_eq!(host.candidates.as_ref().unwrap().highlighted, 0);
    assert!(host.candidates.as_ref().unwrap().entered);

    host.tap_sync(&mut session, &engine, key_char('2'));
    assert_eq!(host.document_text(), "पनि2 पानी");
    assert!(host.preedit.is_none());
    assert!(host.candidates.is_none());

    // Digit '6' even when list is entered ends the word and types '6' (no lost digit).
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    type_word(&mut host, &mut session, &engine, "pani");
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::ArrowDown, None, Modifiers::NONE),
    );
    host.tap_sync(&mut session, &engine, key_char('6'));
    assert_eq!(host.document_text(), "पनि2 पानी पानी6");
}

#[test]
fn nepali_digits_setting_converts_digits_idle_and_after_word() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings {
        nepali_digits: true,
        ..SessionSettings::default()
    });
    let mut host = FakeHost::new();

    // Idle digit -> Nepali digit, swallowed.
    host.tap_sync(&mut session, &engine, key_char('5'));
    assert_eq!(host.document_text(), "५");

    // Digit after word (not entered list) -> word + Nepali digit.
    type_word(&mut host, &mut session, &engine, "ghar");
    host.tap_sync(&mut session, &engine, key_char('9'));
    assert_eq!(host.document_text(), "५घर९");
}

#[test]
fn esc_keeps_roman_letters_as_typed_and_passes_through_when_idle() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    type_word(&mut host, &mut session, &engine, "namaste");
    assert_eq!(host.preedit_text(), Some("नमस्ते"));
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Escape, None, Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "namaste");
    assert!(host.preedit.is_none());
    assert!(host.candidates.is_none());

    // Idle Esc passes through.
    let esc = KeyEvent::press(PhysicalKey::Escape, None, Modifiers::NONE);
    assert_eq!(
        session.handle(SessionEvent::Key(esc)),
        vec![Action::PassThroughKey]
    );
}

#[test]
fn backspace_edits_roman_and_restores_once_straight_after_written_word() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    session.handle(SessionEvent::SetClock(SessionClock {
        epoch_day: 20_819,
        now_ms: 1000,
    }));
    let mut host = FakeHost::new();

    // Type "namaste", backspace once -> "namast", retype 'e' -> "namaste", Space -> "नमस्ते ".
    type_word(&mut host, &mut session, &engine, "namaste");
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Backspace, None, Modifiers::NONE),
    );
    assert_eq!(host.preedit_text(), Some("नमस्त्"));
    host.tap_sync(&mut session, &engine, key_char('e'));
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "नमस्ते ");
    assert!(host.learning_log.iter().any(|l| matches!(
        l,
        LearningAction::LearnChoice {
            word,
            roman_input: Some(r),
            ..
        } if word == "नमस्ते" && r == "namaste"
    )));

    // Backspace straight after written word restores Roman letters "namaste" + unlearns!
    let bksp = KeyEvent::press(PhysicalKey::Backspace, None, Modifiers::NONE)
        .with_surrounding(Some(host.text_before_caret()), None);
    host.tap_sync(&mut session, &engine, bksp);
    assert_eq!(host.document_text(), "");
    assert_eq!(host.preedit_text(), Some("namaste"));
    assert!(host.candidates.is_some());
    assert!(host.learning_log.iter().any(|l| matches!(
        l,
        LearningAction::UnlearnChoice {
            raw_typed,
            rejected_text,
            epoch_day: 20_819,
        } if raw_typed == "namaste" && rejected_text == "नमस्ते"
    )));

    // Re-committing the unchanged restored word with Space must NOT arm restore a second time ("once").
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "नमस्ते ");
    let second_bksp = KeyEvent::press(PhysicalKey::Backspace, None, Modifiers::NONE)
        .with_surrounding(Some(host.text_before_caret()), None);
    host.tap_sync(&mut session, &engine, second_bksp);
    // Ordinary Backspace deleted just the trailing space.
    assert_eq!(host.document_text(), "नमस्ते");
    assert!(host.preedit.is_none());
}

#[test]
fn backspace_does_not_restore_if_caret_moved_or_text_mismatch_or_host_incapable() {
    let engine = FakeEngine::new();

    // Case 1: Caret moved after commit -> no restore.
    {
        let mut session = Session::new(SessionSettings::default());
        let mut host = FakeHost::new();
        type_word(&mut host, &mut session, &engine, "ghar");
        host.tap_sync(
            &mut session,
            &engine,
            KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
        );
        let actions = session.handle(SessionEvent::CaretMoved);
        host.apply(&actions, None);
        host.tap_sync(
            &mut session,
            &engine,
            KeyEvent::press(PhysicalKey::Backspace, None, Modifiers::NONE),
        );
        assert_eq!(host.document_text(), "घर");
        assert!(host.preedit.is_none());
    }

    // Case 2: Surrounding text does not end with our committed word -> no restore.
    {
        let mut session = Session::new(SessionSettings::default());
        let mut host = FakeHost::new();
        type_word(&mut host, &mut session, &engine, "ghar");
        host.tap_sync(
            &mut session,
            &engine,
            KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
        );
        let bksp = KeyEvent::press(PhysicalKey::Backspace, None, Modifiers::NONE)
            .with_surrounding(Some("external edit!"), None);
        let actions = session.handle(SessionEvent::Key(bksp));
        assert_eq!(actions, vec![Action::PassThroughKey]);
    }

    // Case 3: Host does not track caret moves -> no restore.
    {
        let mut session = Session::new(SessionSettings::default());
        let focus = FocusContext::of(FieldKind::Text).with_capabilities(HostCapabilities {
            can_delete_before_caret: true,
            tracks_caret_moves: false,
        });
        session.handle(SessionEvent::FocusIn(focus));
        let mut host = FakeHost::new();
        type_word(&mut host, &mut session, &engine, "ghar");
        host.tap_sync(
            &mut session,
            &engine,
            KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
        );
        host.tap_sync(
            &mut session,
            &engine,
            KeyEvent::press(PhysicalKey::Backspace, None, Modifiers::NONE),
        );
        assert_eq!(host.document_text(), "घर");
        assert!(host.preedit.is_none());
    }
}

#[test]
fn shortcuts_left_right_home_end_caret_move_and_focus_out_write_what_is_shown() {
    let engine = FakeEngine::new();

    // Test both InlineDisplay::Nepali (writes "नमस्ते") and InlineDisplay::Roman (writes "namaste").
    for (inline, expected) in [
        (InlineDisplay::Nepali, "नमस्ते"),
        (InlineDisplay::Roman, "namaste"),
    ] {
        for trigger in [
            KeyEvent::press(PhysicalKey::KeyC, Some("c"), Modifiers::CTRL),
            KeyEvent::press(PhysicalKey::ArrowLeft, None, Modifiers::NONE),
            KeyEvent::press(PhysicalKey::ArrowRight, None, Modifiers::NONE),
            KeyEvent::press(PhysicalKey::Home, None, Modifiers::NONE),
            KeyEvent::press(PhysicalKey::End, None, Modifiers::NONE),
        ] {
            let mut session = Session::new(SessionSettings {
                inline_display: inline,
                ..SessionSettings::default()
            });
            let mut host = FakeHost::new();
            type_word(&mut host, &mut session, &engine, "namaste");
            host.tap_sync(&mut session, &engine, trigger);
            assert_eq!(host.document_text(), expected);
            assert!(host.preedit.is_none());
            assert!(host.candidates.is_none());
        }

        // CaretMoved (mouse click) and FocusOut also write what is shown.
        for ev in [SessionEvent::CaretMoved, SessionEvent::FocusOut] {
            let mut session = Session::new(SessionSettings {
                inline_display: inline,
                ..SessionSettings::default()
            });
            let mut host = FakeHost::new();
            type_word(&mut host, &mut session, &engine, "namaste");
            let actions = session.handle(ev.clone());
            host.apply(&actions, None);
            assert_eq!(host.document_text(), expected);
            assert!(host.preedit.is_none());
            assert!(host.candidates.is_none());
            if matches!(ev, SessionEvent::FocusOut) {
                assert!(session.buffers_are_empty());
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 2. Async engine: generation numbers, late answers, bounded wait, Unsupported
// -----------------------------------------------------------------------------

#[test]
fn async_engine_ignores_late_generations_and_bounded_wait_handles_answer_and_timeout() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    // Type 'n', 'a', 'm' rapidly BEFORE any engine answer arrives.
    for ch in "nam".chars() {
        let ev = key_char(ch);
        let actions = session.handle(SessionEvent::Key(ev.clone()));
        host.apply(&actions, Some(&ev));
    }
    assert_eq!(host.preedit_text(), Some("nam"));
    assert_eq!(host.pending_requests.len(), 3);
    let req1 = host.pending_requests.remove(0);
    let req2 = host.pending_requests.remove(0);
    let req3 = host.pending_requests.remove(0);
    assert!(req1.generation < req2.generation && req2.generation < req3.generation);

    // Late answer for gen 1 arrives -> MUST be ignored!
    let late1 = session.handle(SessionEvent::EngineAnswer(engine.answer(&req1)));
    assert!(late1.is_empty());
    assert_eq!(host.preedit_text(), Some("nam"));

    // Space arrives while gen 3 is still pending -> session asks for bounded wait!
    let space = KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE);
    let wait_actions = session.handle(SessionEvent::Key(space.clone()));
    assert_eq!(
        wait_actions,
        vec![Action::WaitForEngine {
            generation: req3.generation,
            timeout_ms: 25
        }]
    );
    host.apply(&wait_actions, Some(&space));

    // Late answer for gen 2 arrives during the wait -> still ignored!
    let late2 = session.handle(SessionEvent::EngineAnswer(engine.answer(&req2)));
    assert!(late2.is_empty());

    // Now answer for gen 3 arrives in time -> resolves Space with the engine's candidate!
    let ans3 = EngineAnswer {
        generation: req3.generation,
        result: Ok(SuggestionResponse {
            candidates: vec![word_cand("नाम", true, false)],
            auto_commit_index: Some(0),
            smart_phrase_replace_utf16: 0,
            generation: req3.generation,
        }),
    };
    let done_actions = session.handle(SessionEvent::EngineAnswer(ans3));
    host.apply(&done_actions, Some(&space));
    assert_eq!(host.document_text(), "नाम ");
    assert!(host.preedit.is_none());

    // Now test timeout fallback: type "ghar" without answering, press Space, then time out!
    for ch in "ghar".chars() {
        let ev = key_char(ch);
        let actions = session.handle(SessionEvent::Key(ev.clone()));
        host.apply(&actions, Some(&ev));
    }
    let last_gen = host.pending_requests.last().unwrap().generation;
    host.pending_requests.clear();
    let wait2 = session.handle(SessionEvent::Key(space.clone()));
    assert_eq!(
        wait2,
        vec![Action::WaitForEngine {
            generation: last_gen,
            timeout_ms: 25
        }]
    );
    host.apply(&wait2, Some(&space));

    let timeout_actions = session.handle(SessionEvent::EngineWaitTimedOut {
        generation: last_gen,
    });
    host.apply(&timeout_actions, Some(&space));
    // Defined fallback result: the Roman letters + space!
    assert_eq!(host.document_text(), "नाम ghar ");
    assert!(host.preedit.is_none());
}

#[test]
fn unsupported_akshar_engine_still_types_roman_letters_cleanly() {
    let stub_engine = FakeEngine::unsupported_stub();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    type_word(&mut host, &mut session, &stub_engine, "namaste");
    assert_eq!(host.preedit_text(), Some("namaste"));
    assert!(host.candidates.is_none());

    host.tap_sync(
        &mut session,
        &stub_engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    type_word(&mut host, &mut session, &stub_engine, "nepal");
    host.tap_sync(
        &mut session,
        &stub_engine,
        KeyEvent::press(PhysicalKey::Enter, None, Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "namaste nepal\n");
    assert!(host.learning_log.is_empty());
}

// -----------------------------------------------------------------------------
// 3. Smart Phrase, Dates, Mixed vs All Nepali, Next-word, Mode Switch, Terminals
// -----------------------------------------------------------------------------

#[test]
fn smart_phrase_offered_first_never_written_by_itself_and_dates_not_learned() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    // "thegana" has SmartPhrase at index 0 and Word "ठेगाना" at index 1.
    type_word(&mut host, &mut session, &engine, "thegana");
    let list = host.candidates.as_ref().expect("list visible");
    assert_eq!(list.rows[0].kind, CandidateKind::SmartPhrase);
    assert_eq!(list.rows[0].text, "ललितपुर, नेपाल");
    assert_eq!(list.rows[1].text, "ठेगाना");
    // Highlight starts on the Word (index 1) so Space never expands the Smart Phrase by itself!
    assert_eq!(list.highlighted, 1);
    assert_eq!(host.preedit_text(), Some("ठेगाना"));

    // Pressing Space writes "ठेगाना ", NOT the Smart Phrase.
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "ठेगाना ");

    // Explicitly clicking Smart Phrase at row 0 expands it and does NOT learn it.
    let learn_before = host.learning_log.len();
    type_word(&mut host, &mut session, &engine, "thegana");
    let click = session.handle(SessionEvent::CandidateClicked { index: 0 });
    host.apply(&click, None);
    assert_eq!(host.document_text(), "ठेगाना ललितपुर, नेपाल");
    assert_eq!(host.learning_log.len(), learn_before);

    // Date suggestion for "aaja" is in the list, not auto-written on Space, and not learned on click.
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    type_word(&mut host, &mut session, &engine, "aaja");
    let date_list = host.candidates.as_ref().unwrap();
    assert_eq!(date_list.rows[0].text, "आज");
    assert_eq!(date_list.rows[1].kind, CandidateKind::Date);
    let learn_before_date = host.learning_log.len();
    let pick_date = session.handle(SessionEvent::CandidateClicked { index: 1 });
    host.apply(&pick_date, None);
    assert_eq!(host.document_text(), "ठेगाना ललितपुर, नेपाल २०८३ पुस १७");
    assert_eq!(host.learning_log.len(), learn_before_date);
}

#[test]
fn mixed_mode_keeps_english_words_english_while_nepali_only_transliterates() {
    let engine = FakeEngine::new();

    let mut mixed = Session::new(SessionSettings {
        mode: TypingMode::RomanizedMixed,
        ..SessionSettings::default()
    });
    let mut mixed_host = FakeHost::new();
    type_word(&mut mixed_host, &mut mixed, &engine, "office");
    mixed_host.tap_sync(
        &mut mixed,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    assert_eq!(mixed_host.document_text(), "office ");

    let mut nepali_only = Session::new(SessionSettings {
        mode: TypingMode::RomanizedNepaliOnly,
        ..SessionSettings::default()
    });
    let mut nepali_host = FakeHost::new();
    type_word(&mut nepali_host, &mut nepali_only, &engine, "office");
    nepali_host.tap_sync(
        &mut nepali_only,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    assert_eq!(nepali_host.document_text(), "अफिस ");
}

#[test]
fn mode_switch_shortcut_repeat_guard_and_system_shortcut_rejection() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    // Reserved OS shortcuts must be rejected.
    assert!(Shortcut::validated(PhysicalKey::Tab, false, true, false, false).is_none()); // Alt+Tab
    assert!(Shortcut::validated(PhysicalKey::Space, false, false, false, true).is_none()); // Win/Cmd+Space
    assert!(Shortcut::validated(PhysicalKey::Space, true, false, false, false).is_none()); // Ctrl+Space
    assert!(Shortcut::validated(PhysicalKey::Function(4), false, true, false, false).is_none()); // Alt+F4
    assert!(Shortcut::validated(PhysicalKey::KeyC, true, false, false, false).is_none()); // Ctrl+C
                                                                                          // All three OS default shortcuts must be valid.
    assert!(Shortcut::DEFAULT_WINDOWS_MODE_SWITCH.is_allowed_for_mode_switch());
    assert!(Shortcut::DEFAULT_MACOS_MODE_SWITCH.is_allowed_for_mode_switch());
    assert!(Shortcut::DEFAULT_LINUX_MODE_SWITCH.is_allowed_for_mode_switch());
    assert!(Shortcut::validated(PhysicalKey::Space, true, false, true, false).is_some()); // Ctrl+Shift+Space

    // Type a word, then toggle Nepali -> English with the OS default shortcut: commits shown word first!
    type_word(&mut host, &mut session, &engine, "ghar");
    let def = Shortcut::DEFAULT_MODE_SWITCH;
    let def_mods = Modifiers {
        ctrl: def.ctrl,
        alt: def.alt,
        shift: def.shift,
        meta: def.meta,
        ..Modifiers::NONE
    };
    let toggle = KeyEvent::press(def.key, None, def_mods);
    host.press_sync(&mut session, &engine, toggle.clone());
    assert_eq!(session.active_mode(), TypingMode::English);
    assert_eq!(session.settings().mode, TypingMode::English);
    assert_eq!(host.document_text(), "घर");

    // Held repeat of toggle must NOT flip back to Nepali!
    host.press_sync(&mut session, &engine, toggle.clone().with_repeat(true));
    assert_eq!(session.active_mode(), TypingMode::English);
    host.apply(
        &session.handle(SessionEvent::Key(KeyEvent::release(def.key, def_mods))),
        None,
    );

    // English mode passes every key through untouched.
    host.tap_sync(&mut session, &engine, key_char('a'));
    host.tap_sync(&mut session, &engine, key_char('b'));
    assert_eq!(host.document_text(), "घरab");
    assert!(host.pending_requests.is_empty());

    // Toggle back to Nepali.
    host.tap_sync(&mut session, &engine, toggle);
    assert_eq!(session.active_mode(), TypingMode::RomanizedMixed);
    assert_eq!(session.settings().mode, TypingMode::RomanizedMixed);

    // UpdateSettings compares against active_mode even if settings.mode and active_mode diverged.
    let mut en_settings = session.settings().clone();
    en_settings.mode = TypingMode::English;
    let acts = session.handle(SessionEvent::UpdateSettings(en_settings));
    assert!(acts.contains(&Action::ModeChanged(TypingMode::English)));
    assert_eq!(session.active_mode(), TypingMode::English);
    let mut ne_settings = session.settings().clone();
    ne_settings.mode = TypingMode::RomanizedMixed;
    let acts2 = session.handle(SessionEvent::UpdateSettings(ne_settings));
    assert!(acts2.contains(&Action::ModeChanged(TypingMode::RomanizedMixed)));
    assert_eq!(session.active_mode(), TypingMode::RomanizedMixed);
}

#[test]
fn update_context_preserves_composing_and_protects_password_transition() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    // Start typing a word, then receive post-focus capability update (e.g. SetCapabilities).
    type_word(&mut host, &mut session, &engine, "gha");
    assert!(session.is_composing());
    let cap_actions = session.handle(SessionEvent::UpdateContext(
        FocusContext::of(FieldKind::Text).with_capabilities(HostCapabilities {
            can_delete_before_caret: false,
            tracks_caret_moves: false,
        }),
    ));
    assert!(
        cap_actions.is_empty(),
        "capability update must keep composing intact"
    );
    assert!(session.is_composing());
    assert_eq!(host.document_text(), "");

    // Finishing the word still commits properly!
    host.tap_sync(&mut session, &engine, key_char('r'));
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "घर ");

    // Start composing again, then receive SetContentType -> Password: must clear without committing.
    type_word(&mut host, &mut session, &engine, "sec");
    let pw_actions = session.handle(SessionEvent::UpdateContext(FocusContext::of(
        FieldKind::Password,
    )));
    host.apply(&pw_actions, None);
    assert_eq!(
        host.document_text(),
        "घर ",
        "password transition must not commit composing text"
    );
    assert!(session.is_silent());
    assert!(session.buffers_are_empty());

    // Transitioning back out of password restores active typing mode.
    let txt_actions = session.handle(SessionEvent::UpdateContext(FocusContext::of(
        FieldKind::Text,
    )));
    host.apply(&txt_actions, None);
    assert!(!session.is_silent());
    assert_eq!(session.active_mode(), TypingMode::RomanizedMixed);
}

#[test]
fn terminals_and_games_default_to_english_unless_overridden() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    session.handle(SessionEvent::FocusIn(FocusContext::of(FieldKind::Terminal)));
    assert_eq!(session.active_mode(), TypingMode::English);
    type_word(&mut host, &mut session, &engine, "ls");
    assert_eq!(host.document_text(), "ls");
    assert!(host.pending_requests.is_empty());

    // Per-program override lets a user opt into Nepali inside a terminal.
    session.handle(SessionEvent::FocusIn(
        FocusContext::of(FieldKind::Terminal).with_mode_override(TypingMode::RomanizedMixed),
    ));
    assert_eq!(session.active_mode(), TypingMode::RomanizedMixed);

    // Returning to normal text field restores user's configured mode.
    session.handle(SessionEvent::FocusIn(FocusContext::of(FieldKind::Game)));
    assert_eq!(session.active_mode(), TypingMode::English);
    session.handle(SessionEvent::FocusIn(FocusContext::of(FieldKind::Text)));
    assert_eq!(session.active_mode(), TypingMode::RomanizedMixed);
}

// -----------------------------------------------------------------------------
// 4. AltGr, Dead Keys, Caps Lock, Held Keys across Focus, Protected & Private
// -----------------------------------------------------------------------------

#[test]
fn altgr_is_not_ctrl_alt_dead_keys_pass_through_and_held_keys_across_focus_are_balanced() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    // Windows synthesizes ctrl + alt + alt_gr for AltGr: must NOT count as shortcut!
    let win_altgr = Modifiers {
        ctrl: true,
        alt: true,
        alt_gr: true,
        ..Modifiers::NONE
    };
    assert!(!win_altgr.has_shortcut());
    assert!(Modifiers {
        ctrl: true,
        alt: true,
        alt_gr: false,
        ..Modifiers::NONE
    }
    .has_shortcut());

    // Type "ghar", then press AltGr+Q ('@') -> commits "घर", passes '@' through (NOT Ctrl+Alt+Q!).
    type_word(&mut host, &mut session, &engine, "ghar");
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::KeyQ, Some("@"), win_altgr),
    );
    assert_eq!(host.document_text(), "घर@");

    // Dead key while composing commits what is shown and passes dead key through.
    type_word(&mut host, &mut session, &engine, "ma");
    let dead = KeyEvent::dead_key(PhysicalKey::Backquote, Modifiers::NONE);
    let dead_actions = session.handle(SessionEvent::Key(dead.clone()));
    assert!(dead_actions.contains(&Action::PassThroughKey));
    host.apply(&dead_actions, Some(&dead));
    assert_eq!(host.document_text(), "घर@म");

    // Caps Lock in Romanized uses layout's uppercase character cleanly.
    let caps_a = KeyEvent::press(
        PhysicalKey::KeyA,
        Some("A"),
        Modifiers {
            caps_lock: true,
            ..Modifiers::NONE
        },
    );
    host.tap_sync(&mut session, &engine, caps_a);
    assert_eq!(host.preedit_text(), Some("ने_A"));
    let focus_out = session.handle(SessionEvent::FocusOut);
    host.apply(&focus_out, None);
    assert!(session.buffers_are_empty());

    // Key held across focus change:
    // Press 'n' (swallowed in Text field), FocusOut clears swallowed_keys,
    // FocusIn(Password), Release 'n' passes through untouched.
    session.handle(SessionEvent::FocusIn(FocusContext::of(FieldKind::Text)));
    let press_n = key_char('n');
    let press_actions = session.handle(SessionEvent::Key(press_n.clone()));
    assert!(press_actions.contains(&Action::SwallowKey));
    host.apply(&press_actions, Some(&press_n));

    let out_actions = session.handle(SessionEvent::FocusOut);
    host.apply(&out_actions, None);
    assert!(session.buffers_are_empty());

    session.handle(SessionEvent::FocusIn(FocusContext::of(FieldKind::Password)));
    let rel_n = KeyEvent::release(PhysicalKey::KeyN, Modifiers::NONE);
    assert_eq!(
        session.handle(SessionEvent::Key(rel_n)),
        vec![Action::PassThroughKey]
    );
}

#[test]
fn protected_fields_are_silent_and_private_sessions_type_without_learning() {
    let engine = FakeEngine::new();

    for ctx in [
        FocusContext::of(FieldKind::Password),
        FocusContext::of(FieldKind::Pin),
        FocusContext::of(FieldKind::Number),
        FocusContext::of(FieldKind::Email),
        FocusContext::of(FieldKind::Address),
    ] {
        let mut session = Session::new(SessionSettings::default());
        session.handle(SessionEvent::FocusIn(ctx));
        let mut host = FakeHost::new();

        for ch in "namaste 123".chars() {
            let ev = if ch == ' ' {
                KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE)
            } else {
                key_char(ch)
            };
            let actions = session.handle(SessionEvent::Key(ev.clone()));
            assert_eq!(actions, vec![Action::PassThroughKey], "failed for {ctx:?}");
            host.apply(&actions, Some(&ev));
        }
        assert_eq!(host.document_text(), "namaste 123");
        assert!(host.pending_requests.is_empty());
        assert!(host.candidates.is_none());
        assert!(host.learning_log.is_empty());
        assert!(session.buffers_are_empty());
    }

    // The "do not learn" switch and a private session: typing works, no personal data, no learning.
    for (learning_enabled, private_session) in [(false, false), (true, true)] {
        let mut no_learn = Session::new(SessionSettings {
            learning_enabled,
            ..SessionSettings::default()
        });
        no_learn.handle(SessionEvent::FocusIn(
            FocusContext::of(FieldKind::Text).with_private_session(private_session),
        ));
        let mut host = FakeHost::new();
        for ch in "namaste".chars() {
            let k = key_char(ch);
            let actions = no_learn.handle(SessionEvent::Key(k.clone()));
            let req = actions
                .iter()
                .find_map(|a| match a {
                    Action::RequestEngine(r) => Some(r),
                    _ => None,
                })
                .expect("still sends engine request");
            assert_eq!(req.request.privacy, PrivacyMode::PrivateSession);
            assert!(!req.request.can_use_personal_data);
            host.apply(&actions, Some(&k));
            host.drain_engine_sync(&mut no_learn, &engine, Some(&k));
        }
        host.tap_sync(
            &mut no_learn,
            &engine,
            KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
        );
        assert_eq!(host.document_text(), "नमस्ते ");
        assert!(host.learning_log.is_empty());
    }
}

#[test]
fn focus_in_without_prior_focus_out_never_leaks_old_preedit_into_new_field() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    type_word(&mut host, &mut session, &engine, "namaste");
    assert_eq!(host.preedit_text(), Some("नमस्ते"));

    // Abrupt FocusIn directly into a Password field without FocusOut!
    let actions = session.handle(SessionEvent::FocusIn(FocusContext::of(FieldKind::Password)));
    assert!(!actions.iter().any(|a| matches!(a, Action::CommitText(_))));
    assert!(actions.contains(&Action::ClearPreedit));
    assert!(actions.contains(&Action::HideCandidates));
    host.apply(&actions, None);
    assert_eq!(host.document_text(), "");
    assert!(session.buffers_are_empty());
}

#[test]
fn debug_output_of_all_types_never_exposes_typed_text() {
    let secret_ascii = "SECRET_TOKEN_9941";
    let secret_deva = "गोप्यशब्द";
    let engine = FakeEngine::new();

    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();
    type_word(&mut host, &mut session, &engine, "namaste");

    let key_ev = KeyEvent::press(PhysicalKey::KeyA, Some(secret_ascii), Modifiers::NONE)
        .with_surrounding(Some(secret_deva), Some(secret_ascii));
    let cand_row = CandidateRow {
        text: secret_deva.to_owned(),
        secondary_text: Some(secret_ascii.to_owned()),
        kind: CandidateKind::Word,
        is_verbatim: false,
        is_removable: true,
    };
    let cand_list = CandidateList {
        rows: vec![cand_row.clone()],
        highlighted: 0,
        roman: secret_ascii.to_owned(),
        entered: true,
    };
    let learn = LearningAction::LearnChoice {
        word: secret_deva.to_owned(),
        previous_word: Some(secret_ascii.to_owned()),
        roman_input: Some(secret_ascii.to_owned()),
        is_verbatim: false,
        is_auto_committed: true,
        epoch_day: 20_819,
    };
    let unlearn = LearningAction::UnlearnChoice {
        raw_typed: secret_ascii.to_owned(),
        rejected_text: secret_deva.to_owned(),
        epoch_day: 20_819,
    };
    let block = LearningAction::BlockWord {
        word: secret_deva.to_owned(),
    };
    let act_preedit = Action::SetPreedit {
        text: secret_deva.to_owned(),
        caret_utf16: 9,
    };
    let act_commit = Action::CommitText(secret_ascii.to_owned());
    let act_show = Action::ShowCandidates(cand_list.clone());
    let act_learn = Action::Learn(learn.clone());

    let req_actions = session.handle(SessionEvent::Key(key_char('x')));
    let req_dbg = format!("{req_actions:?}");
    let ans = EngineAnswer {
        generation: 1,
        result: Ok(SuggestionResponse {
            candidates: vec![word_cand(secret_deva, true, false)],
            auto_commit_index: Some(0),
            smart_phrase_replace_utf16: 0,
            generation: 1,
        }),
    };
    let ev_ans = SessionEvent::EngineAnswer(ans.clone());
    let ev_key = SessionEvent::Key(key_ev.clone());

    let all_debug_strings = [
        format!("{session:?}"),
        format!("{key_ev:?}"),
        format!("{cand_row:?}"),
        format!("{cand_list:?}"),
        format!("{learn:?}"),
        format!("{unlearn:?}"),
        format!("{block:?}"),
        format!("{act_preedit:?}"),
        format!("{act_commit:?}"),
        format!("{act_show:?}"),
        format!("{act_learn:?}"),
        format!("{ans:?}"),
        format!("{ev_ans:?}"),
        format!("{ev_key:?}"),
        req_dbg,
        format!(
            "{:?}",
            Action::ModeChanged(TypingMode::Direct(DirectLayout::PreetiHalfShift))
        ),
    ];

    for dbg in &all_debug_strings {
        assert!(
            !dbg.contains(secret_ascii),
            "ASCII secret leaked in Debug: {dbg}"
        );
        assert!(
            !dbg.contains(secret_deva),
            "Devanagari secret leaked in Debug: {dbg}"
        );
        assert!(
            !dbg.contains("namaste"),
            "composing text leaked in Debug: {dbg}"
        );
        assert!(
            !dbg.contains("नमस्ते"),
            "candidate text leaked in Debug: {dbg}"
        );
    }

    // Also verify Error Debug in EngineAnswer stays privacy-safe.
    let err_ans = EngineAnswer {
        generation: 2,
        result: Err(CoreError::unsupported("translit", "transliterate")),
    };
    let err_dbg = format!("{err_ans:?}");
    assert!(!err_dbg.contains(secret_ascii));
}

#[test]
fn next_word_suggestions_off_by_default_and_work_when_enabled() {
    let engine = FakeEngine::new();

    // Off by default: no RequestEngine after committing with Space.
    let mut default_session = Session::new(SessionSettings::default());
    let mut default_host = FakeHost::new();
    type_word(&mut default_host, &mut default_session, &engine, "namaste");
    let space = KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE);
    let actions = default_session.handle(SessionEvent::Key(space.clone()));
    assert!(!actions
        .iter()
        .any(|a| matches!(a, Action::RequestEngine(_))));
    default_host.apply(&actions, Some(&space));
    assert!(default_host.candidates.is_none());

    // Opt-in enabled: Space after "namaste" requests next words ["हजुर", "छ", "सर"].
    let mut next_session = Session::new(SessionSettings {
        next_word_suggestions: true,
        ..SessionSettings::default()
    });
    let mut host = FakeHost::new();
    type_word(&mut host, &mut next_session, &engine, "namaste");
    host.tap_sync(&mut next_session, &engine, space.clone());
    assert_eq!(host.document_text(), "नमस्ते ");
    assert_eq!(host.candidates.as_ref().unwrap().rows[0].text, "हजुर");

    // Backspace straight after Space STILL dismisses next-word list and restores "namaste"!
    let bksp = KeyEvent::press(PhysicalKey::Backspace, None, Modifiers::NONE)
        .with_surrounding(Some(host.text_before_caret()), None);
    host.tap_sync(&mut next_session, &engine, bksp);
    assert_eq!(host.document_text(), "");
    assert_eq!(host.preedit_text(), Some("namaste"));

    // Commit again, enter next-word list with Down, and press Space to commit "छ ".
    host.tap_sync(&mut next_session, &engine, space.clone());
    host.tap_sync(
        &mut next_session,
        &engine,
        KeyEvent::press(PhysicalKey::ArrowDown, None, Modifiers::NONE),
    );
    host.tap_sync(&mut next_session, &engine, space);
    assert_eq!(host.document_text(), "नमस्ते छ ");
}

#[test]
fn non_us_qwertz_uses_character_for_romanized_and_position_for_direct() {
    let engine = FakeEngine::new();

    // On a German QWERTZ keyboard, physical KeyY emits 'z'.
    let qwertz_z = KeyEvent::press(PhysicalKey::KeyY, Some("z"), Modifiers::NONE);

    // Romanized uses OS character ('z').
    let mut roman = Session::new(SessionSettings {
        mode: TypingMode::RomanizedMixed,
        inline_display: InlineDisplay::Roman,
        ..SessionSettings::default()
    });
    let mut roman_host = FakeHost::new();
    roman_host.tap_sync(&mut roman, &engine, qwertz_z.clone());
    assert_eq!(roman_host.preedit_text(), Some("z"));

    // Direct Traditional Bakaman uses physical position KeyY ('y' -> 'थ').
    let mut direct = Session::new(SessionSettings {
        mode: TypingMode::Direct(DirectLayout::TraditionalBakaman),
        ..SessionSettings::default()
    });
    let mut direct_host = FakeHost::new();
    direct_host.tap_sync(&mut direct, &engine, qwertz_z);
    assert_eq!(direct_host.document_text(), "थ");
}

#[test]
fn candidate_removal_emits_block_word_and_learning_converts_to_overlay_mutations() {
    let engine = FakeEngine::new();
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();

    type_word(&mut host, &mut session, &engine, "namaste");
    assert_eq!(host.candidates.as_ref().unwrap().rows.len(), 3);

    let remove_actions = session.handle(SessionEvent::CandidateRemoved { index: 1 });
    host.apply(&remove_actions, None);
    assert_eq!(host.candidates.as_ref().unwrap().rows.len(), 2);
    assert!(host
        .learning_log
        .iter()
        .any(|l| matches!(l, LearningAction::BlockWord { word } if word == "नमस्कार")));

    // Verify into_overlay_mutations produces exact akshar-core OverlayMutation variants.
    let learn = LearningAction::LearnChoice {
        word: "नमस्ते".to_owned(),
        previous_word: Some("मेरो".to_owned()),
        roman_input: Some("namaste".to_owned()),
        is_verbatim: false,
        is_auto_committed: true,
        epoch_day: 20_819,
    };
    assert_eq!(learn.into_overlay_mutations().len(), 2);
    let unlearn = LearningAction::UnlearnChoice {
        raw_typed: "namaste".to_owned(),
        rejected_text: "नमस्ते".to_owned(),
        epoch_day: 20_819,
    };
    assert_eq!(unlearn.into_overlay_mutations().len(), 1);
}

#[test]
fn abandoned_navigate_wait_before_focus_out_commits_cleanly_and_overflow_loses_no_chars() {
    // Regression test for abandoned WaitTrigger::Navigate + FocusOut.
    let mut session = Session::new(SessionSettings::default());
    let mut host = FakeHost::new();
    let a = key_char('a');
    let act1 = session.handle(SessionEvent::Key(a.clone()));
    host.apply(&act1, Some(&a));
    let down = KeyEvent::press(PhysicalKey::ArrowDown, None, Modifiers::NONE);
    let act2 = session.handle(SessionEvent::Key(down.clone()));
    host.apply(&act2, Some(&down));
    let out = session.handle(SessionEvent::FocusOut);
    host.apply(&out, None);
    assert_eq!(host.document_text(), "a");
    assert!(host.preedit.is_none());
    assert!(session.buffers_are_empty());

    // Overflow past MAX_COMPOSING_CHARS loses zero characters.
    let engine = FakeEngine::unsupported_stub();
    let mut long_session = Session::new(SessionSettings::default());
    let mut long_host = FakeHost::new();
    let total = akshar_session::MAX_COMPOSING_CHARS + 5;
    for i in 0..total {
        long_host.press_sync(&mut long_session, &engine, key_char('a').with_repeat(i > 0));
    }
    let fin = long_session.handle(SessionEvent::FocusOut);
    long_host.apply(&fin, None);
    assert_eq!(long_host.document_text().len(), total);
}
