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

//! Strictly bounded little-endian binary encoder and decoder for `akshar-win-proto`.
//!
//! Wire framing:
//! - `[u32 little-endian body_len]` where `HEADER_LEN <= body_len <= MAX_FRAME_BYTES`
//! - `[body_len bytes]` starting with:
//!   - `0..4`: `MAGIC` (`b"AKWP"`)
//!   - `4..6`: `PROTOCOL_VERSION` (`u16` LE)
//!   - `6`: direction kind (`KIND_REQUEST = 1` or `KIND_RESPONSE = 2`)
//!   - `7..15`: `seq` (`u64` LE)
//!   - `15`: message variant tag (`u8`)
//!   - `16..`: payload bytes (exact length required; any trailing bytes return `Err`)

use std::io::{Read, Write};

use crate::messages::{
    ClientArch, ProtoAction, ProtoCandidateKind, ProtoCandidateList, ProtoCandidateRow,
    ProtoEngineKind, ProtoError, ProtoFieldKind, ProtoFocusContext, ProtoHostCapabilities,
    ProtoKeyEvent, ProtoKeyPhase, ProtoListTheme, ProtoModifiers, ProtoPhysicalKey, ProtoShortcut,
    ProtoTypingMode, Request, RequestFrame, Response, ResponseFrame, SessionSnapshot, HEADER_LEN,
    KIND_REQUEST, KIND_RESPONSE, MAGIC, MAX_ACTIONS, MAX_CANDIDATES, MAX_CLIENT_NAME_BYTES,
    MAX_FRAME_BYTES, MAX_KEY_TEXT_BYTES, MAX_SWALLOWED_KEYS, MAX_TEXT_BYTES, PROTOCOL_VERSION,
};

// Request tags
const REQ_HELLO: u8 = 1;
const REQ_FOCUS_IN: u8 = 2;
const REQ_UPDATE_CONTEXT: u8 = 3;
const REQ_FOCUS_OUT: u8 = 4;
const REQ_CARET_MOVED: u8 = 5;
const REQ_COMPOSITION_TERMINATED: u8 = 6;
const REQ_TEST_KEY: u8 = 7;
const REQ_PROCESS_KEY: u8 = 8;
const REQ_CANDIDATE_CLICKED: u8 = 9;
const REQ_CANDIDATE_REMOVED: u8 = 10;
const REQ_SET_MODE: u8 = 11;
const REQ_TOGGLE_MODE: u8 = 12;
const REQ_SET_LEARNING_ENABLED: u8 = 13;
const REQ_POLL_PENDING: u8 = 14;
const REQ_CLOSE_CONTEXT: u8 = 15;
const REQ_PING: u8 = 16;
const REQ_SHUTDOWN: u8 = 17;

// Response tags
const RESP_HELLO_ACK: u8 = 1;
const RESP_ACTIONS: u8 = 2;
const RESP_KEY_TEST: u8 = 3;
const RESP_KEY_HANDLED: u8 = 4;
const RESP_PONG: u8 = 5;
const RESP_ACK: u8 = 6;
const RESP_ERROR: u8 = 7;

// Action tags
const ACT_SET_PREEDIT: u8 = 1;
const ACT_CLEAR_PREEDIT: u8 = 2;
const ACT_COMMIT_TEXT: u8 = 3;
const ACT_DELETE_BEFORE_CARET: u8 = 4;
const ACT_SHOW_CANDIDATES: u8 = 5;
const ACT_UPDATE_CANDIDATES: u8 = 6;
const ACT_HIDE_CANDIDATES: u8 = 7;
const ACT_MODE_CHANGED: u8 = 8;

/// Encodes a [`RequestFrame`] into a complete length-prefixed wire frame (`[u32 len][body]`).
pub fn encode_request(frame: &RequestFrame) -> Result<Vec<u8>, ProtoError> {
    let mut body = Vec::with_capacity(64);
    let tag = match &frame.request {
        Request::Hello { .. } => REQ_HELLO,
        Request::FocusIn { .. } => REQ_FOCUS_IN,
        Request::UpdateContext { .. } => REQ_UPDATE_CONTEXT,
        Request::FocusOut { .. } => REQ_FOCUS_OUT,
        Request::CaretMoved { .. } => REQ_CARET_MOVED,
        Request::CompositionTerminated { .. } => REQ_COMPOSITION_TERMINATED,
        Request::TestKey { .. } => REQ_TEST_KEY,
        Request::ProcessKey { .. } => REQ_PROCESS_KEY,
        Request::CandidateClicked { .. } => REQ_CANDIDATE_CLICKED,
        Request::CandidateRemoved { .. } => REQ_CANDIDATE_REMOVED,
        Request::SetMode { .. } => REQ_SET_MODE,
        Request::ToggleMode { .. } => REQ_TOGGLE_MODE,
        Request::SetLearningEnabled { .. } => REQ_SET_LEARNING_ENABLED,
        Request::PollPending { .. } => REQ_POLL_PENDING,
        Request::CloseContext { .. } => REQ_CLOSE_CONTEXT,
        Request::Ping => REQ_PING,
        Request::Shutdown => REQ_SHUTDOWN,
    };
    write_header(&mut body, KIND_REQUEST, frame.seq, tag);

    match &frame.request {
        Request::Hello {
            client_pid,
            client_arch,
            client_name,
        } => {
            body.extend_from_slice(&client_pid.to_le_bytes());
            body.push(*client_arch as u8);
            write_str(&mut body, client_name, "client_name", MAX_CLIENT_NAME_BYTES)?;
        }
        Request::FocusIn { context_id, focus } | Request::UpdateContext { context_id, focus } => {
            body.extend_from_slice(&context_id.to_le_bytes());
            write_focus_context(&mut body, focus)?;
        }
        Request::FocusOut { context_id }
        | Request::CaretMoved { context_id }
        | Request::CompositionTerminated { context_id }
        | Request::ToggleMode { context_id }
        | Request::PollPending { context_id }
        | Request::CloseContext { context_id } => {
            body.extend_from_slice(&context_id.to_le_bytes());
        }
        Request::TestKey { context_id, key } | Request::ProcessKey { context_id, key } => {
            body.extend_from_slice(&context_id.to_le_bytes());
            write_key_event(&mut body, key)?;
        }
        Request::CandidateClicked { context_id, index }
        | Request::CandidateRemoved { context_id, index } => {
            body.extend_from_slice(&context_id.to_le_bytes());
            body.extend_from_slice(&index.to_le_bytes());
        }
        Request::SetMode { context_id, mode } => {
            body.extend_from_slice(&context_id.to_le_bytes());
            body.push(*mode as u8);
        }
        Request::SetLearningEnabled { enabled } => {
            body.push(u8::from(*enabled));
        }
        Request::Ping | Request::Shutdown => {}
    }

    wrap_length_prefix(&body)
}

/// Decodes a [`RequestFrame`] from its unprefixed body bytes.
pub fn decode_request(body: &[u8]) -> Result<RequestFrame, ProtoError> {
    let mut r = Reader::new(body)?;
    let (seq, tag) = r.read_header(KIND_REQUEST)?;

    let request = match tag {
        REQ_HELLO => {
            let client_pid = r.read_u32()?;
            let client_arch = ClientArch::from_u8(r.read_u8()?)?;
            let client_name = r.read_str("client_name", MAX_CLIENT_NAME_BYTES)?;
            Request::Hello {
                client_pid,
                client_arch,
                client_name,
            }
        }
        REQ_FOCUS_IN => {
            let context_id = r.read_u64()?;
            let focus = read_focus_context(&mut r)?;
            Request::FocusIn { context_id, focus }
        }
        REQ_UPDATE_CONTEXT => {
            let context_id = r.read_u64()?;
            let focus = read_focus_context(&mut r)?;
            Request::UpdateContext { context_id, focus }
        }
        REQ_FOCUS_OUT => Request::FocusOut {
            context_id: r.read_u64()?,
        },
        REQ_CARET_MOVED => Request::CaretMoved {
            context_id: r.read_u64()?,
        },
        REQ_COMPOSITION_TERMINATED => Request::CompositionTerminated {
            context_id: r.read_u64()?,
        },
        REQ_TEST_KEY => {
            let context_id = r.read_u64()?;
            let key = read_key_event(&mut r)?;
            Request::TestKey { context_id, key }
        }
        REQ_PROCESS_KEY => {
            let context_id = r.read_u64()?;
            let key = read_key_event(&mut r)?;
            Request::ProcessKey { context_id, key }
        }
        REQ_CANDIDATE_CLICKED => {
            let context_id = r.read_u64()?;
            let index = r.read_u16()?;
            Request::CandidateClicked { context_id, index }
        }
        REQ_CANDIDATE_REMOVED => {
            let context_id = r.read_u64()?;
            let index = r.read_u16()?;
            Request::CandidateRemoved { context_id, index }
        }
        REQ_SET_MODE => {
            let context_id = r.read_u64()?;
            let mode = ProtoTypingMode::from_u8(r.read_u8()?)?;
            Request::SetMode { context_id, mode }
        }
        REQ_TOGGLE_MODE => Request::ToggleMode {
            context_id: r.read_u64()?,
        },
        REQ_SET_LEARNING_ENABLED => Request::SetLearningEnabled {
            enabled: r.read_bool("learning_enabled")?,
        },
        REQ_POLL_PENDING => Request::PollPending {
            context_id: r.read_u64()?,
        },
        REQ_CLOSE_CONTEXT => Request::CloseContext {
            context_id: r.read_u64()?,
        },
        REQ_PING => Request::Ping,
        REQ_SHUTDOWN => Request::Shutdown,
        other => return Err(ProtoError::UnknownTag(other)),
    };

    r.ensure_eof()?;
    Ok(RequestFrame { seq, request })
}

/// Encodes a [`ResponseFrame`] into a complete length-prefixed wire frame (`[u32 len][body]`).
pub fn encode_response(frame: &ResponseFrame) -> Result<Vec<u8>, ProtoError> {
    let mut body = Vec::with_capacity(128);
    let tag = match &frame.response {
        Response::HelloAck { .. } => RESP_HELLO_ACK,
        Response::Actions { .. } => RESP_ACTIONS,
        Response::KeyTest { .. } => RESP_KEY_TEST,
        Response::KeyHandled { .. } => RESP_KEY_HANDLED,
        Response::Pong { .. } => RESP_PONG,
        Response::Ack => RESP_ACK,
        Response::Error { .. } => RESP_ERROR,
    };
    write_header(&mut body, KIND_RESPONSE, frame.seq, tag);

    match &frame.response {
        Response::HelloAck { host_pid, snapshot } => {
            body.extend_from_slice(&host_pid.to_le_bytes());
            write_snapshot(&mut body, snapshot)?;
        }
        Response::Actions { actions, snapshot } => {
            write_actions(&mut body, actions)?;
            write_snapshot(&mut body, snapshot)?;
        }
        Response::KeyTest {
            swallow,
            commits_before_passthrough,
            snapshot,
        } => {
            body.push(u8::from(*swallow));
            body.push(u8::from(*commits_before_passthrough));
            write_snapshot(&mut body, snapshot)?;
        }
        Response::KeyHandled {
            swallow,
            actions,
            snapshot,
        } => {
            body.push(u8::from(*swallow));
            write_actions(&mut body, actions)?;
            write_snapshot(&mut body, snapshot)?;
        }
        Response::Pong {
            host_pid,
            engine_kind,
            active_contexts,
            working_set_kib,
        } => {
            body.extend_from_slice(&host_pid.to_le_bytes());
            body.push(*engine_kind as u8);
            body.extend_from_slice(&active_contexts.to_le_bytes());
            body.extend_from_slice(&working_set_kib.to_le_bytes());
        }
        Response::Ack => {}
        Response::Error { code } => {
            body.extend_from_slice(&code.to_le_bytes());
        }
    }

    wrap_length_prefix(&body)
}

/// Decodes a [`ResponseFrame`] from its unprefixed body bytes.
pub fn decode_response(body: &[u8]) -> Result<ResponseFrame, ProtoError> {
    let mut r = Reader::new(body)?;
    let (seq, tag) = r.read_header(KIND_RESPONSE)?;

    let response = match tag {
        RESP_HELLO_ACK => {
            let host_pid = r.read_u32()?;
            let snapshot = read_snapshot(&mut r)?;
            Response::HelloAck { host_pid, snapshot }
        }
        RESP_ACTIONS => {
            let actions = read_actions(&mut r)?;
            let snapshot = read_snapshot(&mut r)?;
            Response::Actions { actions, snapshot }
        }
        RESP_KEY_TEST => {
            let swallow = r.read_bool("swallow")?;
            let commits_before_passthrough = r.read_bool("commits_before_passthrough")?;
            let snapshot = read_snapshot(&mut r)?;
            Response::KeyTest {
                swallow,
                commits_before_passthrough,
                snapshot,
            }
        }
        RESP_KEY_HANDLED => {
            let swallow = r.read_bool("swallow")?;
            let actions = read_actions(&mut r)?;
            let snapshot = read_snapshot(&mut r)?;
            Response::KeyHandled {
                swallow,
                actions,
                snapshot,
            }
        }
        RESP_PONG => {
            let host_pid = r.read_u32()?;
            let engine_kind = ProtoEngineKind::from_u8(r.read_u8()?)?;
            let active_contexts = r.read_u32()?;
            let working_set_kib = r.read_u64()?;
            Response::Pong {
                host_pid,
                engine_kind,
                active_contexts,
                working_set_kib,
            }
        }
        RESP_ACK => Response::Ack,
        RESP_ERROR => Response::Error {
            code: r.read_u16()?,
        },
        other => return Err(ProtoError::UnknownTag(other)),
    };

    r.ensure_eof()?;
    Ok(ResponseFrame { seq, response })
}

/// Reads a single length-prefixed frame body from `reader`, enforcing `HEADER_LEN..=MAX_FRAME_BYTES`.
pub fn read_frame<R: Read>(reader: &mut R) -> Result<Vec<u8>, ProtoError> {
    let mut len_buf = [0u8; 4];
    reader
        .read_exact(&mut len_buf)
        .map_err(|e| ProtoError::Io(e.kind().to_string()))?;
    let body_len = u32::from_le_bytes(len_buf) as usize;
    if body_len < HEADER_LEN {
        return Err(ProtoError::FrameTooShort {
            got: body_len,
            min: HEADER_LEN,
        });
    }
    if body_len > MAX_FRAME_BYTES {
        return Err(ProtoError::FrameTooLarge {
            got: body_len,
            max: MAX_FRAME_BYTES,
        });
    }
    let mut body = vec![0u8; body_len];
    reader
        .read_exact(&mut body)
        .map_err(|e| ProtoError::Io(e.kind().to_string()))?;
    Ok(body)
}

/// Writes an already length-prefixed encoded frame to `writer` and flushes it.
pub fn write_frame<W: Write>(writer: &mut W, encoded: &[u8]) -> Result<(), ProtoError> {
    if encoded.len() < 4 + HEADER_LEN {
        return Err(ProtoError::FrameTooShort {
            got: encoded.len(),
            min: 4 + HEADER_LEN,
        });
    }
    if encoded.len() > 4 + MAX_FRAME_BYTES {
        return Err(ProtoError::FrameTooLarge {
            got: encoded.len(),
            max: 4 + MAX_FRAME_BYTES,
        });
    }
    writer
        .write_all(encoded)
        .map_err(|e| ProtoError::Io(e.kind().to_string()))?;
    writer
        .flush()
        .map_err(|e| ProtoError::Io(e.kind().to_string()))
}

fn wrap_length_prefix(body: &[u8]) -> Result<Vec<u8>, ProtoError> {
    if body.len() < HEADER_LEN {
        return Err(ProtoError::FrameTooShort {
            got: body.len(),
            min: HEADER_LEN,
        });
    }
    if body.len() > MAX_FRAME_BYTES {
        return Err(ProtoError::FrameTooLarge {
            got: body.len(),
            max: MAX_FRAME_BYTES,
        });
    }
    let len_u32 = u32::try_from(body.len()).map_err(|_| ProtoError::FrameTooLarge {
        got: body.len(),
        max: MAX_FRAME_BYTES,
    })?;
    let mut out = Vec::with_capacity(4 + body.len());
    out.extend_from_slice(&len_u32.to_le_bytes());
    out.extend_from_slice(body);
    Ok(out)
}

fn write_header(out: &mut Vec<u8>, kind: u8, seq: u64, tag: u8) {
    out.extend_from_slice(&MAGIC);
    out.extend_from_slice(&PROTOCOL_VERSION.to_le_bytes());
    out.push(kind);
    out.extend_from_slice(&seq.to_le_bytes());
    out.push(tag);
}

fn write_str(
    out: &mut Vec<u8>,
    s: &str,
    field: &'static str,
    max: usize,
) -> Result<(), ProtoError> {
    if s.len() > max {
        return Err(ProtoError::LengthLimitExceeded {
            field,
            got: s.len(),
            max,
        });
    }
    let len_u32 = u32::try_from(s.len()).map_err(|_| ProtoError::LengthLimitExceeded {
        field,
        got: s.len(),
        max,
    })?;
    out.extend_from_slice(&len_u32.to_le_bytes());
    out.extend_from_slice(s.as_bytes());
    Ok(())
}

fn write_opt_str(
    out: &mut Vec<u8>,
    s: Option<&str>,
    field: &'static str,
    max: usize,
) -> Result<(), ProtoError> {
    match s {
        Some(v) => {
            out.push(1);
            write_str(out, v, field, max)
        }
        None => {
            out.push(0);
            Ok(())
        }
    }
}

fn write_physical_key(out: &mut Vec<u8>, key: ProtoPhysicalKey) {
    let (code, extra): (u8, Option<u32>) = match key {
        ProtoPhysicalKey::Backquote => (1, None),
        ProtoPhysicalKey::Digit1 => (2, None),
        ProtoPhysicalKey::Digit2 => (3, None),
        ProtoPhysicalKey::Digit3 => (4, None),
        ProtoPhysicalKey::Digit4 => (5, None),
        ProtoPhysicalKey::Digit5 => (6, None),
        ProtoPhysicalKey::Digit6 => (7, None),
        ProtoPhysicalKey::Digit7 => (8, None),
        ProtoPhysicalKey::Digit8 => (9, None),
        ProtoPhysicalKey::Digit9 => (10, None),
        ProtoPhysicalKey::Digit0 => (11, None),
        ProtoPhysicalKey::Minus => (12, None),
        ProtoPhysicalKey::Equal => (13, None),
        ProtoPhysicalKey::KeyQ => (14, None),
        ProtoPhysicalKey::KeyW => (15, None),
        ProtoPhysicalKey::KeyE => (16, None),
        ProtoPhysicalKey::KeyR => (17, None),
        ProtoPhysicalKey::KeyT => (18, None),
        ProtoPhysicalKey::KeyY => (19, None),
        ProtoPhysicalKey::KeyU => (20, None),
        ProtoPhysicalKey::KeyI => (21, None),
        ProtoPhysicalKey::KeyO => (22, None),
        ProtoPhysicalKey::KeyP => (23, None),
        ProtoPhysicalKey::BracketLeft => (24, None),
        ProtoPhysicalKey::BracketRight => (25, None),
        ProtoPhysicalKey::Backslash => (26, None),
        ProtoPhysicalKey::KeyA => (27, None),
        ProtoPhysicalKey::KeyS => (28, None),
        ProtoPhysicalKey::KeyD => (29, None),
        ProtoPhysicalKey::KeyF => (30, None),
        ProtoPhysicalKey::KeyG => (31, None),
        ProtoPhysicalKey::KeyH => (32, None),
        ProtoPhysicalKey::KeyJ => (33, None),
        ProtoPhysicalKey::KeyK => (34, None),
        ProtoPhysicalKey::KeyL => (35, None),
        ProtoPhysicalKey::Semicolon => (36, None),
        ProtoPhysicalKey::Quote => (37, None),
        ProtoPhysicalKey::KeyZ => (38, None),
        ProtoPhysicalKey::KeyX => (39, None),
        ProtoPhysicalKey::KeyC => (40, None),
        ProtoPhysicalKey::KeyV => (41, None),
        ProtoPhysicalKey::KeyB => (42, None),
        ProtoPhysicalKey::KeyN => (43, None),
        ProtoPhysicalKey::KeyM => (44, None),
        ProtoPhysicalKey::Comma => (45, None),
        ProtoPhysicalKey::Period => (46, None),
        ProtoPhysicalKey::Slash => (47, None),
        ProtoPhysicalKey::Space => (48, None),
        ProtoPhysicalKey::Enter => (49, None),
        ProtoPhysicalKey::Tab => (50, None),
        ProtoPhysicalKey::Escape => (51, None),
        ProtoPhysicalKey::Backspace => (52, None),
        ProtoPhysicalKey::Delete => (53, None),
        ProtoPhysicalKey::ArrowUp => (54, None),
        ProtoPhysicalKey::ArrowDown => (55, None),
        ProtoPhysicalKey::ArrowLeft => (56, None),
        ProtoPhysicalKey::ArrowRight => (57, None),
        ProtoPhysicalKey::Home => (58, None),
        ProtoPhysicalKey::End => (59, None),
        ProtoPhysicalKey::PageUp => (60, None),
        ProtoPhysicalKey::PageDown => (61, None),
        ProtoPhysicalKey::Insert => (62, None),
        ProtoPhysicalKey::Numpad0 => (63, None),
        ProtoPhysicalKey::Numpad1 => (64, None),
        ProtoPhysicalKey::Numpad2 => (65, None),
        ProtoPhysicalKey::Numpad3 => (66, None),
        ProtoPhysicalKey::Numpad4 => (67, None),
        ProtoPhysicalKey::Numpad5 => (68, None),
        ProtoPhysicalKey::Numpad6 => (69, None),
        ProtoPhysicalKey::Numpad7 => (70, None),
        ProtoPhysicalKey::Numpad8 => (71, None),
        ProtoPhysicalKey::Numpad9 => (72, None),
        ProtoPhysicalKey::NumpadEnter => (73, None),
        ProtoPhysicalKey::NumpadDecimal => (74, None),
        ProtoPhysicalKey::NumpadAdd => (75, None),
        ProtoPhysicalKey::NumpadSubtract => (76, None),
        ProtoPhysicalKey::NumpadMultiply => (77, None),
        ProtoPhysicalKey::NumpadDivide => (78, None),
        ProtoPhysicalKey::ShiftLeft => (79, None),
        ProtoPhysicalKey::ShiftRight => (80, None),
        ProtoPhysicalKey::ControlLeft => (81, None),
        ProtoPhysicalKey::ControlRight => (82, None),
        ProtoPhysicalKey::AltLeft => (83, None),
        ProtoPhysicalKey::AltRight => (84, None),
        ProtoPhysicalKey::AltGr => (85, None),
        ProtoPhysicalKey::MetaLeft => (86, None),
        ProtoPhysicalKey::MetaRight => (87, None),
        ProtoPhysicalKey::CapsLock => (88, None),
        ProtoPhysicalKey::NumLock => (89, None),
        ProtoPhysicalKey::Function(n) => (254, Some(u32::from(n))),
        ProtoPhysicalKey::Other(v) => (255, Some(v)),
    };
    out.push(code);
    match (code, extra) {
        (254, Some(n)) => out.push(n as u8),
        (255, Some(v)) => out.extend_from_slice(&v.to_le_bytes()),
        _ => {}
    }
}

fn read_physical_key(r: &mut Reader<'_>) -> Result<ProtoPhysicalKey, ProtoError> {
    let code = r.read_u8()?;
    Ok(match code {
        1 => ProtoPhysicalKey::Backquote,
        2 => ProtoPhysicalKey::Digit1,
        3 => ProtoPhysicalKey::Digit2,
        4 => ProtoPhysicalKey::Digit3,
        5 => ProtoPhysicalKey::Digit4,
        6 => ProtoPhysicalKey::Digit5,
        7 => ProtoPhysicalKey::Digit6,
        8 => ProtoPhysicalKey::Digit7,
        9 => ProtoPhysicalKey::Digit8,
        10 => ProtoPhysicalKey::Digit9,
        11 => ProtoPhysicalKey::Digit0,
        12 => ProtoPhysicalKey::Minus,
        13 => ProtoPhysicalKey::Equal,
        14 => ProtoPhysicalKey::KeyQ,
        15 => ProtoPhysicalKey::KeyW,
        16 => ProtoPhysicalKey::KeyE,
        17 => ProtoPhysicalKey::KeyR,
        18 => ProtoPhysicalKey::KeyT,
        19 => ProtoPhysicalKey::KeyY,
        20 => ProtoPhysicalKey::KeyU,
        21 => ProtoPhysicalKey::KeyI,
        22 => ProtoPhysicalKey::KeyO,
        23 => ProtoPhysicalKey::KeyP,
        24 => ProtoPhysicalKey::BracketLeft,
        25 => ProtoPhysicalKey::BracketRight,
        26 => ProtoPhysicalKey::Backslash,
        27 => ProtoPhysicalKey::KeyA,
        28 => ProtoPhysicalKey::KeyS,
        29 => ProtoPhysicalKey::KeyD,
        30 => ProtoPhysicalKey::KeyF,
        31 => ProtoPhysicalKey::KeyG,
        32 => ProtoPhysicalKey::KeyH,
        33 => ProtoPhysicalKey::KeyJ,
        34 => ProtoPhysicalKey::KeyK,
        35 => ProtoPhysicalKey::KeyL,
        36 => ProtoPhysicalKey::Semicolon,
        37 => ProtoPhysicalKey::Quote,
        38 => ProtoPhysicalKey::KeyZ,
        39 => ProtoPhysicalKey::KeyX,
        40 => ProtoPhysicalKey::KeyC,
        41 => ProtoPhysicalKey::KeyV,
        42 => ProtoPhysicalKey::KeyB,
        43 => ProtoPhysicalKey::KeyN,
        44 => ProtoPhysicalKey::KeyM,
        45 => ProtoPhysicalKey::Comma,
        46 => ProtoPhysicalKey::Period,
        47 => ProtoPhysicalKey::Slash,
        48 => ProtoPhysicalKey::Space,
        49 => ProtoPhysicalKey::Enter,
        50 => ProtoPhysicalKey::Tab,
        51 => ProtoPhysicalKey::Escape,
        52 => ProtoPhysicalKey::Backspace,
        53 => ProtoPhysicalKey::Delete,
        54 => ProtoPhysicalKey::ArrowUp,
        55 => ProtoPhysicalKey::ArrowDown,
        56 => ProtoPhysicalKey::ArrowLeft,
        57 => ProtoPhysicalKey::ArrowRight,
        58 => ProtoPhysicalKey::Home,
        59 => ProtoPhysicalKey::End,
        60 => ProtoPhysicalKey::PageUp,
        61 => ProtoPhysicalKey::PageDown,
        62 => ProtoPhysicalKey::Insert,
        63 => ProtoPhysicalKey::Numpad0,
        64 => ProtoPhysicalKey::Numpad1,
        65 => ProtoPhysicalKey::Numpad2,
        66 => ProtoPhysicalKey::Numpad3,
        67 => ProtoPhysicalKey::Numpad4,
        68 => ProtoPhysicalKey::Numpad5,
        69 => ProtoPhysicalKey::Numpad6,
        70 => ProtoPhysicalKey::Numpad7,
        71 => ProtoPhysicalKey::Numpad8,
        72 => ProtoPhysicalKey::Numpad9,
        73 => ProtoPhysicalKey::NumpadEnter,
        74 => ProtoPhysicalKey::NumpadDecimal,
        75 => ProtoPhysicalKey::NumpadAdd,
        76 => ProtoPhysicalKey::NumpadSubtract,
        77 => ProtoPhysicalKey::NumpadMultiply,
        78 => ProtoPhysicalKey::NumpadDivide,
        79 => ProtoPhysicalKey::ShiftLeft,
        80 => ProtoPhysicalKey::ShiftRight,
        81 => ProtoPhysicalKey::ControlLeft,
        82 => ProtoPhysicalKey::ControlRight,
        83 => ProtoPhysicalKey::AltLeft,
        84 => ProtoPhysicalKey::AltRight,
        85 => ProtoPhysicalKey::AltGr,
        86 => ProtoPhysicalKey::MetaLeft,
        87 => ProtoPhysicalKey::MetaRight,
        88 => ProtoPhysicalKey::CapsLock,
        89 => ProtoPhysicalKey::NumLock,
        254 => {
            let n = r.read_u8()?;
            if !(1..=24).contains(&n) {
                return Err(ProtoError::InvalidEnum("FunctionKey", u32::from(n)));
            }
            ProtoPhysicalKey::Function(n)
        }
        255 => ProtoPhysicalKey::Other(r.read_u32()?),
        other => {
            return Err(ProtoError::InvalidEnum(
                "ProtoPhysicalKey",
                u32::from(other),
            ))
        }
    })
}

fn write_focus_context(out: &mut Vec<u8>, focus: &ProtoFocusContext) -> Result<(), ProtoError> {
    out.push(focus.field_kind as u8);
    let mut flags = 0u8;
    if focus.private_session {
        flags |= 1 << 0;
    }
    if focus.capabilities.can_delete_before_caret {
        flags |= 1 << 1;
    }
    if focus.capabilities.tracks_caret_moves {
        flags |= 1 << 2;
    }
    out.push(flags);
    write_str(out, &focus.app_id, "app_id", MAX_CLIENT_NAME_BYTES)
}

fn read_focus_context(r: &mut Reader<'_>) -> Result<ProtoFocusContext, ProtoError> {
    let field_kind = ProtoFieldKind::from_u8(r.read_u8()?)?;
    let flags = r.read_u8()?;
    if (flags & !0x07) != 0 {
        return Err(ProtoError::InvalidEnum("FocusFlags", u32::from(flags)));
    }
    let app_id = r.read_str("app_id", MAX_CLIENT_NAME_BYTES)?;
    Ok(ProtoFocusContext {
        field_kind,
        private_session: (flags & (1 << 0)) != 0,
        capabilities: ProtoHostCapabilities {
            can_delete_before_caret: (flags & (1 << 1)) != 0,
            tracks_caret_moves: (flags & (1 << 2)) != 0,
        },
        app_id,
    })
}

fn write_key_event(out: &mut Vec<u8>, key: &ProtoKeyEvent) -> Result<(), ProtoError> {
    write_physical_key(out, key.physical);
    out.push(key.modifiers.to_bits());
    out.push(key.phase as u8);
    let mut flags = 0u8;
    if key.is_dead_key {
        flags |= 1 << 0;
    }
    if key.repeat {
        flags |= 1 << 1;
    }
    out.push(flags);
    write_opt_str(out, key.text.as_deref(), "key.text", MAX_KEY_TEXT_BYTES)?;
    write_opt_str(
        out,
        key.text_before_caret.as_deref(),
        "key.text_before_caret",
        MAX_TEXT_BYTES,
    )?;
    write_opt_str(
        out,
        key.text_after_caret.as_deref(),
        "key.text_after_caret",
        MAX_TEXT_BYTES,
    )
}

fn read_key_event(r: &mut Reader<'_>) -> Result<ProtoKeyEvent, ProtoError> {
    let physical = read_physical_key(r)?;
    let modifiers = ProtoModifiers::from_bits(r.read_u8()?)?;
    let phase = ProtoKeyPhase::from_u8(r.read_u8()?)?;
    let flags = r.read_u8()?;
    if (flags & !0x03) != 0 {
        return Err(ProtoError::InvalidEnum("KeyFlags", u32::from(flags)));
    }
    let text = r.read_opt_str("key.text", MAX_KEY_TEXT_BYTES)?;
    let text_before_caret = r.read_opt_str("key.text_before_caret", MAX_TEXT_BYTES)?;
    let text_after_caret = r.read_opt_str("key.text_after_caret", MAX_TEXT_BYTES)?;
    Ok(ProtoKeyEvent {
        physical,
        text,
        is_dead_key: (flags & (1 << 0)) != 0,
        modifiers,
        repeat: (flags & (1 << 1)) != 0,
        phase,
        text_before_caret,
        text_after_caret,
    })
}

fn write_candidate_list(out: &mut Vec<u8>, list: &ProtoCandidateList) -> Result<(), ProtoError> {
    if list.rows.len() > MAX_CANDIDATES {
        return Err(ProtoError::LengthLimitExceeded {
            field: "candidates",
            got: list.rows.len(),
            max: MAX_CANDIDATES,
        });
    }
    out.push(list.rows.len() as u8);
    out.extend_from_slice(&list.highlighted.to_le_bytes());
    out.push(u8::from(list.entered));
    write_str(out, &list.roman, "candidates.roman", MAX_TEXT_BYTES)?;
    for row in &list.rows {
        write_str(out, &row.text, "candidate.text", MAX_TEXT_BYTES)?;
        write_opt_str(
            out,
            row.secondary_text.as_deref(),
            "candidate.secondary_text",
            MAX_TEXT_BYTES,
        )?;
        out.push(row.kind as u8);
        let mut flags = 0u8;
        if row.is_verbatim {
            flags |= 1 << 0;
        }
        if row.is_removable {
            flags |= 1 << 1;
        }
        out.push(flags);
    }
    Ok(())
}

fn read_candidate_list(r: &mut Reader<'_>) -> Result<ProtoCandidateList, ProtoError> {
    let count = usize::from(r.read_u8()?);
    if count > MAX_CANDIDATES {
        return Err(ProtoError::LengthLimitExceeded {
            field: "candidates",
            got: count,
            max: MAX_CANDIDATES,
        });
    }
    let highlighted = r.read_u16()?;
    if count > 0 && usize::from(highlighted) >= count {
        return Err(ProtoError::InvalidEnum(
            "candidates.highlighted",
            u32::from(highlighted),
        ));
    }
    let entered = r.read_bool("candidates.entered")?;
    let roman = r.read_str("candidates.roman", MAX_TEXT_BYTES)?;
    let mut rows = Vec::with_capacity(count);
    for _ in 0..count {
        let text = r.read_str("candidate.text", MAX_TEXT_BYTES)?;
        let secondary_text = r.read_opt_str("candidate.secondary_text", MAX_TEXT_BYTES)?;
        let kind = ProtoCandidateKind::from_u8(r.read_u8()?)?;
        let flags = r.read_u8()?;
        if (flags & !0x03) != 0 {
            return Err(ProtoError::InvalidEnum("CandidateFlags", u32::from(flags)));
        }
        rows.push(ProtoCandidateRow {
            text,
            secondary_text,
            kind,
            is_verbatim: (flags & (1 << 0)) != 0,
            is_removable: (flags & (1 << 1)) != 0,
        });
    }
    Ok(ProtoCandidateList {
        rows,
        highlighted,
        roman,
        entered,
    })
}

fn write_actions(out: &mut Vec<u8>, actions: &[ProtoAction]) -> Result<(), ProtoError> {
    if actions.len() > MAX_ACTIONS {
        return Err(ProtoError::LengthLimitExceeded {
            field: "actions",
            got: actions.len(),
            max: MAX_ACTIONS,
        });
    }
    out.push(actions.len() as u8);
    for act in actions {
        match act {
            ProtoAction::SetPreedit { text, caret_utf16 } => {
                out.push(ACT_SET_PREEDIT);
                write_str(out, text, "preedit.text", MAX_TEXT_BYTES)?;
                out.extend_from_slice(&caret_utf16.to_le_bytes());
            }
            ProtoAction::ClearPreedit => {
                out.push(ACT_CLEAR_PREEDIT);
            }
            ProtoAction::CommitText(text) => {
                out.push(ACT_COMMIT_TEXT);
                write_str(out, text, "commit.text", MAX_TEXT_BYTES)?;
            }
            ProtoAction::DeleteBeforeCaret(n) => {
                out.push(ACT_DELETE_BEFORE_CARET);
                out.extend_from_slice(&n.to_le_bytes());
            }
            ProtoAction::ShowCandidates(list) => {
                out.push(ACT_SHOW_CANDIDATES);
                write_candidate_list(out, list)?;
            }
            ProtoAction::UpdateCandidates(list) => {
                out.push(ACT_UPDATE_CANDIDATES);
                write_candidate_list(out, list)?;
            }
            ProtoAction::HideCandidates => {
                out.push(ACT_HIDE_CANDIDATES);
            }
            ProtoAction::ModeChanged(mode) => {
                out.push(ACT_MODE_CHANGED);
                out.push(*mode as u8);
            }
        }
    }
    Ok(())
}

fn read_actions(r: &mut Reader<'_>) -> Result<Vec<ProtoAction>, ProtoError> {
    let count = usize::from(r.read_u8()?);
    if count > MAX_ACTIONS {
        return Err(ProtoError::LengthLimitExceeded {
            field: "actions",
            got: count,
            max: MAX_ACTIONS,
        });
    }
    let mut actions = Vec::with_capacity(count);
    for _ in 0..count {
        let tag = r.read_u8()?;
        let act = match tag {
            ACT_SET_PREEDIT => {
                let text = r.read_str("preedit.text", MAX_TEXT_BYTES)?;
                let caret_utf16 = r.read_u32()?;
                ProtoAction::SetPreedit { text, caret_utf16 }
            }
            ACT_CLEAR_PREEDIT => ProtoAction::ClearPreedit,
            ACT_COMMIT_TEXT => ProtoAction::CommitText(r.read_str("commit.text", MAX_TEXT_BYTES)?),
            ACT_DELETE_BEFORE_CARET => ProtoAction::DeleteBeforeCaret(r.read_u32()?),
            ACT_SHOW_CANDIDATES => ProtoAction::ShowCandidates(read_candidate_list(r)?),
            ACT_UPDATE_CANDIDATES => ProtoAction::UpdateCandidates(read_candidate_list(r)?),
            ACT_HIDE_CANDIDATES => ProtoAction::HideCandidates,
            ACT_MODE_CHANGED => ProtoAction::ModeChanged(ProtoTypingMode::from_u8(r.read_u8()?)?),
            other => return Err(ProtoError::UnknownTag(other)),
        };
        actions.push(act);
    }
    Ok(actions)
}

fn write_snapshot(out: &mut Vec<u8>, snap: &SessionSnapshot) -> Result<(), ProtoError> {
    if snap.swallowed_keys.len() > MAX_SWALLOWED_KEYS {
        return Err(ProtoError::LengthLimitExceeded {
            field: "swallowed_keys",
            got: snap.swallowed_keys.len(),
            max: MAX_SWALLOWED_KEYS,
        });
    }
    out.push(snap.active_mode as u8);
    let mut flags = 0u8;
    if snap.is_composing {
        flags |= 1 << 0;
    }
    if snap.candidates_visible {
        flags |= 1 << 1;
    }
    if snap.list_entered {
        flags |= 1 << 2;
    }
    if snap.has_restore {
        flags |= 1 << 3;
    }
    if snap.is_silent {
        flags |= 1 << 4;
    }
    if snap.learning_enabled {
        flags |= 1 << 5;
    }
    if snap.nepali_digits {
        flags |= 1 << 6;
    }
    out.push(flags);
    out.push(snap.theme as u8);
    match snap.mode_switch_shortcut {
        Some(sc) => {
            out.push(1);
            write_physical_key(out, sc.key);
            let mut sflags = 0u8;
            if sc.ctrl {
                sflags |= 1 << 0;
            }
            if sc.alt {
                sflags |= 1 << 1;
            }
            if sc.shift {
                sflags |= 1 << 2;
            }
            if sc.meta {
                sflags |= 1 << 3;
            }
            out.push(sflags);
        }
        None => out.push(0),
    }
    out.push(snap.swallowed_keys.len() as u8);
    for key in &snap.swallowed_keys {
        write_physical_key(out, *key);
    }
    Ok(())
}

fn read_snapshot(r: &mut Reader<'_>) -> Result<SessionSnapshot, ProtoError> {
    let active_mode = ProtoTypingMode::from_u8(r.read_u8()?)?;
    let flags = r.read_u8()?;
    if (flags & 0x80) != 0 {
        return Err(ProtoError::InvalidEnum("SnapshotFlags", u32::from(flags)));
    }
    let theme = ProtoListTheme::from_u8(r.read_u8()?)?;
    let mode_switch_shortcut = match r.read_u8()? {
        0 => None,
        1 => {
            let key = read_physical_key(r)?;
            let sflags = r.read_u8()?;
            if (sflags & !0x0F) != 0 {
                return Err(ProtoError::InvalidEnum("ShortcutFlags", u32::from(sflags)));
            }
            Some(ProtoShortcut {
                key,
                ctrl: (sflags & (1 << 0)) != 0,
                alt: (sflags & (1 << 1)) != 0,
                shift: (sflags & (1 << 2)) != 0,
                meta: (sflags & (1 << 3)) != 0,
            })
        }
        other => return Err(ProtoError::InvalidEnum("ShortcutPresent", u32::from(other))),
    };
    let sw_count = usize::from(r.read_u8()?);
    if sw_count > MAX_SWALLOWED_KEYS {
        return Err(ProtoError::LengthLimitExceeded {
            field: "swallowed_keys",
            got: sw_count,
            max: MAX_SWALLOWED_KEYS,
        });
    }
    let mut swallowed_keys = Vec::with_capacity(sw_count);
    for _ in 0..sw_count {
        swallowed_keys.push(read_physical_key(r)?);
    }
    Ok(SessionSnapshot {
        active_mode,
        is_composing: (flags & (1 << 0)) != 0,
        candidates_visible: (flags & (1 << 1)) != 0,
        list_entered: (flags & (1 << 2)) != 0,
        has_restore: (flags & (1 << 3)) != 0,
        is_silent: (flags & (1 << 4)) != 0,
        learning_enabled: (flags & (1 << 5)) != 0,
        nepali_digits: (flags & (1 << 6)) != 0,
        theme,
        mode_switch_shortcut,
        swallowed_keys,
    })
}

struct Reader<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    fn new(bytes: &'a [u8]) -> Result<Self, ProtoError> {
        if bytes.len() < HEADER_LEN {
            return Err(ProtoError::FrameTooShort {
                got: bytes.len(),
                min: HEADER_LEN,
            });
        }
        if bytes.len() > MAX_FRAME_BYTES {
            return Err(ProtoError::FrameTooLarge {
                got: bytes.len(),
                max: MAX_FRAME_BYTES,
            });
        }
        Ok(Self { bytes, pos: 0 })
    }

    fn take(&mut self, n: usize) -> Result<&'a [u8], ProtoError> {
        let end = self.pos.checked_add(n).ok_or(ProtoError::UnexpectedEof)?;
        if end > self.bytes.len() {
            return Err(ProtoError::UnexpectedEof);
        }
        let slice = &self.bytes[self.pos..end];
        self.pos = end;
        Ok(slice)
    }

    fn read_header(&mut self, expected_kind: u8) -> Result<(u64, u8), ProtoError> {
        let magic = self.take(4)?;
        if magic != MAGIC {
            return Err(ProtoError::BadMagic);
        }
        let version = self.read_u16()?;
        if version != PROTOCOL_VERSION {
            return Err(ProtoError::UnsupportedVersion {
                got: version,
                expected: PROTOCOL_VERSION,
            });
        }
        let kind = self.read_u8()?;
        if kind != expected_kind {
            return Err(ProtoError::UnexpectedKind {
                got: kind,
                expected: expected_kind,
            });
        }
        let seq = self.read_u64()?;
        let tag = self.read_u8()?;
        Ok((seq, tag))
    }

    fn ensure_eof(&self) -> Result<(), ProtoError> {
        if self.pos != self.bytes.len() {
            return Err(ProtoError::TrailingBytes(self.bytes.len() - self.pos));
        }
        Ok(())
    }

    fn read_u8(&mut self) -> Result<u8, ProtoError> {
        Ok(self.take(1)?[0])
    }

    fn read_bool(&mut self, field: &'static str) -> Result<bool, ProtoError> {
        match self.read_u8()? {
            0 => Ok(false),
            1 => Ok(true),
            other => Err(ProtoError::InvalidEnum(field, u32::from(other))),
        }
    }

    fn read_u16(&mut self) -> Result<u16, ProtoError> {
        let b = self.take(2)?;
        Ok(u16::from_le_bytes([b[0], b[1]]))
    }

    fn read_u32(&mut self) -> Result<u32, ProtoError> {
        let b = self.take(4)?;
        Ok(u32::from_le_bytes([b[0], b[1], b[2], b[3]]))
    }

    fn read_u64(&mut self) -> Result<u64, ProtoError> {
        let b = self.take(8)?;
        Ok(u64::from_le_bytes([
            b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7],
        ]))
    }

    fn read_str(&mut self, field: &'static str, max: usize) -> Result<String, ProtoError> {
        let raw_len = self.read_u32()?;
        let len = usize::try_from(raw_len).map_err(|_| ProtoError::LengthLimitExceeded {
            field,
            got: usize::MAX,
            max,
        })?;
        if len > max {
            return Err(ProtoError::LengthLimitExceeded {
                field,
                got: len,
                max,
            });
        }
        let slice = self.take(len)?;
        std::str::from_utf8(slice)
            .map(ToOwned::to_owned)
            .map_err(|_| ProtoError::InvalidUtf8(field))
    }

    fn read_opt_str(
        &mut self,
        field: &'static str,
        max: usize,
    ) -> Result<Option<String>, ProtoError> {
        match self.read_u8()? {
            0 => Ok(None),
            1 => self.read_str(field, max).map(Some),
            other => Err(ProtoError::InvalidEnum(field, u32::from(other))),
        }
    }
}
