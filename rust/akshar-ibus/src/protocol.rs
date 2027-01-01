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

//! Exact IBus 1.5 D-Bus constants and `IBusSerializable` GVariant/D-Bus builders.
//!
//! Wire signatures verified directly against Ubuntu `libibus-1.0` 1.5.29:
//! - `IBusAttribute`:   `(sa{sv}uuuu)`
//! - `IBusAttrList`:    `(sa{sv}av)`
//! - `IBusText`:        `(sa{sv}sv)`
//! - `IBusLookupTable`: `(sa{sv}uubbiavav)`
//! - `IBusProperty`:    `(sa{sv}suvsvbbuvv)`
//! - `IBusPropList`:    `(sa{sv}av)`
//! - `IBusEngineDesc`:  `(sa{sv}ssssssssussssssss)`
//! - `IBusComponent`:   `(sa{sv}ssssssssavav)`

use std::collections::HashMap;

use akshar_session::{CandidateList, DirectLayout, TypingMode};
use zbus::zvariant::{OwnedValue, StructureBuilder, Value};

/// D-Bus service name and paths defined by IBus (`ibusshare.h`).
pub const IBUS_SERVICE_IBUS: &str = "org.freedesktop.IBus";
pub const IBUS_PATH_IBUS: &str = "/org/freedesktop/IBus";
pub const IBUS_FACTORY_PATH: &str = "/org/freedesktop/IBus/Factory";
pub const IBUS_COMPONENT_NAME: &str = "org.freedesktop.IBus.Akshar";
pub const IBUS_ENGINE_NAME: &str = "akshar-ne";

/// Modifier bitmasks (`IBusModifierType`).
pub const IBUS_SHIFT_MASK: u32 = 1 << 0;
pub const IBUS_LOCK_MASK: u32 = 1 << 1;
pub const IBUS_CONTROL_MASK: u32 = 1 << 2;
pub const IBUS_MOD1_MASK: u32 = 1 << 3;
pub const IBUS_MOD2_MASK: u32 = 1 << 4;
pub const IBUS_MOD4_MASK: u32 = 1 << 6;
pub const IBUS_MOD5_MASK: u32 = 1 << 7;
pub const IBUS_HANDLED_MASK: u32 = 1 << 24;
pub const IBUS_FORWARD_MASK: u32 = 1 << 25;
pub const IBUS_IGNORED_MASK: u32 = IBUS_FORWARD_MASK;
pub const IBUS_SUPER_MASK: u32 = 1 << 26;
pub const IBUS_HYPER_MASK: u32 = 1 << 27;
pub const IBUS_META_MASK: u32 = 1 << 28;
pub const IBUS_RELEASE_MASK: u32 = 1 << 30;

/// Client capabilities (`IBusCapabilite`).
pub const IBUS_CAP_PREEDIT_TEXT: u32 = 1 << 0;
pub const IBUS_CAP_AUXILIARY_TEXT: u32 = 1 << 1;
pub const IBUS_CAP_LOOKUP_TABLE: u32 = 1 << 2;
pub const IBUS_CAP_FOCUS: u32 = 1 << 3;
pub const IBUS_CAP_PROPERTY: u32 = 1 << 4;
pub const IBUS_CAP_SURROUNDING_TEXT: u32 = 1 << 5;
pub const IBUS_CAP_SYNC_PROCESS_KEY: u32 = 1 << 7;

/// Preedit focus-out mode (`IBusPreeditFocusMode`).
pub const IBUS_ENGINE_PREEDIT_CLEAR: u32 = 0;
pub const IBUS_ENGINE_PREEDIT_COMMIT: u32 = 1;

/// Lookup table orientation (`IBusOrientation`).
pub const IBUS_ORIENTATION_HORIZONTAL: i32 = 0;
pub const IBUS_ORIENTATION_VERTICAL: i32 = 1;
pub const IBUS_ORIENTATION_SYSTEM: i32 = 2;

/// Text attribute types and underline kinds (`IBusAttrType`, `IBusAttrUnderline`).
pub const IBUS_ATTR_TYPE_UNDERLINE: u32 = 1;
pub const IBUS_ATTR_UNDERLINE_SINGLE: u32 = 1;

/// Property types and states (`IBusPropType`, `IBusPropState`).
pub const PROP_TYPE_NORMAL: u32 = 0;
pub const PROP_TYPE_TOGGLE: u32 = 1;
pub const PROP_TYPE_RADIO: u32 = 2;
pub const PROP_TYPE_MENU: u32 = 3;
pub const PROP_STATE_UNCHECKED: u32 = 0;
pub const PROP_STATE_CHECKED: u32 = 1;

/// Input purposes (`IBusInputPurpose`).
pub const IBUS_INPUT_PURPOSE_FREE_FORM: u32 = 0;
pub const IBUS_INPUT_PURPOSE_ALPHA: u32 = 1;
pub const IBUS_INPUT_PURPOSE_DIGITS: u32 = 2;
pub const IBUS_INPUT_PURPOSE_NUMBER: u32 = 3;
pub const IBUS_INPUT_PURPOSE_PHONE: u32 = 4;
pub const IBUS_INPUT_PURPOSE_URL: u32 = 5;
pub const IBUS_INPUT_PURPOSE_EMAIL: u32 = 6;
pub const IBUS_INPUT_PURPOSE_NAME: u32 = 7;
pub const IBUS_INPUT_PURPOSE_PASSWORD: u32 = 8;
pub const IBUS_INPUT_PURPOSE_PIN: u32 = 9;
pub const IBUS_INPUT_PURPOSE_TERMINAL: u32 = 10;

/// Input hints (`IBusInputHints`).
pub const IBUS_INPUT_HINT_PRIVATE: u32 = 1 << 11;

/// Property keys exposed in the IBus / GNOME language bar.
pub const PROP_KEY_MODE_MENU: &str = "Akshar.Mode";
pub const PROP_KEY_MODE_ROMANIZED_MIXED: &str = "Akshar.Mode.RomanizedMixed";
pub const PROP_KEY_MODE_ROMANIZED_NEPALI: &str = "Akshar.Mode.RomanizedNepaliOnly";
pub const PROP_KEY_MODE_BAKAMAN: &str = "Akshar.Mode.TraditionalBakaman";
pub const PROP_KEY_MODE_PREETI: &str = "Akshar.Mode.PreetiHalfShift";
pub const PROP_KEY_MODE_PHONETIC: &str = "Akshar.Mode.UnicodePhonetic";
pub const PROP_KEY_MODE_ALPHABET: &str = "Akshar.Mode.NepaliAlphabet";
pub const PROP_KEY_MODE_ENGLISH: &str = "Akshar.Mode.English";
pub const PROP_KEY_LEARNING: &str = "Akshar.Learning";

fn empty_attachments() -> HashMap<String, Value<'static>> {
    HashMap::new()
}

/// Strips control characters and newlines from candidate/auxiliary display text
/// (keeps Devanagari ZWJ/ZWNJ joiners intact).
pub fn sanitize_display_text(text: &str) -> String {
    text.chars()
        .filter(|&c| {
            c == '\u{200C}'
                || c == '\u{200D}'
                || (!c.is_control() && !matches!(c, '\u{2028}' | '\u{2029}'))
        })
        .collect()
}

/// Builds an `IBusAttribute` variant `(sa{sv}uuuu)`.
pub fn ibus_attribute_variant(attr_type: u32, value: u32, start: u32, end: u32) -> Value<'static> {
    let s = StructureBuilder::new()
        .add_field("IBusAttribute")
        .add_field(empty_attachments())
        .add_field(attr_type)
        .add_field(value)
        .add_field(start)
        .add_field(end)
        .build()
        .expect("IBusAttribute structure is non-empty");
    Value::Structure(s)
}

/// Builds an `IBusAttrList` variant `(sa{sv}av)`.
pub fn ibus_attr_list_variant(attrs: Vec<Value<'static>>) -> Value<'static> {
    let s = StructureBuilder::new()
        .add_field("IBusAttrList")
        .add_field(empty_attachments())
        .add_field(attrs)
        .build()
        .expect("IBusAttrList structure is non-empty");
    Value::Structure(s)
}

/// Builds a plain `IBusText` variant `(sa{sv}sv)` with an empty `IBusAttrList`.
pub fn ibus_text_plain(text: &str) -> Value<'static> {
    let attrs = ibus_attr_list_variant(Vec::new());
    let s = StructureBuilder::new()
        .add_field("IBusText")
        .add_field(empty_attachments())
        .add_field(text.to_owned())
        .add_field(attrs)
        .build()
        .expect("IBusText structure is non-empty");
    Value::Structure(s)
}

/// Builds an underlined `IBusText` variant `(sa{sv}sv)` for inline preedit display.
pub fn ibus_text_underlined(text: &str) -> Value<'static> {
    let char_len = u32::try_from(text.chars().count()).unwrap_or(u32::MAX);
    let attrs = if char_len > 0 {
        ibus_attr_list_variant(vec![ibus_attribute_variant(
            IBUS_ATTR_TYPE_UNDERLINE,
            IBUS_ATTR_UNDERLINE_SINGLE,
            0,
            char_len,
        )])
    } else {
        ibus_attr_list_variant(Vec::new())
    };
    let s = StructureBuilder::new()
        .add_field("IBusText")
        .add_field(empty_attachments())
        .add_field(text.to_owned())
        .add_field(attrs)
        .build()
        .expect("IBusText structure is non-empty");
    Value::Structure(s)
}

/// Extracts the string payload from a D-Bus `IBusText` variant (`(sa{sv}sv)`).
pub fn parse_ibus_text(value: &OwnedValue) -> Option<String> {
    let inner: &Value<'_> = value;
    let Value::Structure(structure) = inner else {
        return None;
    };
    let fields = structure.fields();
    if fields.len() < 3 {
        return None;
    }
    let Value::Str(type_name) = &fields[0] else {
        return None;
    };
    if type_name.as_str() != "IBusText" {
        return None;
    }
    let Value::Str(text) = &fields[2] else {
        return None;
    };
    Some(text.as_str().to_owned())
}

/// Builds an `IBusLookupTable` variant `(sa{sv}uubbiavav)` from a [`CandidateList`].
///
/// Shows `1`..`N` labels only once `list.entered` is `true` (after Down/Up); before
/// list entry, uses quiet non-digit markers so digits are clearly typed as digits.
pub fn ibus_lookup_table_variant(list: &CandidateList, page_size: u8) -> Value<'static> {
    let page_size_u32 = u32::from(page_size.clamp(1, 16));
    let cursor_pos = u32::try_from(list.highlighted).unwrap_or(0);
    let candidates: Vec<Value<'static>> = list
        .rows
        .iter()
        .map(|row| {
            let clean = sanitize_display_text(&row.text);
            ibus_text_plain(&clean)
        })
        .collect();

    let labels: Vec<Value<'static>> = (0..list.rows.len())
        .map(|idx| {
            if list.entered && idx < 5 {
                ibus_text_plain(&(idx + 1).to_string())
            } else {
                ibus_text_plain("\u{00B7}")
            }
        })
        .collect();

    let s = StructureBuilder::new()
        .add_field("IBusLookupTable")
        .add_field(empty_attachments())
        .add_field(page_size_u32)
        .add_field(cursor_pos)
        .add_field(true) // cursor_visible
        .add_field(true) // round
        .add_field(IBUS_ORIENTATION_SYSTEM)
        .add_field(candidates)
        .add_field(labels)
        .build()
        .expect("IBusLookupTable structure is non-empty");
    Value::Structure(s)
}

/// Builds an `IBusPropList` variant `(sa{sv}av)`.
pub fn ibus_prop_list_variant(props: Vec<Value<'static>>) -> Value<'static> {
    let s = StructureBuilder::new()
        .add_field("IBusPropList")
        .add_field(empty_attachments())
        .add_field(props)
        .build()
        .expect("IBusPropList structure is non-empty");
    Value::Structure(s)
}

/// Builds an `IBusProperty` variant `(sa{sv}suvsvbbuvv)`.
#[allow(clippy::too_many_arguments)]
pub fn ibus_property_variant(
    key: &str,
    prop_type: u32,
    label: &str,
    symbol: &str,
    icon: &str,
    tooltip: &str,
    sensitive: bool,
    visible: bool,
    state: u32,
    sub_props: Vec<Value<'static>>,
) -> Value<'static> {
    let s = StructureBuilder::new()
        .add_field("IBusProperty")
        .add_field(empty_attachments())
        .add_field(key.to_owned())
        .add_field(prop_type)
        .add_field(ibus_text_plain(label))
        .add_field(icon.to_owned())
        .add_field(ibus_text_plain(tooltip))
        .add_field(sensitive)
        .add_field(visible)
        .add_field(state)
        .add_field(ibus_prop_list_variant(sub_props))
        .add_field(ibus_text_plain(symbol))
        .build()
        .expect("IBusProperty structure is non-empty");
    Value::Structure(s)
}

/// Returns `(symbol, label)` shown in the IBus / GNOME language bar for `mode`.
pub const fn mode_indicator(mode: TypingMode) -> (&'static str, &'static str) {
    match mode {
        TypingMode::RomanizedMixed => ("ने", "Romanized (Mixed)"),
        TypingMode::RomanizedNepaliOnly => ("ने+", "Romanized (All Nepali)"),
        TypingMode::Direct(DirectLayout::TraditionalBakaman) => ("बक", "Traditional (Bakaman)"),
        TypingMode::Direct(DirectLayout::PreetiHalfShift) => ("प्री", "Preeti Half-Shift"),
        TypingMode::Direct(DirectLayout::UnicodePhonetic) => ("फो", "Unicode Phonetic"),
        TypingMode::Direct(DirectLayout::NepaliAlphabet) => ("कख", "Nepali Alphabet"),
        TypingMode::English => ("EN", "English"),
    }
}

/// Maps a language-bar property key to the [`TypingMode`] it selects, if any.
pub fn mode_for_property_key(key: &str) -> Option<TypingMode> {
    match key {
        PROP_KEY_MODE_ROMANIZED_MIXED => Some(TypingMode::RomanizedMixed),
        PROP_KEY_MODE_ROMANIZED_NEPALI => Some(TypingMode::RomanizedNepaliOnly),
        PROP_KEY_MODE_BAKAMAN => Some(TypingMode::Direct(DirectLayout::TraditionalBakaman)),
        PROP_KEY_MODE_PREETI => Some(TypingMode::Direct(DirectLayout::PreetiHalfShift)),
        PROP_KEY_MODE_PHONETIC => Some(TypingMode::Direct(DirectLayout::UnicodePhonetic)),
        PROP_KEY_MODE_ALPHABET => Some(TypingMode::Direct(DirectLayout::NepaliAlphabet)),
        PROP_KEY_MODE_ENGLISH => Some(TypingMode::English),
        _ => None,
    }
}

/// Builds the top-level `Akshar.Mode` menu property for the IBus language bar.
pub fn build_mode_menu_property(active_mode: TypingMode) -> Value<'static> {
    let (symbol, label) = mode_indicator(active_mode);
    let modes = [
        (PROP_KEY_MODE_ROMANIZED_MIXED, TypingMode::RomanizedMixed),
        (
            PROP_KEY_MODE_ROMANIZED_NEPALI,
            TypingMode::RomanizedNepaliOnly,
        ),
        (
            PROP_KEY_MODE_BAKAMAN,
            TypingMode::Direct(DirectLayout::TraditionalBakaman),
        ),
        (
            PROP_KEY_MODE_PREETI,
            TypingMode::Direct(DirectLayout::PreetiHalfShift),
        ),
        (
            PROP_KEY_MODE_PHONETIC,
            TypingMode::Direct(DirectLayout::UnicodePhonetic),
        ),
        (
            PROP_KEY_MODE_ALPHABET,
            TypingMode::Direct(DirectLayout::NepaliAlphabet),
        ),
        (PROP_KEY_MODE_ENGLISH, TypingMode::English),
    ];
    let sub_props = modes
        .iter()
        .map(|&(key, mode)| {
            let (sub_sym, sub_label) = mode_indicator(mode);
            let state = if mode == active_mode {
                PROP_STATE_CHECKED
            } else {
                PROP_STATE_UNCHECKED
            };
            ibus_property_variant(
                key,
                PROP_TYPE_RADIO,
                sub_label,
                sub_sym,
                "",
                sub_label,
                true,
                true,
                state,
                Vec::new(),
            )
        })
        .collect();

    ibus_property_variant(
        PROP_KEY_MODE_MENU,
        PROP_TYPE_MENU,
        label,
        symbol,
        "",
        "Akshar Nepali input mode",
        true,
        true,
        PROP_STATE_UNCHECKED,
        sub_props,
    )
}

/// Builds the quick "Learning" on/off toggle property for the IBus language bar.
pub fn build_learning_property(learning_enabled: bool) -> Value<'static> {
    let state = if learning_enabled {
        PROP_STATE_CHECKED
    } else {
        PROP_STATE_UNCHECKED
    };
    ibus_property_variant(
        PROP_KEY_LEARNING,
        PROP_TYPE_TOGGLE,
        "Learn my choices",
        if learning_enabled { "L" } else { "P" },
        "",
        "Turn off to stop reading or writing learned choices",
        true,
        true,
        state,
        Vec::new(),
    )
}

/// Builds the complete `IBusPropList` registered with `RegisterProperties`.
pub fn build_engine_prop_list(active_mode: TypingMode, learning_enabled: bool) -> Value<'static> {
    ibus_prop_list_variant(vec![
        build_mode_menu_property(active_mode),
        build_learning_property(learning_enabled),
    ])
}

/// Builds an `IBusEngineDesc` variant `(sa{sv}ssssssssussssssss)` for standalone registration.
pub fn ibus_engine_desc_variant(version: &str) -> Value<'static> {
    let s = StructureBuilder::new()
        .add_field("IBusEngineDesc")
        .add_field(empty_attachments())
        .add_field(IBUS_ENGINE_NAME)
        .add_field("Akshar Nepali")
        .add_field("Akshar Nepali Romanized and direct keyboard")
        .add_field("ne")
        .add_field("Apache-2.0")
        .add_field("The Akshar Contributors")
        .add_field("akshar-ibus")
        .add_field("default")
        .add_field(50u32) // rank
        .add_field("") // hotkeys
        .add_field("ने") // symbol
        .add_field("") // setup
        .add_field("") // layout_variant
        .add_field("") // layout_option
        .add_field(version.to_owned()) // version
        .add_field("akshar") // textdomain
        .add_field(PROP_KEY_MODE_MENU) // icon_prop_key
        .build()
        .expect("IBusEngineDesc structure is non-empty");
    Value::Structure(s)
}

/// Builds an `IBusComponent` variant `(sa{sv}ssssssssavav)` for `RegisterComponent`.
pub fn ibus_component_variant(exec_path: &str, version: &str) -> Value<'static> {
    let observed_paths: Vec<Value<'static>> = Vec::new();
    let engines: Vec<Value<'static>> = vec![ibus_engine_desc_variant(version)];
    let s = StructureBuilder::new()
        .add_field("IBusComponent")
        .add_field(empty_attachments())
        .add_field(IBUS_COMPONENT_NAME)
        .add_field("Akshar Nepali input method")
        .add_field(version.to_owned())
        .add_field("Apache-2.0")
        .add_field("The Akshar Contributors")
        .add_field("https://github.com/Rajsitaula/nepali-keyboard")
        .add_field(exec_path.to_owned())
        .add_field("akshar")
        .add_field(observed_paths)
        .add_field(engines)
        .build()
        .expect("IBusComponent structure is non-empty");
    Value::Structure(s)
}
