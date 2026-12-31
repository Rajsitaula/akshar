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

//! Error model shared across all `akshar-core` subsystems and FFI bridges.

use std::fmt;

/// Convenience alias for results returned by `akshar-core`.
pub type CoreResult<T> = Result<T, CoreError>;

/// Structured, panic-free error returned by `akshar-core` operations.
///
/// Errors intentionally never carry raw user-typed text so error messages stay
/// privacy-safe even if surfaced in diagnostics.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum CoreError {
    /// Operation is defined in the frozen interface but not yet implemented by a stub.
    Unsupported {
        component: &'static str,
        operation: &'static str,
    },
    /// Binary or text asset header/layout validation failed.
    InvalidFormat {
        format: &'static str,
        detail: String,
    },
    /// Asset CRC-32 checksum did not match its header.
    ChecksumMismatch {
        format: &'static str,
        expected: u32,
        actual: u32,
    },
    /// Caller passed an invalid argument.
    InvalidArgument(&'static str),
    /// Packed binary wire payload was truncated, malformed, or version-mismatched.
    InvalidWire(&'static str),
    /// FFI handle does not refer to a live engine instance.
    InvalidHandle,
    /// Cooperative cancellation token was superseded by a newer request.
    Cancelled,
    /// A configured safety cap (buffer, phrase count, etc.) was exceeded.
    CapacityExceeded(&'static str),
    /// Unexpected internal invariant failure (converted cleanly without panicking).
    Internal(&'static str),
}

impl CoreError {
    /// Convenience constructor for unimplemented skeleton stubs.
    pub const fn unsupported(component: &'static str, operation: &'static str) -> Self {
        Self::Unsupported {
            component,
            operation,
        }
    }

    /// Stable numeric error code serialized on the wire and across JNI/C-FFI.
    pub const fn wire_code(&self) -> u16 {
        match self {
            Self::Unsupported { .. } => 1,
            Self::InvalidFormat { .. } => 2,
            Self::ChecksumMismatch { .. } => 3,
            Self::InvalidArgument(_) => 4,
            Self::InvalidWire(_) => 5,
            Self::InvalidHandle => 6,
            Self::Cancelled => 7,
            Self::CapacityExceeded(_) => 8,
            Self::Internal(_) => 9,
        }
    }
}

impl fmt::Display for CoreError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Unsupported {
                component,
                operation,
            } => write!(f, "unsupported operation: {component}::{operation}"),
            Self::InvalidFormat { format, detail } => {
                write!(f, "invalid {format} format: {detail}")
            }
            Self::ChecksumMismatch {
                format,
                expected,
                actual,
            } => write!(
                f,
                "{format} checksum mismatch: expected 0x{expected:08x}, actual 0x{actual:08x}"
            ),
            Self::InvalidArgument(msg) => write!(f, "invalid argument: {msg}"),
            Self::InvalidWire(msg) => write!(f, "invalid wire payload: {msg}"),
            Self::InvalidHandle => write!(f, "invalid engine handle"),
            Self::Cancelled => write!(f, "request cancelled"),
            Self::CapacityExceeded(what) => write!(f, "capacity exceeded: {what}"),
            Self::Internal(msg) => write!(f, "internal error: {msg}"),
        }
    }
}

impl std::error::Error for CoreError {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unsupported_error_formats_and_has_stable_code() {
        let err = CoreError::unsupported("dictionary", "load_akd");
        assert_eq!(err.wire_code(), 1);
        assert_eq!(
            err.to_string(),
            "unsupported operation: dictionary::load_akd"
        );
    }

    #[test]
    fn wire_codes_are_distinct() {
        let errs = [
            CoreError::unsupported("a", "b"),
            CoreError::InvalidFormat {
                format: "AKD1",
                detail: String::from("bad magic"),
            },
            CoreError::ChecksumMismatch {
                format: "AKD1",
                expected: 1,
                actual: 2,
            },
            CoreError::InvalidArgument("x"),
            CoreError::InvalidWire("y"),
            CoreError::InvalidHandle,
            CoreError::Cancelled,
            CoreError::CapacityExceeded("z"),
            CoreError::Internal("w"),
        ];
        let mut codes = errs.iter().map(CoreError::wire_code).collect::<Vec<_>>();
        codes.sort_unstable();
        codes.dedup();
        assert_eq!(codes.len(), errs.len());
    }
}
