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

//! Linux IBus input method engine for Akshar.
//!
//! Pure safe Rust (`#![forbid(unsafe_code)]`) speaking the IBus D-Bus protocol
//! directly through `zbus`, layered strictly on top of `akshar-session` (typing
//! state machine) and `akshar-desktop` (asset loading, settings, learning file).
//! Nothing unrelated to IBus belongs in this crate so Fcitx5 can sit cleanly
//! beside it later.

#![forbid(unsafe_code)]

pub mod actor;
pub mod address;
pub mod field;
pub mod keymap;
pub mod protocol;
pub mod service;

pub use actor::{EngineHub, EngineHubConfig};
pub use address::resolve_ibus_address;
pub use field::{map_content_type, FieldClassification};
pub use keymap::{
    is_dead_keyval, is_ignored_key_event, keyval_to_text, map_evdev_keycode, map_ibus_modifiers,
    translate_key_event, RepeatTracker,
};
pub use protocol::{
    ibus_component_variant, ibus_engine_desc_variant, ibus_lookup_table_variant,
    ibus_prop_list_variant, ibus_property_variant, ibus_text_plain, ibus_text_underlined,
    parse_ibus_text, sanitize_display_text, IBUS_CAP_SURROUNDING_TEXT, IBUS_COMPONENT_NAME,
    IBUS_ENGINE_NAME, IBUS_ENGINE_PREEDIT_CLEAR, IBUS_ENGINE_PREEDIT_COMMIT, IBUS_FACTORY_PATH,
    IBUS_FORWARD_MASK, IBUS_IGNORED_MASK, IBUS_INPUT_HINT_PRIVATE, IBUS_RELEASE_MASK,
};
pub use service::{register_component, serve_ibus_engine, ServeOptions};
