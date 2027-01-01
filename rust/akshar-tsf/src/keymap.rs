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

//! Pure Windows keyboard mapping: scan codes -> `ProtoPhysicalKey`,
//! `ToUnicodeEx` output -> text/dead-key without disturbing keyboard state,
//! AltGr vs Ctrl+Alt disambiguation, Caps Lock, repeat, injected keys, and
//! `TF_PRESERVEDKEY` conversion.

use akshar_win_proto::{
    ProtoKeyEvent, ProtoKeyPhase, ProtoModifiers, ProtoPhysicalKey, ProtoShortcut, NEPALI_LANG_ID,
};

// Standard Win32 virtual key constants (WinUser.h).
pub const VK_BACK: u32 = 0x08;
pub const VK_TAB: u32 = 0x09;
pub const VK_RETURN: u32 = 0x0D;
pub const VK_SHIFT: u32 = 0x10;
pub const VK_CONTROL: u32 = 0x11;
pub const VK_MENU: u32 = 0x12;
pub const VK_CAPITAL: u32 = 0x14;
pub const VK_ESCAPE: u32 = 0x1B;
pub const VK_SPACE: u32 = 0x20;
pub const VK_PRIOR: u32 = 0x21;
pub const VK_NEXT: u32 = 0x22;
pub const VK_END: u32 = 0x23;
pub const VK_HOME: u32 = 0x24;
pub const VK_LEFT: u32 = 0x25;
pub const VK_UP: u32 = 0x26;
pub const VK_RIGHT: u32 = 0x27;
pub const VK_DOWN: u32 = 0x28;
pub const VK_INSERT: u32 = 0x2D;
pub const VK_DELETE: u32 = 0x2E;
pub const VK_LWIN: u32 = 0x5B;
pub const VK_RWIN: u32 = 0x5C;
pub const VK_NUMPAD0: u32 = 0x60;
pub const VK_NUMPAD9: u32 = 0x69;
pub const VK_MULTIPLY: u32 = 0x6A;
pub const VK_ADD: u32 = 0x6B;
pub const VK_SUBTRACT: u32 = 0x6D;
pub const VK_DECIMAL: u32 = 0x6E;
pub const VK_DIVIDE: u32 = 0x6F;
pub const VK_F1: u32 = 0x70;
pub const VK_F24: u32 = 0x87;
pub const VK_NUMLOCK: u32 = 0x90;
pub const VK_LSHIFT: u32 = 0xA0;
pub const VK_RSHIFT: u32 = 0xA1;
pub const VK_LCONTROL: u32 = 0xA2;
pub const VK_RCONTROL: u32 = 0xA3;
pub const VK_LMENU: u32 = 0xA4;
pub const VK_RMENU: u32 = 0xA5;
pub const VK_OEM_1: u32 = 0xBA;
pub const VK_OEM_PLUS: u32 = 0xBB;
pub const VK_OEM_COMMA: u32 = 0xBC;
pub const VK_OEM_MINUS: u32 = 0xBD;
pub const VK_OEM_PERIOD: u32 = 0xBE;
pub const VK_OEM_2: u32 = 0xBF;
pub const VK_OEM_3: u32 = 0xC0;
pub const VK_OEM_4: u32 = 0xDB;
pub const VK_OEM_5: u32 = 0xDC;
pub const VK_OEM_6: u32 = 0xDD;
pub const VK_OEM_7: u32 = 0xDE;
pub const VK_PROCESSKEY: u32 = 0xE5;
pub const VK_PACKET: u32 = 0xE7;

// TSF modifier bitflags (`TF_MOD_*` from msctf.h).
pub const TF_MOD_ALT: u32 = 0x0001;
pub const TF_MOD_CONTROL: u32 = 0x0002;
pub const TF_MOD_SHIFT: u32 = 0x0004;

/// `ToUnicodeEx` flag bit 2 (Windows 10 1607+): do not modify kernel keyboard state / dead keys.
pub const TO_UNICODE_NO_STATE_CHANGE: u32 = 0x0004;

/// Decoded fields extracted from a Win32 `WM_KEYDOWN` / `WM_KEYUP` `lParam`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct WinKeyLParam {
    pub repeat_count: u16,
    pub scan_code: u8,
    pub extended: bool,
    pub previous_down: bool,
    pub transition_up: bool,
}

impl WinKeyLParam {
    /// Decodes Win32 `lParam` bits cleanly on both 32-bit and 64-bit targets.
    pub const fn decode(lparam: isize) -> Self {
        let bits = lparam as usize;
        Self {
            repeat_count: (bits & 0xFFFF) as u16,
            scan_code: ((bits >> 16) & 0xFF) as u8,
            extended: (bits & (1 << 24)) != 0,
            previous_down: (bits & (1 << 30)) != 0,
            transition_up: (bits & (1 << 31)) != 0,
        }
    }

    /// Encodes fields back into a Win32 `lParam` (useful in tests).
    pub const fn encode(self) -> isize {
        let mut bits = self.repeat_count as usize;
        bits |= (self.scan_code as usize) << 16;
        if self.extended {
            bits |= 1 << 24;
        }
        if self.previous_down {
            bits |= 1 << 30;
        }
        if self.transition_up {
            bits |= 1 << 31;
        }
        bits as isize
    }
}

/// Returns `true` if this key event is an injected/synthetic Unicode packet or
/// IME-processed virtual key that Akshar must pass through untouched.
pub const fn is_injected_or_packet_key(vk: u32, scan_code: u8, extra_info: usize) -> bool {
    if vk == VK_PACKET || vk == VK_PROCESSKEY {
        return true;
    }
    // Windows Touch Keyboard and SendInput markers use 0xFF515700 prefix in GetMessageExtraInfo.
    const MI_WP_SIGNATURE: usize = 0xFF51_5700;
    const SIGNATURE_MASK: usize = 0xFFFF_FF00;
    (extra_info & SIGNATURE_MASK) == MI_WP_SIGNATURE && scan_code == 0
}

/// Returns `true` when the active Win32 keyboard layout `hkl` is the built-in
/// Windows Devanagari / Nepali layout (`LANGID = 0x0461`), whose `ToUnicodeEx`
/// output would already be Devanagari rather than Latin Romanized keycaps.
pub const fn is_nepali_hkl(hkl_raw: usize) -> bool {
    ((hkl_raw & 0xFFFF) as u16) == NEPALI_LANG_ID
}

/// Maps a Windows Set-1 hardware `scan_code` + `extended` flag to [`ProtoPhysicalKey`].
pub const fn map_windows_scancode(
    scan_code: u8,
    extended: bool,
    altgr_layout: bool,
) -> Option<ProtoPhysicalKey> {
    if extended {
        return Some(match scan_code {
            0x1C => ProtoPhysicalKey::NumpadEnter,
            0x1D => ProtoPhysicalKey::ControlRight,
            0x35 => ProtoPhysicalKey::NumpadDivide,
            0x38 => {
                if altgr_layout {
                    ProtoPhysicalKey::AltGr
                } else {
                    ProtoPhysicalKey::AltRight
                }
            }
            0x47 => ProtoPhysicalKey::Home,
            0x48 => ProtoPhysicalKey::ArrowUp,
            0x49 => ProtoPhysicalKey::PageUp,
            0x4B => ProtoPhysicalKey::ArrowLeft,
            0x4D => ProtoPhysicalKey::ArrowRight,
            0x4F => ProtoPhysicalKey::End,
            0x50 => ProtoPhysicalKey::ArrowDown,
            0x51 => ProtoPhysicalKey::PageDown,
            0x52 => ProtoPhysicalKey::Insert,
            0x53 => ProtoPhysicalKey::Delete,
            0x5B => ProtoPhysicalKey::MetaLeft,
            0x5C => ProtoPhysicalKey::MetaRight,
            _ => return None,
        });
    }

    Some(match scan_code {
        // Number row
        0x29 => ProtoPhysicalKey::Backquote,
        0x02 => ProtoPhysicalKey::Digit1,
        0x03 => ProtoPhysicalKey::Digit2,
        0x04 => ProtoPhysicalKey::Digit3,
        0x05 => ProtoPhysicalKey::Digit4,
        0x06 => ProtoPhysicalKey::Digit5,
        0x07 => ProtoPhysicalKey::Digit6,
        0x08 => ProtoPhysicalKey::Digit7,
        0x09 => ProtoPhysicalKey::Digit8,
        0x0A => ProtoPhysicalKey::Digit9,
        0x0B => ProtoPhysicalKey::Digit0,
        0x0C => ProtoPhysicalKey::Minus,
        0x0D => ProtoPhysicalKey::Equal,

        // Top row
        0x10 => ProtoPhysicalKey::KeyQ,
        0x11 => ProtoPhysicalKey::KeyW,
        0x12 => ProtoPhysicalKey::KeyE,
        0x13 => ProtoPhysicalKey::KeyR,
        0x14 => ProtoPhysicalKey::KeyT,
        0x15 => ProtoPhysicalKey::KeyY,
        0x16 => ProtoPhysicalKey::KeyU,
        0x17 => ProtoPhysicalKey::KeyI,
        0x18 => ProtoPhysicalKey::KeyO,
        0x19 => ProtoPhysicalKey::KeyP,
        0x1A => ProtoPhysicalKey::BracketLeft,
        0x1B => ProtoPhysicalKey::BracketRight,
        0x2B => ProtoPhysicalKey::Backslash,

        // Home row
        0x1E => ProtoPhysicalKey::KeyA,
        0x1F => ProtoPhysicalKey::KeyS,
        0x20 => ProtoPhysicalKey::KeyD,
        0x21 => ProtoPhysicalKey::KeyF,
        0x22 => ProtoPhysicalKey::KeyG,
        0x23 => ProtoPhysicalKey::KeyH,
        0x24 => ProtoPhysicalKey::KeyJ,
        0x25 => ProtoPhysicalKey::KeyK,
        0x26 => ProtoPhysicalKey::KeyL,
        0x27 => ProtoPhysicalKey::Semicolon,
        0x28 => ProtoPhysicalKey::Quote,

        // Bottom row
        0x2C => ProtoPhysicalKey::KeyZ,
        0x2D => ProtoPhysicalKey::KeyX,
        0x2E => ProtoPhysicalKey::KeyC,
        0x2F => ProtoPhysicalKey::KeyV,
        0x30 => ProtoPhysicalKey::KeyB,
        0x31 => ProtoPhysicalKey::KeyN,
        0x32 => ProtoPhysicalKey::KeyM,
        0x33 => ProtoPhysicalKey::Comma,
        0x34 => ProtoPhysicalKey::Period,
        0x35 => ProtoPhysicalKey::Slash,

        // Editing / whitespace
        0x01 => ProtoPhysicalKey::Escape,
        0x0E => ProtoPhysicalKey::Backspace,
        0x0F => ProtoPhysicalKey::Tab,
        0x1C => ProtoPhysicalKey::Enter,
        0x39 => ProtoPhysicalKey::Space,

        // Modifiers and locks
        0x2A => ProtoPhysicalKey::ShiftLeft,
        0x36 => ProtoPhysicalKey::ShiftRight,
        0x1D => ProtoPhysicalKey::ControlLeft,
        0x38 => ProtoPhysicalKey::AltLeft,
        0x3A => ProtoPhysicalKey::CapsLock,
        0x45 => ProtoPhysicalKey::NumLock,

        // Numpad
        0x52 => ProtoPhysicalKey::Numpad0,
        0x4F => ProtoPhysicalKey::Numpad1,
        0x50 => ProtoPhysicalKey::Numpad2,
        0x51 => ProtoPhysicalKey::Numpad3,
        0x4B => ProtoPhysicalKey::Numpad4,
        0x4C => ProtoPhysicalKey::Numpad5,
        0x4D => ProtoPhysicalKey::Numpad6,
        0x47 => ProtoPhysicalKey::Numpad7,
        0x48 => ProtoPhysicalKey::Numpad8,
        0x49 => ProtoPhysicalKey::Numpad9,
        0x53 => ProtoPhysicalKey::NumpadDecimal,
        0x4E => ProtoPhysicalKey::NumpadAdd,
        0x4A => ProtoPhysicalKey::NumpadSubtract,
        0x37 => ProtoPhysicalKey::NumpadMultiply,

        // Function keys F1..F12
        0x3B => ProtoPhysicalKey::Function(1),
        0x3C => ProtoPhysicalKey::Function(2),
        0x3D => ProtoPhysicalKey::Function(3),
        0x3E => ProtoPhysicalKey::Function(4),
        0x3F => ProtoPhysicalKey::Function(5),
        0x40 => ProtoPhysicalKey::Function(6),
        0x41 => ProtoPhysicalKey::Function(7),
        0x42 => ProtoPhysicalKey::Function(8),
        0x43 => ProtoPhysicalKey::Function(9),
        0x44 => ProtoPhysicalKey::Function(10),
        0x57 => ProtoPhysicalKey::Function(11),
        0x58 => ProtoPhysicalKey::Function(12),

        _ => return None,
    })
}

/// Fallback mapping from Win32 virtual key (`wParam`) when `scan_code == 0` (synthetic input).
pub const fn fallback_physical_from_vk(vk: u32, extended: bool) -> ProtoPhysicalKey {
    match vk {
        VK_SPACE => ProtoPhysicalKey::Space,
        VK_RETURN => {
            if extended {
                ProtoPhysicalKey::NumpadEnter
            } else {
                ProtoPhysicalKey::Enter
            }
        }
        VK_TAB => ProtoPhysicalKey::Tab,
        VK_ESCAPE => ProtoPhysicalKey::Escape,
        VK_BACK => ProtoPhysicalKey::Backspace,
        VK_DELETE => ProtoPhysicalKey::Delete,
        VK_INSERT => ProtoPhysicalKey::Insert,
        VK_HOME => ProtoPhysicalKey::Home,
        VK_END => ProtoPhysicalKey::End,
        VK_PRIOR => ProtoPhysicalKey::PageUp,
        VK_NEXT => ProtoPhysicalKey::PageDown,
        VK_UP => ProtoPhysicalKey::ArrowUp,
        VK_DOWN => ProtoPhysicalKey::ArrowDown,
        VK_LEFT => ProtoPhysicalKey::ArrowLeft,
        VK_RIGHT => ProtoPhysicalKey::ArrowRight,
        VK_LSHIFT | VK_SHIFT => ProtoPhysicalKey::ShiftLeft,
        VK_RSHIFT => ProtoPhysicalKey::ShiftRight,
        VK_LCONTROL | VK_CONTROL => ProtoPhysicalKey::ControlLeft,
        VK_RCONTROL => ProtoPhysicalKey::ControlRight,
        VK_LMENU | VK_MENU => ProtoPhysicalKey::AltLeft,
        VK_RMENU => ProtoPhysicalKey::AltRight,
        VK_LWIN => ProtoPhysicalKey::MetaLeft,
        VK_RWIN => ProtoPhysicalKey::MetaRight,
        VK_CAPITAL => ProtoPhysicalKey::CapsLock,
        VK_NUMLOCK => ProtoPhysicalKey::NumLock,
        VK_OEM_3 => ProtoPhysicalKey::Backquote,
        VK_OEM_MINUS => ProtoPhysicalKey::Minus,
        VK_OEM_PLUS => ProtoPhysicalKey::Equal,
        VK_OEM_4 => ProtoPhysicalKey::BracketLeft,
        VK_OEM_6 => ProtoPhysicalKey::BracketRight,
        VK_OEM_5 => ProtoPhysicalKey::Backslash,
        VK_OEM_1 => ProtoPhysicalKey::Semicolon,
        VK_OEM_7 => ProtoPhysicalKey::Quote,
        VK_OEM_COMMA => ProtoPhysicalKey::Comma,
        VK_OEM_PERIOD => ProtoPhysicalKey::Period,
        VK_OEM_2 => ProtoPhysicalKey::Slash,
        0x30 => ProtoPhysicalKey::Digit0,
        0x31 => ProtoPhysicalKey::Digit1,
        0x32 => ProtoPhysicalKey::Digit2,
        0x33 => ProtoPhysicalKey::Digit3,
        0x34 => ProtoPhysicalKey::Digit4,
        0x35 => ProtoPhysicalKey::Digit5,
        0x36 => ProtoPhysicalKey::Digit6,
        0x37 => ProtoPhysicalKey::Digit7,
        0x38 => ProtoPhysicalKey::Digit8,
        0x39 => ProtoPhysicalKey::Digit9,
        0x41 => ProtoPhysicalKey::KeyA,
        0x42 => ProtoPhysicalKey::KeyB,
        0x43 => ProtoPhysicalKey::KeyC,
        0x44 => ProtoPhysicalKey::KeyD,
        0x45 => ProtoPhysicalKey::KeyE,
        0x46 => ProtoPhysicalKey::KeyF,
        0x47 => ProtoPhysicalKey::KeyG,
        0x48 => ProtoPhysicalKey::KeyH,
        0x49 => ProtoPhysicalKey::KeyI,
        0x4A => ProtoPhysicalKey::KeyJ,
        0x4B => ProtoPhysicalKey::KeyK,
        0x4C => ProtoPhysicalKey::KeyL,
        0x4D => ProtoPhysicalKey::KeyM,
        0x4E => ProtoPhysicalKey::KeyN,
        0x4F => ProtoPhysicalKey::KeyO,
        0x50 => ProtoPhysicalKey::KeyP,
        0x51 => ProtoPhysicalKey::KeyQ,
        0x52 => ProtoPhysicalKey::KeyR,
        0x53 => ProtoPhysicalKey::KeyS,
        0x54 => ProtoPhysicalKey::KeyT,
        0x55 => ProtoPhysicalKey::KeyU,
        0x56 => ProtoPhysicalKey::KeyV,
        0x57 => ProtoPhysicalKey::KeyW,
        0x58 => ProtoPhysicalKey::KeyX,
        0x59 => ProtoPhysicalKey::KeyY,
        0x5A => ProtoPhysicalKey::KeyZ,
        VK_NUMPAD0 => ProtoPhysicalKey::Numpad0,
        0x61 => ProtoPhysicalKey::Numpad1,
        0x62 => ProtoPhysicalKey::Numpad2,
        0x63 => ProtoPhysicalKey::Numpad3,
        0x64 => ProtoPhysicalKey::Numpad4,
        0x65 => ProtoPhysicalKey::Numpad5,
        0x66 => ProtoPhysicalKey::Numpad6,
        0x67 => ProtoPhysicalKey::Numpad7,
        0x68 => ProtoPhysicalKey::Numpad8,
        VK_NUMPAD9 => ProtoPhysicalKey::Numpad9,
        VK_DECIMAL => ProtoPhysicalKey::NumpadDecimal,
        VK_ADD => ProtoPhysicalKey::NumpadAdd,
        VK_SUBTRACT => ProtoPhysicalKey::NumpadSubtract,
        VK_MULTIPLY => ProtoPhysicalKey::NumpadMultiply,
        VK_DIVIDE => ProtoPhysicalKey::NumpadDivide,
        VK_F1..=VK_F24 => ProtoPhysicalKey::Function((vk - VK_F1 + 1) as u8),
        other => ProtoPhysicalKey::Other(other),
    }
}

/// Extracts [`ProtoModifiers`] from a 256-byte Win32 `GetKeyboardState` snapshot,
/// cleanly separating Windows AltGr (`VK_LCONTROL` + `VK_RMENU` synthesis) from
/// real `Ctrl+Alt` shortcuts.
pub const fn extract_modifiers(key_state: &[u8; 256], altgr_layout: bool) -> ProtoModifiers {
    const fn is_down(state: &[u8; 256], vk: u32) -> bool {
        (state[vk as usize] & 0x80) != 0
    }
    const fn is_toggled(state: &[u8; 256], vk: u32) -> bool {
        (state[vk as usize] & 0x01) != 0
    }

    let shift = is_down(key_state, VK_SHIFT)
        || is_down(key_state, VK_LSHIFT)
        || is_down(key_state, VK_RSHIFT);
    let lctrl = is_down(key_state, VK_LCONTROL);
    let rctrl = is_down(key_state, VK_RCONTROL);
    let lalt = is_down(key_state, VK_LMENU);
    let ralt = is_down(key_state, VK_RMENU);
    let generic_ctrl = is_down(key_state, VK_CONTROL);
    let generic_alt = is_down(key_state, VK_MENU);

    // Windows synthesizes VK_LCONTROL + VK_RMENU when the user presses AltGr on
    // layouts with an AltGr shift state. Distinguish that from real Ctrl+Alt.
    let is_alt_gr = altgr_layout && ralt && !lalt && !rctrl;
    let ctrl = if is_alt_gr {
        rctrl
    } else {
        lctrl || rctrl || (generic_ctrl && !ralt)
    };
    let alt = if is_alt_gr {
        lalt
    } else {
        lalt || ralt || generic_alt
    };
    let meta = is_down(key_state, VK_LWIN) || is_down(key_state, VK_RWIN);
    let caps_lock = is_toggled(key_state, VK_CAPITAL);
    let num_lock = is_toggled(key_state, VK_NUMLOCK);

    ProtoModifiers {
        shift,
        ctrl,
        alt,
        meta,
        alt_gr: is_alt_gr,
        caps_lock,
        num_lock,
    }
}

/// Decodes the return value and UTF-16 buffer of `ToUnicodeEx(..., wFlags = 4)`
/// into `(text, is_dead_key)`.
pub fn decode_to_unicode_result(ret: i32, utf16_buf: &[u16]) -> (Option<String>, bool) {
    if ret < 0 {
        return (None, true);
    }
    if ret == 0 {
        return (None, false);
    }
    let count = (ret as usize).min(utf16_buf.len());
    let decoded = String::from_utf16_lossy(&utf16_buf[..count]);
    if decoded.is_empty() || decoded.chars().all(|c| c.is_control()) {
        return (None, false);
    }
    (Some(decoded), false)
}

/// US-QWERTY fallback character for Romanized typing when the active OS HKL is
/// Windows' own Nepali (`0x0461`) layout.
pub fn us_qwerty_roman_fallback(
    physical: ProtoPhysicalKey,
    shift: bool,
    caps_lock: bool,
) -> Option<String> {
    let upper_alpha = shift ^ caps_lock;
    let ch = match physical {
        ProtoPhysicalKey::KeyA => {
            if upper_alpha {
                'A'
            } else {
                'a'
            }
        }
        ProtoPhysicalKey::KeyB => {
            if upper_alpha {
                'B'
            } else {
                'b'
            }
        }
        ProtoPhysicalKey::KeyC => {
            if upper_alpha {
                'C'
            } else {
                'c'
            }
        }
        ProtoPhysicalKey::KeyD => {
            if upper_alpha {
                'D'
            } else {
                'd'
            }
        }
        ProtoPhysicalKey::KeyE => {
            if upper_alpha {
                'E'
            } else {
                'e'
            }
        }
        ProtoPhysicalKey::KeyF => {
            if upper_alpha {
                'F'
            } else {
                'f'
            }
        }
        ProtoPhysicalKey::KeyG => {
            if upper_alpha {
                'G'
            } else {
                'g'
            }
        }
        ProtoPhysicalKey::KeyH => {
            if upper_alpha {
                'H'
            } else {
                'h'
            }
        }
        ProtoPhysicalKey::KeyI => {
            if upper_alpha {
                'I'
            } else {
                'i'
            }
        }
        ProtoPhysicalKey::KeyJ => {
            if upper_alpha {
                'J'
            } else {
                'j'
            }
        }
        ProtoPhysicalKey::KeyK => {
            if upper_alpha {
                'K'
            } else {
                'k'
            }
        }
        ProtoPhysicalKey::KeyL => {
            if upper_alpha {
                'L'
            } else {
                'l'
            }
        }
        ProtoPhysicalKey::KeyM => {
            if upper_alpha {
                'M'
            } else {
                'm'
            }
        }
        ProtoPhysicalKey::KeyN => {
            if upper_alpha {
                'N'
            } else {
                'n'
            }
        }
        ProtoPhysicalKey::KeyO => {
            if upper_alpha {
                'O'
            } else {
                'o'
            }
        }
        ProtoPhysicalKey::KeyP => {
            if upper_alpha {
                'P'
            } else {
                'p'
            }
        }
        ProtoPhysicalKey::KeyQ => {
            if upper_alpha {
                'Q'
            } else {
                'q'
            }
        }
        ProtoPhysicalKey::KeyR => {
            if upper_alpha {
                'R'
            } else {
                'r'
            }
        }
        ProtoPhysicalKey::KeyS => {
            if upper_alpha {
                'S'
            } else {
                's'
            }
        }
        ProtoPhysicalKey::KeyT => {
            if upper_alpha {
                'T'
            } else {
                't'
            }
        }
        ProtoPhysicalKey::KeyU => {
            if upper_alpha {
                'U'
            } else {
                'u'
            }
        }
        ProtoPhysicalKey::KeyV => {
            if upper_alpha {
                'V'
            } else {
                'v'
            }
        }
        ProtoPhysicalKey::KeyW => {
            if upper_alpha {
                'W'
            } else {
                'w'
            }
        }
        ProtoPhysicalKey::KeyX => {
            if upper_alpha {
                'X'
            } else {
                'x'
            }
        }
        ProtoPhysicalKey::KeyY => {
            if upper_alpha {
                'Y'
            } else {
                'y'
            }
        }
        ProtoPhysicalKey::KeyZ => {
            if upper_alpha {
                'Z'
            } else {
                'z'
            }
        }
        ProtoPhysicalKey::Digit0 => {
            if shift {
                ')'
            } else {
                '0'
            }
        }
        ProtoPhysicalKey::Digit1 => {
            if shift {
                '!'
            } else {
                '1'
            }
        }
        ProtoPhysicalKey::Digit2 => {
            if shift {
                '@'
            } else {
                '2'
            }
        }
        ProtoPhysicalKey::Digit3 => {
            if shift {
                '#'
            } else {
                '3'
            }
        }
        ProtoPhysicalKey::Digit4 => {
            if shift {
                '$'
            } else {
                '4'
            }
        }
        ProtoPhysicalKey::Digit5 => {
            if shift {
                '%'
            } else {
                '5'
            }
        }
        ProtoPhysicalKey::Digit6 => {
            if shift {
                '^'
            } else {
                '6'
            }
        }
        ProtoPhysicalKey::Digit7 => {
            if shift {
                '&'
            } else {
                '7'
            }
        }
        ProtoPhysicalKey::Digit8 => {
            if shift {
                '*'
            } else {
                '8'
            }
        }
        ProtoPhysicalKey::Digit9 => {
            if shift {
                '('
            } else {
                '9'
            }
        }
        ProtoPhysicalKey::Space => ' ',
        ProtoPhysicalKey::Comma => {
            if shift {
                '<'
            } else {
                ','
            }
        }
        ProtoPhysicalKey::Period => {
            if shift {
                '>'
            } else {
                '.'
            }
        }
        ProtoPhysicalKey::Slash => {
            if shift {
                '?'
            } else {
                '/'
            }
        }
        ProtoPhysicalKey::Semicolon => {
            if shift {
                ':'
            } else {
                ';'
            }
        }
        ProtoPhysicalKey::Quote => {
            if shift {
                '"'
            } else {
                '\''
            }
        }
        ProtoPhysicalKey::Minus => {
            if shift {
                '_'
            } else {
                '-'
            }
        }
        ProtoPhysicalKey::Equal => {
            if shift {
                '+'
            } else {
                '='
            }
        }
        ProtoPhysicalKey::BracketLeft => {
            if shift {
                '{'
            } else {
                '['
            }
        }
        ProtoPhysicalKey::BracketRight => {
            if shift {
                '}'
            } else {
                ']'
            }
        }
        ProtoPhysicalKey::Backslash => {
            if shift {
                '|'
            } else {
                '\\'
            }
        }
        ProtoPhysicalKey::Backquote => {
            if shift {
                '~'
            } else {
                '`'
            }
        }
        _ => return None,
    };
    Some(ch.to_string())
}

/// Builds a complete [`ProtoKeyEvent`] from Win32 inputs without making any Win32 calls.
#[allow(clippy::too_many_arguments)]
pub fn build_key_event(
    vk: u32,
    lparam: isize,
    phase: ProtoKeyPhase,
    key_state: &[u8; 256],
    altgr_layout: bool,
    nepali_hkl: bool,
    to_unicode_ret: i32,
    to_unicode_buf: &[u16],
) -> ProtoKeyEvent {
    let lp = WinKeyLParam::decode(lparam);
    let physical = if lp.scan_code != 0 {
        map_windows_scancode(lp.scan_code, lp.extended, altgr_layout)
            .unwrap_or_else(|| fallback_physical_from_vk(vk, lp.extended))
    } else {
        fallback_physical_from_vk(vk, lp.extended)
    };

    let modifiers = extract_modifiers(key_state, altgr_layout);
    let repeat = phase == ProtoKeyPhase::Press && lp.previous_down && !physical.is_modifier();

    let (text, is_dead_key) = if phase == ProtoKeyPhase::Release {
        (None, false)
    } else if nepali_hkl && !modifiers.ctrl && !modifiers.alt && !modifiers.meta {
        (
            us_qwerty_roman_fallback(physical, modifiers.shift, modifiers.caps_lock),
            false,
        )
    } else {
        decode_to_unicode_result(to_unicode_ret, to_unicode_buf)
    };

    ProtoKeyEvent {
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

/// Converts a [`ProtoShortcut`] into a Windows `(vkey, tf_modifiers)` pair for
/// `ITfKeystrokeMgr::PreserveKey` using the layout-mapped VK for physical scan code
/// (falling back to standard US VK when `mapped_vk == 0`).
pub const fn shortcut_to_preserved_key(shortcut: ProtoShortcut, mapped_vk: u32) -> (u32, u32) {
    let vkey = if mapped_vk != 0 {
        mapped_vk
    } else {
        physical_to_default_vk(shortcut.key)
    };
    let mut mods = 0u32;
    if shortcut.alt {
        mods |= TF_MOD_ALT;
    }
    if shortcut.ctrl {
        mods |= TF_MOD_CONTROL;
    }
    if shortcut.shift {
        mods |= TF_MOD_SHIFT;
    }
    (vkey, mods)
}

/// Returns the primary IBM Set-1 scan code for a physical key so the DLL can resolve
/// the active layout's virtual key via `MapVirtualKeyExW(scancode, MAPVK_VSC_TO_VK, hkl)`
/// for `PreserveKey` (e.g. physical Backquote = `0x29`).
pub const fn physical_to_scancode(key: ProtoPhysicalKey) -> Option<u32> {
    Some(match key {
        ProtoPhysicalKey::Backquote => 0x29,
        ProtoPhysicalKey::Digit1 => 0x02,
        ProtoPhysicalKey::Digit2 => 0x03,
        ProtoPhysicalKey::Digit3 => 0x04,
        ProtoPhysicalKey::Digit4 => 0x05,
        ProtoPhysicalKey::Digit5 => 0x06,
        ProtoPhysicalKey::Digit6 => 0x07,
        ProtoPhysicalKey::Digit7 => 0x08,
        ProtoPhysicalKey::Digit8 => 0x09,
        ProtoPhysicalKey::Digit9 => 0x0A,
        ProtoPhysicalKey::Digit0 => 0x0B,
        ProtoPhysicalKey::Minus => 0x0C,
        ProtoPhysicalKey::Equal => 0x0D,
        ProtoPhysicalKey::KeyQ => 0x10,
        ProtoPhysicalKey::KeyW => 0x11,
        ProtoPhysicalKey::KeyE => 0x12,
        ProtoPhysicalKey::KeyR => 0x13,
        ProtoPhysicalKey::KeyT => 0x14,
        ProtoPhysicalKey::KeyY => 0x15,
        ProtoPhysicalKey::KeyU => 0x16,
        ProtoPhysicalKey::KeyI => 0x17,
        ProtoPhysicalKey::KeyO => 0x18,
        ProtoPhysicalKey::KeyP => 0x19,
        ProtoPhysicalKey::BracketLeft => 0x1A,
        ProtoPhysicalKey::BracketRight => 0x1B,
        ProtoPhysicalKey::Backslash => 0x2B,
        ProtoPhysicalKey::KeyA => 0x1E,
        ProtoPhysicalKey::KeyS => 0x1F,
        ProtoPhysicalKey::KeyD => 0x20,
        ProtoPhysicalKey::KeyF => 0x21,
        ProtoPhysicalKey::KeyG => 0x22,
        ProtoPhysicalKey::KeyH => 0x23,
        ProtoPhysicalKey::KeyJ => 0x24,
        ProtoPhysicalKey::KeyK => 0x25,
        ProtoPhysicalKey::KeyL => 0x26,
        ProtoPhysicalKey::Semicolon => 0x27,
        ProtoPhysicalKey::Quote => 0x28,
        ProtoPhysicalKey::KeyZ => 0x2C,
        ProtoPhysicalKey::KeyX => 0x2D,
        ProtoPhysicalKey::KeyC => 0x2E,
        ProtoPhysicalKey::KeyV => 0x2F,
        ProtoPhysicalKey::KeyB => 0x30,
        ProtoPhysicalKey::KeyN => 0x31,
        ProtoPhysicalKey::KeyM => 0x32,
        ProtoPhysicalKey::Comma => 0x33,
        ProtoPhysicalKey::Period => 0x34,
        ProtoPhysicalKey::Slash => 0x35,
        ProtoPhysicalKey::Space => 0x39,
        _ => return None,
    })
}

/// Default US virtual key fallback for a physical key.
pub const fn physical_to_default_vk(key: ProtoPhysicalKey) -> u32 {
    match key {
        ProtoPhysicalKey::Backquote => VK_OEM_3,
        ProtoPhysicalKey::Space => VK_SPACE,
        ProtoPhysicalKey::Semicolon => VK_OEM_1,
        ProtoPhysicalKey::Slash => VK_OEM_2,
        ProtoPhysicalKey::BracketLeft => VK_OEM_4,
        ProtoPhysicalKey::Backslash => VK_OEM_5,
        ProtoPhysicalKey::BracketRight => VK_OEM_6,
        ProtoPhysicalKey::Quote => VK_OEM_7,
        ProtoPhysicalKey::Comma => VK_OEM_COMMA,
        ProtoPhysicalKey::Period => VK_OEM_PERIOD,
        ProtoPhysicalKey::Minus => VK_OEM_MINUS,
        ProtoPhysicalKey::Equal => VK_OEM_PLUS,
        ProtoPhysicalKey::Digit0 => 0x30,
        ProtoPhysicalKey::Digit1 => 0x31,
        ProtoPhysicalKey::Digit2 => 0x32,
        ProtoPhysicalKey::Digit3 => 0x33,
        ProtoPhysicalKey::Digit4 => 0x34,
        ProtoPhysicalKey::Digit5 => 0x35,
        ProtoPhysicalKey::Digit6 => 0x36,
        ProtoPhysicalKey::Digit7 => 0x37,
        ProtoPhysicalKey::Digit8 => 0x38,
        ProtoPhysicalKey::Digit9 => 0x39,
        ProtoPhysicalKey::KeyA => 0x41,
        ProtoPhysicalKey::KeyB => 0x42,
        ProtoPhysicalKey::KeyC => 0x43,
        ProtoPhysicalKey::KeyD => 0x44,
        ProtoPhysicalKey::KeyE => 0x45,
        ProtoPhysicalKey::KeyF => 0x46,
        ProtoPhysicalKey::KeyG => 0x47,
        ProtoPhysicalKey::KeyH => 0x48,
        ProtoPhysicalKey::KeyI => 0x49,
        ProtoPhysicalKey::KeyJ => 0x4A,
        ProtoPhysicalKey::KeyK => 0x4B,
        ProtoPhysicalKey::KeyL => 0x4C,
        ProtoPhysicalKey::KeyM => 0x4D,
        ProtoPhysicalKey::KeyN => 0x4E,
        ProtoPhysicalKey::KeyO => 0x4F,
        ProtoPhysicalKey::KeyP => 0x50,
        ProtoPhysicalKey::KeyQ => 0x51,
        ProtoPhysicalKey::KeyR => 0x52,
        ProtoPhysicalKey::KeyS => 0x53,
        ProtoPhysicalKey::KeyT => 0x54,
        ProtoPhysicalKey::KeyU => 0x55,
        ProtoPhysicalKey::KeyV => 0x56,
        ProtoPhysicalKey::KeyW => 0x57,
        ProtoPhysicalKey::KeyX => 0x58,
        ProtoPhysicalKey::KeyY => 0x59,
        ProtoPhysicalKey::KeyZ => 0x5A,
        ProtoPhysicalKey::Function(n) if n >= 1 && n <= 24 => VK_F1 + (n as u32) - 1,
        _ => VK_OEM_3,
    }
}
