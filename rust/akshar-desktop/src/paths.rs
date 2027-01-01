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

//! Cross-platform directory resolution for Linux, macOS, and Windows desktop hosts.

use std::env;
use std::path::{Path, PathBuf};

use crate::learning::LEARNED_FILE_NAME;
use crate::settings::SETTINGS_FILE_NAME;

/// Subdirectory inside the user state/data root holding the learned TSV file.
pub const PERSONALIZATION_DIR_NAME: &str = "personalization";

/// Resolved desktop paths for Akshar configuration, learned state, and read-only data.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AksharPaths {
    /// Directory containing `settings.toml`.
    pub config_dir: PathBuf,
    /// Directory containing `personalization/learned-v1.tsv`.
    pub state_dir: PathBuf,
    /// Ordered candidate directories searched read-only for shipped linguistic data.
    pub data_search_dirs: Vec<PathBuf>,
}

impl AksharPaths {
    /// Constructs paths from explicit roots (useful for tests and sandboxed runners).
    pub fn from_roots(
        config_dir: impl Into<PathBuf>,
        state_dir: impl Into<PathBuf>,
        data_search_dirs: Vec<PathBuf>,
    ) -> Self {
        Self {
            config_dir: config_dir.into(),
            state_dir: state_dir.into(),
            data_search_dirs,
        }
    }

    /// Resolves standard per-OS user and installation paths from environment variables.
    ///
    /// Never touches the filesystem and never panics when environment variables are absent.
    pub fn resolve(extra_data_dir: Option<&Path>) -> Option<Self> {
        let config_dir = resolve_config_dir()?;
        let state_dir = resolve_state_dir().unwrap_or_else(|| config_dir.clone());
        let data_search_dirs = resolve_data_search_dirs(extra_data_dir);
        Some(Self {
            config_dir,
            state_dir,
            data_search_dirs,
        })
    }

    /// Path to the human-readable desktop settings file (`settings.toml`).
    pub fn settings_file(&self) -> PathBuf {
        self.config_dir.join(SETTINGS_FILE_NAME)
    }

    /// Directory containing the user's learned TSV file (`personalization/`).
    pub fn personalization_dir(&self) -> PathBuf {
        self.state_dir.join(PERSONALIZATION_DIR_NAME)
    }

    /// Full path to `learned-v1.tsv`.
    pub fn learned_file(&self) -> PathBuf {
        self.personalization_dir().join(LEARNED_FILE_NAME)
    }
}

fn non_empty_env_path(key: &str) -> Option<PathBuf> {
    let val = env::var_os(key)?;
    if val.is_empty() {
        return None;
    }
    Some(PathBuf::from(val))
}

#[cfg(target_os = "windows")]
fn resolve_config_dir() -> Option<PathBuf> {
    non_empty_env_path("APPDATA")
        .or_else(|| non_empty_env_path("LOCALAPPDATA"))
        .or_else(|| non_empty_env_path("USERPROFILE").map(|h| h.join("AppData").join("Roaming")))
        .map(|base| base.join("Akshar"))
}

#[cfg(target_os = "macos")]
fn resolve_config_dir() -> Option<PathBuf> {
    non_empty_env_path("HOME").map(|h| h.join("Library").join("Application Support").join("Akshar"))
}

#[cfg(not(any(target_os = "windows", target_os = "macos")))]
fn resolve_config_dir() -> Option<PathBuf> {
    if let Some(xdg) = non_empty_env_path("XDG_CONFIG_HOME") {
        return Some(xdg.join("akshar"));
    }
    non_empty_env_path("HOME").map(|h| h.join(".config").join("akshar"))
}

#[cfg(target_os = "windows")]
fn resolve_state_dir() -> Option<PathBuf> {
    non_empty_env_path("LOCALAPPDATA")
        .or_else(|| non_empty_env_path("APPDATA"))
        .or_else(|| non_empty_env_path("USERPROFILE").map(|h| h.join("AppData").join("Local")))
        .map(|base| base.join("Akshar"))
}

#[cfg(target_os = "macos")]
fn resolve_state_dir() -> Option<PathBuf> {
    resolve_config_dir()
}

#[cfg(not(any(target_os = "windows", target_os = "macos")))]
fn resolve_state_dir() -> Option<PathBuf> {
    if let Some(xdg) = non_empty_env_path("XDG_STATE_HOME") {
        return Some(xdg.join("akshar"));
    }
    if let Some(xdg) = non_empty_env_path("XDG_DATA_HOME") {
        return Some(xdg.join("akshar"));
    }
    non_empty_env_path("HOME").map(|h| h.join(".local").join("share").join("akshar"))
}

fn push_unique(dirs: &mut Vec<PathBuf>, dir: PathBuf) {
    if !dir.as_os_str().is_empty() && !dirs.iter().any(|existing| existing == &dir) {
        dirs.push(dir);
    }
}

fn resolve_data_search_dirs(extra_data_dir: Option<&Path>) -> Vec<PathBuf> {
    let mut dirs = Vec::new();
    if let Some(explicit) = extra_data_dir {
        push_unique(&mut dirs, explicit.to_path_buf());
    }
    if let Some(env_dir) = non_empty_env_path("AKSHAR_DATA_DIR") {
        push_unique(&mut dirs, env_dir);
    }
    if let Ok(exe) = env::current_exe() {
        if let Some(exe_dir) = exe.parent() {
            push_unique(&mut dirs, exe_dir.join("data"));
            if let Some(parent) = exe_dir.parent() {
                push_unique(&mut dirs, parent.join("share").join("akshar"));
                #[cfg(target_os = "macos")]
                {
                    push_unique(&mut dirs, parent.join("Resources").join("akshar"));
                    push_unique(&mut dirs, parent.join("Resources"));
                }
            }
        }
    }

    #[cfg(target_os = "windows")]
    {
        if let Some(local) = non_empty_env_path("LOCALAPPDATA") {
            push_unique(&mut dirs, local.join("Akshar").join("data"));
        }
        if let Some(program_files) = non_empty_env_path("ProgramFiles") {
            push_unique(&mut dirs, program_files.join("Akshar").join("data"));
        }
        if let Some(program_files_x86) = non_empty_env_path("ProgramFiles(x86)") {
            push_unique(&mut dirs, program_files_x86.join("Akshar").join("data"));
        }
        if let Some(program_data) = non_empty_env_path("PROGRAMDATA") {
            push_unique(&mut dirs, program_data.join("Akshar").join("data"));
        }
    }

    #[cfg(target_os = "macos")]
    {
        if let Some(home) = non_empty_env_path("HOME") {
            push_unique(
                &mut dirs,
                home.join("Library")
                    .join("Application Support")
                    .join("Akshar")
                    .join("data"),
            );
        }
        push_unique(
            &mut dirs,
            PathBuf::from("/Library/Application Support/Akshar/data"),
        );
    }

    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    {
        if let Some(xdg_data) = non_empty_env_path("XDG_DATA_HOME") {
            push_unique(&mut dirs, xdg_data.join("akshar"));
        } else if let Some(home) = non_empty_env_path("HOME") {
            push_unique(&mut dirs, home.join(".local").join("share").join("akshar"));
        }
        if let Some(xdg_dirs) = env::var_os("XDG_DATA_DIRS") {
            for entry in env::split_paths(&xdg_dirs) {
                if !entry.as_os_str().is_empty() {
                    push_unique(&mut dirs, entry.join("akshar"));
                }
            }
        }
        push_unique(&mut dirs, PathBuf::from("/usr/local/share/akshar"));
        push_unique(&mut dirs, PathBuf::from("/usr/share/akshar"));
    }

    dirs
}

/// Pure Windows path resolution helper accepting environment values explicitly
/// so Windows directory precedence can be unit-tested on any host OS.
#[derive(Debug, Default, Clone)]
pub struct WindowsPathEnv<'a> {
    pub appdata: Option<&'a str>,
    pub local_appdata: Option<&'a str>,
    pub userprofile: Option<&'a str>,
    pub program_files: Option<&'a str>,
    pub program_files_x86: Option<&'a str>,
    pub program_data: Option<&'a str>,
    pub akshar_data_dir: Option<&'a str>,
    pub exe_dir: Option<&'a Path>,
    pub extra_data_dir: Option<&'a Path>,
}

/// Resolves Windows `AksharPaths` from explicit environment values.
pub fn resolve_windows_paths(env: &WindowsPathEnv<'_>) -> Option<AksharPaths> {
    let non_empty = |v: Option<&str>| -> Option<PathBuf> {
        let s = v?;
        if s.is_empty() {
            None
        } else {
            Some(PathBuf::from(s))
        }
    };

    let config_dir = non_empty(env.appdata)
        .or_else(|| non_empty(env.local_appdata))
        .or_else(|| non_empty(env.userprofile).map(|h| h.join("AppData").join("Roaming")))
        .map(|base| base.join("Akshar"))?;

    let state_dir = non_empty(env.local_appdata)
        .or_else(|| non_empty(env.appdata))
        .or_else(|| non_empty(env.userprofile).map(|h| h.join("AppData").join("Local")))
        .map(|base| base.join("Akshar"))
        .unwrap_or_else(|| config_dir.clone());

    let mut data_search_dirs = Vec::new();
    if let Some(extra) = env.extra_data_dir {
        push_unique(&mut data_search_dirs, extra.to_path_buf());
    }
    if let Some(env_dir) = non_empty(env.akshar_data_dir) {
        push_unique(&mut data_search_dirs, env_dir);
    }
    if let Some(exe_dir) = env.exe_dir {
        push_unique(&mut data_search_dirs, exe_dir.join("data"));
        if let Some(parent) = exe_dir.parent() {
            push_unique(&mut data_search_dirs, parent.join("share").join("akshar"));
        }
    }
    if let Some(local) = non_empty(env.local_appdata) {
        push_unique(&mut data_search_dirs, local.join("Akshar").join("data"));
    }
    if let Some(pf) = non_empty(env.program_files) {
        push_unique(&mut data_search_dirs, pf.join("Akshar").join("data"));
    }
    if let Some(pf86) = non_empty(env.program_files_x86) {
        push_unique(&mut data_search_dirs, pf86.join("Akshar").join("data"));
    }
    if let Some(pd) = non_empty(env.program_data) {
        push_unique(&mut data_search_dirs, pd.join("Akshar").join("data"));
    }

    Some(AksharPaths {
        config_dir,
        state_dir,
        data_search_dirs,
    })
}
