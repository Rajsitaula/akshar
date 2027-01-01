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

use akshar_tsf::candidate_layout::{
    compute_metrics, hit_test_row, place_popup, resolve_palette, scale_px, PixelRect,
    SystemContrastColors, UiLessCandidateModel, MAX_VISIBLE_ROWS, TF_CLUIE_COUNT,
    TF_CLUIE_SELECTION, TF_CLUIE_STRING,
};
use akshar_tsf::edit::{
    plan_edit_ops, utf16_len, verify_delete_target, verify_owned_range, CompositionTracker, EditOp,
};
use akshar_tsf::field::{
    classify_field, map_single_input_scope, FieldProbe, ES_PASSWORD_STYLE, IS_ALPHANUMERIC_PIN,
    IS_CHAT, IS_DEFAULT, IS_DIGITS, IS_EMAIL_SMTPEMAILADDRESS, IS_NUMBER, IS_NUMERIC_PASSWORD,
    IS_NUMERIC_PIN, IS_PASSWORD, IS_PRIVATE, IS_URL, TF_TMAE_CONSOLE, TF_TMAE_SECUREMODE,
    TF_TMAE_UIELEMENTENABLEDONLY, TS_SD_READONLY,
};
use akshar_tsf::keymap::{
    build_key_event, decode_to_unicode_result, extract_modifiers, is_injected_or_packet_key,
    is_nepali_hkl, map_windows_scancode, physical_to_scancode, shortcut_to_preserved_key,
    WinKeyLParam, TF_MOD_ALT, VK_CAPITAL, VK_LCONTROL, VK_MENU, VK_OEM_3, VK_PACKET, VK_PROCESSKEY,
    VK_RMENU, VK_SHIFT,
};
use akshar_tsf::pipe_state::{
    CachedKeyDecision, ConnectPlan, LinkState, PipeClientState, INITIAL_BACKOFF_MS,
    LAUNCH_COOLDOWN_MS, MAX_BACKOFF_MS,
};
use akshar_win_proto::{
    ProtoAction, ProtoCandidateKind, ProtoCandidateList, ProtoCandidateRow, ProtoFieldKind,
    ProtoKeyPhase, ProtoListTheme, ProtoPhysicalKey, ProtoShortcut, SessionSnapshot,
};

fn sample_list(count: usize, roman: &str, highlighted: u16, entered: bool) -> ProtoCandidateList {
    let rows = (0..count)
        .map(|i| ProtoCandidateRow {
            text: format!("शब्द{i}"),
            secondary_text: None,
            kind: ProtoCandidateKind::Word,
            is_verbatim: false,
            is_removable: true,
        })
        .collect();
    ProtoCandidateList {
        rows,
        highlighted,
        roman: roman.to_owned(),
        entered,
    }
}

#[test]
fn keymap_scancode_altgr_deadkey_repeat_caps_and_injected() {
    // Physical scan code 0x1E = KeyA regardless of AZERTY/QWERTZ virtual key.
    assert_eq!(
        map_windows_scancode(0x1E, false, false),
        Some(ProtoPhysicalKey::KeyA)
    );
    // Extended 0x48 = ArrowUp; non-extended 0x48 = Numpad8.
    assert_eq!(
        map_windows_scancode(0x48, true, false),
        Some(ProtoPhysicalKey::ArrowUp)
    );
    assert_eq!(
        map_windows_scancode(0x48, false, false),
        Some(ProtoPhysicalKey::Numpad8)
    );
    // Extended 0x38 = AltGr on AltGr layout, AltRight otherwise.
    assert_eq!(
        map_windows_scancode(0x38, true, true),
        Some(ProtoPhysicalKey::AltGr)
    );
    assert_eq!(
        map_windows_scancode(0x38, true, false),
        Some(ProtoPhysicalKey::AltRight)
    );

    // Windows synthesizes VK_LCONTROL + VK_RMENU for AltGr -> must NOT set ctrl or alt!
    let mut state = [0u8; 256];
    state[VK_LCONTROL as usize] = 0x80;
    state[VK_RMENU as usize] = 0x80;
    state[VK_MENU as usize] = 0x80;
    let mods = extract_modifiers(&state, true);
    assert!(mods.alt_gr);
    assert!(!mods.ctrl);
    assert!(!mods.alt);

    // Non-AltGr layout with VK_LCONTROL + VK_RMENU stays Ctrl+Alt.
    let mods_non_altgr = extract_modifiers(&state, false);
    assert!(!mods_non_altgr.alt_gr);
    assert!(mods_non_altgr.ctrl);
    assert!(mods_non_altgr.alt);

    // Dead key (ToUnicodeEx returns -1) sets is_dead_key = true and text = None.
    assert_eq!(decode_to_unicode_result(-1, &[b'^' as u16]), (None, true));
    assert_eq!(
        decode_to_unicode_result(1, &[b'a' as u16]),
        (Some(String::from("a")), false)
    );

    // Repeat bit (bit 30) and Caps Lock toggle.
    let mut caps_state = [0u8; 256];
    caps_state[VK_CAPITAL as usize] = 0x01;
    caps_state[VK_SHIFT as usize] = 0x00;
    let lparam = WinKeyLParam {
        repeat_count: 1,
        scan_code: 0x31, // KeyN
        extended: false,
        previous_down: true,
        transition_up: false,
    }
    .encode();
    let ev = build_key_event(
        0x4E,
        lparam,
        ProtoKeyPhase::Press,
        &caps_state,
        false,
        false,
        1,
        &[b'N' as u16],
    );
    assert_eq!(ev.physical, ProtoPhysicalKey::KeyN);
    assert!(ev.repeat);
    assert!(ev.modifiers.caps_lock);
    assert_eq!(ev.text.as_deref(), Some("N"));

    // Built-in Windows Nepali HKL (0x0461) falls back to US-QWERTY Roman letters.
    assert!(is_nepali_hkl(0x0461_0461));
    assert!(!is_nepali_hkl(0x0409_0409));
    let ev_ne_hkl = build_key_event(
        0x41,
        WinKeyLParam {
            repeat_count: 1,
            scan_code: 0x1E, // KeyA
            extended: false,
            previous_down: false,
            transition_up: false,
        }
        .encode(),
        ProtoKeyPhase::Press,
        &[0u8; 256],
        false,
        true,
        1,
        &[0x092C], // ब from built-in Nepali layout
    );
    assert_eq!(ev_ne_hkl.text.as_deref(), Some("a"));

    // Injected / packet keys detected cleanly.
    assert!(is_injected_or_packet_key(VK_PACKET, 0, 0));
    assert!(is_injected_or_packet_key(VK_PROCESSKEY, 0, 0));
    assert!(!is_injected_or_packet_key(0x41, 0x1E, 0));

    // Preserved key default Alt+Backquote maps physical 0x29 -> VK_OEM_3 + TF_MOD_ALT.
    assert_eq!(
        physical_to_scancode(ProtoPhysicalKey::Backquote),
        Some(0x29)
    );
    assert_eq!(
        shortcut_to_preserved_key(ProtoShortcut::DEFAULT_WINDOWS, 0),
        (VK_OEM_3, TF_MOD_ALT)
    );
}

#[test]
fn field_classification_covers_input_scopes_secure_readonly_terminal_and_elevated() {
    assert_eq!(
        map_single_input_scope(IS_PASSWORD),
        (ProtoFieldKind::Password, true)
    );
    assert_eq!(
        map_single_input_scope(IS_NUMERIC_PASSWORD),
        (ProtoFieldKind::Password, true)
    );
    assert_eq!(
        map_single_input_scope(IS_NUMERIC_PIN),
        (ProtoFieldKind::Pin, true)
    );
    assert_eq!(
        map_single_input_scope(IS_ALPHANUMERIC_PIN),
        (ProtoFieldKind::Pin, true)
    );
    assert_eq!(
        map_single_input_scope(IS_DIGITS),
        (ProtoFieldKind::Number, false)
    );
    assert_eq!(
        map_single_input_scope(IS_NUMBER),
        (ProtoFieldKind::Number, false)
    );
    assert_eq!(
        map_single_input_scope(IS_EMAIL_SMTPEMAILADDRESS),
        (ProtoFieldKind::Email, false)
    );
    assert_eq!(
        map_single_input_scope(IS_URL),
        (ProtoFieldKind::Address, false)
    );
    assert_eq!(
        map_single_input_scope(IS_PRIVATE),
        (ProtoFieldKind::Text, true)
    );
    // Unknown scope stays ordinary text.
    assert_eq!(map_single_input_scope(9999), (ProtoFieldKind::Text, false));

    // Most-restrictive scope wins when multiple scopes are set.
    let multi = classify_field(&FieldProbe {
        input_scopes: &[IS_DEFAULT, IS_CHAT, IS_PASSWORD],
        ..FieldProbe::default()
    });
    assert_eq!(multi.field_kind, ProtoFieldKind::Password);
    assert!(multi.force_passthrough);
    assert!(multi.private_session);

    // Secure mode activation flag forces pass-through.
    let sec = classify_field(&FieldProbe {
        activation_flags: TF_TMAE_SECUREMODE,
        ..FieldProbe::default()
    });
    assert!(sec.force_passthrough);
    assert_eq!(sec.field_kind, ProtoFieldKind::Password);

    // Win32 Edit with ES_PASSWORD forces pass-through.
    let edit_pw = classify_field(&FieldProbe {
        window_class: "Edit",
        window_style: ES_PASSWORD_STYLE,
        ..FieldProbe::default()
    });
    assert!(edit_pw.force_passthrough);

    // Read-only context forces pass-through.
    let ro = classify_field(&FieldProbe {
        status_dynamic_flags: TS_SD_READONLY,
        ..FieldProbe::default()
    });
    assert!(ro.force_passthrough);

    // Elevated process forces pass-through.
    let admin = classify_field(&FieldProbe {
        is_elevated_process: true,
        ..FieldProbe::default()
    });
    assert!(admin.force_passthrough);

    // Terminal class and TF_TMAE_CONSOLE classify as Terminal (not forced passthrough, defaults English).
    let term = classify_field(&FieldProbe {
        window_class: "CASCADIA_HOSTING_WINDOW_CLASS",
        process_name: "WindowsTerminal.exe",
        activation_flags: TF_TMAE_CONSOLE | TF_TMAE_UIELEMENTENABLEDONLY,
        ..FieldProbe::default()
    });
    assert_eq!(term.field_kind, ProtoFieldKind::Terminal);
    assert!(!term.force_passthrough);
    assert!(term.ui_less_requested);
}

#[test]
fn edit_planner_verifies_owned_range_and_gates_backspace_restore_on_read_replace() {
    // 1. Context WITH read/replace support: allows verified Backspace restore.
    let mut tracker = CompositionTracker::new(true);
    let ops1 = plan_edit_ops(
        &[ProtoAction::SetPreedit {
            text: String::from("नमस्ते"),
            caret_utf16: 6,
        }],
        &mut tracker,
    );
    assert_eq!(
        ops1,
        vec![EditOp::SetComposition {
            expected_existing: None,
            text: String::from("नमस्ते"),
            caret_utf16: 6,
        }]
    );

    let ops2 = plan_edit_ops(
        &[
            ProtoAction::ClearPreedit,
            ProtoAction::CommitText(String::from("नमस्ते ")),
        ],
        &mut tracker,
    );
    assert_eq!(
        ops2,
        vec![
            EditOp::ClearComposition {
                expected_existing: String::from("नमस्ते"),
            },
            EditOp::CommitText {
                text: String::from("नमस्ते "),
            },
        ]
    );

    let committed_len = utf16_len("नमस्ते ");
    let ops3 = plan_edit_ops(
        &[
            ProtoAction::DeleteBeforeCaret(committed_len),
            ProtoAction::SetPreedit {
                text: String::from("namaste"),
                caret_utf16: 7,
            },
        ],
        &mut tracker,
    );
    assert_eq!(
        ops3[0],
        EditOp::DeleteBeforeCaretVerified {
            utf16_len: committed_len,
            expected_suffix: Some(String::from("नमस्ते ")),
        }
    );

    let live_utf16: Vec<u16> = "नमस्ते ".encode_utf16().collect();
    assert!(verify_delete_target(
        &live_utf16,
        committed_len,
        Some("नमस्ते ")
    ));
    assert!(!verify_delete_target(
        &live_utf16,
        committed_len,
        Some("नेपाल ")
    ));
    assert!(verify_owned_range(&live_utf16, "नमस्ते "));

    // 2. Context WITHOUT read/replace support: DeleteBeforeCaret is skipped cleanly.
    let mut ro_tracker = CompositionTracker::new(false);
    let skipped = plan_edit_ops(&[ProtoAction::DeleteBeforeCaret(5)], &mut ro_tracker);
    assert!(skipped.is_empty());

    // 3. Composition terminated by host program resets local state cleanly.
    tracker.on_composition_terminated();
    assert!(!tracker.has_active_composition);
    assert!(tracker.active_preedit_text.is_empty());
}

#[test]
fn pipe_state_machine_enforces_backoff_cooldown_elevated_and_test_key_sync() {
    // Elevated processes never connect or launch host.
    let elev = PipeClientState::new(true, false);
    assert_eq!(elev.link_state(), LinkState::ElevatedDisabled);
    assert_eq!(elev.plan_connect(0), ConnectPlan::FailOpenImmediate);

    // AppContainer connects to pipe but never spawns desktop executable.
    let ac = PipeClientState::new(false, true);
    assert_eq!(
        ac.plan_connect(0),
        ConnectPlan::TryConnect {
            may_launch_host: false
        }
    );

    // Normal desktop client tries connect + on-demand launch with cooldown & exponential backoff.
    let mut state = PipeClientState::new(false, false);
    assert_eq!(
        state.plan_connect(100),
        ConnectPlan::TryConnect {
            may_launch_host: true
        }
    );
    state.note_launch_attempt(100);
    state.on_transport_failure(100);
    assert_eq!(state.plan_connect(150), ConnectPlan::FailOpenImmediate);
    // After INITIAL_BACKOFF_MS (100 ms), tries reconnect without re-launching within cooldown.
    assert_eq!(
        state.plan_connect(100 + INITIAL_BACKOFF_MS),
        ConnectPlan::TryConnect {
            may_launch_host: false
        }
    );

    // Repeated failures cap backoff at MAX_BACKOFF_MS.
    let mut t = 100 + INITIAL_BACKOFF_MS;
    for _ in 0..10 {
        state.on_transport_failure(t);
        t += MAX_BACKOFF_MS + 1;
    }
    assert_eq!(
        state.plan_connect(t + LAUNCH_COOLDOWN_MS),
        ConnectPlan::TryConnect {
            may_launch_host: true
        }
    );

    // Reconnection restores Connected state cleanly.
    state.on_connected(SessionSnapshot::default());
    assert!(state.is_connected());
    assert_eq!(state.plan_connect(t), ConnectPlan::UseExisting);

    // TestKey decision caching ensures OnTestKeyDown / OnKeyDown exact agreement.
    let dec = CachedKeyDecision {
        context_id: 7,
        wparam: 0x41,
        lparam: 0x001E_0001,
        phase: ProtoKeyPhase::Press,
        eaten: true,
        committed_in_test: false,
    };
    state.record_test_decision(dec);
    assert_eq!(
        state.take_matching_test_decision(7, 0x41, 0x001E_0001, ProtoKeyPhase::Press),
        Some(dec)
    );
    // Consumed once so stale decisions never linger.
    assert_eq!(
        state.take_matching_test_decision(7, 0x41, 0x001E_0001, ProtoKeyPhase::Press),
        None
    );
}

#[test]
fn candidate_layout_handles_dpi_edges_multimonitor_fallback_themes_and_uiless() {
    let list = sample_list(8, "namaste", 1, true);
    let m96 = compute_metrics(&list, 96);
    let m192 = compute_metrics(&list, 192);
    // Capped at 5 visible rows even when list has 8 candidates.
    assert_eq!(m96.visible_rows, MAX_VISIBLE_ROWS);
    assert!(m96.has_roman_header);
    assert_eq!(scale_px(100, 192), 200);
    assert!(m192.width > m96.width);
    assert!(m192.height > m96.height);

    // Primary monitor 1920x1040 work area: caret near bottom-right flips above caret and clamps left.
    let work = PixelRect::new(0, 0, 1920, 1040);
    let near_bottom_right = PixelRect::new(1850, 990, 1860, 1015);
    let placed = place_popup(
        (m96.width, m96.height),
        Some(near_bottom_right),
        None,
        work,
        96,
    );
    assert!(placed.right <= work.right);
    assert!(placed.bottom <= near_bottom_right.top);
    assert!(placed.top >= work.top);

    // Secondary left monitor with negative X coordinates (-1920..0).
    let left_mon = PixelRect::new(-1920, 0, 0, 1040);
    let caret_left = PixelRect::new(-100, 200, -90, 224);
    let placed_left = place_popup(
        (m96.width, m96.height),
        Some(caret_left),
        None,
        left_mon,
        96,
    );
    assert!(placed_left.left >= left_mon.left);
    assert!(placed_left.right <= left_mon.right);

    // Program gives no text extent -> placed at window lower edge.
    let win_rect = PixelRect::new(100, 100, 900, 700);
    let placed_fb = place_popup((m96.width, m96.height), None, Some(win_rect), work, 96);
    assert!(placed_fb.bottom <= win_rect.bottom);
    assert!(placed_fb.left >= win_rect.left);

    // Hit testing every visible row + header miss.
    assert_eq!(hit_test_row(&m96, 10, 2), None);
    let row0_y = m96.padding + m96.header_height + 2;
    assert_eq!(hit_test_row(&m96, 10, row0_y), Some(0));
    assert_eq!(hit_test_row(&m96, 10, row0_y + m96.row_height * 4), Some(4));
    assert_eq!(hit_test_row(&m96, 10, row0_y + m96.row_height * 5), None);

    // Light, dark, and high contrast palette resolution.
    let light = resolve_palette(ProtoListTheme::System, true, None);
    let dark = resolve_palette(ProtoListTheme::System, false, None);
    assert_ne!(light.background, dark.background);
    assert!(!light.is_high_contrast);

    let hc_sys = SystemContrastColors {
        window_bg: 0x0000_0000,
        window_text: 0x00FF_FFFF,
        highlight_bg: 0x00FF_FF00,
        highlight_text: 0x0000_0000,
        border: 0x0000_FF00,
    };
    let hc = resolve_palette(ProtoListTheme::Light, true, Some(hc_sys));
    assert!(hc.is_high_contrast);
    assert_eq!(hc.background, hc_sys.window_bg);
    assert_eq!(hc.highlight_bg, hc_sys.highlight_bg);

    // UI-less candidate list state updates and behavior.
    let mut uiless = UiLessCandidateModel::default();
    let flags = uiless.update(&list);
    assert_ne!(flags & TF_CLUIE_COUNT, 0);
    assert_ne!(flags & TF_CLUIE_STRING, 0);
    assert_ne!(flags & TF_CLUIE_SELECTION, 0);
    assert_eq!(uiless.rows.len(), 5);
    assert_eq!(uiless.selection, 1);
    assert!(uiless.set_selection(3));
    assert!(!uiless.set_selection(99));
    uiless.hide();
    assert!(!uiless.visible);
}
