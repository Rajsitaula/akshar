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

//! Hardware key positions, modifier states, key events, and mode-switch shortcuts.

use std::fmt;

/// Physical key position independent of the user's active OS keyboard layout.
///
/// The 47 alphanumeric and punctuation positions match the standard US-QWERTY
/// main block so direct Nepali layouts (Bakaman, Preeti Half-Shift, Unicode
/// Phonetic, Nepali Alphabet) behave identically on AZERTY, QWERTZ, and other
/// non-US hardware layouts.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum PhysicalKey {
    // Number row (13 keys)
    Backquote,
    Digit1,
    Digit2,
    Digit3,
    Digit4,
    Digit5,
    Digit6,
    Digit7,
    Digit8,
    Digit9,
    Digit0,
    Minus,
    Equal,

    // Top row (13 keys)
    KeyQ,
    KeyW,
    KeyE,
    KeyR,
    KeyT,
    KeyY,
    KeyU,
    KeyI,
    KeyO,
    KeyP,
    BracketLeft,
    BracketRight,
    Backslash,

    // Home row (11 keys)
    KeyA,
    KeyS,
    KeyD,
    KeyF,
    KeyG,
    KeyH,
    KeyJ,
    KeyK,
    KeyL,
    Semicolon,
    Quote,

    // Bottom row (10 keys)
    KeyZ,
    KeyX,
    KeyC,
    KeyV,
    KeyB,
    KeyN,
    KeyM,
    Comma,
    Period,
    Slash,

    // Editing and navigation
    Space,
    Enter,
    Tab,
    Escape,
    Backspace,
    Delete,
    ArrowUp,
    ArrowDown,
    ArrowLeft,
    ArrowRight,
    Home,
    End,
    PageUp,
    PageDown,
    Insert,

    // Numpad
    Numpad0,
    Numpad1,
    Numpad2,
    Numpad3,
    Numpad4,
    Numpad5,
    Numpad6,
    Numpad7,
    Numpad8,
    Numpad9,
    NumpadEnter,
    NumpadDecimal,
    NumpadAdd,
    NumpadSubtract,
    NumpadMultiply,
    NumpadDivide,

    // Modifier keys
    ShiftLeft,
    ShiftRight,
    ControlLeft,
    ControlRight,
    AltLeft,
    AltRight,
    AltGr,
    MetaLeft,
    MetaRight,
    CapsLock,
    NumLock,

    // Function and other keys
    Function(u8),
    Other(u32),
}

impl PhysicalKey {
    /// True if this physical key is a standalone modifier or lock key.
    pub const fn is_modifier(self) -> bool {
        matches!(
            self,
            Self::ShiftLeft
                | Self::ShiftRight
                | Self::ControlLeft
                | Self::ControlRight
                | Self::AltLeft
                | Self::AltRight
                | Self::AltGr
                | Self::MetaLeft
                | Self::MetaRight
                | Self::CapsLock
                | Self::NumLock
        )
    }

    /// True for main Enter or numpad Enter.
    pub const fn is_enter(self) -> bool {
        matches!(self, Self::Enter | Self::NumpadEnter)
    }

    /// Returns the ASCII digit `'0'..='9'` if this is a numpad digit key with Num Lock on.
    pub const fn numpad_digit(self, num_lock: bool) -> Option<char> {
        if !num_lock {
            return None;
        }
        match self {
            Self::Numpad0 => Some('0'),
            Self::Numpad1 => Some('1'),
            Self::Numpad2 => Some('2'),
            Self::Numpad3 => Some('3'),
            Self::Numpad4 => Some('4'),
            Self::Numpad5 => Some('5'),
            Self::Numpad6 => Some('6'),
            Self::Numpad7 => Some('7'),
            Self::Numpad8 => Some('8'),
            Self::Numpad9 => Some('9'),
            _ => None,
        }
    }

    /// Maps one of the 47 physical main-block keys to its US-QWERTY ASCII keycap.
    ///
    /// Caps Lock is deliberately NOT passed here: direct Devanagari layouts select
    /// their alternate layer strictly via Shift, never Caps Lock.
    pub const fn to_us_qwerty(self, shift: bool) -> Option<char> {
        Some(match (self, shift) {
            (Self::Backquote, false) => '`',
            (Self::Backquote, true) => '~',
            (Self::Digit1, false) => '1',
            (Self::Digit1, true) => '!',
            (Self::Digit2, false) => '2',
            (Self::Digit2, true) => '@',
            (Self::Digit3, false) => '3',
            (Self::Digit3, true) => '#',
            (Self::Digit4, false) => '4',
            (Self::Digit4, true) => '$',
            (Self::Digit5, false) => '5',
            (Self::Digit5, true) => '%',
            (Self::Digit6, false) => '6',
            (Self::Digit6, true) => '^',
            (Self::Digit7, false) => '7',
            (Self::Digit7, true) => '&',
            (Self::Digit8, false) => '8',
            (Self::Digit8, true) => '*',
            (Self::Digit9, false) => '9',
            (Self::Digit9, true) => '(',
            (Self::Digit0, false) => '0',
            (Self::Digit0, true) => ')',
            (Self::Minus, false) => '-',
            (Self::Minus, true) => '_',
            (Self::Equal, false) => '=',
            (Self::Equal, true) => '+',

            (Self::KeyQ, false) => 'q',
            (Self::KeyQ, true) => 'Q',
            (Self::KeyW, false) => 'w',
            (Self::KeyW, true) => 'W',
            (Self::KeyE, false) => 'e',
            (Self::KeyE, true) => 'E',
            (Self::KeyR, false) => 'r',
            (Self::KeyR, true) => 'R',
            (Self::KeyT, false) => 't',
            (Self::KeyT, true) => 'T',
            (Self::KeyY, false) => 'y',
            (Self::KeyY, true) => 'Y',
            (Self::KeyU, false) => 'u',
            (Self::KeyU, true) => 'U',
            (Self::KeyI, false) => 'i',
            (Self::KeyI, true) => 'I',
            (Self::KeyO, false) => 'o',
            (Self::KeyO, true) => 'O',
            (Self::KeyP, false) => 'p',
            (Self::KeyP, true) => 'P',
            (Self::BracketLeft, false) => '[',
            (Self::BracketLeft, true) => '{',
            (Self::BracketRight, false) => ']',
            (Self::BracketRight, true) => '}',
            (Self::Backslash, false) => '\\',
            (Self::Backslash, true) => '|',

            (Self::KeyA, false) => 'a',
            (Self::KeyA, true) => 'A',
            (Self::KeyS, false) => 's',
            (Self::KeyS, true) => 'S',
            (Self::KeyD, false) => 'd',
            (Self::KeyD, true) => 'D',
            (Self::KeyF, false) => 'f',
            (Self::KeyF, true) => 'F',
            (Self::KeyG, false) => 'g',
            (Self::KeyG, true) => 'G',
            (Self::KeyH, false) => 'h',
            (Self::KeyH, true) => 'H',
            (Self::KeyJ, false) => 'j',
            (Self::KeyJ, true) => 'J',
            (Self::KeyK, false) => 'k',
            (Self::KeyK, true) => 'K',
            (Self::KeyL, false) => 'l',
            (Self::KeyL, true) => 'L',
            (Self::Semicolon, false) => ';',
            (Self::Semicolon, true) => ':',
            (Self::Quote, false) => '\'',
            (Self::Quote, true) => '"',

            (Self::KeyZ, false) => 'z',
            (Self::KeyZ, true) => 'Z',
            (Self::KeyX, false) => 'x',
            (Self::KeyX, true) => 'X',
            (Self::KeyC, false) => 'c',
            (Self::KeyC, true) => 'C',
            (Self::KeyV, false) => 'v',
            (Self::KeyV, true) => 'V',
            (Self::KeyB, false) => 'b',
            (Self::KeyB, true) => 'B',
            (Self::KeyN, false) => 'n',
            (Self::KeyN, true) => 'N',
            (Self::KeyM, false) => 'm',
            (Self::KeyM, true) => 'M',
            (Self::Comma, false) => ',',
            (Self::Comma, true) => '<',
            (Self::Period, false) => '.',
            (Self::Period, true) => '>',
            (Self::Slash, false) => '/',
            (Self::Slash, true) => '?',

            _ => return None,
        })
    }

    /// Inverse of [`Self::to_us_qwerty`] for US-QWERTY ASCII keycaps (`!`..=`~`).
    /// Returns `(physical_key, shift_required)`.
    pub const fn from_us_qwerty(ch: char) -> Option<(Self, bool)> {
        Some(match ch {
            '`' => (Self::Backquote, false),
            '~' => (Self::Backquote, true),
            '1' => (Self::Digit1, false),
            '!' => (Self::Digit1, true),
            '2' => (Self::Digit2, false),
            '@' => (Self::Digit2, true),
            '3' => (Self::Digit3, false),
            '#' => (Self::Digit3, true),
            '4' => (Self::Digit4, false),
            '$' => (Self::Digit4, true),
            '5' => (Self::Digit5, false),
            '%' => (Self::Digit5, true),
            '6' => (Self::Digit6, false),
            '^' => (Self::Digit6, true),
            '7' => (Self::Digit7, false),
            '&' => (Self::Digit7, true),
            '8' => (Self::Digit8, false),
            '*' => (Self::Digit8, true),
            '9' => (Self::Digit9, false),
            '(' => (Self::Digit9, true),
            '0' => (Self::Digit0, false),
            ')' => (Self::Digit0, true),
            '-' => (Self::Minus, false),
            '_' => (Self::Minus, true),
            '=' => (Self::Equal, false),
            '+' => (Self::Equal, true),

            'q' => (Self::KeyQ, false),
            'Q' => (Self::KeyQ, true),
            'w' => (Self::KeyW, false),
            'W' => (Self::KeyW, true),
            'e' => (Self::KeyE, false),
            'E' => (Self::KeyE, true),
            'r' => (Self::KeyR, false),
            'R' => (Self::KeyR, true),
            't' => (Self::KeyT, false),
            'T' => (Self::KeyT, true),
            'y' => (Self::KeyY, false),
            'Y' => (Self::KeyY, true),
            'u' => (Self::KeyU, false),
            'U' => (Self::KeyU, true),
            'i' => (Self::KeyI, false),
            'I' => (Self::KeyI, true),
            'o' => (Self::KeyO, false),
            'O' => (Self::KeyO, true),
            'p' => (Self::KeyP, false),
            'P' => (Self::KeyP, true),
            '[' => (Self::BracketLeft, false),
            '{' => (Self::BracketLeft, true),
            ']' => (Self::BracketRight, false),
            '}' => (Self::BracketRight, true),
            '\\' => (Self::Backslash, false),
            '|' => (Self::Backslash, true),

            'a' => (Self::KeyA, false),
            'A' => (Self::KeyA, true),
            's' => (Self::KeyS, false),
            'S' => (Self::KeyS, true),
            'd' => (Self::KeyD, false),
            'D' => (Self::KeyD, true),
            'f' => (Self::KeyF, false),
            'F' => (Self::KeyF, true),
            'g' => (Self::KeyG, false),
            'G' => (Self::KeyG, true),
            'h' => (Self::KeyH, false),
            'H' => (Self::KeyH, true),
            'j' => (Self::KeyJ, false),
            'J' => (Self::KeyJ, true),
            'k' => (Self::KeyK, false),
            'K' => (Self::KeyK, true),
            'l' => (Self::KeyL, false),
            'L' => (Self::KeyL, true),
            ';' => (Self::Semicolon, false),
            ':' => (Self::Semicolon, true),
            '\'' => (Self::Quote, false),
            '"' => (Self::Quote, true),

            'z' => (Self::KeyZ, false),
            'Z' => (Self::KeyZ, true),
            'x' => (Self::KeyX, false),
            'X' => (Self::KeyX, true),
            'c' => (Self::KeyC, false),
            'C' => (Self::KeyC, true),
            'v' => (Self::KeyV, false),
            'V' => (Self::KeyV, true),
            'b' => (Self::KeyB, false),
            'B' => (Self::KeyB, true),
            'n' => (Self::KeyN, false),
            'N' => (Self::KeyN, true),
            'm' => (Self::KeyM, false),
            'M' => (Self::KeyM, true),
            ',' => (Self::Comma, false),
            '<' => (Self::Comma, true),
            '.' => (Self::Period, false),
            '>' => (Self::Period, true),
            '/' => (Self::Slash, false),
            '?' => (Self::Slash, true),

            _ => return None,
        })
    }
}

/// Active keyboard modifier and lock flags for a key event.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub struct Modifiers {
    pub shift: bool,
    pub ctrl: bool,
    pub alt: bool,
    pub meta: bool,
    /// Third-level shift (AltGr on European layouts). Never treated as Ctrl+Alt.
    pub alt_gr: bool,
    pub caps_lock: bool,
    pub num_lock: bool,
}

impl Modifiers {
    pub const NONE: Self = Self {
        shift: false,
        ctrl: false,
        alt: false,
        meta: false,
        alt_gr: false,
        caps_lock: false,
        num_lock: false,
    };

    pub const SHIFT: Self = Self {
        shift: true,
        ..Self::NONE
    };
    pub const CTRL_ALT: Self = Self {
        ctrl: true,
        alt: true,
        ..Self::NONE
    };

    pub const CTRL: Self = Self {
        ctrl: true,
        ..Self::NONE
    };

    pub const ALT: Self = Self {
        alt: true,
        ..Self::NONE
    };

    pub const META: Self = Self {
        meta: true,
        ..Self::NONE
    };

    pub const ALT_GR: Self = Self {
        alt_gr: true,
        ..Self::NONE
    };

    pub const CTRL_SHIFT: Self = Self {
        ctrl: true,
        shift: true,
        ..Self::NONE
    };

    /// Returns `true` when Ctrl, Alt, or Meta (Cmd/Win) is active as a shortcut.
    ///
    /// AltGr is explicitly distinguished from Ctrl+Alt: even if a Windows host sets
    /// `ctrl` and `alt` alongside `alt_gr`, this returns `false` unless `meta` is also held.
    pub const fn has_shortcut(self) -> bool {
        if self.alt_gr {
            self.meta
        } else {
            self.ctrl || self.alt || self.meta
        }
    }

    /// Shortcut modifier tuple `(ctrl, alt, shift, meta)` ignoring locks and AltGr.
    pub(crate) const fn shortcut_mask(self) -> (bool, bool, bool, bool) {
        if self.alt_gr {
            (false, false, self.shift, self.meta)
        } else {
            (self.ctrl, self.alt, self.shift, self.meta)
        }
    }
}

/// Press or release phase of a key event.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum KeyPhase {
    Press,
    Release,
}

/// A single platform-independent key event delivered by a desktop host.
///
/// `Debug` output intentionally redacts `text`, `text_before_caret`, and
/// `text_after_caret` so typed content is never exposed in diagnostics.
#[derive(Clone, PartialEq, Eq)]
pub struct KeyEvent {
    /// Physical key position (hardware scan/usage code).
    pub physical: PhysicalKey,
    /// Character(s) produced by the user's own OS keyboard layout, if any.
    pub text: Option<String>,
    /// True when the OS layout considers this key a dead-key accent prefix.
    pub is_dead_key: bool,
    /// Active modifier and lock flags.
    pub modifiers: Modifiers,
    /// True when this press comes from OS key auto-repeat.
    pub repeat: bool,
    /// Press or release.
    pub phase: KeyPhase,
    /// Optional surrounding text immediately before the caret, when the host can read it.
    pub text_before_caret: Option<String>,
    /// Optional surrounding text immediately after the caret (for Smart Phrase mid-word guard).
    pub text_after_caret: Option<String>,
}

impl KeyEvent {
    /// Builds a simple non-repeat key press with optional layout text and modifiers.
    pub fn press(physical: PhysicalKey, text: Option<&str>, modifiers: Modifiers) -> Self {
        Self {
            physical,
            text: text.map(str::to_owned),
            is_dead_key: false,
            modifiers,
            repeat: false,
            phase: KeyPhase::Press,
            text_before_caret: None,
            text_after_caret: None,
        }
    }

    /// Builds a key release event.
    pub fn release(physical: PhysicalKey, modifiers: Modifiers) -> Self {
        Self {
            physical,
            text: None,
            is_dead_key: false,
            modifiers,
            repeat: false,
            phase: KeyPhase::Release,
            text_before_caret: None,
            text_after_caret: None,
        }
    }

    /// Marks this event as a dead-key press.
    pub fn dead_key(physical: PhysicalKey, modifiers: Modifiers) -> Self {
        Self {
            physical,
            text: None,
            is_dead_key: true,
            modifiers,
            repeat: false,
            phase: KeyPhase::Press,
            text_before_caret: None,
            text_after_caret: None,
        }
    }

    /// Sets the repeat flag.
    pub const fn with_repeat(mut self, repeat: bool) -> Self {
        self.repeat = repeat;
        self
    }

    /// Attaches host-reported surrounding text before and after the caret.
    pub fn with_surrounding(mut self, before: Option<&str>, after: Option<&str>) -> Self {
        self.text_before_caret = before.map(str::to_owned);
        self.text_after_caret = after.map(str::to_owned);
        self
    }
}

impl fmt::Debug for KeyEvent {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("KeyEvent")
            .field("physical", &self.physical)
            .field("text_len", &self.text.as_ref().map(String::len))
            .field("is_dead_key", &self.is_dead_key)
            .field("modifiers", &self.modifiers)
            .field("repeat", &self.repeat)
            .field("phase", &self.phase)
            .field(
                "text_before_len",
                &self.text_before_caret.as_ref().map(String::len),
            )
            .field(
                "text_after_len",
                &self.text_after_caret.as_ref().map(String::len),
            )
            .finish()
    }
}

/// Configurable shortcut for switching between Nepali and English modes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct Shortcut {
    pub key: PhysicalKey,
    pub ctrl: bool,
    pub alt: bool,
    pub shift: bool,
    pub meta: bool,
}

impl Shortcut {
    /// Default Windows mode-switch shortcut: `Alt+\`` (Backquote).
    pub const DEFAULT_WINDOWS_MODE_SWITCH: Self = Self {
        key: PhysicalKey::Backquote,
        ctrl: false,
        alt: true,
        shift: false,
        meta: false,
    };

    /// Default macOS mode-switch shortcut: `Ctrl+Shift+;` (Semicolon).
    pub const DEFAULT_MACOS_MODE_SWITCH: Self = Self {
        key: PhysicalKey::Semicolon,
        ctrl: true,
        alt: false,
        shift: true,
        meta: false,
    };

    /// Default Linux mode-switch shortcut: `Ctrl+Alt+Space`.
    pub const DEFAULT_LINUX_MODE_SWITCH: Self = Self {
        key: PhysicalKey::Space,
        ctrl: true,
        alt: true,
        shift: false,
        meta: false,
    };

    /// Default mode-switch shortcut for the current OS target:
    /// Windows `Alt+\``, macOS `Ctrl+Shift+;`, Linux `Ctrl+Alt+Space`.
    #[cfg(target_os = "windows")]
    pub const DEFAULT_MODE_SWITCH: Self = Self::DEFAULT_WINDOWS_MODE_SWITCH;

    /// Default mode-switch shortcut for the current OS target:
    /// Windows `Alt+\``, macOS `Ctrl+Shift+;`, Linux `Ctrl+Alt+Space`.
    #[cfg(target_os = "macos")]
    pub const DEFAULT_MODE_SWITCH: Self = Self::DEFAULT_MACOS_MODE_SWITCH;

    /// Default mode-switch shortcut for the current OS target:
    /// Windows `Alt+\``, macOS `Ctrl+Shift+;`, Linux `Ctrl+Alt+Space`.
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    pub const DEFAULT_MODE_SWITCH: Self = Self::DEFAULT_LINUX_MODE_SWITCH;

    /// Constructs a shortcut if it is valid and not owned by the OS or standard apps.
    pub const fn validated(
        key: PhysicalKey,
        ctrl: bool,
        alt: bool,
        shift: bool,
        meta: bool,
    ) -> Option<Self> {
        let candidate = Self {
            key,
            ctrl,
            alt,
            shift,
            meta,
        };
        if candidate.is_allowed_for_mode_switch() {
            Some(candidate)
        } else {
            None
        }
    }

    /// Returns `true` if this shortcut is owned by Windows, macOS, Linux desktops,
    /// or universal editing commands and must never be claimed as Akshar's toggle.
    pub const fn is_reserved_system_shortcut(self) -> bool {
        if self.key.is_modifier() {
            return true;
        }
        // Require at least one non-Shift modifier so plain/shifted typing keys are never hijacked.
        if !self.ctrl && !self.alt && !self.meta {
            return true;
        }
        // OS window/input-source switchers and lock/quit chords:
        // Win/Cmd+Space, Ctrl+Space (macOS/IBus/IDEs), Alt+Tab, Cmd+Tab, Win+Tab,
        // Alt+F4, Alt+Space, Alt+Escape, Ctrl+Alt+Delete, Ctrl+Shift+Escape,
        // Win+L/D/E/R, Cmd+Q/H/M/W.
        match (self.ctrl, self.alt, self.shift, self.meta, self.key) {
            // System input-source and spotlight switchers
            (false, false, _, true, PhysicalKey::Space) => true,
            (true, false, false, false, PhysicalKey::Space) => true,
            // Window switching and system menus
            (false, true, _, false, PhysicalKey::Tab) => true,
            (false, false, _, true, PhysicalKey::Tab) => true,
            (false, true, false, false, PhysicalKey::Function(4)) => true,
            (false, true, false, false, PhysicalKey::Space) => true,
            (false, true, false, false, PhysicalKey::Escape) => true,
            (true, true, false, false, PhysicalKey::Delete) => true,
            (true, false, true, false, PhysicalKey::Escape) => true,
            // OS shell shortcuts (Win+L/D/E/R, Cmd+Q/H/M/W)
            (
                false,
                false,
                false,
                true,
                PhysicalKey::KeyL
                | PhysicalKey::KeyD
                | PhysicalKey::KeyE
                | PhysicalKey::KeyR
                | PhysicalKey::KeyQ
                | PhysicalKey::KeyH
                | PhysicalKey::KeyM
                | PhysicalKey::KeyW,
            ) => true,
            // Universal single-modifier editing commands (Ctrl or Cmd + C/V/X/Z/Y/A/S/W/Q)
            (
                true,
                false,
                false,
                false,
                PhysicalKey::KeyC
                | PhysicalKey::KeyV
                | PhysicalKey::KeyX
                | PhysicalKey::KeyZ
                | PhysicalKey::KeyY
                | PhysicalKey::KeyA
                | PhysicalKey::KeyS
                | PhysicalKey::KeyW
                | PhysicalKey::KeyQ,
            )
            | (
                false,
                false,
                false,
                true,
                PhysicalKey::KeyC
                | PhysicalKey::KeyV
                | PhysicalKey::KeyX
                | PhysicalKey::KeyZ
                | PhysicalKey::KeyY
                | PhysicalKey::KeyA
                | PhysicalKey::KeyS,
            ) => true,
            _ => false,
        }
    }

    /// Returns `true` when this shortcut may be used to toggle Nepali and English.
    pub const fn is_allowed_for_mode_switch(self) -> bool {
        !self.is_reserved_system_shortcut()
    }

    /// Returns `true` when `event` matches this allowed shortcut.
    pub const fn matches(self, physical: PhysicalKey, modifiers: Modifiers) -> bool {
        if self.is_reserved_system_shortcut() {
            return false;
        }
        if !matches_physical(self.key, physical) {
            return false;
        }
        let (c, a, s, m) = modifiers.shortcut_mask();
        c == self.ctrl && a == self.alt && s == self.shift && m == self.meta
    }
}

const fn matches_physical(a: PhysicalKey, b: PhysicalKey) -> bool {
    match (a, b) {
        (PhysicalKey::Function(x), PhysicalKey::Function(y)) => x == y,
        (PhysicalKey::Other(x), PhysicalKey::Other(y)) => x == y,
        _ => {
            // Structural equality for unit variants without needing const PartialEq.
            matches!(
                (a, b),
                (PhysicalKey::Backquote, PhysicalKey::Backquote)
                    | (PhysicalKey::Digit1, PhysicalKey::Digit1)
                    | (PhysicalKey::Digit2, PhysicalKey::Digit2)
                    | (PhysicalKey::Digit3, PhysicalKey::Digit3)
                    | (PhysicalKey::Digit4, PhysicalKey::Digit4)
                    | (PhysicalKey::Digit5, PhysicalKey::Digit5)
                    | (PhysicalKey::Digit6, PhysicalKey::Digit6)
                    | (PhysicalKey::Digit7, PhysicalKey::Digit7)
                    | (PhysicalKey::Digit8, PhysicalKey::Digit8)
                    | (PhysicalKey::Digit9, PhysicalKey::Digit9)
                    | (PhysicalKey::Digit0, PhysicalKey::Digit0)
                    | (PhysicalKey::Minus, PhysicalKey::Minus)
                    | (PhysicalKey::Equal, PhysicalKey::Equal)
                    | (PhysicalKey::KeyQ, PhysicalKey::KeyQ)
                    | (PhysicalKey::KeyW, PhysicalKey::KeyW)
                    | (PhysicalKey::KeyE, PhysicalKey::KeyE)
                    | (PhysicalKey::KeyR, PhysicalKey::KeyR)
                    | (PhysicalKey::KeyT, PhysicalKey::KeyT)
                    | (PhysicalKey::KeyY, PhysicalKey::KeyY)
                    | (PhysicalKey::KeyU, PhysicalKey::KeyU)
                    | (PhysicalKey::KeyI, PhysicalKey::KeyI)
                    | (PhysicalKey::KeyO, PhysicalKey::KeyO)
                    | (PhysicalKey::KeyP, PhysicalKey::KeyP)
                    | (PhysicalKey::BracketLeft, PhysicalKey::BracketLeft)
                    | (PhysicalKey::BracketRight, PhysicalKey::BracketRight)
                    | (PhysicalKey::Backslash, PhysicalKey::Backslash)
                    | (PhysicalKey::KeyA, PhysicalKey::KeyA)
                    | (PhysicalKey::KeyS, PhysicalKey::KeyS)
                    | (PhysicalKey::KeyD, PhysicalKey::KeyD)
                    | (PhysicalKey::KeyF, PhysicalKey::KeyF)
                    | (PhysicalKey::KeyG, PhysicalKey::KeyG)
                    | (PhysicalKey::KeyH, PhysicalKey::KeyH)
                    | (PhysicalKey::KeyJ, PhysicalKey::KeyJ)
                    | (PhysicalKey::KeyK, PhysicalKey::KeyK)
                    | (PhysicalKey::KeyL, PhysicalKey::KeyL)
                    | (PhysicalKey::Semicolon, PhysicalKey::Semicolon)
                    | (PhysicalKey::Quote, PhysicalKey::Quote)
                    | (PhysicalKey::KeyZ, PhysicalKey::KeyZ)
                    | (PhysicalKey::KeyX, PhysicalKey::KeyX)
                    | (PhysicalKey::KeyC, PhysicalKey::KeyC)
                    | (PhysicalKey::KeyV, PhysicalKey::KeyV)
                    | (PhysicalKey::KeyB, PhysicalKey::KeyB)
                    | (PhysicalKey::KeyN, PhysicalKey::KeyN)
                    | (PhysicalKey::KeyM, PhysicalKey::KeyM)
                    | (PhysicalKey::Comma, PhysicalKey::Comma)
                    | (PhysicalKey::Period, PhysicalKey::Period)
                    | (PhysicalKey::Slash, PhysicalKey::Slash)
                    | (PhysicalKey::Space, PhysicalKey::Space)
                    | (PhysicalKey::Enter, PhysicalKey::Enter)
                    | (PhysicalKey::Tab, PhysicalKey::Tab)
                    | (PhysicalKey::Escape, PhysicalKey::Escape)
                    | (PhysicalKey::Backspace, PhysicalKey::Backspace)
                    | (PhysicalKey::Delete, PhysicalKey::Delete)
                    | (PhysicalKey::ArrowUp, PhysicalKey::ArrowUp)
                    | (PhysicalKey::ArrowDown, PhysicalKey::ArrowDown)
                    | (PhysicalKey::ArrowLeft, PhysicalKey::ArrowLeft)
                    | (PhysicalKey::ArrowRight, PhysicalKey::ArrowRight)
                    | (PhysicalKey::Home, PhysicalKey::Home)
                    | (PhysicalKey::End, PhysicalKey::End)
                    | (PhysicalKey::PageUp, PhysicalKey::PageUp)
                    | (PhysicalKey::PageDown, PhysicalKey::PageDown)
                    | (PhysicalKey::Insert, PhysicalKey::Insert)
                    | (PhysicalKey::Numpad0, PhysicalKey::Numpad0)
                    | (PhysicalKey::Numpad1, PhysicalKey::Numpad1)
                    | (PhysicalKey::Numpad2, PhysicalKey::Numpad2)
                    | (PhysicalKey::Numpad3, PhysicalKey::Numpad3)
                    | (PhysicalKey::Numpad4, PhysicalKey::Numpad4)
                    | (PhysicalKey::Numpad5, PhysicalKey::Numpad5)
                    | (PhysicalKey::Numpad6, PhysicalKey::Numpad6)
                    | (PhysicalKey::Numpad7, PhysicalKey::Numpad7)
                    | (PhysicalKey::Numpad8, PhysicalKey::Numpad8)
                    | (PhysicalKey::Numpad9, PhysicalKey::Numpad9)
                    | (PhysicalKey::NumpadEnter, PhysicalKey::NumpadEnter)
                    | (PhysicalKey::NumpadDecimal, PhysicalKey::NumpadDecimal)
                    | (PhysicalKey::NumpadAdd, PhysicalKey::NumpadAdd)
                    | (PhysicalKey::NumpadSubtract, PhysicalKey::NumpadSubtract)
                    | (PhysicalKey::NumpadMultiply, PhysicalKey::NumpadMultiply)
                    | (PhysicalKey::NumpadDivide, PhysicalKey::NumpadDivide)
            )
        }
    }
}
