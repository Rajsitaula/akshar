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

//! Pure helpers for per-user, per-logon-session Windows named pipe names,
//! single-instance mutex names, and the least-privilege SDDL security descriptor.

use crate::messages::ProtoError;

/// Maximum accepted ASCII length of a stringified Windows SID (`S-1-...`).
pub const MAX_SID_LEN: usize = 184;

/// Exact Win32 access mask granted to `ALL APPLICATION PACKAGES` (`AC`, `S-1-15-2-1`)
/// and requested by pipe clients in `CreateFileW`:
///
/// `FILE_READ_DATA (0x0001)`
/// | `FILE_WRITE_DATA (0x0002)`
/// | `FILE_READ_EA (0x0008)`
/// | `FILE_WRITE_EA (0x0010)`
/// | `FILE_READ_ATTRIBUTES (0x0080)`
/// | `FILE_WRITE_ATTRIBUTES (0x0100)`
/// | `READ_CONTROL (0x0002_0000)`
/// | `SYNCHRONIZE (0x0010_0000)`
/// = `0x0012_019B`.
///
/// Deliberately omits `FILE_CREATE_PIPE_INSTANCE` (`0x0004`, aliased to
/// `FILE_APPEND_DATA`), `WRITE_DAC`, `WRITE_OWNER`, and `DELETE`, so an
/// AppContainer process can open and exchange messages on the existing pipe
/// and verify the pipe owner SID via `GetSecurityInfo`, but can never create
/// additional pipe instances or modify the pipe's ACL.
pub const PIPE_CLIENT_DESIRED_ACCESS: u32 = 0x0012_019B;

/// Validates that `sid` is a canonical numeric Windows SID (`S-1-<authority>-<subauth>...`).
///
/// Rejects empty strings, overly long strings, wildcards, SDDL metacharacters
/// (`;`, `(`, `)`), and path separators (`\`, `/`).
pub fn validate_sid_string(sid: &str) -> Result<(), ProtoError> {
    if sid.is_empty() || sid.len() > MAX_SID_LEN {
        return Err(ProtoError::InvalidSid);
    }
    let Some(rest) = sid.strip_prefix("S-1-") else {
        return Err(ProtoError::InvalidSid);
    };
    let mut parts = rest.split('-');
    // Authority + at least one sub-authority (e.g. S-1-5-21-... or S-1-5-18).
    let Some(authority) = parts.next() else {
        return Err(ProtoError::InvalidSid);
    };
    if authority.is_empty()
        || authority.len() > 20
        || !authority.bytes().all(|b| b.is_ascii_digit())
    {
        return Err(ProtoError::InvalidSid);
    }
    let mut sub_count = 0usize;
    for part in parts {
        if part.is_empty() || part.len() > 10 || !part.bytes().all(|b| b.is_ascii_digit()) {
            return Err(ProtoError::InvalidSid);
        }
        if part.parse::<u32>().is_err() {
            return Err(ProtoError::InvalidSid);
        }
        sub_count += 1;
        // Windows SIDs have at most 15 sub-authorities.
        if sub_count > 15 {
            return Err(ProtoError::InvalidSid);
        }
    }
    if sub_count == 0 {
        return Err(ProtoError::InvalidSid);
    }
    Ok(())
}

/// Formats the Windows named pipe path scoped to `(user_sid, authentication_id)`.
///
/// Scoping by both the user SID and the logon session's `AuthenticationId` LUID
/// keeps Fast User Switching, RDP sessions, and elevated UAC split tokens strictly
/// separated, while normal desktop processes and AppContainer apps in the same
/// interactive logon session derive the exact same path.
pub fn format_pipe_name(
    user_sid: &str,
    auth_id_high: i32,
    auth_id_low: u32,
) -> Result<String, ProtoError> {
    validate_sid_string(user_sid)?;
    Ok(format!(
        r"\\.\pipe\akshar-ime-v1-{user_sid}-{:08x}{:08x}",
        auth_id_high as u32, auth_id_low
    ))
}

/// Formats the single-instance mutex name scoped to `(user_sid, authentication_id)`.
pub fn format_single_instance_mutex_name(
    user_sid: &str,
    auth_id_high: i32,
    auth_id_low: u32,
) -> Result<String, ProtoError> {
    validate_sid_string(user_sid)?;
    Ok(format!(
        r"Local\AksharWinHost-v1-{user_sid}-{:08x}{:08x}",
        auth_id_high as u32, auth_id_low
    ))
}

/// Builds the SDDL security descriptor string for the host named pipe:
///
/// `D:P(A;;GA;;;<user_sid>)(A;;0x0012019b;;;AC)S:(ML;;NW;;;LW)`
///
/// Breakdown:
/// - `D:P`: Protected DACL (no inherited ACEs).
/// - `(A;;GA;;;<user_sid>)`: Full access for the owning user only (required so the
///   host can create additional pipe instances and same-user desktop clients can connect).
/// - `(A;;0x0012019b;;;AC)`: Read/write pipe client access (`PIPE_CLIENT_DESIRED_ACCESS`,
///   explicitly omitting `FILE_CREATE_PIPE_INSTANCE`) for `ALL APPLICATION PACKAGES`
///   (`S-1-15-2-1`), which Windows requires for AppContainer / Store apps to reach the pipe.
/// - `S:(ML;;NW;;;LW)`: Low Mandatory Integrity Label with No-Write-Up, allowing Low-IL
///   AppContainer clients to write requests while still blocking Untrusted-IL processes.
/// - No `Everyone` (`WD`), `Authenticated Users` (`AU`), `Users` (`BU`), or `Network` ACEs.
///
/// Combined with `PIPE_REJECT_REMOTE_CLIENTS`, `FILE_FLAG_FIRST_PIPE_INSTANCE`, and
/// server-side `ImpersonateNamedPipeClient` + `OpenThreadToken` (`TokenUser` +
/// `AuthenticationId`) validation on every accepted connection, cross-user AppContainer
/// processes are also rejected before any request byte is dispatched.
pub fn build_pipe_sddl(user_sid: &str) -> Result<String, ProtoError> {
    validate_sid_string(user_sid)?;
    Ok(format!(
        "D:P(A;;GA;;;{user_sid})(A;;0x{PIPE_CLIENT_DESIRED_ACCESS:08x};;;AC)S:(ML;;NW;;;LW)"
    ))
}
