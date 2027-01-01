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

//! Bounded-wait Windows Named Pipe client for `akshar-tsf.dll`.
//!
//! Security properties:
//! - Detects elevated (Administrator / High-IL) processes and permanently disables
//!   pipe access so a Medium-IL user host can never influence an elevated window.
//! - Connects with `PIPE_CLIENT_DESIRED_ACCESS` (no `FILE_CREATE_PIPE_INSTANCE`)
//!   and `SECURITY_SQOS_PRESENT | SECURITY_IDENTIFICATION`.
//! - Verifies the server process belongs to the exact same Windows user SID (and
//!   integrity level >= client IL for desktop clients; kernel pipe owner SID check
//!   via `GetSecurityInfo` for AppContainer clients where `OpenProcess` is blocked).
//! - Every read/write uses overlapped I/O bounded by `RPC_TIMEOUT_MS` with
//!   `CancelIoEx` before returning on timeout.

use std::ffi::c_void;
use std::path::PathBuf;
use std::ptr;
use std::time::Instant;

use akshar_win_proto::{
    decode_response, encode_request, format_pipe_name, ClientArch, Request, RequestFrame, Response,
    HEADER_LEN, MAX_FRAME_BYTES, PIPE_CLIENT_DESIRED_ACCESS,
};
use windows_sys::Win32::Foundation::{
    CloseHandle, GetLastError, LocalFree, ERROR_IO_PENDING, HANDLE, HMODULE, INVALID_HANDLE_VALUE,
    LUID, WAIT_OBJECT_0,
};
use windows_sys::Win32::Security::Authorization::{
    ConvertSidToStringSidW, GetSecurityInfo, SE_KERNEL_OBJECT,
};
use windows_sys::Win32::Security::{
    EqualSid, GetSidSubAuthority, GetSidSubAuthorityCount, GetTokenInformation, TokenElevation,
    TokenIntegrityLevel, TokenIsAppContainer, TokenStatistics, TokenUser,
    OWNER_SECURITY_INFORMATION, PSID, TOKEN_ELEVATION, TOKEN_MANDATORY_LABEL, TOKEN_QUERY,
    TOKEN_STATISTICS, TOKEN_USER,
};
use windows_sys::Win32::Storage::FileSystem::{
    CreateFileW, ReadFile, WriteFile, FILE_FLAG_OVERLAPPED, OPEN_EXISTING, SECURITY_IDENTIFICATION,
    SECURITY_SQOS_PRESENT,
};
use windows_sys::Win32::System::LibraryLoader::GetModuleFileNameW;
use windows_sys::Win32::System::Pipes::{GetNamedPipeServerProcessId, WaitNamedPipeW};
use windows_sys::Win32::System::Threading::{
    CreateEventW, CreateProcessW, GetCurrentProcess, GetCurrentProcessId, OpenProcess,
    OpenProcessToken, WaitForSingleObject, CREATE_NO_WINDOW, DETACHED_PROCESS, PROCESS_INFORMATION,
    PROCESS_QUERY_LIMITED_INFORMATION, STARTUPINFOW,
};
use windows_sys::Win32::System::IO::{CancelIoEx, GetOverlappedResult, OVERLAPPED};

use crate::pipe_state::{ConnectPlan, PipeClientState, CONNECT_TIMEOUT_MS, RPC_TIMEOUT_MS};

const SECURITY_MANDATORY_HIGH_RID: u32 = 0x3000;

/// Process security identity cached once per TIP instance.
pub struct ProcessIdentity {
    pub user_sid_string: String,
    pub user_sid_bytes: Vec<u8>,
    pub auth_id: LUID,
    pub integrity_rid: u32,
    pub is_elevated: bool,
    pub is_app_container: bool,
    pub process_name: String,
}

/// Bounded-wait named pipe client owned by one `AksharTip` thread-local instance.
pub struct WinPipeClient {
    handle: HANDLE,
    identity: Option<ProcessIdentity>,
    pipe_name_wide: Vec<u16>,
    pub state: PipeClientState,
    started_at: Instant,
    dll_module: HMODULE,
}

impl WinPipeClient {
    /// Probes process identity and initializes the pipe client without connecting yet.
    pub fn new(dll_module: HMODULE) -> Self {
        let identity = query_process_identity();
        let (is_elevated, is_app_container, pipe_name_wide) = match &identity {
            Some(id) => {
                let pipe =
                    format_pipe_name(&id.user_sid_string, id.auth_id.HighPart, id.auth_id.LowPart)
                        .map(|s| to_wide_nul(&s))
                        .unwrap_or_default();
                (id.is_elevated, id.is_app_container, pipe)
            }
            None => (true, false, Vec::new()),
        };

        Self {
            handle: INVALID_HANDLE_VALUE,
            identity,
            pipe_name_wide,
            state: PipeClientState::new(is_elevated, is_app_container),
            started_at: Instant::now(),
            dll_module,
        }
    }

    pub fn is_elevated(&self) -> bool {
        self.identity.as_ref().is_none_or(|id| id.is_elevated)
    }

    pub fn process_name(&self) -> &str {
        self.identity
            .as_ref()
            .map(|id| id.process_name.as_str())
            .unwrap_or("")
    }

    fn now_ms(&self) -> u64 {
        u64::try_from(self.started_at.elapsed().as_millis()).unwrap_or(u64::MAX)
    }

    /// Closes any open pipe handle cleanly.
    pub fn disconnect(&mut self) {
        if self.handle != INVALID_HANDLE_VALUE && !self.handle.is_null() {
            // SAFETY: Handle belongs exclusively to this `WinPipeClient`.
            unsafe {
                CloseHandle(self.handle);
            }
            self.handle = INVALID_HANDLE_VALUE;
        }
    }

    /// Sends one bounded-wait RPC to `akshar-win-host.exe`.
    ///
    /// Returns `None` if elevated, in backoff, missing host, server verification fails,
    /// or the host fails to answer within `RPC_TIMEOUT_MS` (fail-open).
    pub fn call(&mut self, request: Request) -> Option<Response> {
        let now = self.now_ms();
        match self.state.plan_connect(now) {
            ConnectPlan::FailOpenImmediate => return None,
            ConnectPlan::UseExisting => {}
            ConnectPlan::TryConnect { may_launch_host } => {
                if !self.connect_and_verify(now, may_launch_host) {
                    self.state.on_transport_failure(self.now_ms());
                    return None;
                }
            }
        }

        let seq = self.state.next_seq();
        let encoded = encode_request(&RequestFrame { seq, request }).ok()?;

        if !write_overlapped_bounded(self.handle, &encoded, RPC_TIMEOUT_MS) {
            self.disconnect();
            self.state.on_transport_failure(self.now_ms());
            return None;
        }

        let body = match read_frame_bounded(self.handle, RPC_TIMEOUT_MS) {
            Some(b) => b,
            None => {
                self.disconnect();
                self.state.on_transport_failure(self.now_ms());
                return None;
            }
        };

        let Ok(resp_frame) = decode_response(&body) else {
            self.disconnect();
            self.state.on_transport_failure(self.now_ms());
            return None;
        };
        if resp_frame.seq != seq {
            self.disconnect();
            self.state.on_transport_failure(self.now_ms());
            return None;
        }

        match &resp_frame.response {
            Response::HelloAck { snapshot, .. }
            | Response::Actions { snapshot, .. }
            | Response::KeyTest { snapshot, .. }
            | Response::KeyHandled { snapshot, .. } => {
                self.state.on_snapshot(snapshot.clone());
            }
            _ => {}
        }

        Some(resp_frame.response)
    }

    fn connect_and_verify(&mut self, now_ms: u64, may_launch_host: bool) -> bool {
        self.disconnect();
        if self.pipe_name_wide.is_empty() {
            return false;
        }
        let Some(ref ident) = self.identity else {
            return false;
        };

        let mut handle = open_pipe_once(&self.pipe_name_wide);
        if handle == INVALID_HANDLE_VALUE && may_launch_host {
            self.state.note_launch_attempt(now_ms);
            if launch_host_process(self.dll_module) {
                // Bounded short wait for freshly spawned host to create the pipe.
                unsafe {
                    WaitNamedPipeW(self.pipe_name_wide.as_ptr(), CONNECT_TIMEOUT_MS);
                }
                handle = open_pipe_once(&self.pipe_name_wide);
            }
        }
        if handle == INVALID_HANDLE_VALUE {
            return false;
        }

        if !verify_server_identity(handle, ident) {
            unsafe {
                CloseHandle(handle);
            }
            return false;
        }

        self.handle = handle;

        // Perform protocol handshake with bounded timeout.
        let seq = self.state.next_seq();
        let hello = Request::Hello {
            client_pid: unsafe { GetCurrentProcessId() },
            client_arch: ClientArch::current(),
            client_name: ident.process_name.clone(),
        };
        let Ok(encoded) = encode_request(&RequestFrame {
            seq,
            request: hello,
        }) else {
            self.disconnect();
            return false;
        };

        if !write_overlapped_bounded(self.handle, &encoded, RPC_TIMEOUT_MS) {
            self.disconnect();
            return false;
        }
        let Some(body) = read_frame_bounded(self.handle, RPC_TIMEOUT_MS) else {
            self.disconnect();
            return false;
        };
        let Ok(resp) = decode_response(&body) else {
            self.disconnect();
            return false;
        };
        if resp.seq != seq {
            self.disconnect();
            return false;
        }
        if let Response::HelloAck { snapshot, .. } = resp.response {
            self.state.on_connected(snapshot);
            true
        } else {
            self.disconnect();
            false
        }
    }
}

impl Drop for WinPipeClient {
    fn drop(&mut self) {
        self.disconnect();
    }
}

fn open_pipe_once(pipe_wide: &[u16]) -> HANDLE {
    let flags = FILE_FLAG_OVERLAPPED | SECURITY_SQOS_PRESENT | SECURITY_IDENTIFICATION;
    // SAFETY: `pipe_wide` is NUL-terminated; requests PIPE_CLIENT_DESIRED_ACCESS (no create-instance).
    unsafe {
        CreateFileW(
            pipe_wide.as_ptr(),
            PIPE_CLIENT_DESIRED_ACCESS,
            0,
            ptr::null(),
            OPEN_EXISTING,
            flags,
            ptr::null_mut(),
        )
    }
}

/// Verifies the connected named pipe server belongs to the same Windows user (and
/// at least our integrity level).
fn verify_server_identity(pipe: HANDLE, client: &ProcessIdentity) -> bool {
    // 1. Confirm local server PID exists.
    let mut server_pid: u32 = 0;
    if unsafe { GetNamedPipeServerProcessId(pipe, &mut server_pid) } == 0 || server_pid == 0 {
        return false;
    }

    // 2. Always verify the kernel pipe object's Owner SID equals our TokenUser SID.
    // This works inside both standard desktop processes and AppContainer sandboxes.
    if !verify_pipe_owner_sid(pipe, &client.user_sid_bytes) {
        return false;
    }

    // 3. In non-AppContainer processes, also inspect the server process token directly
    // via OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION) to confirm TokenUser and IL.
    if !client.is_app_container {
        let proc = unsafe { OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, server_pid) };
        if proc.is_null() {
            return false;
        }
        let mut srv_token: HANDLE = ptr::null_mut();
        let tok_ok = unsafe { OpenProcessToken(proc, TOKEN_QUERY, &mut srv_token) };
        unsafe {
            CloseHandle(proc);
        }
        if tok_ok == 0 || srv_token.is_null() {
            return false;
        }

        let srv_sid = read_token_user_sid(srv_token);
        let srv_il = read_token_integrity_rid(srv_token).unwrap_or(0);
        unsafe {
            CloseHandle(srv_token);
        }

        let Some((srv_sid_bytes, _)) = srv_sid else {
            return false;
        };
        let same_user = unsafe {
            EqualSid(
                srv_sid_bytes.as_ptr() as *mut c_void,
                client.user_sid_bytes.as_ptr() as *mut c_void,
            ) != 0
        };
        if !same_user || srv_il < client.integrity_rid {
            return false;
        }
    }

    true
}

fn verify_pipe_owner_sid(pipe: HANDLE, expected_user_sid: &[u8]) -> bool {
    let mut owner_sid: PSID = ptr::null_mut();
    let mut sd: *mut c_void = ptr::null_mut();
    // SAFETY: `pipe` was opened with `READ_CONTROL`; `sd` is freed with `LocalFree`.
    let status = unsafe {
        GetSecurityInfo(
            pipe,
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
        if !sd.is_null() {
            unsafe {
                LocalFree(sd);
            }
        }
        return false;
    }
    let eq = unsafe { EqualSid(owner_sid, expected_user_sid.as_ptr() as *mut c_void) != 0 };
    if !sd.is_null() {
        unsafe {
            LocalFree(sd);
        }
    }
    eq
}

fn launch_host_process(dll_module: HMODULE) -> bool {
    let Some(host_path) = sibling_host_exe_path(dll_module) else {
        return false;
    };
    let app_wide = to_wide_nul(&host_path.to_string_lossy());
    let mut si: STARTUPINFOW = unsafe { std::mem::zeroed() };
    si.cb = std::mem::size_of::<STARTUPINFOW>() as u32;
    let mut pi: PROCESS_INFORMATION = unsafe { std::mem::zeroed() };

    // SAFETY: Launches sibling `akshar-win-host.exe` without console window or inheritance.
    let ok = unsafe {
        CreateProcessW(
            app_wide.as_ptr(),
            ptr::null_mut(),
            ptr::null(),
            ptr::null(),
            0,
            CREATE_NO_WINDOW | DETACHED_PROCESS,
            ptr::null(),
            ptr::null(),
            &si,
            &mut pi,
        )
    };
    if ok != 0 {
        unsafe {
            if !pi.hThread.is_null() {
                CloseHandle(pi.hThread);
            }
            if !pi.hProcess.is_null() {
                CloseHandle(pi.hProcess);
            }
        }
        true
    } else {
        false
    }
}

fn sibling_host_exe_path(dll_module: HMODULE) -> Option<PathBuf> {
    let mut buf = vec![0u16; 1024];
    let len = unsafe { GetModuleFileNameW(dll_module, buf.as_mut_ptr(), buf.len() as u32) };
    if len == 0 || (len as usize) >= buf.len() {
        return None;
    }
    let dll_path = PathBuf::from(String::from_utf16_lossy(&buf[..len as usize]));
    let dir = dll_path.parent()?;
    Some(dir.join("akshar-win-host.exe"))
}

fn query_process_identity() -> Option<ProcessIdentity> {
    let mut token: HANDLE = ptr::null_mut();
    if unsafe { OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &mut token) } == 0
        || token.is_null()
    {
        return None;
    }

    let sid = read_token_user_sid(token);
    let auth_id = read_token_auth_id(token);
    let integrity_rid = read_token_integrity_rid(token).unwrap_or(0);
    let is_elevated = read_token_elevated(token) || integrity_rid >= SECURITY_MANDATORY_HIGH_RID;
    let is_app_container = read_token_is_app_container(token);

    unsafe {
        CloseHandle(token);
    }

    let (user_sid_bytes, user_sid_string) = sid?;
    let auth_id = auth_id?;
    let process_name = current_process_basename();

    Some(ProcessIdentity {
        user_sid_string,
        user_sid_bytes,
        auth_id,
        integrity_rid,
        is_elevated,
        is_app_container,
        process_name,
    })
}

fn read_token_user_sid(token: HANDLE) -> Option<(Vec<u8>, String)> {
    let mut len: u32 = 0;
    unsafe {
        GetTokenInformation(token, TokenUser, ptr::null_mut(), 0, &mut len);
    }
    if len == 0 || len > 4096 {
        return None;
    }
    let mut buf = vec![0u8; len as usize];
    if unsafe {
        GetTokenInformation(
            token,
            TokenUser,
            buf.as_mut_ptr().cast::<c_void>(),
            len,
            &mut len,
        )
    } == 0
    {
        return None;
    }
    let sid_ptr = unsafe { (*(buf.as_ptr().cast::<TOKEN_USER>())).User.Sid };
    if sid_ptr.is_null() {
        return None;
    }
    let mut wide: *mut u16 = ptr::null_mut();
    if unsafe { ConvertSidToStringSidW(sid_ptr, &mut wide) } == 0 || wide.is_null() {
        return None;
    }
    let sid_str = unsafe { wide_ptr_to_string(wide) };
    unsafe {
        LocalFree(wide.cast::<c_void>());
    }
    let off = (sid_ptr as usize).saturating_sub(buf.as_ptr() as usize);
    if off >= buf.len() {
        return None;
    }
    Some((buf[off..].to_vec(), sid_str))
}

fn read_token_auth_id(token: HANDLE) -> Option<LUID> {
    let mut stats: TOKEN_STATISTICS = unsafe { std::mem::zeroed() };
    let mut len: u32 = 0;
    if unsafe {
        GetTokenInformation(
            token,
            TokenStatistics,
            (&mut stats as *mut TOKEN_STATISTICS).cast::<c_void>(),
            std::mem::size_of::<TOKEN_STATISTICS>() as u32,
            &mut len,
        )
    } == 0
    {
        return None;
    }
    Some(stats.AuthenticationId)
}

fn read_token_elevated(token: HANDLE) -> bool {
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
    ok != 0 && elev.TokenIsElevated != 0
}

fn read_token_is_app_container(token: HANDLE) -> bool {
    let mut val: u32 = 0;
    let mut len: u32 = 0;
    let ok = unsafe {
        GetTokenInformation(
            token,
            TokenIsAppContainer,
            (&mut val as *mut u32).cast::<c_void>(),
            std::mem::size_of::<u32>() as u32,
            &mut len,
        )
    };
    ok != 0 && val != 0
}

fn read_token_integrity_rid(token: HANDLE) -> Option<u32> {
    let mut len: u32 = 0;
    unsafe {
        GetTokenInformation(token, TokenIntegrityLevel, ptr::null_mut(), 0, &mut len);
    }
    if len == 0 || len > 4096 {
        return None;
    }
    let mut buf = vec![0u8; len as usize];
    if unsafe {
        GetTokenInformation(
            token,
            TokenIntegrityLevel,
            buf.as_mut_ptr().cast::<c_void>(),
            len,
            &mut len,
        )
    } == 0
    {
        return None;
    }
    let sid = unsafe { (*(buf.as_ptr().cast::<TOKEN_MANDATORY_LABEL>())).Label.Sid };
    if sid.is_null() {
        return None;
    }
    let count_ptr = unsafe { GetSidSubAuthorityCount(sid) };
    if count_ptr.is_null() {
        return None;
    }
    let count = unsafe { *count_ptr };
    if count == 0 {
        return None;
    }
    let rid_ptr = unsafe { GetSidSubAuthority(sid, u32::from(count - 1)) };
    if rid_ptr.is_null() {
        return None;
    }
    Some(unsafe { *rid_ptr })
}

fn current_process_basename() -> String {
    let mut buf = vec![0u16; 512];
    let len = unsafe { GetModuleFileNameW(ptr::null_mut(), buf.as_mut_ptr(), buf.len() as u32) };
    if len == 0 || (len as usize) >= buf.len() {
        return String::new();
    }
    let full = String::from_utf16_lossy(&buf[..len as usize]);
    let base = full
        .rsplit(['\\', '/'])
        .next()
        .unwrap_or("")
        .chars()
        .take(64)
        .collect();
    base
}

fn read_frame_bounded(handle: HANDLE, timeout_ms: u32) -> Option<Vec<u8>> {
    let mut len_buf = [0u8; 4];
    if !read_overlapped_exact(handle, &mut len_buf, timeout_ms) {
        return None;
    }
    let body_len = u32::from_le_bytes(len_buf) as usize;
    if !(HEADER_LEN..=MAX_FRAME_BYTES).contains(&body_len) {
        return None;
    }
    let mut body = Vec::new();
    if body.try_reserve_exact(body_len).is_err() {
        return None;
    }
    body.resize(body_len, 0);
    if !read_overlapped_exact(handle, &mut body, timeout_ms) {
        return None;
    }
    Some(body)
}

fn read_overlapped_exact(handle: HANDLE, buf: &mut [u8], timeout_ms: u32) -> bool {
    let start = Instant::now();
    let mut offset = 0usize;
    while offset < buf.len() {
        let elapsed = u32::try_from(start.elapsed().as_millis()).unwrap_or(u32::MAX);
        if elapsed >= timeout_ms {
            return false;
        }
        let rem = timeout_ms - elapsed;
        let Some(n) = read_overlapped_chunk(handle, &mut buf[offset..], rem) else {
            return false;
        };
        if n == 0 {
            return false;
        }
        offset += n;
    }
    true
}

fn read_overlapped_chunk(handle: HANDLE, chunk: &mut [u8], timeout_ms: u32) -> Option<usize> {
    let event = unsafe { CreateEventW(ptr::null(), 1, 0, ptr::null()) };
    if event.is_null() {
        return None;
    }
    let mut overlapped: OVERLAPPED = unsafe { std::mem::zeroed() };
    overlapped.hEvent = event;
    let mut read_bytes: u32 = 0;

    let ok = unsafe {
        ReadFile(
            handle,
            chunk.as_mut_ptr(),
            chunk.len() as u32,
            &mut read_bytes,
            &mut overlapped,
        )
    };
    let result = if ok != 0 {
        Some(read_bytes as usize)
    } else if unsafe { GetLastError() } == ERROR_IO_PENDING {
        let w = unsafe { WaitForSingleObject(event, timeout_ms) };
        if w == WAIT_OBJECT_0 {
            let mut transferred: u32 = 0;
            if unsafe { GetOverlappedResult(handle, &overlapped, &mut transferred, 0) } != 0 {
                Some(transferred as usize)
            } else {
                None
            }
        } else {
            // Must cancel and wait for completion before stack `overlapped` drops!
            unsafe {
                CancelIoEx(handle, &overlapped);
                let mut ignored: u32 = 0;
                GetOverlappedResult(handle, &overlapped, &mut ignored, 1);
            }
            None
        }
    } else {
        None
    };

    unsafe {
        CloseHandle(event);
    }
    result
}

fn write_overlapped_bounded(handle: HANDLE, mut data: &[u8], timeout_ms: u32) -> bool {
    let start = Instant::now();
    while !data.is_empty() {
        let elapsed = u32::try_from(start.elapsed().as_millis()).unwrap_or(u32::MAX);
        if elapsed >= timeout_ms {
            return false;
        }
        let rem = timeout_ms - elapsed;
        let event = unsafe { CreateEventW(ptr::null(), 1, 0, ptr::null()) };
        if event.is_null() {
            return false;
        }
        let mut overlapped: OVERLAPPED = unsafe { std::mem::zeroed() };
        overlapped.hEvent = event;
        let mut written: u32 = 0;

        let ok = unsafe {
            WriteFile(
                handle,
                data.as_ptr(),
                data.len() as u32,
                &mut written,
                &mut overlapped,
            )
        };
        let step = if ok != 0 {
            Some(written as usize)
        } else if unsafe { GetLastError() } == ERROR_IO_PENDING {
            let w = unsafe { WaitForSingleObject(event, rem) };
            if w == WAIT_OBJECT_0 {
                let mut transferred: u32 = 0;
                if unsafe { GetOverlappedResult(handle, &overlapped, &mut transferred, 0) } != 0 {
                    Some(transferred as usize)
                } else {
                    None
                }
            } else {
                unsafe {
                    CancelIoEx(handle, &overlapped);
                    let mut ignored: u32 = 0;
                    GetOverlappedResult(handle, &overlapped, &mut ignored, 1);
                }
                None
            }
        } else {
            None
        };

        unsafe {
            CloseHandle(event);
        }
        let Some(n) = step else {
            return false;
        };
        if n == 0 {
            return false;
        }
        data = &data[n..];
    }
    true
}

fn to_wide_nul(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

unsafe fn wide_ptr_to_string(ptr: *const u16) -> String {
    let mut len = 0usize;
    while *ptr.add(len) != 0 {
        len += 1;
    }
    String::from_utf16_lossy(std::slice::from_raw_parts(ptr, len))
}
