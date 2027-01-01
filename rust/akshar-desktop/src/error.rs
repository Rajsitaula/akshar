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

//! Privacy-safe error types for `akshar-desktop`.
//!
//! Error messages never include user-typed words, personal dictionary entries,
//! or raw settings values that could leak sensitive information.

use std::fmt;
use std::io;
use std::path::PathBuf;

use akshar_core::CoreError;

/// Convenience result alias for `akshar-desktop`.
pub type DesktopResult<T> = Result<T, DesktopError>;

/// Structured errors returned by desktop asset, settings, and learning operations.
#[derive(Debug)]
pub enum DesktopError {
    /// Filesystem I/O failed while accessing a desktop path.
    Io {
        operation: &'static str,
        path: PathBuf,
        source: io::Error,
    },
    /// A shipped read-only asset file exceeded the platform-safe size limit.
    AssetTooLarge {
        path: PathBuf,
        size_bytes: u64,
        limit_bytes: u64,
    },
    /// `akshar-core` returned an error while constructing or mutating the engine.
    Core(CoreError),
    /// Refused to overwrite a damaged settings file silently.
    SettingsDamagedWillNotOverwrite { path: PathBuf },
    /// Learning TSV file failed validation (oversized, invalid UTF-8, or bad header).
    DamagedLearningFile { path: PathBuf, reason: &'static str },
}

impl DesktopError {
    pub(crate) fn io(operation: &'static str, path: impl Into<PathBuf>, source: io::Error) -> Self {
        Self::Io {
            operation,
            path: path.into(),
            source,
        }
    }
}

impl fmt::Display for DesktopError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Io {
                operation,
                path,
                source,
            } => write!(f, "{operation} failed for {}: {source}", path.display()),
            Self::AssetTooLarge {
                path,
                size_bytes,
                limit_bytes,
            } => write!(
                f,
                "asset {} is {size_bytes} bytes, exceeding limit of {limit_bytes} bytes",
                path.display()
            ),
            Self::Core(err) => write!(f, "akshar-core error: {err}"),
            Self::SettingsDamagedWillNotOverwrite { path } => write!(
                f,
                "refusing to silently overwrite damaged settings file at {}",
                path.display()
            ),
            Self::DamagedLearningFile { path, reason } => {
                write!(f, "damaged learning file at {}: {reason}", path.display())
            }
        }
    }
}

impl std::error::Error for DesktopError {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            Self::Io { source, .. } => Some(source),
            Self::Core(err) => Some(err),
            _ => None,
        }
    }
}

impl From<CoreError> for DesktopError {
    fn from(value: CoreError) -> Self {
        Self::Core(value)
    }
}
