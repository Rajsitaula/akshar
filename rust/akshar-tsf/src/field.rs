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

//! Pure Windows field classification from TSF `InputScope` values, `TF_TMAE_*`
//! activation flags, `TS_STATUS` dynamic flags, Win32 edit styles (`ES_PASSWORD`),
//! and window class names.

use akshar_win_proto::ProtoFieldKind;

// Standard Win32 InputScope enum values (inputscope.h).
pub const IS_DEFAULT: i32 = 0;
pub const IS_URL: i32 = 1;
pub const IS_FILE_FULLFILEPATH: i32 = 2;
pub const IS_FILE_FILENAME: i32 = 3;
pub const IS_EMAIL_USERNAME: i32 = 4;
pub const IS_EMAIL_SMTPEMAILADDRESS: i32 = 5;
pub const IS_LOGINNAME: i32 = 6;
pub const IS_ADDRESS_FULLPOSTALADDRESS: i32 = 13;
pub const IS_ADDRESS_POSTALCODE: i32 = 14;
pub const IS_ADDRESS_STREET: i32 = 15;
pub const IS_ADDRESS_STATEORPROVINCE: i32 = 16;
pub const IS_ADDRESS_CITY: i32 = 17;
pub const IS_ADDRESS_COUNTRYNAME: i32 = 18;
pub const IS_ADDRESS_COUNTRYSHORTNAME: i32 = 19;
pub const IS_CURRENCY_AMOUNTANDSYMBOL: i32 = 20;
pub const IS_CURRENCY_AMOUNT: i32 = 21;
pub const IS_DATE_FULLDATE: i32 = 22;
pub const IS_DATE_MONTH: i32 = 23;
pub const IS_DATE_DAY: i32 = 24;
pub const IS_DATE_YEAR: i32 = 25;
pub const IS_DATE_MONTHNAME: i32 = 26;
pub const IS_DATE_DAYNAME: i32 = 27;
pub const IS_DIGITS: i32 = 28;
pub const IS_NUMBER: i32 = 29;
pub const IS_ONECHAR: i32 = 30;
pub const IS_PASSWORD: i32 = 31;
pub const IS_TELEPHONE_FULLTELEPHONENUMBER: i32 = 32;
pub const IS_TELEPHONE_COUNTRYCODE: i32 = 33;
pub const IS_TELEPHONE_AREACODE: i32 = 34;
pub const IS_TELEPHONE_LOCALNUMBER: i32 = 35;
pub const IS_TIME_FULLTIME: i32 = 36;
pub const IS_TIME_HOUR: i32 = 37;
pub const IS_TIME_MINORSEC: i32 = 38;
pub const IS_NUMBER_FULLWIDTH: i32 = 39;
pub const IS_CURRENCY_CHINESE: i32 = 42;
pub const IS_SEARCH: i32 = 50;
pub const IS_FORMULA: i32 = 51;
pub const IS_NUMERIC_PASSWORD: i32 = 55;
pub const IS_TEXT: i32 = 57;
pub const IS_CHAT: i32 = 58;
pub const IS_EMAILNAME_OR_ADDRESS: i32 = 60;
pub const IS_PRIVATE: i32 = 61;
pub const IS_MAPS: i32 = 62;
pub const IS_NUMERIC_PIN: i32 = 64;
pub const IS_ALPHANUMERIC_PIN: i32 = 65;
pub const IS_ALPHANUMERIC_PIN_SET: i32 = 66;
pub const IS_FORMULA_NUMBER: i32 = 67;
pub const IS_CHAT_WITHOUT_EMOJI: i32 = 68;

// Win32 / TSF bitflags used in field classification.
pub const TF_TMAE_SECUREMODE: u32 = 0x0000_0002;
pub const TF_TMAE_UIELEMENTENABLEDONLY: u32 = 0x0000_0004;
pub const TF_TMAE_CONSOLE: u32 = 0x0000_0040;
pub const TS_SD_READONLY: u32 = 0x0000_0001;
pub const ES_PASSWORD_STYLE: u32 = 0x0000_0020;

/// Inputs collected from TSF and Win32 for classifying the active field.
#[derive(Debug, Clone, Default)]
pub struct FieldProbe<'a> {
    pub input_scopes: &'a [i32],
    pub activation_flags: u32,
    pub status_dynamic_flags: u32,
    pub window_style: u32,
    pub window_class: &'a str,
    pub process_name: &'a str,
    pub is_elevated_process: bool,
}

/// Classification outcome applied to `ProtoFocusContext` and local pass-through gating.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FieldDecision {
    pub field_kind: ProtoFieldKind,
    pub private_session: bool,
    /// When `true`, the DLL stays completely out (no pipe RPC, no preedit, no popup, no learning).
    pub force_passthrough: bool,
    /// When `true`, UI-less mode is active and the DLL should expose candidates via `ITfUIElement`.
    pub ui_less_requested: bool,
}

/// Maps a single Windows `InputScope` value to `(ProtoFieldKind, private_session)`.
///
/// Unknown scopes stay ordinary `ProtoFieldKind::Text` as specified.
pub const fn map_single_input_scope(scope: i32) -> (ProtoFieldKind, bool) {
    match scope {
        IS_PASSWORD | IS_NUMERIC_PASSWORD => (ProtoFieldKind::Password, true),
        IS_NUMERIC_PIN | IS_ALPHANUMERIC_PIN | IS_ALPHANUMERIC_PIN_SET => {
            (ProtoFieldKind::Pin, true)
        }
        IS_DIGITS
        | IS_NUMBER
        | IS_NUMBER_FULLWIDTH
        | IS_ONECHAR
        | IS_CURRENCY_AMOUNTANDSYMBOL
        | IS_CURRENCY_AMOUNT
        | IS_CURRENCY_CHINESE
        | IS_DATE_FULLDATE
        | IS_DATE_MONTH
        | IS_DATE_DAY
        | IS_DATE_YEAR
        | IS_DATE_MONTHNAME
        | IS_DATE_DAYNAME
        | IS_TELEPHONE_FULLTELEPHONENUMBER
        | IS_TELEPHONE_COUNTRYCODE
        | IS_TELEPHONE_AREACODE
        | IS_TELEPHONE_LOCALNUMBER
        | IS_TIME_FULLTIME
        | IS_TIME_HOUR
        | IS_TIME_MINORSEC
        | IS_FORMULA
        | IS_FORMULA_NUMBER => (ProtoFieldKind::Number, false),
        IS_EMAIL_USERNAME | IS_EMAIL_SMTPEMAILADDRESS | IS_EMAILNAME_OR_ADDRESS | IS_LOGINNAME => {
            (ProtoFieldKind::Email, false)
        }
        IS_URL
        | IS_FILE_FULLFILEPATH
        | IS_FILE_FILENAME
        | IS_ADDRESS_FULLPOSTALADDRESS
        | IS_ADDRESS_POSTALCODE
        | IS_ADDRESS_STREET
        | IS_ADDRESS_STATEORPROVINCE
        | IS_ADDRESS_CITY
        | IS_ADDRESS_COUNTRYNAME
        | IS_ADDRESS_COUNTRYSHORTNAME => (ProtoFieldKind::Address, false),
        IS_PRIVATE => (ProtoFieldKind::Text, true),
        IS_DEFAULT | IS_TEXT | IS_CHAT | IS_CHAT_WITHOUT_EMOJI | IS_SEARCH | IS_MAPS => {
            (ProtoFieldKind::Text, false)
        }
        // Unknown stays ordinary text.
        _ => (ProtoFieldKind::Text, false),
    }
}

/// Evaluates all signals on a focused field. Most-restrictive scope wins.
pub fn classify_field(probe: &FieldProbe<'_>) -> FieldDecision {
    let ui_less_requested = (probe.activation_flags & TF_TMAE_UIELEMENTENABLEDONLY) != 0;

    // Elevated (Administrator) processes never connect to the Medium-IL user host.
    if probe.is_elevated_process {
        return FieldDecision {
            field_kind: ProtoFieldKind::Password,
            private_session: true,
            force_passthrough: true,
            ui_less_requested,
        };
    }

    // TSF secure mode or Win32 ES_PASSWORD edit control: stay completely out.
    if (probe.activation_flags & TF_TMAE_SECUREMODE) != 0
        || (is_win32_edit_class(probe.window_class)
            && (probe.window_style & ES_PASSWORD_STYLE) != 0)
    {
        return FieldDecision {
            field_kind: ProtoFieldKind::Password,
            private_session: true,
            force_passthrough: true,
            ui_less_requested,
        };
    }

    // Read-only context cannot be edited.
    if (probe.status_dynamic_flags & TS_SD_READONLY) != 0 {
        return FieldDecision {
            field_kind: ProtoFieldKind::Text,
            private_session: false,
            force_passthrough: true,
            ui_less_requested,
        };
    }

    let mut chosen_kind = ProtoFieldKind::Text;
    let mut private_session = false;

    for &scope in probe.input_scopes {
        let (kind, priv_flag) = map_single_input_scope(scope);
        private_session |= priv_flag;
        if scope_priority(kind) > scope_priority(chosen_kind) {
            chosen_kind = kind;
        }
    }

    // Protected input scopes force complete pass-through with no list and no learning.
    if chosen_kind.is_protected() {
        return FieldDecision {
            field_kind: chosen_kind,
            private_session: true,
            force_passthrough: true,
            ui_less_requested,
        };
    }

    if (probe.activation_flags & TF_TMAE_CONSOLE) != 0
        || is_terminal_window_or_process(probe.window_class, probe.process_name)
    {
        chosen_kind = ProtoFieldKind::Terminal;
    }

    FieldDecision {
        field_kind: chosen_kind,
        private_session,
        force_passthrough: false,
        ui_less_requested,
    }
}

const fn scope_priority(kind: ProtoFieldKind) -> u8 {
    match kind {
        ProtoFieldKind::Password => 6,
        ProtoFieldKind::Pin => 5,
        ProtoFieldKind::Number => 4,
        ProtoFieldKind::Email => 3,
        ProtoFieldKind::Address => 2,
        ProtoFieldKind::Terminal | ProtoFieldKind::Game => 1,
        ProtoFieldKind::Text | ProtoFieldKind::Unknown => 0,
    }
}

fn is_win32_edit_class(window_class: &str) -> bool {
    window_class.eq_ignore_ascii_case("Edit")
        || window_class.eq_ignore_ascii_case("RichEdit20W")
        || window_class.eq_ignore_ascii_case("RICHEDIT50W")
}

/// Identifies Windows console / terminal emulators that default to English mode.
pub fn is_terminal_window_or_process(window_class: &str, process_name: &str) -> bool {
    const TERMINAL_CLASSES: &[&str] = &[
        "ConsoleWindowClass",
        "CASCADIA_HOSTING_WINDOW_CLASS",
        "mintty",
        "VirtualConsoleClass",
        "PuTTY",
        "Window Class",
    ];
    if TERMINAL_CLASSES
        .iter()
        .any(|c| window_class.eq_ignore_ascii_case(c))
    {
        return true;
    }

    let proc_lower = process_name.to_ascii_lowercase();
    const TERMINAL_PROCS: &[&str] = &[
        "windowsterminal.exe",
        "openconsole.exe",
        "cmd.exe",
        "powershell.exe",
        "pwsh.exe",
        "conhost.exe",
        "mintty.exe",
        "alacritty.exe",
        "wezterm-gui.exe",
        "putty.exe",
    ];
    TERMINAL_PROCS.iter().any(|p| proc_lower.ends_with(p))
}
