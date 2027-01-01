# Akshar Windows Keyboard (Text Services Framework)

This directory contains the Windows desktop keyboard for Akshar, split into three Rust crates:

- `rust/akshar-win-proto`: versioned binary IPC protocol (`AKWP`, version `1`) with hard size limits, strict malformed-frame rejection, privacy-safe `Debug` formatting, and shared COM/TSF identifiers. Zero Windows code; tested on Linux.
- `rust/akshar-win-host`: per-user, single-instance, windowless host process (`akshar-win-host.exe`) holding `AksharEngine`, per-context `akshar-session` instances, settings, and personalization through `akshar-desktop`, plus the standalone registration tool (`akshar-win-reg.exe`) and Windows verifier (`akshar-win-check.exe`).
- `rust/akshar-tsf`: thin TSF COM DLL (`akshar_tsf.dll`) loaded into applications. Contains no engine, no dictionary, no settings/learning file I/O, and no network code.

## Named Pipe Security Design

### Pipe Name and Logon-Session Isolation
Each running user logon session owns a dedicated named pipe and single-instance mutex derived from both the user SID (`TokenUser`) and the logon session `AuthenticationId` LUID (`TokenStatistics`):

```text
\\.\pipe\akshar-ime-v1-<UserSid>-<AuthIdHex>
Local\AksharWinHost-v1-<UserSid>-<AuthIdHex>
```

Binding both `UserSid` and `AuthenticationId` keeps separate Windows users and separate interactive/RDP logon sessions strictly isolated.

### Security Descriptor (SDDL)
The host builds the pipe security descriptor dynamically from the current user's validated SID string:

```text
D:P(A;;GA;;;<UserSid>)(A;;0x0012019b;;;AC)S:(ML;;NW;;;LW)
```

Piece by piece:

- `D:P`: Protected DACL. Prevents inherited ACEs from weakening pipe permissions.
- `(A;;GA;;;<UserSid>)`: Grants `GENERIC_ALL` exclusively to the exact Windows user account running `akshar-win-host.exe`. No `Everyone`, `Users`, or `Authenticated Users` ACE exists.
- `(A;;0x0012019b;;;AC)`: Grants AppContainer (`ALL APPLICATION PACKAGES`, `S-1-15-2-1`) client access so Windows Store / UWP / Edge / sandboxed apps can connect to the host.
  - `0x0012019b` is the exact bitmask `FILE_READ_DATA (0x0001) | FILE_WRITE_DATA (0x0002) | FILE_READ_EA (0x0008) | FILE_WRITE_EA (0x0010) | FILE_READ_ATTRIBUTES (0x0080) | FILE_WRITE_ATTRIBUTES (0x0100) | READ_CONTROL (0x00020000) | SYNCHRONIZE (0x00100000)`.
  - It deliberately omits `FILE_CREATE_PIPE_INSTANCE (0x0004)` so a sandboxed AppContainer process can never create a competing pipe instance or squat on the pipe name.
  - Matching this on the client side, `akshar_tsf.dll` opens the pipe with `PIPE_CLIENT_DESIRED_ACCESS = 0x0012019b` (never `GENERIC_WRITE`, which includes `0x0004`) and `SECURITY_SQOS_PRESENT | SECURITY_IDENTIFICATION`.
- `S:(ML;;NW;;;LW)`: Mandatory integrity label set to Low (`LW`) with `NO_WRITE_UP (NW)`. This allows Low-IL AppContainer clients to write requests to the pipe while blocking Untrusted-IL processes.

### Mutual Server / Client Verification
- **Server creation flags**:
  - `PIPE_REJECT_REMOTE_CLIENTS`: blocks all SMB / network connections at the kernel level.
  - `FILE_FLAG_FIRST_PIPE_INSTANCE` on the first pipe instance: prevents squatting on an already-claimed pipe name.
- **Server checks each client**: after reading the initial bytes on a connected handle, the host calls `ImpersonateNamedPipeClient`, opens the thread token via `OpenThreadToken(..., OpenAsSelf = TRUE)`, verifies `EqualSid(client_user, host_user)` and matching `AuthenticationId`, and calls `RevertToSelf` immediately. Any mismatch closes the handle without processing the message.
- **Client checks the server**: after `CreateFileW`, `akshar_tsf.dll` calls `GetNamedPipeServerProcessId` (confirming a local PID) and `GetSecurityInfo(SE_KERNEL_OBJECT, OWNER_SECURITY_INFORMATION)` to verify the kernel pipe owner SID equals the client's `TokenUser` SID (works in both standard desktop apps and AppContainer sandboxes). In non-AppContainer processes, it also opens the server process with `PROCESS_QUERY_LIMITED_INFORMATION` to verify `TokenUser` equality and `server_il >= client_il`.

### Programs Running as Administrator (Elevated / High-IL)
When `akshar_tsf.dll` is loaded into an elevated process (`TokenElevation != 0` or integrity level `>= SECURITY_MANDATORY_HIGH_RID`):

- `akshar_tsf.dll` permanently enters `LinkState::ElevatedDisabled` and sets `force_passthrough = true`.
- It **never** connects to the Medium-IL user host pipe (preventing Medium-to-High input injection across UIPI) and **never** launches an elevated copy of `akshar-win-host.exe`.
- Every keystroke passes through untouched to the elevated program as typed, with zero candidate popup, zero composition, and zero delay.

In addition, `akshar-win-reg.exe` deliberately does **not** register `GUID_TFCAT_TIPCAP_SECUREMODE`, and `ActivateEx` forces full pass-through whenever `TF_TMAE_SECUREMODE` or `ES_PASSWORD` or password/PIN `InputScope` values are active.

## Candidate Window Location Decision: Drawn in `akshar_tsf.dll`

The candidate popup window is drawn inside **`akshar_tsf.dll`** on the focused application's UI thread rather than in `akshar-win-host.exe`.

Reasons:
1. **AppContainer / Store apps and Window Bands (Z-order)**: Windows places UWP / Store and full-screen immersive windows in higher Window Bands (`ZBID`) than normal desktop windows. A window created by an external Medium-IL host process sits behind Store apps and full-screen windows unless elevated with `uiAccess=true`. Creating the popup inside `akshar_tsf.dll` with the focused context's `HWND` as owner keeps it in the target app's own Window Band so it stays visible above Store apps and full-screen windows.
2. **Focus safety and mouse clicks**: The popup uses `WS_POPUP | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE | WS_EX_TOPMOST` and returns `MA_NOACTIVATE` on `WM_MOUSEACTIVATE`. Clicking a candidate row dispatches synchronously on the STA TSF thread without activating the popup or moving focus out of the editor.
3. **UI-less mode (`ITfUIElement`)**: Full-screen games and custom hosts using `TF_TMAE_UIELEMENTENABLEDONLY` or returning `bShow = FALSE` from `ITfUIElementMgr::BeginUIElement` receive candidate updates directly through `AksharCandidateUiElement` (`ITfUIElement`, `ITfCandidateListUIElement`, `ITfCandidateListUIElementBehavior`), and `akshar_tsf.dll` automatically hides its GDI popup while the app renders candidates itself.
4. **Windowless host**: Keeping UI out of `akshar-win-host.exe` lets the host stay completely windowless (`windows_subsystem = "windows"`) with zero taskbar footprint.

## Panic Safety Across the COM Border

The workspace release profile sets `panic = "abort"`. Because unwinding cannot be relied on when `panic = "abort"` is enabled, `akshar-tsf` uses a **two-layer design**:

1. **Primary guarantee (abort-free code)**: All COM paths avoid `unwrap()`, `expect()`, `panic!()`, unchecked slice indexing, and fallible allocations without `try_reserve_exact`; every raw pointer is null-checked and every `RefCell` uses `try_borrow` / `try_borrow_mut`. No `RefCell` borrow is ever held across an outbound COM call.
2. **Defense-in-depth (`catch_unwind`)**: Every `extern "system"` COM vtable entrypoint is also wrapped in `com_boundary` / `com_u32_boundary` (`std::panic::catch_unwind`), converting any caught panic into `E_FAIL` (or safe fallback refcount) when built with an unwind profile (such as debug/test builds or custom `-C panic=unwind` release builds).

## Registration and Self-Check Tools

All binaries live side by side in the same folder (`akshar_tsf.dll`, `akshar-win-host.exe`, `akshar-win-reg.exe`, `akshar-win-check.exe`, plus optional `x86\akshar_tsf.dll` for 32-bit WOW64 apps).

### Registration (`akshar-win-reg.exe`)
```powershell
# Check registration status (no Administrator required)
.\akshar-win-reg.exe status

# Install per-machine COM CLSID, ne-NP (0x0461) profile, and TSF categories (Administrator required)
.\akshar-win-reg.exe install --dll C:\Path\To\akshar_tsf.dll

# Cleanly remove only Akshar's own registry keys, profile, and categories (Administrator required)
.\akshar-win-reg.exe uninstall
```

### Automated Self-Check (`akshar-win-check.exe`)
```powershell
# Level 1 (no registration, no Administrator): temp host, real named pipe, latency p50/p95/p99, memory, kill & restart
.\akshar-win-check.exe --level 1

# Level 2 (Administrator): installs, activates ne-NP profile, drives real TSF ITextStoreACP, and always uninstalls on exit
.\akshar-win-check.exe --level 2
```

Note: `akshar-win-check.exe` Level 2 runs as Administrator for registration; because `akshar_tsf.dll` intentionally fails open in elevated processes, full interactive Nepali typing through the Medium-IL host should be verified in a standard (non-elevated) user session using the checklist below.

## Manual Windows Verification Checklist

Run these checks in a normal (non-elevated) Windows desktop session after installing with `akshar-win-reg.exe install`:

1. **Notepad**
   - Switch to `Akshar Nepali` (`ne-NP`) in the taskbar input indicator (`ने` icon visible).
   - Type `namaste ` and confirm Devanagari commit (`नमस्ते `), dotted underline during composition, and candidate list placement directly below the caret.
   - Press `Backspace` immediately after committing a word and confirm Backspace restore re-opens the word cleanly.
   - Press `Alt+\`` (physical key left of `1`) and confirm instant toggle between Nepali (`ने`) and English (`EN`); also verify left-click and right-click menu on the tray indicator (including "Do not learn").
2. **Microsoft Word**
   - Type a multi-word Nepali sentence with mixed English words, numbers, and punctuation (`.`, `?`, `,`).
   - Verify composition underline styling, mouse-clicking a candidate row without losing document focus, and clicking elsewhere in the document while composing (app-terminated composition clears popup cleanly).
   - Verify candidate popup stays inside the screen when typing near the bottom or right edge and on a secondary monitor with different DPI scaling (e.g., 100% vs 150%).
3. **Web Browser (Edge / Chrome / Firefox)**
   - Ordinary text box / search bar: Romanized Nepali typing and candidate selection work cleanly.
   - Address bar (`InputScope` URL) and `<input type="email">`: starts in English / protected mode without Nepali hijacking.
   - `<input type="password">` and PIN inputs: stays completely out (no preedit, no candidate popup, no learning).
   - Toggle Windows Light, Dark, and High Contrast themes and confirm the candidate popup matches each theme cleanly.
4. **Terminal (Windows Terminal / `cmd.exe` / PowerShell)**
   - Confirm terminal opens in English mode by default and passes shortcuts (`Ctrl+C`, `Ctrl+V`, arrows, Tab) through immediately.
   - Switch explicitly to Nepali (`Alt+\``) if desired, type a Nepali word, and confirm Backspace does not corrupt prompts where read-replace is unsupported.
   - Open an elevated (Administrator) PowerShell or Notepad and confirm keys pass through untouched with no hang and no elevated host process spawned.
5. **Microsoft Store / UWP App (AppContainer, e.g., Sticky Notes / Mail / Settings search)**
   - Confirm the AppContainer process connects to the running `akshar-win-host.exe` over the named pipe (no separate host spawned) and types Nepali cleanly.
   - Confirm the candidate popup renders above the Store app window (correct Z-order / Window Band) and stays visible in full-screen view.
   - Kill `akshar-win-host.exe` from Task Manager while typing: confirm keys pass through immediately with zero freeze or dropped letters, and Nepali typing resumes automatically after the DLL reconnects.
