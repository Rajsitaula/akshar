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

//! Level 1 tests: pure key mapping, field/hint classification, IBus GVariant wire
//! signatures, address-file parsing, and component XML hygiene.

use std::fs;

use akshar_core::CandidateKind;
use akshar_ibus::address::parse_address_file;
use akshar_ibus::keymap::{
    fallback_physical_from_keyval, is_dead_keyval, is_ignored_key_event, keyval_to_text,
    map_evdev_keycode, map_ibus_modifiers, translate_key_event, RepeatTracker, KEY_BACKSPACE,
    KEY_EURO_SIGN, KEY_ISO_LEVEL3_SHIFT, KEY_KP_0, KEY_RETURN,
};
use akshar_ibus::protocol::{
    build_engine_prop_list, ibus_component_variant, ibus_engine_desc_variant,
    ibus_lookup_table_variant, ibus_text_plain, ibus_text_underlined, parse_ibus_text,
    sanitize_display_text, IBUS_CONTROL_MASK, IBUS_IGNORED_MASK, IBUS_INPUT_HINT_PRIVATE,
    IBUS_INPUT_PURPOSE_ALPHA, IBUS_INPUT_PURPOSE_DIGITS, IBUS_INPUT_PURPOSE_EMAIL,
    IBUS_INPUT_PURPOSE_FREE_FORM, IBUS_INPUT_PURPOSE_NAME, IBUS_INPUT_PURPOSE_NUMBER,
    IBUS_INPUT_PURPOSE_PASSWORD, IBUS_INPUT_PURPOSE_PHONE, IBUS_INPUT_PURPOSE_PIN,
    IBUS_INPUT_PURPOSE_TERMINAL, IBUS_INPUT_PURPOSE_URL, IBUS_LOCK_MASK, IBUS_MOD1_MASK,
    IBUS_MOD2_MASK, IBUS_MOD4_MASK, IBUS_MOD5_MASK, IBUS_RELEASE_MASK, IBUS_SHIFT_MASK,
    IBUS_SUPER_MASK,
};
use akshar_ibus::{map_content_type, FieldClassification};
use akshar_session::{CandidateList, CandidateRow, FieldKind, KeyPhase, PhysicalKey, TypingMode};
use zbus::zvariant::OwnedValue;

#[test]
fn maps_all_47_evdev_main_block_keycodes_and_preserves_non_us_keyval_text() {
    let pairs: &[(u32, PhysicalKey)] = &[
        (41, PhysicalKey::Backquote),
        (2, PhysicalKey::Digit1),
        (3, PhysicalKey::Digit2),
        (4, PhysicalKey::Digit3),
        (5, PhysicalKey::Digit4),
        (6, PhysicalKey::Digit5),
        (7, PhysicalKey::Digit6),
        (8, PhysicalKey::Digit7),
        (9, PhysicalKey::Digit8),
        (10, PhysicalKey::Digit9),
        (11, PhysicalKey::Digit0),
        (12, PhysicalKey::Minus),
        (13, PhysicalKey::Equal),
        (16, PhysicalKey::KeyQ),
        (17, PhysicalKey::KeyW),
        (18, PhysicalKey::KeyE),
        (19, PhysicalKey::KeyR),
        (20, PhysicalKey::KeyT),
        (21, PhysicalKey::KeyY),
        (22, PhysicalKey::KeyU),
        (23, PhysicalKey::KeyI),
        (24, PhysicalKey::KeyO),
        (25, PhysicalKey::KeyP),
        (26, PhysicalKey::BracketLeft),
        (27, PhysicalKey::BracketRight),
        (43, PhysicalKey::Backslash),
        (30, PhysicalKey::KeyA),
        (31, PhysicalKey::KeyS),
        (32, PhysicalKey::KeyD),
        (33, PhysicalKey::KeyF),
        (34, PhysicalKey::KeyG),
        (35, PhysicalKey::KeyH),
        (36, PhysicalKey::KeyJ),
        (37, PhysicalKey::KeyK),
        (38, PhysicalKey::KeyL),
        (39, PhysicalKey::Semicolon),
        (40, PhysicalKey::Quote),
        (44, PhysicalKey::KeyZ),
        (45, PhysicalKey::KeyX),
        (46, PhysicalKey::KeyC),
        (47, PhysicalKey::KeyV),
        (48, PhysicalKey::KeyB),
        (49, PhysicalKey::KeyN),
        (50, PhysicalKey::KeyM),
        (51, PhysicalKey::Comma),
        (52, PhysicalKey::Period),
        (53, PhysicalKey::Slash),
    ];
    assert_eq!(pairs.len(), 47);
    for &(evdev, expected) in pairs {
        assert_eq!(map_evdev_keycode(evdev, 0), Some(expected));
    }

    // French AZERTY: physical Q position (evdev 16) produces keyval 'a' (0x61).
    let mut tracker = RepeatTracker::default();
    let ev = translate_key_event(u32::from(b'a'), 16, 0, &mut tracker);
    assert_eq!(ev.physical, PhysicalKey::KeyQ);
    assert_eq!(ev.text.as_deref(), Some("a"));
    assert_eq!(ev.phase, KeyPhase::Press);
    assert!(!ev.repeat);
}

#[test]
fn maps_modifiers_altgr_caps_lock_dead_keys_release_and_repeat() {
    let mods = map_ibus_modifiers(
        IBUS_SHIFT_MASK
            | IBUS_LOCK_MASK
            | IBUS_CONTROL_MASK
            | IBUS_MOD1_MASK
            | IBUS_MOD2_MASK
            | IBUS_MOD5_MASK,
    );
    assert!(mods.shift);
    assert!(mods.caps_lock);
    assert!(mods.ctrl);
    assert!(mods.alt);
    assert!(mods.num_lock);
    assert!(mods.alt_gr);
    // AltGr is never treated as a shortcut by akshar-session even if ctrl/alt are set.
    assert!(!mods.has_shortcut());

    let super_mods = map_ibus_modifiers(IBUS_SUPER_MASK | IBUS_MOD4_MASK);
    assert!(super_mods.meta);
    assert!(super_mods.has_shortcut());

    assert!(is_ignored_key_event(IBUS_IGNORED_MASK));
    assert!(!is_ignored_key_event(IBUS_SHIFT_MASK));

    // Dead keys produce is_dead_key = true and text = None.
    assert!(is_dead_keyval(0xfe50)); // dead_grave
    assert!(is_dead_keyval(0xfe52)); // dead_circumflex
    assert!(is_dead_keyval(0xfe8c)); // dead_greek
    assert!(is_dead_keyval(0xfe93)); // dead_longsolidusoverlay
    assert!(!is_dead_keyval(u32::from(b'a')));

    let mut tracker = RepeatTracker::default();
    let dead = translate_key_event(0xfe51, 40, 0, &mut tracker);
    assert!(dead.is_dead_key);
    assert_eq!(dead.text, None);

    // Repeat detection: second press before release is marked repeat = true.
    tracker.clear();
    let p1 = translate_key_event(KEY_BACKSPACE, 14, 0, &mut tracker);
    assert_eq!(p1.phase, KeyPhase::Press);
    assert!(!p1.repeat);

    let p2 = translate_key_event(KEY_BACKSPACE, 14, 0, &mut tracker);
    assert_eq!(p2.phase, KeyPhase::Press);
    assert!(p2.repeat);

    let rel = translate_key_event(KEY_BACKSPACE, 14, IBUS_RELEASE_MASK, &mut tracker);
    assert_eq!(rel.phase, KeyPhase::Release);
    assert!(!rel.repeat);
    assert_eq!(rel.text, None);

    let p3 = translate_key_event(KEY_BACKSPACE, 14, 0, &mut tracker);
    assert!(!p3.repeat);

    // Keycode 100 maps to AltGr when XKB reports ISO_Level3_Shift.
    assert_eq!(
        map_evdev_keycode(100, KEY_ISO_LEVEL3_SHIFT),
        Some(PhysicalKey::AltGr)
    );
    assert_eq!(map_evdev_keycode(100, 0xffea), Some(PhysicalKey::AltRight));
}

#[test]
fn maps_unicode_numpad_and_synthetic_keycode_zero_fallback() {
    assert_eq!(keyval_to_text(u32::from(b'm')).as_deref(), Some("m"));
    assert_eq!(keyval_to_text(0x00e9).as_deref(), Some("é"));
    assert_eq!(keyval_to_text(0x0100_0915).as_deref(), Some("क"));
    assert_eq!(keyval_to_text(KEY_EURO_SIGN).as_deref(), Some("€"));
    assert_eq!(keyval_to_text(KEY_KP_0 + 5).as_deref(), Some("5"));
    assert_eq!(keyval_to_text(KEY_RETURN), None);

    assert_eq!(
        fallback_physical_from_keyval(u32::from(b'm')),
        PhysicalKey::KeyM
    );
    assert_eq!(
        fallback_physical_from_keyval(KEY_BACKSPACE),
        PhysicalKey::Backspace
    );
    assert_eq!(
        fallback_physical_from_keyval(KEY_RETURN),
        PhysicalKey::Enter
    );
}

#[test]
fn maps_ibus_input_purpose_and_private_hint_to_field_kinds() {
    let cases = [
        (IBUS_INPUT_PURPOSE_FREE_FORM, 0, "", FieldKind::Text, false),
        (IBUS_INPUT_PURPOSE_ALPHA, 0, "", FieldKind::Text, false),
        (IBUS_INPUT_PURPOSE_NAME, 0, "", FieldKind::Text, false),
        (IBUS_INPUT_PURPOSE_DIGITS, 0, "", FieldKind::Number, false),
        (IBUS_INPUT_PURPOSE_NUMBER, 0, "", FieldKind::Number, false),
        (IBUS_INPUT_PURPOSE_PHONE, 0, "", FieldKind::Number, false),
        (IBUS_INPUT_PURPOSE_URL, 0, "", FieldKind::Address, false),
        (IBUS_INPUT_PURPOSE_EMAIL, 0, "", FieldKind::Email, false),
        (
            IBUS_INPUT_PURPOSE_PASSWORD,
            0,
            "",
            FieldKind::Password,
            false,
        ),
        (IBUS_INPUT_PURPOSE_PIN, 0, "", FieldKind::Pin, false),
        (
            IBUS_INPUT_PURPOSE_TERMINAL,
            0,
            "",
            FieldKind::Terminal,
            false,
        ),
        (
            IBUS_INPUT_PURPOSE_FREE_FORM,
            IBUS_INPUT_HINT_PRIVATE,
            "firefox",
            FieldKind::Text,
            true,
        ),
        (
            IBUS_INPUT_PURPOSE_FREE_FORM,
            0,
            "gnome-terminal",
            FieldKind::Terminal,
            false,
        ),
        (99, 0, "", FieldKind::Unknown, false),
    ];

    for (purpose, hints, client, expected_kind, expected_private) in cases {
        let got = map_content_type(purpose, hints, client);
        assert_eq!(
            got,
            FieldClassification {
                field_kind: expected_kind,
                private_session: expected_private,
            },
            "purpose={purpose} hints={hints} client={client}"
        );
    }
}

#[test]
fn ibus_serializable_wire_signatures_match_libibus_1_5() {
    let text_plain = ibus_text_plain("नमस्ते");
    assert_eq!(text_plain.value_signature().to_string(), "(sa{sv}sv)");
    let owned_text = OwnedValue::try_from(text_plain).unwrap();
    assert_eq!(parse_ibus_text(&owned_text).as_deref(), Some("नमस्ते"));

    let text_underlined = ibus_text_underlined("नेपाल");
    assert_eq!(text_underlined.value_signature().to_string(), "(sa{sv}sv)");

    let list = CandidateList {
        rows: vec![
            CandidateRow {
                text: String::from("नमस्ते"),
                secondary_text: None,
                kind: CandidateKind::Word,
                is_verbatim: false,
                is_removable: true,
            },
            CandidateRow {
                text: String::from("नमस्कार"),
                secondary_text: None,
                kind: CandidateKind::Word,
                is_verbatim: false,
                is_removable: true,
            },
        ],
        highlighted: 0,
        roman: String::from("namaste"),
        entered: true,
    };
    let table = ibus_lookup_table_variant(&list, 5);
    assert_eq!(table.value_signature().to_string(), "(sa{sv}uubbiavav)");

    let prop_list = build_engine_prop_list(TypingMode::RomanizedMixed, true);
    assert_eq!(prop_list.value_signature().to_string(), "(sa{sv}av)");

    let desc = ibus_engine_desc_variant("0.1.0");
    assert_eq!(
        desc.value_signature().to_string(),
        "(sa{sv}ssssssssussssssss)"
    );

    let comp = ibus_component_variant("/usr/libexec/ibus-engine-akshar --ibus", "0.1.0");
    assert_eq!(comp.value_signature().to_string(), "(sa{sv}ssssssssavav)");

    // Sanitizer strips control chars while keeping Devanagari ZWJ/ZWNJ joiners.
    assert_eq!(sanitize_display_text("ने\u{200D}पा\n\x07ल"), "ने\u{200D}पाल");
}

#[test]
fn component_xml_and_address_file_parser() {
    let xml = fs::read_to_string(concat!(env!("CARGO_MANIFEST_DIR"), "/data/akshar.xml"))
        .expect("read data/akshar.xml");
    assert!(xml.contains("<name>org.freedesktop.IBus.Akshar</name>"));
    assert!(xml.contains("<name>akshar-ne</name>"));
    assert!(xml.contains("<language>ne</language>"));
    assert!(xml.contains("<icon_prop_key>Akshar.Mode</icon_prop_key>"));
    assert!(
        !xml.contains("dev-word-table"),
        "production component XML must never reference dev engine"
    );

    let tmp_base = std::env::var_os("AKSHAR_SCRATCH")
        .map(std::path::PathBuf::from)
        .unwrap_or_else(std::env::temp_dir);
    let addr_file = tmp_base.join(format!("ibus-addr-test-{}.txt", std::process::id()));
    fs::write(
        &addr_file,
        "# This file is created by ibus-daemon\nIBUS_ADDRESS=unix:path=/tmp/ibus-test.sock\nIBUS_DAEMON_PID=123\n",
    )
    .unwrap();
    let parsed = parse_address_file(&addr_file).unwrap();
    let _ = fs::remove_file(&addr_file);
    assert_eq!(parsed, "unix:path=/tmp/ibus-test.sock");
}
