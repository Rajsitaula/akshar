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

//! Windows Named Pipe server, single-instance logon-session mutex, SDDL security
//! descriptor construction, and per-connection client identity verification.
//!
//! This is the only module in `akshar-win-host` permitted to use `unsafe` (Win32 FFI).

#![allow(unsafe_code)]

use std::ffi::c_void;
use std::ptr;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::thread;

use akshar_win_proto::{
    build_pipe_sddl, decode_request, encode_response, format_pipe_name,
    format_single_instance_mutex_name, ProtoError, Response, ResponseFrame, HEADER_LEN,
    MAX_FRAME_BYTES,
};
use windows_sys::Win32::Foundation::{
    CloseHandle, GetLastError, LocalFree, ERROR_ALREADY_EXISTS, ERROR_BROKEN_PIPE,
    ERROR_IO_PENDING, ERROR_PIPE_CONNECTED, HANDLE, INVALID_HANDLE_VALUE, LUID, WAIT_OBJECT_0,
    WAIT_TIMEOUT,
};
use windows_sys::Win32::Security::Authorization::{
    ConvertSidToStringSidW, ConvertStringSecurityDescriptorToSecurityDescriptorW, SDDL_REVISION_1,
};
use windows_sys::Win32::Security::{
    EqualSid, GetTokenInformation, RevertToSelf, TokenStatistics, TokenUser, SECURITY_ATTRIBUTES,
    TOKEN_QUERY, TOKEN_STATISTICS, TOKEN_USER,
};
use windows_sys::Win32::Storage::FileSystem::{
    FlushFileBuffers, ReadFile, WriteFile, FILE_FLAG_FIRST_PIPE_INSTANCE, FILE_FLAG_OVERLAPPED,
    PIPE_ACCESS_DUPLEX,
};
use windows_sys::Win32::System::Pipes::{
    ConnectNamedPipe, CreateNamedPipeW, DisconnectNamedPipe, ImpersonateNamedPipeClient,
    PIPE_READMODE_BYTE, PIPE_REJECT_REMOTE_CLIENTS, PIPE_TYPE_BYTE, PIPE_UNLIMITED_INSTANCES,
    PIPE_WAIT,
};
use windows_sys::Win32::System::ProcessStatus::{K32GetProcessMemoryInfo, PROCESS_MEMORY_COUNTERS};
use windows_sys::Win32::System::Threading::{
    CreateEventW, CreateMutexW, GetCurrentProcess, GetCurrentThread, OpenProcessToken,
    OpenThreadToken, WaitForSingleObject,
};
use windows_sys::Win32::System::IO::{GetOverlappedResult, OVERLAPPED};

use crate::service::HostService;

const PIPE_BUFFER_BYTES: u32 = 65_536;
const IO_TIMEOUT_MS: u32 = 5_000;

/// Owns the single-instance mutex handle for the lifetime of `akshar-win-host.exe`.
pub struct SingleInstanceGuard {
    handle: HANDLE,
}

impl Drop for SingleInstanceGuard {
    fn drop(&mut self) {
        if !self.handle.is_null() && self.handle != INVALID_HANDLE_VALUE {
            // SAFETY: `self.handle` was created by `CreateMutexW` and owned exclusively here.
            unsafe {
                CloseHandle(self.handle);
            }
        }
    }
}

/// Identity of the current Windows user and interactive logon session.
#[derive(Clone)]
pub struct UserSessionIdentity {
    pub user_sid_string: String,
    pub user_sid_bytes: Vec<u8>,
    pub auth_id: LUID,
}

/// Queries the current process token for `TokenUser` SID and `TokenStatistics.AuthenticationId`.
pub fn query_current_user_identity() -> Result<UserSessionIdentity, String> {
    let mut token: HANDLE = ptr::null_mut();
    // SAFETY: `GetCurrentProcess()` returns a pseudo-handle; `token` is closed before return.
    let ok = unsafe { OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &mut token) };
    if ok == 0 {
        return Err(format!("OpenProcessToken failed: {}", last_err()));
    }
    let res = read_token_identity(token);
    // SAFETY: `token` is a valid handle returned by `OpenProcessToken`.
    unsafe {
        CloseHandle(token);
    }
    res
}

fn read_token_identity(token: HANDLE) -> Result<UserSessionIdentity, String> {
    // 1. Read TokenUser
    let mut user_len: u32 = 0;
    // SAFETY: Standard two-call GetTokenInformation buffer-size query.
    unsafe {
        GetTokenInformation(token, TokenUser, ptr::null_mut(), 0, &mut user_len);
    }
    if user_len == 0 || user_len > 4096 {
        return Err(format!("TokenUser length query failed: {}", last_err()));
    }
    let mut user_buf = vec![0u8; user_len as usize];
    // SAFETY: `user_buf` is sized to `user_len` bytes.
    let ok = unsafe {
        GetTokenInformation(
            token,
            TokenUser,
            user_buf.as_mut_ptr().cast::<c_void>(),
            user_len,
            &mut user_len,
        )
    };
    if ok == 0 {
        return Err(format!(
            "GetTokenInformation(TokenUser) failed: {}",
            last_err()
        ));
    }

    // SAFETY: Buffer starts with a valid `TOKEN_USER` populated by Windows.
    let sid_ptr = unsafe { (*(user_buf.as_ptr().cast::<TOKEN_USER>())).User.Sid };
    if sid_ptr.is_null() {
        return Err(String::from("TokenUser returned null SID"));
    }

    let mut sid_wide: *mut u16 = ptr::null_mut();
    // SAFETY: `sid_ptr` points inside `user_buf`, valid for the call duration.
    let conv_ok = unsafe { ConvertSidToStringSidW(sid_ptr, &mut sid_wide) };
    if conv_ok == 0 || sid_wide.is_null() {
        return Err(format!("ConvertSidToStringSidW failed: {}", last_err()));
    }
    let user_sid_string = unsafe { wide_ptr_to_string(sid_wide) };
    // SAFETY: `sid_wide` was allocated by `ConvertSidToStringSidW` and freed with `LocalFree`.
    unsafe {
        LocalFree(sid_wide.cast::<c_void>());
    }

    // Copy the raw SID buffer (from `sid_ptr` to end of `user_buf` contains the self-contained SID).
    let sid_offset = (sid_ptr as usize).saturating_sub(user_buf.as_ptr() as usize);
    let user_sid_bytes = if sid_offset < user_buf.len() {
        user_buf[sid_offset..].to_vec()
    } else {
        return Err(String::from("invalid SID pointer offset"));
    };

    // 2. Read TokenStatistics for AuthenticationId (logon session LUID).
    let mut stats: TOKEN_STATISTICS = unsafe { std::mem::zeroed() };
    let mut stats_len: u32 = 0;
    // SAFETY: `stats` is valid writable memory of size `size_of::<TOKEN_STATISTICS>()`.
    let stats_ok = unsafe {
        GetTokenInformation(
            token,
            TokenStatistics,
            (&mut stats as *mut TOKEN_STATISTICS).cast::<c_void>(),
            std::mem::size_of::<TOKEN_STATISTICS>() as u32,
            &mut stats_len,
        )
    };
    if stats_ok == 0 {
        return Err(format!(
            "GetTokenInformation(TokenStatistics) failed: {}",
            last_err()
        ));
    }

    Ok(UserSessionIdentity {
        user_sid_string,
        user_sid_bytes,
        auth_id: stats.AuthenticationId,
    })
}

/// Acquires the per-user, per-logon-session single-instance mutex.
///
/// Returns `Ok(None)` when another host instance is already running for this session.
pub fn acquire_single_instance(
    identity: &UserSessionIdentity,
) -> Result<Option<SingleInstanceGuard>, String> {
    let name = format_single_instance_mutex_name(
        &identity.user_sid_string,
        identity.auth_id.HighPart,
        identity.auth_id.LowPart,
    )
    .map_err(|e| e.to_string())?;
    let wide = to_wide_nul(&name);
    // SAFETY: Null security attributes uses the current user's default token DACL;
    // `wide` is NUL-terminated.
    let handle = unsafe { CreateMutexW(ptr::null(), 0, wide.as_ptr()) };
    if handle.is_null() {
        return Err(format!("CreateMutexW failed: {}", last_err()));
    }
    if last_err() == ERROR_ALREADY_EXISTS {
        // SAFETY: Closing duplicate handle to an already-existing mutex.
        unsafe {
            CloseHandle(handle);
        }
        return Ok(None);
    }
    Ok(Some(SingleInstanceGuard { handle }))
}

/// Resolves the canonical per-user, per-logon-session pipe name.
pub fn default_pipe_name(identity: &UserSessionIdentity) -> Result<String, String> {
    format_pipe_name(
        &identity.user_sid_string,
        identity.auth_id.HighPart,
        identity.auth_id.LowPart,
    )
    .map_err(|e| e.to_string())
}

/// Runs the Windows Named Pipe server loop until `shutdown` or `service.is_shutdown_requested()`.
pub fn serve_named_pipe(
    service: Arc<HostService>,
    identity: UserSessionIdentity,
    pipe_name: &str,
    shutdown: Arc<AtomicBool>,
) -> Result<(), String> {
    let sddl = build_pipe_sddl(&identity.user_sid_string).map_err(|e| e.to_string())?;
    let pipe_wide = to_wide_nul(pipe_name);
    let mut is_first_instance = true;
    let mut workers = Vec::new();
    let identity = Arc::new(identity);

    while !shutdown.load(Ordering::Acquire) && !service.is_shutdown_requested() {
        let pipe = create_pipe_instance(&pipe_wide, &sddl, is_first_instance)?;
        is_first_instance = false;

        match wait_for_client_connect(pipe, &shutdown, &service) {
            Ok(true) => {
                let svc = Arc::clone(&service);
                let ident = Arc::clone(&identity);
                let raw_pipe = pipe as usize;
                if let Ok(handle) = thread::Builder::new()
                    .name(String::from("akshar-pipe-client"))
                    .spawn(move || handle_pipe_client(raw_pipe as HANDLE, svc, ident))
                {
                    workers.push(handle);
                } else {
                    close_pipe(pipe);
                }
            }
            Ok(false) => {
                close_pipe(pipe);
                break;
            }
            Err(_) => {
                close_pipe(pipe);
                if shutdown.load(Ordering::Acquire) || service.is_shutdown_requested() {
                    break;
                }
                service.flush_learning_if_quiet();
            }
        }
    }

    service.request_shutdown();
    for h in workers {
        let _ = h.join();
    }
    Ok(())
}

fn create_pipe_instance(
    pipe_wide: &[u16],
    sddl: &str,
    first_instance: bool,
) -> Result<HANDLE, String> {
    let sddl_wide = to_wide_nul(sddl);
    let mut sd_ptr: *mut c_void = ptr::null_mut();
    // SAFETY: `sddl_wide` is NUL-terminated; `sd_ptr` is freed via `LocalFree` below.
    let ok = unsafe {
        ConvertStringSecurityDescriptorToSecurityDescriptorW(
            sddl_wide.as_ptr(),
            SDDL_REVISION_1,
            &mut sd_ptr,
            ptr::null_mut(),
        )
    };
    if ok == 0 || sd_ptr.is_null() {
        return Err(format!(
            "ConvertStringSecurityDescriptorToSecurityDescriptorW failed: {}",
            last_err()
        ));
    }

    let sa = SECURITY_ATTRIBUTES {
        nLength: std::mem::size_of::<SECURITY_ATTRIBUTES>() as u32,
        lpSecurityDescriptor: sd_ptr,
        bInheritHandle: 0,
    };

    let mut open_mode = PIPE_ACCESS_DUPLEX | FILE_FLAG_OVERLAPPED;
    if first_instance {
        open_mode |= FILE_FLAG_FIRST_PIPE_INSTANCE;
    }
    let pipe_mode = PIPE_TYPE_BYTE | PIPE_READMODE_BYTE | PIPE_WAIT | PIPE_REJECT_REMOTE_CLIENTS;

    // SAFETY: `pipe_wide` is NUL-terminated and `sa.lpSecurityDescriptor` is valid for this call.
    let handle = unsafe {
        CreateNamedPipeW(
            pipe_wide.as_ptr(),
            open_mode,
            pipe_mode,
            PIPE_UNLIMITED_INSTANCES,
            PIPE_BUFFER_BYTES,
            PIPE_BUFFER_BYTES,
            0,
            &sa,
        )
    };
    // SAFETY: Free SDDL security descriptor allocated by Windows.
    unsafe {
        LocalFree(sd_ptr);
    }

    if handle == INVALID_HANDLE_VALUE {
        return Err(format!("CreateNamedPipeW failed: {}", last_err()));
    }
    Ok(handle)
}

fn wait_for_client_connect(
    pipe: HANDLE,
    shutdown: &AtomicBool,
    service: &HostService,
) -> Result<bool, u32> {
    // SAFETY: Manual-reset unnamed event owned and closed inside this function.
    let event = unsafe { CreateEventW(ptr::null(), 1, 0, ptr::null()) };
    if event.is_null() {
        return Err(last_err());
    }

    let mut overlapped: OVERLAPPED = unsafe { std::mem::zeroed() };
    overlapped.hEvent = event;

    // SAFETY: `pipe` was created with `FILE_FLAG_OVERLAPPED`; `overlapped` stays pinned on stack
    // until `GetOverlappedResult` completes or the pipe handle is closed.
    let connected = unsafe { ConnectNamedPipe(pipe, &mut overlapped) };
    let res = if connected != 0 {
        Ok(true)
    } else {
        let err = last_err();
        if err == ERROR_PIPE_CONNECTED {
            Ok(true)
        } else if err == ERROR_IO_PENDING {
            loop {
                if shutdown.load(Ordering::Acquire) || service.is_shutdown_requested() {
                    break Ok(false);
                }
                // SAFETY: Valid event handle with bounded 250 ms poll for quiet flush + shutdown.
                let w = unsafe { WaitForSingleObject(event, 250) };
                if w == WAIT_OBJECT_0 {
                    let mut transferred: u32 = 0;
                    // SAFETY: Event signaled; retrieve overlapped completion status.
                    let ok = unsafe { GetOverlappedResult(pipe, &overlapped, &mut transferred, 0) };
                    if ok != 0 {
                        break Ok(true);
                    }
                    break Err(last_err());
                } else if w == WAIT_TIMEOUT {
                    service.flush_learning_if_quiet();
                    continue;
                } else {
                    break Err(last_err());
                }
            }
        } else {
            Err(err)
        }
    };

    // SAFETY: `event` was created by `CreateEventW` above.
    unsafe {
        CloseHandle(event);
    }
    res
}

fn handle_pipe_client(pipe: HANDLE, service: Arc<HostService>, host_id: Arc<UserSessionIdentity>) {
    static NEXT_ID: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
    let conn_id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
    let mut verified_client = false;

    while !service.is_shutdown_requested() {
        let body = match read_pipe_frame(pipe) {
            Ok(Some(b)) => b,
            Ok(None) | Err(_) => break,
        };

        // Per Microsoft Learn docs, ImpersonateNamedPipeClient requires at least one read
        // from the pipe before impersonating. Verify client user SID + logon session BEFORE
        // dispatching even the very first frame!
        if !verified_client {
            if !verify_pipe_client_same_user(pipe, &host_id) {
                break;
            }
            verified_client = true;
        }

        let resp_frame = match decode_request(&body) {
            Ok(req_frame) => {
                let response = service.handle_request(conn_id, req_frame.request);
                ResponseFrame {
                    seq: req_frame.seq,
                    response,
                }
            }
            Err(_) => ResponseFrame {
                seq: 0,
                response: Response::Error { code: 400 },
            },
        };

        let Ok(encoded) = encode_response(&resp_frame) else {
            break;
        };
        if write_pipe_all(pipe, &encoded).is_err() {
            break;
        }
    }

    service.cleanup_connection(conn_id);
    // SAFETY: Clean disconnect and handle closure for this client pipe instance.
    unsafe {
        FlushFileBuffers(pipe);
        DisconnectNamedPipe(pipe);
        CloseHandle(pipe);
    }
}

/// Verifies via `ImpersonateNamedPipeClient` + `OpenThreadToken(..., OpenAsSelf = TRUE)` that
/// the connected client belongs to the exact same Windows User SID and Logon Session
/// (`AuthenticationId`) as this host process, then immediately calls `RevertToSelf()`.
fn verify_pipe_client_same_user(pipe: HANDLE, host_id: &UserSessionIdentity) -> bool {
    // SAFETY: Impersonates only long enough to inspect `TokenUser` and `TokenStatistics`.
    if unsafe { ImpersonateNamedPipeClient(pipe) } == 0 {
        return false;
    }

    let mut client_token: HANDLE = ptr::null_mut();
    // OpenAsSelf = TRUE (1) is required when the client connected with SECURITY_IDENTIFICATION.
    // SAFETY: Current thread is impersonating the pipe client; `client_token` is closed below.
    let open_ok = unsafe { OpenThreadToken(GetCurrentThread(), TOKEN_QUERY, 1, &mut client_token) };
    // Always revert immediately before inspecting memory or returning.
    // SAFETY: Matches successful `ImpersonateNamedPipeClient` above.
    unsafe {
        RevertToSelf();
    }
    if open_ok == 0 || client_token.is_null() {
        return false;
    }

    let client_id = read_token_identity(client_token);
    // SAFETY: Close token handle opened above.
    unsafe {
        CloseHandle(client_token);
    }

    let Ok(client) = client_id else {
        return false;
    };

    // SAFETY: Both buffers hold valid Windows SIDs returned by `GetTokenInformation(TokenUser)`.
    let same_user = unsafe {
        EqualSid(
            client.user_sid_bytes.as_ptr() as *mut c_void,
            host_id.user_sid_bytes.as_ptr() as *mut c_void,
        ) != 0
    };
    let same_logon_session = client.auth_id.LowPart == host_id.auth_id.LowPart
        && client.auth_id.HighPart == host_id.auth_id.HighPart;

    same_user && same_logon_session
}

fn read_pipe_frame(pipe: HANDLE) -> Result<Option<Vec<u8>>, ProtoError> {
    let mut len_buf = [0u8; 4];
    if !read_pipe_exact(pipe, &mut len_buf)? {
        return Ok(None);
    }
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
    if !read_pipe_exact(pipe, &mut body)? {
        return Err(ProtoError::UnexpectedEof);
    }
    Ok(Some(body))
}

fn read_pipe_exact(pipe: HANDLE, buf: &mut [u8]) -> Result<bool, ProtoError> {
    let mut offset = 0usize;
    while offset < buf.len() {
        let n = read_pipe_chunk(pipe, &mut buf[offset..])?;
        if n == 0 {
            return Ok(offset == 0 && false);
        }
        offset += n;
    }
    Ok(true)
}

fn read_pipe_chunk(pipe: HANDLE, chunk: &mut [u8]) -> Result<usize, ProtoError> {
    // SAFETY: Unnamed manual-reset event closed before return.
    let event = unsafe { CreateEventW(ptr::null(), 1, 0, ptr::null()) };
    if event.is_null() {
        return Err(ProtoError::Io(String::from("CreateEventW failed")));
    }
    let mut overlapped: OVERLAPPED = unsafe { std::mem::zeroed() };
    overlapped.hEvent = event;
    let mut read_bytes: u32 = 0;

    // SAFETY: `chunk` and `overlapped` remain live until overlapped I/O completes.
    let ok = unsafe {
        ReadFile(
            pipe,
            chunk.as_mut_ptr(),
            chunk.len() as u32,
            &mut read_bytes,
            &mut overlapped,
        )
    };
    let result = if ok != 0 {
        Ok(read_bytes as usize)
    } else {
        let err = last_err();
        if err == ERROR_BROKEN_PIPE {
            Ok(0)
        } else if err == ERROR_IO_PENDING {
            let w = unsafe { WaitForSingleObject(event, IO_TIMEOUT_MS) };
            if w == WAIT_OBJECT_0 {
                let mut transferred: u32 = 0;
                if unsafe { GetOverlappedResult(pipe, &overlapped, &mut transferred, 0) } != 0 {
                    Ok(transferred as usize)
                } else if last_err() == ERROR_BROKEN_PIPE {
                    Ok(0)
                } else {
                    Err(ProtoError::Io(String::from("overlapped read failed")))
                }
            } else {
                Err(ProtoError::Io(String::from("pipe read timeout")))
            }
        } else {
            Err(ProtoError::Io(String::from("pipe read failed")))
        }
    };

    unsafe {
        CloseHandle(event);
    }
    result
}

fn write_pipe_all(pipe: HANDLE, mut data: &[u8]) -> Result<(), ProtoError> {
    while !data.is_empty() {
        // SAFETY: Unnamed manual-reset event closed before return.
        let event = unsafe { CreateEventW(ptr::null(), 1, 0, ptr::null()) };
        if event.is_null() {
            return Err(ProtoError::Io(String::from("CreateEventW failed")));
        }
        let mut overlapped: OVERLAPPED = unsafe { std::mem::zeroed() };
        overlapped.hEvent = event;
        let mut written: u32 = 0;

        let ok = unsafe {
            WriteFile(
                pipe,
                data.as_ptr(),
                data.len() as u32,
                &mut written,
                &mut overlapped,
            )
        };
        let step = if ok != 0 {
            Ok(written as usize)
        } else if last_err() == ERROR_IO_PENDING {
            let w = unsafe { WaitForSingleObject(event, IO_TIMEOUT_MS) };
            if w == WAIT_OBJECT_0 {
                let mut transferred: u32 = 0;
                if unsafe { GetOverlappedResult(pipe, &overlapped, &mut transferred, 0) } != 0 {
                    Ok(transferred as usize)
                } else {
                    Err(ProtoError::Io(String::from("overlapped write failed")))
                }
            } else {
                Err(ProtoError::Io(String::from("pipe write timeout")))
            }
        } else {
            Err(ProtoError::Io(String::from("pipe write failed")))
        };

        unsafe {
            CloseHandle(event);
        }
        let n = step?;
        if n == 0 {
            return Err(ProtoError::Io(String::from("zero-byte pipe write")));
        }
        data = &data[n..];
    }
    Ok(())
}

/// Returns current process working set in KiB via `K32GetProcessMemoryInfo`.
pub fn process_working_set_kib() -> u64 {
    let mut pmc: PROCESS_MEMORY_COUNTERS = unsafe { std::mem::zeroed() };
    pmc.cb = std::mem::size_of::<PROCESS_MEMORY_COUNTERS>() as u32;
    // SAFETY: Valid `PROCESS_MEMORY_COUNTERS` struct passed to current process pseudo-handle.
    let ok = unsafe { K32GetProcessMemoryInfo(GetCurrentProcess(), &mut pmc, pmc.cb) };
    if ok != 0 {
        (pmc.WorkingSetSize as u64) / 1024
    } else {
        0
    }
}

fn close_pipe(pipe: HANDLE) {
    if !pipe.is_null() && pipe != INVALID_HANDLE_VALUE {
        unsafe {
            CloseHandle(pipe);
        }
    }
}

fn last_err() -> u32 {
    // SAFETY: Always safe to read thread-local Win32 error code.
    unsafe { GetLastError() }
}

fn to_wide_nul(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

unsafe fn wide_ptr_to_string(ptr: *const u16) -> String {
    let mut len = 0usize;
    while *ptr.add(len) != 0 {
        len += 1;
    }
    let slice = std::slice::from_raw_parts(ptr, len);
    String::from_utf16_lossy(slice)
}
