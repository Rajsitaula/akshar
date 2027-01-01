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

use std::io::Cursor;

use akshar_win_proto::{
    build_pipe_sddl, decode_request, decode_response, encode_request, encode_response,
    format_pipe_name, format_single_instance_mutex_name, read_frame, validate_sid_string,
    write_frame, ClientArch, ProtoAction, ProtoCandidateKind, ProtoCandidateList,
    ProtoCandidateRow, ProtoEngineKind, ProtoError, ProtoFieldKind, ProtoFocusContext,
    ProtoHostCapabilities, ProtoKeyEvent, ProtoKeyPhase, ProtoListTheme, ProtoModifiers,
    ProtoPhysicalKey, ProtoShortcut, ProtoTypingMode, Request, RequestFrame, Response,
    ResponseFrame, SessionSnapshot, CLSID_AKSHAR_TIP, GUID_PROFILE_NEPALI, MAX_ACTIONS,
    MAX_CANDIDATES, MAX_FRAME_BYTES, MAX_TEXT_BYTES, PIPE_CLIENT_DESIRED_ACCESS, PROTOCOL_VERSION,
};

fn sample_key() -> ProtoKeyEvent {
    ProtoKeyEvent {
        physical: ProtoPhysicalKey::KeyN,
        text: Some(String::from("n")),
        is_dead_key: false,
        modifiers: ProtoModifiers {
            shift: false,
            ctrl: false,
            alt: false,
            meta: false,
            alt_gr: false,
            caps_lock: true,
            num_lock: true,
        },
        repeat: false,
        phase: ProtoKeyPhase::Press,
        text_before_caret: Some(String::from("मेरो ")),
        text_after_caret: Some(String::from("।")),
    }
}

fn sample_snapshot() -> SessionSnapshot {
    SessionSnapshot {
        active_mode: ProtoTypingMode::RomanizedMixed,
        is_composing: true,
        candidates_visible: true,
        list_entered: false,
        has_restore: true,
        is_silent: false,
        learning_enabled: true,
        nepali_digits: true,
        theme: ProtoListTheme::Dark,
        mode_switch_shortcut: Some(ProtoShortcut::DEFAULT_WINDOWS),
        swallowed_keys: vec![
            ProtoPhysicalKey::KeyN,
            ProtoPhysicalKey::Function(12),
            ProtoPhysicalKey::Other(0xE045),
        ],
    }
}

fn sample_candidates() -> ProtoCandidateList {
    ProtoCandidateList {
        rows: vec![
            ProtoCandidateRow {
                text: String::from("नमस्ते"),
                secondary_text: Some(String::from("namaste")),
                kind: ProtoCandidateKind::Word,
                is_verbatim: false,
                is_removable: true,
            },
            ProtoCandidateRow {
                text: String::from("namaste"),
                secondary_text: None,
                kind: ProtoCandidateKind::Word,
                is_verbatim: true,
                is_removable: false,
            },
        ],
        highlighted: 0,
        roman: String::from("namaste"),
        entered: true,
    }
}

#[test]
fn round_trips_every_request_variant_and_truncations_fail() {
    let requests = vec![
        Request::Hello {
            client_pid: 1234,
            client_arch: ClientArch::X64,
            client_name: String::from("notepad.exe"),
        },
        Request::FocusIn {
            context_id: 7,
            focus: ProtoFocusContext {
                field_kind: ProtoFieldKind::Text,
                private_session: false,
                capabilities: ProtoHostCapabilities {
                    can_delete_before_caret: true,
                    tracks_caret_moves: true,
                },
                app_id: String::from("WINWORD.EXE"),
            },
        },
        Request::UpdateContext {
            context_id: 7,
            focus: ProtoFocusContext {
                field_kind: ProtoFieldKind::Password,
                private_session: true,
                capabilities: ProtoHostCapabilities::default(),
                app_id: String::from("msedge.exe"),
            },
        },
        Request::FocusOut { context_id: 7 },
        Request::CaretMoved { context_id: 7 },
        Request::CompositionTerminated { context_id: 7 },
        Request::TestKey {
            context_id: 7,
            key: sample_key(),
        },
        Request::ProcessKey {
            context_id: 7,
            key: sample_key(),
        },
        Request::CandidateClicked {
            context_id: 7,
            index: 2,
        },
        Request::CandidateRemoved {
            context_id: 7,
            index: 1,
        },
        Request::SetMode {
            context_id: 7,
            mode: ProtoTypingMode::DirectPreetiHalfShift,
        },
        Request::ToggleMode { context_id: 7 },
        Request::SetLearningEnabled { enabled: false },
        Request::PollPending { context_id: 7 },
        Request::CloseContext { context_id: 7 },
        Request::Ping,
        Request::Shutdown,
    ];

    for (i, req) in requests.into_iter().enumerate() {
        let frame = RequestFrame {
            seq: (i as u64) + 100,
            request: req,
        };
        let wire = encode_request(&frame).expect("encode request");
        let mut cursor = Cursor::new(Vec::new());
        write_frame(&mut cursor, &wire).expect("write frame");
        cursor.set_position(0);
        let body = read_frame(&mut cursor).expect("read frame");
        let decoded = decode_request(&body).expect("decode request");
        assert_eq!(decoded, frame);

        // Every truncated prefix must return Err.
        for cut in 0..body.len() {
            assert!(
                decode_request(&body[..cut]).is_err(),
                "truncated request at {cut}/{} must fail",
                body.len()
            );
        }

        // Trailing bytes must return Err.
        let mut with_extra = body.clone();
        with_extra.push(0);
        assert_eq!(
            decode_request(&with_extra),
            Err(ProtoError::TrailingBytes(1))
        );

        // Decoding a request body as a response must fail with UnexpectedKind.
        assert!(matches!(
            decode_response(&body),
            Err(ProtoError::UnexpectedKind { .. })
        ));
    }
}

#[test]
fn round_trips_every_response_variant_and_truncations_fail() {
    let responses = vec![
        Response::HelloAck {
            host_pid: 4321,
            snapshot: sample_snapshot(),
        },
        Response::Actions {
            actions: vec![
                ProtoAction::SetPreedit {
                    text: String::from("नमस्ते"),
                    caret_utf16: 6,
                },
                ProtoAction::ClearPreedit,
                ProtoAction::CommitText(String::from("नमस्ते ")),
                ProtoAction::DeleteBeforeCaret(7),
                ProtoAction::ShowCandidates(sample_candidates()),
                ProtoAction::UpdateCandidates(sample_candidates()),
                ProtoAction::HideCandidates,
                ProtoAction::ModeChanged(ProtoTypingMode::English),
            ],
            snapshot: sample_snapshot(),
        },
        Response::KeyTest {
            swallow: true,
            commits_before_passthrough: false,
            snapshot: sample_snapshot(),
        },
        Response::KeyHandled {
            swallow: true,
            actions: vec![ProtoAction::CommitText(String::from("म"))],
            snapshot: SessionSnapshot {
                mode_switch_shortcut: None,
                ..sample_snapshot()
            },
        },
        Response::Pong {
            host_pid: 4321,
            engine_kind: ProtoEngineKind::RealCore,
            active_contexts: 3,
            working_set_kib: 18_432,
        },
        Response::Ack,
        Response::Error { code: 404 },
    ];

    for (i, resp) in responses.into_iter().enumerate() {
        let frame = ResponseFrame {
            seq: (i as u64) + 500,
            response: resp,
        };
        let wire = encode_response(&frame).expect("encode response");
        let mut cursor = Cursor::new(wire);
        let body = read_frame(&mut cursor).expect("read frame");
        let decoded = decode_response(&body).expect("decode response");
        assert_eq!(decoded, frame);

        for cut in 0..body.len() {
            assert!(
                decode_response(&body[..cut]).is_err(),
                "truncated response at {cut}/{} must fail",
                body.len()
            );
        }
        let mut with_extra = body.clone();
        with_extra.push(0xAA);
        assert_eq!(
            decode_response(&with_extra),
            Err(ProtoError::TrailingBytes(1))
        );
    }
}

#[test]
fn rejects_wrong_version_bad_magic_and_limits() {
    let valid = encode_request(&RequestFrame {
        seq: 1,
        request: Request::Ping,
    })
    .unwrap();
    let body = &valid[4..];

    // Bad magic
    let mut bad_magic = body.to_vec();
    bad_magic[0] = b'X';
    assert_eq!(decode_request(&bad_magic), Err(ProtoError::BadMagic));

    // Wrong version
    let mut wrong_ver = body.to_vec();
    wrong_ver[4..6].copy_from_slice(&(PROTOCOL_VERSION + 1).to_le_bytes());
    assert_eq!(
        decode_request(&wrong_ver),
        Err(ProtoError::UnsupportedVersion {
            got: PROTOCOL_VERSION + 1,
            expected: PROTOCOL_VERSION
        })
    );

    // Oversized text rejected on encode
    let too_long = "a".repeat(MAX_TEXT_BYTES + 1);
    let err = encode_response(&ResponseFrame {
        seq: 2,
        response: Response::Actions {
            actions: vec![ProtoAction::CommitText(too_long)],
            snapshot: SessionSnapshot::default(),
        },
    })
    .unwrap_err();
    assert!(matches!(err, ProtoError::LengthLimitExceeded { .. }));

    // Oversized actions count rejected on encode
    let err = encode_response(&ResponseFrame {
        seq: 3,
        response: Response::Actions {
            actions: vec![ProtoAction::HideCandidates; MAX_ACTIONS + 1],
            snapshot: SessionSnapshot::default(),
        },
    })
    .unwrap_err();
    assert!(matches!(err, ProtoError::LengthLimitExceeded { .. }));

    // Oversized candidates count rejected on encode
    let mut too_many = sample_candidates();
    too_many.rows = vec![too_many.rows[0].clone(); MAX_CANDIDATES + 1];
    let err = encode_response(&ResponseFrame {
        seq: 4,
        response: Response::Actions {
            actions: vec![ProtoAction::ShowCandidates(too_many)],
            snapshot: SessionSnapshot::default(),
        },
    })
    .unwrap_err();
    assert!(matches!(err, ProtoError::LengthLimitExceeded { .. }));

    // Oversized frame length header rejected before allocating
    let mut big_len = Vec::new();
    big_len.extend_from_slice(&((MAX_FRAME_BYTES as u32) + 1).to_le_bytes());
    let mut cur = Cursor::new(big_len);
    assert!(matches!(
        read_frame(&mut cur),
        Err(ProtoError::FrameTooLarge { .. })
    ));
}

#[test]
fn debug_formatting_redacts_all_user_text() {
    let key = ProtoKeyEvent {
        physical: ProtoPhysicalKey::KeyS,
        text: Some(String::from("SECRET_CHAR")),
        is_dead_key: false,
        modifiers: ProtoModifiers::NONE,
        repeat: false,
        phase: ProtoKeyPhase::Press,
        text_before_caret: Some(String::from("TOP_SECRET_BEFORE")),
        text_after_caret: Some(String::from("TOP_SECRET_AFTER")),
    };
    let list = ProtoCandidateList {
        rows: vec![ProtoCandidateRow {
            text: String::from("SECRET_CANDIDATE"),
            secondary_text: Some(String::from("SECRET_SECONDARY")),
            kind: ProtoCandidateKind::Word,
            is_verbatim: false,
            is_removable: true,
        }],
        highlighted: 0,
        roman: String::from("SECRET_ROMAN"),
        entered: false,
    };
    let act_commit = ProtoAction::CommitText(String::from("SECRET_COMMIT"));
    let act_preedit = ProtoAction::SetPreedit {
        text: String::from("SECRET_PREEDIT"),
        caret_utf16: 4,
    };

    let joined = format!("{key:?} {list:?} {act_commit:?} {act_preedit:?}");
    assert!(!joined.contains("SECRET"), "Debug leaked text: {joined}");
}

#[test]
fn sid_validation_and_pipe_security_helpers() {
    let sid = "S-1-5-21-3623811015-3361044348-30300820-1001";
    assert!(validate_sid_string(sid).is_ok());

    let pipe = format_pipe_name(sid, 0, 0x0003_E7A1).unwrap();
    assert_eq!(
        pipe,
        r"\\.\pipe\akshar-ime-v1-S-1-5-21-3623811015-3361044348-30300820-1001-000000000003e7a1"
    );

    let mutex = format_single_instance_mutex_name(sid, 0, 0x0003_E7A1).unwrap();
    assert!(mutex.starts_with(r"Local\AksharWinHost-v1-"));

    let sddl = build_pipe_sddl(sid).unwrap();
    assert_eq!(
        sddl,
        format!("D:P(A;;GA;;;{sid})(A;;0x0012019b;;;AC)S:(ML;;NW;;;LW)")
    );
    // Confirm FILE_CREATE_PIPE_INSTANCE (0x0004) is NOT in AppContainer access mask.
    assert_eq!(PIPE_CLIENT_DESIRED_ACCESS & 0x0004, 0);
    // Confirm READ_CONTROL (0x0002_0000), FILE_READ_DATA (0x1), FILE_WRITE_DATA (0x2) are present.
    assert_ne!(PIPE_CLIENT_DESIRED_ACCESS & 0x0002_0000, 0);
    assert_ne!(PIPE_CLIENT_DESIRED_ACCESS & 0x0001, 0);
    assert_ne!(PIPE_CLIENT_DESIRED_ACCESS & 0x0002, 0);

    // Reject SDDL injection and invalid SIDs
    for bad in [
        "",
        "WD",
        "S-1-5",
        "S-2-5-21-1",
        "S-1-5-21-1)(A;;GA;;;WD",
        r"S-1-5-21-1\..\other",
        "S-1-5-21-abc",
        "S-1-5-21-99999999999",
    ] {
        assert_eq!(validate_sid_string(bad), Err(ProtoError::InvalidSid));
        assert_eq!(build_pipe_sddl(bad), Err(ProtoError::InvalidSid));
        assert_eq!(format_pipe_name(bad, 0, 1), Err(ProtoError::InvalidSid));
    }

    assert_ne!(CLSID_AKSHAR_TIP, GUID_PROFILE_NEPALI);
    assert!(CLSID_AKSHAR_TIP.to_braced_string().starts_with('{'));
    assert!(CLSID_AKSHAR_TIP.to_braced_string().ends_with('}'));
}

#[test]
fn fuzz_10000_random_and_mutated_frames_never_panic() {
    let mut state = 0x9E37_79B9_7F4A_7C15u64;
    let mut next_u64 = || -> u64 {
        state ^= state << 13;
        state ^= state >> 7;
        state ^= state << 17;
        state
    };

    let seed_req = encode_request(&RequestFrame {
        seq: 42,
        request: Request::ProcessKey {
            context_id: 9,
            key: sample_key(),
        },
    })
    .unwrap();
    let seed_resp = encode_response(&ResponseFrame {
        seq: 42,
        response: Response::KeyHandled {
            swallow: true,
            actions: vec![
                ProtoAction::ShowCandidates(sample_candidates()),
                ProtoAction::SetPreedit {
                    text: String::from("नमस्ते"),
                    caret_utf16: 6,
                },
            ],
            snapshot: sample_snapshot(),
        },
    })
    .unwrap();

    for i in 0..10_000usize {
        if i % 3 == 0 {
            // Pure random bytes
            let len = (next_u64() as usize) % 256;
            let mut buf = vec![0u8; len];
            for b in &mut buf {
                *b = (next_u64() & 0xFF) as u8;
            }
            let _ = decode_request(&buf);
            let _ = decode_response(&buf);
        } else if i % 3 == 1 {
            // Bit-flipped request with valid header
            let mut buf = seed_req[4..].to_vec();
            let pos = 15 + ((next_u64() as usize) % (buf.len() - 15));
            buf[pos] ^= ((next_u64() & 0xFF) as u8).max(1);
            let _ = decode_request(&buf);
        } else {
            // Bit-flipped or truncated response
            let mut buf = seed_resp[4..].to_vec();
            let pos = 15 + ((next_u64() as usize) % (buf.len() - 15));
            buf[pos] ^= ((next_u64() & 0xFF) as u8).max(1);
            if next_u64() & 1 == 0 {
                let cut = (next_u64() as usize) % buf.len();
                buf.truncate(cut);
            }
            let _ = decode_response(&buf);
        }
    }
}
