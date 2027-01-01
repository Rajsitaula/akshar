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

//! Atomic, cross-process-safe persistence for Akshar's learned TSV overlay.
//!
//! Format matches Android's `PersonalizationStore.kt` and `UserLexiconOverlay.kt`
//! (`# akshar-user-lexicon v1`), bridged via `OverlayMutation::ImportLearnedTsv`
//! and `AksharEngine::export_learned_tsv`.
//!
//! Guarantees:
//! - Folder mode `0700`, file mode `0600` (including temp and lock files) on Unix.
//! - Atomic write via unique temp file in the same directory + `sync_all` + `rename`.
//! - Cross-process exclusive file lock (`std::fs::File::lock`) plus on-disk merge
//!   before write so two processes never corrupt or silently clobber each other.
//! - Written only at quiet moments (debounced) or explicit flush on focus-out/exit.
//! - When disabled (`enabled == false`), nothing is ever read, written, or created.
//! - `clear()` wipes the engine's learned history and deletes the file on disk.
//! - Typed text is never logged or included in errors.

use std::fmt;
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, Instant};

use akshar_core::{AksharEngine, CoreError, OverlayMutation};

use crate::error::{DesktopError, DesktopResult};
use crate::settings::{
    create_private_new, ensure_private_dir, open_private_lock, sync_dir_best_effort,
};

/// File name matching Android's `PersonalizationStore.FILE_NAME`.
pub const LEARNED_FILE_NAME: &str = "learned-v1.tsv";

/// Lock file name held exclusively during cross-process read/write/clear operations.
const LOCK_FILE_NAME: &str = "learned-v1.tsv.lock";

/// Canonical header line matching `UserLexiconOverlay.TSV_HEADER`.
pub const LEARNED_TSV_HEADER: &str = "# akshar-user-lexicon v1";

/// Maximum accepted learned TSV file size (2 MiB, matching Android `MAX_FILE_BYTES`).
pub const MAX_LEARNED_FILE_BYTES: u64 = 2 * 1024 * 1024;

/// Default quiet period before flushing dirty learning state to disk.
pub const DEFAULT_QUIET_DEBOUNCE: Duration = Duration::from_secs(2);

static TEMP_SEQ: AtomicU64 = AtomicU64::new(1);

/// Result of [`LearningStore::load_if_enabled`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LoadOutcome {
    /// Learning is switched off; disk was not touched.
    Disabled,
    /// File does not exist yet; nothing loaded.
    NotFound,
    /// File loaded and imported into the engine overlay.
    Loaded,
    /// File existed and validated, but `akshar-core` overlay still returned `Unsupported`.
    EngineUnsupported,
}

/// Result of [`LearningStore::flush_if_quiet`] or [`LearningStore::flush_now`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FlushOutcome {
    /// Learning is switched off; disk was not touched.
    Disabled,
    /// No pending changes or quiet period has not elapsed yet.
    SkippedNotDue,
    /// Exported state matched what is already on disk (or empty with no file).
    SkippedUnchanged,
    /// `akshar-core` overlay returned `Unsupported`; disk was not written.
    EngineUnsupported,
    /// Learned TSV was atomically written to disk.
    Written,
}

/// Manages `learned-v1.tsv` in one user personalization directory.
pub struct LearningStore {
    dir: PathBuf,
    enabled: bool,
    persist_usage_history: bool,
    debounce: Duration,
    dirty: bool,
    last_dirty_at: Option<Instant>,
    last_synced_tsv: Option<String>,
}

impl fmt::Debug for LearningStore {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("LearningStore")
            .field("dir", &self.dir)
            .field("enabled", &self.enabled)
            .field("persist_usage_history", &self.persist_usage_history)
            .field("debounce_ms", &self.debounce.as_millis())
            .field("dirty", &self.dirty)
            .field("has_synced_snapshot", &self.last_synced_tsv.is_some())
            .finish()
    }
}

impl LearningStore {
    /// Creates a learning store targeting `dir` (typically `AksharPaths::personalization_dir()`).
    ///
    /// Does not access the filesystem until enabled operations run.
    pub fn new(dir: impl Into<PathBuf>, enabled: bool, persist_usage_history: bool) -> Self {
        Self {
            dir: dir.into(),
            enabled,
            persist_usage_history,
            debounce: DEFAULT_QUIET_DEBOUNCE,
            dirty: false,
            last_dirty_at: None,
            last_synced_tsv: None,
        }
    }

    /// Overrides the quiet-moment debounce duration (useful in tests).
    pub fn with_debounce(mut self, debounce: Duration) -> Self {
        self.debounce = debounce;
        self
    }

    /// Directory containing `learned-v1.tsv`.
    pub fn dir(&self) -> &Path {
        &self.dir
    }

    /// Full path of `learned-v1.tsv`.
    pub fn file_path(&self) -> PathBuf {
        self.dir.join(LEARNED_FILE_NAME)
    }

    /// Returns whether learning persistence is currently enabled.
    pub const fn is_enabled(&self) -> bool {
        self.enabled
    }

    /// Returns whether in-memory overlay mutations are waiting to be flushed.
    pub const fn is_dirty(&self) -> bool {
        self.dirty
    }

    /// Toggles learning on or off.
    ///
    /// Switching off cancels any pending write without deleting the existing file
    /// and ensures no further disk reads or writes occur.
    pub fn set_enabled(&mut self, enabled: bool) {
        self.enabled = enabled;
        if !enabled {
            self.dirty = false;
            self.last_dirty_at = None;
        }
    }

    /// Updates whether `usage` history rows are written on export.
    pub fn set_persist_usage_history(&mut self, persist_usage_history: bool) {
        self.persist_usage_history = persist_usage_history;
    }

    /// Marks the overlay dirty after a learning mutation. Never performs disk I/O.
    pub fn mark_dirty(&mut self, now: Instant) {
        if !self.enabled {
            return;
        }
        self.dirty = true;
        self.last_dirty_at = Some(now);
    }

    /// Loads `learned-v1.tsv` into `engine` via `OverlayMutation::ImportLearnedTsv`.
    ///
    /// When disabled, performs zero filesystem operations and returns `Ok(LoadOutcome::Disabled)`.
    /// When the file does not exist, does not create the directory and returns `Ok(LoadOutcome::NotFound)`.
    pub fn load_if_enabled(&mut self, engine: &AksharEngine) -> DesktopResult<LoadOutcome> {
        if !self.enabled {
            return Ok(LoadOutcome::Disabled);
        }
        let path = self.file_path();
        if !path.exists() {
            return Ok(LoadOutcome::NotFound);
        }

        ensure_private_dir(&self.dir)?;
        let lock_path = self.dir.join(LOCK_FILE_NAME);
        let lock_file = open_private_lock(&lock_path)?;
        lock_file
            .lock_shared()
            .map_err(|e| DesktopError::io("lock learning file", &lock_path, e))?;

        let result = (|| -> DesktopResult<LoadOutcome> {
            let Some(text) = read_validated_tsv(&path)? else {
                return Ok(LoadOutcome::NotFound);
            };
            match engine.mutate_overlay(OverlayMutation::ImportLearnedTsv(text.clone())) {
                Ok(_) => {
                    self.last_synced_tsv = Some(text);
                    Ok(LoadOutcome::Loaded)
                }
                Err(CoreError::Unsupported { .. }) => Ok(LoadOutcome::EngineUnsupported),
                Err(err) => Err(DesktopError::Core(err)),
            }
        })();

        let _ = lock_file.unlock();
        result
    }

    /// Flushes dirty learned state only when `enabled`, `dirty`, and at least `debounce`
    /// has elapsed since the most recent mutation (a quiet typing moment).
    pub fn flush_if_quiet(
        &mut self,
        now: Instant,
        engine: &AksharEngine,
    ) -> DesktopResult<FlushOutcome> {
        if !self.enabled {
            return Ok(FlushOutcome::Disabled);
        }
        if !self.dirty {
            return Ok(FlushOutcome::SkippedNotDue);
        }
        let Some(since) = self.last_dirty_at else {
            return Ok(FlushOutcome::SkippedNotDue);
        };
        if now.saturating_duration_since(since) < self.debounce {
            return Ok(FlushOutcome::SkippedNotDue);
        }
        self.flush_now(engine)
    }

    /// Flushes learned state immediately under an exclusive cross-process lock.
    ///
    /// Before exporting, merges any newer on-disk changes written by another Akshar
    /// process via `ImportLearnedTsv`, then atomically replaces `learned-v1.tsv`
    /// with mode `0600` in a mode `0700` directory.
    ///
    /// When disabled, performs zero filesystem operations.
    pub fn flush_now(&mut self, engine: &AksharEngine) -> DesktopResult<FlushOutcome> {
        if !self.enabled {
            return Ok(FlushOutcome::Disabled);
        }
        if !self.dirty {
            return Ok(FlushOutcome::SkippedUnchanged);
        }

        // Probe engine export before creating directories if the engine is still stubbed.
        let initial_export = match engine.export_learned_tsv(self.persist_usage_history) {
            Ok(tsv) => tsv,
            Err(CoreError::Unsupported { .. }) => {
                self.dirty = false;
                self.last_dirty_at = None;
                return Ok(FlushOutcome::EngineUnsupported);
            }
            Err(err) => return Err(DesktopError::Core(err)),
        };

        let empty_tsv = format!("{LEARNED_TSV_HEADER}\n");
        let path = self.file_path();
        if initial_export == empty_tsv && !path.exists() {
            self.dirty = false;
            self.last_dirty_at = None;
            self.last_synced_tsv = Some(empty_tsv);
            return Ok(FlushOutcome::SkippedUnchanged);
        }

        ensure_private_dir(&self.dir)?;
        let lock_path = self.dir.join(LOCK_FILE_NAME);
        let lock_file = open_private_lock(&lock_path)?;
        lock_file
            .lock()
            .map_err(|e| DesktopError::io("lock learning file", &lock_path, e))?;

        let result = (|| -> DesktopResult<FlushOutcome> {
            // Merge any concurrent writer's updates from disk before exporting.
            let disk_tsv = read_validated_tsv(&path).unwrap_or_default();

            let final_tsv = if let Some(ref on_disk) = disk_tsv {
                if self.last_synced_tsv.as_deref() != Some(on_disk.as_str()) {
                    match engine.mutate_overlay(OverlayMutation::ImportLearnedTsv(on_disk.clone()))
                    {
                        Ok(_) => {}
                        Err(CoreError::Unsupported { .. }) => {
                            return Ok(FlushOutcome::EngineUnsupported);
                        }
                        Err(err) => return Err(DesktopError::Core(err)),
                    }
                    match engine.export_learned_tsv(self.persist_usage_history) {
                        Ok(tsv) => tsv,
                        Err(CoreError::Unsupported { .. }) => {
                            return Ok(FlushOutcome::EngineUnsupported);
                        }
                        Err(err) => return Err(DesktopError::Core(err)),
                    }
                } else {
                    initial_export
                }
            } else {
                initial_export
            };

            if !has_expected_header(final_tsv.as_bytes()) {
                return Err(DesktopError::DamagedLearningFile {
                    path: path.clone(),
                    reason: "engine exported TSV without expected header",
                });
            }

            if disk_tsv.as_deref() == Some(final_tsv.as_str()) {
                self.dirty = false;
                self.last_dirty_at = None;
                self.last_synced_tsv = Some(final_tsv);
                return Ok(FlushOutcome::SkippedUnchanged);
            }

            if final_tsv == empty_tsv && disk_tsv.is_none() {
                self.dirty = false;
                self.last_dirty_at = None;
                self.last_synced_tsv = Some(final_tsv);
                return Ok(FlushOutcome::SkippedUnchanged);
            }

            write_atomic_private(&self.dir, &path, final_tsv.as_bytes())?;
            self.dirty = false;
            self.last_dirty_at = None;
            self.last_synced_tsv = Some(final_tsv);
            Ok(FlushOutcome::Written)
        })();

        let _ = lock_file.unlock();
        result
    }

    /// Clears learned history inside `engine` and removes `learned-v1.tsv` from disk.
    pub fn clear(&mut self, engine: &AksharEngine) -> DesktopResult<()> {
        self.dirty = false;
        self.last_dirty_at = None;
        self.last_synced_tsv = None;

        match engine.mutate_overlay(OverlayMutation::ClearLearnedHistory) {
            Ok(_) | Err(CoreError::Unsupported { .. }) => {}
            Err(err) => return Err(DesktopError::Core(err)),
        }

        let path = self.file_path();
        if !self.dir.exists() {
            return Ok(());
        }

        let lock_path = self.dir.join(LOCK_FILE_NAME);
        let lock_file = open_private_lock(&lock_path)?;
        lock_file
            .lock()
            .map_err(|e| DesktopError::io("lock learning file for clear", &lock_path, e))?;

        let remove_res = (|| -> DesktopResult<()> {
            if let Err(err) = fs::remove_file(&path) {
                if err.kind() != std::io::ErrorKind::NotFound {
                    return Err(DesktopError::io("remove learning file", &path, err));
                }
            }
            // Clean up any stale temporary files left by a crashed process.
            if let Ok(entries) = fs::read_dir(&self.dir) {
                for entry in entries.flatten() {
                    if let Some(name) = entry.file_name().to_str() {
                        if name.starts_with(".learned-v1.tsv.") && name.ends_with(".tmp") {
                            let _ = fs::remove_file(entry.path());
                        }
                    }
                }
            }
            sync_dir_best_effort(&self.dir);
            Ok(())
        })();

        let _ = lock_file.unlock();
        remove_res
    }
}

/// Validates that `bytes` starts with `# akshar-user-lexicon v1` (matching Android
/// `PersonalizationStore.hasExpectedHeader`, tolerating an optional UTF-8 BOM and CRLF).
pub fn has_expected_header(bytes: &[u8]) -> bool {
    if bytes.is_empty() {
        return false;
    }
    let mut start = 0usize;
    if bytes.starts_with(&[0xEF, 0xBB, 0xBF]) {
        start = 3;
    }
    let mut line_end = start;
    while line_end < bytes.len() && bytes[line_end] != b'\n' {
        line_end += 1;
    }
    if line_end > start && bytes[line_end - 1] == b'\r' {
        line_end -= 1;
    }
    while start < line_end && bytes[start] == b' ' {
        start += 1;
    }
    while line_end > start && bytes[line_end - 1] == b' ' {
        line_end -= 1;
    }
    &bytes[start..line_end] == LEARNED_TSV_HEADER.as_bytes()
}

fn read_validated_tsv(path: &Path) -> DesktopResult<Option<String>> {
    let file = match File::open(path) {
        Ok(f) => f,
        Err(err) if err.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(err) => return Err(DesktopError::io("open learning file", path, err)),
    };
    let meta = file
        .metadata()
        .map_err(|e| DesktopError::io("stat learning file", path, e))?;
    if !meta.is_file() {
        return Err(DesktopError::DamagedLearningFile {
            path: path.to_path_buf(),
            reason: "learning path is not a regular file",
        });
    }
    if meta.len() > MAX_LEARNED_FILE_BYTES {
        return Err(DesktopError::DamagedLearningFile {
            path: path.to_path_buf(),
            reason: "learning file exceeds maximum size",
        });
    }

    let mut bytes = Vec::with_capacity(usize::try_from(meta.len()).unwrap_or(0));
    let mut limited = file.take(MAX_LEARNED_FILE_BYTES.saturating_add(1));
    limited
        .read_to_end(&mut bytes)
        .map_err(|e| DesktopError::io("read learning file", path, e))?;
    if bytes.len() as u64 > MAX_LEARNED_FILE_BYTES {
        return Err(DesktopError::DamagedLearningFile {
            path: path.to_path_buf(),
            reason: "learning file exceeds maximum size",
        });
    }
    if !has_expected_header(&bytes) {
        return Err(DesktopError::DamagedLearningFile {
            path: path.to_path_buf(),
            reason: "missing expected TSV header",
        });
    }
    let text = String::from_utf8(bytes).map_err(|_| DesktopError::DamagedLearningFile {
        path: path.to_path_buf(),
        reason: "learning file is not valid UTF-8",
    })?;
    Ok(Some(text))
}

fn write_atomic_private(dir: &Path, target: &Path, bytes: &[u8]) -> DesktopResult<()> {
    let pid = std::process::id();
    let seq = TEMP_SEQ.fetch_add(1, Ordering::Relaxed);
    let temp_path = dir.join(format!(".{LEARNED_FILE_NAME}.{pid}.{seq}.tmp"));

    let res = (|| -> DesktopResult<()> {
        let mut temp = create_private_new(&temp_path)?;
        temp.write_all(bytes)
            .map_err(|e| DesktopError::io("write learning temp", &temp_path, e))?;
        temp.sync_all()
            .map_err(|e| DesktopError::io("sync learning temp", &temp_path, e))?;
        drop(temp);

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            fs::set_permissions(&temp_path, fs::Permissions::from_mode(0o600))
                .map_err(|e| DesktopError::io("chmod learning temp", &temp_path, e))?;
        }

        fs::rename(&temp_path, target)
            .map_err(|e| DesktopError::io("rename learning file", target, e))?;
        sync_dir_best_effort(dir);
        Ok(())
    })();

    if res.is_err() {
        let _ = fs::remove_file(&temp_path);
    }
    res
}
