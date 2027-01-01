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

//! Windows TSF system tray / language bar indicator (`ITfLangBarItemButton` + `ITfSource`).
//!
//! Shows `"ने"` when Nepali mode is active and `"EN"` when English mode is active:
//! - Left click toggles Nepali / English immediately.
//! - Right click opens the mode selector and "Do not learn" toggle menu.

use std::cell::RefCell;
use std::ffi::c_void;
use std::mem::offset_of;
use std::ptr;
use std::sync::atomic::{AtomicU32, Ordering};

use akshar_win_proto::{ProtoTypingMode, CLSID_AKSHAR_TIP, GUID_LANGBAR_MODE_BUTTON};
use windows_sys::core::{BOOL, BSTR, GUID, HRESULT};
use windows_sys::Win32::Foundation::{
    E_FAIL, E_INVALIDARG, E_NOINTERFACE, E_OUTOFMEMORY, E_POINTER, POINT, RECT, S_OK,
};
use windows_sys::Win32::Graphics::Gdi::{
    CreateBitmap, CreateCompatibleDC, CreateDIBSection, CreateFontW, CreateSolidBrush, DeleteDC,
    DeleteObject, DrawTextW, FillRect, SelectObject, SetBkMode, SetTextColor, BITMAPINFO,
    BITMAPINFOHEADER, BI_RGB, CLEARTYPE_QUALITY, CLIP_DEFAULT_PRECIS, DEFAULT_CHARSET,
    DIB_RGB_COLORS, DT_CENTER, DT_NOPREFIX, DT_SINGLELINE, DT_VCENTER, FW_BOLD, OUT_DEFAULT_PRECIS,
    TRANSPARENT, VARIABLE_PITCH,
};
use windows_sys::Win32::System::Ole::{
    CONNECT_E_ADVISELIMIT, CONNECT_E_CANNOTCONNECT, CONNECT_E_NOCONNECTION,
};
use windows_sys::Win32::UI::TextServices::{
    TfLBIClick, TF_LANGBARITEMINFO, TF_LBI_CLK_LEFT, TF_LBI_ICON, TF_LBI_STATUS,
    TF_LBI_STATUS_HIDDEN, TF_LBI_STYLE_BTN_BUTTON, TF_LBI_STYLE_SHOWNINTRAY, TF_LBI_TEXT,
    TF_LBI_TOOLTIP, TF_LBMENUF_CHECKED, TF_LBMENUF_RADIOCHECKED, TF_LBMENUF_SEPARATOR,
};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    CreateIconIndirect, GetSystemMetrics, HICON, ICONINFO, SM_CXSMICON, SM_CYSMICON,
};

use crate::candidate_layout::rgb_to_colorref;
use crate::win::com::{
    alloc_bstr, com_query_interface, com_release, guid_eq, to_win_guid, ITfLangBarItemButtonVtbl,
    ITfLangBarItemSink, ITfMenu, ITfSourceVtbl, IUnknownVtbl, IID_ITF_LANGBAR_ITEM,
    IID_ITF_LANGBAR_ITEM_BUTTON, IID_ITF_LANGBAR_ITEM_SINK, IID_ITF_SOURCE, IID_IUNKNOWN,
};
use crate::win::exports::{module_add_ref, module_release};
use crate::win::{com_boundary, com_u32_boundary};

const MAX_SINKS: usize = 4;

const MENU_ID_ROMANIZED_MIXED: u32 = 1;
const MENU_ID_ROMANIZED_NEPALI: u32 = 2;
const MENU_ID_DIRECT_TRADITIONAL: u32 = 3;
const MENU_ID_DIRECT_PREETI: u32 = 4;
const MENU_ID_DIRECT_PHONETIC: u32 = 5;
const MENU_ID_DIRECT_ALPHABET: u32 = 6;
const MENU_ID_ENGLISH: u32 = 7;
const MENU_ID_DO_NOT_LEARN: u32 = 8;

/// Action sent from the language bar button back to `AksharTip`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LangBarAction {
    ToggleMode,
    SetMode(ProtoTypingMode),
    SetLearningEnabled(bool),
}

pub type LangBarCallback = fn(ctx: *mut c_void, action: LangBarAction);

struct LangBarInner {
    mode: ProtoTypingMode,
    learning_enabled: bool,
    hidden: bool,
    callback: Option<(LangBarCallback, *mut c_void)>,
    sinks: Vec<(u32, *mut ITfLangBarItemSink)>,
    next_cookie: u32,
}

#[repr(C)]
pub struct AksharLangBarButton {
    vtbl_button: *const ITfLangBarItemButtonVtbl,
    vtbl_source: *const ITfSourceVtbl,
    ref_count: AtomicU32,
    inner: RefCell<LangBarInner>,
}

static LANGBAR_BUTTON_VTBL: ITfLangBarItemButtonVtbl = ITfLangBarItemButtonVtbl {
    base: IUnknownVtbl {
        QueryInterface: btn_query_interface,
        AddRef: btn_add_ref,
        Release: btn_release,
    },
    GetInfo: btn_get_info,
    GetStatus: btn_get_status,
    Show: btn_show,
    GetTooltipString: btn_get_tooltip,
    OnClick: btn_on_click,
    InitMenu: btn_init_menu,
    OnMenuSelect: btn_on_menu_select,
    GetIcon: btn_get_icon,
    GetText: btn_get_text,
};

static LANGBAR_SOURCE_VTBL: ITfSourceVtbl = ITfSourceVtbl {
    base: IUnknownVtbl {
        QueryInterface: src_query_interface,
        AddRef: src_add_ref,
        Release: src_release,
    },
    AdviseSink: src_advise_sink,
    UnadviseSink: src_unadvise_sink,
};

impl AksharLangBarButton {
    /// Allocates a new COM language bar button with refcount 1.
    pub fn create(
        mode: ProtoTypingMode,
        learning_enabled: bool,
        callback: LangBarCallback,
        ctx: *mut c_void,
    ) -> *mut Self {
        module_add_ref();
        Box::into_raw(Box::new(Self {
            vtbl_button: &LANGBAR_BUTTON_VTBL,
            vtbl_source: &LANGBAR_SOURCE_VTBL,
            ref_count: AtomicU32::new(1),
            inner: RefCell::new(LangBarInner {
                mode,
                learning_enabled,
                hidden: false,
                callback: Some((callback, ctx)),
                sinks: Vec::new(),
                next_cookie: 1,
            }),
        }))
    }

    /// Updates mode and learning state and notifies all advised `ITfLangBarItemSink`s.
    pub fn update_state(&self, mode: ProtoTypingMode, learning_enabled: bool) {
        let sinks_snapshot = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            if inner.mode == mode && inner.learning_enabled == learning_enabled {
                return;
            }
            inner.mode = mode;
            inner.learning_enabled = learning_enabled;
            snapshot_sinks(&inner.sinks)
        };
        notify_sinks(
            &sinks_snapshot,
            TF_LBI_ICON | TF_LBI_TEXT | TF_LBI_TOOLTIP | TF_LBI_STATUS,
        );
    }

    /// Detaches callback before `AksharTip::Deactivate` releases the button.
    pub fn detach(&self) {
        let old_sinks = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            inner.callback = None;
            std::mem::take(&mut inner.sinks)
        };
        for (_, sink) in old_sinks {
            unsafe {
                com_release(sink);
            }
        }
    }

    unsafe fn from_source_ptr(this: *mut ITfSource) -> *mut Self {
        (this.cast::<u8>())
            .sub(offset_of!(Self, vtbl_source))
            .cast::<Self>()
    }

    unsafe fn query_interface_impl(&self, riid: *const GUID, ppv: *mut *mut c_void) -> HRESULT {
        if ppv.is_null() {
            return E_POINTER;
        }
        *ppv = ptr::null_mut();
        if riid.is_null() {
            return E_INVALIDARG;
        }
        let iid = &*riid;
        let base = self as *const Self as *mut Self;
        if guid_eq(iid, &IID_IUNKNOWN)
            || guid_eq(iid, &IID_ITF_LANGBAR_ITEM)
            || guid_eq(iid, &IID_ITF_LANGBAR_ITEM_BUTTON)
        {
            self.ref_count.fetch_add(1, Ordering::Relaxed);
            *ppv = base.cast::<c_void>();
            S_OK
        } else if guid_eq(iid, &IID_ITF_SOURCE) {
            self.ref_count.fetch_add(1, Ordering::Relaxed);
            *ppv = (base.cast::<u8>())
                .add(offset_of!(Self, vtbl_source))
                .cast::<c_void>();
            S_OK
        } else {
            E_NOINTERFACE
        }
    }

    fn add_ref_impl(&self) -> u32 {
        self.ref_count.fetch_add(1, Ordering::Relaxed) + 1
    }

    unsafe fn release_impl(this: *mut Self) -> u32 {
        let prev = (*this).ref_count.fetch_sub(1, Ordering::AcqRel);
        if prev == 1 {
            (*this).detach();
            drop(Box::from_raw(this));
            module_release();
            0
        } else {
            prev.saturating_sub(1)
        }
    }
}

use crate::win::com::ITfSource;

fn snapshot_sinks(sinks: &[(u32, *mut ITfLangBarItemSink)]) -> Vec<*mut ITfLangBarItemSink> {
    let mut out = Vec::with_capacity(sinks.len());
    for &(_, sink) in sinks {
        if !sink.is_null() {
            unsafe {
                crate::win::com::com_add_ref(sink);
            }
            out.push(sink);
        }
    }
    out
}

fn notify_sinks(sinks: &[*mut ITfLangBarItemSink], flags: u32) {
    for &sink in sinks {
        if !sink.is_null() {
            unsafe {
                let _ = ((*(*sink).lpVtbl).OnUpdate)(sink, flags);
                com_release(sink);
            }
        }
    }
}

unsafe extern "system" fn btn_query_interface(
    this: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*(this.cast::<AksharLangBarButton>())).query_interface_impl(riid, ppv)
    })
}

unsafe extern "system" fn btn_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        (&*(this.cast::<AksharLangBarButton>())).add_ref_impl()
    })
}

unsafe extern "system" fn btn_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        AksharLangBarButton::release_impl(this.cast::<AksharLangBarButton>())
    })
}

unsafe extern "system" fn src_query_interface(
    this: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = AksharLangBarButton::from_source_ptr(this.cast::<ITfSource>());
        (*obj).query_interface_impl(riid, ppv)
    })
}

unsafe extern "system" fn src_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        let obj = AksharLangBarButton::from_source_ptr(this.cast::<ITfSource>());
        (*obj).add_ref_impl()
    })
}

unsafe extern "system" fn src_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        let obj = AksharLangBarButton::from_source_ptr(this.cast::<ITfSource>());
        AksharLangBarButton::release_impl(obj)
    })
}

unsafe extern "system" fn src_advise_sink(
    this: *mut ITfSource,
    riid: *const GUID,
    punk: *mut c_void,
    pdw_cookie: *mut u32,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || riid.is_null() || punk.is_null() || pdw_cookie.is_null() {
            return E_INVALIDARG;
        }
        *pdw_cookie = 0;
        if !guid_eq(&*riid, &IID_ITF_LANGBAR_ITEM_SINK) {
            return CONNECT_E_CANNOTCONNECT;
        }
        let Some(sink) =
            com_query_interface::<c_void, ITfLangBarItemSink>(punk, &IID_ITF_LANGBAR_ITEM_SINK)
        else {
            return CONNECT_E_CANNOTCONNECT;
        };

        let obj = &*AksharLangBarButton::from_source_ptr(this);
        let Ok(mut inner) = obj.inner.try_borrow_mut() else {
            com_release(sink);
            return E_FAIL;
        };
        if inner.sinks.len() >= MAX_SINKS {
            com_release(sink);
            return CONNECT_E_ADVISELIMIT;
        }
        let cookie = inner.next_cookie;
        inner.next_cookie = inner.next_cookie.wrapping_add(1).max(1);
        inner.sinks.push((cookie, sink));
        *pdw_cookie = cookie;
        S_OK
    })
}

unsafe extern "system" fn src_unadvise_sink(this: *mut ITfSource, dw_cookie: u32) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*AksharLangBarButton::from_source_ptr(this);
        let removed = {
            let Ok(mut inner) = obj.inner.try_borrow_mut() else {
                return E_FAIL;
            };
            if let Some(pos) = inner.sinks.iter().position(|(c, _)| *c == dw_cookie) {
                Some(inner.sinks.swap_remove(pos).1)
            } else {
                None
            }
        };
        match removed {
            Some(sink) => {
                com_release(sink);
                S_OK
            }
            None => CONNECT_E_NOCONNECTION,
        }
    })
}

unsafe extern "system" fn btn_get_info(
    this: *mut c_void,
    p_info: *mut TF_LANGBARITEMINFO,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || p_info.is_null() {
            return E_INVALIDARG;
        }
        let mut info: TF_LANGBARITEMINFO = std::mem::zeroed();
        info.clsidService = to_win_guid(CLSID_AKSHAR_TIP);
        info.guidItem = to_win_guid(GUID_LANGBAR_MODE_BUTTON);
        info.dwStyle = TF_LBI_STYLE_BTN_BUTTON | TF_LBI_STYLE_SHOWNINTRAY;
        info.ulSort = 0;
        let desc: Vec<u16> = "Akshar Mode".encode_utf16().collect();
        let copy_len = desc.len().min(info.szDescription.len() - 1);
        info.szDescription[..copy_len].copy_from_slice(&desc[..copy_len]);
        *p_info = info;
        S_OK
    })
}

unsafe extern "system" fn btn_get_status(this: *mut c_void, pdw_status: *mut u32) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pdw_status.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharLangBarButton>());
        let hidden = obj.inner.try_borrow().map(|i| i.hidden).unwrap_or(false);
        *pdw_status = if hidden { TF_LBI_STATUS_HIDDEN } else { 0 };
        S_OK
    })
}

unsafe extern "system" fn btn_show(this: *mut c_void, f_show: BOOL) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharLangBarButton>());
        let sinks = {
            let Ok(mut inner) = obj.inner.try_borrow_mut() else {
                return E_FAIL;
            };
            let new_hidden = f_show == 0;
            if inner.hidden == new_hidden {
                return S_OK;
            }
            inner.hidden = new_hidden;
            snapshot_sinks(&inner.sinks)
        };
        notify_sinks(&sinks, TF_LBI_STATUS);
        S_OK
    })
}

unsafe extern "system" fn btn_get_tooltip(this: *mut c_void, pbstr_tooltip: *mut BSTR) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pbstr_tooltip.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharLangBarButton>());
        let mode = obj
            .inner
            .try_borrow()
            .map(|i| i.mode)
            .unwrap_or(ProtoTypingMode::RomanizedMixed);
        let tip = if mode.is_english() {
            "Akshar English (EN) - Click to switch to Nepali"
        } else {
            "Akshar Nepali (\u{0928}\u{0947}) - Click to switch to English"
        };
        let bstr = alloc_bstr(tip);
        if bstr.is_null() {
            return E_OUTOFMEMORY;
        }
        *pbstr_tooltip = bstr;
        S_OK
    })
}

unsafe extern "system" fn btn_on_click(
    this: *mut c_void,
    click: TfLBIClick,
    _pt: POINT,
    _prc_area: *const RECT,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        if click == TF_LBI_CLK_LEFT {
            let obj = &*(this.cast::<AksharLangBarButton>());
            let cb = obj.inner.try_borrow().ok().and_then(|i| i.callback);
            if let Some((f, ctx)) = cb {
                f(ctx, LangBarAction::ToggleMode);
            }
        }
        S_OK
    })
}

unsafe extern "system" fn btn_init_menu(this: *mut c_void, p_menu: *mut ITfMenu) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || p_menu.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharLangBarButton>());
        let (mode, learning_enabled) = match obj.inner.try_borrow() {
            Ok(inner) => (inner.mode, inner.learning_enabled),
            Err(_) => (ProtoTypingMode::RomanizedMixed, true),
        };

        let items: &[(u32, ProtoTypingMode, &str)] = &[
            (
                MENU_ID_ROMANIZED_MIXED,
                ProtoTypingMode::RomanizedMixed,
                "Nepali (Romanized Mixed)",
            ),
            (
                MENU_ID_ROMANIZED_NEPALI,
                ProtoTypingMode::RomanizedNepaliOnly,
                "Nepali Only (Romanized)",
            ),
            (
                MENU_ID_DIRECT_TRADITIONAL,
                ProtoTypingMode::DirectTraditionalBakaman,
                "Direct (Traditional)",
            ),
            (
                MENU_ID_DIRECT_PREETI,
                ProtoTypingMode::DirectPreetiHalfShift,
                "Direct (Preeti)",
            ),
            (
                MENU_ID_DIRECT_PHONETIC,
                ProtoTypingMode::DirectUnicodePhonetic,
                "Direct (Phonetic)",
            ),
            (
                MENU_ID_DIRECT_ALPHABET,
                ProtoTypingMode::DirectNepaliAlphabet,
                "Direct (Nepali Alphabet)",
            ),
            (MENU_ID_ENGLISH, ProtoTypingMode::English, "English"),
        ];

        for &(id, item_mode, label) in items {
            let flags = if mode == item_mode {
                TF_LBMENUF_RADIOCHECKED
            } else {
                0
            };
            add_menu_item(p_menu, id, flags, label);
        }

        // Separator and "Do not learn" toggle.
        let _ = ((*(*p_menu).lpVtbl).AddMenuItem)(
            p_menu,
            0,
            TF_LBMENUF_SEPARATOR,
            ptr::null_mut(),
            ptr::null_mut(),
            ptr::null(),
            0,
            ptr::null_mut(),
        );
        let learn_flags = if !learning_enabled {
            TF_LBMENUF_CHECKED
        } else {
            0
        };
        add_menu_item(p_menu, MENU_ID_DO_NOT_LEARN, learn_flags, "Do not learn");

        S_OK
    })
}

unsafe fn add_menu_item(menu: *mut ITfMenu, id: u32, flags: u32, label: &str) {
    let wide: Vec<u16> = label.encode_utf16().collect();
    let _ = ((*(*menu).lpVtbl).AddMenuItem)(
        menu,
        id,
        flags,
        ptr::null_mut(),
        ptr::null_mut(),
        wide.as_ptr(),
        wide.len() as u32,
        ptr::null_mut(),
    );
}

unsafe extern "system" fn btn_on_menu_select(this: *mut c_void, w_id: u32) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharLangBarButton>());
        let (cb, learning_enabled) = match obj.inner.try_borrow() {
            Ok(inner) => (inner.callback, inner.learning_enabled),
            Err(_) => return E_FAIL,
        };
        let Some((f, ctx)) = cb else {
            return S_OK;
        };

        let action = match w_id {
            MENU_ID_ROMANIZED_MIXED => {
                Some(LangBarAction::SetMode(ProtoTypingMode::RomanizedMixed))
            }
            MENU_ID_ROMANIZED_NEPALI => {
                Some(LangBarAction::SetMode(ProtoTypingMode::RomanizedNepaliOnly))
            }
            MENU_ID_DIRECT_TRADITIONAL => Some(LangBarAction::SetMode(
                ProtoTypingMode::DirectTraditionalBakaman,
            )),
            MENU_ID_DIRECT_PREETI => Some(LangBarAction::SetMode(
                ProtoTypingMode::DirectPreetiHalfShift,
            )),
            MENU_ID_DIRECT_PHONETIC => Some(LangBarAction::SetMode(
                ProtoTypingMode::DirectUnicodePhonetic,
            )),
            MENU_ID_DIRECT_ALPHABET => Some(LangBarAction::SetMode(
                ProtoTypingMode::DirectNepaliAlphabet,
            )),
            MENU_ID_ENGLISH => Some(LangBarAction::SetMode(ProtoTypingMode::English)),
            MENU_ID_DO_NOT_LEARN => Some(LangBarAction::SetLearningEnabled(!learning_enabled)),
            _ => None,
        };
        if let Some(act) = action {
            f(ctx, act);
        }
        S_OK
    })
}

unsafe extern "system" fn btn_get_icon(this: *mut c_void, ph_icon: *mut HICON) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || ph_icon.is_null() {
            return E_INVALIDARG;
        }
        *ph_icon = ptr::null_mut();
        let obj = &*(this.cast::<AksharLangBarButton>());
        let mode = obj
            .inner
            .try_borrow()
            .map(|i| i.mode)
            .unwrap_or(ProtoTypingMode::RomanizedMixed);

        let icon = create_mode_icon(mode);
        if icon.is_null() {
            return E_FAIL;
        }
        *ph_icon = icon;
        S_OK
    })
}

unsafe extern "system" fn btn_get_text(this: *mut c_void, pbstr_text: *mut BSTR) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pbstr_text.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharLangBarButton>());
        let mode = obj
            .inner
            .try_borrow()
            .map(|i| i.mode)
            .unwrap_or(ProtoTypingMode::RomanizedMixed);
        let label = if mode.is_english() {
            "EN"
        } else {
            "\u{0928}\u{0947}"
        };
        let bstr = alloc_bstr(label);
        if bstr.is_null() {
            return E_OUTOFMEMORY;
        }
        *pbstr_text = bstr;
        S_OK
    })
}

/// Renders a crisp small tray icon showing `"ने"` (Nepali) or `"EN"` (English).
unsafe fn create_mode_icon(mode: ProtoTypingMode) -> HICON {
    let w = GetSystemMetrics(SM_CXSMICON).clamp(16, 48);
    let h = GetSystemMetrics(SM_CYSMICON).clamp(16, 48);

    let dc = CreateCompatibleDC(ptr::null_mut());
    if dc.is_null() {
        return ptr::null_mut();
    }

    let mut bmi: BITMAPINFO = std::mem::zeroed();
    bmi.bmiHeader.biSize = std::mem::size_of::<BITMAPINFOHEADER>() as u32;
    bmi.bmiHeader.biWidth = w;
    bmi.bmiHeader.biHeight = -h; // top-down
    bmi.bmiHeader.biPlanes = 1;
    bmi.bmiHeader.biBitCount = 32;
    bmi.bmiHeader.biCompression = BI_RGB;

    let mut bits: *mut c_void = ptr::null_mut();
    let color_bmp = CreateDIBSection(dc, &bmi, DIB_RGB_COLORS, &mut bits, ptr::null_mut(), 0);
    if color_bmp.is_null() {
        DeleteDC(dc);
        return ptr::null_mut();
    }

    let old_bmp = SelectObject(dc, color_bmp);

    // Distinct high-contrast pill background so both light and dark taskbars show clear state.
    let bg_color = if mode.is_english() {
        rgb_to_colorref(0x3B, 0x42, 0x52)
    } else {
        rgb_to_colorref(0x1B, 0x5E, 0xA8)
    };
    let bg_brush = CreateSolidBrush(bg_color);
    let mut rc = RECT {
        left: 0,
        top: 0,
        right: w,
        bottom: h,
    };
    if !bg_brush.is_null() {
        FillRect(dc, &rc, bg_brush);
        DeleteObject(bg_brush);
    }

    let font_name: Vec<u16> = if mode.is_english() {
        "Segoe UI\0".encode_utf16().collect()
    } else {
        "Nirmala UI\0".encode_utf16().collect()
    };
    let font_height = -((h * 68) / 100).max(10);
    let font = CreateFontW(
        font_height,
        0,
        0,
        0,
        FW_BOLD as i32,
        0,
        0,
        0,
        u32::from(DEFAULT_CHARSET),
        u32::from(OUT_DEFAULT_PRECIS),
        u32::from(CLIP_DEFAULT_PRECIS),
        u32::from(CLEARTYPE_QUALITY),
        u32::from(VARIABLE_PITCH),
        font_name.as_ptr(),
    );
    let old_font = if !font.is_null() {
        SelectObject(dc, font)
    } else {
        ptr::null_mut()
    };

    SetBkMode(dc, TRANSPARENT as i32);
    SetTextColor(dc, rgb_to_colorref(0xFF, 0xFF, 0xFF));

    let label: Vec<u16> = if mode.is_english() {
        "EN".encode_utf16().collect()
    } else {
        "\u{0928}\u{0947}".encode_utf16().collect()
    };
    DrawTextW(
        dc,
        label.as_ptr(),
        label.len() as i32,
        &mut rc,
        DT_CENTER | DT_VCENTER | DT_SINGLELINE | DT_NOPREFIX,
    );

    // Ensure opaque alpha across all pixels of the 32-bit DIB.
    if !bits.is_null() {
        let pixel_count = (w as usize).saturating_mul(h as usize);
        let pixels = std::slice::from_raw_parts_mut(bits.cast::<u32>(), pixel_count);
        for px in pixels {
            *px |= 0xFF00_0000;
        }
    }

    if !old_font.is_null() {
        SelectObject(dc, old_font);
    }
    if !font.is_null() {
        DeleteObject(font);
    }
    SelectObject(dc, old_bmp);
    DeleteDC(dc);

    let mask_bmp = CreateBitmap(w, h, 1, 1, ptr::null());
    if mask_bmp.is_null() {
        DeleteObject(color_bmp);
        return ptr::null_mut();
    }

    let ii = ICONINFO {
        fIcon: 1,
        xHotspot: 0,
        yHotspot: 0,
        hbmMask: mask_bmp,
        hbmColor: color_bmp,
    };
    let hicon = CreateIconIndirect(&ii);
    DeleteObject(color_bmp);
    DeleteObject(mask_bmp);
    hicon
}
