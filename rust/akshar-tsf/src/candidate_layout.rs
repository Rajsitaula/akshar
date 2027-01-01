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

//! Pure candidate list geometry, per-monitor DPI scaling, multi-monitor work-area
//! clamping, light/dark/high-contrast theme resolution, hit-testing, and UI-less
//! candidate list state.

use akshar_win_proto::{ProtoCandidateList, ProtoListTheme};

/// Maximum rows visible at once in the desktop candidate popup.
pub const MAX_VISIBLE_ROWS: usize = 5;

/// Standard Windows 100% baseline DPI.
pub const BASE_DPI: u32 = 96;

/// Axis-aligned pixel rectangle matching Win32 `RECT`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct PixelRect {
    pub left: i32,
    pub top: i32,
    pub right: i32,
    pub bottom: i32,
}

impl PixelRect {
    pub const fn new(left: i32, top: i32, right: i32, bottom: i32) -> Self {
        Self {
            left,
            top,
            right,
            bottom,
        }
    }

    pub const fn width(self) -> i32 {
        self.right.saturating_sub(self.left)
    }

    pub const fn height(self) -> i32 {
        self.bottom.saturating_sub(self.top)
    }

    pub const fn is_valid_non_empty(self) -> bool {
        self.right > self.left && self.bottom > self.top
    }
}

/// Scales a 96-DPI logical pixel dimension to physical pixels for `dpi` (clamped `96..=384`).
pub const fn scale_px(logical_px: i32, dpi: u32) -> i32 {
    let clamped = if dpi < 96 {
        96
    } else if dpi > 384 {
        384
    } else {
        dpi
    };
    (((logical_px as i64) * (clamped as i64) + 48) / (BASE_DPI as i64)) as i32
}

/// Computed metrics for one candidate popup window at a monitor's DPI.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PopupMetrics {
    pub dpi: u32,
    pub padding: i32,
    pub header_height: i32,
    pub row_height: i32,
    pub badge_width: i32,
    pub width: i32,
    pub height: i32,
    pub visible_rows: usize,
    pub has_roman_header: bool,
}

/// Computes DPI-scaled popup dimensions for `list` (capped at [`MAX_VISIBLE_ROWS`]).
pub fn compute_metrics(list: &ProtoCandidateList, dpi: u32) -> PopupMetrics {
    let visible_rows = list.rows.len().min(MAX_VISIBLE_ROWS);
    let has_roman_header = !list.roman.is_empty();
    let padding = scale_px(6, dpi);
    let header_height = if has_roman_header {
        scale_px(22, dpi)
    } else {
        0
    };
    let row_height = scale_px(28, dpi);
    let badge_width = scale_px(22, dpi);

    // Estimate width from longest visible text so Nepali words never clip while
    // keeping width cleanly bounded on high-DPI monitors.
    let mut max_chars = list.roman.chars().count();
    for row in list.rows.iter().take(visible_rows) {
        max_chars = max_chars.max(row.text.chars().count());
    }
    let logical_w = (160 + (max_chars as i32).saturating_mul(11)).clamp(180, 360);
    let width = scale_px(logical_w, dpi);
    let height = padding * 2 + header_height + row_height * (visible_rows as i32);

    PopupMetrics {
        dpi,
        padding,
        header_height,
        row_height,
        badge_width,
        width,
        height,
        visible_rows,
        has_roman_header,
    }
}

/// Places the candidate popup within `monitor_work_area`:
/// - When `text_ext` (`ITfContextView::GetTextExt`) is available, places directly
///   below the text extent, flipping above it if the bottom would clip.
/// - When `text_ext` is unavailable (e.g. `TF_E_NOLAYOUT` or zero rect), places along
///   the lower edge of `window_fallback` (`GetScreenExt` or window rect).
/// - Always clamps inside `monitor_work_area` (multi-monitor safe, including negative
///   monitor coordinates and screen edges).
pub fn place_popup(
    popup_size: (i32, i32),
    text_ext: Option<PixelRect>,
    window_fallback: Option<PixelRect>,
    monitor_work_area: PixelRect,
    dpi: u32,
) -> PixelRect {
    let (w, h) = (popup_size.0.max(1), popup_size.1.max(1));
    let gap = scale_px(4, dpi);

    let (mut x, mut y) = if let Some(caret) = text_ext.filter(|r| r.is_valid_non_empty()) {
        let below_y = caret.bottom.saturating_add(gap);
        let y = if below_y.saturating_add(h) <= monitor_work_area.bottom {
            below_y
        } else {
            // Flip above the caret when near the bottom edge of the monitor.
            let above_y = caret.top.saturating_sub(gap).saturating_sub(h);
            if above_y >= monitor_work_area.top {
                above_y
            } else {
                monitor_work_area.bottom.saturating_sub(h)
            }
        };
        (caret.left, y)
    } else if let Some(win) = window_fallback.filter(|r| r.is_valid_non_empty()) {
        // Program reported no text extent: anchor cleanly at the window's lower edge.
        let margin = scale_px(12, dpi);
        let x = win.left.saturating_add(margin);
        let y = win.bottom.saturating_sub(h).saturating_sub(margin);
        (x, y)
    } else {
        let margin = scale_px(12, dpi);
        (
            monitor_work_area.left.saturating_add(margin),
            monitor_work_area
                .bottom
                .saturating_sub(h)
                .saturating_sub(margin),
        )
    };

    // Clamp horizontally and vertically inside the monitor work area.
    let max_x = monitor_work_area.right.saturating_sub(w);
    let max_y = monitor_work_area.bottom.saturating_sub(h);
    if x > max_x {
        x = max_x;
    }
    if x < monitor_work_area.left {
        x = monitor_work_area.left;
    }
    if y > max_y {
        y = max_y;
    }
    if y < monitor_work_area.top {
        y = monitor_work_area.top;
    }

    PixelRect::new(x, y, x.saturating_add(w), y.saturating_add(h))
}

/// Hit-tests client-area `(x, y)` coordinates against rendered candidate rows.
pub fn hit_test_row(metrics: &PopupMetrics, x: i32, y: i32) -> Option<usize> {
    if metrics.visible_rows == 0 || x < 0 || x >= metrics.width {
        return None;
    }
    let rows_top = metrics.padding + metrics.header_height;
    if y < rows_top {
        return None;
    }
    let rel_y = y - rows_top;
    if metrics.row_height <= 0 {
        return None;
    }
    let idx = (rel_y / metrics.row_height) as usize;
    if idx < metrics.visible_rows {
        Some(idx)
    } else {
        None
    }
}

/// Color palette in Win32 `COLORREF` (`0x00BBGGRR`) format.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PopupPalette {
    pub background: u32,
    pub border: u32,
    pub text: u32,
    pub muted_text: u32,
    pub highlight_bg: u32,
    pub highlight_text: u32,
    pub badge_text: u32,
    pub is_high_contrast: bool,
}

/// Helper converting `(r, g, b)` to Win32 `COLORREF` (`0x00BBGGRR`).
pub const fn rgb_to_colorref(r: u8, g: u8, b: u8) -> u32 {
    (r as u32) | ((g as u32) << 8) | ((b as u32) << 16)
}

/// System high-contrast colors queried via `GetSysColor` when `SPI_GETHIGHCONTRAST` is active.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SystemContrastColors {
    pub window_bg: u32,
    pub window_text: u32,
    pub highlight_bg: u32,
    pub highlight_text: u32,
    pub border: u32,
}

/// Resolves the popup palette for `theme`, system light/dark preference, and high-contrast mode.
///
/// High contrast always overrides Light/Dark and uses OS system colors so screen
/// visibility requirements are respected strictly.
pub const fn resolve_palette(
    theme: ProtoListTheme,
    apps_use_light_theme: bool,
    high_contrast: Option<SystemContrastColors>,
) -> PopupPalette {
    if let Some(hc) = high_contrast {
        return PopupPalette {
            background: hc.window_bg,
            border: hc.border,
            text: hc.window_text,
            muted_text: hc.window_text,
            highlight_bg: hc.highlight_bg,
            highlight_text: hc.highlight_text,
            badge_text: hc.window_text,
            is_high_contrast: true,
        };
    }

    let use_dark = match theme {
        ProtoListTheme::Dark => true,
        ProtoListTheme::Light => false,
        ProtoListTheme::System => !apps_use_light_theme,
    };

    if use_dark {
        PopupPalette {
            background: rgb_to_colorref(0x20, 0x20, 0x24),
            border: rgb_to_colorref(0x44, 0x44, 0x4C),
            text: rgb_to_colorref(0xF3, 0xF3, 0xF5),
            muted_text: rgb_to_colorref(0xA6, 0xA8, 0xB2),
            highlight_bg: rgb_to_colorref(0x2B, 0x5C, 0x9E),
            highlight_text: rgb_to_colorref(0xFF, 0xFF, 0xFF),
            badge_text: rgb_to_colorref(0x9A, 0xC2, 0xF5),
            is_high_contrast: false,
        }
    } else {
        PopupPalette {
            background: rgb_to_colorref(0xFC, 0xFC, 0xFD),
            border: rgb_to_colorref(0xD2, 0xD5, 0xDC),
            text: rgb_to_colorref(0x18, 0x1A, 0x1F),
            muted_text: rgb_to_colorref(0x5E, 0x64, 0x70),
            highlight_bg: rgb_to_colorref(0xDC, 0xEA, 0xFB),
            highlight_text: rgb_to_colorref(0x0D, 0x2B, 0x52),
            badge_text: rgb_to_colorref(0x2B, 0x5C, 0x9E),
            is_high_contrast: false,
        }
    }
}

/// Pure UI-less candidate list model backing `ITfCandidateListUIElement` and
/// `ITfCandidateListUIElementBehavior`.
#[derive(Debug, Default, Clone)]
pub struct UiLessCandidateModel {
    pub visible: bool,
    pub rows: Vec<String>,
    pub selection: usize,
    pub updated_flags: u32,
}

pub const TF_CLUIE_COUNT: u32 = 0x0002;
pub const TF_CLUIE_SELECTION: u32 = 0x0004;
pub const TF_CLUIE_STRING: u32 = 0x0008;
pub const TF_CLUIE_PAGEINDEX: u32 = 0x0010;
pub const TF_CLUIE_CURRENTPAGE: u32 = 0x0020;

impl UiLessCandidateModel {
    /// Updates the model from a host `ProtoCandidateList`, computing TSF `TF_CLUIE_*` flags.
    pub fn update(&mut self, list: &ProtoCandidateList) -> u32 {
        let new_rows: Vec<String> = list
            .rows
            .iter()
            .take(MAX_VISIBLE_ROWS)
            .map(|r| r.text.clone())
            .collect();
        let new_sel = if new_rows.is_empty() {
            0
        } else {
            usize::from(list.highlighted).min(new_rows.len() - 1)
        };

        let mut flags = 0u32;
        if self.rows.len() != new_rows.len() || !self.visible {
            flags |= TF_CLUIE_COUNT | TF_CLUIE_PAGEINDEX | TF_CLUIE_CURRENTPAGE;
        }
        if self.rows != new_rows {
            flags |= TF_CLUIE_STRING;
        }
        if self.selection != new_sel || !self.visible {
            flags |= TF_CLUIE_SELECTION;
        }

        self.visible = !new_rows.is_empty();
        self.rows = new_rows;
        self.selection = new_sel;
        self.updated_flags = flags;
        flags
    }

    pub fn hide(&mut self) {
        self.visible = false;
        self.rows.clear();
        self.selection = 0;
        self.updated_flags = 0;
    }

    /// Sets selection from `ITfCandidateListUIElementBehavior::SetSelection`.
    pub fn set_selection(&mut self, index: usize) -> bool {
        if index < self.rows.len() {
            self.selection = index;
            self.updated_flags |= TF_CLUIE_SELECTION;
            true
        } else {
            false
        }
    }
}
