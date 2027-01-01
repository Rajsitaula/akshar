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

//! Shared desktop layer for Akshar on Linux, Windows, and macOS.
//!
//! Responsibilities:
//! - Read-only discovery and memory-mapped loading of shipped linguistic assets,
//!   plus a single construction entrypoint into [`akshar_core::AksharEngine`].
//! - Human-readable desktop settings persistence that preserves unknown keys
//!   and never crashes on or silently overwrites a damaged file.
//! - Atomic, cross-process-locked, mode-`0600` persistence of the Android-compatible
//!   learned TSV overlay (`learned-v1.tsv`) written only at quiet moments.
//! - Strictly offline (zero network code) and privacy-safe (typed text is never
//!   logged or included in error diagnostics).

#![deny(unsafe_code)]

pub mod assets;
#[cfg(feature = "dev-word-table-engine")]
pub mod dev_engine;
pub mod error;
pub mod learning;
mod mmap;
pub mod paths;
pub mod settings;

pub use assets::{
    build_engine, build_engine_or_stub, discover_assets, load_assets, AssetPaths, EngineKind,
};
#[cfg(feature = "dev-word-table-engine")]
pub use dev_engine::{build_dev_word_table_engine, build_dev_word_table_engine_with_delay};
pub use error::{DesktopError, DesktopResult};
pub use learning::{
    FlushOutcome, LearningStore, LoadOutcome, DEFAULT_QUIET_DEBOUNCE, LEARNED_FILE_NAME,
    LEARNED_TSV_HEADER, MAX_LEARNED_FILE_BYTES,
};
pub use paths::{resolve_windows_paths, AksharPaths, WindowsPathEnv};
pub use settings::{
    format_shortcut, parse_shortcut, DesktopMode, DesktopSettings, ListTheme, SettingsLoadOutcome,
    SettingsLoadStatus, SettingsStore, SettingsWarning, SETTINGS_FILE_NAME,
};
