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

//! Shared TSF COM CLSIDs, profile GUIDs, and language metadata used by
//! `akshar-tsf`, `akshar-win-host`, `akshar-win-reg`, and `akshar-win-check`.

/// Portable RFC-4122 / Win32 `GUID` representation without depending on Windows headers.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct GuidBytes {
    pub data1: u32,
    pub data2: u16,
    pub data3: u16,
    pub data4: [u8; 8],
}

impl GuidBytes {
    /// Constructs a GUID from standard Win32 fields.
    pub const fn new(data1: u32, data2: u16, data3: u16, data4: [u8; 8]) -> Self {
        Self {
            data1,
            data2,
            data3,
            data4,
        }
    }

    /// Formats this GUID in canonical uppercase braced registry syntax `{XXXXXXXX-...}`.
    pub fn to_braced_string(self) -> String {
        format!(
            "{{{:08X}-{:04X}-{:04X}-{:02X}{:02X}-{:02X}{:02X}{:02X}{:02X}{:02X}{:02X}}}",
            self.data1,
            self.data2,
            self.data3,
            self.data4[0],
            self.data4[1],
            self.data4[2],
            self.data4[3],
            self.data4[4],
            self.data4[5],
            self.data4[6],
            self.data4[7],
        )
    }

    /// Converts to big-endian `u128` matching `windows_sys::core::GUID::from_u128`.
    pub const fn to_u128(self) -> u128 {
        ((self.data1 as u128) << 96)
            | ((self.data2 as u128) << 80)
            | ((self.data3 as u128) << 64)
            | ((self.data4[0] as u128) << 56)
            | ((self.data4[1] as u128) << 48)
            | ((self.data4[2] as u128) << 40)
            | ((self.data4[3] as u128) << 32)
            | ((self.data4[4] as u128) << 24)
            | ((self.data4[5] as u128) << 16)
            | ((self.data4[6] as u128) << 8)
            | (self.data4[7] as u128)
    }
}

/// Windows LCID / LANGID for Nepali (Nepal), `ne-NP`.
pub const NEPALI_LANG_ID: u16 = 0x0461;

/// Display name registered for the Akshar TSF COM class.
pub const SERVICE_DESCRIPTION: &str = "Akshar Nepali Keyboard";

/// Display name registered for the Nepali (`ne-NP`) TSF language profile.
pub const PROFILE_DESCRIPTION: &str = "Akshar Nepali";

/// COM CLSID of the Akshar TSF Text Input Processor (`akshar_tsf.dll`).
pub const CLSID_AKSHAR_TIP: GuidBytes = GuidBytes::new(
    0xA4B5_C6D1,
    0x7E8F,
    0x4A2B,
    [0x9C, 0x3D, 0x1E, 0x2F, 0x3A, 0x4B, 0x5C, 0x01],
);

/// Language profile GUID for Akshar Nepali (`ne-NP`).
pub const GUID_PROFILE_NEPALI: GuidBytes = GuidBytes::new(
    0xA4B5_C6D1,
    0x7E8F,
    0x4A2B,
    [0x9C, 0x3D, 0x1E, 0x2F, 0x3A, 0x4B, 0x5C, 0x02],
);

/// Display attribute GUID for active composing text (dotted/solid underline).
pub const GUID_DISPLAY_ATTR_INPUT: GuidBytes = GuidBytes::new(
    0xA4B5_C6D1,
    0x7E8F,
    0x4A2B,
    [0x9C, 0x3D, 0x1E, 0x2F, 0x3A, 0x4B, 0x5C, 0x03],
);

/// Display attribute GUID for target/selected composition text (bold underline).
pub const GUID_DISPLAY_ATTR_CONVERTED: GuidBytes = GuidBytes::new(
    0xA4B5_C6D1,
    0x7E8F,
    0x4A2B,
    [0x9C, 0x3D, 0x1E, 0x2F, 0x3A, 0x4B, 0x5C, 0x04],
);

/// Preserved key command GUID for toggling Nepali and English modes.
pub const GUID_PRESERVEDKEY_TOGGLE: GuidBytes = GuidBytes::new(
    0xA4B5_C6D1,
    0x7E8F,
    0x4A2B,
    [0x9C, 0x3D, 0x1E, 0x2F, 0x3A, 0x4B, 0x5C, 0x05],
);

/// UI-less candidate list element GUID exposed through `ITfUIElement`.
pub const GUID_CANDIDATE_UI_ELEMENT: GuidBytes = GuidBytes::new(
    0xA4B5_C6D1,
    0x7E8F,
    0x4A2B,
    [0x9C, 0x3D, 0x1E, 0x2F, 0x3A, 0x4B, 0x5C, 0x06],
);

/// Standard Windows `GUID_LBI_INPUTMODE` for system tray / language bar input mode indicator.
pub const GUID_LANGBAR_MODE_BUTTON: GuidBytes = GuidBytes::new(
    0x2C77_A81E,
    0x41CC,
    0x4178,
    [0xA3, 0xA7, 0x5F, 0x8A, 0x98, 0x75, 0x68, 0xE6],
);
