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

//! Candidate list UI in `akshar_tsf.dll`:
//! 1. [`CandidateWindow`]: Non-activating GDI popup drawn inside the focused app's
//!    UI thread (`WS_POPUP | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE | WS_EX_TOPMOST`),
//!    matching per-monitor DPI, multi-monitor work-area clamping, light/dark/high-contrast
//!    system themes, and full-screen / AppContainer Window Band Z-order without needing
//!    `uiAccess=true`.
//! 2. [`AksharCandidateUiElement`]: TSF UI-less candidate list COM object implementing
//!    `ITfUIElement`, `ITfCandidateListUIElement`, and `ITfCandidateListUIElementBehavior`
//!    for full-screen games and custom UI-less hosts (`TF_TMAE_UIELEMENTENABLEDONLY`).

use std::cell::RefCell;
use std::ffi::c_void;
use std::ptr;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};

use akshar_win_proto::{ProtoCandidateList, ProtoListTheme, GUID_CANDIDATE_UI_ELEMENT};
use windows_sys::core::{BOOL, BSTR, GUID, HRESULT};
use windows_sys::Win32::Foundation::{
    E_FAIL, E_INVALIDARG, E_NOINTERFACE, E_OUTOFMEMORY, E_POINTER, HMODULE, HWND, LPARAM, LRESULT,
    POINT, RECT, S_OK, WPARAM,
};
use windows_sys::Win32::Graphics::Gdi::{
    BeginPaint, BitBlt, CreateCompatibleBitmap, CreateCompatibleDC, CreateFontW, CreatePen,
    CreateSolidBrush, DeleteDC, DeleteObject, DrawTextW, EndPaint, FillRect, GetMonitorInfoW,
    GetSysColor, InvalidateRect, MonitorFromPoint, MonitorFromWindow, Rectangle, SelectObject,
    SetBkMode, SetTextColor, CLEARTYPE_QUALITY, CLIP_DEFAULT_PRECIS, COLOR_HIGHLIGHT,
    COLOR_HIGHLIGHTTEXT, COLOR_WINDOW, COLOR_WINDOWFRAME, COLOR_WINDOWTEXT, DEFAULT_CHARSET,
    DT_CENTER, DT_END_ELLIPSIS, DT_LEFT, DT_NOPREFIX, DT_SINGLELINE, DT_VCENTER, FW_NORMAL,
    FW_SEMIBOLD, MONITORINFO, MONITOR_DEFAULTTONEAREST, OUT_DEFAULT_PRECIS, PAINTSTRUCT, PS_SOLID,
    SRCCOPY, TRANSPARENT, VARIABLE_PITCH,
};
use windows_sys::Win32::System::Registry::{
    RegCloseKey, RegOpenKeyExW, RegQueryValueExW, HKEY, HKEY_CURRENT_USER, KEY_READ, REG_DWORD,
};
use windows_sys::Win32::UI::Accessibility::{HCF_HIGHCONTRASTON, HIGHCONTRASTW};
use windows_sys::Win32::UI::HiDpi::{GetDpiForMonitor, GetDpiForWindow, MDT_EFFECTIVE_DPI};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    CreateWindowExW, DefWindowProcW, DestroyWindow, GetClientRect, GetWindowRect, LoadCursorW,
    RegisterClassExW, SetCursor, SetWindowPos, ShowWindow, SystemParametersInfoW, CS_DROPSHADOW,
    CS_HREDRAW, CS_VREDRAW, GWLP_USERDATA, HWND_TOPMOST, IDC_HAND, MA_NOACTIVATE,
    SPI_GETHIGHCONTRAST, SWP_NOACTIVATE, SWP_SHOWWINDOW, SW_HIDE, WM_DPICHANGED, WM_ERASEBKGND,
    WM_LBUTTONDOWN, WM_MOUSEACTIVATE, WM_PAINT, WM_SETCURSOR, WM_SETTINGCHANGE, WM_THEMECHANGED,
    WNDCLASSEXW, WS_EX_NOACTIVATE, WS_EX_TOOLWINDOW, WS_EX_TOPMOST, WS_POPUP,
};

use crate::candidate_layout::{
    compute_metrics, hit_test_row, place_popup, resolve_palette, scale_px, PixelRect, PopupMetrics,
    PopupPalette, SystemContrastColors, UiLessCandidateModel, BASE_DPI, MAX_VISIBLE_ROWS,
};
use crate::win::com::{
    alloc_bstr, com_add_ref, com_release, guid_eq, to_win_guid,
    ITfCandidateListUIElementBehaviorVtbl, ITfDocumentMgr, IUnknownVtbl,
    IID_ITF_CANDIDATE_LIST_UI_ELEMENT, IID_ITF_CANDIDATE_LIST_UI_ELEMENT_BEHAVIOR,
    IID_ITF_UI_ELEMENT, IID_IUNKNOWN,
};
use crate::win::exports::{module_add_ref, module_release};
use crate::win::{com_boundary, com_u32_boundary};

const POPUP_CLASS_NAME: &str = "AksharTsfCandidatePopup";
static CLASS_REGISTERED: AtomicBool = AtomicBool::new(false);

pub type CandidateClickCallback = fn(ctx: *mut c_void, row_index: usize);

/// Stable heap-allocated state pointed to by `GWLP_USERDATA` on the popup `HWND`.
struct CandidateWindowState {
    hwnd: HWND,
    dll_module: HMODULE,
    list: Option<ProtoCandidateList>,
    metrics: Option<PopupMetrics>,
    theme: ProtoListTheme,
    dpi: u32,
    click_cb: Option<(CandidateClickCallback, *mut c_void)>,
}

/// Non-activating GDI candidate popup owned by `AksharTip`.
pub struct CandidateWindow {
    state: Box<CandidateWindowState>,
}

impl CandidateWindow {
    pub fn new(dll_module: HMODULE, click_cb: CandidateClickCallback, ctx: *mut c_void) -> Self {
        Self {
            state: Box::new(CandidateWindowState {
                hwnd: ptr::null_mut(),
                dll_module,
                list: None,
                metrics: None,
                theme: ProtoListTheme::System,
                dpi: BASE_DPI,
                click_cb: Some((click_cb, ctx)),
            }),
        }
    }

    pub fn detach(&mut self) {
        self.state.click_cb = None;
    }

    /// Shows or updates the popup near `text_ext`, falling back to `window_fallback`
    /// when the host app does not report text coordinates (`TF_E_NOLAYOUT`).
    pub fn show_or_update(
        &mut self,
        owner: HWND,
        list: &ProtoCandidateList,
        theme: ProtoListTheme,
        text_ext: Option<PixelRect>,
        window_fallback: Option<PixelRect>,
    ) {
        if list.rows.is_empty() {
            self.hide();
            return;
        }
        if !self.ensure_window(owner) {
            return;
        }

        let (work_area, dpi) = query_monitor_and_dpi(owner, text_ext, window_fallback);
        let metrics = compute_metrics(list, dpi);
        let placement = place_popup(
            (metrics.width, metrics.height),
            text_ext,
            window_fallback,
            work_area,
            dpi,
        );

        self.state.dpi = dpi;
        self.state.theme = theme;
        self.state.metrics = Some(metrics);
        self.state.list = Some(list.clone());

        unsafe {
            SetWindowPos(
                self.state.hwnd,
                HWND_TOPMOST,
                placement.left,
                placement.top,
                placement.width(),
                placement.height(),
                SWP_NOACTIVATE | SWP_SHOWWINDOW,
            );
            InvalidateRect(self.state.hwnd, ptr::null(), 0);
        }
    }

    pub fn hide(&mut self) {
        self.state.list = None;
        self.state.metrics = None;
        if !self.state.hwnd.is_null() {
            unsafe {
                ShowWindow(self.state.hwnd, SW_HIDE);
            }
        }
    }

    pub fn destroy(&mut self) {
        self.state.click_cb = None;
        self.state.list = None;
        self.state.metrics = None;
        if !self.state.hwnd.is_null() {
            let hwnd = self.state.hwnd;
            self.state.hwnd = ptr::null_mut();
            unsafe {
                set_window_user_ptr(hwnd, ptr::null_mut());
                DestroyWindow(hwnd);
            }
        }
    }

    fn ensure_window(&mut self, owner: HWND) -> bool {
        if !self.state.hwnd.is_null() {
            return true;
        }
        ensure_popup_class(self.state.dll_module);
        let class_wide: Vec<u16> = POPUP_CLASS_NAME
            .encode_utf16()
            .chain(std::iter::once(0))
            .collect();
        let ex_style = WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE | WS_EX_TOPMOST;
        let state_ptr = (&mut *self.state as *mut CandidateWindowState).cast::<c_void>();
        // SAFETY: `state_ptr` lives in a `Box` and is cleared before `DestroyWindow`.
        let hwnd = unsafe {
            CreateWindowExW(
                ex_style,
                class_wide.as_ptr(),
                ptr::null(),
                WS_POPUP,
                0,
                0,
                1,
                1,
                owner,
                ptr::null_mut(),
                self.state.dll_module,
                ptr::null(),
            )
        };
        if hwnd.is_null() {
            return false;
        }
        unsafe {
            set_window_user_ptr(hwnd, state_ptr);
        }
        self.state.hwnd = hwnd;
        true
    }
}

impl Drop for CandidateWindow {
    fn drop(&mut self) {
        self.destroy();
    }
}

fn ensure_popup_class(hinst: HMODULE) {
    if CLASS_REGISTERED.load(Ordering::Acquire) {
        return;
    }
    let class_wide: Vec<u16> = POPUP_CLASS_NAME
        .encode_utf16()
        .chain(std::iter::once(0))
        .collect();
    let wc = WNDCLASSEXW {
        cbSize: std::mem::size_of::<WNDCLASSEXW>() as u32,
        style: CS_HREDRAW | CS_VREDRAW | CS_DROPSHADOW,
        lpfnWndProc: Some(candidate_wnd_proc),
        cbClsExtra: 0,
        cbWndExtra: 0,
        hInstance: hinst,
        hIcon: ptr::null_mut(),
        hCursor: unsafe { LoadCursorW(ptr::null_mut(), IDC_HAND) },
        hbrBackground: ptr::null_mut(),
        lpszMenuName: ptr::null(),
        lpszClassName: class_wide.as_ptr(),
        hIconSm: ptr::null_mut(),
    };
    unsafe {
        RegisterClassExW(&wc);
    }
    CLASS_REGISTERED.store(true, Ordering::Release);
}

unsafe extern "system" fn candidate_wnd_proc(
    hwnd: HWND,
    msg: u32,
    wparam: WPARAM,
    lparam: LPARAM,
) -> LRESULT {
    match msg {
        WM_MOUSEACTIVATE => MA_NOACTIVATE as LRESULT,
        WM_ERASEBKGND => 1,
        WM_SETCURSOR => {
            let cursor = LoadCursorW(ptr::null_mut(), IDC_HAND);
            if !cursor.is_null() {
                SetCursor(cursor);
            }
            1
        }
        WM_LBUTTONDOWN => {
            let ptr_val = get_window_user_ptr(hwnd).cast::<CandidateWindowState>();
            if !ptr_val.is_null() {
                let state = &*ptr_val;
                let x = (lparam as u32 & 0xFFFF) as i16 as i32;
                let y = ((lparam as u32 >> 16) & 0xFFFF) as i16 as i32;
                if let (Some(metrics), Some((cb, ctx))) = (state.metrics, state.click_cb) {
                    if let Some(row_idx) = hit_test_row(&metrics, x, y) {
                        cb(ctx, row_idx);
                    }
                }
            }
            0
        }
        WM_DPICHANGED => {
            let ptr_val = get_window_user_ptr(hwnd).cast::<CandidateWindowState>();
            if !ptr_val.is_null() {
                let state = &mut *ptr_val;
                let new_dpi = (wparam & 0xFFFF) as u32;
                if (96..=384).contains(&new_dpi) {
                    state.dpi = new_dpi;
                    if let Some(ref list) = state.list {
                        state.metrics = Some(compute_metrics(list, new_dpi));
                    }
                }
                InvalidateRect(hwnd, ptr::null(), 0);
            }
            0
        }
        WM_SETTINGCHANGE | WM_THEMECHANGED => {
            InvalidateRect(hwnd, ptr::null(), 0);
            0
        }
        WM_PAINT => {
            let ptr_val = get_window_user_ptr(hwnd).cast::<CandidateWindowState>();
            paint_popup(hwnd, ptr_val);
            0
        }
        _ => DefWindowProcW(hwnd, msg, wparam, lparam),
    }
}

unsafe fn paint_popup(hwnd: HWND, state_ptr: *const CandidateWindowState) {
    let mut ps: PAINTSTRUCT = std::mem::zeroed();
    let hdc = BeginPaint(hwnd, &mut ps);
    if hdc.is_null() {
        return;
    }

    if state_ptr.is_null() {
        EndPaint(hwnd, &ps);
        return;
    }
    let state = &*state_ptr;
    let (Some(list), Some(metrics)) = (&state.list, state.metrics) else {
        EndPaint(hwnd, &ps);
        return;
    };

    let mut client = RECT {
        left: 0,
        top: 0,
        right: 0,
        bottom: 0,
    };
    GetClientRect(hwnd, &mut client);
    let w = (client.right - client.left).max(1);
    let h = (client.bottom - client.top).max(1);

    let mem_dc = CreateCompatibleDC(hdc);
    let mem_bmp = CreateCompatibleBitmap(hdc, w, h);
    if mem_dc.is_null() || mem_bmp.is_null() {
        if !mem_bmp.is_null() {
            DeleteObject(mem_bmp);
        }
        if !mem_dc.is_null() {
            DeleteDC(mem_dc);
        }
        EndPaint(hwnd, &ps);
        return;
    }
    let old_bmp = SelectObject(mem_dc, mem_bmp);

    let palette = current_palette(state.theme);
    draw_candidate_surface(mem_dc, w, h, list, &metrics, &palette);

    BitBlt(hdc, 0, 0, w, h, mem_dc, 0, 0, SRCCOPY);
    SelectObject(mem_dc, old_bmp);
    DeleteObject(mem_bmp);
    DeleteDC(mem_dc);
    EndPaint(hwnd, &ps);
}

unsafe fn draw_candidate_surface(
    dc: *mut c_void,
    w: i32,
    h: i32,
    list: &ProtoCandidateList,
    metrics: &PopupMetrics,
    palette: &PopupPalette,
) {
    // Background + 1px crisp border.
    let bg_brush = CreateSolidBrush(palette.background);
    let border_pen = CreatePen(PS_SOLID, 1, palette.border);
    let old_brush = SelectObject(dc, bg_brush);
    let old_pen = SelectObject(dc, border_pen);
    Rectangle(dc, 0, 0, w, h);
    SelectObject(dc, old_pen);
    SelectObject(dc, old_brush);
    DeleteObject(border_pen);
    DeleteObject(bg_brush);

    SetBkMode(dc, TRANSPARENT as i32);

    let ui_font = create_ui_font("Segoe UI\0", scale_px(13, metrics.dpi), false);
    let nep_font = create_ui_font("Nirmala UI\0", scale_px(16, metrics.dpi), false);
    let nep_bold_font = create_ui_font("Nirmala UI\0", scale_px(16, metrics.dpi), true);
    let pad = metrics.padding;

    // Roman input header row when non-empty.
    if metrics.has_roman_header {
        let old_font = if !ui_font.is_null() {
            SelectObject(dc, ui_font)
        } else {
            ptr::null_mut()
        };
        SetTextColor(dc, palette.muted_text);
        let mut hdr_rc = RECT {
            left: pad + scale_px(4, metrics.dpi),
            top: pad,
            right: w - pad - scale_px(4, metrics.dpi),
            bottom: pad + metrics.header_height,
        };
        let wide: Vec<u16> = list.roman.encode_utf16().collect();
        DrawTextW(
            dc,
            wide.as_ptr(),
            wide.len() as i32,
            &mut hdr_rc,
            DT_LEFT | DT_VCENTER | DT_SINGLELINE | DT_NOPREFIX | DT_END_ELLIPSIS,
        );
        if !old_font.is_null() {
            SelectObject(dc, old_font);
        }
    }

    let highlight_brush = CreateSolidBrush(palette.highlight_bg);
    let rows_top = pad + metrics.header_height;

    for (idx, row) in list.rows.iter().take(MAX_VISIBLE_ROWS).enumerate() {
        let row_top = rows_top + (idx as i32) * metrics.row_height;
        let row_rc = RECT {
            left: pad,
            top: row_top,
            right: w - pad,
            bottom: row_top + metrics.row_height,
        };
        let is_selected = idx == usize::from(list.highlighted);
        if is_selected && !highlight_brush.is_null() {
            FillRect(dc, &row_rc, highlight_brush);
        }

        let mut text_left = row_rc.left + scale_px(6, metrics.dpi);

        // Number badge 1..5 shown when candidate list is entered.
        if list.entered {
            let old_font = if !ui_font.is_null() {
                SelectObject(dc, ui_font)
            } else {
                ptr::null_mut()
            };
            SetTextColor(
                dc,
                if is_selected {
                    palette.highlight_text
                } else {
                    palette.badge_text
                },
            );
            let mut badge_rc = RECT {
                left: row_rc.left + scale_px(2, metrics.dpi),
                top: row_rc.top,
                right: row_rc.left + metrics.badge_width,
                bottom: row_rc.bottom,
            };
            let digit = [u16::from(b'1' + (idx as u8))];
            DrawTextW(
                dc,
                digit.as_ptr(),
                1,
                &mut badge_rc,
                DT_CENTER | DT_VCENTER | DT_SINGLELINE | DT_NOPREFIX,
            );
            if !old_font.is_null() {
                SelectObject(dc, old_font);
            }
            text_left = row_rc.left + metrics.badge_width + scale_px(2, metrics.dpi);
        }

        let active_font = if is_selected && !nep_bold_font.is_null() {
            nep_bold_font
        } else {
            nep_font
        };
        let old_font = if !active_font.is_null() {
            SelectObject(dc, active_font)
        } else {
            ptr::null_mut()
        };
        SetTextColor(
            dc,
            if is_selected {
                palette.highlight_text
            } else {
                palette.text
            },
        );
        let mut text_rc = RECT {
            left: text_left,
            top: row_rc.top,
            right: row_rc.right - scale_px(6, metrics.dpi),
            bottom: row_rc.bottom,
        };
        let text_wide: Vec<u16> = row.text.encode_utf16().collect();
        DrawTextW(
            dc,
            text_wide.as_ptr(),
            text_wide.len() as i32,
            &mut text_rc,
            DT_LEFT | DT_VCENTER | DT_SINGLELINE | DT_NOPREFIX | DT_END_ELLIPSIS,
        );
        if !old_font.is_null() {
            SelectObject(dc, old_font);
        }
    }

    if !highlight_brush.is_null() {
        DeleteObject(highlight_brush);
    }
    if !ui_font.is_null() {
        DeleteObject(ui_font);
    }
    if !nep_font.is_null() {
        DeleteObject(nep_font);
    }
    if !nep_bold_font.is_null() {
        DeleteObject(nep_bold_font);
    }
}

unsafe fn create_ui_font(face_nul: &str, px_height: i32, bold: bool) -> *mut c_void {
    let face: Vec<u16> = face_nul.encode_utf16().collect();
    CreateFontW(
        -px_height.max(10),
        0,
        0,
        0,
        if bold {
            FW_SEMIBOLD as i32
        } else {
            FW_NORMAL as i32
        },
        0,
        0,
        0,
        u32::from(DEFAULT_CHARSET),
        u32::from(OUT_DEFAULT_PRECIS),
        u32::from(CLIP_DEFAULT_PRECIS),
        u32::from(CLEARTYPE_QUALITY),
        u32::from(VARIABLE_PITCH),
        face.as_ptr(),
    )
}

fn current_palette(theme: ProtoListTheme) -> PopupPalette {
    let hc = query_high_contrast_colors();
    let light = query_apps_use_light_theme();
    resolve_palette(theme, light, hc)
}

fn query_high_contrast_colors() -> Option<SystemContrastColors> {
    let mut hc: HIGHCONTRASTW = unsafe { std::mem::zeroed() };
    hc.cbSize = std::mem::size_of::<HIGHCONTRASTW>() as u32;
    let ok = unsafe {
        SystemParametersInfoW(
            SPI_GETHIGHCONTRAST,
            hc.cbSize,
            (&mut hc as *mut HIGHCONTRASTW).cast::<c_void>(),
            0,
        )
    };
    if ok != 0 && (hc.dwFlags & HCF_HIGHCONTRASTON) != 0 {
        unsafe {
            Some(SystemContrastColors {
                window_bg: GetSysColor(COLOR_WINDOW),
                window_text: GetSysColor(COLOR_WINDOWTEXT),
                highlight_bg: GetSysColor(COLOR_HIGHLIGHT),
                highlight_text: GetSysColor(COLOR_HIGHLIGHTTEXT),
                border: GetSysColor(COLOR_WINDOWFRAME),
            })
        }
    } else {
        None
    }
}

fn query_apps_use_light_theme() -> bool {
    let subkey: Vec<u16> = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize\0"
        .encode_utf16()
        .collect();
    let value_name: Vec<u16> = "AppsUseLightTheme\0".encode_utf16().collect();
    let mut hkey: HKEY = ptr::null_mut();
    let open = unsafe { RegOpenKeyExW(HKEY_CURRENT_USER, subkey.as_ptr(), 0, KEY_READ, &mut hkey) };
    if open != 0 || hkey.is_null() {
        return true;
    }
    let mut reg_type: u32 = 0;
    let mut val: u32 = 1;
    let mut size = std::mem::size_of::<u32>() as u32;
    let q = unsafe {
        RegQueryValueExW(
            hkey,
            value_name.as_ptr(),
            ptr::null(),
            &mut reg_type,
            (&mut val as *mut u32).cast::<u8>(),
            &mut size,
        )
    };
    unsafe {
        RegCloseKey(hkey);
    }
    if q == 0 && reg_type == REG_DWORD {
        val != 0
    } else {
        true
    }
}

fn query_monitor_and_dpi(
    owner: HWND,
    text_ext: Option<PixelRect>,
    window_fallback: Option<PixelRect>,
) -> (PixelRect, u32) {
    let hmon = unsafe {
        if let Some(rc) = text_ext.filter(|r| r.is_valid_non_empty()) {
            MonitorFromPoint(
                POINT {
                    x: rc.left,
                    y: rc.bottom,
                },
                MONITOR_DEFAULTTONEAREST,
            )
        } else if !owner.is_null() {
            MonitorFromWindow(owner, MONITOR_DEFAULTTONEAREST)
        } else if let Some(rc) = window_fallback.filter(|r| r.is_valid_non_empty()) {
            MonitorFromPoint(
                POINT {
                    x: rc.left,
                    y: rc.bottom,
                },
                MONITOR_DEFAULTTONEAREST,
            )
        } else {
            MonitorFromPoint(POINT { x: 0, y: 0 }, MONITOR_DEFAULTTONEAREST)
        }
    };

    let mut work = PixelRect::new(0, 0, 1920, 1080);
    let mut dpi = BASE_DPI;

    if !hmon.is_null() {
        let mut mi: MONITORINFO = unsafe { std::mem::zeroed() };
        mi.cbSize = std::mem::size_of::<MONITORINFO>() as u32;
        if unsafe { GetMonitorInfoW(hmon, &mut mi) } != 0 {
            let mut use_full_monitor = false;
            if !owner.is_null() {
                let mut owner_rc = RECT {
                    left: 0,
                    top: 0,
                    right: 0,
                    bottom: 0,
                };
                if unsafe { GetWindowRect(owner, &mut owner_rc) } != 0
                    && owner_rc.left <= mi.rcMonitor.left
                    && owner_rc.top <= mi.rcMonitor.top
                    && owner_rc.right >= mi.rcMonitor.right
                    && owner_rc.bottom >= mi.rcMonitor.bottom
                {
                    use_full_monitor = true;
                }
            }
            let r = if use_full_monitor {
                mi.rcMonitor
            } else {
                mi.rcWork
            };
            work = PixelRect::new(r.left, r.top, r.right, r.bottom);
        }

        let mut dpi_x: u32 = 0;
        let mut dpi_y: u32 = 0;
        if unsafe { GetDpiForMonitor(hmon, MDT_EFFECTIVE_DPI, &mut dpi_x, &mut dpi_y) } >= 0
            && (96..=384).contains(&dpi_x)
        {
            dpi = dpi_x;
        }
    }

    if dpi == BASE_DPI && !owner.is_null() {
        let win_dpi = unsafe { GetDpiForWindow(owner) };
        if (96..=384).contains(&win_dpi) {
            dpi = win_dpi;
        }
    }

    (work, dpi)
}

#[cfg(target_pointer_width = "64")]
unsafe fn get_window_user_ptr(hwnd: HWND) -> *mut c_void {
    windows_sys::Win32::UI::WindowsAndMessaging::GetWindowLongPtrW(hwnd, GWLP_USERDATA)
        as *mut c_void
}

#[cfg(target_pointer_width = "32")]
unsafe fn get_window_user_ptr(hwnd: HWND) -> *mut c_void {
    windows_sys::Win32::UI::WindowsAndMessaging::GetWindowLongW(hwnd, GWLP_USERDATA) as usize
        as *mut c_void
}

#[cfg(target_pointer_width = "64")]
unsafe fn set_window_user_ptr(hwnd: HWND, ptr_val: *mut c_void) {
    windows_sys::Win32::UI::WindowsAndMessaging::SetWindowLongPtrW(
        hwnd,
        GWLP_USERDATA,
        ptr_val as isize,
    );
}

#[cfg(target_pointer_width = "32")]
unsafe fn set_window_user_ptr(hwnd: HWND, ptr_val: *mut c_void) {
    windows_sys::Win32::UI::WindowsAndMessaging::SetWindowLongW(
        hwnd,
        GWLP_USERDATA,
        ptr_val as usize as i32,
    );
}

// -----------------------------------------------------------------------------
// UI-less Candidate List COM Element
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UiBehaviorAction {
    Select(usize),
    Finalize,
    Abort,
}

pub type UiBehaviorCallback = fn(ctx: *mut c_void, action: UiBehaviorAction);

struct UiElementInner {
    model: UiLessCandidateModel,
    doc_mgr: *mut ITfDocumentMgr,
    callback: Option<(UiBehaviorCallback, *mut c_void)>,
}

/// COM object implementing `ITfUIElement`, `ITfCandidateListUIElement`, and
/// `ITfCandidateListUIElementBehavior`.
#[repr(C)]
pub struct AksharCandidateUiElement {
    vtbl: *const ITfCandidateListUIElementBehaviorVtbl,
    ref_count: AtomicU32,
    inner: RefCell<UiElementInner>,
}

static CANDIDATE_UI_ELEMENT_VTBL: ITfCandidateListUIElementBehaviorVtbl =
    ITfCandidateListUIElementBehaviorVtbl {
        base: IUnknownVtbl {
            QueryInterface: ui_query_interface,
            AddRef: ui_add_ref,
            Release: ui_release,
        },
        GetDescription: ui_get_description,
        GetGUID: ui_get_guid,
        Show: ui_show,
        IsShown: ui_is_shown,
        GetUpdatedFlags: ui_get_updated_flags,
        GetDocumentMgr: ui_get_document_mgr,
        GetCount: ui_get_count,
        GetSelection: ui_get_selection,
        GetString: ui_get_string,
        GetPageIndex: ui_get_page_index,
        SetPageIndex: ui_set_page_index,
        GetCurrentPage: ui_get_current_page,
        SetSelection: ui_set_selection,
        Finalize: ui_finalize,
        Abort: ui_abort,
    };

impl AksharCandidateUiElement {
    pub fn create(callback: UiBehaviorCallback, ctx: *mut c_void) -> *mut Self {
        module_add_ref();
        Box::into_raw(Box::new(Self {
            vtbl: &CANDIDATE_UI_ELEMENT_VTBL,
            ref_count: AtomicU32::new(1),
            inner: RefCell::new(UiElementInner {
                model: UiLessCandidateModel::default(),
                doc_mgr: ptr::null_mut(),
                callback: Some((callback, ctx)),
            }),
        }))
    }

    /// Associates the active `ITfDocumentMgr` with this UI element.
    ///
    /// # Safety
    /// `doc_mgr` must be null or a valid COM pointer implementing `ITfDocumentMgr`.
    pub unsafe fn set_document_mgr(&self, doc_mgr: *mut ITfDocumentMgr) {
        let old = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            if inner.doc_mgr == doc_mgr {
                return;
            }
            if !doc_mgr.is_null() {
                unsafe {
                    com_add_ref(doc_mgr);
                }
            }
            std::mem::replace(&mut inner.doc_mgr, doc_mgr)
        };
        unsafe {
            com_release(old);
        }
    }

    pub fn update_list(&self, list: &ProtoCandidateList) {
        if let Ok(mut inner) = self.inner.try_borrow_mut() {
            inner.model.update(list);
        }
    }

    pub fn hide(&self) {
        if let Ok(mut inner) = self.inner.try_borrow_mut() {
            inner.model.hide();
        }
    }

    pub fn detach(&self) {
        let old_dm = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            inner.callback = None;
            inner.model.hide();
            std::mem::replace(&mut inner.doc_mgr, ptr::null_mut())
        };
        unsafe {
            com_release(old_dm);
        }
    }
}

unsafe extern "system" fn ui_query_interface(
    this: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if ppv.is_null() {
            return E_POINTER;
        }
        *ppv = ptr::null_mut();
        if this.is_null() || riid.is_null() {
            return E_INVALIDARG;
        }
        let iid = &*riid;
        if guid_eq(iid, &IID_IUNKNOWN)
            || guid_eq(iid, &IID_ITF_UI_ELEMENT)
            || guid_eq(iid, &IID_ITF_CANDIDATE_LIST_UI_ELEMENT)
            || guid_eq(iid, &IID_ITF_CANDIDATE_LIST_UI_ELEMENT_BEHAVIOR)
        {
            let obj = &*(this.cast::<AksharCandidateUiElement>());
            obj.ref_count.fetch_add(1, Ordering::Relaxed);
            *ppv = this;
            S_OK
        } else {
            E_NOINTERFACE
        }
    })
}

unsafe extern "system" fn ui_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        obj.ref_count.fetch_add(1, Ordering::Relaxed) + 1
    })
}

unsafe extern "system" fn ui_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        let prev = obj.ref_count.fetch_sub(1, Ordering::AcqRel);
        if prev == 1 {
            obj.detach();
            drop(Box::from_raw(this.cast::<AksharCandidateUiElement>()));
            module_release();
            0
        } else {
            prev.saturating_sub(1)
        }
    })
}

unsafe extern "system" fn ui_get_description(this: *mut c_void, pbstr_desc: *mut BSTR) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pbstr_desc.is_null() {
            return E_INVALIDARG;
        }
        let bstr = alloc_bstr("Akshar Nepali Candidates");
        if bstr.is_null() {
            return E_OUTOFMEMORY;
        }
        *pbstr_desc = bstr;
        S_OK
    })
}

unsafe extern "system" fn ui_get_guid(this: *mut c_void, pguid: *mut GUID) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pguid.is_null() {
            return E_INVALIDARG;
        }
        *pguid = to_win_guid(GUID_CANDIDATE_UI_ELEMENT);
        S_OK
    })
}

unsafe extern "system" fn ui_show(this: *mut c_void, b_show: BOOL) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        if let Ok(mut inner) = obj.inner.try_borrow_mut() {
            inner.model.visible = b_show != 0 && !inner.model.rows.is_empty();
        }
        S_OK
    })
}

unsafe extern "system" fn ui_is_shown(this: *mut c_void, pb_show: *mut BOOL) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pb_show.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        let shown = obj
            .inner
            .try_borrow()
            .map(|i| i.model.visible)
            .unwrap_or(false);
        *pb_show = if shown { 1 } else { 0 };
        S_OK
    })
}

unsafe extern "system" fn ui_get_updated_flags(this: *mut c_void, pdw_flags: *mut u32) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pdw_flags.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        *pdw_flags = obj
            .inner
            .try_borrow()
            .map(|i| i.model.updated_flags)
            .unwrap_or(0);
        S_OK
    })
}

unsafe extern "system" fn ui_get_document_mgr(
    this: *mut c_void,
    ppdim: *mut *mut ITfDocumentMgr,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || ppdim.is_null() {
            return E_INVALIDARG;
        }
        *ppdim = ptr::null_mut();
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        let dm = obj
            .inner
            .try_borrow()
            .map(|i| i.doc_mgr)
            .unwrap_or(ptr::null_mut());
        if !dm.is_null() {
            com_add_ref(dm);
            *ppdim = dm;
        }
        S_OK
    })
}

unsafe extern "system" fn ui_get_count(this: *mut c_void, pu_count: *mut u32) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pu_count.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        *pu_count = obj
            .inner
            .try_borrow()
            .map(|i| i.model.rows.len() as u32)
            .unwrap_or(0);
        S_OK
    })
}

unsafe extern "system" fn ui_get_selection(this: *mut c_void, pu_index: *mut u32) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pu_index.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        *pu_index = obj
            .inner
            .try_borrow()
            .map(|i| i.model.selection as u32)
            .unwrap_or(0);
        S_OK
    })
}

unsafe extern "system" fn ui_get_string(
    this: *mut c_void,
    u_index: u32,
    pstr: *mut BSTR,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pstr.is_null() {
            return E_INVALIDARG;
        }
        *pstr = ptr::null_mut();
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        let Ok(inner) = obj.inner.try_borrow() else {
            return E_FAIL;
        };
        let Some(text) = inner.model.rows.get(u_index as usize) else {
            return E_INVALIDARG;
        };
        let bstr = alloc_bstr(text);
        if bstr.is_null() {
            return E_OUTOFMEMORY;
        }
        *pstr = bstr;
        S_OK
    })
}

unsafe extern "system" fn ui_get_page_index(
    this: *mut c_void,
    p_index: *mut u32,
    u_size: u32,
    pu_page_cnt: *mut u32,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pu_page_cnt.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        let has_rows = obj
            .inner
            .try_borrow()
            .map(|i| !i.model.rows.is_empty())
            .unwrap_or(false);
        let pages = if has_rows { 1u32 } else { 0u32 };
        *pu_page_cnt = pages;
        if !p_index.is_null() && u_size >= 1 && pages == 1 {
            *p_index = 0;
        }
        S_OK
    })
}

unsafe extern "system" fn ui_set_page_index(
    _this: *mut c_void,
    _p_index: *mut u32,
    _u_page_cnt: u32,
) -> HRESULT {
    com_boundary(|| S_OK)
}

unsafe extern "system" fn ui_get_current_page(this: *mut c_void, pu_page: *mut u32) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pu_page.is_null() {
            return E_INVALIDARG;
        }
        *pu_page = 0;
        S_OK
    })
}

unsafe extern "system" fn ui_set_selection(this: *mut c_void, n_index: u32) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        let cb = {
            let Ok(mut inner) = obj.inner.try_borrow_mut() else {
                return E_FAIL;
            };
            if !inner.model.set_selection(n_index as usize) {
                return E_INVALIDARG;
            }
            inner.callback
        };
        if let Some((f, ctx)) = cb {
            f(ctx, UiBehaviorAction::Select(n_index as usize));
        }
        S_OK
    })
}

unsafe extern "system" fn ui_finalize(this: *mut c_void) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        let cb = obj.inner.try_borrow().ok().and_then(|i| i.callback);
        if let Some((f, ctx)) = cb {
            f(ctx, UiBehaviorAction::Finalize);
        }
        S_OK
    })
}

unsafe extern "system" fn ui_abort(this: *mut c_void) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharCandidateUiElement>());
        let cb = obj.inner.try_borrow().ok().and_then(|i| i.callback);
        if let Some((f, ctx)) = cb {
            f(ctx, UiBehaviorAction::Abort);
        }
        S_OK
    })
}
