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

//! Lossless conversions between `akshar-win-proto` wire types and `akshar-session` /
//! `akshar-desktop` / `akshar-core` domain types.

use akshar_core::CandidateKind;
use akshar_desktop::{EngineKind, ListTheme};
use akshar_session::{
    Action, CandidateList, CandidateRow, DirectLayout, FieldKind, FocusContext, HostCapabilities,
    KeyEvent, KeyPhase, Modifiers, PhysicalKey, Shortcut, TypingMode,
};
use akshar_win_proto::{
    ProtoAction, ProtoCandidateKind, ProtoCandidateList, ProtoCandidateRow, ProtoEngineKind,
    ProtoFieldKind, ProtoFocusContext, ProtoHostCapabilities, ProtoKeyEvent, ProtoKeyPhase,
    ProtoListTheme, ProtoModifiers, ProtoPhysicalKey, ProtoShortcut, ProtoTypingMode,
};

pub const fn physical_from_proto(key: ProtoPhysicalKey) -> PhysicalKey {
    match key {
        ProtoPhysicalKey::Backquote => PhysicalKey::Backquote,
        ProtoPhysicalKey::Digit1 => PhysicalKey::Digit1,
        ProtoPhysicalKey::Digit2 => PhysicalKey::Digit2,
        ProtoPhysicalKey::Digit3 => PhysicalKey::Digit3,
        ProtoPhysicalKey::Digit4 => PhysicalKey::Digit4,
        ProtoPhysicalKey::Digit5 => PhysicalKey::Digit5,
        ProtoPhysicalKey::Digit6 => PhysicalKey::Digit6,
        ProtoPhysicalKey::Digit7 => PhysicalKey::Digit7,
        ProtoPhysicalKey::Digit8 => PhysicalKey::Digit8,
        ProtoPhysicalKey::Digit9 => PhysicalKey::Digit9,
        ProtoPhysicalKey::Digit0 => PhysicalKey::Digit0,
        ProtoPhysicalKey::Minus => PhysicalKey::Minus,
        ProtoPhysicalKey::Equal => PhysicalKey::Equal,
        ProtoPhysicalKey::KeyQ => PhysicalKey::KeyQ,
        ProtoPhysicalKey::KeyW => PhysicalKey::KeyW,
        ProtoPhysicalKey::KeyE => PhysicalKey::KeyE,
        ProtoPhysicalKey::KeyR => PhysicalKey::KeyR,
        ProtoPhysicalKey::KeyT => PhysicalKey::KeyT,
        ProtoPhysicalKey::KeyY => PhysicalKey::KeyY,
        ProtoPhysicalKey::KeyU => PhysicalKey::KeyU,
        ProtoPhysicalKey::KeyI => PhysicalKey::KeyI,
        ProtoPhysicalKey::KeyO => PhysicalKey::KeyO,
        ProtoPhysicalKey::KeyP => PhysicalKey::KeyP,
        ProtoPhysicalKey::BracketLeft => PhysicalKey::BracketLeft,
        ProtoPhysicalKey::BracketRight => PhysicalKey::BracketRight,
        ProtoPhysicalKey::Backslash => PhysicalKey::Backslash,
        ProtoPhysicalKey::KeyA => PhysicalKey::KeyA,
        ProtoPhysicalKey::KeyS => PhysicalKey::KeyS,
        ProtoPhysicalKey::KeyD => PhysicalKey::KeyD,
        ProtoPhysicalKey::KeyF => PhysicalKey::KeyF,
        ProtoPhysicalKey::KeyG => PhysicalKey::KeyG,
        ProtoPhysicalKey::KeyH => PhysicalKey::KeyH,
        ProtoPhysicalKey::KeyJ => PhysicalKey::KeyJ,
        ProtoPhysicalKey::KeyK => PhysicalKey::KeyK,
        ProtoPhysicalKey::KeyL => PhysicalKey::KeyL,
        ProtoPhysicalKey::Semicolon => PhysicalKey::Semicolon,
        ProtoPhysicalKey::Quote => PhysicalKey::Quote,
        ProtoPhysicalKey::KeyZ => PhysicalKey::KeyZ,
        ProtoPhysicalKey::KeyX => PhysicalKey::KeyX,
        ProtoPhysicalKey::KeyC => PhysicalKey::KeyC,
        ProtoPhysicalKey::KeyV => PhysicalKey::KeyV,
        ProtoPhysicalKey::KeyB => PhysicalKey::KeyB,
        ProtoPhysicalKey::KeyN => PhysicalKey::KeyN,
        ProtoPhysicalKey::KeyM => PhysicalKey::KeyM,
        ProtoPhysicalKey::Comma => PhysicalKey::Comma,
        ProtoPhysicalKey::Period => PhysicalKey::Period,
        ProtoPhysicalKey::Slash => PhysicalKey::Slash,
        ProtoPhysicalKey::Space => PhysicalKey::Space,
        ProtoPhysicalKey::Enter => PhysicalKey::Enter,
        ProtoPhysicalKey::Tab => PhysicalKey::Tab,
        ProtoPhysicalKey::Escape => PhysicalKey::Escape,
        ProtoPhysicalKey::Backspace => PhysicalKey::Backspace,
        ProtoPhysicalKey::Delete => PhysicalKey::Delete,
        ProtoPhysicalKey::ArrowUp => PhysicalKey::ArrowUp,
        ProtoPhysicalKey::ArrowDown => PhysicalKey::ArrowDown,
        ProtoPhysicalKey::ArrowLeft => PhysicalKey::ArrowLeft,
        ProtoPhysicalKey::ArrowRight => PhysicalKey::ArrowRight,
        ProtoPhysicalKey::Home => PhysicalKey::Home,
        ProtoPhysicalKey::End => PhysicalKey::End,
        ProtoPhysicalKey::PageUp => PhysicalKey::PageUp,
        ProtoPhysicalKey::PageDown => PhysicalKey::PageDown,
        ProtoPhysicalKey::Insert => PhysicalKey::Insert,
        ProtoPhysicalKey::Numpad0 => PhysicalKey::Numpad0,
        ProtoPhysicalKey::Numpad1 => PhysicalKey::Numpad1,
        ProtoPhysicalKey::Numpad2 => PhysicalKey::Numpad2,
        ProtoPhysicalKey::Numpad3 => PhysicalKey::Numpad3,
        ProtoPhysicalKey::Numpad4 => PhysicalKey::Numpad4,
        ProtoPhysicalKey::Numpad5 => PhysicalKey::Numpad5,
        ProtoPhysicalKey::Numpad6 => PhysicalKey::Numpad6,
        ProtoPhysicalKey::Numpad7 => PhysicalKey::Numpad7,
        ProtoPhysicalKey::Numpad8 => PhysicalKey::Numpad8,
        ProtoPhysicalKey::Numpad9 => PhysicalKey::Numpad9,
        ProtoPhysicalKey::NumpadEnter => PhysicalKey::NumpadEnter,
        ProtoPhysicalKey::NumpadDecimal => PhysicalKey::NumpadDecimal,
        ProtoPhysicalKey::NumpadAdd => PhysicalKey::NumpadAdd,
        ProtoPhysicalKey::NumpadSubtract => PhysicalKey::NumpadSubtract,
        ProtoPhysicalKey::NumpadMultiply => PhysicalKey::NumpadMultiply,
        ProtoPhysicalKey::NumpadDivide => PhysicalKey::NumpadDivide,
        ProtoPhysicalKey::ShiftLeft => PhysicalKey::ShiftLeft,
        ProtoPhysicalKey::ShiftRight => PhysicalKey::ShiftRight,
        ProtoPhysicalKey::ControlLeft => PhysicalKey::ControlLeft,
        ProtoPhysicalKey::ControlRight => PhysicalKey::ControlRight,
        ProtoPhysicalKey::AltLeft => PhysicalKey::AltLeft,
        ProtoPhysicalKey::AltRight => PhysicalKey::AltRight,
        ProtoPhysicalKey::AltGr => PhysicalKey::AltGr,
        ProtoPhysicalKey::MetaLeft => PhysicalKey::MetaLeft,
        ProtoPhysicalKey::MetaRight => PhysicalKey::MetaRight,
        ProtoPhysicalKey::CapsLock => PhysicalKey::CapsLock,
        ProtoPhysicalKey::NumLock => PhysicalKey::NumLock,
        ProtoPhysicalKey::Function(n) => PhysicalKey::Function(n),
        ProtoPhysicalKey::Other(v) => PhysicalKey::Other(v),
    }
}

pub const fn physical_to_proto(key: PhysicalKey) -> ProtoPhysicalKey {
    match key {
        PhysicalKey::Backquote => ProtoPhysicalKey::Backquote,
        PhysicalKey::Digit1 => ProtoPhysicalKey::Digit1,
        PhysicalKey::Digit2 => ProtoPhysicalKey::Digit2,
        PhysicalKey::Digit3 => ProtoPhysicalKey::Digit3,
        PhysicalKey::Digit4 => ProtoPhysicalKey::Digit4,
        PhysicalKey::Digit5 => ProtoPhysicalKey::Digit5,
        PhysicalKey::Digit6 => ProtoPhysicalKey::Digit6,
        PhysicalKey::Digit7 => ProtoPhysicalKey::Digit7,
        PhysicalKey::Digit8 => ProtoPhysicalKey::Digit8,
        PhysicalKey::Digit9 => ProtoPhysicalKey::Digit9,
        PhysicalKey::Digit0 => ProtoPhysicalKey::Digit0,
        PhysicalKey::Minus => ProtoPhysicalKey::Minus,
        PhysicalKey::Equal => ProtoPhysicalKey::Equal,
        PhysicalKey::KeyQ => ProtoPhysicalKey::KeyQ,
        PhysicalKey::KeyW => ProtoPhysicalKey::KeyW,
        PhysicalKey::KeyE => ProtoPhysicalKey::KeyE,
        PhysicalKey::KeyR => ProtoPhysicalKey::KeyR,
        PhysicalKey::KeyT => ProtoPhysicalKey::KeyT,
        PhysicalKey::KeyY => ProtoPhysicalKey::KeyY,
        PhysicalKey::KeyU => ProtoPhysicalKey::KeyU,
        PhysicalKey::KeyI => ProtoPhysicalKey::KeyI,
        PhysicalKey::KeyO => ProtoPhysicalKey::KeyO,
        PhysicalKey::KeyP => ProtoPhysicalKey::KeyP,
        PhysicalKey::BracketLeft => ProtoPhysicalKey::BracketLeft,
        PhysicalKey::BracketRight => ProtoPhysicalKey::BracketRight,
        PhysicalKey::Backslash => ProtoPhysicalKey::Backslash,
        PhysicalKey::KeyA => ProtoPhysicalKey::KeyA,
        PhysicalKey::KeyS => ProtoPhysicalKey::KeyS,
        PhysicalKey::KeyD => ProtoPhysicalKey::KeyD,
        PhysicalKey::KeyF => ProtoPhysicalKey::KeyF,
        PhysicalKey::KeyG => ProtoPhysicalKey::KeyG,
        PhysicalKey::KeyH => ProtoPhysicalKey::KeyH,
        PhysicalKey::KeyJ => ProtoPhysicalKey::KeyJ,
        PhysicalKey::KeyK => ProtoPhysicalKey::KeyK,
        PhysicalKey::KeyL => ProtoPhysicalKey::KeyL,
        PhysicalKey::Semicolon => ProtoPhysicalKey::Semicolon,
        PhysicalKey::Quote => ProtoPhysicalKey::Quote,
        PhysicalKey::KeyZ => ProtoPhysicalKey::KeyZ,
        PhysicalKey::KeyX => ProtoPhysicalKey::KeyX,
        PhysicalKey::KeyC => ProtoPhysicalKey::KeyC,
        PhysicalKey::KeyV => ProtoPhysicalKey::KeyV,
        PhysicalKey::KeyB => ProtoPhysicalKey::KeyB,
        PhysicalKey::KeyN => ProtoPhysicalKey::KeyN,
        PhysicalKey::KeyM => ProtoPhysicalKey::KeyM,
        PhysicalKey::Comma => ProtoPhysicalKey::Comma,
        PhysicalKey::Period => ProtoPhysicalKey::Period,
        PhysicalKey::Slash => ProtoPhysicalKey::Slash,
        PhysicalKey::Space => ProtoPhysicalKey::Space,
        PhysicalKey::Enter => ProtoPhysicalKey::Enter,
        PhysicalKey::Tab => ProtoPhysicalKey::Tab,
        PhysicalKey::Escape => ProtoPhysicalKey::Escape,
        PhysicalKey::Backspace => ProtoPhysicalKey::Backspace,
        PhysicalKey::Delete => ProtoPhysicalKey::Delete,
        PhysicalKey::ArrowUp => ProtoPhysicalKey::ArrowUp,
        PhysicalKey::ArrowDown => ProtoPhysicalKey::ArrowDown,
        PhysicalKey::ArrowLeft => ProtoPhysicalKey::ArrowLeft,
        PhysicalKey::ArrowRight => ProtoPhysicalKey::ArrowRight,
        PhysicalKey::Home => ProtoPhysicalKey::Home,
        PhysicalKey::End => ProtoPhysicalKey::End,
        PhysicalKey::PageUp => ProtoPhysicalKey::PageUp,
        PhysicalKey::PageDown => ProtoPhysicalKey::PageDown,
        PhysicalKey::Insert => ProtoPhysicalKey::Insert,
        PhysicalKey::Numpad0 => ProtoPhysicalKey::Numpad0,
        PhysicalKey::Numpad1 => ProtoPhysicalKey::Numpad1,
        PhysicalKey::Numpad2 => ProtoPhysicalKey::Numpad2,
        PhysicalKey::Numpad3 => ProtoPhysicalKey::Numpad3,
        PhysicalKey::Numpad4 => ProtoPhysicalKey::Numpad4,
        PhysicalKey::Numpad5 => ProtoPhysicalKey::Numpad5,
        PhysicalKey::Numpad6 => ProtoPhysicalKey::Numpad6,
        PhysicalKey::Numpad7 => ProtoPhysicalKey::Numpad7,
        PhysicalKey::Numpad8 => ProtoPhysicalKey::Numpad8,
        PhysicalKey::Numpad9 => ProtoPhysicalKey::Numpad9,
        PhysicalKey::NumpadEnter => ProtoPhysicalKey::NumpadEnter,
        PhysicalKey::NumpadDecimal => ProtoPhysicalKey::NumpadDecimal,
        PhysicalKey::NumpadAdd => ProtoPhysicalKey::NumpadAdd,
        PhysicalKey::NumpadSubtract => ProtoPhysicalKey::NumpadSubtract,
        PhysicalKey::NumpadMultiply => ProtoPhysicalKey::NumpadMultiply,
        PhysicalKey::NumpadDivide => ProtoPhysicalKey::NumpadDivide,
        PhysicalKey::ShiftLeft => ProtoPhysicalKey::ShiftLeft,
        PhysicalKey::ShiftRight => ProtoPhysicalKey::ShiftRight,
        PhysicalKey::ControlLeft => ProtoPhysicalKey::ControlLeft,
        PhysicalKey::ControlRight => ProtoPhysicalKey::ControlRight,
        PhysicalKey::AltLeft => ProtoPhysicalKey::AltLeft,
        PhysicalKey::AltRight => ProtoPhysicalKey::AltRight,
        PhysicalKey::AltGr => ProtoPhysicalKey::AltGr,
        PhysicalKey::MetaLeft => ProtoPhysicalKey::MetaLeft,
        PhysicalKey::MetaRight => ProtoPhysicalKey::MetaRight,
        PhysicalKey::CapsLock => ProtoPhysicalKey::CapsLock,
        PhysicalKey::NumLock => ProtoPhysicalKey::NumLock,
        PhysicalKey::Function(n) => ProtoPhysicalKey::Function(n),
        PhysicalKey::Other(v) => ProtoPhysicalKey::Other(v),
    }
}

pub const fn modifiers_from_proto(m: ProtoModifiers) -> Modifiers {
    Modifiers {
        shift: m.shift,
        ctrl: m.ctrl,
        alt: m.alt,
        meta: m.meta,
        alt_gr: m.alt_gr,
        caps_lock: m.caps_lock,
        num_lock: m.num_lock,
    }
}

pub fn key_event_from_proto(k: &ProtoKeyEvent) -> KeyEvent {
    KeyEvent {
        physical: physical_from_proto(k.physical),
        text: k.text.clone(),
        is_dead_key: k.is_dead_key,
        modifiers: modifiers_from_proto(k.modifiers),
        repeat: k.repeat,
        phase: match k.phase {
            ProtoKeyPhase::Press => KeyPhase::Press,
            ProtoKeyPhase::Release => KeyPhase::Release,
        },
        text_before_caret: k.text_before_caret.clone(),
        text_after_caret: k.text_after_caret.clone(),
    }
}

pub const fn field_kind_from_proto(f: ProtoFieldKind) -> FieldKind {
    match f {
        ProtoFieldKind::Text => FieldKind::Text,
        ProtoFieldKind::Password => FieldKind::Password,
        ProtoFieldKind::Pin => FieldKind::Pin,
        ProtoFieldKind::Number => FieldKind::Number,
        ProtoFieldKind::Email => FieldKind::Email,
        ProtoFieldKind::Address => FieldKind::Address,
        ProtoFieldKind::Terminal => FieldKind::Terminal,
        ProtoFieldKind::Game => FieldKind::Game,
        ProtoFieldKind::Unknown => FieldKind::Unknown,
    }
}

pub const fn capabilities_from_proto(c: ProtoHostCapabilities) -> HostCapabilities {
    HostCapabilities {
        can_delete_before_caret: c.can_delete_before_caret,
        tracks_caret_moves: c.tracks_caret_moves,
    }
}

pub const fn focus_context_from_proto(
    f: &ProtoFocusContext,
    mode_override: Option<TypingMode>,
) -> FocusContext {
    FocusContext {
        field_kind: field_kind_from_proto(f.field_kind),
        private_session: f.private_session,
        mode_override,
        capabilities: capabilities_from_proto(f.capabilities),
    }
}

pub const fn typing_mode_from_proto(m: ProtoTypingMode) -> TypingMode {
    match m {
        ProtoTypingMode::RomanizedMixed => TypingMode::RomanizedMixed,
        ProtoTypingMode::RomanizedNepaliOnly => TypingMode::RomanizedNepaliOnly,
        ProtoTypingMode::DirectTraditionalBakaman => {
            TypingMode::Direct(DirectLayout::TraditionalBakaman)
        }
        ProtoTypingMode::DirectPreetiHalfShift => TypingMode::Direct(DirectLayout::PreetiHalfShift),
        ProtoTypingMode::DirectUnicodePhonetic => TypingMode::Direct(DirectLayout::UnicodePhonetic),
        ProtoTypingMode::DirectNepaliAlphabet => TypingMode::Direct(DirectLayout::NepaliAlphabet),
        ProtoTypingMode::English => TypingMode::English,
    }
}

pub const fn typing_mode_to_proto(m: TypingMode) -> ProtoTypingMode {
    match m {
        TypingMode::RomanizedMixed => ProtoTypingMode::RomanizedMixed,
        TypingMode::RomanizedNepaliOnly => ProtoTypingMode::RomanizedNepaliOnly,
        TypingMode::Direct(DirectLayout::TraditionalBakaman) => {
            ProtoTypingMode::DirectTraditionalBakaman
        }
        TypingMode::Direct(DirectLayout::PreetiHalfShift) => ProtoTypingMode::DirectPreetiHalfShift,
        TypingMode::Direct(DirectLayout::UnicodePhonetic) => ProtoTypingMode::DirectUnicodePhonetic,
        TypingMode::Direct(DirectLayout::NepaliAlphabet) => ProtoTypingMode::DirectNepaliAlphabet,
        TypingMode::English => ProtoTypingMode::English,
    }
}

pub const fn theme_to_proto(t: ListTheme) -> ProtoListTheme {
    match t {
        ListTheme::System => ProtoListTheme::System,
        ListTheme::Light => ProtoListTheme::Light,
        ListTheme::Dark => ProtoListTheme::Dark,
    }
}

pub const fn shortcut_to_proto(s: Shortcut) -> ProtoShortcut {
    ProtoShortcut {
        key: physical_to_proto(s.key),
        ctrl: s.ctrl,
        alt: s.alt,
        shift: s.shift,
        meta: s.meta,
    }
}

pub const fn engine_kind_to_proto(kind: EngineKind) -> ProtoEngineKind {
    match kind {
        EngineKind::RealCore => ProtoEngineKind::RealCore,
        EngineKind::StubUnsupported => ProtoEngineKind::StubUnsupported,
        EngineKind::DevWordTable => ProtoEngineKind::DevWordTable,
    }
}

pub fn candidate_list_to_proto(list: &CandidateList) -> ProtoCandidateList {
    let rows: Vec<ProtoCandidateRow> = list
        .rows
        .iter()
        .take(akshar_win_proto::MAX_CANDIDATES)
        .map(candidate_row_to_proto)
        .collect();
    let highlighted = if rows.is_empty() {
        0
    } else {
        u16::try_from(list.highlighted.min(rows.len() - 1)).unwrap_or(0)
    };
    ProtoCandidateList {
        rows,
        highlighted,
        roman: list.roman.clone(),
        entered: list.entered,
    }
}

fn candidate_row_to_proto(row: &CandidateRow) -> ProtoCandidateRow {
    ProtoCandidateRow {
        text: row.text.clone(),
        secondary_text: row.secondary_text.clone(),
        kind: match row.kind {
            CandidateKind::Word => ProtoCandidateKind::Word,
            CandidateKind::SmartPhrase => ProtoCandidateKind::SmartPhrase,
            CandidateKind::Date => ProtoCandidateKind::Date,
            CandidateKind::DevanagariDigit => ProtoCandidateKind::DevanagariDigit,
        },
        is_verbatim: row.is_verbatim,
        is_removable: row.is_removable,
    }
}

pub fn action_to_proto(action: &Action) -> Option<ProtoAction> {
    match action {
        Action::SetPreedit { text, caret_utf16 } => Some(ProtoAction::SetPreedit {
            text: text.clone(),
            caret_utf16: *caret_utf16,
        }),
        Action::ClearPreedit => Some(ProtoAction::ClearPreedit),
        Action::CommitText(text) => Some(ProtoAction::CommitText(text.clone())),
        Action::DeleteBeforeCaret(n) => Some(ProtoAction::DeleteBeforeCaret(*n)),
        Action::ShowCandidates(list) => {
            Some(ProtoAction::ShowCandidates(candidate_list_to_proto(list)))
        }
        Action::UpdateCandidates(list) => {
            Some(ProtoAction::UpdateCandidates(candidate_list_to_proto(list)))
        }
        Action::HideCandidates => Some(ProtoAction::HideCandidates),
        Action::ModeChanged(mode) => Some(ProtoAction::ModeChanged(typing_mode_to_proto(*mode))),
        Action::RequestEngine(_)
        | Action::WaitForEngine { .. }
        | Action::SwallowKey
        | Action::PassThroughKey
        | Action::Learn(_) => None,
    }
}
