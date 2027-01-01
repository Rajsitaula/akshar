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

//! Compact little-endian binary wire codec shared by JNI, iOS C-FFI, WASM, and `akshar-bench`.
//!
//! Frame header (4 bytes):
//! - bytes `0..2`: ASCII magic `b"AW"` (Akshar Wire)
//! - bytes `2..4`: `WIRE_PROTOCOL_VERSION` as `u16` little-endian
//!
//! Response status envelope:
//! - byte `4`: `0` = OK followed by payload; non-zero = error, followed by `u16` `CoreError::wire_code()`
//!   and a length-prefixed UTF-8 diagnostic string (never containing user-typed text).

use crate::error::{CoreError, CoreResult};
use crate::types::{
    Candidate, CandidateKind, FieldPolicy, GlideMode, GlidePoint, GlideRequest, GlideResult,
    InputMode, PrivacyMode, SuggestionRequest, SuggestionResponse, TransliterationMode,
};
use crate::WIRE_PROTOCOL_VERSION;

const MAGIC: [u8; 2] = *b"AW";
const STATUS_OK: u8 = 0;
const STATUS_ERR: u8 = 1;
const MAX_WIRE_ITEMS: usize = 4_096;

/// Encodes a [`SuggestionRequest`] into a single packed binary frame.
pub fn encode_suggestion_request(req: &SuggestionRequest) -> Vec<u8> {
    let mut out = Vec::with_capacity(
        64 + req.composing.len() + req.text_before_cursor.len() + req.text_after_cursor.len(),
    );
    write_header(&mut out);
    out.push(req.mode as u8);
    out.push(req.max_candidates);
    out.push(req.privacy as u8);
    out.push(u8::from(req.can_use_personal_data));
    out.push(pack_field_policy(&req.field));
    out.extend_from_slice(&req.epoch_day.to_le_bytes());
    out.extend_from_slice(&req.generation.to_le_bytes());
    write_str(&mut out, &req.composing);
    write_str(&mut out, &req.text_before_cursor);
    write_str(&mut out, &req.text_after_cursor);
    write_opt_str(&mut out, req.previous_word.as_deref());
    write_opt_str(&mut out, req.previous_previous_word.as_deref());
    out
}

/// Decodes a packed binary [`SuggestionRequest`].
pub fn decode_suggestion_request(bytes: &[u8]) -> CoreResult<SuggestionRequest> {
    let mut r = Reader::new(bytes);
    r.expect_header()?;
    let mode = match r.read_u8()? {
        0 => InputMode::RomanizedNepali,
        1 => InputMode::DevanagariDirect,
        2 => InputMode::EnglishLatin,
        _ => return Err(CoreError::InvalidWire("unknown InputMode")),
    };
    let max_candidates = r.read_u8()?;
    let privacy = match r.read_u8()? {
        0 => PrivacyMode::Normal,
        1 => PrivacyMode::PrivateSession,
        2 => PrivacyMode::SensitiveField,
        _ => return Err(CoreError::InvalidWire("unknown PrivacyMode")),
    };
    let can_use_personal_data = r.read_u8()? != 0;
    let field = unpack_field_policy(r.read_u8()?);
    let epoch_day = r.read_i64()?;
    let generation = r.read_u64()?;
    let composing = r.read_string()?;
    let text_before_cursor = r.read_string()?;
    let text_after_cursor = r.read_string()?;
    let previous_word = r.read_opt_string()?;
    let previous_previous_word = r.read_opt_string()?;
    Ok(SuggestionRequest {
        mode,
        composing,
        text_before_cursor,
        text_after_cursor,
        previous_word,
        previous_previous_word,
        max_candidates,
        privacy,
        can_use_personal_data,
        field,
        epoch_day,
        generation,
    })
}

/// Encodes a `CoreResult<SuggestionResponse>` into a packed binary response envelope.
pub fn encode_suggestion_response(res: &CoreResult<SuggestionResponse>) -> Vec<u8> {
    let mut out = Vec::with_capacity(256);
    write_header(&mut out);
    match res {
        Ok(resp) => {
            out.push(STATUS_OK);
            out.extend_from_slice(&resp.generation.to_le_bytes());
            out.extend_from_slice(&resp.smart_phrase_replace_utf16.to_le_bytes());
            out.push(resp.auto_commit_index.unwrap_or(0xFF));
            write_u32(&mut out, resp.candidates.len() as u32);
            for cand in &resp.candidates {
                write_candidate(&mut out, cand);
            }
        }
        Err(err) => encode_error_body(&mut out, err),
    }
    out
}

/// Decodes a packed binary [`SuggestionResponse`] envelope.
pub fn decode_suggestion_response(bytes: &[u8]) -> CoreResult<SuggestionResponse> {
    let mut r = Reader::new(bytes);
    r.expect_header()?;
    let status = r.read_u8()?;
    if status != STATUS_OK {
        return Err(decode_error_body(&mut r)?);
    }
    let generation = r.read_u64()?;
    let smart_phrase_replace_utf16 = r.read_u32()?;
    let raw_auto = r.read_u8()?;
    let auto_commit_index = if raw_auto == 0xFF {
        None
    } else {
        Some(raw_auto)
    };
    let count = r.read_u32()? as usize;
    if count > MAX_WIRE_ITEMS {
        return Err(CoreError::InvalidWire("candidate count exceeds limit"));
    }
    let mut candidates = Vec::with_capacity(count);
    for _ in 0..count {
        candidates.push(read_candidate(&mut r)?);
    }
    Ok(SuggestionResponse {
        candidates,
        auto_commit_index,
        smart_phrase_replace_utf16,
        generation,
    })
}

/// Encodes a [`GlideRequest`] into a packed binary frame.
pub fn encode_glide_request(req: &GlideRequest) -> Vec<u8> {
    let mut out = Vec::with_capacity(64 + req.points.len() * 8);
    write_header(&mut out);
    out.push(req.mode as u8);
    out.push(req.max_candidates);
    out.push(req.privacy as u8);
    out.push(u8::from(req.can_use_personal_data));
    out.push(u8::from(req.allow_possibly_offensive));
    out.extend_from_slice(&req.generation.to_le_bytes());
    write_opt_str(&mut out, req.previous_word.as_deref());
    write_opt_str(&mut out, req.previous_previous_word.as_deref());
    write_u32(&mut out, req.points.len() as u32);
    for pt in &req.points {
        out.extend_from_slice(&pt.x.to_le_bytes());
        out.extend_from_slice(&pt.y.to_le_bytes());
    }
    out
}

/// Decodes a packed binary [`GlideRequest`].
pub fn decode_glide_request(bytes: &[u8]) -> CoreResult<GlideRequest> {
    let mut r = Reader::new(bytes);
    r.expect_header()?;
    let mode = match r.read_u8()? {
        0 => GlideMode::Disabled,
        1 => GlideMode::LatinDirect,
        2 => GlideMode::RomanizedNepali,
        _ => return Err(CoreError::InvalidWire("unknown GlideMode")),
    };
    let max_candidates = r.read_u8()?;
    let privacy = match r.read_u8()? {
        0 => PrivacyMode::Normal,
        1 => PrivacyMode::PrivateSession,
        2 => PrivacyMode::SensitiveField,
        _ => return Err(CoreError::InvalidWire("unknown PrivacyMode")),
    };
    let can_use_personal_data = r.read_u8()? != 0;
    let allow_possibly_offensive = r.read_u8()? != 0;
    let generation = r.read_u64()?;
    let previous_word = r.read_opt_string()?;
    let previous_previous_word = r.read_opt_string()?;
    let pt_count = r.read_u32()? as usize;
    if pt_count > MAX_WIRE_ITEMS {
        return Err(CoreError::InvalidWire("glide point count exceeds limit"));
    }
    let mut points = Vec::with_capacity(pt_count);
    for _ in 0..pt_count {
        let x = r.read_f32()?;
        let y = r.read_f32()?;
        points.push(GlidePoint { x, y });
    }
    Ok(GlideRequest {
        mode,
        points,
        previous_word,
        previous_previous_word,
        max_candidates,
        privacy,
        can_use_personal_data,
        allow_possibly_offensive,
        generation,
    })
}

/// Encodes a `CoreResult<GlideResult>` response envelope.
pub fn encode_glide_response(res: &CoreResult<GlideResult>) -> Vec<u8> {
    let mut out = Vec::with_capacity(256);
    write_header(&mut out);
    match res {
        Ok(resp) => {
            out.push(STATUS_OK);
            write_opt_str(&mut out, resp.primary_commit_text.as_deref());
            write_opt_str(&mut out, resp.raw_source_text.as_deref());
            write_opt_str(&mut out, resp.captured_key_path.as_deref());
            write_u32(&mut out, resp.candidates.len() as u32);
            for cand in &resp.candidates {
                write_candidate(&mut out, cand);
            }
        }
        Err(err) => encode_error_body(&mut out, err),
    }
    out
}

/// Decodes a packed binary [`GlideResult`] response envelope.
pub fn decode_glide_response(bytes: &[u8]) -> CoreResult<GlideResult> {
    let mut r = Reader::new(bytes);
    r.expect_header()?;
    let status = r.read_u8()?;
    if status != STATUS_OK {
        return Err(decode_error_body(&mut r)?);
    }
    let primary_commit_text = r.read_opt_string()?;
    let raw_source_text = r.read_opt_string()?;
    let captured_key_path = r.read_opt_string()?;
    let count = r.read_u32()? as usize;
    if count > MAX_WIRE_ITEMS {
        return Err(CoreError::InvalidWire(
            "glide candidate count exceeds limit",
        ));
    }
    let mut candidates = Vec::with_capacity(count);
    for _ in 0..count {
        candidates.push(read_candidate(&mut r)?);
    }
    Ok(GlideResult {
        primary_commit_text,
        raw_source_text,
        captured_key_path,
        candidates,
    })
}

/// Encodes a standalone error frame (used by JNI/FFI on invalid handles or caught panics).
pub fn encode_error_frame(err: &CoreError) -> Vec<u8> {
    let mut out = Vec::with_capacity(64);
    write_header(&mut out);
    encode_error_body(&mut out, err);
    out
}

fn write_header(out: &mut Vec<u8>) {
    out.extend_from_slice(&MAGIC);
    out.extend_from_slice(&WIRE_PROTOCOL_VERSION.to_le_bytes());
}

fn encode_error_body(out: &mut Vec<u8>, err: &CoreError) {
    out.push(STATUS_ERR);
    out.extend_from_slice(&err.wire_code().to_le_bytes());
    write_str(out, &err.to_string());
}

fn decode_error_body(r: &mut Reader<'_>) -> CoreResult<CoreError> {
    let code = r.read_u16()?;
    let _msg = r.read_string()?;
    Ok(match code {
        1 => CoreError::unsupported("wire", "remote_unsupported"),
        2 => CoreError::InvalidFormat {
            format: "wire",
            detail: String::from("format error"),
        },
        3 => CoreError::ChecksumMismatch {
            format: "wire",
            expected: 0,
            actual: 0,
        },
        4 => CoreError::InvalidArgument("wire"),
        5 => CoreError::InvalidWire("remote_invalid_wire"),
        6 => CoreError::InvalidHandle,
        7 => CoreError::Cancelled,
        8 => CoreError::CapacityExceeded("wire"),
        _ => CoreError::Internal("remote_internal"),
    })
}

fn pack_field_policy(fp: &FieldPolicy) -> u8 {
    let mut bits = 0u8;
    if fp.allow_auto_commit {
        bits |= 1 << 0;
    }
    if fp.allow_suggestions {
        bits |= 1 << 1;
    }
    if fp.allow_language_model {
        bits |= 1 << 2;
    }
    if fp.allow_possibly_offensive {
        bits |= 1 << 3;
    }
    if fp.autocorrect_opt_in {
        bits |= 1 << 4;
    }
    if fp.devanagari_digit_candidate {
        bits |= 1 << 5;
    }
    if fp.transliteration_mode == TransliterationMode::NepaliOnly {
        bits |= 1 << 6;
    }
    bits
}

fn unpack_field_policy(bits: u8) -> FieldPolicy {
    FieldPolicy {
        allow_auto_commit: (bits & (1 << 0)) != 0,
        allow_suggestions: (bits & (1 << 1)) != 0,
        allow_language_model: (bits & (1 << 2)) != 0,
        allow_possibly_offensive: (bits & (1 << 3)) != 0,
        autocorrect_opt_in: (bits & (1 << 4)) != 0,
        devanagari_digit_candidate: (bits & (1 << 5)) != 0,
        transliteration_mode: if (bits & (1 << 6)) != 0 {
            TransliterationMode::NepaliOnly
        } else {
            TransliterationMode::BilingualMixed
        },
    }
}

fn write_candidate(out: &mut Vec<u8>, cand: &Candidate) {
    write_str(out, &cand.text);
    write_opt_str(out, cand.secondary_text.as_deref());
    write_opt_str(out, cand.raw_typed_text.as_deref());
    out.extend_from_slice(&cand.confidence.to_le_bytes());
    out.push(cand.kind as u8);
    let mut flags = 0u8;
    if cand.is_auto_commit {
        flags |= 1 << 0;
    }
    if cand.is_verbatim {
        flags |= 1 << 1;
    }
    if cand.is_eligible_for_user_removal {
        flags |= 1 << 2;
    }
    out.push(flags);
}

fn read_candidate(r: &mut Reader<'_>) -> CoreResult<Candidate> {
    let text = r.read_string()?;
    let secondary_text = r.read_opt_string()?;
    let raw_typed_text = r.read_opt_string()?;
    let confidence = r.read_f64()?;
    let kind = match r.read_u8()? {
        0 => CandidateKind::Word,
        1 => CandidateKind::SmartPhrase,
        2 => CandidateKind::Date,
        3 => CandidateKind::DevanagariDigit,
        _ => return Err(CoreError::InvalidWire("unknown CandidateKind")),
    };
    let flags = r.read_u8()?;
    Ok(Candidate {
        text,
        secondary_text,
        raw_typed_text,
        confidence,
        kind,
        is_auto_commit: (flags & (1 << 0)) != 0,
        is_verbatim: (flags & (1 << 1)) != 0,
        is_eligible_for_user_removal: (flags & (1 << 2)) != 0,
    })
}

fn write_u32(out: &mut Vec<u8>, value: u32) {
    out.extend_from_slice(&value.to_le_bytes());
}

fn write_str(out: &mut Vec<u8>, s: &str) {
    write_u32(out, s.len() as u32);
    out.extend_from_slice(s.as_bytes());
}

fn write_opt_str(out: &mut Vec<u8>, s: Option<&str>) {
    match s {
        Some(v) => {
            out.push(1);
            write_str(out, v);
        }
        None => out.push(0),
    }
}

struct Reader<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    const fn new(bytes: &'a [u8]) -> Self {
        Self { bytes, pos: 0 }
    }

    fn take(&mut self, n: usize) -> CoreResult<&'a [u8]> {
        let end = self
            .pos
            .checked_add(n)
            .ok_or(CoreError::InvalidWire("length overflow"))?;
        if end > self.bytes.len() {
            return Err(CoreError::InvalidWire("unexpected EOF"));
        }
        let slice = &self.bytes[self.pos..end];
        self.pos = end;
        Ok(slice)
    }

    fn expect_header(&mut self) -> CoreResult<()> {
        let hdr = self.take(4)?;
        if hdr[0..2] != MAGIC {
            return Err(CoreError::InvalidWire("bad magic"));
        }
        let ver = u16::from_le_bytes([hdr[2], hdr[3]]);
        if ver != WIRE_PROTOCOL_VERSION {
            return Err(CoreError::InvalidWire("unsupported wire protocol version"));
        }
        Ok(())
    }

    fn read_u8(&mut self) -> CoreResult<u8> {
        Ok(self.take(1)?[0])
    }

    fn read_u16(&mut self) -> CoreResult<u16> {
        let b = self.take(2)?;
        Ok(u16::from_le_bytes([b[0], b[1]]))
    }

    fn read_u32(&mut self) -> CoreResult<u32> {
        let b = self.take(4)?;
        Ok(u32::from_le_bytes([b[0], b[1], b[2], b[3]]))
    }

    fn read_u64(&mut self) -> CoreResult<u64> {
        let b = self.take(8)?;
        Ok(u64::from_le_bytes([
            b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7],
        ]))
    }

    fn read_i64(&mut self) -> CoreResult<i64> {
        let b = self.take(8)?;
        Ok(i64::from_le_bytes([
            b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7],
        ]))
    }

    fn read_f32(&mut self) -> CoreResult<f32> {
        let b = self.take(4)?;
        Ok(f32::from_le_bytes([b[0], b[1], b[2], b[3]]))
    }

    fn read_f64(&mut self) -> CoreResult<f64> {
        let b = self.take(8)?;
        Ok(f64::from_le_bytes([
            b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7],
        ]))
    }

    fn read_string(&mut self) -> CoreResult<String> {
        let len = self.read_u32()? as usize;
        let slice = self.take(len)?;
        std::str::from_utf8(slice)
            .map(ToOwned::to_owned)
            .map_err(|_| CoreError::InvalidWire("invalid UTF-8 string"))
    }

    fn read_opt_string(&mut self) -> CoreResult<Option<String>> {
        match self.read_u8()? {
            0 => Ok(None),
            1 => self.read_string().map(Some),
            _ => Err(CoreError::InvalidWire("invalid optional tag")),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn suggestion_request_and_response_round_trip() {
        let req = SuggestionRequest {
            mode: InputMode::RomanizedNepali,
            composing: String::from("namaste"),
            text_before_cursor: String::from("मेरो namaste"),
            text_after_cursor: String::new(),
            previous_word: Some(String::from("मेरो")),
            previous_previous_word: None,
            max_candidates: 8,
            privacy: PrivacyMode::Normal,
            can_use_personal_data: true,
            field: FieldPolicy {
                devanagari_digit_candidate: true,
                ..FieldPolicy::default()
            },
            epoch_day: 20_818,
            generation: 42,
        };
        let encoded = encode_suggestion_request(&req);
        let decoded = decode_suggestion_request(&encoded).expect("decode request");
        assert_eq!(decoded, req);

        let resp = SuggestionResponse {
            candidates: vec![
                Candidate {
                    text: String::from("नमस्ते"),
                    secondary_text: Some(String::from("namaste")),
                    raw_typed_text: Some(String::from("namaste")),
                    confidence: 0.94,
                    kind: CandidateKind::Word,
                    is_auto_commit: true,
                    is_verbatim: false,
                    is_eligible_for_user_removal: true,
                },
                Candidate {
                    text: String::from("namaste"),
                    secondary_text: None,
                    raw_typed_text: None,
                    confidence: 0.06,
                    kind: CandidateKind::Word,
                    is_auto_commit: false,
                    is_verbatim: true,
                    is_eligible_for_user_removal: false,
                },
            ],
            auto_commit_index: Some(0),
            smart_phrase_replace_utf16: 0,
            generation: 42,
        };
        let encoded_resp = encode_suggestion_response(&Ok(resp.clone()));
        let decoded_resp = decode_suggestion_response(&encoded_resp).expect("decode response");
        assert_eq!(decoded_resp, resp);
    }

    #[test]
    fn glide_request_and_error_frame_round_trip() {
        let req = GlideRequest {
            mode: GlideMode::RomanizedNepali,
            points: vec![
                GlidePoint { x: 100.5, y: 210.0 },
                GlidePoint {
                    x: 420.25,
                    y: 140.75,
                },
            ],
            previous_word: Some(String::from("आज")),
            previous_previous_word: None,
            max_candidates: 8,
            privacy: PrivacyMode::PrivateSession,
            can_use_personal_data: false,
            allow_possibly_offensive: false,
            generation: 7,
        };
        let bytes = encode_glide_request(&req);
        assert_eq!(decode_glide_request(&bytes).expect("decode glide"), req);

        let err_frame = encode_error_frame(&CoreError::Cancelled);
        assert_eq!(
            decode_suggestion_response(&err_frame),
            Err(CoreError::Cancelled)
        );
    }

    #[test]
    fn rejects_bad_magic_and_version() {
        assert!(decode_suggestion_request(b"XX\x01\x00").is_err());
        assert!(decode_suggestion_request(b"AW\x99\x00").is_err());
    }
}
