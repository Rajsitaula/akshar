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

//! Platform-independent binary IPC protocol between `akshar-tsf.dll` and
//! `akshar-win-host.exe`.
//!
//! Design invariants:
//! - `#![forbid(unsafe_code)]`, zero external dependencies, zero Windows calls.
//! - Fixed protocol version and strict upper bounds on every frame, string, and list.
//! - Every malformed, truncated, oversized, or trailing-byte message returns `Err`.
//! - Privacy-safe `Debug` implementations redact all user-typed text and suggestions.

#![forbid(unsafe_code)]

pub mod codec;
pub mod ids;
pub mod messages;
pub mod security;

pub use codec::{
    decode_request, decode_response, encode_request, encode_response, read_frame, write_frame,
};
pub use ids::{
    GuidBytes, CLSID_AKSHAR_TIP, GUID_CANDIDATE_UI_ELEMENT, GUID_DISPLAY_ATTR_CONVERTED,
    GUID_DISPLAY_ATTR_INPUT, GUID_LANGBAR_MODE_BUTTON, GUID_PRESERVEDKEY_TOGGLE,
    GUID_PROFILE_NEPALI, NEPALI_LANG_ID, PROFILE_DESCRIPTION, SERVICE_DESCRIPTION,
};
pub use messages::{
    ClientArch, ProtoAction, ProtoCandidateKind, ProtoCandidateList, ProtoCandidateRow,
    ProtoEngineKind, ProtoError, ProtoFieldKind, ProtoFocusContext, ProtoHostCapabilities,
    ProtoKeyEvent, ProtoKeyPhase, ProtoListTheme, ProtoModifiers, ProtoPhysicalKey, ProtoShortcut,
    ProtoTypingMode, Request, RequestFrame, Response, ResponseFrame, SessionSnapshot, HEADER_LEN,
    MAGIC, MAX_ACTIONS, MAX_CANDIDATES, MAX_CLIENT_NAME_BYTES, MAX_FRAME_BYTES, MAX_KEY_TEXT_BYTES,
    MAX_SWALLOWED_KEYS, MAX_TEXT_BYTES, PROTOCOL_VERSION,
};
pub use security::{
    build_pipe_sddl, format_pipe_name, format_single_instance_mutex_name, validate_sid_string,
    PIPE_CLIENT_DESIRED_ACCESS,
};
