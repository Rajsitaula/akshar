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

//! Maps IBus `(keyval, keycode, state)` events to `akshar-session` [`KeyEvent`]s.
//!
//! - Physical key positions come from Linux evdev `keycode` (IBus strips the
//!   X11 `+8` offset before calling `ProcessKeyEvent`), falling back to `keyval`
//!   only for synthetic events with `keycode == 0`.
//! - Layout characters come from X11/IBus `keyval` (ASCII, Latin-1, Unicode
//!   `0x0100_0000` range, numpad operators/digits, and common currency/punctuation).
//! - AltGr (`Mod5` / `ISO_Level3_Shift`), dead keys (`0xFE50..=0xFE6F`,
//!   `0xFE80..=0xFE93`), Caps Lock, Num Lock, Release (`1 << 30`), and
//!   per-context key auto-repeat are all translated cleanly.

use std::collections::HashSet;

use akshar_session::{KeyEvent, KeyPhase, Modifiers, PhysicalKey};

use crate::protocol::{
    IBUS_CONTROL_MASK, IBUS_HYPER_MASK, IBUS_IGNORED_MASK, IBUS_LOCK_MASK, IBUS_META_MASK,
    IBUS_MOD1_MASK, IBUS_MOD2_MASK, IBUS_MOD4_MASK, IBUS_MOD5_MASK, IBUS_RELEASE_MASK,
    IBUS_SHIFT_MASK, IBUS_SUPER_MASK,
};

// Standard X11 / IBus KeySym constants (from ibuskeysyms.h).
pub const KEY_BACKSPACE: u32 = 0xff08;
pub const KEY_TAB: u32 = 0xff09;
pub const KEY_RETURN: u32 = 0xff0d;
pub const KEY_ESCAPE: u32 = 0xff1b;
pub const KEY_DELETE: u32 = 0xffff;
pub const KEY_HOME: u32 = 0xff50;
pub const KEY_LEFT: u32 = 0xff51;
pub const KEY_UP: u32 = 0xff52;
pub const KEY_RIGHT: u32 = 0xff53;
pub const KEY_DOWN: u32 = 0xff54;
pub const KEY_PAGE_UP: u32 = 0xff55;
pub const KEY_PAGE_DOWN: u32 = 0xff56;
pub const KEY_END: u32 = 0xff57;
pub const KEY_INSERT: u32 = 0xff63;
pub const KEY_MODE_SWITCH: u32 = 0xff7e;
pub const KEY_NUM_LOCK: u32 = 0xff7f;
pub const KEY_KP_SPACE: u32 = 0xff80;
pub const KEY_KP_TAB: u32 = 0xff89;
pub const KEY_KP_ENTER: u32 = 0xff8d;
pub const KEY_KP_HOME: u32 = 0xff95;
pub const KEY_KP_LEFT: u32 = 0xff96;
pub const KEY_KP_UP: u32 = 0xff97;
pub const KEY_KP_RIGHT: u32 = 0xff98;
pub const KEY_KP_DOWN: u32 = 0xff99;
pub const KEY_KP_PAGE_UP: u32 = 0xff9a;
pub const KEY_KP_PAGE_DOWN: u32 = 0xff9b;
pub const KEY_KP_END: u32 = 0xff9c;
pub const KEY_KP_INSERT: u32 = 0xff9e;
pub const KEY_KP_DELETE: u32 = 0xff9f;
pub const KEY_KP_MULTIPLY: u32 = 0xffaa;
pub const KEY_KP_ADD: u32 = 0xffab;
pub const KEY_KP_SUBTRACT: u32 = 0xffad;
pub const KEY_KP_DECIMAL: u32 = 0xffae;
pub const KEY_KP_DIVIDE: u32 = 0xffaf;
pub const KEY_KP_0: u32 = 0xffb0;
pub const KEY_KP_9: u32 = 0xffb9;
pub const KEY_F1: u32 = 0xffbe;
pub const KEY_F12: u32 = 0xffc9;
pub const KEY_SHIFT_L: u32 = 0xffe1;
pub const KEY_SHIFT_R: u32 = 0xffe2;
pub const KEY_CONTROL_L: u32 = 0xffe3;
pub const KEY_CONTROL_R: u32 = 0xffe4;
pub const KEY_CAPS_LOCK: u32 = 0xffe5;
pub const KEY_META_L: u32 = 0xffe7;
pub const KEY_META_R: u32 = 0xffe8;
pub const KEY_ALT_L: u32 = 0xffe9;
pub const KEY_ALT_R: u32 = 0xffea;
pub const KEY_SUPER_L: u32 = 0xffeb;
pub const KEY_SUPER_R: u32 = 0xffec;
pub const KEY_HYPER_L: u32 = 0xffed;
pub const KEY_HYPER_R: u32 = 0xffee;
pub const KEY_ISO_LEVEL3_SHIFT: u32 = 0xfe03;
pub const KEY_ISO_LEFT_TAB: u32 = 0xfe20;
pub const KEY_EURO_SIGN: u32 = 0x20ac;

/// Tracks currently held physical keys per input context to detect OS key auto-repeat.
///
/// IBus's `ProcessKeyEvent(keyval, keycode, state)` does not carry an explicit repeat
/// flag; Wayland/GTK/Qt repeat sends repeated presses while a key is already down.
#[derive(Debug, Default, Clone)]
pub struct RepeatTracker {
    held: HashSet<PhysicalKey>,
}

impl RepeatTracker {
    /// Updates held state for `(physical, phase)` and returns whether this press is a repeat.
    pub fn observe(&mut self, physical: PhysicalKey, phase: KeyPhase) -> bool {
        match phase {
            KeyPhase::Press => {
                if self.held.contains(&physical) {
                    true
                } else {
                    if self.held.len() >= 32 {
                        self.held.clear();
                    }
                    self.held.insert(physical);
                    false
                }
            }
            KeyPhase::Release => {
                self.held.remove(&physical);
                false
            }
        }
    }

    /// Clears all held keys (called on focus loss, reset, or disable).
    pub fn clear(&mut self) {
        self.held.clear();
    }
}

/// Returns `true` when IBus marked this event as already forwarded/ignored.
pub const fn is_ignored_key_event(state: u32) -> bool {
    (state & IBUS_IGNORED_MASK) != 0
}

/// Returns `true` when `keyval` is an X11/IBus dead-key accent prefix (`IBUS_KEY_dead_*`).
pub const fn is_dead_keyval(keyval: u32) -> bool {
    matches!(keyval, 0xfe50..=0xfe6f | 0xfe80..=0xfe93)
}

/// Maps an IBus modifier bitmask to `akshar-session` [`Modifiers`].
pub const fn map_ibus_modifiers(state: u32) -> Modifiers {
    let shift = (state & IBUS_SHIFT_MASK) != 0;
    let caps_lock = (state & IBUS_LOCK_MASK) != 0;
    let ctrl = (state & IBUS_CONTROL_MASK) != 0;
    let alt = (state & IBUS_MOD1_MASK) != 0;
    let num_lock = (state & IBUS_MOD2_MASK) != 0;
    let meta = (state & (IBUS_MOD4_MASK | IBUS_SUPER_MASK | IBUS_HYPER_MASK | IBUS_META_MASK)) != 0;
    let alt_gr = (state & IBUS_MOD5_MASK) != 0;

    Modifiers {
        shift,
        ctrl,
        alt,
        meta,
        alt_gr,
        caps_lock,
        num_lock,
    }
}

/// Maps a Linux evdev `keycode` (as delivered by IBus) to [`PhysicalKey`].
///
/// Keycode `100` (`KEY_RIGHTALT`) maps to [`PhysicalKey::AltGr`] when XKB reports
/// `ISO_Level3_Shift` / `Mode_switch`, and [`PhysicalKey::AltRight`] otherwise.
pub const fn map_evdev_keycode(keycode: u32, keyval: u32) -> Option<PhysicalKey> {
    Some(match keycode {
        // Number row
        41 => PhysicalKey::Backquote,
        2 => PhysicalKey::Digit1,
        3 => PhysicalKey::Digit2,
        4 => PhysicalKey::Digit3,
        5 => PhysicalKey::Digit4,
        6 => PhysicalKey::Digit5,
        7 => PhysicalKey::Digit6,
        8 => PhysicalKey::Digit7,
        9 => PhysicalKey::Digit8,
        10 => PhysicalKey::Digit9,
        11 => PhysicalKey::Digit0,
        12 => PhysicalKey::Minus,
        13 => PhysicalKey::Equal,

        // Top row
        16 => PhysicalKey::KeyQ,
        17 => PhysicalKey::KeyW,
        18 => PhysicalKey::KeyE,
        19 => PhysicalKey::KeyR,
        20 => PhysicalKey::KeyT,
        21 => PhysicalKey::KeyY,
        22 => PhysicalKey::KeyU,
        23 => PhysicalKey::KeyI,
        24 => PhysicalKey::KeyO,
        25 => PhysicalKey::KeyP,
        26 => PhysicalKey::BracketLeft,
        27 => PhysicalKey::BracketRight,
        43 => PhysicalKey::Backslash,

        // Home row
        30 => PhysicalKey::KeyA,
        31 => PhysicalKey::KeyS,
        32 => PhysicalKey::KeyD,
        33 => PhysicalKey::KeyF,
        34 => PhysicalKey::KeyG,
        35 => PhysicalKey::KeyH,
        36 => PhysicalKey::KeyJ,
        37 => PhysicalKey::KeyK,
        38 => PhysicalKey::KeyL,
        39 => PhysicalKey::Semicolon,
        40 => PhysicalKey::Quote,

        // Bottom row
        44 => PhysicalKey::KeyZ,
        45 => PhysicalKey::KeyX,
        46 => PhysicalKey::KeyC,
        47 => PhysicalKey::KeyV,
        48 => PhysicalKey::KeyB,
        49 => PhysicalKey::KeyN,
        50 => PhysicalKey::KeyM,
        51 => PhysicalKey::Comma,
        52 => PhysicalKey::Period,
        53 => PhysicalKey::Slash,

        // Editing and navigation
        1 => PhysicalKey::Escape,
        14 => PhysicalKey::Backspace,
        15 => PhysicalKey::Tab,
        28 => PhysicalKey::Enter,
        57 => PhysicalKey::Space,
        102 => PhysicalKey::Home,
        103 => PhysicalKey::ArrowUp,
        104 => PhysicalKey::PageUp,
        105 => PhysicalKey::ArrowLeft,
        106 => PhysicalKey::ArrowRight,
        107 => PhysicalKey::End,
        108 => PhysicalKey::ArrowDown,
        109 => PhysicalKey::PageDown,
        110 => PhysicalKey::Insert,
        111 => PhysicalKey::Delete,

        // Numpad
        82 => PhysicalKey::Numpad0,
        79 => PhysicalKey::Numpad1,
        80 => PhysicalKey::Numpad2,
        81 => PhysicalKey::Numpad3,
        75 => PhysicalKey::Numpad4,
        76 => PhysicalKey::Numpad5,
        77 => PhysicalKey::Numpad6,
        71 => PhysicalKey::Numpad7,
        72 => PhysicalKey::Numpad8,
        73 => PhysicalKey::Numpad9,
        96 => PhysicalKey::NumpadEnter,
        83 => PhysicalKey::NumpadDecimal,
        78 => PhysicalKey::NumpadAdd,
        74 => PhysicalKey::NumpadSubtract,
        55 => PhysicalKey::NumpadMultiply,
        98 => PhysicalKey::NumpadDivide,

        // Modifiers and locks
        42 => PhysicalKey::ShiftLeft,
        54 => PhysicalKey::ShiftRight,
        29 => PhysicalKey::ControlLeft,
        97 => PhysicalKey::ControlRight,
        56 => PhysicalKey::AltLeft,
        100 => {
            if keyval == KEY_ISO_LEVEL3_SHIFT || keyval == KEY_MODE_SWITCH {
                PhysicalKey::AltGr
            } else {
                PhysicalKey::AltRight
            }
        }
        125 => PhysicalKey::MetaLeft,
        126 => PhysicalKey::MetaRight,
        58 => PhysicalKey::CapsLock,
        69 => PhysicalKey::NumLock,

        // Function keys F1..F12
        59 => PhysicalKey::Function(1),
        60 => PhysicalKey::Function(2),
        61 => PhysicalKey::Function(3),
        62 => PhysicalKey::Function(4),
        63 => PhysicalKey::Function(5),
        64 => PhysicalKey::Function(6),
        65 => PhysicalKey::Function(7),
        66 => PhysicalKey::Function(8),
        67 => PhysicalKey::Function(9),
        68 => PhysicalKey::Function(10),
        87 => PhysicalKey::Function(11),
        88 => PhysicalKey::Function(12),

        _ => return None,
    })
}

/// Fallback physical-key inference when a synthetic client sends `keycode == 0`.
pub const fn fallback_physical_from_keyval(keyval: u32) -> PhysicalKey {
    match keyval {
        0x0020 | KEY_KP_SPACE => PhysicalKey::Space,
        KEY_RETURN => PhysicalKey::Enter,
        KEY_KP_ENTER => PhysicalKey::NumpadEnter,
        KEY_TAB | KEY_ISO_LEFT_TAB | KEY_KP_TAB => PhysicalKey::Tab,
        KEY_ESCAPE => PhysicalKey::Escape,
        KEY_BACKSPACE => PhysicalKey::Backspace,
        KEY_DELETE | KEY_KP_DELETE => PhysicalKey::Delete,
        KEY_INSERT | KEY_KP_INSERT => PhysicalKey::Insert,
        KEY_HOME | KEY_KP_HOME => PhysicalKey::Home,
        KEY_END | KEY_KP_END => PhysicalKey::End,
        KEY_PAGE_UP | KEY_KP_PAGE_UP => PhysicalKey::PageUp,
        KEY_PAGE_DOWN | KEY_KP_PAGE_DOWN => PhysicalKey::PageDown,
        KEY_UP | KEY_KP_UP => PhysicalKey::ArrowUp,
        KEY_DOWN | KEY_KP_DOWN => PhysicalKey::ArrowDown,
        KEY_LEFT | KEY_KP_LEFT => PhysicalKey::ArrowLeft,
        KEY_RIGHT | KEY_KP_RIGHT => PhysicalKey::ArrowRight,
        KEY_KP_0 => PhysicalKey::Numpad0,
        0xffb1 => PhysicalKey::Numpad1,
        0xffb2 => PhysicalKey::Numpad2,
        0xffb3 => PhysicalKey::Numpad3,
        0xffb4 => PhysicalKey::Numpad4,
        0xffb5 => PhysicalKey::Numpad5,
        0xffb6 => PhysicalKey::Numpad6,
        0xffb7 => PhysicalKey::Numpad7,
        0xffb8 => PhysicalKey::Numpad8,
        KEY_KP_9 => PhysicalKey::Numpad9,
        KEY_KP_DECIMAL => PhysicalKey::NumpadDecimal,
        KEY_KP_ADD => PhysicalKey::NumpadAdd,
        KEY_KP_SUBTRACT => PhysicalKey::NumpadSubtract,
        KEY_KP_MULTIPLY => PhysicalKey::NumpadMultiply,
        KEY_KP_DIVIDE => PhysicalKey::NumpadDivide,
        KEY_SHIFT_L => PhysicalKey::ShiftLeft,
        KEY_SHIFT_R => PhysicalKey::ShiftRight,
        KEY_CONTROL_L => PhysicalKey::ControlLeft,
        KEY_CONTROL_R => PhysicalKey::ControlRight,
        KEY_ALT_L => PhysicalKey::AltLeft,
        KEY_ALT_R => PhysicalKey::AltRight,
        KEY_ISO_LEVEL3_SHIFT | KEY_MODE_SWITCH => PhysicalKey::AltGr,
        KEY_SUPER_L | KEY_META_L | KEY_HYPER_L => PhysicalKey::MetaLeft,
        KEY_SUPER_R | KEY_META_R | KEY_HYPER_R => PhysicalKey::MetaRight,
        KEY_CAPS_LOCK => PhysicalKey::CapsLock,
        KEY_NUM_LOCK => PhysicalKey::NumLock,
        KEY_F1..=KEY_F12 => PhysicalKey::Function((keyval - KEY_F1 + 1) as u8),
        0x0021..=0x007e => {
            if let Some(ch) = char::from_u32(keyval) {
                if let Some((phys, _)) = PhysicalKey::from_us_qwerty(ch) {
                    return phys;
                }
            }
            PhysicalKey::Other(keyval)
        }
        _ => PhysicalKey::Other(keyval),
    }
}

/// Translates an X11/IBus `keyval` into the layout-produced character string, if printable.
pub fn keyval_to_text(keyval: u32) -> Option<String> {
    if is_dead_keyval(keyval) {
        return None;
    }
    let ch = match keyval {
        // Printable ASCII (includes space 0x20).
        0x0020..=0x007e => char::from_u32(keyval),
        // Latin-1 Supplement printable range (excluding C1 controls 0x80..=0x9F).
        0x00a0..=0x00ff => char::from_u32(keyval),
        // Direct Unicode keysyms: 0x0100_0000 | Unicode scalar value.
        0x0100_0020..=0x0110_ffff => {
            let cp = keyval & 0x00ff_ffff;
            char::from_u32(cp).filter(|c| !c.is_control())
        }
        // Numpad printable keysyms.
        KEY_KP_SPACE => Some(' '),
        KEY_KP_MULTIPLY => Some('*'),
        KEY_KP_ADD => Some('+'),
        KEY_KP_SUBTRACT => Some('-'),
        KEY_KP_DECIMAL => Some('.'),
        KEY_KP_DIVIDE => Some('/'),
        KEY_KP_0..=KEY_KP_9 => char::from_u32(u32::from(b'0') + (keyval - KEY_KP_0)),
        KEY_EURO_SIGN => Some('\u{20AC}'),
        _ => None,
    }?;
    Some(ch.to_string())
}

/// Translates an IBus key event into an `akshar-session` [`KeyEvent`].
///
/// `repeat_tracker` is updated for the current input context so auto-repeated
/// key presses receive `repeat = true`.
pub fn translate_key_event(
    keyval: u32,
    keycode: u32,
    state: u32,
    repeat_tracker: &mut RepeatTracker,
) -> KeyEvent {
    let phase = if (state & IBUS_RELEASE_MASK) != 0 {
        KeyPhase::Release
    } else {
        KeyPhase::Press
    };

    let physical = if keycode != 0 {
        map_evdev_keycode(keycode, keyval).unwrap_or(PhysicalKey::Other(keycode))
    } else {
        fallback_physical_from_keyval(keyval)
    };

    let modifiers = map_ibus_modifiers(state);
    let is_dead_key = phase == KeyPhase::Press && is_dead_keyval(keyval);
    let text = if phase == KeyPhase::Press && !is_dead_key {
        keyval_to_text(keyval)
    } else {
        None
    };

    // Only track repeat on non-modifier keys; standalone modifier presses are passed through.
    let repeat = if physical.is_modifier() {
        false
    } else {
        repeat_tracker.observe(physical, phase)
    };

    KeyEvent {
        physical,
        text,
        is_dead_key,
        modifiers,
        repeat,
        phase,
        text_before_caret: None,
        text_after_caret: None,
    }
}
