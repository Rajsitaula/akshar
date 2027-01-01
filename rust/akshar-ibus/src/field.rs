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

//! Maps IBus `IBusInputPurpose` and `IBusInputHints` to `akshar-session` [`FieldKind`]
//! and private-session policy.

use akshar_session::FieldKind;

use crate::protocol::{
    IBUS_INPUT_HINT_PRIVATE, IBUS_INPUT_PURPOSE_ALPHA, IBUS_INPUT_PURPOSE_DIGITS,
    IBUS_INPUT_PURPOSE_EMAIL, IBUS_INPUT_PURPOSE_FREE_FORM, IBUS_INPUT_PURPOSE_NAME,
    IBUS_INPUT_PURPOSE_NUMBER, IBUS_INPUT_PURPOSE_PASSWORD, IBUS_INPUT_PURPOSE_PHONE,
    IBUS_INPUT_PURPOSE_PIN, IBUS_INPUT_PURPOSE_TERMINAL, IBUS_INPUT_PURPOSE_URL,
};

/// Result of classifying an IBus input context's content type and client name.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FieldClassification {
    pub field_kind: FieldKind,
    pub private_session: bool,
}

/// Maps IBus `purpose`, `hints`, and optional `client` identifier (from `FocusInId`)
/// to an `akshar-session` [`FieldClassification`].
///
/// - Password, PIN, digits, number, phone, email, and URL map to protected `FieldKind`s
///   where Akshar stays completely out.
/// - `IBUS_INPUT_PURPOSE_TERMINAL` (or a recognized terminal client name when purpose is
///   `FREE_FORM`) maps to `FieldKind::Terminal`, defaulting to English unless switched.
/// - `IBUS_INPUT_HINT_PRIVATE` sets `private_session = true`: typing still works, but no
///   personal data is read and nothing is learned.
pub fn map_content_type(purpose: u32, hints: u32, client: &str) -> FieldClassification {
    let private_session = (hints & IBUS_INPUT_HINT_PRIVATE) != 0;
    let field_kind = match purpose {
        IBUS_INPUT_PURPOSE_FREE_FORM => {
            if is_known_terminal_client(client) {
                FieldKind::Terminal
            } else {
                FieldKind::Text
            }
        }
        IBUS_INPUT_PURPOSE_ALPHA | IBUS_INPUT_PURPOSE_NAME => FieldKind::Text,
        IBUS_INPUT_PURPOSE_DIGITS | IBUS_INPUT_PURPOSE_NUMBER | IBUS_INPUT_PURPOSE_PHONE => {
            FieldKind::Number
        }
        IBUS_INPUT_PURPOSE_URL => FieldKind::Address,
        IBUS_INPUT_PURPOSE_EMAIL => FieldKind::Email,
        IBUS_INPUT_PURPOSE_PASSWORD => FieldKind::Password,
        IBUS_INPUT_PURPOSE_PIN => FieldKind::Pin,
        IBUS_INPUT_PURPOSE_TERMINAL => FieldKind::Terminal,
        _ => FieldKind::Unknown,
    };

    FieldClassification {
        field_kind,
        private_session,
    }
}

fn is_known_terminal_client(client: &str) -> bool {
    if client.is_empty() {
        return false;
    }
    let lower = client.to_ascii_lowercase();
    const TERMINALS: &[&str] = &[
        "gnome-terminal",
        "kgx",
        "ptyxis",
        "konsole",
        "alacritty",
        "kitty",
        "wezterm",
        "foot",
        "xterm",
        "urxvt",
        "tilix",
        "terminator",
        "xfce4-terminal",
        "mate-terminal",
        "ghostty",
    ];
    TERMINALS.iter().any(|t| lower.contains(t))
}
