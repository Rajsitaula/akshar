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

//! Parity tests comparing `akshar-session`'s direct layout tables and `UnicodeProcessor`
//! composition against Kotlin's `core/nepali-linguistics` golden vectors and test suites.

mod common;

use std::collections::BTreeMap;
use std::fs;
use std::path::PathBuf;
use std::sync::Arc;

use akshar_core::traits::UnicodeProcessor;
use akshar_core::AksharEngine;
use akshar_session::{
    map_bakaman_ascii_key, map_direct_ascii_key, map_hardware_ascii_key, map_physical_direct_key,
    map_preeti_half_shift_ascii_key, BakamanVariant, DirectLayout, EngineUnicodeAdapter, KeyEvent,
    Modifiers, PhysicalKey, Session, SessionEvent, SessionSettings, TypingMode, BAKAMAN_KEY_COUNT,
    PREETI_HOOK_CHAR,
};
use common::{FakeEngine, FakeHost, TestUnicodeProcessor};

fn testvector_path(name: &str) -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../core/nepali-linguistics/testvectors/v1")
        .join(name)
}

// -----------------------------------------------------------------------------
// Minimal zero-dependency JSON parser for golden JSONL vectors
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq)]
enum JsonVal {
    Null,
    Bool(bool),
    Int(i64),
    Str(String),
    Obj(BTreeMap<String, JsonVal>),
}

struct JsonParser<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl<'a> JsonParser<'a> {
    fn new(input: &'a str) -> Self {
        Self {
            bytes: input.as_bytes(),
            pos: 0,
        }
    }

    fn skip_ws(&mut self) {
        while self.pos < self.bytes.len() && self.bytes[self.pos].is_ascii_whitespace() {
            self.pos += 1;
        }
    }

    fn parse_val(&mut self) -> JsonVal {
        self.skip_ws();
        match self.bytes[self.pos] {
            b'{' => self.parse_obj(),
            b'"' => JsonVal::Str(self.parse_str()),
            b't' => {
                self.pos += 4;
                JsonVal::Bool(true)
            }
            b'f' => {
                self.pos += 5;
                JsonVal::Bool(false)
            }
            b'n' => {
                self.pos += 4;
                JsonVal::Null
            }
            b'-' | b'0'..=b'9' => self.parse_int(),
            other => panic!("unexpected JSON byte {other} at {}", self.pos),
        }
    }

    fn parse_obj(&mut self) -> JsonVal {
        assert_eq!(self.bytes[self.pos], b'{');
        self.pos += 1;
        let mut map = BTreeMap::new();
        self.skip_ws();
        if self.bytes[self.pos] == b'}' {
            self.pos += 1;
            return JsonVal::Obj(map);
        }
        loop {
            self.skip_ws();
            let k = self.parse_str();
            self.skip_ws();
            assert_eq!(self.bytes[self.pos], b':');
            self.pos += 1;
            let v = self.parse_val();
            map.insert(k, v);
            self.skip_ws();
            match self.bytes[self.pos] {
                b',' => self.pos += 1,
                b'}' => {
                    self.pos += 1;
                    break;
                }
                other => panic!("expected ',' or '}}', got {other}"),
            }
        }
        JsonVal::Obj(map)
    }

    fn parse_int(&mut self) -> JsonVal {
        let start = self.pos;
        if self.bytes[self.pos] == b'-' {
            self.pos += 1;
        }
        while self.pos < self.bytes.len() && self.bytes[self.pos].is_ascii_digit() {
            self.pos += 1;
        }
        let s = std::str::from_utf8(&self.bytes[start..self.pos]).unwrap();
        JsonVal::Int(s.parse().unwrap())
    }

    fn parse_str(&mut self) -> String {
        assert_eq!(self.bytes[self.pos], b'"');
        self.pos += 1;
        let mut out = String::new();
        while self.pos < self.bytes.len() {
            let b = self.bytes[self.pos];
            if b == b'"' {
                self.pos += 1;
                return out;
            }
            if b == b'\\' {
                self.pos += 1;
                let esc = self.bytes[self.pos];
                self.pos += 1;
                match esc {
                    b'"' => out.push('"'),
                    b'\\' => out.push('\\'),
                    b'/' => out.push('/'),
                    b'n' => out.push('\n'),
                    b'r' => out.push('\r'),
                    b't' => out.push('\t'),
                    b'u' => {
                        let hex = std::str::from_utf8(&self.bytes[self.pos..self.pos + 4]).unwrap();
                        let code = u16::from_str_radix(hex, 16).unwrap();
                        self.pos += 4;
                        if (0xD800..=0xDBFF).contains(&code) {
                            assert_eq!(self.bytes[self.pos], b'\\');
                            assert_eq!(self.bytes[self.pos + 1], b'u');
                            self.pos += 2;
                            let low_hex =
                                std::str::from_utf8(&self.bytes[self.pos..self.pos + 4]).unwrap();
                            let low = u16::from_str_radix(low_hex, 16).unwrap();
                            self.pos += 4;
                            let cp = 0x10000
                                + (((u32::from(code) - 0xD800) << 10) | (u32::from(low) - 0xDC00));
                            out.push(char::from_u32(cp).unwrap());
                        } else {
                            out.push(char::from_u32(u32::from(code)).unwrap());
                        }
                    }
                    other => panic!("unsupported JSON escape {other}"),
                }
            } else {
                // Copy full UTF-8 scalar directly.
                let rest = std::str::from_utf8(&self.bytes[self.pos..]).unwrap();
                let ch = rest.chars().next().unwrap();
                out.push(ch);
                self.pos += ch.len_utf8();
            }
        }
        panic!("unterminated JSON string");
    }
}

// -----------------------------------------------------------------------------
// 1. Exact parity against Kotlin's hardware_keys.jsonl (6 layouts x 94 keys = 564)
// -----------------------------------------------------------------------------

#[test]
fn hardware_key_tables_match_kotlin_golden_vectors_exactly() {
    let raw = fs::read_to_string(testvector_path("hardware_keys.jsonl"))
        .expect("read Kotlin hardware_keys.jsonl");
    let mut checked_layouts = 0usize;
    let mut checked_keys = 0usize;

    for line in raw.lines().filter(|l| !l.trim().is_empty()) {
        let JsonVal::Obj(obj) = JsonParser::new(line).parse_val() else {
            panic!("expected JSON object");
        };
        let JsonVal::Str(layout_id) = &obj["layout"] else {
            panic!("missing layout");
        };
        let JsonVal::Obj(expect) = &obj["expect"] else {
            panic!("missing expect");
        };
        let layout = akshar_session::HardwareLayout::from_characters_id(layout_id);
        checked_layouts += 1;

        for (k, expected_val) in expect {
            let mut chars = k.chars();
            let ch = chars.next().unwrap();
            assert!(chars.next().is_none());

            let expected = match expected_val {
                JsonVal::Null => None,
                JsonVal::Str(s) => Some(s.as_str()),
                other => panic!("unexpected expect value {other:?}"),
            };

            let actual = map_hardware_ascii_key(layout, ch);
            assert_eq!(
                actual, expected,
                "Kotlin parity mismatch for layout '{layout_id}' key '{ch:?}'"
            );

            // Also verify PhysicalKey round-trip for every direct layout key.
            if let Some(direct) = layout.as_direct() {
                let (phys, shift) = PhysicalKey::from_us_qwerty(ch)
                    .unwrap_or_else(|| panic!("missing PhysicalKey for ASCII '{ch}'"));
                assert_eq!(phys.to_us_qwerty(shift), Some(ch));
                assert_eq!(
                    map_physical_direct_key(direct, phys, shift),
                    expected,
                    "PhysicalKey mapping mismatch for layout '{layout_id}' key '{ch}'"
                );
            }
            checked_keys += 1;
        }
    }

    assert_eq!(checked_layouts, 6);
    assert_eq!(checked_keys, 6 * 94);
}

#[test]
fn bakaman_and_preeti_cover_all_47_keys_and_11_overrides() {
    let normal_count = ('!'..='~')
        .filter(|&c| {
            PhysicalKey::from_us_qwerty(c).is_some_and(|(_, shift)| !shift)
                && map_bakaman_ascii_key(c, BakamanVariant::MppTraditional).is_some()
        })
        .count();
    let shift_count = ('!'..='~')
        .filter(|&c| {
            PhysicalKey::from_us_qwerty(c).is_some_and(|(_, shift)| shift)
                && map_bakaman_ascii_key(c, BakamanVariant::MppTraditional).is_some()
        })
        .count();
    assert_eq!(normal_count, BAKAMAN_KEY_COUNT);
    assert_eq!(shift_count, BAKAMAN_KEY_COUNT);

    let preeti_normal = ('!'..='~')
        .filter(|&c| {
            PhysicalKey::from_us_qwerty(c).is_some_and(|(_, shift)| !shift)
                && map_preeti_half_shift_ascii_key(c).is_some()
        })
        .count();
    let preeti_shift = ('!'..='~')
        .filter(|&c| {
            PhysicalKey::from_us_qwerty(c).is_some_and(|(_, shift)| shift)
                && map_preeti_half_shift_ascii_key(c).is_some()
        })
        .count();
    assert_eq!(preeti_normal, BAKAMAN_KEY_COUNT);
    assert_eq!(preeti_shift, BAKAMAN_KEY_COUNT);

    // All 11 Bakaman PreetiHalfConsonant overrides match BakamanKeyMapper.kt.
    let overrides = [
        ('W', "ध्"),
        ('R', "च्"),
        ('T', "त्"),
        ('Y', "थ्"),
        ('S', "क्"),
        ('D', "म्"),
        ('G', "न्"),
        (':', "स्"),
        ('Z', "श्"),
        ('X', "ह्"),
        ('N', "ल्"),
    ];
    for (k, expected) in overrides {
        assert_eq!(
            map_bakaman_ascii_key(k, BakamanVariant::PreetiHalfConsonant),
            Some(expected)
        );
        assert_ne!(
            map_bakaman_ascii_key(k, BakamanVariant::MppTraditional),
            Some(expected)
        );
    }

    // Zero dotted circles U+25CC anywhere in any direct layout table.
    for layout in [
        DirectLayout::TraditionalBakaman,
        DirectLayout::PreetiHalfShift,
        DirectLayout::UnicodePhonetic,
        DirectLayout::NepaliAlphabet,
    ] {
        for c in ' '..='~' {
            if let Some(mapped) = map_direct_ascii_key(layout, c) {
                assert!(
                    !mapped.contains('\u{25CC}'),
                    "dotted circle U+25CC leaked in {layout:?} on '{c}'"
                );
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 2. Validate TestUnicodeProcessor against all 2,858 vectors in compose.jsonl
// -----------------------------------------------------------------------------

#[test]
fn reference_unicode_processor_matches_all_kotlin_compose_vectors() {
    let raw =
        fs::read_to_string(testvector_path("compose.jsonl")).expect("read Kotlin compose.jsonl");
    let processor = TestUnicodeProcessor;
    let mut count = 0usize;

    for line in raw.lines().filter(|l| !l.trim().is_empty()) {
        let JsonVal::Obj(obj) = JsonParser::new(line).parse_val() else {
            panic!("expected JSON object");
        };
        let JsonVal::Str(id) = &obj["id"] else {
            panic!("missing id");
        };
        let JsonVal::Str(before) = &obj["before"] else {
            panic!("missing before");
        };
        let JsonVal::Str(insert) = &obj["insert"] else {
            panic!("missing insert");
        };
        let JsonVal::Bool(preeti) = obj["preeti"] else {
            panic!("missing preeti");
        };
        let JsonVal::Obj(expect) = &obj["expect"] else {
            panic!("missing expect");
        };
        let JsonVal::Int(exp_del) = expect["deleteBefore"] else {
            panic!("missing deleteBefore");
        };
        let JsonVal::Str(exp_ins) = &expect["insert"] else {
            panic!("missing expect.insert");
        };

        let act = processor
            .compose(before, insert, preeti, false)
            .expect("compose ok");
        assert_eq!(
            i64::from(act.delete_utf16_before_cursor),
            exp_del,
            "deleteBefore mismatch on vector {id} (before={before:?}, insert={insert:?}, preeti={preeti})"
        );
        assert_eq!(
            act.insert_text, *exp_ins,
            "insert mismatch on vector {id} (before={before:?}, insert={insert:?}, preeti={preeti})"
        );
        count += 1;
    }

    assert!(
        count >= 2_800,
        "expected >= 2800 compose vectors, got {count}"
    );
}

// -----------------------------------------------------------------------------
// 3. End-to-end Session typing through all 4 direct layouts (Kotlin regression sets)
// -----------------------------------------------------------------------------

fn type_direct_sequence(layout: DirectLayout, keys: &str, bakaman_ikar: bool) -> String {
    let settings = SessionSettings {
        mode: TypingMode::Direct(layout),
        bakaman_preeti_ikar_reorder: bakaman_ikar,
        ..SessionSettings::default()
    };
    let mut session = Session::with_unicode_processor(settings, Arc::new(TestUnicodeProcessor));
    let mut host = FakeHost::new();
    let engine = FakeEngine::new();

    for ch in keys.chars() {
        let ev = if ch == ' ' {
            KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE)
        } else if let Some((phys, shift)) = PhysicalKey::from_us_qwerty(ch) {
            // Simulate a non-US layout giving arbitrary OS text to prove direct layouts
            // depend strictly on PhysicalKey + Shift.
            KeyEvent::press(
                phys,
                Some("?"),
                if shift {
                    Modifiers::SHIFT
                } else {
                    Modifiers::NONE
                },
            )
        } else {
            // Non-ASCII passthrough character (e.g. direct Devanagari 'ङ' in Kotlin test).
            let mut s = String::new();
            s.push(ch);
            KeyEvent::press(PhysicalKey::Other(0x9999), Some(&s), Modifiers::NONE)
        };
        host.tap_sync(&mut session, &engine, ev);
    }

    assert!(host.preedit.is_none());
    assert!(host.candidates.is_none());
    assert!(!host.document.contains(PREETI_HOOK_CHAR));
    assert!(!host.document.contains('\u{25CC}'));
    host.document
}

#[test]
fn direct_layouts_match_kotlin_hardware_mapper_and_preeti_regressions() {
    // Traditional Bakaman
    assert_eq!(
        type_direct_sequence(DirectLayout::TraditionalBakaman, "g]kfn", false),
        "नेपाल"
    );
    assert_eq!(
        type_direct_sequence(DirectLayout::TraditionalBakaman, "asdfg", false),
        "बकमान"
    );
    assert_eq!(
        type_direct_sequence(DirectLayout::TraditionalBakaman, "ls", true),
        "कि"
    );

    // Unicode Phonetic (preeti_ikar_reorder MUST remain off even if setting is true)
    assert_eq!(
        type_direct_sequence(DirectLayout::UnicodePhonetic, "ham/ro", false),
        "हाम्रो"
    );
    assert_eq!(
        type_direct_sequence(DirectLayout::UnicodePhonetic, "nepalI", false),
        "नेपाली"
    );
    assert_eq!(
        type_direct_sequence(DirectLayout::UnicodePhonetic, "Hk/zr", false),
        "अक्षर"
    );
    assert_eq!(
        type_direct_sequence(DirectLayout::UnicodePhonetic, "kaQmaxwM", false),
        "काठमाडौं"
    );
    assert_eq!(
        type_direct_sequence(DirectLayout::UnicodePhonetic, "s|/gIt", false),
        "सङ्गीत"
    );
    assert_eq!(
        type_direct_sequence(DirectLayout::UnicodePhonetic, "vid\\yaly", false),
        "विद्यालय"
    );
    assert_eq!(
        type_direct_sequence(DirectLayout::UnicodePhonetic, "ik", true),
        "िक"
    );

    // Nepali Alphabet
    assert_eq!(
        type_direct_sequence(DirectLayout::NepaliAlphabet, "p&a!k", false),
        "नेपाल"
    );
    assert_eq!(
        type_direct_sequence(DirectLayout::NepaliAlphabet, "Qbj", false),
        "अक्षर"
    );

    // Preeti Half-Shift: all 20 half-consonant words from PreetiHalfShiftTest.kt
    let half_consonant_words = [
        ("SofDk;", "क्याम्पस"),
        ("Vofn", "ख्याल"),
        ("Uofn]/L", "ग्यालेरी"),
        ("lj3\\g", "विघ्न"),
        ("aRrf", "बच्चा"),
        ("/fHo", "राज्य"),
        ("k~r", "पञ्च"),
        (";To", "सत्य"),
        ("lyof]", "थियो"),
        ("Wofg", "ध्यान"),
        ("hGd", "जन्म"),
        ("k|of;", "प्रयास"),
        ("zAb", "शब्द"),
        (";Eo", "सभ्य"),
        ("hDdf", "जम्मा"),
        ("z'Ns", "शुल्क"),
        ("Jofkf/", "व्यापार"),
        ("Zofd", "श्याम"),
        (":yfg", "स्थान"),
        ("lrXg", "चिह्न"),
    ];
    for (keys, expected) in half_consonant_words {
        assert_eq!(
            type_direct_sequence(DirectLayout::PreetiHalfShift, keys, false),
            expected,
            "Preeti half-consonant word mismatch for '{keys}'"
        );
    }

    // Preeti Half-Shift: 24 pure-ASCII conjunct/special words + all 5 full Nepali sentences
    let conjunct_words = [
        ("pQ/", "उत्तर"),
        ("ljBf", "विद्या"),
        (">L", "श्री"),
        ("wd{", "धर्म"),
        (">4f", "श्रद्धा"),
        ("b\\jf/", "द्वार"),
        ("rGb|", "चन्द्र"),
        ("s|d", "क्रम"),
        ("5'6\\6L", "छुट्टी"),
        ("76\\7f", "ठट्ठा"),
        ("c8\\8f", "अड्डा"),
        ("a'9\\9f", "बुढ्ढा"),
        (";Xo", "सह्य"),
        ("x|:j", "ह्रस्व"),
        ("lzIff", "शिक्षा"),
        ("k/LIff", "परीक्षा"),
        ("s[i0f", "कृष्ण"),
        ("/fi6|", "राष्ट्र"),
        ("b[li6", "दृष्टि"),
        ("pTs[i6", "उत्कृष्ट"),
        (";+:s[t", "संस्कृत"),
        ("k|1f", "प्रज्ञा"),
        ("lqe'jg", "त्रिभुवन"),
        ("a|Xdf08", "ब्रह्माण्ड"),
    ];
    for (keys, expected) in conjunct_words {
        assert_eq!(
            type_direct_sequence(DirectLayout::PreetiHalfShift, keys, false),
            expected,
            "Preeti conjunct word mismatch for '{keys}'"
        );
    }

    let full_sentences = [
        ("xfd|f] efiff, xfd|f] cIf/.", "हाम्रो भाषा, हाम्रो अक्षर।"),
        (
            "ljBfyL{x/\" ljBfnodf cWoog ub}{ 5G.",
            "विद्यार्थीहरू विद्यालयमा अध्ययन गर्दै छन्।",
        ),
        (
            ">4f, ljZjf; / cfTdljZjf;n] dflg;nfO{ ;kmn agfpF5G.",
            "श्रद्धा, विश्वास र आत्मविश्वासले मानिसलाई सफल बनाउँछन्।",
        ),
        (
            "/fi6|sf] ljsf;sf nflu lzIff / k|ljlwsf] dxTTjk\"0f{ e\"ldsf x'G5.",
            "राष्ट्रको विकासका लागि शिक्षा र प्रविधिको महत्त्वपूर्ण भूमिका हुन्छ।",
        ),
        (
            "s[i0fn] k':ts k9\\b} ubf{ cfKmgf] ldqnfO{ ;DlemP.",
            "कृष्णले पुस्तक पढ्दै गर्दा आफ्नो मित्रलाई सम्झिए।",
        ),
    ];
    for (keys, expected) in full_sentences {
        assert_eq!(
            type_direct_sequence(DirectLayout::PreetiHalfShift, keys, false),
            expected,
            "Preeti sentence mismatch"
        );
    }
}

#[test]
fn direct_layout_caps_lock_does_not_activate_shift_layer_and_stub_composer_never_leaks_hook() {
    // Caps Lock ON without Shift must still produce unshifted 'क' on KeyS in Preeti Half-Shift.
    let settings = SessionSettings {
        mode: TypingMode::Direct(DirectLayout::PreetiHalfShift),
        ..SessionSettings::default()
    };
    let mut session =
        Session::with_unicode_processor(settings.clone(), Arc::new(TestUnicodeProcessor));
    let mut host = FakeHost::new();
    let engine = FakeEngine::new();

    let caps_only = Modifiers {
        caps_lock: true,
        ..Modifiers::NONE
    };
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::KeyS, Some("S"), caps_only),
    );
    assert_eq!(host.document_text(), "क");

    // Backed by AksharEngine::stub() (which returns Unsupported for compose):
    // pressing 'm' (Preeti hook sentinel) must NEVER leak '\u{E000}', while 's' still writes 'क'.
    let stub_adapter = Arc::new(EngineUnicodeAdapter::new(Arc::new(AksharEngine::stub())));
    let mut stub_session = Session::with_unicode_processor(settings, stub_adapter);
    let mut stub_host = FakeHost::new();
    stub_host.tap_sync(
        &mut stub_session,
        &engine,
        KeyEvent::press(PhysicalKey::KeyM, Some("m"), Modifiers::NONE),
    );
    stub_host.tap_sync(
        &mut stub_session,
        &engine,
        KeyEvent::press(PhysicalKey::KeyS, Some("s"), Modifiers::NONE),
    );
    assert_eq!(stub_host.document_text(), "क");
    assert!(!stub_host.document_text().contains(PREETI_HOOK_CHAR));
}

#[test]
fn direct_layout_backspace_deletes_pending_ikar_and_virama_joiner_pairs() {
    let settings = SessionSettings {
        mode: TypingMode::Direct(DirectLayout::PreetiHalfShift),
        ..SessionSettings::default()
    };
    let mut session = Session::with_unicode_processor(settings, Arc::new(TestUnicodeProcessor));
    let mut host = FakeHost::new();
    let engine = FakeEngine::new();

    // Type 's' (क) then 'l' (pending ikar -> क\u{200C}ि).
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::KeyS, Some("s"), Modifiers::NONE),
    );
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::KeyL, Some("l"), Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "क\u{200C}ि");

    // Single Backspace must delete BOTH ZWNJ and ि (2 UTF-16 units), leaving clean 'क'.
    host.tap_sync(
        &mut session,
        &engine,
        KeyEvent::press(PhysicalKey::Backspace, None, Modifiers::NONE),
    );
    assert_eq!(host.document_text(), "क");

    // Non-Devanagari character before caret passes Backspace through cleanly.
    let mut session2 = Session::with_unicode_processor(
        SessionSettings {
            mode: TypingMode::Direct(DirectLayout::TraditionalBakaman),
            ..SessionSettings::default()
        },
        Arc::new(TestUnicodeProcessor),
    );
    let mut host2 = FakeHost::new();
    host2.document = "🙂".to_owned();
    host2.caret_utf16 = 2;
    let bksp = KeyEvent::press(PhysicalKey::Backspace, None, Modifiers::NONE)
        .with_surrounding(Some("🙂"), None);
    let actions = session2.handle(SessionEvent::Key(bksp.clone()));
    assert_eq!(actions, vec![akshar_session::Action::PassThroughKey]);
    host2.apply(&actions, Some(&bksp));
    assert_eq!(host2.document_text(), "");
}

#[test]
fn direct_layout_optional_suggestions_stay_off_by_default_and_work_when_enabled() {
    // Off by default: typing direct keys emits zero RequestEngine actions.
    let mut default_session = Session::with_unicode_processor(
        SessionSettings {
            mode: TypingMode::Direct(DirectLayout::TraditionalBakaman),
            ..SessionSettings::default()
        },
        Arc::new(TestUnicodeProcessor),
    );
    let mut host = FakeHost::new();
    for ch in "g]kf".chars() {
        let (p, s) = PhysicalKey::from_us_qwerty(ch).unwrap();
        let ev = KeyEvent::press(p, None, if s { Modifiers::SHIFT } else { Modifiers::NONE });
        let actions = default_session.handle(SessionEvent::Key(ev.clone()));
        assert!(!actions
            .iter()
            .any(|a| matches!(a, akshar_session::Action::RequestEngine(_))));
        host.apply(&actions, Some(&ev));
    }
    assert_eq!(host.document_text(), "नेपा");
    assert!(host.candidates.is_none());

    // Enabled: typing "नेपा" requests direct completions and clicking "नेपाल" replaces "नेपा".
    let mut sug_session = Session::with_unicode_processor(
        SessionSettings {
            mode: TypingMode::Direct(DirectLayout::TraditionalBakaman),
            direct_layout_suggestions: true,
            ..SessionSettings::default()
        },
        Arc::new(TestUnicodeProcessor),
    );
    let mut sug_host = FakeHost::new();
    let engine = FakeEngine::new();
    for ch in "g]kf".chars() {
        let (p, s) = PhysicalKey::from_us_qwerty(ch).unwrap();
        let ev = KeyEvent::press(p, None, if s { Modifiers::SHIFT } else { Modifiers::NONE });
        sug_host.tap_sync(&mut sug_session, &engine, ev);
    }
    assert_eq!(sug_host.document_text(), "नेपा");
    assert_eq!(sug_host.candidates.as_ref().unwrap().rows[0].text, "नेपाल");
    let click_actions = sug_session.handle(SessionEvent::CandidateClicked { index: 0 });
    sug_host.apply(&click_actions, None);
    assert_eq!(sug_host.document_text(), "नेपाल");
    assert!(sug_host.candidates.is_none());
}
