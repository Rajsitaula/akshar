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

//! Main TSF Text Input Processor COM object (`AksharTip`) for `akshar_tsf.dll`.
//!
//! Implements:
//! - `ITfTextInputProcessor` / `ITfTextInputProcessorEx`
//! - `ITfKeyEventSink`
//! - `ITfThreadMgrEventSink`
//! - `ITfTextEditSink`
//! - `ITfCompositionSink`
//! - `ITfCompartmentEventSink`
//! - `ITfDisplayAttributeProvider`
//!
//! Design invariants:
//! - Never holds a `RefCell` borrow across any outbound COM call so re-entrant
//!   TSF callbacks cannot alias or fail.
//! - Uses abort-free code paths plus `com_boundary` at every COM vtable method.
//! - Fails open immediately when elevated, in protected/secure/read-only fields,
//!   or when `akshar-win-host.exe` is slow/unreachable/restarting.

use std::cell::{Cell, RefCell};
use std::ffi::c_void;
use std::mem::offset_of;
use std::ptr;
use std::rc::Rc;
use std::sync::atomic::{AtomicU32, Ordering};

use akshar_win_proto::{
    ProtoAction, ProtoCandidateList, ProtoFocusContext, ProtoHostCapabilities, ProtoKeyEvent,
    ProtoKeyPhase, ProtoPhysicalKey, ProtoShortcut, ProtoTypingMode, Request, Response,
    SessionSnapshot, GUID_DISPLAY_ATTR_CONVERTED, GUID_DISPLAY_ATTR_INPUT,
    GUID_PRESERVEDKEY_TOGGLE,
};
use windows_sys::core::{BOOL, GUID, HRESULT};
use windows_sys::Win32::Foundation::{
    E_FAIL, E_INVALIDARG, E_NOINTERFACE, E_POINTER, HMODULE, HWND, LPARAM, RECT, S_OK, WPARAM,
};
use windows_sys::Win32::System::Com::{CoCreateInstance, CoTaskMemFree, CLSCTX_INPROC_SERVER};
use windows_sys::Win32::System::Variant::{VariantClear, VariantInit, VARIANT, VT_UNKNOWN};
use windows_sys::Win32::UI::Input::KeyboardAndMouse::{
    GetKeyboardLayout, GetKeyboardState, MapVirtualKeyExW, ToUnicodeEx, MAPVK_VSC_TO_VK,
};
use windows_sys::Win32::UI::TextServices::{
    CLSID_TF_CategoryMgr, InputScope, GUID_COMPARTMENT_KEYBOARD_DISABLED,
    GUID_COMPARTMENT_KEYBOARD_INPUTMODE_CONVERSION, GUID_COMPARTMENT_KEYBOARD_OPENCLOSE,
    GUID_PROP_ATTRIBUTE, GUID_PROP_INPUTSCOPE, TF_AE_NONE, TF_ANCHOR_END, TF_ANCHOR_START,
    TF_CONVERSIONMODE_ALPHANUMERIC, TF_CONVERSIONMODE_NATIVE, TF_CONVERSIONMODE_ROMAN,
    TF_DEFAULT_SELECTION, TF_ES_ASYNCDONTCARE, TF_ES_READ, TF_ES_READWRITE, TF_ES_SYNC,
    TF_E_NOLAYOUT, TF_E_SYNCHRONOUS, TF_IAS_QUERYONLY, TF_INVALID_COOKIE, TF_PRESERVEDKEY,
    TF_SELECTION, TF_SELECTIONSTYLE, TS_E_NOLAYOUT, TS_STATUS,
};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    GetClassNameW, GetMessageExtraInfo, GetWindowLongW, GetWindowRect, GWL_STYLE,
};

use crate::candidate_layout::PixelRect;
use crate::edit::{
    plan_edit_ops, verify_delete_target, verify_owned_range, CompositionTracker, EditOp,
};
use crate::field::{classify_field, FieldDecision, FieldProbe};
use crate::keymap::{
    build_key_event, is_injected_or_packet_key, is_nepali_hkl, physical_to_scancode,
    shortcut_to_preserved_key, WinKeyLParam, TO_UNICODE_NO_STATE_CHANGE, VK_LCONTROL, VK_RMENU,
};
use crate::pipe_state::CachedKeyDecision;
use crate::win::candidate_ui::{AksharCandidateUiElement, CandidateWindow, UiBehaviorAction};
use crate::win::com::{
    com_add_ref, com_query_interface, com_release, guid_eq, make_variant_i4, to_win_guid,
    variant_as_i4, ITfCategoryMgr, ITfCompartment, ITfCompartmentEventSinkVtbl, ITfCompartmentMgr,
    ITfComposition, ITfCompositionSinkVtbl, ITfContext, ITfContextComposition, ITfContextView,
    ITfDisplayAttributeProviderVtbl, ITfDocumentMgr, ITfEditRecord, ITfEditSession,
    ITfEditSessionVtbl, ITfInputScope, ITfInsertAtSelection, ITfKeyEventSinkVtbl, ITfKeystrokeMgr,
    ITfLangBarItemMgr, ITfProperty, ITfRange, ITfReadOnlyProperty, ITfSource, ITfTextEditSinkVtbl,
    ITfTextInputProcessorExVtbl, ITfThreadMgr, ITfThreadMgrEventSinkVtbl, ITfUIElementMgr,
    IUnknownVtbl, TfClientId, TfEditCookie, TfGuidAtom, IID_ITF_CATEGORY_MGR,
    IID_ITF_COMPARTMENT_EVENT_SINK, IID_ITF_COMPARTMENT_MGR, IID_ITF_COMPOSITION_SINK,
    IID_ITF_CONTEXT_COMPOSITION, IID_ITF_DISPLAY_ATTRIBUTE_PROVIDER, IID_ITF_EDIT_SESSION,
    IID_ITF_INPUT_SCOPE, IID_ITF_INSERT_AT_SELECTION, IID_ITF_KEYSTROKE_MGR,
    IID_ITF_KEY_EVENT_SINK, IID_ITF_LANGBAR_ITEM_MGR, IID_ITF_SOURCE, IID_ITF_TEXT_EDIT_SINK,
    IID_ITF_TEXT_INPUT_PROCESSOR, IID_ITF_TEXT_INPUT_PROCESSOR_EX, IID_ITF_THREAD_MGR_EVENT_SINK,
    IID_ITF_UI_ELEMENT_MGR, IID_IUNKNOWN,
};
use crate::win::display_attr::{AksharDisplayAttrEnum, AksharDisplayAttrInfo};
use crate::win::exports::{module_add_ref, module_release};
use crate::win::langbar::{AksharLangBarButton, LangBarAction};
use crate::win::pipe_client::WinPipeClient;
use crate::win::{com_boundary, com_u32_boundary};

const MAX_BEFORE_CARET_UTF16: i32 = 128;
const MAX_AFTER_CARET_UTF16: i32 = 16;

#[derive(Debug, Clone, Default)]
struct ProbedContext {
    input_scopes: Vec<i32>,
    status_dynamic_flags: u32,
    window_style: u32,
    window_class: String,
    hwnd: HwndHolder,
    supports_read_replace: bool,
}

#[derive(Debug, Clone, Copy)]
struct HwndHolder(HWND);

impl Default for HwndHolder {
    fn default() -> Self {
        Self(ptr::null_mut())
    }
}

#[derive(Debug, Default, Clone)]
struct SurroundingText {
    before: Option<String>,
    after: Option<String>,
}

#[derive(Debug, Clone, Copy, Default)]
struct AnchorGeometry {
    owner: HwndHolder,
    text_ext: Option<PixelRect>,
    window_fallback: Option<PixelRect>,
}

struct CompartmentSlot {
    compartment: *mut ITfCompartment,
    sink_cookie: u32,
}

impl Default for CompartmentSlot {
    fn default() -> Self {
        Self {
            compartment: ptr::null_mut(),
            sink_cookie: TF_INVALID_COOKIE,
        }
    }
}

struct TipInner {
    thread_mgr: *mut ITfThreadMgr,
    ui_element_mgr: *mut ITfUIElementMgr,
    client_id: TfClientId,
    activation_flags: u32,
    thread_mgr_sink_cookie: u32,

    // Active document / context state
    focused_doc: *mut ITfDocumentMgr,
    focused_ctx: *mut ITfContext,
    focused_ctx_id: u64,
    text_edit_sink_cookie: u32,
    active_composition: *mut ITfComposition,
    composition_tracker: CompositionTracker,
    field_decision: FieldDecision,
    context_hwnd: HWND,

    // Compartments
    comp_openclose: CompartmentSlot,
    comp_conversion: CompartmentSlot,
    comp_disabled: CompartmentSlot,
    compartment_open: bool,
    compartment_disabled: bool,
    updating_compartments: bool,

    // Display attributes & preserved key
    display_attr_input_atom: TfGuidAtom,
    display_attr_converted_atom: TfGuidAtom,
    preserved_key: Option<TF_PRESERVEDKEY>,
    preserved_shortcut: Option<ProtoShortcut>,

    // UI & language bar
    langbar_btn: *mut AksharLangBarButton,
    candidate_win: CandidateWindow,
    ui_element: *mut AksharCandidateUiElement,
    ui_element_active: bool,
    ui_element_id: u32,
    app_renders_ui: bool,
    last_candidates: Option<ProtoCandidateList>,

    // Pipe client to akshar-win-host.exe
    pipe: WinPipeClient,
}

/// Primary TSF COM Text Input Processor object.
#[repr(C)]
pub struct AksharTip {
    vtbl_tip: *const ITfTextInputProcessorExVtbl,
    vtbl_key: *const ITfKeyEventSinkVtbl,
    vtbl_thread_sink: *const ITfThreadMgrEventSinkVtbl,
    vtbl_text_edit_sink: *const ITfTextEditSinkVtbl,
    vtbl_comp_sink: *const ITfCompositionSinkVtbl,
    vtbl_compart_sink: *const ITfCompartmentEventSinkVtbl,
    vtbl_disp_attr: *const ITfDisplayAttributeProviderVtbl,
    ref_count: AtomicU32,
    in_our_edit_session: Cell<bool>,
    inner: RefCell<TipInner>,
}

static TIP_VTBL: ITfTextInputProcessorExVtbl = ITfTextInputProcessorExVtbl {
    base: IUnknownVtbl {
        QueryInterface: tip_qi,
        AddRef: tip_add_ref,
        Release: tip_release,
    },
    Activate: tip_activate,
    Deactivate: tip_deactivate,
    ActivateEx: tip_activate_ex,
};

static KEY_SINK_VTBL: ITfKeyEventSinkVtbl = ITfKeyEventSinkVtbl {
    base: IUnknownVtbl {
        QueryInterface: key_qi,
        AddRef: key_add_ref,
        Release: key_release,
    },
    OnSetFocus: key_on_set_focus,
    OnTestKeyDown: key_on_test_key_down,
    OnTestKeyUp: key_on_test_key_up,
    OnKeyDown: key_on_key_down,
    OnKeyUp: key_on_key_up,
    OnPreservedKey: key_on_preserved_key,
};

static THREAD_SINK_VTBL: ITfThreadMgrEventSinkVtbl = ITfThreadMgrEventSinkVtbl {
    base: IUnknownVtbl {
        QueryInterface: thread_qi,
        AddRef: thread_add_ref,
        Release: thread_release,
    },
    OnInitDocumentMgr: thread_on_init_doc_mgr,
    OnUninitDocumentMgr: thread_on_uninit_doc_mgr,
    OnSetFocus: thread_on_set_focus,
    OnPushContext: thread_on_push_context,
    OnPopContext: thread_on_pop_context,
};

static TEXT_EDIT_SINK_VTBL: ITfTextEditSinkVtbl = ITfTextEditSinkVtbl {
    base: IUnknownVtbl {
        QueryInterface: edit_sink_qi,
        AddRef: edit_sink_add_ref,
        Release: edit_sink_release,
    },
    OnEndEdit: edit_sink_on_end_edit,
};

static COMP_SINK_VTBL: ITfCompositionSinkVtbl = ITfCompositionSinkVtbl {
    base: IUnknownVtbl {
        QueryInterface: comp_sink_qi,
        AddRef: comp_sink_add_ref,
        Release: comp_sink_release,
    },
    OnCompositionTerminated: comp_sink_on_terminated,
};

static COMPART_SINK_VTBL: ITfCompartmentEventSinkVtbl = ITfCompartmentEventSinkVtbl {
    base: IUnknownVtbl {
        QueryInterface: compart_sink_qi,
        AddRef: compart_sink_add_ref,
        Release: compart_sink_release,
    },
    OnChange: compart_sink_on_change,
};

static DISP_ATTR_VTBL: ITfDisplayAttributeProviderVtbl = ITfDisplayAttributeProviderVtbl {
    base: IUnknownVtbl {
        QueryInterface: disp_qi,
        AddRef: disp_add_ref,
        Release: disp_release,
    },
    EnumDisplayAttributeInfo: disp_enum_info,
    GetDisplayAttributeInfo: disp_get_info,
};

impl AksharTip {
    /// Allocates a new `AksharTip` COM object with refcount 1.
    pub fn create(dll_module: HMODULE) -> *mut Self {
        module_add_ref();
        let pipe = WinPipeClient::new(dll_module);
        let initial_elevated = pipe.is_elevated();

        let boxed = Box::new(Self {
            vtbl_tip: &TIP_VTBL,
            vtbl_key: &KEY_SINK_VTBL,
            vtbl_thread_sink: &THREAD_SINK_VTBL,
            vtbl_text_edit_sink: &TEXT_EDIT_SINK_VTBL,
            vtbl_comp_sink: &COMP_SINK_VTBL,
            vtbl_compart_sink: &COMPART_SINK_VTBL,
            vtbl_disp_attr: &DISP_ATTR_VTBL,
            ref_count: AtomicU32::new(1),
            in_our_edit_session: Cell::new(false),
            inner: RefCell::new(TipInner {
                thread_mgr: ptr::null_mut(),
                ui_element_mgr: ptr::null_mut(),
                client_id: 0,
                activation_flags: 0,
                thread_mgr_sink_cookie: TF_INVALID_COOKIE,
                focused_doc: ptr::null_mut(),
                focused_ctx: ptr::null_mut(),
                focused_ctx_id: 0,
                text_edit_sink_cookie: TF_INVALID_COOKIE,
                active_composition: ptr::null_mut(),
                composition_tracker: CompositionTracker::default(),
                field_decision: FieldDecision {
                    field_kind: akshar_win_proto::ProtoFieldKind::Text,
                    private_session: initial_elevated,
                    force_passthrough: initial_elevated,
                    ui_less_requested: false,
                },
                context_hwnd: ptr::null_mut(),
                comp_openclose: CompartmentSlot::default(),
                comp_conversion: CompartmentSlot::default(),
                comp_disabled: CompartmentSlot::default(),
                compartment_open: true,
                compartment_disabled: false,
                updating_compartments: false,
                display_attr_input_atom: 0,
                display_attr_converted_atom: 0,
                preserved_key: None,
                preserved_shortcut: None,
                langbar_btn: ptr::null_mut(),
                candidate_win: CandidateWindow::new(
                    dll_module,
                    on_candidate_window_click,
                    ptr::null_mut(),
                ),
                ui_element: ptr::null_mut(),
                ui_element_active: false,
                ui_element_id: 0,
                app_renders_ui: false,
                last_candidates: None,
                pipe,
            }),
        });
        let raw = Box::into_raw(boxed);
        // Wire self pointer into candidate window now that `raw` has a fixed heap address.
        unsafe {
            if let Ok(mut inner) = (*raw).inner.try_borrow_mut() {
                inner.candidate_win = CandidateWindow::new(
                    dll_module,
                    on_candidate_window_click,
                    raw.cast::<c_void>(),
                );
            }
        }
        raw
    }

    unsafe fn from_key_ptr(p: *mut c_void) -> *mut Self {
        (p.cast::<u8>())
            .sub(offset_of!(Self, vtbl_key))
            .cast::<Self>()
    }
    unsafe fn from_thread_ptr(p: *mut c_void) -> *mut Self {
        (p.cast::<u8>())
            .sub(offset_of!(Self, vtbl_thread_sink))
            .cast::<Self>()
    }
    unsafe fn from_edit_sink_ptr(p: *mut c_void) -> *mut Self {
        (p.cast::<u8>())
            .sub(offset_of!(Self, vtbl_text_edit_sink))
            .cast::<Self>()
    }
    unsafe fn from_comp_sink_ptr(p: *mut c_void) -> *mut Self {
        (p.cast::<u8>())
            .sub(offset_of!(Self, vtbl_comp_sink))
            .cast::<Self>()
    }
    unsafe fn from_compart_sink_ptr(p: *mut c_void) -> *mut Self {
        (p.cast::<u8>())
            .sub(offset_of!(Self, vtbl_compart_sink))
            .cast::<Self>()
    }
    unsafe fn from_disp_ptr(p: *mut c_void) -> *mut Self {
        (p.cast::<u8>())
            .sub(offset_of!(Self, vtbl_disp_attr))
            .cast::<Self>()
    }

    unsafe fn interface_ptr(&self, offset: usize) -> *mut c_void {
        (self as *const Self as *mut u8)
            .add(offset)
            .cast::<c_void>()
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
        let ptr_opt = if guid_eq(iid, &IID_IUNKNOWN)
            || guid_eq(iid, &IID_ITF_TEXT_INPUT_PROCESSOR)
            || guid_eq(iid, &IID_ITF_TEXT_INPUT_PROCESSOR_EX)
        {
            Some(self.interface_ptr(offset_of!(Self, vtbl_tip)))
        } else if guid_eq(iid, &IID_ITF_KEY_EVENT_SINK) {
            Some(self.interface_ptr(offset_of!(Self, vtbl_key)))
        } else if guid_eq(iid, &IID_ITF_THREAD_MGR_EVENT_SINK) {
            Some(self.interface_ptr(offset_of!(Self, vtbl_thread_sink)))
        } else if guid_eq(iid, &IID_ITF_TEXT_EDIT_SINK) {
            Some(self.interface_ptr(offset_of!(Self, vtbl_text_edit_sink)))
        } else if guid_eq(iid, &IID_ITF_COMPOSITION_SINK) {
            Some(self.interface_ptr(offset_of!(Self, vtbl_comp_sink)))
        } else if guid_eq(iid, &IID_ITF_COMPARTMENT_EVENT_SINK) {
            Some(self.interface_ptr(offset_of!(Self, vtbl_compart_sink)))
        } else if guid_eq(iid, &IID_ITF_DISPLAY_ATTRIBUTE_PROVIDER) {
            Some(self.interface_ptr(offset_of!(Self, vtbl_disp_attr)))
        } else {
            None
        };

        match ptr_opt {
            Some(iface) => {
                self.ref_count.fetch_add(1, Ordering::Relaxed);
                *ppv = iface;
                S_OK
            }
            None => E_NOINTERFACE,
        }
    }

    fn add_ref_impl(&self) -> u32 {
        self.ref_count.fetch_add(1, Ordering::Relaxed) + 1
    }

    unsafe fn release_impl(this: *mut Self) -> u32 {
        let prev = (*this).ref_count.fetch_sub(1, Ordering::AcqRel);
        if prev == 1 {
            (*this).deactivate_impl();
            drop(Box::from_raw(this));
            module_release();
            0
        } else {
            prev.saturating_sub(1)
        }
    }

    unsafe fn activate_ex_impl(
        &self,
        ptim: *mut ITfThreadMgr,
        tid: TfClientId,
        dw_flags: u32,
    ) -> HRESULT {
        if ptim.is_null() {
            return E_INVALIDARG;
        }

        // Clean any prior activation first.
        self.deactivate_impl();

        com_add_ref(ptim);
        let ui_mgr =
            com_query_interface::<ITfThreadMgr, ITfUIElementMgr>(ptim, &IID_ITF_UI_ELEMENT_MGR)
                .unwrap_or(ptr::null_mut());

        // Advise ITfThreadMgrEventSink.
        let mut tm_cookie = TF_INVALID_COOKIE;
        if let Some(src) = com_query_interface::<ITfThreadMgr, ITfSource>(ptim, &IID_ITF_SOURCE) {
            let sink_ptr = self.interface_ptr(offset_of!(Self, vtbl_thread_sink));
            let hr = ((*(*src).lpVtbl).AdviseSink)(
                src,
                &IID_ITF_THREAD_MGR_EVENT_SINK,
                sink_ptr,
                &mut tm_cookie,
            );
            com_release(src);
            if hr < 0 {
                tm_cookie = TF_INVALID_COOKIE;
            }
        }

        // Advise ITfKeyEventSink on ITfKeystrokeMgr.
        let ks_mgr =
            com_query_interface::<ITfThreadMgr, ITfKeystrokeMgr>(ptim, &IID_ITF_KEYSTROKE_MGR);
        if let Some(ks) = ks_mgr {
            let key_ptr = self.interface_ptr(offset_of!(Self, vtbl_key));
            let _ = ((*(*ks).lpVtbl).AdviseKeyEventSink)(ks, tid, key_ptr, 1);
            com_release(ks);
        }

        // Register display attribute GUID atoms.
        let (input_atom, conv_atom) = register_display_attribute_atoms();

        // Store activation state before compartments/langbar/focus so re-entrant callbacks see valid state.
        let self_raw = self as *const Self as *mut Self;
        let langbar_btn = AksharLangBarButton::create(
            ProtoTypingMode::RomanizedMixed,
            true,
            on_langbar_action,
            self_raw.cast::<c_void>(),
        );
        let ui_elem =
            AksharCandidateUiElement::create(on_ui_behavior_action, self_raw.cast::<c_void>());

        let initial_shortcut = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                com_release(langbar_btn);
                com_release(ui_elem);
                com_release(ui_mgr);
                com_release(ptim);
                return E_FAIL;
            };
            inner.thread_mgr = ptim;
            inner.ui_element_mgr = ui_mgr;
            inner.client_id = tid;
            inner.activation_flags = dw_flags;
            inner.thread_mgr_sink_cookie = tm_cookie;
            inner.display_attr_input_atom = input_atom;
            inner.display_attr_converted_atom = conv_atom;
            inner.langbar_btn = langbar_btn;
            inner.ui_element = ui_elem;
            inner.pipe.state.last_snapshot.mode_switch_shortcut
        };

        // Add language bar item.
        if let Some(lbm) =
            com_query_interface::<ITfThreadMgr, ITfLangBarItemMgr>(ptim, &IID_ITF_LANGBAR_ITEM_MGR)
        {
            let _ = ((*(*lbm).lpVtbl).AddItem)(lbm, langbar_btn.cast::<c_void>());
            com_release(lbm);
        }

        // Set up TSF compartments.
        self.init_compartments(ptim, tid);

        // Preserve default shortcut (Alt+` on physical scan code 0x29).
        self.sync_preserved_key(initial_shortcut);

        // Attach to any already-focused document manager.
        let mut focus_dm: *mut ITfDocumentMgr = ptr::null_mut();
        if ((*(*ptim).lpVtbl).GetFocus)(ptim, &mut focus_dm) >= 0 && !focus_dm.is_null() {
            self.handle_focus_change(focus_dm);
            com_release(focus_dm);
        }

        S_OK
    }

    unsafe fn deactivate_impl(&self) {
        self.hide_candidates_all();
        self.clear_focus_context(true);

        // Unpreserve shortcut & unadvise key/thread sinks while taking ownership of pointers.
        let (
            tm,
            ui_mgr,
            tid,
            tm_cookie,
            preserved,
            langbar,
            ui_elem,
            comp_open,
            comp_conv,
            comp_dis,
        ) = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            inner.candidate_win.destroy();
            inner.pipe.disconnect();
            (
                std::mem::replace(&mut inner.thread_mgr, ptr::null_mut()),
                std::mem::replace(&mut inner.ui_element_mgr, ptr::null_mut()),
                inner.client_id,
                std::mem::replace(&mut inner.thread_mgr_sink_cookie, TF_INVALID_COOKIE),
                inner.preserved_key.take(),
                std::mem::replace(&mut inner.langbar_btn, ptr::null_mut()),
                std::mem::replace(&mut inner.ui_element, ptr::null_mut()),
                std::mem::take(&mut inner.comp_openclose),
                std::mem::take(&mut inner.comp_conversion),
                std::mem::take(&mut inner.comp_disabled),
            )
        };

        if !langbar.is_null() {
            (*langbar).detach();
            if !tm.is_null() {
                if let Some(lbm) = com_query_interface::<ITfThreadMgr, ITfLangBarItemMgr>(
                    tm,
                    &IID_ITF_LANGBAR_ITEM_MGR,
                ) {
                    let _ = ((*(*lbm).lpVtbl).RemoveItem)(lbm, langbar.cast::<c_void>());
                    com_release(lbm);
                }
            }
            com_release(langbar);
        }

        if !ui_elem.is_null() {
            (*ui_elem).detach();
            com_release(ui_elem);
        }

        unadvise_compartment(comp_open);
        unadvise_compartment(comp_conv);
        unadvise_compartment(comp_dis);

        if !tm.is_null() {
            if let Some(ks) =
                com_query_interface::<ITfThreadMgr, ITfKeystrokeMgr>(tm, &IID_ITF_KEYSTROKE_MGR)
            {
                if let Some(pk) = preserved {
                    let g = to_win_guid(GUID_PRESERVEDKEY_TOGGLE);
                    let _ = ((*(*ks).lpVtbl).UnpreserveKey)(ks, &g, &pk);
                }
                let _ = ((*(*ks).lpVtbl).UnadviseKeyEventSink)(ks, tid);
                com_release(ks);
            }
            if tm_cookie != TF_INVALID_COOKIE {
                if let Some(src) =
                    com_query_interface::<ITfThreadMgr, ITfSource>(tm, &IID_ITF_SOURCE)
                {
                    let _ = ((*(*src).lpVtbl).UnadviseSink)(src, tm_cookie);
                    com_release(src);
                }
            }
            com_release(tm);
        }

        if !ui_mgr.is_null() {
            com_release(ui_mgr);
        }
    }

    unsafe fn init_compartments(&self, tm: *mut ITfThreadMgr, tid: TfClientId) {
        let Some(cm) =
            com_query_interface::<ITfThreadMgr, ITfCompartmentMgr>(tm, &IID_ITF_COMPARTMENT_MGR)
        else {
            return;
        };
        let sink_ptr = self.interface_ptr(offset_of!(Self, vtbl_compart_sink));

        let open_slot = advise_compartment(cm, &GUID_COMPARTMENT_KEYBOARD_OPENCLOSE, sink_ptr);
        let conv_slot = advise_compartment(
            cm,
            &GUID_COMPARTMENT_KEYBOARD_INPUTMODE_CONVERSION,
            sink_ptr,
        );
        let dis_slot = advise_compartment(cm, &GUID_COMPARTMENT_KEYBOARD_DISABLED, sink_ptr);
        com_release(cm);

        // Initialize compartments to Open + Nepali Romanized mode (unless elevated).
        let (is_elevated, mode) = match self.inner.try_borrow_mut() {
            Ok(mut inner) => {
                inner.comp_openclose = open_slot;
                inner.comp_conversion = conv_slot;
                inner.comp_disabled = dis_slot;
                (
                    inner.pipe.is_elevated(),
                    inner.pipe.state.last_snapshot.active_mode,
                )
            }
            Err(_) => {
                unadvise_compartment(open_slot);
                unadvise_compartment(conv_slot);
                unadvise_compartment(dis_slot);
                return;
            }
        };

        if !is_elevated {
            self.write_mode_compartments(tid, mode);
        }
    }

    unsafe fn write_mode_compartments(&self, tid: TfClientId, mode: ProtoTypingMode) {
        let (c_open, c_conv) = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            if inner.updating_compartments {
                return;
            }
            inner.updating_compartments = true;
            let o = inner.comp_openclose.compartment;
            let c = inner.comp_conversion.compartment;
            com_add_ref(o);
            com_add_ref(c);
            (o, c)
        };

        if !c_open.is_null() {
            let mut v = make_variant_i4(1);
            let _ = ((*(*c_open).lpVtbl).SetValue)(c_open, tid, &v);
            VariantClear(&mut v);
            com_release(c_open);
        }
        if !c_conv.is_null() {
            let conv_val = if mode.is_english() {
                TF_CONVERSIONMODE_ALPHANUMERIC as i32
            } else {
                (TF_CONVERSIONMODE_NATIVE | TF_CONVERSIONMODE_ROMAN) as i32
            };
            let mut v = make_variant_i4(conv_val);
            let _ = ((*(*c_conv).lpVtbl).SetValue)(c_conv, tid, &v);
            VariantClear(&mut v);
            com_release(c_conv);
        }

        if let Ok(mut inner) = self.inner.try_borrow_mut() {
            inner.updating_compartments = false;
        }
    }

    unsafe fn sync_preserved_key(&self, wanted: Option<ProtoShortcut>) {
        let (tm, tid, old_pk, old_shortcut) = {
            let Ok(inner) = self.inner.try_borrow() else {
                return;
            };
            if inner.preserved_shortcut == wanted
                && inner.preserved_key.is_some() == wanted.is_some()
            {
                return;
            }
            let tm = inner.thread_mgr;
            com_add_ref(tm);
            (
                tm,
                inner.client_id,
                inner.preserved_key,
                inner.preserved_shortcut,
            )
        };
        if tm.is_null() {
            return;
        }

        let Some(ks) =
            com_query_interface::<ITfThreadMgr, ITfKeystrokeMgr>(tm, &IID_ITF_KEYSTROKE_MGR)
        else {
            com_release(tm);
            return;
        };

        let guid = to_win_guid(GUID_PRESERVEDKEY_TOGGLE);
        if let Some(prev) = old_pk {
            let _ = ((*(*ks).lpVtbl).UnpreserveKey)(ks, &guid, &prev);
        }

        let new_pk = if let Some(sc) = wanted {
            let hkl = GetKeyboardLayout(0);
            let mapped_vk = physical_to_scancode(sc.key)
                .map(|scan| MapVirtualKeyExW(scan, MAPVK_VSC_TO_VK, hkl))
                .unwrap_or(0);
            let (vkey, mods) = shortcut_to_preserved_key(sc, mapped_vk);
            let pk = TF_PRESERVEDKEY {
                uVKey: vkey,
                uModifiers: mods,
            };
            let desc: Vec<u16> = "Akshar Toggle Nepali/English".encode_utf16().collect();
            let hr = ((*(*ks).lpVtbl).PreserveKey)(
                ks,
                tid,
                &guid,
                &pk,
                desc.as_ptr(),
                desc.len() as u32,
            );
            if hr >= 0 {
                Some(pk)
            } else {
                None
            }
        } else {
            None
        };

        com_release(ks);
        com_release(tm);

        if let Ok(mut inner) = self.inner.try_borrow_mut() {
            inner.preserved_key = new_pk;
            inner.preserved_shortcut = if new_pk.is_some() || wanted.is_none() {
                wanted
            } else {
                old_shortcut
            };
        }
    }

    unsafe fn clear_focus_context(&self, send_focus_out: bool) {
        self.hide_candidates_all();

        let (old_doc, old_ctx, old_cookie, old_comp, old_ctx_id, should_notify) = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            inner.pipe.state.clear_cached_decision();
            let notify = send_focus_out
                && inner.focused_ctx_id != 0
                && !inner.field_decision.force_passthrough;
            let ctx_id = inner.focused_ctx_id;
            inner.focused_ctx_id = 0;
            inner.context_hwnd = ptr::null_mut();
            inner.composition_tracker.reset();
            (
                std::mem::replace(&mut inner.focused_doc, ptr::null_mut()),
                std::mem::replace(&mut inner.focused_ctx, ptr::null_mut()),
                std::mem::replace(&mut inner.text_edit_sink_cookie, TF_INVALID_COOKIE),
                std::mem::replace(&mut inner.active_composition, ptr::null_mut()),
                ctx_id,
                notify,
            )
        };

        if should_notify {
            if let Ok(mut inner) = self.inner.try_borrow_mut() {
                let _ = inner.pipe.call(Request::FocusOut {
                    context_id: old_ctx_id,
                });
            }
        }

        if !old_ctx.is_null() && old_cookie != TF_INVALID_COOKIE {
            if let Some(src) =
                com_query_interface::<ITfContext, ITfSource>(old_ctx, &IID_ITF_SOURCE)
            {
                let _ = ((*(*src).lpVtbl).UnadviseSink)(src, old_cookie);
                com_release(src);
            }
        }
        com_release(old_comp);
        com_release(old_ctx);
        com_release(old_doc);
    }

    unsafe fn handle_focus_change(&self, pdim: *mut ITfDocumentMgr) {
        self.clear_focus_context(true);

        if pdim.is_null() {
            return;
        }
        let mut ctx: *mut ITfContext = ptr::null_mut();
        if ((*(*pdim).lpVtbl).GetTop)(pdim, &mut ctx) < 0 || ctx.is_null() {
            return;
        }

        // Advise ITfTextEditSink on the focused context.
        let mut edit_cookie = TF_INVALID_COOKIE;
        if let Some(src) = com_query_interface::<ITfContext, ITfSource>(ctx, &IID_ITF_SOURCE) {
            let sink_ptr = self.interface_ptr(offset_of!(Self, vtbl_text_edit_sink));
            if ((*(*src).lpVtbl).AdviseSink)(
                src,
                &IID_ITF_TEXT_EDIT_SINK,
                sink_ptr,
                &mut edit_cookie,
            ) < 0
            {
                edit_cookie = TF_INVALID_COOKIE;
            }
            com_release(src);
        }

        let ctx_id = (ctx as usize) as u64;
        let (tid, activation_flags, is_elevated, process_name, ui_elem) = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                com_release(ctx);
                return;
            };
            com_add_ref(pdim);
            inner.focused_doc = pdim;
            inner.focused_ctx = ctx;
            inner.focused_ctx_id = ctx_id;
            inner.text_edit_sink_cookie = edit_cookie;
            let ui_elem = inner.ui_element;
            com_add_ref(ui_elem);
            (
                inner.client_id,
                inner.activation_flags,
                inner.pipe.is_elevated(),
                inner.pipe.process_name().to_string(),
                ui_elem,
            )
        };

        if !ui_elem.is_null() {
            (*ui_elem).set_document_mgr(pdim);
            com_release(ui_elem);
        }

        // Probe field security / InputScope / read-replace capabilities via a read-only edit session.
        let probed = self.run_probe_edit_session(ctx, tid).unwrap_or_default();
        let probe = FieldProbe {
            input_scopes: &probed.input_scopes,
            activation_flags,
            status_dynamic_flags: probed.status_dynamic_flags,
            window_style: probed.window_style,
            window_class: &probed.window_class,
            process_name: &process_name,
            is_elevated_process: is_elevated,
        };
        let decision = classify_field(&probe);

        let response = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            inner.field_decision = decision;
            inner.context_hwnd = probed.hwnd.0;
            inner.composition_tracker = CompositionTracker::new(probed.supports_read_replace);

            if decision.force_passthrough {
                None
            } else {
                let focus = ProtoFocusContext {
                    field_kind: decision.field_kind,
                    private_session: decision.private_session,
                    capabilities: ProtoHostCapabilities {
                        can_delete_before_caret: probed.supports_read_replace,
                        tracks_caret_moves: edit_cookie != TF_INVALID_COOKIE,
                    },
                    app_id: process_name,
                };
                inner.pipe.call(Request::FocusIn {
                    context_id: ctx_id,
                    focus,
                })
            }
        };

        if let Some(Response::Actions { actions, snapshot }) = response {
            self.apply_host_actions(ctx, &actions, &snapshot, false);
        }
    }

    unsafe fn run_probe_edit_session(
        &self,
        ctx: *mut ITfContext,
        tid: TfClientId,
    ) -> Option<ProbedContext> {
        let out = Rc::new(RefCell::new(None));
        let job = EditSessionJob::ProbeContext {
            ctx,
            out: Rc::clone(&out),
        };
        com_add_ref(ctx);
        let session = AksharEditSession::create(self as *const Self as *mut Self, job);
        let mut hr_session = E_FAIL;
        let hr = ((*(*ctx).lpVtbl).RequestEditSession)(
            ctx,
            tid,
            session.cast::<ITfEditSession>(),
            TF_ES_SYNC | TF_ES_READ,
            &mut hr_session,
        );
        com_release(session);
        if hr >= 0 && hr_session >= 0 {
            out.borrow_mut().take()
        } else {
            None
        }
    }

    unsafe fn run_read_surrounding_session(
        &self,
        ctx: *mut ITfContext,
        tid: TfClientId,
    ) -> SurroundingText {
        let out = Rc::new(RefCell::new(SurroundingText::default()));
        let job = EditSessionJob::ReadSurrounding {
            ctx,
            out: Rc::clone(&out),
        };
        com_add_ref(ctx);
        let session = AksharEditSession::create(self as *const Self as *mut Self, job);
        let mut hr_session = E_FAIL;
        let _ = ((*(*ctx).lpVtbl).RequestEditSession)(
            ctx,
            tid,
            session.cast::<ITfEditSession>(),
            TF_ES_SYNC | TF_ES_READ,
            &mut hr_session,
        );
        com_release(session);
        let result = out.borrow().clone();
        result
    }

    unsafe fn apply_host_actions(
        &self,
        ctx: *mut ITfContext,
        actions: &[ProtoAction],
        snapshot: &SessionSnapshot,
        allow_async_fallback: bool,
    ) {
        let mut cand_list: Option<ProtoCandidateList> = None;
        let mut hide_candidates = false;
        for act in actions {
            match act {
                ProtoAction::ShowCandidates(l) | ProtoAction::UpdateCandidates(l) => {
                    cand_list = Some(l.clone());
                    hide_candidates = false;
                }
                ProtoAction::HideCandidates => {
                    cand_list = None;
                    hide_candidates = true;
                }
                _ => {}
            }
        }

        let (ops, tid, theme, langbar, shortcut) = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            let ops = plan_edit_ops(actions, &mut inner.composition_tracker);
            let lb = inner.langbar_btn;
            com_add_ref(lb);
            (
                ops,
                inner.client_id,
                snapshot.theme,
                lb,
                snapshot.mode_switch_shortcut,
            )
        };

        let want_geometry = cand_list.is_some();
        let geometry = Rc::new(Cell::new(None));

        if (!ops.is_empty() || want_geometry) && !ctx.is_null() {
            let flags = if allow_async_fallback {
                TF_ES_ASYNCDONTCARE | TF_ES_READWRITE
            } else {
                TF_ES_SYNC | TF_ES_READWRITE
            };
            com_add_ref(ctx);
            let job = EditSessionJob::ApplyEdits {
                ctx,
                ops,
                want_geometry,
                geometry: Rc::clone(&geometry),
            };
            let session = AksharEditSession::create(self as *const Self as *mut Self, job);
            let mut hr_session = E_FAIL;
            let hr = ((*(*ctx).lpVtbl).RequestEditSession)(
                ctx,
                tid,
                session.cast::<ITfEditSession>(),
                flags,
                &mut hr_session,
            );
            // If sync failed with TF_E_SYNCHRONOUS before DoEditSession ever ran,
            // allow async delivery for non-key callbacks (such as mouse clicks).
            if hr == TF_E_SYNCHRONOUS && allow_async_fallback {
                let mut hr2 = E_FAIL;
                let _ = ((*(*ctx).lpVtbl).RequestEditSession)(
                    ctx,
                    tid,
                    session.cast::<ITfEditSession>(),
                    TF_ES_ASYNCDONTCARE | TF_ES_READWRITE,
                    &mut hr2,
                );
            }
            com_release(session);
        }

        // Update candidate popup / UI-less element.
        if let Some(list) = cand_list {
            let geom = geometry.get().unwrap_or_default();
            self.show_or_update_candidates(&list, theme, geom);
        } else if hide_candidates || !snapshot.candidates_visible {
            self.hide_candidates_all();
        }

        // Synchronize language bar button, compartments, and preserved key.
        if !langbar.is_null() {
            (*langbar).update_state(snapshot.active_mode, snapshot.learning_enabled);
            com_release(langbar);
        }
        self.write_mode_compartments(tid, snapshot.active_mode);
        self.sync_preserved_key(shortcut);
    }

    unsafe fn show_or_update_candidates(
        &self,
        list: &ProtoCandidateList,
        theme: akshar_win_proto::ProtoListTheme,
        geom: AnchorGeometry,
    ) {
        if list.rows.is_empty() {
            self.hide_candidates_all();
            return;
        }

        let (ui_mgr, ui_elem, was_active, prev_id, ui_less_flag) = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            inner.last_candidates = Some(list.clone());
            let mgr = inner.ui_element_mgr;
            let elem = inner.ui_element;
            com_add_ref(mgr);
            com_add_ref(elem);
            (
                mgr,
                elem,
                inner.ui_element_active,
                inner.ui_element_id,
                inner.field_decision.ui_less_requested,
            )
        };

        let mut app_renders = ui_less_flag;

        if !ui_elem.is_null() {
            (*ui_elem).update_list(list);
            if !ui_mgr.is_null() {
                if !was_active {
                    let mut b_show: BOOL = 1;
                    let mut id: u32 = 0;
                    if ((*(*ui_mgr).lpVtbl).BeginUIElement)(
                        ui_mgr,
                        ui_elem.cast::<c_void>(),
                        &mut b_show,
                        &mut id,
                    ) >= 0
                    {
                        app_renders = (b_show == 0) || ui_less_flag;
                        if let Ok(mut inner) = self.inner.try_borrow_mut() {
                            inner.ui_element_active = true;
                            inner.ui_element_id = id;
                            inner.app_renders_ui = app_renders;
                        }
                    }
                } else {
                    let _ = ((*(*ui_mgr).lpVtbl).UpdateUIElement)(ui_mgr, prev_id);
                    if let Ok(inner) = self.inner.try_borrow() {
                        app_renders = inner.app_renders_ui || ui_less_flag;
                    }
                }
            }
            com_release(ui_elem);
        }
        com_release(ui_mgr);

        if let Ok(mut inner) = self.inner.try_borrow_mut() {
            if app_renders {
                inner.candidate_win.hide();
            } else {
                let owner = if !geom.owner.0.is_null() {
                    geom.owner.0
                } else {
                    inner.context_hwnd
                };
                inner.candidate_win.show_or_update(
                    owner,
                    list,
                    theme,
                    geom.text_ext,
                    geom.window_fallback,
                );
            }
        }
    }

    unsafe fn hide_candidates_all(&self) {
        let (ui_mgr, ui_elem, was_active, id) = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return;
            };
            inner.candidate_win.hide();
            inner.last_candidates = None;
            let active = inner.ui_element_active;
            inner.ui_element_active = false;
            let id = inner.ui_element_id;
            inner.ui_element_id = 0;
            let mgr = inner.ui_element_mgr;
            let elem = inner.ui_element;
            com_add_ref(mgr);
            com_add_ref(elem);
            (mgr, elem, active, id)
        };

        if was_active && !ui_mgr.is_null() {
            let _ = ((*(*ui_mgr).lpVtbl).EndUIElement)(ui_mgr, id);
        }
        if !ui_elem.is_null() {
            (*ui_elem).hide();
            com_release(ui_elem);
        }
        com_release(ui_mgr);
    }

    unsafe fn handle_test_key(
        &self,
        pic: *mut ITfContext,
        wparam: WPARAM,
        lparam: LPARAM,
        phase: ProtoKeyPhase,
    ) -> bool {
        let vk = (wparam & 0xFFFF) as u32;
        let lp = WinKeyLParam::decode(lparam);
        let extra = GetMessageExtraInfo() as usize;
        if is_injected_or_packet_key(vk, lp.scan_code, extra) {
            return false;
        }

        let (ctx_id, tid, should_skip, mut key_ev) = {
            let Ok(inner) = self.inner.try_borrow() else {
                return false;
            };
            let skip = inner.field_decision.force_passthrough
                || inner.compartment_disabled
                || !inner.compartment_open
                || inner.pipe.is_elevated();
            let cid = if !pic.is_null() {
                (pic as usize) as u64
            } else {
                inner.focused_ctx_id
            };
            (
                cid,
                inner.client_id,
                skip,
                build_win_key_event(vk, lparam, phase),
            )
        };

        if should_skip || ctx_id == 0 {
            return false;
        }

        let resp = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return false;
            };
            inner.pipe.call(Request::TestKey {
                context_id: ctx_id,
                key: key_ev.clone(),
            })
        };

        match resp {
            Some(Response::KeyTest {
                swallow,
                commits_before_passthrough,
                ..
            }) => {
                if !swallow && commits_before_passthrough && phase == ProtoKeyPhase::Press {
                    // Commit active composition before returning FALSE so Enter/Tab/`.` reaches app cleanly.
                    if !pic.is_null() {
                        let sur = self.run_read_surrounding_session(pic, tid);
                        key_ev.text_before_caret = sur.before;
                        key_ev.text_after_caret = sur.after;
                    }
                    let commit_resp = {
                        let Ok(mut inner) = self.inner.try_borrow_mut() else {
                            return false;
                        };
                        inner.pipe.call(Request::ProcessKey {
                            context_id: ctx_id,
                            key: key_ev,
                        })
                    };
                    if let Some(Response::KeyHandled {
                        actions, snapshot, ..
                    }) = commit_resp
                    {
                        self.apply_host_actions(pic, &actions, &snapshot, false);
                    }
                    if let Ok(mut inner) = self.inner.try_borrow_mut() {
                        inner.pipe.state.record_test_decision(CachedKeyDecision {
                            context_id: ctx_id,
                            wparam,
                            lparam,
                            phase,
                            eaten: false,
                            committed_in_test: true,
                        });
                    }
                    false
                } else {
                    if let Ok(mut inner) = self.inner.try_borrow_mut() {
                        inner.pipe.state.record_test_decision(CachedKeyDecision {
                            context_id: ctx_id,
                            wparam,
                            lparam,
                            phase,
                            eaten: swallow,
                            committed_in_test: false,
                        });
                    }
                    swallow
                }
            }
            _ => {
                // Host unavailable / slow / timed out: fail open cleanly.
                self.hide_candidates_all();
                if let Ok(mut inner) = self.inner.try_borrow_mut() {
                    inner.pipe.state.record_test_decision(CachedKeyDecision {
                        context_id: ctx_id,
                        wparam,
                        lparam,
                        phase,
                        eaten: false,
                        committed_in_test: false,
                    });
                }
                false
            }
        }
    }

    unsafe fn handle_real_key(
        &self,
        pic: *mut ITfContext,
        wparam: WPARAM,
        lparam: LPARAM,
        phase: ProtoKeyPhase,
    ) -> bool {
        let vk = (wparam & 0xFFFF) as u32;
        let lp = WinKeyLParam::decode(lparam);
        let extra = GetMessageExtraInfo() as usize;
        if is_injected_or_packet_key(vk, lp.scan_code, extra) {
            return false;
        }

        let (ctx_id, tid, should_skip, cached, need_surrounding) = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return false;
            };
            let skip = inner.field_decision.force_passthrough
                || inner.compartment_disabled
                || !inner.compartment_open
                || inner.pipe.is_elevated();
            let cid = if !pic.is_null() {
                (pic as usize) as u64
            } else {
                inner.focused_ctx_id
            };
            let cached = inner
                .pipe
                .state
                .take_matching_test_decision(cid, wparam, lparam, phase);
            let need_sur = phase == ProtoKeyPhase::Press
                && !skip
                && (inner.composition_tracker.has_active_composition
                    || inner.pipe.state.last_snapshot.is_composing
                    || inner.pipe.state.last_snapshot.has_restore);
            (cid, inner.client_id, skip, cached, need_sur)
        };

        if should_skip || ctx_id == 0 {
            return false;
        }

        if let Some(dec) = cached {
            if dec.committed_in_test || !dec.eaten {
                return false;
            }
        }

        let mut key_ev = build_win_key_event(vk, lparam, phase);
        if need_surrounding && !pic.is_null() {
            let sur = self.run_read_surrounding_session(pic, tid);
            key_ev.text_before_caret = sur.before;
            key_ev.text_after_caret = sur.after;
        }

        let resp = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                return false;
            };
            inner.pipe.call(Request::ProcessKey {
                context_id: ctx_id,
                key: key_ev,
            })
        };

        match resp {
            Some(Response::KeyHandled {
                swallow,
                actions,
                snapshot,
            }) => {
                self.apply_host_actions(pic, &actions, &snapshot, false);
                swallow
            }
            _ => {
                self.hide_candidates_all();
                false
            }
        }
    }

    unsafe fn handle_langbar_action(&self, action: LangBarAction) {
        let (ctx, ctx_id, force_pass) = {
            let Ok(inner) = self.inner.try_borrow() else {
                return;
            };
            com_add_ref(inner.focused_ctx);
            (
                inner.focused_ctx,
                inner.focused_ctx_id,
                inner.field_decision.force_passthrough,
            )
        };
        if force_pass {
            com_release(ctx);
            return;
        }

        let req = match action {
            LangBarAction::ToggleMode => Request::ToggleMode { context_id: ctx_id },
            LangBarAction::SetMode(mode) => Request::SetMode {
                context_id: ctx_id,
                mode,
            },
            LangBarAction::SetLearningEnabled(enabled) => Request::SetLearningEnabled { enabled },
        };

        let resp = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                com_release(ctx);
                return;
            };
            inner.pipe.call(req)
        };

        if let Some(Response::Actions { actions, snapshot }) = resp {
            self.apply_host_actions(ctx, &actions, &snapshot, true);
        }
        com_release(ctx);
    }

    unsafe fn handle_candidate_click(&self, row_idx: usize) {
        let (ctx, ctx_id, force_pass) = {
            let Ok(inner) = self.inner.try_borrow() else {
                return;
            };
            com_add_ref(inner.focused_ctx);
            (
                inner.focused_ctx,
                inner.focused_ctx_id,
                inner.field_decision.force_passthrough,
            )
        };
        if force_pass || ctx_id == 0 {
            com_release(ctx);
            return;
        }

        let resp = {
            let Ok(mut inner) = self.inner.try_borrow_mut() else {
                com_release(ctx);
                return;
            };
            inner.pipe.call(Request::CandidateClicked {
                context_id: ctx_id,
                index: row_idx as u16,
            })
        };

        if let Some(Response::Actions { actions, snapshot }) = resp {
            self.apply_host_actions(ctx, &actions, &snapshot, true);
        }
        com_release(ctx);
    }

    unsafe fn handle_ui_behavior(&self, action: UiBehaviorAction) {
        match action {
            UiBehaviorAction::Select(idx) => {
                // Keep UI element selection synced; Finalize commits the chosen row.
                let _ = idx;
            }
            UiBehaviorAction::Finalize => {
                let sel = {
                    let Ok(inner) = self.inner.try_borrow() else {
                        return;
                    };
                    if inner.ui_element.is_null() {
                        0
                    } else {
                        let mut idx: u32 = 0;
                        let _ = (*(*inner.ui_element).get_selection_fn())(
                            inner.ui_element.cast::<c_void>(),
                            &mut idx,
                        );
                        idx as usize
                    }
                };
                self.handle_candidate_click(sel);
            }
            UiBehaviorAction::Abort => {
                let (ctx, ctx_id) = {
                    let Ok(inner) = self.inner.try_borrow() else {
                        return;
                    };
                    com_add_ref(inner.focused_ctx);
                    (inner.focused_ctx, inner.focused_ctx_id)
                };
                let esc = ProtoKeyEvent {
                    physical: ProtoPhysicalKey::Escape,
                    text: None,
                    is_dead_key: false,
                    modifiers: akshar_win_proto::ProtoModifiers::NONE,
                    repeat: false,
                    phase: ProtoKeyPhase::Press,
                    text_before_caret: None,
                    text_after_caret: None,
                };
                let resp = {
                    let Ok(mut inner) = self.inner.try_borrow_mut() else {
                        com_release(ctx);
                        return;
                    };
                    inner.pipe.call(Request::ProcessKey {
                        context_id: ctx_id,
                        key: esc,
                    })
                };
                if let Some(Response::KeyHandled {
                    actions, snapshot, ..
                }) = resp
                {
                    self.apply_host_actions(ctx, &actions, &snapshot, true);
                }
                com_release(ctx);
            }
        }
    }
}

impl AksharCandidateUiElement {
    unsafe fn get_selection_fn(
        &self,
    ) -> *const unsafe extern "system" fn(*mut c_void, *mut u32) -> HRESULT {
        let vtbl = *(self as *const Self
            as *const *const crate::win::com::ITfCandidateListUIElementBehaviorVtbl);
        &(*vtbl).GetSelection
    }
}

fn on_langbar_action(ctx: *mut c_void, action: LangBarAction) {
    if ctx.is_null() {
        return;
    }
    unsafe {
        (&*(ctx.cast::<AksharTip>())).handle_langbar_action(action);
    }
}

fn on_candidate_window_click(ctx: *mut c_void, row_idx: usize) {
    if ctx.is_null() {
        return;
    }
    unsafe {
        (&*(ctx.cast::<AksharTip>())).handle_candidate_click(row_idx);
    }
}

fn on_ui_behavior_action(ctx: *mut c_void, action: UiBehaviorAction) {
    if ctx.is_null() {
        return;
    }
    unsafe {
        (&*(ctx.cast::<AksharTip>())).handle_ui_behavior(action);
    }
}

unsafe fn build_win_key_event(vk: u32, lparam: LPARAM, phase: ProtoKeyPhase) -> ProtoKeyEvent {
    let mut key_state = [0u8; 256];
    GetKeyboardState(key_state.as_mut_ptr());
    let hkl = GetKeyboardLayout(0);
    let lp = WinKeyLParam::decode(lparam);

    let mut utf16_buf = [0u16; 8];
    let to_uni_ret = if phase == ProtoKeyPhase::Press {
        // Flag 4 (TO_UNICODE_NO_STATE_CHANGE): guarantees dead keys in kernel keyboard state
        // are never corrupted when inspecting a key in TSF.
        ToUnicodeEx(
            vk,
            u32::from(lp.scan_code),
            key_state.as_ptr(),
            utf16_buf.as_mut_ptr(),
            utf16_buf.len() as i32,
            TO_UNICODE_NO_STATE_CHANGE,
            hkl,
        )
    } else {
        0
    };

    // Detect Windows AltGr synthesis (VK_LCONTROL + VK_RMENU producing printable text).
    let both_lctrl_ralt =
        (key_state[VK_LCONTROL as usize] & 0x80) != 0 && (key_state[VK_RMENU as usize] & 0x80) != 0;
    let produced_printable = to_uni_ret > 0
        && utf16_buf
            .iter()
            .take((to_uni_ret as usize).min(utf16_buf.len()))
            .any(|&u| u >= 0x20);
    let altgr_layout = both_lctrl_ralt && produced_printable;
    let nepali_hkl = is_nepali_hkl(hkl as usize);

    build_key_event(
        vk,
        lparam,
        phase,
        &key_state,
        altgr_layout,
        nepali_hkl,
        to_uni_ret,
        &utf16_buf,
    )
}

unsafe fn register_display_attribute_atoms() -> (TfGuidAtom, TfGuidAtom) {
    let mut cat_raw: *mut c_void = ptr::null_mut();
    let hr = CoCreateInstance(
        &CLSID_TF_CategoryMgr,
        ptr::null_mut(),
        CLSCTX_INPROC_SERVER,
        &IID_ITF_CATEGORY_MGR,
        &mut cat_raw,
    );
    if hr < 0 || cat_raw.is_null() {
        return (0, 0);
    }
    let cat = cat_raw.cast::<ITfCategoryMgr>();
    let mut input_atom: TfGuidAtom = 0;
    let mut conv_atom: TfGuidAtom = 0;
    let g_in = to_win_guid(GUID_DISPLAY_ATTR_INPUT);
    let g_conv = to_win_guid(GUID_DISPLAY_ATTR_CONVERTED);
    let _ = ((*(*cat).lpVtbl).RegisterGUID)(cat, &g_in, &mut input_atom);
    let _ = ((*(*cat).lpVtbl).RegisterGUID)(cat, &g_conv, &mut conv_atom);
    com_release(cat);
    (input_atom, conv_atom)
}

unsafe fn advise_compartment(
    cm: *mut ITfCompartmentMgr,
    guid: &GUID,
    sink: *mut c_void,
) -> CompartmentSlot {
    let mut comp: *mut ITfCompartment = ptr::null_mut();
    if ((*(*cm).lpVtbl).GetCompartment)(cm, guid, &mut comp) < 0 || comp.is_null() {
        return CompartmentSlot::default();
    }
    let mut cookie = TF_INVALID_COOKIE;
    if let Some(src) = com_query_interface::<ITfCompartment, ITfSource>(comp, &IID_ITF_SOURCE) {
        if ((*(*src).lpVtbl).AdviseSink)(src, &IID_ITF_COMPARTMENT_EVENT_SINK, sink, &mut cookie)
            < 0
        {
            cookie = TF_INVALID_COOKIE;
        }
        com_release(src);
    }
    CompartmentSlot {
        compartment: comp,
        sink_cookie: cookie,
    }
}

unsafe fn unadvise_compartment(slot: CompartmentSlot) {
    if !slot.compartment.is_null() {
        if slot.sink_cookie != TF_INVALID_COOKIE {
            if let Some(src) =
                com_query_interface::<ITfCompartment, ITfSource>(slot.compartment, &IID_ITF_SOURCE)
            {
                let _ = ((*(*src).lpVtbl).UnadviseSink)(src, slot.sink_cookie);
                com_release(src);
            }
        }
        com_release(slot.compartment);
    }
}

// -----------------------------------------------------------------------------
// ITfEditSession implementation
// -----------------------------------------------------------------------------

enum EditSessionJob {
    ProbeContext {
        ctx: *mut ITfContext,
        out: Rc<RefCell<Option<ProbedContext>>>,
    },
    ReadSurrounding {
        ctx: *mut ITfContext,
        out: Rc<RefCell<SurroundingText>>,
    },
    ApplyEdits {
        ctx: *mut ITfContext,
        ops: Vec<EditOp>,
        want_geometry: bool,
        geometry: Rc<Cell<Option<AnchorGeometry>>>,
    },
}

#[repr(C)]
struct AksharEditSession {
    vtbl: *const ITfEditSessionVtbl,
    ref_count: AtomicU32,
    tip: *mut AksharTip,
    job: RefCell<Option<EditSessionJob>>,
}

static EDIT_SESSION_VTBL: ITfEditSessionVtbl = ITfEditSessionVtbl {
    base: IUnknownVtbl {
        QueryInterface: es_qi,
        AddRef: es_add_ref,
        Release: es_release,
    },
    DoEditSession: es_do_edit_session,
};

impl AksharEditSession {
    unsafe fn create(tip: *mut AksharTip, job: EditSessionJob) -> *mut Self {
        module_add_ref();
        com_add_ref(tip);
        Box::into_raw(Box::new(Self {
            vtbl: &EDIT_SESSION_VTBL,
            ref_count: AtomicU32::new(1),
            tip,
            job: RefCell::new(Some(job)),
        }))
    }
}

impl Drop for AksharEditSession {
    fn drop(&mut self) {
        if let Ok(mut slot) = self.job.try_borrow_mut() {
            if let Some(job) = slot.take() {
                unsafe {
                    match job {
                        EditSessionJob::ProbeContext { ctx, .. }
                        | EditSessionJob::ReadSurrounding { ctx, .. }
                        | EditSessionJob::ApplyEdits { ctx, .. } => com_release(ctx),
                    }
                }
            }
        }
        unsafe {
            com_release(self.tip);
        }
    }
}

unsafe extern "system" fn es_qi(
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
        if guid_eq(iid, &IID_IUNKNOWN) || guid_eq(iid, &IID_ITF_EDIT_SESSION) {
            let obj = &*(this.cast::<AksharEditSession>());
            obj.ref_count.fetch_add(1, Ordering::Relaxed);
            *ppv = this;
            S_OK
        } else {
            E_NOINTERFACE
        }
    })
}

unsafe extern "system" fn es_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        let obj = &*(this.cast::<AksharEditSession>());
        obj.ref_count.fetch_add(1, Ordering::Relaxed) + 1
    })
}

unsafe extern "system" fn es_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        let obj = &*(this.cast::<AksharEditSession>());
        let prev = obj.ref_count.fetch_sub(1, Ordering::AcqRel);
        if prev == 1 {
            drop(Box::from_raw(this.cast::<AksharEditSession>()));
            module_release();
            0
        } else {
            prev.saturating_sub(1)
        }
    })
}

struct EditGuard<'a>(&'a Cell<bool>);
impl<'a> EditGuard<'a> {
    fn enter(cell: &'a Cell<bool>) -> Self {
        cell.set(true);
        Self(cell)
    }
}
impl Drop for EditGuard<'_> {
    fn drop(&mut self) {
        self.0.set(false);
    }
}

unsafe extern "system" fn es_do_edit_session(this: *mut c_void, ec: TfEditCookie) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let session = &*(this.cast::<AksharEditSession>());
        let Some(job) = session.job.try_borrow_mut().ok().and_then(|mut s| s.take()) else {
            return S_OK;
        };
        let tip = &*session.tip;
        let _guard = EditGuard::enter(&tip.in_our_edit_session);

        match job {
            EditSessionJob::ProbeContext { ctx, out } => {
                let probed = do_probe_context(ctx, ec);
                if let Ok(mut slot) = out.try_borrow_mut() {
                    *slot = Some(probed);
                }
                com_release(ctx);
                S_OK
            }
            EditSessionJob::ReadSurrounding { ctx, out } => {
                let sur = do_read_surrounding(ctx, ec);
                if let Ok(mut slot) = out.try_borrow_mut() {
                    *slot = sur;
                }
                com_release(ctx);
                S_OK
            }
            EditSessionJob::ApplyEdits {
                ctx,
                ops,
                want_geometry,
                geometry,
            } => {
                let geom = do_apply_edits(tip, ctx, ec, &ops, want_geometry);
                geometry.set(geom);
                com_release(ctx);
                S_OK
            }
        }
    })
}

unsafe fn do_probe_context(ctx: *mut ITfContext, ec: TfEditCookie) -> ProbedContext {
    let mut probed = ProbedContext::default();

    let mut status = TS_STATUS {
        dwDynamicFlags: 0,
        dwStaticFlags: 0,
    };
    if ((*(*ctx).lpVtbl).GetStatus)(ctx, &mut status) >= 0 {
        probed.status_dynamic_flags = status.dwDynamicFlags;
    }

    // Active view HWND, window class, and style (detects ES_PASSWORD & terminals).
    let mut view: *mut ITfContextView = ptr::null_mut();
    if ((*(*ctx).lpVtbl).GetActiveView)(ctx, &mut view) >= 0 && !view.is_null() {
        let mut hwnd: HWND = ptr::null_mut();
        if ((*(*view).lpVtbl).GetWnd)(view, &mut hwnd) >= 0 && !hwnd.is_null() {
            probed.hwnd = HwndHolder(hwnd);
            probed.window_style = GetWindowLongW(hwnd, GWL_STYLE) as u32;
            let mut cls = [0u16; 128];
            let n = GetClassNameW(hwnd, cls.as_mut_ptr(), cls.len() as i32);
            if n > 0 {
                probed.window_class = String::from_utf16_lossy(&cls[..(n as usize).min(cls.len())]);
            }
        }
        com_release(view);
    }

    // Probe selection + GetText capability and InputScope property.
    let mut sel = TF_SELECTION::default();
    let mut fetched: u32 = 0;
    if ((*(*ctx).lpVtbl).GetSelection)(ctx, ec, TF_DEFAULT_SELECTION, 1, &mut sel, &mut fetched)
        >= 0
        && fetched == 1
        && !sel.range.is_null()
    {
        let range = sel.range.cast::<ITfRange>();

        // Verify GetText works without error and context is not read-only.
        let mut probe_buf = [0u16; 8];
        let mut got: u32 = 0;
        let read_ok = ((*(*range).lpVtbl).GetText)(
            range,
            ec,
            0,
            probe_buf.as_mut_ptr(),
            probe_buf.len() as u32,
            &mut got,
        ) >= 0;
        probed.supports_read_replace =
            read_ok && (probed.status_dynamic_flags & crate::field::TS_SD_READONLY) == 0;

        // Read GUID_PROP_INPUTSCOPE on the caret range.
        let mut ro_prop: *mut ITfReadOnlyProperty = ptr::null_mut();
        if ((*(*ctx).lpVtbl).GetAppProperty)(ctx, &GUID_PROP_INPUTSCOPE, &mut ro_prop) >= 0
            && !ro_prop.is_null()
        {
            let mut var: VARIANT = std::mem::zeroed();
            VariantInit(&mut var);
            if ((*(*ro_prop).lpVtbl).GetValue)(ro_prop, ec, range, &mut var) >= 0
                && var.Anonymous.Anonymous.vt == VT_UNKNOWN
            {
                let punk = var.Anonymous.Anonymous.Anonymous.punkVal;
                if let Some(is_iface) =
                    com_query_interface::<c_void, ITfInputScope>(punk, &IID_ITF_INPUT_SCOPE)
                {
                    let mut raw_scopes: *mut InputScope = ptr::null_mut();
                    let mut count: u32 = 0;
                    if ((*(*is_iface).lpVtbl).GetInputScopes)(is_iface, &mut raw_scopes, &mut count)
                        >= 0
                        && !raw_scopes.is_null()
                    {
                        let n = (count as usize).min(32);
                        let slice = std::slice::from_raw_parts(raw_scopes, n);
                        probed.input_scopes.extend_from_slice(slice);
                        CoTaskMemFree(raw_scopes.cast::<c_void>());
                    }
                    com_release(is_iface);
                }
            }
            VariantClear(&mut var);
            com_release(ro_prop);
        }

        com_release(range);
    }

    probed
}

unsafe fn do_read_surrounding(ctx: *mut ITfContext, ec: TfEditCookie) -> SurroundingText {
    let mut out = SurroundingText::default();
    let mut sel = TF_SELECTION::default();
    let mut fetched: u32 = 0;
    if ((*(*ctx).lpVtbl).GetSelection)(ctx, ec, TF_DEFAULT_SELECTION, 1, &mut sel, &mut fetched) < 0
        || fetched != 1
        || sel.range.is_null()
    {
        return out;
    }
    let sel_range = sel.range.cast::<ITfRange>();

    // Text before caret (bounded to MAX_BEFORE_CARET_UTF16 UTF-16 code units).
    let mut before_range: *mut ITfRange = ptr::null_mut();
    if ((*(*sel_range).lpVtbl).Clone)(sel_range, &mut before_range) >= 0 && !before_range.is_null()
    {
        let _ = ((*(*before_range).lpVtbl).Collapse)(before_range, ec, TF_ANCHOR_START);
        let mut shifted: i32 = 0;
        let _ = ((*(*before_range).lpVtbl).ShiftStart)(
            before_range,
            ec,
            -MAX_BEFORE_CARET_UTF16,
            &mut shifted,
            ptr::null(),
        );
        if shifted < 0 {
            if let Some(u16s) = read_range_utf16(before_range, ec, MAX_BEFORE_CARET_UTF16 as usize)
            {
                out.before = Some(String::from_utf16_lossy(&u16s));
            }
        }
        com_release(before_range);
    }

    // Text after caret (bounded to MAX_AFTER_CARET_UTF16 UTF-16 code units).
    let mut after_range: *mut ITfRange = ptr::null_mut();
    if ((*(*sel_range).lpVtbl).Clone)(sel_range, &mut after_range) >= 0 && !after_range.is_null() {
        let _ = ((*(*after_range).lpVtbl).Collapse)(after_range, ec, TF_ANCHOR_END);
        let mut shifted: i32 = 0;
        let _ = ((*(*after_range).lpVtbl).ShiftEnd)(
            after_range,
            ec,
            MAX_AFTER_CARET_UTF16,
            &mut shifted,
            ptr::null(),
        );
        if shifted > 0 {
            if let Some(u16s) = read_range_utf16(after_range, ec, MAX_AFTER_CARET_UTF16 as usize) {
                out.after = Some(String::from_utf16_lossy(&u16s));
            }
        }
        com_release(after_range);
    }

    com_release(sel_range);
    out
}

unsafe fn do_apply_edits(
    tip: &AksharTip,
    ctx: *mut ITfContext,
    ec: TfEditCookie,
    ops: &[EditOp],
    want_geometry: bool,
) -> Option<AnchorGeometry> {
    let comp_sink_ptr = tip.interface_ptr(offset_of!(AksharTip, vtbl_comp_sink));
    let input_atom = tip
        .inner
        .try_borrow()
        .map(|i| i.display_attr_input_atom)
        .unwrap_or(0);

    let mut failed = false;

    for op in ops {
        if failed {
            break;
        }
        match op {
            EditOp::SetComposition {
                expected_existing,
                text,
                caret_utf16,
            } => {
                if !exec_set_composition(
                    tip,
                    ctx,
                    ec,
                    comp_sink_ptr,
                    input_atom,
                    expected_existing.as_deref(),
                    text,
                    *caret_utf16,
                ) {
                    failed = true;
                }
            }
            EditOp::ClearComposition { expected_existing } => {
                exec_clear_composition(tip, ctx, ec, expected_existing);
            }
            EditOp::DeleteBeforeCaretVerified {
                utf16_len,
                expected_suffix,
            } => {
                if !exec_delete_before_caret(ctx, ec, *utf16_len, expected_suffix.as_deref()) {
                    failed = true;
                }
            }
            EditOp::CommitText { text } => {
                if !exec_commit_text(ctx, ec, text) {
                    failed = true;
                }
            }
        }
    }

    if failed {
        if let Ok(mut inner) = tip.inner.try_borrow_mut() {
            inner.composition_tracker.mark_mutation_failed();
        }
    }

    if want_geometry {
        Some(query_anchor_geometry(tip, ctx, ec))
    } else {
        None
    }
}

#[allow(clippy::too_many_arguments)]
unsafe fn exec_set_composition(
    tip: &AksharTip,
    ctx: *mut ITfContext,
    ec: TfEditCookie,
    comp_sink_ptr: *mut c_void,
    input_atom: TfGuidAtom,
    expected_existing: Option<&str>,
    text: &str,
    caret_utf16: u32,
) -> bool {
    let mut comp = {
        let Ok(inner) = tip.inner.try_borrow() else {
            return false;
        };
        let c = inner.active_composition;
        com_add_ref(c);
        c
    };

    // If we already own an active composition, verify its live text before mutating.
    let mut range: *mut ITfRange = ptr::null_mut();
    if !comp.is_null() {
        if ((*(*comp).lpVtbl).GetRange)(comp, &mut range) >= 0 && !range.is_null() {
            if let Some(exp) = expected_existing {
                let live = read_range_utf16(range, ec, 2048).unwrap_or_default();
                if !verify_owned_range(&live, exp) {
                    // Host app altered our range externally: end stale composition cleanly without corrupting text.
                    com_release(range);
                    range = ptr::null_mut();
                    let _ = ((*(*comp).lpVtbl).EndComposition)(comp, ec);
                    com_release(comp);
                    comp = ptr::null_mut();
                    let old =
                        tip.inner.try_borrow_mut().ok().map(|mut i| {
                            std::mem::replace(&mut i.active_composition, ptr::null_mut())
                        });
                    if let Some(c) = old {
                        com_release(c);
                    }
                }
            }
        } else {
            com_release(comp);
            comp = ptr::null_mut();
        }
    }

    // Start a fresh composition at the current selection when needed.
    if comp.is_null() {
        let Some(insert_range) = query_selection_range(ctx, ec) else {
            return false;
        };
        let Some(ctx_comp) = com_query_interface::<ITfContext, ITfContextComposition>(
            ctx,
            &IID_ITF_CONTEXT_COMPOSITION,
        ) else {
            com_release(insert_range);
            return false;
        };
        let mut new_comp: *mut ITfComposition = ptr::null_mut();
        let hr = ((*(*ctx_comp).lpVtbl).StartComposition)(
            ctx_comp,
            ec,
            insert_range,
            comp_sink_ptr,
            &mut new_comp,
        );
        com_release(ctx_comp);
        com_release(insert_range);
        if hr < 0 || new_comp.is_null() {
            return false;
        }
        if ((*(*new_comp).lpVtbl).GetRange)(new_comp, &mut range) < 0 || range.is_null() {
            let _ = ((*(*new_comp).lpVtbl).EndComposition)(new_comp, ec);
            com_release(new_comp);
            return false;
        }
        com_add_ref(new_comp);
        let old = tip
            .inner
            .try_borrow_mut()
            .ok()
            .map(|mut i| std::mem::replace(&mut i.active_composition, new_comp));
        if let Some(c) = old {
            com_release(c);
        }
        comp = new_comp;
    }

    let utf16: Vec<u16> = text.encode_utf16().collect();
    let set_hr = ((*(*range).lpVtbl).SetText)(range, ec, 0, utf16.as_ptr(), utf16.len() as i32);
    if set_hr < 0 {
        com_release(range);
        com_release(comp);
        return false;
    }

    // Apply underline display attribute.
    if input_atom != 0 {
        apply_display_attribute(ctx, ec, range, input_atom);
    }

    // Position caret inside the composition range.
    let mut caret_range: *mut ITfRange = ptr::null_mut();
    if ((*(*range).lpVtbl).Clone)(range, &mut caret_range) >= 0 && !caret_range.is_null() {
        let _ = ((*(*caret_range).lpVtbl).Collapse)(caret_range, ec, TF_ANCHOR_START);
        let shift_by = (caret_utf16 as usize).min(utf16.len()) as i32;
        if shift_by > 0 {
            let mut shifted = 0i32;
            let _ = ((*(*caret_range).lpVtbl).ShiftStart)(
                caret_range,
                ec,
                shift_by,
                &mut shifted,
                ptr::null(),
            );
            let _ = ((*(*caret_range).lpVtbl).Collapse)(caret_range, ec, TF_ANCHOR_START);
        }
        let sel = TF_SELECTION {
            range: caret_range.cast::<c_void>(),
            style: TF_SELECTIONSTYLE {
                ase: TF_AE_NONE,
                fInterimChar: 0,
            },
        };
        let _ = ((*(*ctx).lpVtbl).SetSelection)(ctx, ec, 1, &sel);
        com_release(caret_range);
    }

    com_release(range);
    com_release(comp);
    true
}

unsafe fn exec_clear_composition(
    tip: &AksharTip,
    ctx: *mut ITfContext,
    ec: TfEditCookie,
    expected_existing: &str,
) {
    let comp = tip
        .inner
        .try_borrow_mut()
        .ok()
        .map(|mut i| std::mem::replace(&mut i.active_composition, ptr::null_mut()))
        .unwrap_or(ptr::null_mut());
    if comp.is_null() {
        return;
    }

    let mut range: *mut ITfRange = ptr::null_mut();
    if ((*(*comp).lpVtbl).GetRange)(comp, &mut range) >= 0 && !range.is_null() {
        let live = read_range_utf16(range, ec, 2048).unwrap_or_default();
        if verify_owned_range(&live, expected_existing) {
            clear_display_attribute(ctx, ec, range);
            let empty: [u16; 0] = [];
            let _ = ((*(*range).lpVtbl).SetText)(range, ec, 0, empty.as_ptr(), 0);
        }
        com_release(range);
    }

    let _ = ((*(*comp).lpVtbl).EndComposition)(comp, ec);
    com_release(comp);
}

unsafe fn exec_delete_before_caret(
    ctx: *mut ITfContext,
    ec: TfEditCookie,
    utf16_len: u32,
    expected_suffix: Option<&str>,
) -> bool {
    if utf16_len == 0 || utf16_len > 256 {
        return false;
    }
    let Some(sel_range) = query_selection_range(ctx, ec) else {
        return false;
    };
    let _ = ((*(*sel_range).lpVtbl).Collapse)(sel_range, ec, TF_ANCHOR_START);
    let mut shifted: i32 = 0;
    let hr = ((*(*sel_range).lpVtbl).ShiftStart)(
        sel_range,
        ec,
        -(utf16_len as i32),
        &mut shifted,
        ptr::null(),
    );
    if hr < 0 || shifted != -(utf16_len as i32) {
        com_release(sel_range);
        return false;
    }

    let Some(actual) = read_range_utf16(sel_range, ec, utf16_len as usize + 1) else {
        com_release(sel_range);
        return false;
    };
    if !verify_delete_target(&actual, utf16_len, expected_suffix) {
        com_release(sel_range);
        return false;
    }

    let empty: [u16; 0] = [];
    let set_hr = ((*(*sel_range).lpVtbl).SetText)(sel_range, ec, 0, empty.as_ptr(), 0);
    com_release(sel_range);
    set_hr >= 0
}

unsafe fn exec_commit_text(ctx: *mut ITfContext, ec: TfEditCookie, text: &str) -> bool {
    if text.is_empty() {
        return true;
    }
    let utf16: Vec<u16> = text.encode_utf16().collect();

    if let Some(ias) =
        com_query_interface::<ITfContext, ITfInsertAtSelection>(ctx, &IID_ITF_INSERT_AT_SELECTION)
    {
        let mut inserted: *mut ITfRange = ptr::null_mut();
        let hr = ((*(*ias).lpVtbl).InsertTextAtSelection)(
            ias,
            ec,
            0,
            utf16.as_ptr(),
            utf16.len() as i32,
            &mut inserted,
        );
        com_release(ias);
        if hr >= 0 {
            if !inserted.is_null() {
                let _ = ((*(*inserted).lpVtbl).Collapse)(inserted, ec, TF_ANCHOR_END);
                let sel = TF_SELECTION {
                    range: inserted.cast::<c_void>(),
                    style: TF_SELECTIONSTYLE {
                        ase: TF_AE_NONE,
                        fInterimChar: 0,
                    },
                };
                let _ = ((*(*ctx).lpVtbl).SetSelection)(ctx, ec, 1, &sel);
                com_release(inserted);
            }
            return true;
        }
    }

    // Fallback when context does not expose ITfInsertAtSelection.
    let Some(range) = query_selection_range(ctx, ec) else {
        return false;
    };
    let hr = ((*(*range).lpVtbl).SetText)(range, ec, 0, utf16.as_ptr(), utf16.len() as i32);
    if hr >= 0 {
        let _ = ((*(*range).lpVtbl).Collapse)(range, ec, TF_ANCHOR_END);
        let sel = TF_SELECTION {
            range: range.cast::<c_void>(),
            style: TF_SELECTIONSTYLE {
                ase: TF_AE_NONE,
                fInterimChar: 0,
            },
        };
        let _ = ((*(*ctx).lpVtbl).SetSelection)(ctx, ec, 1, &sel);
    }
    com_release(range);
    hr >= 0
}

unsafe fn query_selection_range(ctx: *mut ITfContext, ec: TfEditCookie) -> Option<*mut ITfRange> {
    if let Some(ias) =
        com_query_interface::<ITfContext, ITfInsertAtSelection>(ctx, &IID_ITF_INSERT_AT_SELECTION)
    {
        let mut r: *mut ITfRange = ptr::null_mut();
        let hr = ((*(*ias).lpVtbl).InsertTextAtSelection)(
            ias,
            ec,
            TF_IAS_QUERYONLY,
            ptr::null(),
            0,
            &mut r,
        );
        com_release(ias);
        if hr >= 0 && !r.is_null() {
            return Some(r);
        }
    }

    let mut sel = TF_SELECTION::default();
    let mut fetched: u32 = 0;
    if ((*(*ctx).lpVtbl).GetSelection)(ctx, ec, TF_DEFAULT_SELECTION, 1, &mut sel, &mut fetched)
        >= 0
        && fetched == 1
        && !sel.range.is_null()
    {
        return Some(sel.range.cast::<ITfRange>());
    }
    None
}

unsafe fn read_range_utf16(
    range: *mut ITfRange,
    ec: TfEditCookie,
    max_units: usize,
) -> Option<Vec<u16>> {
    let cap = max_units.min(4096);
    let mut buf = Vec::new();
    if buf.try_reserve_exact(cap).is_err() {
        return None;
    }
    buf.resize(cap, 0);
    let mut got: u32 = 0;
    let hr = ((*(*range).lpVtbl).GetText)(range, ec, 0, buf.as_mut_ptr(), cap as u32, &mut got);
    if hr < 0 {
        return None;
    }
    buf.truncate((got as usize).min(cap));
    Some(buf)
}

unsafe fn apply_display_attribute(
    ctx: *mut ITfContext,
    ec: TfEditCookie,
    range: *mut ITfRange,
    atom: TfGuidAtom,
) {
    let mut prop: *mut ITfProperty = ptr::null_mut();
    if ((*(*ctx).lpVtbl).GetProperty)(ctx, &GUID_PROP_ATTRIBUTE, &mut prop) >= 0 && !prop.is_null()
    {
        let mut v = make_variant_i4(atom as i32);
        let _ = ((*(*prop).lpVtbl).SetValue)(prop, ec, range, &v);
        VariantClear(&mut v);
        com_release(prop);
    }
}

unsafe fn clear_display_attribute(ctx: *mut ITfContext, ec: TfEditCookie, range: *mut ITfRange) {
    let mut prop: *mut ITfProperty = ptr::null_mut();
    if ((*(*ctx).lpVtbl).GetProperty)(ctx, &GUID_PROP_ATTRIBUTE, &mut prop) >= 0 && !prop.is_null()
    {
        let _ = ((*(*prop).lpVtbl).Clear)(prop, ec, range);
        com_release(prop);
    }
}

unsafe fn query_anchor_geometry(
    tip: &AksharTip,
    ctx: *mut ITfContext,
    ec: TfEditCookie,
) -> AnchorGeometry {
    let mut geom = AnchorGeometry::default();
    let mut view: *mut ITfContextView = ptr::null_mut();
    if ((*(*ctx).lpVtbl).GetActiveView)(ctx, &mut view) < 0 || view.is_null() {
        return geom;
    }

    let mut hwnd: HWND = ptr::null_mut();
    if ((*(*view).lpVtbl).GetWnd)(view, &mut hwnd) >= 0 && !hwnd.is_null() {
        geom.owner = HwndHolder(hwnd);
    }

    // Prefer active composition range; fall back to selection range.
    let anchor_range = {
        let comp = tip
            .inner
            .try_borrow()
            .map(|i| {
                com_add_ref(i.active_composition);
                i.active_composition
            })
            .unwrap_or(ptr::null_mut());
        let mut r: *mut ITfRange = ptr::null_mut();
        if !comp.is_null() {
            let _ = ((*(*comp).lpVtbl).GetRange)(comp, &mut r);
            com_release(comp);
        }
        if r.is_null() {
            query_selection_range(ctx, ec).unwrap_or(ptr::null_mut())
        } else {
            r
        }
    };

    if !anchor_range.is_null() {
        let mut rc = RECT {
            left: 0,
            top: 0,
            right: 0,
            bottom: 0,
        };
        let mut clipped: BOOL = 0;
        let hr = ((*(*view).lpVtbl).GetTextExt)(view, ec, anchor_range, &mut rc, &mut clipped);
        if hr >= 0 && hr != TF_E_NOLAYOUT && hr != TS_E_NOLAYOUT {
            let px = PixelRect::new(rc.left, rc.top, rc.right, rc.bottom);
            if px.is_valid_non_empty() {
                geom.text_ext = Some(px);
            }
        }
        com_release(anchor_range);
    }

    // Fallback to GetScreenExt or owner window rect when GetTextExt returns NOLAYOUT.
    let mut screen_rc = RECT {
        left: 0,
        top: 0,
        right: 0,
        bottom: 0,
    };
    if ((*(*view).lpVtbl).GetScreenExt)(view, &mut screen_rc) >= 0 {
        let px = PixelRect::new(
            screen_rc.left,
            screen_rc.top,
            screen_rc.right,
            screen_rc.bottom,
        );
        if px.is_valid_non_empty() {
            geom.window_fallback = Some(px);
        }
    }
    if geom.window_fallback.is_none() && !geom.owner.0.is_null() {
        let mut wr = RECT {
            left: 0,
            top: 0,
            right: 0,
            bottom: 0,
        };
        if GetWindowRect(geom.owner.0, &mut wr) != 0 {
            let px = PixelRect::new(wr.left, wr.top, wr.right, wr.bottom);
            if px.is_valid_non_empty() {
                geom.window_fallback = Some(px);
            }
        }
    }

    com_release(view);
    geom
}

// -----------------------------------------------------------------------------
// COM Vtable Trampolines (all wrapped in com_boundary / com_u32_boundary)
// -----------------------------------------------------------------------------

unsafe extern "system" fn tip_qi(
    this: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*(this.cast::<AksharTip>())).query_interface_impl(riid, ppv)
    })
}

unsafe extern "system" fn tip_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        (&*(this.cast::<AksharTip>())).add_ref_impl()
    })
}

unsafe extern "system" fn tip_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        AksharTip::release_impl(this.cast::<AksharTip>())
    })
}

unsafe extern "system" fn tip_activate(
    this: *mut c_void,
    ptim: *mut ITfThreadMgr,
    tid: TfClientId,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*(this.cast::<AksharTip>())).activate_ex_impl(ptim, tid, 0)
    })
}

unsafe extern "system" fn tip_deactivate(this: *mut c_void) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*(this.cast::<AksharTip>())).deactivate_impl();
        S_OK
    })
}

unsafe extern "system" fn tip_activate_ex(
    this: *mut c_void,
    ptim: *mut ITfThreadMgr,
    tid: TfClientId,
    dw_flags: u32,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*(this.cast::<AksharTip>())).activate_ex_impl(ptim, tid, dw_flags)
    })
}

// ITfKeyEventSink trampolines
unsafe extern "system" fn key_qi(
    this: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*AksharTip::from_key_ptr(this)).query_interface_impl(riid, ppv)
    })
}
unsafe extern "system" fn key_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        (&*AksharTip::from_key_ptr(this)).add_ref_impl()
    })
}
unsafe extern "system" fn key_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        AksharTip::release_impl(AksharTip::from_key_ptr(this))
    })
}
unsafe extern "system" fn key_on_set_focus(_this: *mut c_void, _f_foreground: BOOL) -> HRESULT {
    com_boundary(|| S_OK)
}
unsafe extern "system" fn key_on_test_key_down(
    this: *mut c_void,
    pic: *mut ITfContext,
    wparam: WPARAM,
    lparam: LPARAM,
    pf_eaten: *mut BOOL,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pf_eaten.is_null() {
            return E_INVALIDARG;
        }
        let eaten = (&*AksharTip::from_key_ptr(this)).handle_test_key(
            pic,
            wparam,
            lparam,
            ProtoKeyPhase::Press,
        );
        *pf_eaten = if eaten { 1 } else { 0 };
        S_OK
    })
}
unsafe extern "system" fn key_on_test_key_up(
    this: *mut c_void,
    pic: *mut ITfContext,
    wparam: WPARAM,
    lparam: LPARAM,
    pf_eaten: *mut BOOL,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pf_eaten.is_null() {
            return E_INVALIDARG;
        }
        let eaten = (&*AksharTip::from_key_ptr(this)).handle_test_key(
            pic,
            wparam,
            lparam,
            ProtoKeyPhase::Release,
        );
        *pf_eaten = if eaten { 1 } else { 0 };
        S_OK
    })
}
unsafe extern "system" fn key_on_key_down(
    this: *mut c_void,
    pic: *mut ITfContext,
    wparam: WPARAM,
    lparam: LPARAM,
    pf_eaten: *mut BOOL,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pf_eaten.is_null() {
            return E_INVALIDARG;
        }
        let eaten = (&*AksharTip::from_key_ptr(this)).handle_real_key(
            pic,
            wparam,
            lparam,
            ProtoKeyPhase::Press,
        );
        *pf_eaten = if eaten { 1 } else { 0 };
        S_OK
    })
}
unsafe extern "system" fn key_on_key_up(
    this: *mut c_void,
    pic: *mut ITfContext,
    wparam: WPARAM,
    lparam: LPARAM,
    pf_eaten: *mut BOOL,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pf_eaten.is_null() {
            return E_INVALIDARG;
        }
        let eaten = (&*AksharTip::from_key_ptr(this)).handle_real_key(
            pic,
            wparam,
            lparam,
            ProtoKeyPhase::Release,
        );
        *pf_eaten = if eaten { 1 } else { 0 };
        S_OK
    })
}
unsafe extern "system" fn key_on_preserved_key(
    this: *mut c_void,
    pic: *mut ITfContext,
    rguid: *const GUID,
    pf_eaten: *mut BOOL,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || rguid.is_null() || pf_eaten.is_null() {
            return E_INVALIDARG;
        }
        *pf_eaten = 0;
        let expected = to_win_guid(GUID_PRESERVEDKEY_TOGGLE);
        if !guid_eq(&*rguid, &expected) {
            return S_OK;
        }

        let tip = &*AksharTip::from_key_ptr(this);
        let (ctx_id, force_pass) = match tip.inner.try_borrow() {
            Ok(inner) => {
                let cid = if !pic.is_null() {
                    (pic as usize) as u64
                } else {
                    inner.focused_ctx_id
                };
                (
                    cid,
                    inner.field_decision.force_passthrough || inner.pipe.is_elevated(),
                )
            }
            Err(_) => return S_OK,
        };
        if force_pass {
            return S_OK;
        }

        let resp = {
            let Ok(mut inner) = tip.inner.try_borrow_mut() else {
                return S_OK;
            };
            inner.pipe.call(Request::ToggleMode { context_id: ctx_id })
        };
        if let Some(Response::Actions { actions, snapshot }) = resp {
            tip.apply_host_actions(pic, &actions, &snapshot, false);
            *pf_eaten = 1;
        }
        S_OK
    })
}

// ITfThreadMgrEventSink trampolines
unsafe extern "system" fn thread_qi(
    this: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*AksharTip::from_thread_ptr(this)).query_interface_impl(riid, ppv)
    })
}
unsafe extern "system" fn thread_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        (&*AksharTip::from_thread_ptr(this)).add_ref_impl()
    })
}
unsafe extern "system" fn thread_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        AksharTip::release_impl(AksharTip::from_thread_ptr(this))
    })
}
unsafe extern "system" fn thread_on_init_doc_mgr(
    _this: *mut c_void,
    _pdim: *mut ITfDocumentMgr,
) -> HRESULT {
    com_boundary(|| S_OK)
}
unsafe extern "system" fn thread_on_uninit_doc_mgr(
    _this: *mut c_void,
    _pdim: *mut ITfDocumentMgr,
) -> HRESULT {
    com_boundary(|| S_OK)
}
unsafe extern "system" fn thread_on_set_focus(
    this: *mut c_void,
    pdim_focus: *mut ITfDocumentMgr,
    _pdim_prev: *mut ITfDocumentMgr,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*AksharTip::from_thread_ptr(this)).handle_focus_change(pdim_focus);
        S_OK
    })
}
unsafe extern "system" fn thread_on_push_context(
    this: *mut c_void,
    pic: *mut ITfContext,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pic.is_null() {
            return S_OK;
        }
        let mut dm: *mut ITfDocumentMgr = ptr::null_mut();
        if ((*(*pic).lpVtbl).GetDocumentMgr)(pic, &mut dm) >= 0 && !dm.is_null() {
            (&*AksharTip::from_thread_ptr(this)).handle_focus_change(dm);
            com_release(dm);
        }
        S_OK
    })
}
unsafe extern "system" fn thread_on_pop_context(
    this: *mut c_void,
    _pic: *mut ITfContext,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return S_OK;
        }
        let tip = &*AksharTip::from_thread_ptr(this);
        let tm = tip
            .inner
            .try_borrow()
            .map(|i| {
                com_add_ref(i.thread_mgr);
                i.thread_mgr
            })
            .unwrap_or(ptr::null_mut());
        if !tm.is_null() {
            let mut focus_dm: *mut ITfDocumentMgr = ptr::null_mut();
            if ((*(*tm).lpVtbl).GetFocus)(tm, &mut focus_dm) >= 0 {
                tip.handle_focus_change(focus_dm);
                com_release(focus_dm);
            }
            com_release(tm);
        }
        S_OK
    })
}

// ITfTextEditSink trampolines
unsafe extern "system" fn edit_sink_qi(
    this: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*AksharTip::from_edit_sink_ptr(this)).query_interface_impl(riid, ppv)
    })
}
unsafe extern "system" fn edit_sink_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        (&*AksharTip::from_edit_sink_ptr(this)).add_ref_impl()
    })
}
unsafe extern "system" fn edit_sink_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        AksharTip::release_impl(AksharTip::from_edit_sink_ptr(this))
    })
}
unsafe extern "system" fn edit_sink_on_end_edit(
    this: *mut c_void,
    pic: *mut ITfContext,
    _ec_read_only: TfEditCookie,
    p_edit_record: *mut ITfEditRecord,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || p_edit_record.is_null() {
            return S_OK;
        }
        let tip = &*AksharTip::from_edit_sink_ptr(this);
        if tip.in_our_edit_session.get() {
            return S_OK;
        }
        let mut sel_changed: BOOL = 0;
        if ((*(*p_edit_record).lpVtbl).GetSelectionStatus)(p_edit_record, &mut sel_changed) < 0
            || sel_changed == 0
        {
            return S_OK;
        }

        let (ctx_id, should_notify) = match tip.inner.try_borrow_mut() {
            Ok(mut inner) => {
                if inner.field_decision.force_passthrough {
                    return S_OK;
                }
                let active = inner.composition_tracker.has_active_composition
                    || inner.pipe.state.last_snapshot.is_composing
                    || inner.pipe.state.last_snapshot.has_restore;
                if active {
                    inner.composition_tracker.reset();
                }
                (inner.focused_ctx_id, active && inner.focused_ctx_id != 0)
            }
            Err(_) => return S_OK,
        };

        if should_notify {
            tip.hide_candidates_all();
            let resp = {
                let Ok(mut inner) = tip.inner.try_borrow_mut() else {
                    return S_OK;
                };
                inner.pipe.call(Request::CaretMoved { context_id: ctx_id })
            };
            if let Some(Response::Actions { actions, snapshot }) = resp {
                tip.apply_host_actions(pic, &actions, &snapshot, true);
            }
        }
        S_OK
    })
}

// ITfCompositionSink trampolines
unsafe extern "system" fn comp_sink_qi(
    this: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*AksharTip::from_comp_sink_ptr(this)).query_interface_impl(riid, ppv)
    })
}
unsafe extern "system" fn comp_sink_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        (&*AksharTip::from_comp_sink_ptr(this)).add_ref_impl()
    })
}
unsafe extern "system" fn comp_sink_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        AksharTip::release_impl(AksharTip::from_comp_sink_ptr(this))
    })
}
unsafe extern "system" fn comp_sink_on_terminated(
    this: *mut c_void,
    _ec_write: TfEditCookie,
    p_composition: *mut ITfComposition,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return S_OK;
        }
        let tip = &*AksharTip::from_comp_sink_ptr(this);
        let (old_comp, ctx_id, notify) = match tip.inner.try_borrow_mut() {
            Ok(mut inner) => {
                let matches = inner.active_composition == p_composition
                    || !inner.active_composition.is_null();
                let old = if matches {
                    std::mem::replace(&mut inner.active_composition, ptr::null_mut())
                } else {
                    ptr::null_mut()
                };
                inner.composition_tracker.on_composition_terminated();
                (
                    old,
                    inner.focused_ctx_id,
                    !inner.field_decision.force_passthrough && inner.focused_ctx_id != 0,
                )
            }
            Err(_) => return S_OK,
        };
        com_release(old_comp);
        tip.hide_candidates_all();
        if notify {
            if let Ok(mut inner) = tip.inner.try_borrow_mut() {
                let _ = inner
                    .pipe
                    .call(Request::CompositionTerminated { context_id: ctx_id });
            }
        }
        S_OK
    })
}

// ITfCompartmentEventSink trampolines
unsafe extern "system" fn compart_sink_qi(
    this: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*AksharTip::from_compart_sink_ptr(this)).query_interface_impl(riid, ppv)
    })
}
unsafe extern "system" fn compart_sink_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        (&*AksharTip::from_compart_sink_ptr(this)).add_ref_impl()
    })
}
unsafe extern "system" fn compart_sink_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        AksharTip::release_impl(AksharTip::from_compart_sink_ptr(this))
    })
}
unsafe extern "system" fn compart_sink_on_change(this: *mut c_void, rguid: *const GUID) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || rguid.is_null() {
            return S_OK;
        }
        let tip = &*AksharTip::from_compart_sink_ptr(this);
        let guid = &*rguid;

        let (comp_ptr, updating) = match tip.inner.try_borrow() {
            Ok(inner) => {
                if inner.updating_compartments {
                    (ptr::null_mut(), true)
                } else if guid_eq(guid, &GUID_COMPARTMENT_KEYBOARD_OPENCLOSE) {
                    let p = inner.comp_openclose.compartment;
                    com_add_ref(p);
                    (p, false)
                } else if guid_eq(guid, &GUID_COMPARTMENT_KEYBOARD_DISABLED) {
                    let p = inner.comp_disabled.compartment;
                    com_add_ref(p);
                    (p, false)
                } else if guid_eq(guid, &GUID_COMPARTMENT_KEYBOARD_INPUTMODE_CONVERSION) {
                    let p = inner.comp_conversion.compartment;
                    com_add_ref(p);
                    (p, false)
                } else {
                    (ptr::null_mut(), false)
                }
            }
            Err(_) => return S_OK,
        };
        if updating || comp_ptr.is_null() {
            return S_OK;
        }

        let mut var: VARIANT = std::mem::zeroed();
        VariantInit(&mut var);
        let val = if ((*(*comp_ptr).lpVtbl).GetValue)(comp_ptr, &mut var) >= 0 {
            variant_as_i4(&var)
        } else {
            None
        };
        VariantClear(&mut var);
        com_release(comp_ptr);

        if let Some(v) = val {
            if guid_eq(guid, &GUID_COMPARTMENT_KEYBOARD_OPENCLOSE) {
                if let Ok(mut inner) = tip.inner.try_borrow_mut() {
                    inner.compartment_open = v != 0;
                }
                if v == 0 {
                    tip.hide_candidates_all();
                }
            } else if guid_eq(guid, &GUID_COMPARTMENT_KEYBOARD_DISABLED) {
                if let Ok(mut inner) = tip.inner.try_borrow_mut() {
                    inner.compartment_disabled = v != 0;
                }
                if v != 0 {
                    tip.hide_candidates_all();
                }
            } else if guid_eq(guid, &GUID_COMPARTMENT_KEYBOARD_INPUTMODE_CONVERSION) {
                let want_english = (v as u32 & TF_CONVERSIONMODE_NATIVE) == 0;
                let mode = if want_english {
                    ProtoTypingMode::English
                } else {
                    ProtoTypingMode::RomanizedMixed
                };
                tip.handle_langbar_action(LangBarAction::SetMode(mode));
            }
        }
        S_OK
    })
}

// ITfDisplayAttributeProvider trampolines
unsafe extern "system" fn disp_qi(
    this: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        (&*AksharTip::from_disp_ptr(this)).query_interface_impl(riid, ppv)
    })
}
unsafe extern "system" fn disp_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        (&*AksharTip::from_disp_ptr(this)).add_ref_impl()
    })
}
unsafe extern "system" fn disp_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        AksharTip::release_impl(AksharTip::from_disp_ptr(this))
    })
}
unsafe extern "system" fn disp_enum_info(this: *mut c_void, pp_enum: *mut *mut c_void) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pp_enum.is_null() {
            return E_INVALIDARG;
        }
        *pp_enum = AksharDisplayAttrEnum::create(0);
        S_OK
    })
}
unsafe extern "system" fn disp_get_info(
    this: *mut c_void,
    guid: *const GUID,
    pp_info: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || guid.is_null() || pp_info.is_null() {
            return E_INVALIDARG;
        }
        *pp_info = ptr::null_mut();
        match AksharDisplayAttrInfo::create_for_guid(&*guid) {
            Some(info) => {
                *pp_info = info;
                S_OK
            }
            None => E_INVALIDARG,
        }
    })
}
