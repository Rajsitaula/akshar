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

//! Protocol message definitions, hard limits, and privacy-safe diagnostics.

use std::fmt;

/// Magic header prefix on every encoded frame body (`"AKWP"`).
pub const MAGIC: [u8; 4] = *b"AKWP";

/// Fixed wire protocol version. Mismatched versions are rejected immediately.
pub const PROTOCOL_VERSION: u16 = 1;

/// Fixed frame header size: 4-byte magic + 2-byte version + 1-byte kind + 8-byte seq + 1-byte tag.
pub const HEADER_LEN: usize = 16;

/// Maximum serialized frame body size in bytes (64 KiB).
pub const MAX_FRAME_BYTES: usize = 65_536;

/// Maximum UTF-8 byte length for preedit, committed text, candidate text, or surrounding context.
pub const MAX_TEXT_BYTES: usize = 4_096;

/// Maximum UTF-8 byte length for a single key event's layout-produced character text.
pub const MAX_KEY_TEXT_BYTES: usize = 32;

/// Maximum candidate rows in a single candidate list.
pub const MAX_CANDIDATES: usize = 16;

/// Maximum actions returned in a single host response.
pub const MAX_ACTIONS: usize = 32;

/// Maximum swallowed physical keys tracked in a session snapshot.
pub const MAX_SWALLOWED_KEYS: usize = 32;

/// Maximum UTF-8 byte length for a client or app identifier string.
pub const MAX_CLIENT_NAME_BYTES: usize = 128;

/// Frame direction byte inside the protocol header.
pub const KIND_REQUEST: u8 = 1;
pub const KIND_RESPONSE: u8 = 2;

/// Error returned whenever encoding, decoding, framing, or SID validation fails.
///
/// Never includes user-typed text.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProtoError {
    FrameTooShort {
        got: usize,
        min: usize,
    },
    FrameTooLarge {
        got: usize,
        max: usize,
    },
    BadMagic,
    UnsupportedVersion {
        got: u16,
        expected: u16,
    },
    UnexpectedKind {
        got: u8,
        expected: u8,
    },
    UnknownTag(u8),
    InvalidEnum(&'static str, u32),
    LengthLimitExceeded {
        field: &'static str,
        got: usize,
        max: usize,
    },
    InvalidUtf8(&'static str),
    UnexpectedEof,
    TrailingBytes(usize),
    InvalidSid,
    Io(String),
}

impl fmt::Display for ProtoError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::FrameTooShort { got, min } => {
                write!(f, "frame too short: {got} bytes (minimum {min})")
            }
            Self::FrameTooLarge { got, max } => {
                write!(f, "frame too large: {got} bytes (maximum {max})")
            }
            Self::BadMagic => f.write_str("invalid protocol magic header"),
            Self::UnsupportedVersion { got, expected } => {
                write!(
                    f,
                    "unsupported protocol version {got} (expected {expected})"
                )
            }
            Self::UnexpectedKind { got, expected } => {
                write!(f, "unexpected frame kind {got} (expected {expected})")
            }
            Self::UnknownTag(tag) => write!(f, "unknown message tag {tag}"),
            Self::InvalidEnum(name, val) => write!(f, "invalid {name} discriminant {val}"),
            Self::LengthLimitExceeded { field, got, max } => {
                write!(f, "{field} length {got} exceeds limit {max}")
            }
            Self::InvalidUtf8(field) => write!(f, "invalid UTF-8 in {field}"),
            Self::UnexpectedEof => f.write_str("unexpected end of frame"),
            Self::TrailingBytes(n) => write!(f, "{n} unexpected trailing byte(s) in frame"),
            Self::InvalidSid => f.write_str("invalid Windows SID string"),
            Self::Io(msg) => write!(f, "transport I/O error: {msg}"),
        }
    }
}

impl std::error::Error for ProtoError {}

/// CPU architecture reported by `akshar-tsf.dll` on handshake.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum ClientArch {
    X64 = 1,
    X86 = 2,
    Arm64 = 3,
    Unknown = 0,
}

impl ClientArch {
    pub const fn current() -> Self {
        #[cfg(target_arch = "x86_64")]
        {
            Self::X64
        }
        #[cfg(target_arch = "x86")]
        {
            Self::X86
        }
        #[cfg(target_arch = "aarch64")]
        {
            Self::Arm64
        }
        #[cfg(not(any(target_arch = "x86_64", target_arch = "x86", target_arch = "aarch64")))]
        {
            Self::Unknown
        }
    }

    pub const fn from_u8(v: u8) -> Result<Self, ProtoError> {
        match v {
            0 => Ok(Self::Unknown),
            1 => Ok(Self::X64),
            2 => Ok(Self::X86),
            3 => Ok(Self::Arm64),
            _ => Err(ProtoError::InvalidEnum("ClientArch", v as u32)),
        }
    }
}

/// Wire representation of `akshar_session::PhysicalKey`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ProtoPhysicalKey {
    Backquote,
    Digit1,
    Digit2,
    Digit3,
    Digit4,
    Digit5,
    Digit6,
    Digit7,
    Digit8,
    Digit9,
    Digit0,
    Minus,
    Equal,
    KeyQ,
    KeyW,
    KeyE,
    KeyR,
    KeyT,
    KeyY,
    KeyU,
    KeyI,
    KeyO,
    KeyP,
    BracketLeft,
    BracketRight,
    Backslash,
    KeyA,
    KeyS,
    KeyD,
    KeyF,
    KeyG,
    KeyH,
    KeyJ,
    KeyK,
    KeyL,
    Semicolon,
    Quote,
    KeyZ,
    KeyX,
    KeyC,
    KeyV,
    KeyB,
    KeyN,
    KeyM,
    Comma,
    Period,
    Slash,
    Space,
    Enter,
    Tab,
    Escape,
    Backspace,
    Delete,
    ArrowUp,
    ArrowDown,
    ArrowLeft,
    ArrowRight,
    Home,
    End,
    PageUp,
    PageDown,
    Insert,
    Numpad0,
    Numpad1,
    Numpad2,
    Numpad3,
    Numpad4,
    Numpad5,
    Numpad6,
    Numpad7,
    Numpad8,
    Numpad9,
    NumpadEnter,
    NumpadDecimal,
    NumpadAdd,
    NumpadSubtract,
    NumpadMultiply,
    NumpadDivide,
    ShiftLeft,
    ShiftRight,
    ControlLeft,
    ControlRight,
    AltLeft,
    AltRight,
    AltGr,
    MetaLeft,
    MetaRight,
    CapsLock,
    NumLock,
    Function(u8),
    Other(u32),
}

impl ProtoPhysicalKey {
    /// True if this physical key is a standalone modifier or lock key.
    pub const fn is_modifier(self) -> bool {
        matches!(
            self,
            Self::ShiftLeft
                | Self::ShiftRight
                | Self::ControlLeft
                | Self::ControlRight
                | Self::AltLeft
                | Self::AltRight
                | Self::AltGr
                | Self::MetaLeft
                | Self::MetaRight
                | Self::CapsLock
                | Self::NumLock
        )
    }
}

/// Active modifier flags packed on the wire as a 7-bit mask.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub struct ProtoModifiers {
    pub shift: bool,
    pub ctrl: bool,
    pub alt: bool,
    pub meta: bool,
    pub alt_gr: bool,
    pub caps_lock: bool,
    pub num_lock: bool,
}

impl ProtoModifiers {
    pub const NONE: Self = Self {
        shift: false,
        ctrl: false,
        alt: false,
        meta: false,
        alt_gr: false,
        caps_lock: false,
        num_lock: false,
    };

    pub const fn to_bits(self) -> u8 {
        let mut b = 0u8;
        if self.shift {
            b |= 1 << 0;
        }
        if self.ctrl {
            b |= 1 << 1;
        }
        if self.alt {
            b |= 1 << 2;
        }
        if self.meta {
            b |= 1 << 3;
        }
        if self.alt_gr {
            b |= 1 << 4;
        }
        if self.caps_lock {
            b |= 1 << 5;
        }
        if self.num_lock {
            b |= 1 << 6;
        }
        b
    }

    pub const fn from_bits(bits: u8) -> Result<Self, ProtoError> {
        if (bits & 0x80) != 0 {
            return Err(ProtoError::InvalidEnum("ProtoModifiers", bits as u32));
        }
        Ok(Self {
            shift: (bits & (1 << 0)) != 0,
            ctrl: (bits & (1 << 1)) != 0,
            alt: (bits & (1 << 2)) != 0,
            meta: (bits & (1 << 3)) != 0,
            alt_gr: (bits & (1 << 4)) != 0,
            caps_lock: (bits & (1 << 5)) != 0,
            num_lock: (bits & (1 << 6)) != 0,
        })
    }
}

/// Press or release phase of a key event.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum ProtoKeyPhase {
    Press = 0,
    Release = 1,
}

impl ProtoKeyPhase {
    pub const fn from_u8(v: u8) -> Result<Self, ProtoError> {
        match v {
            0 => Ok(Self::Press),
            1 => Ok(Self::Release),
            _ => Err(ProtoError::InvalidEnum("ProtoKeyPhase", v as u32)),
        }
    }
}

/// Key event transmitted from `akshar-tsf.dll` to `akshar-win-host.exe`.
///
/// `Debug` redacts all text content.
#[derive(Clone, PartialEq, Eq)]
pub struct ProtoKeyEvent {
    pub physical: ProtoPhysicalKey,
    pub text: Option<String>,
    pub is_dead_key: bool,
    pub modifiers: ProtoModifiers,
    pub repeat: bool,
    pub phase: ProtoKeyPhase,
    pub text_before_caret: Option<String>,
    pub text_after_caret: Option<String>,
}

impl fmt::Debug for ProtoKeyEvent {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("ProtoKeyEvent")
            .field("physical", &self.physical)
            .field("text_len", &self.text.as_ref().map(String::len))
            .field("is_dead_key", &self.is_dead_key)
            .field("modifiers", &self.modifiers)
            .field("repeat", &self.repeat)
            .field("phase", &self.phase)
            .field(
                "before_len",
                &self.text_before_caret.as_ref().map(String::len),
            )
            .field(
                "after_len",
                &self.text_after_caret.as_ref().map(String::len),
            )
            .finish()
    }
}

/// Field classification mapped from Windows InputScope and window metadata.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
#[repr(u8)]
pub enum ProtoFieldKind {
    #[default]
    Text = 0,
    Password = 1,
    Pin = 2,
    Number = 3,
    Email = 4,
    Address = 5,
    Terminal = 6,
    Game = 7,
    Unknown = 8,
}

impl ProtoFieldKind {
    pub const fn is_protected(self) -> bool {
        matches!(
            self,
            Self::Password | Self::Pin | Self::Number | Self::Email | Self::Address
        )
    }

    pub const fn from_u8(v: u8) -> Result<Self, ProtoError> {
        match v {
            0 => Ok(Self::Text),
            1 => Ok(Self::Password),
            2 => Ok(Self::Pin),
            3 => Ok(Self::Number),
            4 => Ok(Self::Email),
            5 => Ok(Self::Address),
            6 => Ok(Self::Terminal),
            7 => Ok(Self::Game),
            8 => Ok(Self::Unknown),
            _ => Err(ProtoError::InvalidEnum("ProtoFieldKind", v as u32)),
        }
    }
}

/// Active typing mode synchronized across host, TSF compartments, and language bar.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
#[repr(u8)]
pub enum ProtoTypingMode {
    #[default]
    RomanizedMixed = 0,
    RomanizedNepaliOnly = 1,
    DirectTraditionalBakaman = 2,
    DirectPreetiHalfShift = 3,
    DirectUnicodePhonetic = 4,
    DirectNepaliAlphabet = 5,
    English = 6,
}

impl ProtoTypingMode {
    pub const fn is_english(self) -> bool {
        matches!(self, Self::English)
    }

    pub const fn is_direct(self) -> bool {
        matches!(
            self,
            Self::DirectTraditionalBakaman
                | Self::DirectPreetiHalfShift
                | Self::DirectUnicodePhonetic
                | Self::DirectNepaliAlphabet
        )
    }

    pub const fn from_u8(v: u8) -> Result<Self, ProtoError> {
        match v {
            0 => Ok(Self::RomanizedMixed),
            1 => Ok(Self::RomanizedNepaliOnly),
            2 => Ok(Self::DirectTraditionalBakaman),
            3 => Ok(Self::DirectPreetiHalfShift),
            4 => Ok(Self::DirectUnicodePhonetic),
            5 => Ok(Self::DirectNepaliAlphabet),
            6 => Ok(Self::English),
            _ => Err(ProtoError::InvalidEnum("ProtoTypingMode", v as u32)),
        }
    }
}

/// Candidate window theme setting from `akshar-desktop`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
#[repr(u8)]
pub enum ProtoListTheme {
    #[default]
    System = 0,
    Light = 1,
    Dark = 2,
}

impl ProtoListTheme {
    pub const fn from_u8(v: u8) -> Result<Self, ProtoError> {
        match v {
            0 => Ok(Self::System),
            1 => Ok(Self::Light),
            2 => Ok(Self::Dark),
            _ => Err(ProtoError::InvalidEnum("ProtoListTheme", v as u32)),
        }
    }
}

/// Mode-switch shortcut synchronized to TSF `ITfKeystrokeMgr::PreserveKey`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct ProtoShortcut {
    pub key: ProtoPhysicalKey,
    pub ctrl: bool,
    pub alt: bool,
    pub shift: bool,
    pub meta: bool,
}

impl ProtoShortcut {
    /// Default Windows mode-switch shortcut: `Alt+\`` (physical Backquote key).
    pub const DEFAULT_WINDOWS: Self = Self {
        key: ProtoPhysicalKey::Backquote,
        ctrl: false,
        alt: true,
        shift: false,
        meta: false,
    };
}

/// Editor capabilities verified for the focused TSF context.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub struct ProtoHostCapabilities {
    pub can_delete_before_caret: bool,
    pub tracks_caret_moves: bool,
}

/// Context metadata sent on `FocusIn` and `UpdateContext`.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct ProtoFocusContext {
    pub field_kind: ProtoFieldKind,
    pub private_session: bool,
    pub capabilities: ProtoHostCapabilities,
    /// Optional executable/window identifier (never document text).
    pub app_id: String,
}

/// Candidate kind mirroring `akshar_core::CandidateKind`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum ProtoCandidateKind {
    Word = 0,
    SmartPhrase = 1,
    Date = 2,
    DevanagariDigit = 3,
}

impl ProtoCandidateKind {
    pub const fn from_u8(v: u8) -> Result<Self, ProtoError> {
        match v {
            0 => Ok(Self::Word),
            1 => Ok(Self::SmartPhrase),
            2 => Ok(Self::Date),
            3 => Ok(Self::DevanagariDigit),
            _ => Err(ProtoError::InvalidEnum("ProtoCandidateKind", v as u32)),
        }
    }
}

/// Single candidate row sent to `akshar-tsf.dll` for popup or UI-less display.
///
/// `Debug` redacts text content.
#[derive(Clone, PartialEq, Eq)]
pub struct ProtoCandidateRow {
    pub text: String,
    pub secondary_text: Option<String>,
    pub kind: ProtoCandidateKind,
    pub is_verbatim: bool,
    pub is_removable: bool,
}

impl fmt::Debug for ProtoCandidateRow {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("ProtoCandidateRow")
            .field("text_len", &self.text.len())
            .field(
                "secondary_len",
                &self.secondary_text.as_ref().map(String::len),
            )
            .field("kind", &self.kind)
            .field("is_verbatim", &self.is_verbatim)
            .field("is_removable", &self.is_removable)
            .finish()
    }
}

/// Full candidate list snapshot displayed next to the caret.
///
/// `Debug` redacts text and Roman input.
#[derive(Clone, PartialEq, Eq)]
pub struct ProtoCandidateList {
    pub rows: Vec<ProtoCandidateRow>,
    pub highlighted: u16,
    pub roman: String,
    pub entered: bool,
}

impl fmt::Debug for ProtoCandidateList {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("ProtoCandidateList")
            .field("row_count", &self.rows.len())
            .field("highlighted", &self.highlighted)
            .field("roman_len", &self.roman.len())
            .field("entered", &self.entered)
            .finish()
    }
}

/// Side effect returned by `akshar-win-host.exe` for `akshar-tsf.dll` to apply in order.
///
/// `Debug` redacts all preedit and committed text.
#[derive(Clone, PartialEq, Eq)]
pub enum ProtoAction {
    SetPreedit { text: String, caret_utf16: u32 },
    ClearPreedit,
    CommitText(String),
    DeleteBeforeCaret(u32),
    ShowCandidates(ProtoCandidateList),
    UpdateCandidates(ProtoCandidateList),
    HideCandidates,
    ModeChanged(ProtoTypingMode),
}

impl fmt::Debug for ProtoAction {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::SetPreedit { text, caret_utf16 } => f
                .debug_struct("SetPreedit")
                .field("text_len", &text.len())
                .field("caret_utf16", caret_utf16)
                .finish(),
            Self::ClearPreedit => f.write_str("ClearPreedit"),
            Self::CommitText(t) => f
                .debug_struct("CommitText")
                .field("text_len", &t.len())
                .finish(),
            Self::DeleteBeforeCaret(n) => f.debug_tuple("DeleteBeforeCaret").field(n).finish(),
            Self::ShowCandidates(l) => f.debug_tuple("ShowCandidates").field(l).finish(),
            Self::UpdateCandidates(l) => f.debug_tuple("UpdateCandidates").field(l).finish(),
            Self::HideCandidates => f.write_str("HideCandidates"),
            Self::ModeChanged(m) => f.debug_tuple("ModeChanged").field(m).finish(),
        }
    }
}

/// Non-text session state mirrored back to `akshar-tsf.dll` on every response.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SessionSnapshot {
    pub active_mode: ProtoTypingMode,
    pub is_composing: bool,
    pub candidates_visible: bool,
    pub list_entered: bool,
    pub has_restore: bool,
    pub is_silent: bool,
    pub learning_enabled: bool,
    pub nepali_digits: bool,
    pub theme: ProtoListTheme,
    pub mode_switch_shortcut: Option<ProtoShortcut>,
    pub swallowed_keys: Vec<ProtoPhysicalKey>,
}

impl Default for SessionSnapshot {
    fn default() -> Self {
        Self {
            active_mode: ProtoTypingMode::RomanizedMixed,
            is_composing: false,
            candidates_visible: false,
            list_entered: false,
            has_restore: false,
            is_silent: false,
            learning_enabled: true,
            nepali_digits: false,
            theme: ProtoListTheme::System,
            mode_switch_shortcut: Some(ProtoShortcut::DEFAULT_WINDOWS),
            swallowed_keys: Vec::new(),
        }
    }
}

/// Active engine implementation reported by `akshar-win-host.exe` on `Pong`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum ProtoEngineKind {
    RealCore = 0,
    StubUnsupported = 1,
    DevWordTable = 2,
}

impl ProtoEngineKind {
    pub const fn from_u8(v: u8) -> Result<Self, ProtoError> {
        match v {
            0 => Ok(Self::RealCore),
            1 => Ok(Self::StubUnsupported),
            2 => Ok(Self::DevWordTable),
            _ => Err(ProtoError::InvalidEnum("ProtoEngineKind", v as u32)),
        }
    }
}

/// Client-to-host request payload.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Request {
    Hello {
        client_pid: u32,
        client_arch: ClientArch,
        client_name: String,
    },
    FocusIn {
        context_id: u64,
        focus: ProtoFocusContext,
    },
    UpdateContext {
        context_id: u64,
        focus: ProtoFocusContext,
    },
    FocusOut {
        context_id: u64,
    },
    CaretMoved {
        context_id: u64,
    },
    CompositionTerminated {
        context_id: u64,
    },
    TestKey {
        context_id: u64,
        key: ProtoKeyEvent,
    },
    ProcessKey {
        context_id: u64,
        key: ProtoKeyEvent,
    },
    CandidateClicked {
        context_id: u64,
        index: u16,
    },
    CandidateRemoved {
        context_id: u64,
        index: u16,
    },
    SetMode {
        context_id: u64,
        mode: ProtoTypingMode,
    },
    ToggleMode {
        context_id: u64,
    },
    SetLearningEnabled {
        enabled: bool,
    },
    PollPending {
        context_id: u64,
    },
    CloseContext {
        context_id: u64,
    },
    Ping,
    Shutdown,
}

/// Host-to-client response payload.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Response {
    HelloAck {
        host_pid: u32,
        snapshot: SessionSnapshot,
    },
    Actions {
        actions: Vec<ProtoAction>,
        snapshot: SessionSnapshot,
    },
    KeyTest {
        swallow: bool,
        commits_before_passthrough: bool,
        snapshot: SessionSnapshot,
    },
    KeyHandled {
        swallow: bool,
        actions: Vec<ProtoAction>,
        snapshot: SessionSnapshot,
    },
    Pong {
        host_pid: u32,
        engine_kind: ProtoEngineKind,
        active_contexts: u32,
        working_set_kib: u64,
    },
    Ack,
    Error {
        code: u16,
    },
}

/// Correlated request frame.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RequestFrame {
    pub seq: u64,
    pub request: Request,
}

/// Correlated response frame.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ResponseFrame {
    pub seq: u64,
    pub response: Response,
}
