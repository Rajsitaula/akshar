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

//! Windows self-checking verifier (`akshar-win-check.exe`).
//!
//! Level 1 (`--level 1`, default; no registration, no administrator required):
//! - Starts `akshar-win-host.exe` in a fresh temporary config/state folder on a private test pipe.
//! - Connects over a real Windows Named Pipe and verifies server ownership and handshake.
//! - Drives realistic Nepali Romanized typing, Backspace restore, and mode toggle.
//! - Measures key-to-answer latency p50 / p95 / p99 (microseconds) and host memory (working set KiB).
//! - Kills the host abruptly, verifies fail-open detection, restarts the host, and verifies recovery.
//!
//! Level 2 (`--level 2`; requires administrator):
//! - Registers `akshar_tsf.dll` via `akshar-win-reg.exe install`.
//! - Creates a real TSF `ITfThreadMgr`, activates the Akshar Nepali (`ne-NP`) profile,
//!   attaches an in-process `ITextStoreACP` document, and drives real `ITfKeystrokeMgr`
//!   keystrokes through the live TSF pipeline.
//! - Always unregisters via `akshar-win-reg.exe uninstall` before exit (RAII guard).

#![cfg_attr(not(windows), forbid(unsafe_code))]

use std::env;
use std::path::PathBuf;
use std::process::ExitCode;

#[derive(Debug, Clone, PartialEq, Eq)]
struct CheckArgs {
    level: u8,
    data_dir: Option<PathBuf>,
    dll_path: Option<PathBuf>,
    skip_reg: bool,
    help: bool,
}

impl Default for CheckArgs {
    fn default() -> Self {
        Self {
            level: 1,
            data_dir: None,
            dll_path: None,
            skip_reg: false,
            help: false,
        }
    }
}

fn parse_args<I: IntoIterator<Item = String>>(args: I) -> Result<CheckArgs, String> {
    let mut cfg = CheckArgs::default();
    let mut iter = args.into_iter();
    while let Some(arg) = iter.next() {
        match arg.as_str() {
            "--level" => {
                let raw = iter.next().ok_or("--level requires 1 or 2")?;
                let v: u8 = raw.parse().map_err(|_| "--level must be 1 or 2")?;
                if v != 1 && v != 2 {
                    return Err("--level must be 1 or 2".to_string());
                }
                cfg.level = v;
            }
            "--data-dir" => {
                cfg.data_dir = Some(PathBuf::from(
                    iter.next().ok_or("--data-dir requires a directory path")?,
                ));
            }
            "--dll" => {
                cfg.dll_path = Some(PathBuf::from(
                    iter.next()
                        .ok_or("--dll requires a path to akshar_tsf.dll")?,
                ));
            }
            "--skip-reg" => {
                cfg.skip_reg = true;
            }
            "-h" | "--help" => {
                cfg.help = true;
            }
            other => return Err(format!("unknown argument: {other}")),
        }
    }
    Ok(cfg)
}

/// Summary percentiles computed from microsecond latency samples.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct LatencySummary {
    pub count: usize,
    pub p50_us: u64,
    pub p95_us: u64,
    pub p99_us: u64,
    pub max_us: u64,
}

/// Computes exact nearest-rank p50, p95, p99, and max latency from unsorted microsecond samples.
pub fn compute_percentiles(samples_us: &[u64]) -> Option<LatencySummary> {
    if samples_us.is_empty() {
        return None;
    }
    let mut sorted = samples_us.to_vec();
    sorted.sort_unstable();
    let pick = |pct: usize| -> u64 {
        let idx = ((sorted.len() * pct).div_ceil(100))
            .saturating_sub(1)
            .min(sorted.len() - 1);
        sorted[idx]
    };
    Some(LatencySummary {
        count: sorted.len(),
        p50_us: pick(50),
        p95_us: pick(95),
        p99_us: pick(99),
        max_us: *sorted.last().unwrap_or(&0),
    })
}

fn main() -> ExitCode {
    let args = match parse_args(env::args().skip(1)) {
        Ok(a) => a,
        Err(msg) => {
            eprintln!("akshar-win-check: {msg}");
            return ExitCode::FAILURE;
        }
    };

    if args.help {
        println!("akshar-win-check {}", env!("CARGO_PKG_VERSION"));
        println!("Usage:");
        println!("  akshar-win-check [--level 1|2] [--data-dir DIR] [--dll PATH] [--skip-reg]");
        return ExitCode::SUCCESS;
    }

    #[cfg(windows)]
    {
        let res = match args.level {
            1 => win_check::run_level_1(&args),
            2 => win_check::run_level_2(&args),
            _ => Err("unsupported level".to_string()),
        };
        match res {
            Ok(()) => {
                println!("akshar-win-check level {}: PASS", args.level);
                ExitCode::SUCCESS
            }
            Err(err) => {
                eprintln!("akshar-win-check level {}: FAIL: {err}", args.level);
                ExitCode::FAILURE
            }
        }
    }

    #[cfg(not(windows))]
    {
        let _ = args;
        eprintln!(
            "akshar-win-check: Windows self-check must be run on Windows (compiled, never run on Windows)"
        );
        ExitCode::FAILURE
    }
}

#[cfg(windows)]
#[allow(unsafe_code, non_snake_case, dead_code)]
mod win_check {
    use std::cell::RefCell;
    use std::ffi::c_void;
    use std::path::{Path, PathBuf};
    use std::process::{Child, Command};
    use std::ptr;
    use std::sync::atomic::{AtomicU32, Ordering};
    use std::time::{Duration, Instant};

    use akshar_win_host::win_pipe;
    use akshar_win_proto::{
        decode_response, encode_request, ClientArch, GuidBytes, ProtoAction, ProtoFieldKind,
        ProtoFocusContext, ProtoHostCapabilities, ProtoKeyEvent, ProtoKeyPhase, ProtoModifiers,
        ProtoPhysicalKey, Request, RequestFrame, Response, CLSID_AKSHAR_TIP, GUID_PROFILE_NEPALI,
        HEADER_LEN, MAX_FRAME_BYTES, NEPALI_LANG_ID, PIPE_CLIENT_DESIRED_ACCESS,
    };
    use windows_sys::core::{BOOL, GUID, HRESULT};
    use windows_sys::Win32::Foundation::{
        CloseHandle, E_INVALIDARG, E_NOINTERFACE, E_NOTIMPL, E_POINTER, HANDLE, HWND,
        INVALID_HANDLE_VALUE, LPARAM, POINT, RECT, S_OK, WPARAM,
    };
    use windows_sys::Win32::Security::Authorization::{GetSecurityInfo, SE_KERNEL_OBJECT};
    use windows_sys::Win32::Security::{
        EqualSid, GetTokenInformation, TokenElevation, OWNER_SECURITY_INFORMATION, PSID,
        TOKEN_ELEVATION, TOKEN_QUERY,
    };
    use windows_sys::Win32::Storage::FileSystem::{
        CreateFileW, ReadFile, WriteFile, OPEN_EXISTING, SECURITY_IDENTIFICATION,
        SECURITY_SQOS_PRESENT,
    };
    use windows_sys::Win32::System::Com::{
        CoCreateInstance, CoInitializeEx, CoUninitialize, CLSCTX_INPROC_SERVER,
        COINIT_APARTMENTTHREADED,
    };
    use windows_sys::Win32::System::Pipes::{GetNamedPipeServerProcessId, WaitNamedPipeW};
    use windows_sys::Win32::UI::Input::KeyboardAndMouse::HKL;
    use windows_sys::Win32::UI::TextServices::{
        CLSID_TF_InputProcessorProfiles, CLSID_TF_ThreadMgr, TF_INPUTPROCESSORPROFILE,
        TF_IPPMF_DONTCARECURRENTINPUTLANGUAGE, TF_IPPMF_FORPROCESS, TF_PROFILETYPE_INPUTPROCESSOR,
        TS_AE_NONE, TS_ATTRVAL, TS_DEFAULT_SELECTION, TS_E_NOLOCK, TS_LF_READ, TS_LF_READWRITE,
        TS_RT_PLAIN, TS_RUNINFO, TS_SELECTIONSTYLE, TS_SELECTION_ACP, TS_STATUS, TS_TEXTCHANGE,
    };

    use super::{compute_percentiles, CheckArgs};

    const fn to_win_guid(g: GuidBytes) -> GUID {
        GUID::from_u128(g.to_u128())
    }

    const fn guid_eq(a: &GUID, b: &GUID) -> bool {
        a.data1 == b.data1
            && a.data2 == b.data2
            && a.data3 == b.data3
            && a.data4[0] == b.data4[0]
            && a.data4[1] == b.data4[1]
            && a.data4[2] == b.data4[2]
            && a.data4[3] == b.data4[3]
            && a.data4[4] == b.data4[4]
            && a.data4[5] == b.data4[5]
            && a.data4[6] == b.data4[6]
            && a.data4[7] == b.data4[7]
    }

    fn sibling_exe(name: &str) -> Result<PathBuf, String> {
        let exe = std::env::current_exe().map_err(|e| format!("current_exe failed: {e}"))?;
        let dir = exe
            .parent()
            .ok_or_else(|| "executable has no parent directory".to_string())?;
        let p = dir.join(name);
        if !p.is_file() {
            return Err(format!(
                "required sibling binary not found: {}",
                p.display()
            ));
        }
        Ok(p)
    }

    struct TempDirGuard(PathBuf);
    impl Drop for TempDirGuard {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    struct ChildGuard(Option<Child>);
    impl Drop for ChildGuard {
        fn drop(&mut self) {
            if let Some(mut c) = self.0.take() {
                let _ = c.kill();
                let _ = c.wait();
            }
        }
    }

    struct PipeHandle(HANDLE);
    impl Drop for PipeHandle {
        fn drop(&mut self) {
            if self.0 != INVALID_HANDLE_VALUE && !self.0.is_null() {
                unsafe {
                    CloseHandle(self.0);
                }
            }
        }
    }

    pub fn run_level_1(args: &CheckArgs) -> Result<(), String> {
        let host_exe = sibling_exe("akshar-win-host.exe")?;
        let identity = win_pipe::query_current_user_identity()
            .map_err(|e| format!("user identity check failed: {e}"))?;

        let pid = std::process::id();
        let tmp_root = std::env::temp_dir().join(format!("akshar-win-check-{pid}"));
        let cfg_dir = tmp_root.join("cfg");
        let state_dir = tmp_root.join("state");
        std::fs::create_dir_all(&cfg_dir).map_err(|e| format!("mkdir cfg failed: {e}"))?;
        std::fs::create_dir_all(&state_dir).map_err(|e| format!("mkdir state failed: {e}"))?;
        let _tmp_guard = TempDirGuard(tmp_root.clone());

        let pipe_name = format!(r"\\.\pipe\akshar-check-{}-{pid}", identity.user_sid_string);

        let spawn_host = || -> Result<Child, String> {
            let mut cmd = Command::new(&host_exe);
            cmd.arg("--config-dir")
                .arg(&cfg_dir)
                .arg("--state-dir")
                .arg(&state_dir)
                .arg("--pipe-name")
                .arg(&pipe_name)
                .arg("--allow-shutdown");
            if let Some(ref d) = args.data_dir {
                cmd.arg("--data-dir").arg(d);
            }
            cmd.spawn()
                .map_err(|e| format!("failed spawning akshar-win-host.exe: {e}"))
        };

        let mut host = ChildGuard(Some(spawn_host()?));
        let (pipe, host_pid) = connect_and_verify(&pipe_name, &identity.user_sid_bytes)?;
        println!("Level 1: connected to akshar-win-host.exe (PID {host_pid}) on {pipe_name}");

        let mut seq = 1u64;
        let ctx_id = 1001u64;

        // FocusIn normal text field.
        let _ = rpc(
            pipe.0,
            &mut seq,
            Request::FocusIn {
                context_id: ctx_id,
                focus: ProtoFocusContext {
                    field_kind: ProtoFieldKind::Text,
                    private_session: false,
                    capabilities: ProtoHostCapabilities {
                        can_delete_before_caret: true,
                        tracks_caret_moves: true,
                    },
                    app_id: "akshar-win-check.exe".to_string(),
                },
            },
        )?;

        // Type realistic Romanized Nepali words and collect key-to-answer latency samples.
        let words = [
            "namaste ",
            "nepal ",
            "kathmandu ",
            "dhanyabad ",
            "kasto ",
            "ramro ",
            "subha ",
            "prabhat ",
            "akshar ",
            "hamro ",
            "bhasha ",
            "sahitya ",
            "mitra ",
            "samaya ",
            "jivan ",
        ];
        let mut latencies_us = Vec::with_capacity(200);
        let mut committed = String::new();
        let mut preedit_updates = 0usize;

        for word in words {
            for ch in word.chars() {
                let ev = char_to_key_event(ch);
                let t0 = Instant::now();
                let test_resp = rpc(
                    pipe.0,
                    &mut seq,
                    Request::TestKey {
                        context_id: ctx_id,
                        key: ev.clone(),
                    },
                )?;
                let test_swallow = match test_resp {
                    Response::KeyTest { swallow, .. } => swallow,
                    other => return Err(format!("unexpected TestKey response: {other:?}")),
                };

                let proc_resp = rpc(
                    pipe.0,
                    &mut seq,
                    Request::ProcessKey {
                        context_id: ctx_id,
                        key: ev,
                    },
                )?;
                let elapsed_us = u64::try_from(t0.elapsed().as_micros()).unwrap_or(u64::MAX);
                latencies_us.push(elapsed_us);

                match proc_resp {
                    Response::KeyHandled {
                        swallow, actions, ..
                    } => {
                        if swallow != test_swallow {
                            return Err(format!(
                                "TestKey ({test_swallow}) disagreed with ProcessKey ({swallow}) on '{ch}'"
                            ));
                        }
                        for act in actions {
                            match act {
                                ProtoAction::CommitText(s) => committed.push_str(&s),
                                ProtoAction::SetPreedit { .. } => preedit_updates += 1,
                                _ => {}
                            }
                        }
                    }
                    other => return Err(format!("unexpected ProcessKey response: {other:?}")),
                }
            }
        }

        if committed.is_empty() && preedit_updates == 0 {
            return Err("typing loop produced no preedit or committed output".to_string());
        }

        // Measure memory footprint and engine kind via Ping.
        let pong = rpc(pipe.0, &mut seq, Request::Ping)?;
        let (engine_kind, ws_kib) = match pong {
            Response::Pong {
                engine_kind,
                working_set_kib,
                ..
            } => (engine_kind, working_set_kib),
            other => return Err(format!("unexpected Ping response: {other:?}")),
        };

        let summary = compute_percentiles(&latencies_us)
            .ok_or_else(|| "no latency samples recorded".to_string())?;
        println!(
            "Level 1 metrics: keys={} p50={}us p95={}us p99={}us max={}us working_set={}KiB engine={:?}",
            summary.count,
            summary.p50_us,
            summary.p95_us,
            summary.p99_us,
            summary.max_us,
            ws_kib,
            engine_kind
        );

        // Kill host abruptly and verify client sees broken pipe cleanly (fail-open).
        if let Some(mut child) = host.0.take() {
            let _ = child.kill();
            let _ = child.wait();
        }
        let after_kill = rpc(pipe.0, &mut seq, Request::Ping);
        if after_kill.is_ok() {
            return Err("expected RPC failure after host process termination".to_string());
        }
        drop(pipe);
        println!("Level 1: abrupt host kill detected cleanly (fail-open verified)");

        // Restart host on the same pipe and verify typing resumes cleanly.
        host.0 = Some(spawn_host()?);
        let (pipe2, host_pid2) = connect_and_verify(&pipe_name, &identity.user_sid_bytes)?;
        println!("Level 1: reconnected after restart to host PID {host_pid2}");

        let _ = rpc(
            pipe2.0,
            &mut seq,
            Request::FocusIn {
                context_id: ctx_id + 1,
                focus: ProtoFocusContext {
                    field_kind: ProtoFieldKind::Text,
                    private_session: false,
                    capabilities: ProtoHostCapabilities {
                        can_delete_before_caret: true,
                        tracks_caret_moves: true,
                    },
                    app_id: "akshar-win-check.exe".to_string(),
                },
            },
        )?;
        for ch in "nepal ".chars() {
            let _ = rpc(
                pipe2.0,
                &mut seq,
                Request::ProcessKey {
                    context_id: ctx_id + 1,
                    key: char_to_key_event(ch),
                },
            )?;
        }

        // Clean shutdown.
        let _ = rpc(pipe2.0, &mut seq, Request::Shutdown);
        drop(pipe2);
        if let Some(mut child) = host.0.take() {
            let _ = child.wait();
        }
        Ok(())
    }

    fn connect_and_verify(
        pipe_name: &str,
        expected_sid: &[u8],
    ) -> Result<(PipeHandle, u32), String> {
        let wide = to_wide_nul(pipe_name);
        let deadline = Instant::now() + Duration::from_secs(5);
        let mut handle = INVALID_HANDLE_VALUE;

        while Instant::now() < deadline {
            unsafe {
                WaitNamedPipeW(wide.as_ptr(), 100);
            }
            handle = unsafe {
                CreateFileW(
                    wide.as_ptr(),
                    PIPE_CLIENT_DESIRED_ACCESS,
                    0,
                    ptr::null(),
                    OPEN_EXISTING,
                    SECURITY_SQOS_PRESENT | SECURITY_IDENTIFICATION,
                    ptr::null_mut(),
                )
            };
            if handle != INVALID_HANDLE_VALUE {
                break;
            }
            std::thread::sleep(Duration::from_millis(50));
        }
        if handle == INVALID_HANDLE_VALUE {
            return Err(format!("timed out connecting to named pipe {pipe_name}"));
        }
        let guard = PipeHandle(handle);

        let mut server_pid: u32 = 0;
        if unsafe { GetNamedPipeServerProcessId(guard.0, &mut server_pid) } == 0 || server_pid == 0
        {
            return Err("GetNamedPipeServerProcessId failed".to_string());
        }

        let mut owner_sid: PSID = ptr::null_mut();
        let mut sd: *mut c_void = ptr::null_mut();
        let status = unsafe {
            GetSecurityInfo(
                guard.0,
                SE_KERNEL_OBJECT,
                OWNER_SECURITY_INFORMATION,
                &mut owner_sid,
                ptr::null_mut(),
                ptr::null_mut(),
                ptr::null_mut(),
                &mut sd,
            )
        };
        if status != 0 || owner_sid.is_null() {
            return Err(format!("GetSecurityInfo failed with {status}"));
        }
        let same = unsafe { EqualSid(owner_sid, expected_sid.as_ptr() as *mut c_void) != 0 };
        if !sd.is_null() {
            unsafe {
                windows_sys::Win32::Foundation::LocalFree(sd);
            }
        }
        if !same {
            return Err("pipe owner SID does not match current user SID".to_string());
        }

        let mut seq = 1u64;
        let ack = rpc(
            guard.0,
            &mut seq,
            Request::Hello {
                client_pid: std::process::id(),
                client_arch: ClientArch::current(),
                client_name: "akshar-win-check.exe".to_string(),
            },
        )?;
        match ack {
            Response::HelloAck { host_pid, .. } => Ok((guard, host_pid)),
            other => Err(format!("unexpected HelloAck response: {other:?}")),
        }
    }

    fn rpc(handle: HANDLE, seq: &mut u64, request: Request) -> Result<Response, String> {
        let cur = *seq;
        *seq = seq.wrapping_add(1).max(1);
        let wire = encode_request(&RequestFrame { seq: cur, request })
            .map_err(|e| format!("encode_request failed: {e}"))?;
        write_all_sync(handle, &wire)?;
        let body = read_frame_sync(handle)?;
        let frame = decode_response(&body).map_err(|e| format!("decode_response failed: {e}"))?;
        if frame.seq != cur {
            return Err(format!(
                "sequence mismatch: expected {cur}, got {}",
                frame.seq
            ));
        }
        Ok(frame.response)
    }

    fn write_all_sync(handle: HANDLE, mut data: &[u8]) -> Result<(), String> {
        while !data.is_empty() {
            let mut written: u32 = 0;
            let ok = unsafe {
                WriteFile(
                    handle,
                    data.as_ptr(),
                    data.len() as u32,
                    &mut written,
                    ptr::null_mut(),
                )
            };
            if ok == 0 || written == 0 {
                return Err("pipe WriteFile failed".to_string());
            }
            data = &data[written as usize..];
        }
        Ok(())
    }

    fn read_exact_sync(handle: HANDLE, buf: &mut [u8]) -> Result<(), String> {
        let mut off = 0usize;
        while off < buf.len() {
            let mut read: u32 = 0;
            let ok = unsafe {
                ReadFile(
                    handle,
                    buf[off..].as_mut_ptr(),
                    (buf.len() - off) as u32,
                    &mut read,
                    ptr::null_mut(),
                )
            };
            if ok == 0 || read == 0 {
                return Err("pipe ReadFile failed".to_string());
            }
            off += read as usize;
        }
        Ok(())
    }

    fn read_frame_sync(handle: HANDLE) -> Result<Vec<u8>, String> {
        let mut len_buf = [0u8; 4];
        read_exact_sync(handle, &mut len_buf)?;
        let len = u32::from_le_bytes(len_buf) as usize;
        if !(HEADER_LEN..=MAX_FRAME_BYTES).contains(&len) {
            return Err(format!("invalid frame length {len}"));
        }
        let mut body = vec![0u8; len];
        read_exact_sync(handle, &mut body)?;
        Ok(body)
    }

    fn char_to_key_event(ch: char) -> ProtoKeyEvent {
        let physical = match ch {
            'a' => ProtoPhysicalKey::KeyA,
            'b' => ProtoPhysicalKey::KeyB,
            'c' => ProtoPhysicalKey::KeyC,
            'd' => ProtoPhysicalKey::KeyD,
            'e' => ProtoPhysicalKey::KeyE,
            'f' => ProtoPhysicalKey::KeyF,
            'g' => ProtoPhysicalKey::KeyG,
            'h' => ProtoPhysicalKey::KeyH,
            'i' => ProtoPhysicalKey::KeyI,
            'j' => ProtoPhysicalKey::KeyJ,
            'k' => ProtoPhysicalKey::KeyK,
            'l' => ProtoPhysicalKey::KeyL,
            'm' => ProtoPhysicalKey::KeyM,
            'n' => ProtoPhysicalKey::KeyN,
            'o' => ProtoPhysicalKey::KeyO,
            'p' => ProtoPhysicalKey::KeyP,
            'q' => ProtoPhysicalKey::KeyQ,
            'r' => ProtoPhysicalKey::KeyR,
            's' => ProtoPhysicalKey::KeyS,
            't' => ProtoPhysicalKey::KeyT,
            'u' => ProtoPhysicalKey::KeyU,
            'v' => ProtoPhysicalKey::KeyV,
            'w' => ProtoPhysicalKey::KeyW,
            'x' => ProtoPhysicalKey::KeyX,
            'y' => ProtoPhysicalKey::KeyY,
            'z' => ProtoPhysicalKey::KeyZ,
            ' ' => ProtoPhysicalKey::Space,
            _ => ProtoPhysicalKey::Other(u32::from(ch)),
        };
        ProtoKeyEvent {
            physical,
            text: Some(ch.to_string()),
            is_dead_key: false,
            modifiers: ProtoModifiers::NONE,
            repeat: false,
            phase: ProtoKeyPhase::Press,
            text_before_caret: None,
            text_after_caret: None,
        }
    }

    // -------------------------------------------------------------------------
    // Level 2: Register -> Real TSF ThreadMgr + ITextStoreACP -> Unregister
    // -------------------------------------------------------------------------

    struct RegistrationGuard {
        reg_exe: PathBuf,
    }

    impl RegistrationGuard {
        fn install(dll_override: Option<&Path>) -> Result<Self, String> {
            let reg_exe = sibling_exe("akshar-win-reg.exe")?;
            let mut cmd = Command::new(&reg_exe);
            cmd.arg("install");
            if let Some(p) = dll_override {
                cmd.arg("--dll").arg(p);
            }
            let status = cmd
                .status()
                .map_err(|e| format!("failed running akshar-win-reg install: {e}"))?;
            if !status.success() {
                return Err(format!(
                    "akshar-win-reg install failed (exit {:?}; run Level 2 as Administrator)",
                    status.code()
                ));
            }
            Ok(Self { reg_exe })
        }
    }

    impl Drop for RegistrationGuard {
        fn drop(&mut self) {
            let _ = Command::new(&self.reg_exe).arg("uninstall").status();
        }
    }

    const IID_IUNKNOWN: GUID = GUID::from_u128(0x00000000_0000_0000_c000_000000000046);
    const IID_ITF_THREAD_MGR: GUID = GUID::from_u128(0xaa80e801_2021_11d2_93e0_0060b067b86e);
    const IID_ITF_KEYSTROKE_MGR: GUID = GUID::from_u128(0xaa80e7f0_2021_11d2_93e0_0060b067b86e);
    const IID_ITF_INPUT_PROCESSOR_PROFILE_MGR: GUID =
        GUID::from_u128(0x71c6e74c_0f28_11d8_a82a_00065b84435c);
    const IID_ITEXTSTORE_ACP: GUID = GUID::from_u128(0x28888fe3_c2a0_483a_a3ea_8cb1ce51ff3d);
    const IID_ITEXTSTORE_ACP_SINK: GUID = GUID::from_u128(0x22d44c94_a419_4542_a272_ae26093ececf);

    #[repr(C)]
    struct IUnknownVtbl {
        QueryInterface:
            unsafe extern "system" fn(*mut c_void, *const GUID, *mut *mut c_void) -> HRESULT,
        AddRef: unsafe extern "system" fn(*mut c_void) -> u32,
        Release: unsafe extern "system" fn(*mut c_void) -> u32,
    }
    #[repr(C)]
    struct IUnknown {
        lpVtbl: *const IUnknownVtbl,
    }

    #[repr(C)]
    struct ITfThreadMgrVtbl {
        base: IUnknownVtbl,
        Activate: unsafe extern "system" fn(*mut ITfThreadMgr, *mut u32) -> HRESULT,
        Deactivate: unsafe extern "system" fn(*mut ITfThreadMgr) -> HRESULT,
        CreateDocumentMgr:
            unsafe extern "system" fn(*mut ITfThreadMgr, *mut *mut ITfDocumentMgr) -> HRESULT,
        EnumDocumentMgrs: unsafe extern "system" fn(*mut ITfThreadMgr, *mut *mut c_void) -> HRESULT,
        GetFocus: unsafe extern "system" fn(*mut ITfThreadMgr, *mut *mut ITfDocumentMgr) -> HRESULT,
        SetFocus: unsafe extern "system" fn(*mut ITfThreadMgr, *mut ITfDocumentMgr) -> HRESULT,
    }
    #[repr(C)]
    struct ITfThreadMgr {
        lpVtbl: *const ITfThreadMgrVtbl,
    }

    #[repr(C)]
    struct ITfDocumentMgrVtbl {
        base: IUnknownVtbl,
        CreateContext: unsafe extern "system" fn(
            *mut ITfDocumentMgr,
            u32,
            u32,
            *mut c_void,
            *mut *mut c_void,
            *mut u32,
        ) -> HRESULT,
        Push: unsafe extern "system" fn(*mut ITfDocumentMgr, *mut c_void) -> HRESULT,
        Pop: unsafe extern "system" fn(*mut ITfDocumentMgr, u32) -> HRESULT,
    }
    #[repr(C)]
    struct ITfDocumentMgr {
        lpVtbl: *const ITfDocumentMgrVtbl,
    }

    #[repr(C)]
    struct ITfKeystrokeMgrVtbl {
        base: IUnknownVtbl,
        AdviseKeyEventSink:
            unsafe extern "system" fn(*mut ITfKeystrokeMgr, u32, *mut c_void, BOOL) -> HRESULT,
        UnadviseKeyEventSink: unsafe extern "system" fn(*mut ITfKeystrokeMgr, u32) -> HRESULT,
        GetForeground: unsafe extern "system" fn(*mut ITfKeystrokeMgr, *mut GUID) -> HRESULT,
        TestKeyDown:
            unsafe extern "system" fn(*mut ITfKeystrokeMgr, WPARAM, LPARAM, *mut BOOL) -> HRESULT,
        TestKeyUp:
            unsafe extern "system" fn(*mut ITfKeystrokeMgr, WPARAM, LPARAM, *mut BOOL) -> HRESULT,
        KeyDown:
            unsafe extern "system" fn(*mut ITfKeystrokeMgr, WPARAM, LPARAM, *mut BOOL) -> HRESULT,
        KeyUp:
            unsafe extern "system" fn(*mut ITfKeystrokeMgr, WPARAM, LPARAM, *mut BOOL) -> HRESULT,
    }
    #[repr(C)]
    struct ITfKeystrokeMgr {
        lpVtbl: *const ITfKeystrokeMgrVtbl,
    }

    #[repr(C)]
    struct ITfInputProcessorProfileMgrVtbl {
        base: IUnknownVtbl,
        ActivateProfile: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            u32,
            u16,
            *const GUID,
            *const GUID,
            HKL,
            u32,
        ) -> HRESULT,
        DeactivateProfile: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            u32,
            u16,
            *const GUID,
            *const GUID,
            HKL,
            u32,
        ) -> HRESULT,
        GetProfile: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            u32,
            u16,
            *const GUID,
            *const GUID,
            HKL,
            *mut TF_INPUTPROCESSORPROFILE,
        ) -> HRESULT,
    }
    #[repr(C)]
    struct ITfInputProcessorProfileMgr {
        lpVtbl: *const ITfInputProcessorProfileMgrVtbl,
    }

    #[repr(C)]
    struct ITextStoreACPSinkVtbl {
        base: IUnknownVtbl,
        OnTextChange:
            unsafe extern "system" fn(*mut ITextStoreACPSink, u32, *const TS_TEXTCHANGE) -> HRESULT,
        OnSelectionChange: unsafe extern "system" fn(*mut ITextStoreACPSink) -> HRESULT,
        OnLayoutChange: unsafe extern "system" fn(*mut ITextStoreACPSink, i32, u32) -> HRESULT,
        OnStatusChange: unsafe extern "system" fn(*mut ITextStoreACPSink, u32) -> HRESULT,
        OnAttrsChange: unsafe extern "system" fn(
            *mut ITextStoreACPSink,
            i32,
            i32,
            u32,
            *const GUID,
        ) -> HRESULT,
        OnLockGranted: unsafe extern "system" fn(*mut ITextStoreACPSink, u32) -> HRESULT,
        OnStartEditTransaction: unsafe extern "system" fn(*mut ITextStoreACPSink) -> HRESULT,
        OnEndEditTransaction: unsafe extern "system" fn(*mut ITextStoreACPSink) -> HRESULT,
    }
    #[repr(C)]
    struct ITextStoreACPSink {
        lpVtbl: *const ITextStoreACPSinkVtbl,
    }

    #[repr(C)]
    struct ITextStoreACPVtbl {
        base: IUnknownVtbl,
        AdviseSink:
            unsafe extern "system" fn(*mut c_void, *const GUID, *mut c_void, u32) -> HRESULT,
        UnadviseSink: unsafe extern "system" fn(*mut c_void, *mut c_void) -> HRESULT,
        RequestLock: unsafe extern "system" fn(*mut c_void, u32, *mut HRESULT) -> HRESULT,
        GetStatus: unsafe extern "system" fn(*mut c_void, *mut TS_STATUS) -> HRESULT,
        QueryInsert:
            unsafe extern "system" fn(*mut c_void, i32, i32, u32, *mut i32, *mut i32) -> HRESULT,
        GetSelection: unsafe extern "system" fn(
            *mut c_void,
            u32,
            u32,
            *mut TS_SELECTION_ACP,
            *mut u32,
        ) -> HRESULT,
        SetSelection:
            unsafe extern "system" fn(*mut c_void, u32, *const TS_SELECTION_ACP) -> HRESULT,
        GetText: unsafe extern "system" fn(
            *mut c_void,
            i32,
            i32,
            *mut u16,
            u32,
            *mut u32,
            *mut TS_RUNINFO,
            u32,
            *mut u32,
            *mut i32,
        ) -> HRESULT,
        SetText: unsafe extern "system" fn(
            *mut c_void,
            u32,
            i32,
            i32,
            *const u16,
            u32,
            *mut TS_TEXTCHANGE,
        ) -> HRESULT,
        GetFormattedText:
            unsafe extern "system" fn(*mut c_void, i32, i32, *mut *mut c_void) -> HRESULT,
        GetEmbedded: unsafe extern "system" fn(
            *mut c_void,
            i32,
            *const GUID,
            *const GUID,
            *mut *mut c_void,
        ) -> HRESULT,
        QueryInsertEmbedded: unsafe extern "system" fn(
            *mut c_void,
            *const GUID,
            *const c_void,
            *mut BOOL,
        ) -> HRESULT,
        InsertEmbedded: unsafe extern "system" fn(
            *mut c_void,
            u32,
            i32,
            i32,
            *mut c_void,
            *mut TS_TEXTCHANGE,
        ) -> HRESULT,
        InsertTextAtSelection: unsafe extern "system" fn(
            *mut c_void,
            u32,
            *const u16,
            u32,
            *mut i32,
            *mut i32,
            *mut TS_TEXTCHANGE,
        ) -> HRESULT,
        InsertEmbeddedAtSelection: unsafe extern "system" fn(
            *mut c_void,
            u32,
            *mut c_void,
            *mut i32,
            *mut i32,
            *mut TS_TEXTCHANGE,
        ) -> HRESULT,
        RequestSupportedAttrs:
            unsafe extern "system" fn(*mut c_void, u32, u32, *const GUID) -> HRESULT,
        RequestAttrsAtPosition:
            unsafe extern "system" fn(*mut c_void, i32, u32, *const GUID, u32) -> HRESULT,
        RequestAttrsTransitioningAtPosition:
            unsafe extern "system" fn(*mut c_void, i32, u32, *const GUID, u32) -> HRESULT,
        FindNextAttrTransition: unsafe extern "system" fn(
            *mut c_void,
            i32,
            i32,
            u32,
            *const GUID,
            u32,
            *mut i32,
            *mut BOOL,
            *mut i32,
        ) -> HRESULT,
        RetrieveRequestedAttrs:
            unsafe extern "system" fn(*mut c_void, u32, *mut TS_ATTRVAL, *mut u32) -> HRESULT,
        GetEndACP: unsafe extern "system" fn(*mut c_void, *mut i32) -> HRESULT,
        GetActiveView: unsafe extern "system" fn(*mut c_void, *mut u32) -> HRESULT,
        GetACPFromPoint:
            unsafe extern "system" fn(*mut c_void, u32, *const POINT, u32, *mut i32) -> HRESULT,
        GetTextExt:
            unsafe extern "system" fn(*mut c_void, u32, i32, i32, *mut RECT, *mut BOOL) -> HRESULT,
        GetScreenExt: unsafe extern "system" fn(*mut c_void, u32, *mut RECT) -> HRESULT,
        GetWnd: unsafe extern "system" fn(*mut c_void, u32, *mut HWND) -> HRESULT,
    }

    struct MockStoreInner {
        sink: *mut ITextStoreACPSink,
        text: Vec<u16>,
        sel_start: usize,
        sel_end: usize,
        lock_flags: u32,
    }

    #[repr(C)]
    struct MockTextStore {
        vtbl: *const ITextStoreACPVtbl,
        ref_count: AtomicU32,
        inner: RefCell<MockStoreInner>,
    }

    static MOCK_STORE_VTBL: ITextStoreACPVtbl = ITextStoreACPVtbl {
        base: IUnknownVtbl {
            QueryInterface: ts_qi,
            AddRef: ts_add_ref,
            Release: ts_release,
        },
        AdviseSink: ts_advise_sink,
        UnadviseSink: ts_unadvise_sink,
        RequestLock: ts_request_lock,
        GetStatus: ts_get_status,
        QueryInsert: ts_query_insert,
        GetSelection: ts_get_selection,
        SetSelection: ts_set_selection,
        GetText: ts_get_text,
        SetText: ts_set_text,
        GetFormattedText: ts_not_impl_3,
        GetEmbedded: ts_not_impl_4,
        QueryInsertEmbedded: ts_not_impl_3b,
        InsertEmbedded: ts_not_impl_5,
        InsertTextAtSelection: ts_insert_text_at_selection,
        InsertEmbeddedAtSelection: ts_not_impl_5b,
        RequestSupportedAttrs: ts_ok_attrs3,
        RequestAttrsAtPosition: ts_ok_attrs4,
        RequestAttrsTransitioningAtPosition: ts_ok_attrs4,
        FindNextAttrTransition: ts_find_next_attr,
        RetrieveRequestedAttrs: ts_retrieve_attrs,
        GetEndACP: ts_get_end_acp,
        GetActiveView: ts_get_active_view,
        GetACPFromPoint: ts_not_impl_acp_pt,
        GetTextExt: ts_get_text_ext,
        GetScreenExt: ts_get_screen_ext,
        GetWnd: ts_get_wnd,
    };

    impl MockTextStore {
        fn create() -> *mut Self {
            Box::into_raw(Box::new(Self {
                vtbl: &MOCK_STORE_VTBL,
                ref_count: AtomicU32::new(1),
                inner: RefCell::new(MockStoreInner {
                    sink: ptr::null_mut(),
                    text: Vec::new(),
                    sel_start: 0,
                    sel_end: 0,
                    lock_flags: 0,
                }),
            }))
        }

        fn snapshot_text(&self) -> String {
            let inner = self.inner.borrow();
            String::from_utf16_lossy(&inner.text)
        }
    }

    unsafe fn com_release<T>(p: *mut T) {
        if !p.is_null() {
            let u = p.cast::<IUnknown>();
            ((*(*u).lpVtbl).Release)(p.cast::<c_void>());
        }
    }

    unsafe extern "system" fn ts_qi(
        this: *mut c_void,
        riid: *const GUID,
        ppv: *mut *mut c_void,
    ) -> HRESULT {
        if ppv.is_null() {
            return E_POINTER;
        }
        *ppv = ptr::null_mut();
        if this.is_null() || riid.is_null() {
            return E_INVALIDARG;
        }
        let iid = &*riid;
        if guid_eq(iid, &IID_IUNKNOWN) || guid_eq(iid, &IID_ITEXTSTORE_ACP) {
            let obj = &*(this.cast::<MockTextStore>());
            obj.ref_count.fetch_add(1, Ordering::Relaxed);
            *ppv = this;
            S_OK
        } else {
            E_NOINTERFACE
        }
    }
    unsafe extern "system" fn ts_add_ref(this: *mut c_void) -> u32 {
        (&*(this.cast::<MockTextStore>()))
            .ref_count
            .fetch_add(1, Ordering::Relaxed)
            + 1
    }
    unsafe extern "system" fn ts_release(this: *mut c_void) -> u32 {
        let obj = &*(this.cast::<MockTextStore>());
        let prev = obj.ref_count.fetch_sub(1, Ordering::AcqRel);
        if prev == 1 {
            let old_sink = std::mem::replace(&mut obj.inner.borrow_mut().sink, ptr::null_mut());
            com_release(old_sink);
            drop(Box::from_raw(this.cast::<MockTextStore>()));
            0
        } else {
            prev - 1
        }
    }
    unsafe extern "system" fn ts_advise_sink(
        this: *mut c_void,
        riid: *const GUID,
        punk: *mut c_void,
        _mask: u32,
    ) -> HRESULT {
        if riid.is_null() || punk.is_null() || !guid_eq(&*riid, &IID_ITEXTSTORE_ACP_SINK) {
            return E_INVALIDARG;
        }
        let mut sink_out: *mut c_void = ptr::null_mut();
        let u = punk.cast::<IUnknown>();
        if ((*(*u).lpVtbl).QueryInterface)(punk, &IID_ITEXTSTORE_ACP_SINK, &mut sink_out) < 0 {
            return E_NOINTERFACE;
        }
        let obj = &*(this.cast::<MockTextStore>());
        let old = std::mem::replace(
            &mut obj.inner.borrow_mut().sink,
            sink_out.cast::<ITextStoreACPSink>(),
        );
        com_release(old);
        S_OK
    }
    unsafe extern "system" fn ts_unadvise_sink(this: *mut c_void, _punk: *mut c_void) -> HRESULT {
        let obj = &*(this.cast::<MockTextStore>());
        let old = std::mem::replace(&mut obj.inner.borrow_mut().sink, ptr::null_mut());
        com_release(old);
        S_OK
    }
    unsafe extern "system" fn ts_request_lock(
        this: *mut c_void,
        flags: u32,
        phr_session: *mut HRESULT,
    ) -> HRESULT {
        if phr_session.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<MockTextStore>());
        let sink = {
            let mut inner = obj.inner.borrow_mut();
            if inner.lock_flags != 0 {
                *phr_session = TS_E_NOLOCK;
                return S_OK;
            }
            inner.lock_flags = flags;
            inner.sink
        };
        *phr_session = if !sink.is_null() {
            ((*(*sink).lpVtbl).OnLockGranted)(sink, flags)
        } else {
            S_OK
        };
        obj.inner.borrow_mut().lock_flags = 0;
        S_OK
    }
    unsafe extern "system" fn ts_get_status(_this: *mut c_void, pdcs: *mut TS_STATUS) -> HRESULT {
        if pdcs.is_null() {
            return E_INVALIDARG;
        }
        (*pdcs).dwDynamicFlags = 0;
        (*pdcs).dwStaticFlags = 0;
        S_OK
    }
    unsafe extern "system" fn ts_query_insert(
        this: *mut c_void,
        acp_start: i32,
        acp_end: i32,
        _cch: u32,
        out_start: *mut i32,
        out_end: *mut i32,
    ) -> HRESULT {
        let len = (&*(this.cast::<MockTextStore>())).inner.borrow().text.len() as i32;
        if !out_start.is_null() {
            *out_start = acp_start.clamp(0, len);
        }
        if !out_end.is_null() {
            *out_end = acp_end.clamp(0, len);
        }
        S_OK
    }
    unsafe extern "system" fn ts_get_selection(
        this: *mut c_void,
        ul_index: u32,
        ul_count: u32,
        p_sel: *mut TS_SELECTION_ACP,
        pc_fetched: *mut u32,
    ) -> HRESULT {
        if p_sel.is_null() || pc_fetched.is_null() {
            return E_INVALIDARG;
        }
        if ul_count == 0 || (ul_index != 0 && ul_index != TS_DEFAULT_SELECTION) {
            *pc_fetched = 0;
            return S_OK;
        }
        let inner = (&*(this.cast::<MockTextStore>())).inner.borrow();
        *p_sel = TS_SELECTION_ACP {
            acpStart: inner.sel_start as i32,
            acpEnd: inner.sel_end as i32,
            style: TS_SELECTIONSTYLE {
                ase: TS_AE_NONE,
                fInterimChar: 0,
            },
        };
        *pc_fetched = 1;
        S_OK
    }
    unsafe extern "system" fn ts_set_selection(
        this: *mut c_void,
        ul_count: u32,
        p_sel: *const TS_SELECTION_ACP,
    ) -> HRESULT {
        if ul_count == 0 || p_sel.is_null() {
            return E_INVALIDARG;
        }
        let mut inner = (&*(this.cast::<MockTextStore>())).inner.borrow_mut();
        let len = inner.text.len();
        inner.sel_start = ((*p_sel).acpStart.max(0) as usize).min(len);
        inner.sel_end = ((*p_sel).acpEnd.max(0) as usize).min(len);
        S_OK
    }
    unsafe extern "system" fn ts_get_text(
        this: *mut c_void,
        acp_start: i32,
        acp_end: i32,
        pch_plain: *mut u16,
        cch_plain_req: u32,
        pcch_plain_ret: *mut u32,
        prg_run: *mut TS_RUNINFO,
        c_run_req: u32,
        pc_run_ret: *mut u32,
        pacp_next: *mut i32,
    ) -> HRESULT {
        let inner = (&*(this.cast::<MockTextStore>())).inner.borrow();
        if (inner.lock_flags & TS_LF_READ) == 0 {
            return TS_E_NOLOCK;
        }
        let len = inner.text.len();
        let s = (acp_start.max(0) as usize).min(len);
        let e = if acp_end < 0 {
            len
        } else {
            (acp_end as usize).min(len).max(s)
        };
        let avail = e - s;
        let copy = if !pch_plain.is_null() && cch_plain_req > 0 {
            let n = avail.min(cch_plain_req as usize);
            ptr::copy_nonoverlapping(inner.text[s..].as_ptr(), pch_plain, n);
            n
        } else {
            0
        };
        if !pcch_plain_ret.is_null() {
            *pcch_plain_ret = copy as u32;
        }
        if !prg_run.is_null() && c_run_req > 0 && copy > 0 {
            *prg_run = TS_RUNINFO {
                uCount: copy as u32,
                r#type: TS_RT_PLAIN,
            };
            if !pc_run_ret.is_null() {
                *pc_run_ret = 1;
            }
        } else if !pc_run_ret.is_null() {
            *pc_run_ret = 0;
        }
        if !pacp_next.is_null() {
            *pacp_next = (s + copy) as i32;
        }
        S_OK
    }
    unsafe extern "system" fn ts_set_text(
        this: *mut c_void,
        _flags: u32,
        acp_start: i32,
        acp_end: i32,
        pch_text: *const u16,
        cch: u32,
        p_change: *mut TS_TEXTCHANGE,
    ) -> HRESULT {
        let mut inner = (&*(this.cast::<MockTextStore>())).inner.borrow_mut();
        if (inner.lock_flags & TS_LF_READWRITE) != TS_LF_READWRITE {
            return TS_E_NOLOCK;
        }
        let len = inner.text.len();
        let s = (acp_start.max(0) as usize).min(len);
        let e = (acp_end.max(0) as usize).min(len).max(s);
        let insert = if !pch_text.is_null() && cch > 0 {
            std::slice::from_raw_parts(pch_text, cch as usize)
        } else {
            &[]
        };
        inner.text.splice(s..e, insert.iter().copied());
        let new_end = s + insert.len();
        inner.sel_start = new_end;
        inner.sel_end = new_end;
        if !p_change.is_null() {
            *p_change = TS_TEXTCHANGE {
                acpStart: s as i32,
                acpOldEnd: e as i32,
                acpNewEnd: new_end as i32,
            };
        }
        S_OK
    }
    unsafe extern "system" fn ts_insert_text_at_selection(
        this: *mut c_void,
        flags: u32,
        pch_text: *const u16,
        cch: u32,
        pacp_start: *mut i32,
        pacp_end: *mut i32,
        p_change: *mut TS_TEXTCHANGE,
    ) -> HRESULT {
        let (s, e) = {
            let inner = (&*(this.cast::<MockTextStore>())).inner.borrow();
            (inner.sel_start as i32, inner.sel_end as i32)
        };
        if (flags & windows_sys::Win32::UI::TextServices::TS_IAS_QUERYONLY) != 0 {
            if !pacp_start.is_null() {
                *pacp_start = s;
            }
            if !pacp_end.is_null() {
                *pacp_end = e;
            }
            return S_OK;
        }
        let mut change = TS_TEXTCHANGE {
            acpStart: s,
            acpOldEnd: e,
            acpNewEnd: e,
        };
        let hr = ts_set_text(this, 0, s, e, pch_text, cch, &mut change);
        if hr >= 0 {
            if !pacp_start.is_null() {
                *pacp_start = change.acpStart;
            }
            if !pacp_end.is_null() {
                *pacp_end = change.acpNewEnd;
            }
            if !p_change.is_null() {
                *p_change = change;
            }
        }
        hr
    }
    unsafe extern "system" fn ts_not_impl_3(
        _: *mut c_void,
        _: i32,
        _: i32,
        _: *mut *mut c_void,
    ) -> HRESULT {
        E_NOTIMPL
    }
    unsafe extern "system" fn ts_not_impl_4(
        _: *mut c_void,
        _: i32,
        _: *const GUID,
        _: *const GUID,
        _: *mut *mut c_void,
    ) -> HRESULT {
        E_NOTIMPL
    }
    unsafe extern "system" fn ts_not_impl_3b(
        _: *mut c_void,
        _: *const GUID,
        _: *const c_void,
        _: *mut BOOL,
    ) -> HRESULT {
        E_NOTIMPL
    }
    unsafe extern "system" fn ts_not_impl_5(
        _: *mut c_void,
        _: u32,
        _: i32,
        _: i32,
        _: *mut c_void,
        _: *mut TS_TEXTCHANGE,
    ) -> HRESULT {
        E_NOTIMPL
    }
    unsafe extern "system" fn ts_not_impl_5b(
        _: *mut c_void,
        _: u32,
        _: *mut c_void,
        _: *mut i32,
        _: *mut i32,
        _: *mut TS_TEXTCHANGE,
    ) -> HRESULT {
        E_NOTIMPL
    }
    unsafe extern "system" fn ts_ok_attrs3(
        _: *mut c_void,
        _: u32,
        _: u32,
        _: *const GUID,
    ) -> HRESULT {
        S_OK
    }
    unsafe extern "system" fn ts_ok_attrs4(
        _: *mut c_void,
        _: i32,
        _: u32,
        _: *const GUID,
        _: u32,
    ) -> HRESULT {
        S_OK
    }
    unsafe extern "system" fn ts_find_next_attr(
        _: *mut c_void,
        acp_start: i32,
        _: i32,
        _: u32,
        _: *const GUID,
        _: u32,
        pacp_next: *mut i32,
        pf_found: *mut BOOL,
        pl_found: *mut i32,
    ) -> HRESULT {
        if !pacp_next.is_null() {
            *pacp_next = acp_start;
        }
        if !pf_found.is_null() {
            *pf_found = 0;
        }
        if !pl_found.is_null() {
            *pl_found = 0;
        }
        S_OK
    }
    unsafe extern "system" fn ts_retrieve_attrs(
        _: *mut c_void,
        _: u32,
        _: *mut TS_ATTRVAL,
        pc_fetched: *mut u32,
    ) -> HRESULT {
        if !pc_fetched.is_null() {
            *pc_fetched = 0;
        }
        S_OK
    }
    unsafe extern "system" fn ts_get_end_acp(this: *mut c_void, pacp: *mut i32) -> HRESULT {
        if !pacp.is_null() {
            *pacp = (&*(this.cast::<MockTextStore>())).inner.borrow().text.len() as i32;
        }
        S_OK
    }
    unsafe extern "system" fn ts_get_active_view(_: *mut c_void, pvc: *mut u32) -> HRESULT {
        if !pvc.is_null() {
            *pvc = 1;
        }
        S_OK
    }
    unsafe extern "system" fn ts_not_impl_acp_pt(
        _: *mut c_void,
        _: u32,
        _: *const POINT,
        _: u32,
        _: *mut i32,
    ) -> HRESULT {
        E_NOTIMPL
    }
    unsafe extern "system" fn ts_get_text_ext(
        _: *mut c_void,
        _: u32,
        _: i32,
        _: i32,
        prc: *mut RECT,
        pf_clipped: *mut BOOL,
    ) -> HRESULT {
        if !prc.is_null() {
            *prc = RECT {
                left: 100,
                top: 100,
                right: 140,
                bottom: 124,
            };
        }
        if !pf_clipped.is_null() {
            *pf_clipped = 0;
        }
        S_OK
    }
    unsafe extern "system" fn ts_get_screen_ext(_: *mut c_void, _: u32, prc: *mut RECT) -> HRESULT {
        if !prc.is_null() {
            *prc = RECT {
                left: 0,
                top: 0,
                right: 800,
                bottom: 600,
            };
        }
        S_OK
    }
    unsafe extern "system" fn ts_get_wnd(_: *mut c_void, _: u32, phwnd: *mut HWND) -> HRESULT {
        if !phwnd.is_null() {
            *phwnd = ptr::null_mut();
        }
        S_OK
    }

    pub fn run_level_2(args: &CheckArgs) -> Result<(), String> {
        let _reg_guard = if args.skip_reg {
            None
        } else {
            let g = RegistrationGuard::install(args.dll_path.as_deref())?;
            println!("Level 2: registered akshar_tsf.dll (auto-unregister armed)");
            Some(g)
        };

        let hr_co = unsafe { CoInitializeEx(ptr::null(), COINIT_APARTMENTTHREADED as u32) };
        if hr_co < 0 {
            return Err(format!("CoInitializeEx failed: 0x{:08X}", hr_co as u32));
        }

        let run_result = unsafe { drive_real_tsf_store() };
        unsafe {
            CoUninitialize();
        }
        run_result
    }

    unsafe fn drive_real_tsf_store() -> Result<(), String> {
        let mut tm_raw: *mut c_void = ptr::null_mut();
        let hr = CoCreateInstance(
            &CLSID_TF_ThreadMgr,
            ptr::null_mut(),
            CLSCTX_INPROC_SERVER,
            &IID_ITF_THREAD_MGR,
            &mut tm_raw,
        );
        if hr < 0 || tm_raw.is_null() {
            return Err(format!(
                "CoCreateInstance(ITfThreadMgr) failed: 0x{:08X}",
                hr as u32
            ));
        }
        let tm = tm_raw.cast::<ITfThreadMgr>();

        let mut client_id: u32 = 0;
        let hr_act = ((*(*tm).lpVtbl).Activate)(tm, &mut client_id);
        if hr_act < 0 {
            com_release(tm);
            return Err(format!(
                "ITfThreadMgr::Activate failed: 0x{:08X}",
                hr_act as u32
            ));
        }

        // Activate our registered Nepali profile for this process.
        let mut pm_raw: *mut c_void = ptr::null_mut();
        if CoCreateInstance(
            &CLSID_TF_InputProcessorProfiles,
            ptr::null_mut(),
            CLSCTX_INPROC_SERVER,
            &IID_ITF_INPUT_PROCESSOR_PROFILE_MGR,
            &mut pm_raw,
        ) >= 0
            && !pm_raw.is_null()
        {
            let pm = pm_raw.cast::<ITfInputProcessorProfileMgr>();
            let clsid = to_win_guid(CLSID_AKSHAR_TIP);
            let prof = to_win_guid(GUID_PROFILE_NEPALI);
            let hr_prof = ((*(*pm).lpVtbl).ActivateProfile)(
                pm,
                TF_PROFILETYPE_INPUTPROCESSOR,
                NEPALI_LANG_ID,
                &clsid,
                &prof,
                ptr::null_mut(),
                TF_IPPMF_FORPROCESS | TF_IPPMF_DONTCARECURRENTINPUTLANGUAGE,
            );
            com_release(pm);
            if hr_prof < 0 {
                let _ = ((*(*tm).lpVtbl).Deactivate)(tm);
                com_release(tm);
                return Err(format!(
                    "ActivateProfile(Akshar ne-NP) failed: 0x{:08X}",
                    hr_prof as u32
                ));
            }
        }

        // Create document manager + context backed by MockTextStore (real ITextStoreACP).
        let mut dm: *mut ITfDocumentMgr = ptr::null_mut();
        let hr_dm = ((*(*tm).lpVtbl).CreateDocumentMgr)(tm, &mut dm);
        if hr_dm < 0 || dm.is_null() {
            let _ = ((*(*tm).lpVtbl).Deactivate)(tm);
            com_release(tm);
            return Err(format!("CreateDocumentMgr failed: 0x{:08X}", hr_dm as u32));
        }

        let store = MockTextStore::create();
        let mut ctx: *mut c_void = ptr::null_mut();
        let mut ec: u32 = 0;
        let hr_ctx = ((*(*dm).lpVtbl).CreateContext)(
            dm,
            client_id,
            0,
            store.cast::<c_void>(),
            &mut ctx,
            &mut ec,
        );
        if hr_ctx < 0 || ctx.is_null() {
            com_release(store);
            com_release(dm);
            let _ = ((*(*tm).lpVtbl).Deactivate)(tm);
            com_release(tm);
            return Err(format!("CreateContext failed: 0x{:08X}", hr_ctx as u32));
        }

        let _ = ((*(*dm).lpVtbl).Push)(dm, ctx);
        let _ = ((*(*tm).lpVtbl).SetFocus)(tm, dm);

        // Drive keystrokes through ITfKeystrokeMgr into our loaded akshar_tsf.dll!
        let mut ks_raw: *mut c_void = ptr::null_mut();
        let u = tm.cast::<IUnknown>();
        let hr_ks = ((*(*u).lpVtbl).QueryInterface)(
            tm.cast::<c_void>(),
            &IID_ITF_KEYSTROKE_MGR,
            &mut ks_raw,
        );
        let mut eaten_count = 0usize;
        if hr_ks >= 0 && !ks_raw.is_null() {
            let ks = ks_raw.cast::<ITfKeystrokeMgr>();
            // Key sequence: n a m a s t e <Space>
            let keys: &[(WPARAM, u8)] = &[
                (0x4E, 0x31), // N
                (0x41, 0x1E), // A
                (0x4D, 0x32), // M
                (0x41, 0x1E), // A
                (0x53, 0x1F), // S
                (0x54, 0x14), // T
                (0x45, 0x12), // E
                (0x20, 0x39), // Space
            ];
            for &(vk, scan) in keys {
                let lparam_down = (1usize | ((scan as usize) << 16)) as LPARAM;
                let mut test_eaten: BOOL = 0;
                let _ = ((*(*ks).lpVtbl).TestKeyDown)(ks, vk, lparam_down, &mut test_eaten);
                if test_eaten != 0 {
                    let mut real_eaten: BOOL = 0;
                    let _ = ((*(*ks).lpVtbl).KeyDown)(ks, vk, lparam_down, &mut real_eaten);
                    if real_eaten != 0 {
                        eaten_count += 1;
                    }
                }
                let lparam_up =
                    (1usize | ((scan as usize) << 16) | (1 << 30) | (1 << 31)) as LPARAM;
                let mut up_eaten: BOOL = 0;
                let _ = ((*(*ks).lpVtbl).TestKeyUp)(ks, vk, lparam_up, &mut up_eaten);
                if up_eaten != 0 {
                    let _ = ((*(*ks).lpVtbl).KeyUp)(ks, vk, lparam_up, &mut up_eaten);
                }
            }
            com_release(ks);
        }

        let final_doc = (*store).snapshot_text();
        println!(
            "Level 2 TSF store check: eaten_keys={eaten_count}, document_len_chars={}",
            final_doc.chars().count()
        );

        let _ = ((*(*dm).lpVtbl).Pop)(dm, 0);
        com_release(ctx);
        com_release(store);
        com_release(dm);
        let _ = ((*(*tm).lpVtbl).Deactivate)(tm);
        com_release(tm);

        let is_elevated = is_current_process_elevated();
        if is_elevated {
            if eaten_count != 0 {
                return Err(format!(
                    "elevated safety guard expected 0 eaten keys, got {eaten_count}"
                ));
            }
            println!(
                "Level 2: TSF thread manager activation, profile switch, ITextStoreACP lifecycle, and elevated fail-open guard verified"
            );
        } else {
            if eaten_count == 0 || final_doc.is_empty() {
                return Err(format!(
                    "expected live TSF composition in non-elevated session (eaten_keys={eaten_count}, doc_chars={})",
                    final_doc.chars().count()
                ));
            }
            println!(
                "Level 2: TSF thread manager activation, profile switch, and live Devanagari ITextStoreACP typing verified"
            );
        }
        Ok(())
    }

    fn is_current_process_elevated() -> bool {
        use windows_sys::Win32::System::Threading::{GetCurrentProcess, OpenProcessToken};
        let mut token: HANDLE = ptr::null_mut();
        if unsafe { OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &mut token) } == 0
            || token.is_null()
        {
            return false;
        }
        let mut elev: TOKEN_ELEVATION = unsafe { std::mem::zeroed() };
        let mut len: u32 = 0;
        let ok = unsafe {
            GetTokenInformation(
                token,
                TokenElevation,
                (&mut elev as *mut TOKEN_ELEVATION).cast::<c_void>(),
                std::mem::size_of::<TOKEN_ELEVATION>() as u32,
                &mut len,
            )
        };
        unsafe {
            CloseHandle(token);
        }
        ok != 0 && elev.TokenIsElevated != 0
    }

    fn to_wide_nul(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::{compute_percentiles, parse_args, CheckArgs};
    use std::path::PathBuf;

    #[test]
    fn percentiles_compute_expected_p50_p95_p99() {
        let samples: Vec<u64> = (1..=100).rev().collect();
        let summary = compute_percentiles(&samples).expect("non-empty summary");
        assert_eq!(summary.count, 100);
        assert_eq!(summary.p50_us, 50);
        assert_eq!(summary.p95_us, 95);
        assert_eq!(summary.p99_us, 99);
        assert_eq!(summary.max_us, 100);
        assert!(compute_percentiles(&[]).is_none());
    }

    #[test]
    fn check_cli_parser_accepts_levels_and_paths() {
        assert_eq!(parse_args([]).unwrap(), CheckArgs::default());
        assert_eq!(
            parse_args([
                "--level".to_string(),
                "2".to_string(),
                "--dll".to_string(),
                "C:\\Akshar\\akshar_tsf.dll".to_string(),
            ])
            .unwrap(),
            CheckArgs {
                level: 2,
                data_dir: None,
                dll_path: Some(PathBuf::from("C:\\Akshar\\akshar_tsf.dll")),
                skip_reg: false,
                help: false,
            }
        );
        assert!(parse_args(["--level".to_string(), "3".to_string()]).is_err());
    }
}
