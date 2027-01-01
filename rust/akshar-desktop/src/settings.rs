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

//! Human-readable desktop settings file (`settings.toml`).
//!
//! Guarantees:
//! - One human-readable file shared across Linux, Windows, and macOS.
//! - Unknown keys, unknown sections, comments, and line ordering are preserved on save.
//! - A damaged file (invalid UTF-8, oversized, syntax error, or invalid known value)
//!   never crashes and is never overwritten silently.

use std::collections::HashSet;
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

use akshar_session::{
    DirectLayout, InlineDisplay, PhysicalKey, SessionSettings, Shortcut, TypingMode,
};

use crate::error::{DesktopError, DesktopResult};

/// Default file name for Akshar desktop settings.
pub const SETTINGS_FILE_NAME: &str = "settings.toml";

/// Safety cap on the settings file size (1 MiB).
pub const MAX_SETTINGS_FILE_BYTES: u64 = 1024 * 1024;

static TEMP_COUNTER: AtomicU64 = AtomicU64::new(1);

/// Top-level typing mode stored in settings.
///
/// Separate from [`DirectLayout`] so switching between Romanized and Direct keeps
/// the user's preferred direct layout remembered.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum DesktopMode {
    #[default]
    RomanizedMixed,
    RomanizedNepaliOnly,
    Direct,
    English,
}

impl DesktopMode {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::RomanizedMixed => "romanized_mixed",
            Self::RomanizedNepaliOnly => "romanized_nepali_only",
            Self::Direct => "direct",
            Self::English => "english",
        }
    }

    pub fn parse(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_lowercase().as_str() {
            "romanized_mixed" | "romanized-mixed" | "mixed" => Some(Self::RomanizedMixed),
            "romanized_nepali_only" | "romanized-nepali-only" | "nepali_only" | "nepali-only" => {
                Some(Self::RomanizedNepaliOnly)
            }
            "direct" => Some(Self::Direct),
            "english" => Some(Self::English),
            _ => None,
        }
    }
}

/// Candidate popup theme preference (DESKTOP-DESIGN.md: light, dark, or follow system).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum ListTheme {
    #[default]
    System,
    Light,
    Dark,
}

impl ListTheme {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::System => "system",
            Self::Light => "light",
            Self::Dark => "dark",
        }
    }

    pub fn parse(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_lowercase().as_str() {
            "system" | "follow_system" | "follow-system" => Some(Self::System),
            "light" => Some(Self::Light),
            "dark" => Some(Self::Dark),
            _ => None,
        }
    }
}

/// User-facing desktop settings shared by Linux, Windows, and macOS hosts.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DesktopSettings {
    /// Active typing mode (`romanized_mixed`, `romanized_nepali_only`, `direct`, `english`).
    pub mode: DesktopMode,
    /// Preferred direct Devanagari layout used when `mode == DesktopMode::Direct`.
    pub layout: DirectLayout,
    /// Mode-switch shortcut (`None` disables in-session toggle).
    pub shortcut: Option<Shortcut>,
    /// Convert ASCII digits `0`..`9` to Nepali digits `०`..`९` in Romanized modes.
    pub nepali_digits: bool,
    /// Inline underlined letters while composing (`nepali` default or `roman`).
    pub inline_display: InlineDisplay,
    /// On/off switch for on-device learning (off means nothing is read or written).
    pub learning_enabled: bool,
    /// Maximum candidate rows shown in the lookup list (`1..=16`, default `5`).
    pub list_size: u8,
    /// Offer next-word suggestions when idle (off by default on desktop).
    pub next_word_suggestions: bool,
    /// Offer suggestions on direct Devanagari layouts (off by default).
    pub direct_layout_suggestions: bool,
    /// Pre-base `ि` reordering on Traditional Bakaman.
    pub bakaman_preeti_ikar_reorder: bool,
    /// Allow reading personal dictionary / learned data (ignored when `!learning_enabled`).
    pub use_personal_data: bool,
    /// Allow possibly offensive dictionary entries.
    pub allow_possibly_offensive: bool,
    /// Opt-in autocorrect forwarded to `akshar-core`.
    pub autocorrect_opt_in: bool,
    /// Bounded wait in milliseconds for an in-flight engine answer on commit keys.
    pub engine_wait_timeout_ms: u32,
    /// Whether `usage` rows are persisted in `learned-v1.tsv` (off by default, matching Android).
    pub persist_usage_history: bool,
    /// Candidate list theme (`system`, `light`, `dark`).
    pub theme: ListTheme,
}

impl Default for DesktopSettings {
    fn default() -> Self {
        Self {
            mode: DesktopMode::RomanizedMixed,
            layout: DirectLayout::TraditionalBakaman,
            shortcut: Some(Shortcut::DEFAULT_MODE_SWITCH),
            nepali_digits: false,
            inline_display: InlineDisplay::Nepali,
            learning_enabled: true,
            list_size: 5,
            next_word_suggestions: false,
            direct_layout_suggestions: false,
            bakaman_preeti_ikar_reorder: false,
            use_personal_data: true,
            allow_possibly_offensive: false,
            autocorrect_opt_in: false,
            engine_wait_timeout_ms: 25,
            persist_usage_history: false,
            theme: ListTheme::System,
        }
    }
}

impl DesktopSettings {
    /// Converts these desktop settings into [`akshar_session::SessionSettings`].
    pub fn to_session_settings(&self) -> SessionSettings {
        let mode = match self.mode {
            DesktopMode::RomanizedMixed => TypingMode::RomanizedMixed,
            DesktopMode::RomanizedNepaliOnly => TypingMode::RomanizedNepaliOnly,
            DesktopMode::Direct => TypingMode::Direct(self.layout),
            DesktopMode::English => TypingMode::English,
        };
        SessionSettings {
            mode,
            inline_display: self.inline_display,
            nepali_digits: self.nepali_digits,
            next_word_suggestions: self.next_word_suggestions,
            direct_layout_suggestions: self.direct_layout_suggestions,
            bakaman_preeti_ikar_reorder: self.bakaman_preeti_ikar_reorder,
            learning_enabled: self.learning_enabled,
            use_personal_data: self.use_personal_data,
            allow_possibly_offensive: self.allow_possibly_offensive,
            autocorrect_opt_in: self.autocorrect_opt_in,
            max_candidates: self.list_size.clamp(1, 16),
            mode_switch_shortcut: self.shortcut,
            engine_wait_timeout_ms: self.engine_wait_timeout_ms,
        }
    }

    /// Updates `mode` and `layout` from an active [`TypingMode`].
    pub fn apply_typing_mode(&mut self, typing_mode: TypingMode) {
        match typing_mode {
            TypingMode::RomanizedMixed => self.mode = DesktopMode::RomanizedMixed,
            TypingMode::RomanizedNepaliOnly => self.mode = DesktopMode::RomanizedNepaliOnly,
            TypingMode::Direct(layout) => {
                self.mode = DesktopMode::Direct;
                self.layout = layout;
            }
            TypingMode::English => self.mode = DesktopMode::English,
        }
    }
}

/// Non-fatal issue found while reading a settings file.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SettingsWarning {
    /// 1-based line number (0 for file-level errors like invalid UTF-8 or size limit).
    pub line: usize,
    /// Closed diagnostic description (never includes raw user values).
    pub reason: &'static str,
}

/// Outcome status of loading a settings file.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SettingsLoadStatus {
    /// File did not exist yet; defaults are active.
    DefaultNotFound,
    /// File parsed cleanly.
    Loaded,
    /// File was damaged; safe values were loaded and the file on disk was NOT modified.
    Damaged { warnings: Vec<SettingsWarning> },
}

/// Result returned by [`SettingsStore::load`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SettingsLoadOutcome {
    pub settings: DesktopSettings,
    pub status: SettingsLoadStatus,
}

#[derive(Debug, Clone)]
enum LineKind {
    Raw(String),
    Entry {
        section: String,
        key: String,
        raw_line: String,
    },
}

/// Persistent handle for one `settings.toml` file, preserving unknown keys and
/// refusing to silently overwrite a damaged file.
#[derive(Debug, Clone)]
pub struct SettingsStore {
    path: PathBuf,
    lines: Vec<LineKind>,
    damaged: bool,
}

impl SettingsStore {
    /// Creates a store targeting `path` without touching the filesystem.
    pub fn new(path: impl Into<PathBuf>) -> Self {
        Self {
            path: path.into(),
            lines: Vec::new(),
            damaged: false,
        }
    }

    /// Path of the settings file on disk.
    pub fn path(&self) -> &Path {
        &self.path
    }

    /// Returns `true` if the last load encountered a damaged file.
    pub const fn is_damaged(&self) -> bool {
        self.damaged
    }

    /// Loads settings from disk.
    ///
    /// Never panics and never overwrites a damaged file. If the file does not exist,
    /// returns defaults with [`SettingsLoadStatus::DefaultNotFound`].
    pub fn load(&mut self) -> SettingsLoadOutcome {
        self.lines.clear();
        self.damaged = false;

        let file = match File::open(&self.path) {
            Ok(f) => f,
            Err(err) if err.kind() == std::io::ErrorKind::NotFound => {
                return SettingsLoadOutcome {
                    settings: DesktopSettings::default(),
                    status: SettingsLoadStatus::DefaultNotFound,
                };
            }
            Err(_) => {
                self.damaged = true;
                return SettingsLoadOutcome {
                    settings: DesktopSettings::default(),
                    status: SettingsLoadStatus::Damaged {
                        warnings: vec![SettingsWarning {
                            line: 0,
                            reason: "could not open settings file",
                        }],
                    },
                };
            }
        };

        let mut bytes = Vec::new();
        let mut reader = file.take(MAX_SETTINGS_FILE_BYTES.saturating_add(1));
        if reader.read_to_end(&mut bytes).is_err() {
            self.damaged = true;
            return SettingsLoadOutcome {
                settings: DesktopSettings::default(),
                status: SettingsLoadStatus::Damaged {
                    warnings: vec![SettingsWarning {
                        line: 0,
                        reason: "could not read settings file",
                    }],
                },
            };
        }

        if bytes.len() as u64 > MAX_SETTINGS_FILE_BYTES {
            self.damaged = true;
            return SettingsLoadOutcome {
                settings: DesktopSettings::default(),
                status: SettingsLoadStatus::Damaged {
                    warnings: vec![SettingsWarning {
                        line: 0,
                        reason: "settings file exceeds size limit",
                    }],
                },
            };
        }

        let text = match String::from_utf8(bytes) {
            Ok(s) => s,
            Err(_) => {
                self.damaged = true;
                return SettingsLoadOutcome {
                    settings: DesktopSettings::default(),
                    status: SettingsLoadStatus::Damaged {
                        warnings: vec![SettingsWarning {
                            line: 0,
                            reason: "settings file is not valid UTF-8",
                        }],
                    },
                };
            }
        };

        let (settings, lines, warnings) = parse_document(&text);
        self.lines = lines;
        if warnings.is_empty() {
            SettingsLoadOutcome {
                settings,
                status: SettingsLoadStatus::Loaded,
            }
        } else {
            self.damaged = true;
            SettingsLoadOutcome {
                settings,
                status: SettingsLoadStatus::Damaged { warnings },
            }
        }
    }

    /// Atomically saves `settings`, preserving all unknown keys, sections, and comments.
    ///
    /// Refuses with [`DesktopError::SettingsDamagedWillNotOverwrite`] if the on-disk file
    /// was damaged when loaded, so a broken user file is never clobbered silently.
    pub fn save(&mut self, settings: &DesktopSettings) -> DesktopResult<()> {
        if self.damaged {
            return Err(DesktopError::SettingsDamagedWillNotOverwrite {
                path: self.path.clone(),
            });
        }
        self.write_atomic(settings)
    }

    /// Explicitly replaces even a previously damaged settings file (for an explicit user
    /// "reset settings" action).
    pub fn save_replacing_damaged(&mut self, settings: &DesktopSettings) -> DesktopResult<()> {
        if self.damaged {
            self.lines.clear();
            self.damaged = false;
        }
        self.write_atomic(settings)
    }

    fn write_atomic(&mut self, settings: &DesktopSettings) -> DesktopResult<()> {
        let rendered = render_document(&self.lines, settings);
        let parent = self
            .path
            .parent()
            .filter(|p| !p.as_os_str().is_empty())
            .unwrap_or_else(|| Path::new("."));
        ensure_private_dir(parent)?;

        let lock_path = parent.join(format!("{SETTINGS_FILE_NAME}.lock"));
        let lock_file = open_private_lock(&lock_path)?;
        lock_file
            .lock()
            .map_err(|e| DesktopError::io("lock settings", &lock_path, e))?;

        let pid = std::process::id();
        let seq = TEMP_COUNTER.fetch_add(1, Ordering::Relaxed);
        let temp_path = parent.join(format!(".{SETTINGS_FILE_NAME}.{pid}.{seq}.tmp"));

        let write_result = (|| -> DesktopResult<()> {
            let mut file = create_private_new(&temp_path)?;
            file.write_all(rendered.as_bytes())
                .map_err(|e| DesktopError::io("write settings temp", &temp_path, e))?;
            file.sync_all()
                .map_err(|e| DesktopError::io("sync settings temp", &temp_path, e))?;
            drop(file);
            replace_file_atomic(&temp_path, &self.path, "rename settings")?;
            sync_dir_best_effort(parent);
            Ok(())
        })();

        if write_result.is_err() {
            let _ = fs::remove_file(&temp_path);
        }

        let _ = lock_file.unlock();
        write_result?;

        let (_, reparsed_lines, _) = parse_document(&rendered);
        self.lines = reparsed_lines;
        self.damaged = false;
        Ok(())
    }
}

fn known_entries(settings: &DesktopSettings) -> Vec<(&'static str, String)> {
    let shortcut_str = match settings.shortcut {
        Some(sc) => format_shortcut(sc),
        None => String::from("none"),
    };
    let layout_str = format_direct_layout(settings.layout);
    let inline_str = match settings.inline_display {
        InlineDisplay::Nepali => "nepali",
        InlineDisplay::Roman => "roman",
    };

    vec![
        ("mode", quote_string(settings.mode.as_str())),
        ("layout", quote_string(layout_str)),
        ("shortcut", quote_string(&shortcut_str)),
        ("nepali_digits", settings.nepali_digits.to_string()),
        ("inline_display", quote_string(inline_str)),
        ("learning_enabled", settings.learning_enabled.to_string()),
        ("list_size", settings.list_size.clamp(1, 16).to_string()),
        (
            "next_word_suggestions",
            settings.next_word_suggestions.to_string(),
        ),
        (
            "direct_layout_suggestions",
            settings.direct_layout_suggestions.to_string(),
        ),
        (
            "bakaman_preeti_ikar_reorder",
            settings.bakaman_preeti_ikar_reorder.to_string(),
        ),
        ("use_personal_data", settings.use_personal_data.to_string()),
        (
            "allow_possibly_offensive",
            settings.allow_possibly_offensive.to_string(),
        ),
        (
            "autocorrect_opt_in",
            settings.autocorrect_opt_in.to_string(),
        ),
        (
            "engine_wait_timeout_ms",
            settings.engine_wait_timeout_ms.to_string(),
        ),
        (
            "persist_usage_history",
            settings.persist_usage_history.to_string(),
        ),
        ("theme", quote_string(settings.theme.as_str())),
    ]
}

fn render_document(existing_lines: &[LineKind], settings: &DesktopSettings) -> String {
    let entries = known_entries(settings);
    let mut written: HashSet<&'static str> = HashSet::new();
    let mut out_lines: Vec<String> = Vec::new();

    if existing_lines.is_empty() {
        out_lines.push(String::from("# Akshar desktop settings"));
        for (k, v) in &entries {
            out_lines.push(format!("{k} = {v}"));
        }
        let mut s = out_lines.join("\n");
        s.push('\n');
        return s;
    }

    // Track where root-level entries end so newly added known keys are inserted
    // before any unknown `[section]` headers.
    let mut first_section_idx: Option<usize> = None;

    for line in existing_lines {
        match line {
            LineKind::Raw(raw) => {
                if first_section_idx.is_none() && raw.trim_start().starts_with('[') {
                    first_section_idx = Some(out_lines.len());
                }
                out_lines.push(raw.clone());
            }
            LineKind::Entry {
                section,
                key,
                raw_line,
            } => {
                if section.is_empty() {
                    if let Some((known_key, formatted_val)) =
                        entries.iter().find(|(k, _)| *k == key.as_str())
                    {
                        if written.insert(*known_key) {
                            out_lines.push(format!("{known_key} = {formatted_val}"));
                        }
                        continue;
                    }
                }
                out_lines.push(raw_line.clone());
            }
        }
    }

    let missing: Vec<String> = entries
        .iter()
        .filter(|(k, _)| !written.contains(*k))
        .map(|(k, v)| format!("{k} = {v}"))
        .collect();

    if !missing.is_empty() {
        match first_section_idx {
            Some(idx) => {
                let mut insert_at = idx;
                while insert_at > 0 && out_lines[insert_at - 1].trim().is_empty() {
                    insert_at -= 1;
                }
                out_lines.splice(insert_at..insert_at, missing);
            }
            None => {
                out_lines.extend(missing);
            }
        }
    }

    let mut s = out_lines.join("\n");
    if !s.ends_with('\n') {
        s.push('\n');
    }
    s
}

fn parse_document(text: &str) -> (DesktopSettings, Vec<LineKind>, Vec<SettingsWarning>) {
    let mut settings = DesktopSettings::default();
    let mut lines = Vec::new();
    let mut warnings = Vec::new();
    let mut current_section = String::new();

    for (idx, raw_line) in text.lines().enumerate() {
        let line_no = idx + 1;
        let line = if idx == 0 {
            raw_line.strip_prefix('\u{FEFF}').unwrap_or(raw_line)
        } else {
            raw_line
        };
        let trimmed = line.trim();

        if trimmed.is_empty() || trimmed.starts_with('#') {
            lines.push(LineKind::Raw(line.to_owned()));
            continue;
        }

        if let Some(after_open) = trimmed.strip_prefix('[') {
            let header_part = strip_inline_comment(after_open).trim();
            if let Some(section_name) = header_part.strip_suffix(']') {
                let name = section_name.trim();
                if name.is_empty() {
                    warnings.push(SettingsWarning {
                        line: line_no,
                        reason: "empty section header",
                    });
                } else {
                    current_section = name.to_owned();
                }
            } else {
                warnings.push(SettingsWarning {
                    line: line_no,
                    reason: "unclosed section header",
                });
            }
            lines.push(LineKind::Raw(line.to_owned()));
            continue;
        }

        let Some((raw_key, raw_val_with_comment)) = line.split_once('=') else {
            warnings.push(SettingsWarning {
                line: line_no,
                reason: "expected key = value",
            });
            lines.push(LineKind::Raw(line.to_owned()));
            continue;
        };

        let key = raw_key.trim();
        if key.is_empty()
            || !key
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '-' | '.'))
        {
            warnings.push(SettingsWarning {
                line: line_no,
                reason: "invalid setting key",
            });
            lines.push(LineKind::Raw(line.to_owned()));
            continue;
        }

        let val_token = match parse_value_token(raw_val_with_comment) {
            Ok(v) => v,
            Err(reason) => {
                warnings.push(SettingsWarning {
                    line: line_no,
                    reason,
                });
                lines.push(LineKind::Raw(line.to_owned()));
                continue;
            }
        };

        lines.push(LineKind::Entry {
            section: current_section.clone(),
            key: key.to_owned(),
            raw_line: line.to_owned(),
        });

        // Unknown sections and unknown keys are preserved untouched without warning.
        if !current_section.is_empty() {
            continue;
        }

        apply_known_setting(&mut settings, key, &val_token, line_no, &mut warnings);
    }

    (settings, lines, warnings)
}

#[derive(Debug, Clone, PartialEq, Eq)]
enum ParsedValue {
    Str(String),
    Bare(String),
}

impl ParsedValue {
    fn as_str(&self) -> &str {
        match self {
            Self::Str(s) | Self::Bare(s) => s.as_str(),
        }
    }
}

fn strip_inline_comment(s: &str) -> &str {
    match s.find('#') {
        Some(pos) => &s[..pos],
        None => s,
    }
}

fn parse_value_token(raw: &str) -> Result<ParsedValue, &'static str> {
    let trimmed = raw.trim_start();
    if trimmed.is_empty() {
        return Err("missing value");
    }
    if let Some(rest) = trimmed.strip_prefix('"') {
        let mut out = String::new();
        let mut chars = rest.chars();
        let mut closed = false;
        while let Some(ch) = chars.next() {
            match ch {
                '"' => {
                    closed = true;
                    break;
                }
                '\\' => {
                    let Some(esc) = chars.next() else {
                        return Err("unterminated escape sequence");
                    };
                    match esc {
                        '"' => out.push('"'),
                        '\\' => out.push('\\'),
                        'n' => out.push('\n'),
                        'r' => out.push('\r'),
                        't' => out.push('\t'),
                        _ => return Err("invalid escape sequence"),
                    }
                }
                other => out.push(other),
            }
        }
        if !closed {
            return Err("unclosed string literal");
        }
        let trailing = chars.as_str().trim();
        if !trailing.is_empty() && !trailing.starts_with('#') {
            return Err("unexpected trailing characters after string");
        }
        return Ok(ParsedValue::Str(out));
    }

    let bare = strip_inline_comment(trimmed).trim();
    if bare.is_empty() {
        return Err("missing value");
    }
    Ok(ParsedValue::Bare(bare.to_owned()))
}

fn quote_string(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 2);
    out.push('"');
    for ch in s.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            other => out.push(other),
        }
    }
    out.push('"');
    out
}

fn parse_bool(val: &ParsedValue) -> Option<bool> {
    match val.as_str().trim().to_ascii_lowercase().as_str() {
        "true" => Some(true),
        "false" => Some(false),
        _ => None,
    }
}

fn apply_known_setting(
    settings: &mut DesktopSettings,
    key: &str,
    val: &ParsedValue,
    line: usize,
    warnings: &mut Vec<SettingsWarning>,
) {
    match key {
        "mode" => match DesktopMode::parse(val.as_str()) {
            Some(mode) => settings.mode = mode,
            None => warnings.push(SettingsWarning {
                line,
                reason: "invalid typing mode",
            }),
        },
        "layout" => match parse_direct_layout(val.as_str()) {
            Some(layout) => settings.layout = layout,
            None => warnings.push(SettingsWarning {
                line,
                reason: "invalid direct layout",
            }),
        },
        "shortcut" => match parse_shortcut(val.as_str()) {
            Ok(shortcut) => settings.shortcut = shortcut,
            Err(reason) => warnings.push(SettingsWarning { line, reason }),
        },
        "nepali_digits" => match parse_bool(val) {
            Some(v) => settings.nepali_digits = v,
            None => warnings.push(SettingsWarning {
                line,
                reason: "expected boolean for nepali_digits",
            }),
        },
        "inline_display" => match val.as_str().trim().to_ascii_lowercase().as_str() {
            "nepali" => settings.inline_display = InlineDisplay::Nepali,
            "roman" => settings.inline_display = InlineDisplay::Roman,
            _ => warnings.push(SettingsWarning {
                line,
                reason: "invalid inline_display value",
            }),
        },
        "learning_enabled" => match parse_bool(val) {
            Some(v) => settings.learning_enabled = v,
            None => warnings.push(SettingsWarning {
                line,
                reason: "expected boolean for learning_enabled",
            }),
        },
        "list_size" => match val.as_str().parse::<u8>() {
            Ok(n) if (1..=16).contains(&n) => settings.list_size = n,
            _ => warnings.push(SettingsWarning {
                line,
                reason: "list_size must be an integer between 1 and 16",
            }),
        },
        "next_word_suggestions" => match parse_bool(val) {
            Some(v) => settings.next_word_suggestions = v,
            None => warnings.push(SettingsWarning {
                line,
                reason: "expected boolean for next_word_suggestions",
            }),
        },
        "direct_layout_suggestions" => match parse_bool(val) {
            Some(v) => settings.direct_layout_suggestions = v,
            None => warnings.push(SettingsWarning {
                line,
                reason: "expected boolean for direct_layout_suggestions",
            }),
        },
        "bakaman_preeti_ikar_reorder" => match parse_bool(val) {
            Some(v) => settings.bakaman_preeti_ikar_reorder = v,
            None => warnings.push(SettingsWarning {
                line,
                reason: "expected boolean for bakaman_preeti_ikar_reorder",
            }),
        },
        "use_personal_data" => match parse_bool(val) {
            Some(v) => settings.use_personal_data = v,
            None => warnings.push(SettingsWarning {
                line,
                reason: "expected boolean for use_personal_data",
            }),
        },
        "allow_possibly_offensive" => match parse_bool(val) {
            Some(v) => settings.allow_possibly_offensive = v,
            None => warnings.push(SettingsWarning {
                line,
                reason: "expected boolean for allow_possibly_offensive",
            }),
        },
        "autocorrect_opt_in" => match parse_bool(val) {
            Some(v) => settings.autocorrect_opt_in = v,
            None => warnings.push(SettingsWarning {
                line,
                reason: "expected boolean for autocorrect_opt_in",
            }),
        },
        "engine_wait_timeout_ms" => match val.as_str().parse::<u32>() {
            Ok(ms) if ms <= 1_000 => settings.engine_wait_timeout_ms = ms,
            _ => warnings.push(SettingsWarning {
                line,
                reason: "engine_wait_timeout_ms must be between 0 and 1000",
            }),
        },
        "persist_usage_history" => match parse_bool(val) {
            Some(v) => settings.persist_usage_history = v,
            None => warnings.push(SettingsWarning {
                line,
                reason: "expected boolean for persist_usage_history",
            }),
        },
        "theme" => match ListTheme::parse(val.as_str()) {
            Some(theme) => settings.theme = theme,
            None => warnings.push(SettingsWarning {
                line,
                reason: "invalid theme value",
            }),
        },
        // Unknown keys are intentionally accepted and preserved untouched.
        _ => {}
    }
}

pub(crate) fn format_direct_layout(layout: DirectLayout) -> &'static str {
    match layout {
        DirectLayout::TraditionalBakaman => "traditional_bakaman",
        DirectLayout::PreetiHalfShift => "preeti_half_shift",
        DirectLayout::UnicodePhonetic => "unicode_phonetic",
        DirectLayout::NepaliAlphabet => "nepali_alphabet",
    }
}

pub(crate) fn parse_direct_layout(raw: &str) -> Option<DirectLayout> {
    match raw.trim().to_ascii_lowercase().as_str() {
        "traditional_bakaman" | "traditional-bakaman" | "bakaman" | "traditional" => {
            Some(DirectLayout::TraditionalBakaman)
        }
        "preeti_half_shift" | "preeti-half-shift" | "preeti" => Some(DirectLayout::PreetiHalfShift),
        "unicode_phonetic" | "unicode-phonetic" | "phonetic" => Some(DirectLayout::UnicodePhonetic),
        "nepali_alphabet" | "nepali-alphabet" | "alphabet" => Some(DirectLayout::NepaliAlphabet),
        _ => None,
    }
}

/// Formats a [`Shortcut`] into a canonical human-readable string like `"Ctrl+Shift+Space"`.
pub fn format_shortcut(shortcut: Shortcut) -> String {
    let mut parts: Vec<String> = Vec::with_capacity(5);
    if shortcut.ctrl {
        parts.push(String::from("Ctrl"));
    }
    if shortcut.alt {
        parts.push(String::from("Alt"));
    }
    if shortcut.shift {
        parts.push(String::from("Shift"));
    }
    if shortcut.meta {
        parts.push(String::from("Super"));
    }
    parts.push(format_physical_key(shortcut.key));
    parts.join("+")
}

/// Parses a human-readable shortcut string such as `"Ctrl+Shift+Space"`, `"Alt+Backquote"`,
/// or `"none"`. Rejects reserved system shortcuts via [`Shortcut::validated`].
pub fn parse_shortcut(raw: &str) -> Result<Option<Shortcut>, &'static str> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.eq_ignore_ascii_case("none")
        || trimmed.eq_ignore_ascii_case("disabled")
    {
        return Ok(None);
    }

    let mut ctrl = false;
    let mut alt = false;
    let mut shift = false;
    let mut meta = false;
    let mut key: Option<PhysicalKey> = None;

    for part in trimmed.split('+') {
        let token = part.trim();
        if token.is_empty() {
            return Err("empty token in shortcut");
        }
        match token.to_ascii_lowercase().as_str() {
            "ctrl" | "control" => ctrl = true,
            "alt" | "option" => alt = true,
            "shift" => shift = true,
            "super" | "meta" | "cmd" | "command" | "win" => meta = true,
            other => {
                if key.is_some() {
                    return Err("multiple keys in shortcut");
                }
                let parsed = parse_physical_key(other).ok_or("unknown key in shortcut")?;
                key = Some(parsed);
            }
        }
    }

    let key = key.ok_or("shortcut missing primary key")?;
    let validated = Shortcut::validated(key, ctrl, alt, shift, meta)
        .ok_or("shortcut is reserved by the operating system or invalid")?;
    Ok(Some(validated))
}

fn format_physical_key(key: PhysicalKey) -> String {
    match key {
        PhysicalKey::Backquote => String::from("Backquote"),
        PhysicalKey::Digit0 => String::from("0"),
        PhysicalKey::Digit1 => String::from("1"),
        PhysicalKey::Digit2 => String::from("2"),
        PhysicalKey::Digit3 => String::from("3"),
        PhysicalKey::Digit4 => String::from("4"),
        PhysicalKey::Digit5 => String::from("5"),
        PhysicalKey::Digit6 => String::from("6"),
        PhysicalKey::Digit7 => String::from("7"),
        PhysicalKey::Digit8 => String::from("8"),
        PhysicalKey::Digit9 => String::from("9"),
        PhysicalKey::Minus => String::from("Minus"),
        PhysicalKey::Equal => String::from("Equal"),
        PhysicalKey::KeyA => String::from("A"),
        PhysicalKey::KeyB => String::from("B"),
        PhysicalKey::KeyC => String::from("C"),
        PhysicalKey::KeyD => String::from("D"),
        PhysicalKey::KeyE => String::from("E"),
        PhysicalKey::KeyF => String::from("F"),
        PhysicalKey::KeyG => String::from("G"),
        PhysicalKey::KeyH => String::from("H"),
        PhysicalKey::KeyI => String::from("I"),
        PhysicalKey::KeyJ => String::from("J"),
        PhysicalKey::KeyK => String::from("K"),
        PhysicalKey::KeyL => String::from("L"),
        PhysicalKey::KeyM => String::from("M"),
        PhysicalKey::KeyN => String::from("N"),
        PhysicalKey::KeyO => String::from("O"),
        PhysicalKey::KeyP => String::from("P"),
        PhysicalKey::KeyQ => String::from("Q"),
        PhysicalKey::KeyR => String::from("R"),
        PhysicalKey::KeyS => String::from("S"),
        PhysicalKey::KeyT => String::from("T"),
        PhysicalKey::KeyU => String::from("U"),
        PhysicalKey::KeyV => String::from("V"),
        PhysicalKey::KeyW => String::from("W"),
        PhysicalKey::KeyX => String::from("X"),
        PhysicalKey::KeyY => String::from("Y"),
        PhysicalKey::KeyZ => String::from("Z"),
        PhysicalKey::BracketLeft => String::from("BracketLeft"),
        PhysicalKey::BracketRight => String::from("BracketRight"),
        PhysicalKey::Backslash => String::from("Backslash"),
        PhysicalKey::Semicolon => String::from("Semicolon"),
        PhysicalKey::Quote => String::from("Quote"),
        PhysicalKey::Comma => String::from("Comma"),
        PhysicalKey::Period => String::from("Period"),
        PhysicalKey::Slash => String::from("Slash"),
        PhysicalKey::Space => String::from("Space"),
        PhysicalKey::Enter => String::from("Enter"),
        PhysicalKey::Tab => String::from("Tab"),
        PhysicalKey::Escape => String::from("Escape"),
        PhysicalKey::Backspace => String::from("Backspace"),
        PhysicalKey::Delete => String::from("Delete"),
        PhysicalKey::Insert => String::from("Insert"),
        PhysicalKey::Home => String::from("Home"),
        PhysicalKey::End => String::from("End"),
        PhysicalKey::PageUp => String::from("PageUp"),
        PhysicalKey::PageDown => String::from("PageDown"),
        PhysicalKey::ArrowUp => String::from("Up"),
        PhysicalKey::ArrowDown => String::from("Down"),
        PhysicalKey::ArrowLeft => String::from("Left"),
        PhysicalKey::ArrowRight => String::from("Right"),
        PhysicalKey::Function(n) => format!("F{n}"),
        PhysicalKey::Other(code) => format!("KeyCode({code})"),
        _ => String::from("Space"),
    }
}

fn parse_physical_key(lower: &str) -> Option<PhysicalKey> {
    if let Some(rest) = lower.strip_prefix('f') {
        if let Ok(n) = rest.parse::<u8>() {
            if (1..=24).contains(&n) {
                return Some(PhysicalKey::Function(n));
            }
        }
    }
    Some(match lower {
        "space" => PhysicalKey::Space,
        "backquote" | "grave" | "`" => PhysicalKey::Backquote,
        "minus" | "-" => PhysicalKey::Minus,
        "equal" | "=" => PhysicalKey::Equal,
        "bracketleft" | "[" => PhysicalKey::BracketLeft,
        "bracketright" | "]" => PhysicalKey::BracketRight,
        "backslash" | "\\" => PhysicalKey::Backslash,
        "semicolon" | ";" => PhysicalKey::Semicolon,
        "quote" | "'" => PhysicalKey::Quote,
        "comma" | "," => PhysicalKey::Comma,
        "period" | "." => PhysicalKey::Period,
        "slash" | "/" => PhysicalKey::Slash,
        "enter" | "return" => PhysicalKey::Enter,
        "tab" => PhysicalKey::Tab,
        "escape" | "esc" => PhysicalKey::Escape,
        "backspace" => PhysicalKey::Backspace,
        "delete" | "del" => PhysicalKey::Delete,
        "insert" | "ins" => PhysicalKey::Insert,
        "home" => PhysicalKey::Home,
        "end" => PhysicalKey::End,
        "pageup" | "pgup" => PhysicalKey::PageUp,
        "pagedown" | "pgdn" => PhysicalKey::PageDown,
        "up" | "arrowup" => PhysicalKey::ArrowUp,
        "down" | "arrowdown" => PhysicalKey::ArrowDown,
        "left" | "arrowleft" => PhysicalKey::ArrowLeft,
        "right" | "arrowright" => PhysicalKey::ArrowRight,
        "0" | "digit0" => PhysicalKey::Digit0,
        "1" | "digit1" => PhysicalKey::Digit1,
        "2" | "digit2" => PhysicalKey::Digit2,
        "3" | "digit3" => PhysicalKey::Digit3,
        "4" | "digit4" => PhysicalKey::Digit4,
        "5" | "digit5" => PhysicalKey::Digit5,
        "6" | "digit6" => PhysicalKey::Digit6,
        "7" | "digit7" => PhysicalKey::Digit7,
        "8" | "digit8" => PhysicalKey::Digit8,
        "9" | "digit9" => PhysicalKey::Digit9,
        "a" | "keya" => PhysicalKey::KeyA,
        "b" | "keyb" => PhysicalKey::KeyB,
        "c" | "keyc" => PhysicalKey::KeyC,
        "d" | "keyd" => PhysicalKey::KeyD,
        "e" | "keye" => PhysicalKey::KeyE,
        "f" | "keyf" => PhysicalKey::KeyF,
        "g" | "keyg" => PhysicalKey::KeyG,
        "h" | "keyh" => PhysicalKey::KeyH,
        "i" | "keyi" => PhysicalKey::KeyI,
        "j" | "keyj" => PhysicalKey::KeyJ,
        "k" | "keyk" => PhysicalKey::KeyK,
        "l" | "keyl" => PhysicalKey::KeyL,
        "m" | "keym" => PhysicalKey::KeyM,
        "n" | "keyn" => PhysicalKey::KeyN,
        "o" | "keyo" => PhysicalKey::KeyO,
        "p" | "keyp" => PhysicalKey::KeyP,
        "q" | "keyq" => PhysicalKey::KeyQ,
        "r" | "keyr" => PhysicalKey::KeyR,
        "s" | "keys" => PhysicalKey::KeyS,
        "t" | "keyt" => PhysicalKey::KeyT,
        "u" | "keyu" => PhysicalKey::KeyU,
        "v" | "keyv" => PhysicalKey::KeyV,
        "w" | "keyw" => PhysicalKey::KeyW,
        "x" | "keyx" => PhysicalKey::KeyX,
        "y" | "keyy" => PhysicalKey::KeyY,
        "z" | "keyz" => PhysicalKey::KeyZ,
        _ => return None,
    })
}

pub(crate) fn ensure_private_dir(dir: &Path) -> DesktopResult<()> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::{DirBuilderExt, PermissionsExt};
        if !dir.exists() {
            let mut builder = fs::DirBuilder::new();
            builder.recursive(true).mode(0o700);
            builder
                .create(dir)
                .map_err(|e| DesktopError::io("create private dir", dir, e))?;
        }
        fs::set_permissions(dir, fs::Permissions::from_mode(0o700))
            .map_err(|e| DesktopError::io("chmod private dir", dir, e))?;
        Ok(())
    }
    #[cfg(not(unix))]
    {
        if !dir.exists() {
            fs::create_dir_all(dir).map_err(|e| DesktopError::io("create dir", dir, e))?;
        }
        Ok(())
    }
}

pub(crate) fn create_private_new(path: &Path) -> DesktopResult<File> {
    let mut opts = OpenOptions::new();
    opts.write(true).create_new(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        opts.mode(0o600);
    }
    opts.open(path)
        .map_err(|e| DesktopError::io("create temp file", path, e))
}

pub(crate) fn open_private_lock(path: &Path) -> DesktopResult<File> {
    let mut opts = OpenOptions::new();
    opts.read(true).write(true).create(true).truncate(false);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        opts.mode(0o600);
    }
    #[cfg(windows)]
    {
        use std::os::windows::fs::OpenOptionsExt;
        // FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE so concurrent
        // lockers can open the lock file handle and coordinate via LockFileEx.
        opts.share_mode(0x0000_0001 | 0x0000_0002 | 0x0000_0004);
    }
    let file = opts
        .open(path)
        .map_err(|e| DesktopError::io("open lock file", path, e))?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = fs::set_permissions(path, fs::Permissions::from_mode(0o600));
    }
    Ok(file)
}

/// Replaces `target` with `temp_path`.
///
/// On Windows, `std::fs::rename` calls `MoveFileExW(..., MOVEFILE_REPLACE_EXISTING)`,
/// which can transiently return `ERROR_ACCESS_DENIED` (5) or `ERROR_SHARING_VIOLATION`
/// (32) when an antivirus scanner briefly inspects the newly written temp file. We
/// retry with a bounded short backoff before failing.
pub(crate) fn replace_file_atomic(
    temp_path: &Path,
    target: &Path,
    op: &'static str,
) -> DesktopResult<()> {
    #[cfg(windows)]
    {
        const RETRY_DELAYS_MS: [u64; 5] = [5, 10, 20, 40, 80];
        let mut last_err = None;
        for delay_ms in std::iter::once(0).chain(RETRY_DELAYS_MS) {
            if delay_ms > 0 {
                std::thread::sleep(std::time::Duration::from_millis(delay_ms));
            }
            match fs::rename(temp_path, target) {
                Ok(()) => return Ok(()),
                Err(err) => {
                    let retryable = matches!(err.raw_os_error(), Some(5) | Some(32))
                        || err.kind() == std::io::ErrorKind::PermissionDenied;
                    last_err = Some(err);
                    if !retryable {
                        break;
                    }
                }
            }
        }
        Err(DesktopError::io(
            op,
            target,
            last_err.unwrap_or_else(|| std::io::Error::other("rename failed")),
        ))
    }
    #[cfg(not(windows))]
    {
        fs::rename(temp_path, target).map_err(|e| DesktopError::io(op, target, e))
    }
}

pub(crate) fn sync_dir_best_effort(dir: &Path) {
    #[cfg(unix)]
    {
        if let Ok(d) = File::open(dir) {
            let _ = d.sync_all();
        }
    }
    #[cfg(not(unix))]
    {
        let _ = dir;
    }
}
