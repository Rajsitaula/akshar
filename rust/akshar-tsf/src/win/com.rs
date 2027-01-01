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

//! Verified COM interface vtables, IIDs, and small ABI helpers for TSF.
//!
//! Every IID and vtable method slot order in this file was verified against
//! Microsoft Learn TSF documentation and Windows SDK / MinGW-w64 headers
//! (`msctf.h`, `ctfutb.h`, `inputscope.h`, `unknwn.h`).

#![allow(non_snake_case, dead_code)]

use std::ffi::c_void;
use std::ptr;

use akshar_win_proto::GuidBytes;
use windows_sys::core::{BOOL, BSTR, GUID, HRESULT, PCWSTR};
use windows_sys::Win32::Foundation::{SysAllocStringLen, HWND, LPARAM, POINT, RECT, WPARAM};
use windows_sys::Win32::Graphics::Gdi::HBITMAP;
use windows_sys::Win32::System::Variant::{VariantInit, VARIANT, VT_I4};
use windows_sys::Win32::UI::TextServices::{
    InputScope, TfAnchor, TfLBIClick, TfShiftDir, TF_DISPLAYATTRIBUTE, TF_HALTCOND,
    TF_LANGBARITEMINFO, TF_PRESERVEDKEY, TF_SELECTION, TS_STATUS,
};
use windows_sys::Win32::UI::WindowsAndMessaging::HICON;

/// Converts portable [`GuidBytes`] from `akshar-win-proto` into Win32 [`GUID`].
pub const fn to_win_guid(g: GuidBytes) -> GUID {
    GUID::from_u128(g.to_u128())
}

/// Byte-wise equality comparison for Win32 [`GUID`]s.
pub const fn guid_eq(a: &GUID, b: &GUID) -> bool {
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

// -----------------------------------------------------------------------------
// Verified COM Interface IDs (IIDs)
// -----------------------------------------------------------------------------

pub const IID_IUNKNOWN: GUID = GUID::from_u128(0x00000000_0000_0000_c000_000000000046);
pub const IID_ICLASSFACTORY: GUID = GUID::from_u128(0x00000001_0000_0000_c000_000000000046);

pub const IID_ITF_TEXT_INPUT_PROCESSOR: GUID =
    GUID::from_u128(0xaa80e7f7_2021_11d2_93e0_0060b067b86e);
pub const IID_ITF_TEXT_INPUT_PROCESSOR_EX: GUID =
    GUID::from_u128(0x6e4e2102_f9cd_433d_b496_303ce03a6507);
pub const IID_ITF_THREAD_MGR: GUID = GUID::from_u128(0xaa80e801_2021_11d2_93e0_0060b067b86e);
pub const IID_ITF_THREAD_MGR_EX: GUID = GUID::from_u128(0x3e90ade3_7594_4cb0_bb58_69628f5f458c);
pub const IID_ITF_THREAD_MGR_EVENT_SINK: GUID =
    GUID::from_u128(0xaa80e80e_2021_11d2_93e0_0060b067b86e);
pub const IID_ITF_DOCUMENT_MGR: GUID = GUID::from_u128(0xaa80e7f4_2021_11d2_93e0_0060b067b86e);
pub const IID_ITF_CONTEXT: GUID = GUID::from_u128(0xaa80e7fd_2021_11d2_93e0_0060b067b86e);
pub const IID_ITF_CONTEXT_VIEW: GUID = GUID::from_u128(0x2433bf8e_0f9b_435c_ba2c_180611978c30);
pub const IID_ITF_CONTEXT_COMPOSITION: GUID =
    GUID::from_u128(0xd40c8aae_ac92_4fc7_9a11_0ee0e23aa39b);
pub const IID_ITF_COMPOSITION: GUID = GUID::from_u128(0x20168d64_5a8f_4a5a_b7bd_cfa29f4d0fd9);
pub const IID_ITF_COMPOSITION_SINK: GUID = GUID::from_u128(0xa781718c_579a_4b15_a280_32b8577acc5e);
pub const IID_ITF_EDIT_SESSION: GUID = GUID::from_u128(0xaa80e803_2021_11d2_93e0_0060b067b86e);
pub const IID_ITF_TEXT_EDIT_SINK: GUID = GUID::from_u128(0x8127d409_ccd3_4683_967a_b43d5b482bf7);
pub const IID_ITF_EDIT_RECORD: GUID = GUID::from_u128(0x42d4d099_7c1a_4a89_b836_6c6f22160df0);
pub const IID_ITF_RANGE: GUID = GUID::from_u128(0xaa80e7ff_2021_11d2_93e0_0060b067b86e);
pub const IID_ITF_INSERT_AT_SELECTION: GUID =
    GUID::from_u128(0x55ce16ba_3014_41c1_9ceb_fade1446ac6c);
pub const IID_ITF_KEYSTROKE_MGR: GUID = GUID::from_u128(0xaa80e7f0_2021_11d2_93e0_0060b067b86e);
pub const IID_ITF_KEY_EVENT_SINK: GUID = GUID::from_u128(0xaa80e7f5_2021_11d2_93e0_0060b067b86e);
pub const IID_ITF_SOURCE: GUID = GUID::from_u128(0x4ea48a35_60ae_446f_8fd6_e6a8d82459f7);
pub const IID_ITF_PROPERTY: GUID = GUID::from_u128(0xe2449660_9542_11d2_bf46_00105a2799b5);
pub const IID_ITF_READ_ONLY_PROPERTY: GUID =
    GUID::from_u128(0x17d49a3d_f8b8_4b2f_b254_52319dd64c53);
pub const IID_ITF_COMPARTMENT_MGR: GUID = GUID::from_u128(0x7dcf57ac_18ad_438b_824d_979bffb74b7c);
pub const IID_ITF_COMPARTMENT: GUID = GUID::from_u128(0xbb08f7a9_607a_4384_8623_056892b64371);
pub const IID_ITF_COMPARTMENT_EVENT_SINK: GUID =
    GUID::from_u128(0x743abd5f_f26d_48df_8cc5_238492419b64);
pub const IID_ITF_DISPLAY_ATTRIBUTE_PROVIDER: GUID =
    GUID::from_u128(0xfee47777_163c_4769_996a_6e9c50ad8f54);
pub const IID_ITF_DISPLAY_ATTRIBUTE_INFO: GUID =
    GUID::from_u128(0x70528852_2f26_4aea_8c96_215150578932);
pub const IID_IENUM_TF_DISPLAY_ATTRIBUTE_INFO: GUID =
    GUID::from_u128(0x7cef04d7_cb75_4e80_a7ab_5f5bc7d332de);
pub const IID_ITF_CATEGORY_MGR: GUID = GUID::from_u128(0xc3acefb5_f69d_4905_938f_fcadcf4be830);
pub const IID_ITF_LANGBAR_ITEM_MGR: GUID = GUID::from_u128(0xba468c55_9956_4fb1_a59d_52a7dd7cc6aa);
pub const IID_ITF_LANGBAR_ITEM: GUID = GUID::from_u128(0x73540d69_edeb_4ee9_96c9_23aa30b25916);
pub const IID_ITF_LANGBAR_ITEM_BUTTON: GUID =
    GUID::from_u128(0x28c7f1d0_de25_11d2_afdd_00105a2799b5);
pub const IID_ITF_LANGBAR_ITEM_SINK: GUID = GUID::from_u128(0x57dbe1a0_de25_11d2_afdd_00105a2799b5);
pub const IID_ITF_MENU: GUID = GUID::from_u128(0x6f8a98e4_aaa0_4f15_8c5b_07e0df0a3dd8);
pub const IID_ITF_UI_ELEMENT_MGR: GUID = GUID::from_u128(0xea1ea135_19df_11d7_a6d2_00065b84435c);
pub const IID_ITF_UI_ELEMENT: GUID = GUID::from_u128(0xea1ea137_19df_11d7_a6d2_00065b84435c);
pub const IID_ITF_CANDIDATE_LIST_UI_ELEMENT: GUID =
    GUID::from_u128(0xea1ea138_19df_11d7_a6d2_00065b84435c);
pub const IID_ITF_CANDIDATE_LIST_UI_ELEMENT_BEHAVIOR: GUID =
    GUID::from_u128(0x85fad185_58ce_497a_9460_355366b64b9a);
pub const IID_ITF_INPUT_SCOPE: GUID = GUID::from_u128(0xfde1eaee_6924_4cdf_91e7_da38cff5559d);

pub type TfClientId = u32;
pub type TfEditCookie = u32;
pub type TfGuidAtom = u32;

// -----------------------------------------------------------------------------
// COM Base & Vtables
// -----------------------------------------------------------------------------

#[repr(C)]
pub struct IUnknownVtbl {
    pub QueryInterface: unsafe extern "system" fn(
        this: *mut c_void,
        riid: *const GUID,
        ppv: *mut *mut c_void,
    ) -> HRESULT,
    pub AddRef: unsafe extern "system" fn(this: *mut c_void) -> u32,
    pub Release: unsafe extern "system" fn(this: *mut c_void) -> u32,
}

#[repr(C)]
pub struct IUnknown {
    pub lpVtbl: *const IUnknownVtbl,
}

#[repr(C)]
pub struct IClassFactoryVtbl {
    pub base: IUnknownVtbl,
    pub CreateInstance: unsafe extern "system" fn(
        this: *mut c_void,
        punk_outer: *mut c_void,
        riid: *const GUID,
        ppv: *mut *mut c_void,
    ) -> HRESULT,
    pub LockServer: unsafe extern "system" fn(this: *mut c_void, flock: BOOL) -> HRESULT,
}

#[repr(C)]
pub struct ITfTextInputProcessorExVtbl {
    pub base: IUnknownVtbl,
    pub Activate: unsafe extern "system" fn(
        this: *mut c_void,
        ptim: *mut ITfThreadMgr,
        tid: TfClientId,
    ) -> HRESULT,
    pub Deactivate: unsafe extern "system" fn(this: *mut c_void) -> HRESULT,
    pub ActivateEx: unsafe extern "system" fn(
        this: *mut c_void,
        ptim: *mut ITfThreadMgr,
        tid: TfClientId,
        dw_flags: u32,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfThreadMgrVtbl {
    pub base: IUnknownVtbl,
    pub Activate:
        unsafe extern "system" fn(this: *mut ITfThreadMgr, ptid: *mut TfClientId) -> HRESULT,
    pub Deactivate: unsafe extern "system" fn(this: *mut ITfThreadMgr) -> HRESULT,
    pub CreateDocumentMgr: unsafe extern "system" fn(
        this: *mut ITfThreadMgr,
        ppdim: *mut *mut ITfDocumentMgr,
    ) -> HRESULT,
    pub EnumDocumentMgrs:
        unsafe extern "system" fn(this: *mut ITfThreadMgr, ppenum: *mut *mut c_void) -> HRESULT,
    pub GetFocus: unsafe extern "system" fn(
        this: *mut ITfThreadMgr,
        ppdim: *mut *mut ITfDocumentMgr,
    ) -> HRESULT,
    pub SetFocus:
        unsafe extern "system" fn(this: *mut ITfThreadMgr, pdim: *mut ITfDocumentMgr) -> HRESULT,
    pub AssociateFocus: unsafe extern "system" fn(
        this: *mut ITfThreadMgr,
        hwnd: HWND,
        pdim_new: *mut ITfDocumentMgr,
        ppdim_prev: *mut *mut ITfDocumentMgr,
    ) -> HRESULT,
    pub IsThreadFocus: unsafe extern "system" fn(this: *mut ITfThreadMgr, pf: *mut BOOL) -> HRESULT,
    pub GetFunctionProvider: unsafe extern "system" fn(
        this: *mut ITfThreadMgr,
        clsid: *const GUID,
        pp: *mut *mut c_void,
    ) -> HRESULT,
    pub EnumFunctionProviders:
        unsafe extern "system" fn(this: *mut ITfThreadMgr, pp: *mut *mut c_void) -> HRESULT,
    pub GetGlobalCompartment: unsafe extern "system" fn(
        this: *mut ITfThreadMgr,
        pp_comp_mgr: *mut *mut ITfCompartmentMgr,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfThreadMgr {
    pub lpVtbl: *const ITfThreadMgrVtbl,
}

#[repr(C)]
pub struct ITfThreadMgrEventSinkVtbl {
    pub base: IUnknownVtbl,
    pub OnInitDocumentMgr:
        unsafe extern "system" fn(this: *mut c_void, pdim: *mut ITfDocumentMgr) -> HRESULT,
    pub OnUninitDocumentMgr:
        unsafe extern "system" fn(this: *mut c_void, pdim: *mut ITfDocumentMgr) -> HRESULT,
    pub OnSetFocus: unsafe extern "system" fn(
        this: *mut c_void,
        pdim_focus: *mut ITfDocumentMgr,
        pdim_prev: *mut ITfDocumentMgr,
    ) -> HRESULT,
    pub OnPushContext:
        unsafe extern "system" fn(this: *mut c_void, pic: *mut ITfContext) -> HRESULT,
    pub OnPopContext: unsafe extern "system" fn(this: *mut c_void, pic: *mut ITfContext) -> HRESULT,
}

#[repr(C)]
pub struct ITfDocumentMgrVtbl {
    pub base: IUnknownVtbl,
    pub CreateContext: unsafe extern "system" fn(
        this: *mut ITfDocumentMgr,
        tid_owner: TfClientId,
        dw_flags: u32,
        punk: *mut c_void,
        ppic: *mut *mut ITfContext,
        pec_text_store: *mut TfEditCookie,
    ) -> HRESULT,
    pub Push: unsafe extern "system" fn(this: *mut ITfDocumentMgr, pic: *mut ITfContext) -> HRESULT,
    pub Pop: unsafe extern "system" fn(this: *mut ITfDocumentMgr, dw_flags: u32) -> HRESULT,
    pub GetTop:
        unsafe extern "system" fn(this: *mut ITfDocumentMgr, ppic: *mut *mut ITfContext) -> HRESULT,
    pub GetBase:
        unsafe extern "system" fn(this: *mut ITfDocumentMgr, ppic: *mut *mut ITfContext) -> HRESULT,
    pub EnumContexts:
        unsafe extern "system" fn(this: *mut ITfDocumentMgr, pp: *mut *mut c_void) -> HRESULT,
}

#[repr(C)]
pub struct ITfDocumentMgr {
    pub lpVtbl: *const ITfDocumentMgrVtbl,
}

#[repr(C)]
pub struct ITfContextVtbl {
    pub base: IUnknownVtbl,
    pub RequestEditSession: unsafe extern "system" fn(
        this: *mut ITfContext,
        tid: TfClientId,
        pes: *mut ITfEditSession,
        dw_flags: u32,
        phr_session: *mut HRESULT,
    ) -> HRESULT,
    pub InWriteSession:
        unsafe extern "system" fn(this: *mut ITfContext, tid: TfClientId, pf: *mut BOOL) -> HRESULT,
    pub GetSelection: unsafe extern "system" fn(
        this: *mut ITfContext,
        ec: TfEditCookie,
        ul_index: u32,
        ul_count: u32,
        p_selection: *mut TF_SELECTION,
        pc_fetched: *mut u32,
    ) -> HRESULT,
    pub SetSelection: unsafe extern "system" fn(
        this: *mut ITfContext,
        ec: TfEditCookie,
        ul_count: u32,
        p_selection: *const TF_SELECTION,
    ) -> HRESULT,
    pub GetStart: unsafe extern "system" fn(
        this: *mut ITfContext,
        ec: TfEditCookie,
        pp_start: *mut *mut ITfRange,
    ) -> HRESULT,
    pub GetEnd: unsafe extern "system" fn(
        this: *mut ITfContext,
        ec: TfEditCookie,
        pp_end: *mut *mut ITfRange,
    ) -> HRESULT,
    pub GetActiveView: unsafe extern "system" fn(
        this: *mut ITfContext,
        pp_view: *mut *mut ITfContextView,
    ) -> HRESULT,
    pub EnumViews:
        unsafe extern "system" fn(this: *mut ITfContext, pp: *mut *mut c_void) -> HRESULT,
    pub GetStatus:
        unsafe extern "system" fn(this: *mut ITfContext, pdcs: *mut TS_STATUS) -> HRESULT,
    pub GetProperty: unsafe extern "system" fn(
        this: *mut ITfContext,
        guid_prop: *const GUID,
        pp_prop: *mut *mut ITfProperty,
    ) -> HRESULT,
    pub GetAppProperty: unsafe extern "system" fn(
        this: *mut ITfContext,
        guid_prop: *const GUID,
        pp_prop: *mut *mut ITfReadOnlyProperty,
    ) -> HRESULT,
    pub TrackProperties: unsafe extern "system" fn(
        this: *mut ITfContext,
        prg_prop: *const *const GUID,
        c_prop: u32,
        prg_app_prop: *const *const GUID,
        c_app_prop: u32,
        pp: *mut *mut ITfReadOnlyProperty,
    ) -> HRESULT,
    pub EnumProperties:
        unsafe extern "system" fn(this: *mut ITfContext, pp: *mut *mut c_void) -> HRESULT,
    pub GetDocumentMgr: unsafe extern "system" fn(
        this: *mut ITfContext,
        pp_dm: *mut *mut ITfDocumentMgr,
    ) -> HRESULT,
    pub CreateRangeBackup: unsafe extern "system" fn(
        this: *mut ITfContext,
        ec: TfEditCookie,
        p_range: *mut ITfRange,
        pp: *mut *mut c_void,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfContext {
    pub lpVtbl: *const ITfContextVtbl,
}

#[repr(C)]
pub struct ITfContextViewVtbl {
    pub base: IUnknownVtbl,
    pub GetRangeFromPoint: unsafe extern "system" fn(
        this: *mut ITfContextView,
        ec: TfEditCookie,
        pt: *const POINT,
        flags: u32,
        pp_range: *mut *mut ITfRange,
    ) -> HRESULT,
    pub GetTextExt: unsafe extern "system" fn(
        this: *mut ITfContextView,
        ec: TfEditCookie,
        range: *mut ITfRange,
        prc: *mut RECT,
        pf_clipped: *mut BOOL,
    ) -> HRESULT,
    pub GetScreenExt:
        unsafe extern "system" fn(this: *mut ITfContextView, prc: *mut RECT) -> HRESULT,
    pub GetWnd: unsafe extern "system" fn(this: *mut ITfContextView, phwnd: *mut HWND) -> HRESULT,
}

#[repr(C)]
pub struct ITfContextView {
    pub lpVtbl: *const ITfContextViewVtbl,
}

#[repr(C)]
pub struct ITfContextCompositionVtbl {
    pub base: IUnknownVtbl,
    pub StartComposition: unsafe extern "system" fn(
        this: *mut ITfContextComposition,
        ec_write: TfEditCookie,
        p_comp_range: *mut ITfRange,
        p_sink: *mut c_void,
        pp_comp: *mut *mut ITfComposition,
    ) -> HRESULT,
    pub EnumCompositions: unsafe extern "system" fn(
        this: *mut ITfContextComposition,
        pp: *mut *mut c_void,
    ) -> HRESULT,
    pub FindComposition: unsafe extern "system" fn(
        this: *mut ITfContextComposition,
        ec_read: TfEditCookie,
        p_test_range: *mut ITfRange,
        pp: *mut *mut c_void,
    ) -> HRESULT,
    pub TakeOwnership: unsafe extern "system" fn(
        this: *mut ITfContextComposition,
        ec_write: TfEditCookie,
        p_comp_view: *mut c_void,
        p_sink: *mut c_void,
        pp_comp: *mut *mut ITfComposition,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfContextComposition {
    pub lpVtbl: *const ITfContextCompositionVtbl,
}

#[repr(C)]
pub struct ITfCompositionVtbl {
    pub base: IUnknownVtbl,
    pub GetRange: unsafe extern "system" fn(
        this: *mut ITfComposition,
        pp_range: *mut *mut ITfRange,
    ) -> HRESULT,
    pub ShiftStart: unsafe extern "system" fn(
        this: *mut ITfComposition,
        ec_write: TfEditCookie,
        p_new_start: *mut ITfRange,
    ) -> HRESULT,
    pub ShiftEnd: unsafe extern "system" fn(
        this: *mut ITfComposition,
        ec_write: TfEditCookie,
        p_new_end: *mut ITfRange,
    ) -> HRESULT,
    pub EndComposition:
        unsafe extern "system" fn(this: *mut ITfComposition, ec_write: TfEditCookie) -> HRESULT,
}

#[repr(C)]
pub struct ITfComposition {
    pub lpVtbl: *const ITfCompositionVtbl,
}

#[repr(C)]
pub struct ITfCompositionSinkVtbl {
    pub base: IUnknownVtbl,
    pub OnCompositionTerminated: unsafe extern "system" fn(
        this: *mut c_void,
        ec_write: TfEditCookie,
        p_composition: *mut ITfComposition,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfEditSessionVtbl {
    pub base: IUnknownVtbl,
    pub DoEditSession: unsafe extern "system" fn(this: *mut c_void, ec: TfEditCookie) -> HRESULT,
}

#[repr(C)]
pub struct ITfEditSession {
    pub lpVtbl: *const ITfEditSessionVtbl,
}

#[repr(C)]
pub struct ITfTextEditSinkVtbl {
    pub base: IUnknownVtbl,
    pub OnEndEdit: unsafe extern "system" fn(
        this: *mut c_void,
        pic: *mut ITfContext,
        ec_read_only: TfEditCookie,
        p_edit_record: *mut ITfEditRecord,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfEditRecordVtbl {
    pub base: IUnknownVtbl,
    pub GetSelectionStatus:
        unsafe extern "system" fn(this: *mut ITfEditRecord, pf_changed: *mut BOOL) -> HRESULT,
    pub GetTextAndPropertyUpdates: unsafe extern "system" fn(
        this: *mut ITfEditRecord,
        flags: u32,
        props: *const *const GUID,
        count: u32,
        pp_enum: *mut *mut c_void,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfEditRecord {
    pub lpVtbl: *const ITfEditRecordVtbl,
}

#[repr(C)]
pub struct ITfRangeVtbl {
    pub base: IUnknownVtbl,
    pub GetText: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        dw_flags: u32,
        pch_text: *mut u16,
        cch_max: u32,
        pcch: *mut u32,
    ) -> HRESULT,
    pub SetText: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        dw_flags: u32,
        pch_text: *const u16,
        cch: i32,
    ) -> HRESULT,
    pub GetFormattedText: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        pp: *mut *mut c_void,
    ) -> HRESULT,
    pub GetEmbedded: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        rguid_service: *const GUID,
        riid: *const GUID,
        ppunk: *mut *mut c_void,
    ) -> HRESULT,
    pub InsertEmbedded: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        dw_flags: u32,
        p_data: *mut c_void,
    ) -> HRESULT,
    pub ShiftStart: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        cch_req: i32,
        pcch: *mut i32,
        p_halt: *const TF_HALTCOND,
    ) -> HRESULT,
    pub ShiftEnd: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        cch_req: i32,
        pcch: *mut i32,
        p_halt: *const TF_HALTCOND,
    ) -> HRESULT,
    pub ShiftStartToRange: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        p_range: *mut ITfRange,
        a_pos: TfAnchor,
    ) -> HRESULT,
    pub ShiftEndToRange: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        p_range: *mut ITfRange,
        a_pos: TfAnchor,
    ) -> HRESULT,
    pub ShiftStartRegion: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        dir: TfShiftDir,
        pf_no_region: *mut BOOL,
    ) -> HRESULT,
    pub ShiftEndRegion: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        dir: TfShiftDir,
        pf_no_region: *mut BOOL,
    ) -> HRESULT,
    pub IsEmpty: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        pf_empty: *mut BOOL,
    ) -> HRESULT,
    pub Collapse: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        a_pos: TfAnchor,
    ) -> HRESULT,
    pub IsEqualStart: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        p_with: *mut ITfRange,
        a_pos: TfAnchor,
        pf_equal: *mut BOOL,
    ) -> HRESULT,
    pub IsEqualEnd: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        p_with: *mut ITfRange,
        a_pos: TfAnchor,
        pf_equal: *mut BOOL,
    ) -> HRESULT,
    pub CompareStart: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        p_with: *mut ITfRange,
        a_pos: TfAnchor,
        pl_result: *mut i32,
    ) -> HRESULT,
    pub CompareEnd: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        p_with: *mut ITfRange,
        a_pos: TfAnchor,
        pl_result: *mut i32,
    ) -> HRESULT,
    pub AdjustForInsert: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        cch_insert: u32,
        pf_ok: *mut BOOL,
    ) -> HRESULT,
    pub GetGravity: unsafe extern "system" fn(
        this: *mut ITfRange,
        pg_start: *mut i32,
        pg_end: *mut i32,
    ) -> HRESULT,
    pub SetGravity: unsafe extern "system" fn(
        this: *mut ITfRange,
        ec: TfEditCookie,
        g_start: i32,
        g_end: i32,
    ) -> HRESULT,
    pub Clone:
        unsafe extern "system" fn(this: *mut ITfRange, pp_clone: *mut *mut ITfRange) -> HRESULT,
    pub GetContext:
        unsafe extern "system" fn(this: *mut ITfRange, pp_ctx: *mut *mut ITfContext) -> HRESULT,
}

#[repr(C)]
pub struct ITfRange {
    pub lpVtbl: *const ITfRangeVtbl,
}

#[repr(C)]
pub struct ITfInsertAtSelectionVtbl {
    pub base: IUnknownVtbl,
    pub InsertTextAtSelection: unsafe extern "system" fn(
        this: *mut ITfInsertAtSelection,
        ec: TfEditCookie,
        dw_flags: u32,
        pch_text: *const u16,
        cch: i32,
        pp_range: *mut *mut ITfRange,
    ) -> HRESULT,
    pub InsertEmbeddedAtSelection: unsafe extern "system" fn(
        this: *mut ITfInsertAtSelection,
        ec: TfEditCookie,
        dw_flags: u32,
        p_data: *mut c_void,
        pp_range: *mut *mut ITfRange,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfInsertAtSelection {
    pub lpVtbl: *const ITfInsertAtSelectionVtbl,
}

#[repr(C)]
pub struct ITfKeystrokeMgrVtbl {
    pub base: IUnknownVtbl,
    pub AdviseKeyEventSink: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        tid: TfClientId,
        p_sink: *mut c_void,
        f_foreground: BOOL,
    ) -> HRESULT,
    pub UnadviseKeyEventSink:
        unsafe extern "system" fn(this: *mut ITfKeystrokeMgr, tid: TfClientId) -> HRESULT,
    pub GetForeground:
        unsafe extern "system" fn(this: *mut ITfKeystrokeMgr, pclsid: *mut GUID) -> HRESULT,
    pub TestKeyDown: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        wparam: WPARAM,
        lparam: LPARAM,
        pf_eaten: *mut BOOL,
    ) -> HRESULT,
    pub TestKeyUp: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        wparam: WPARAM,
        lparam: LPARAM,
        pf_eaten: *mut BOOL,
    ) -> HRESULT,
    pub KeyDown: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        wparam: WPARAM,
        lparam: LPARAM,
        pf_eaten: *mut BOOL,
    ) -> HRESULT,
    pub KeyUp: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        wparam: WPARAM,
        lparam: LPARAM,
        pf_eaten: *mut BOOL,
    ) -> HRESULT,
    pub GetPreservedKey: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        pic: *mut ITfContext,
        pprekey: *const TF_PRESERVEDKEY,
        pguid: *mut GUID,
    ) -> HRESULT,
    pub IsPreservedKey: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        rguid: *const GUID,
        pprekey: *const TF_PRESERVEDKEY,
        pf_registered: *mut BOOL,
    ) -> HRESULT,
    pub PreserveKey: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        tid: TfClientId,
        rguid: *const GUID,
        prekey: *const TF_PRESERVEDKEY,
        pch_desc: PCWSTR,
        cch_desc: u32,
    ) -> HRESULT,
    pub UnpreserveKey: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        rguid: *const GUID,
        pprekey: *const TF_PRESERVEDKEY,
    ) -> HRESULT,
    pub SetPreservedKeyDescription: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        rguid: *const GUID,
        pch_desc: PCWSTR,
        cch_desc: u32,
    ) -> HRESULT,
    pub GetPreservedKeyDescription: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        rguid: *const GUID,
        pbstr_desc: *mut BSTR,
    ) -> HRESULT,
    pub SimulatePreservedKey: unsafe extern "system" fn(
        this: *mut ITfKeystrokeMgr,
        pic: *mut ITfContext,
        rguid: *const GUID,
        pf_eaten: *mut BOOL,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfKeystrokeMgr {
    pub lpVtbl: *const ITfKeystrokeMgrVtbl,
}

#[repr(C)]
pub struct ITfKeyEventSinkVtbl {
    pub base: IUnknownVtbl,
    pub OnSetFocus: unsafe extern "system" fn(this: *mut c_void, f_foreground: BOOL) -> HRESULT,
    pub OnTestKeyDown: unsafe extern "system" fn(
        this: *mut c_void,
        pic: *mut ITfContext,
        wparam: WPARAM,
        lparam: LPARAM,
        pf_eaten: *mut BOOL,
    ) -> HRESULT,
    pub OnTestKeyUp: unsafe extern "system" fn(
        this: *mut c_void,
        pic: *mut ITfContext,
        wparam: WPARAM,
        lparam: LPARAM,
        pf_eaten: *mut BOOL,
    ) -> HRESULT,
    pub OnKeyDown: unsafe extern "system" fn(
        this: *mut c_void,
        pic: *mut ITfContext,
        wparam: WPARAM,
        lparam: LPARAM,
        pf_eaten: *mut BOOL,
    ) -> HRESULT,
    pub OnKeyUp: unsafe extern "system" fn(
        this: *mut c_void,
        pic: *mut ITfContext,
        wparam: WPARAM,
        lparam: LPARAM,
        pf_eaten: *mut BOOL,
    ) -> HRESULT,
    pub OnPreservedKey: unsafe extern "system" fn(
        this: *mut c_void,
        pic: *mut ITfContext,
        rguid: *const GUID,
        pf_eaten: *mut BOOL,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfSourceVtbl {
    pub base: IUnknownVtbl,
    pub AdviseSink: unsafe extern "system" fn(
        this: *mut ITfSource,
        riid: *const GUID,
        punk: *mut c_void,
        pdw_cookie: *mut u32,
    ) -> HRESULT,
    pub UnadviseSink: unsafe extern "system" fn(this: *mut ITfSource, dw_cookie: u32) -> HRESULT,
}

#[repr(C)]
pub struct ITfSource {
    pub lpVtbl: *const ITfSourceVtbl,
}

#[repr(C)]
pub struct ITfPropertyVtbl {
    pub base: IUnknownVtbl,
    pub GetType: unsafe extern "system" fn(this: *mut ITfProperty, pguid: *mut GUID) -> HRESULT,
    pub EnumRanges: unsafe extern "system" fn(
        this: *mut ITfProperty,
        ec: TfEditCookie,
        pp: *mut *mut c_void,
        p_target: *mut ITfRange,
    ) -> HRESULT,
    pub GetValue: unsafe extern "system" fn(
        this: *mut ITfProperty,
        ec: TfEditCookie,
        p_range: *mut ITfRange,
        pvar: *mut VARIANT,
    ) -> HRESULT,
    pub GetContext:
        unsafe extern "system" fn(this: *mut ITfProperty, pp_ctx: *mut *mut ITfContext) -> HRESULT,
    pub FindRange: unsafe extern "system" fn(
        this: *mut ITfProperty,
        ec: TfEditCookie,
        p_range: *mut ITfRange,
        pp_range: *mut *mut ITfRange,
        a_pos: TfAnchor,
    ) -> HRESULT,
    pub SetValueStore: unsafe extern "system" fn(
        this: *mut ITfProperty,
        ec: TfEditCookie,
        p_range: *mut ITfRange,
        p_store: *mut c_void,
    ) -> HRESULT,
    pub SetValue: unsafe extern "system" fn(
        this: *mut ITfProperty,
        ec: TfEditCookie,
        p_range: *mut ITfRange,
        pvar: *const VARIANT,
    ) -> HRESULT,
    pub Clear: unsafe extern "system" fn(
        this: *mut ITfProperty,
        ec: TfEditCookie,
        p_range: *mut ITfRange,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfProperty {
    pub lpVtbl: *const ITfPropertyVtbl,
}

#[repr(C)]
pub struct ITfReadOnlyPropertyVtbl {
    pub base: IUnknownVtbl,
    pub GetType:
        unsafe extern "system" fn(this: *mut ITfReadOnlyProperty, pguid: *mut GUID) -> HRESULT,
    pub EnumRanges: unsafe extern "system" fn(
        this: *mut ITfReadOnlyProperty,
        ec: TfEditCookie,
        pp: *mut *mut c_void,
        p_target: *mut ITfRange,
    ) -> HRESULT,
    pub GetValue: unsafe extern "system" fn(
        this: *mut ITfReadOnlyProperty,
        ec: TfEditCookie,
        p_range: *mut ITfRange,
        pvar: *mut VARIANT,
    ) -> HRESULT,
    pub GetContext: unsafe extern "system" fn(
        this: *mut ITfReadOnlyProperty,
        pp_ctx: *mut *mut ITfContext,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfReadOnlyProperty {
    pub lpVtbl: *const ITfReadOnlyPropertyVtbl,
}

#[repr(C)]
pub struct ITfInputScopeVtbl {
    pub base: IUnknownVtbl,
    pub GetInputScopes: unsafe extern "system" fn(
        this: *mut ITfInputScope,
        pprg: *mut *mut InputScope,
        pc_count: *mut u32,
    ) -> HRESULT,
    pub GetPhrase: unsafe extern "system" fn(
        this: *mut ITfInputScope,
        pp_phrases: *mut *mut BSTR,
        pc_count: *mut u32,
    ) -> HRESULT,
    pub GetRegularExpression:
        unsafe extern "system" fn(this: *mut ITfInputScope, pbstr: *mut BSTR) -> HRESULT,
    pub GetSRGS: unsafe extern "system" fn(this: *mut ITfInputScope, pbstr: *mut BSTR) -> HRESULT,
    pub GetXML: unsafe extern "system" fn(this: *mut ITfInputScope, pbstr: *mut BSTR) -> HRESULT,
}

#[repr(C)]
pub struct ITfInputScope {
    pub lpVtbl: *const ITfInputScopeVtbl,
}

#[repr(C)]
pub struct ITfCompartmentMgrVtbl {
    pub base: IUnknownVtbl,
    pub GetCompartment: unsafe extern "system" fn(
        this: *mut ITfCompartmentMgr,
        rguid: *const GUID,
        ppcomp: *mut *mut ITfCompartment,
    ) -> HRESULT,
    pub ClearCompartment: unsafe extern "system" fn(
        this: *mut ITfCompartmentMgr,
        tid: TfClientId,
        rguid: *const GUID,
    ) -> HRESULT,
    pub EnumCompartments:
        unsafe extern "system" fn(this: *mut ITfCompartmentMgr, pp: *mut *mut c_void) -> HRESULT,
}

#[repr(C)]
pub struct ITfCompartmentMgr {
    pub lpVtbl: *const ITfCompartmentMgrVtbl,
}

#[repr(C)]
pub struct ITfCompartmentVtbl {
    pub base: IUnknownVtbl,
    pub SetValue: unsafe extern "system" fn(
        this: *mut ITfCompartment,
        tid: TfClientId,
        pvar: *const VARIANT,
    ) -> HRESULT,
    pub GetValue:
        unsafe extern "system" fn(this: *mut ITfCompartment, pvar: *mut VARIANT) -> HRESULT,
}

#[repr(C)]
pub struct ITfCompartment {
    pub lpVtbl: *const ITfCompartmentVtbl,
}

#[repr(C)]
pub struct ITfCompartmentEventSinkVtbl {
    pub base: IUnknownVtbl,
    pub OnChange: unsafe extern "system" fn(this: *mut c_void, rguid: *const GUID) -> HRESULT,
}

#[repr(C)]
pub struct ITfDisplayAttributeProviderVtbl {
    pub base: IUnknownVtbl,
    pub EnumDisplayAttributeInfo:
        unsafe extern "system" fn(this: *mut c_void, pp_enum: *mut *mut c_void) -> HRESULT,
    pub GetDisplayAttributeInfo: unsafe extern "system" fn(
        this: *mut c_void,
        guid: *const GUID,
        pp_info: *mut *mut c_void,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfDisplayAttributeInfoVtbl {
    pub base: IUnknownVtbl,
    pub GetGUID: unsafe extern "system" fn(this: *mut c_void, pguid: *mut GUID) -> HRESULT,
    pub GetDescription: unsafe extern "system" fn(this: *mut c_void, pbstr: *mut BSTR) -> HRESULT,
    pub GetAttributeInfo:
        unsafe extern "system" fn(this: *mut c_void, pda: *mut TF_DISPLAYATTRIBUTE) -> HRESULT,
    pub SetAttributeInfo:
        unsafe extern "system" fn(this: *mut c_void, pda: *const TF_DISPLAYATTRIBUTE) -> HRESULT,
    pub Reset: unsafe extern "system" fn(this: *mut c_void) -> HRESULT,
}

#[repr(C)]
pub struct IEnumTfDisplayAttributeInfoVtbl {
    pub base: IUnknownVtbl,
    pub Clone: unsafe extern "system" fn(this: *mut c_void, pp_enum: *mut *mut c_void) -> HRESULT,
    pub Next: unsafe extern "system" fn(
        this: *mut c_void,
        ul_count: u32,
        rg_info: *mut *mut c_void,
        pc_fetched: *mut u32,
    ) -> HRESULT,
    pub Reset: unsafe extern "system" fn(this: *mut c_void) -> HRESULT,
    pub Skip: unsafe extern "system" fn(this: *mut c_void, ul_count: u32) -> HRESULT,
}

#[repr(C)]
pub struct ITfCategoryMgrVtbl {
    pub base: IUnknownVtbl,
    pub RegisterCategory: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rclsid: *const GUID,
        rcatid: *const GUID,
        rguid: *const GUID,
    ) -> HRESULT,
    pub UnregisterCategory: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rclsid: *const GUID,
        rcatid: *const GUID,
        rguid: *const GUID,
    ) -> HRESULT,
    pub EnumCategoriesInItem: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rguid: *const GUID,
        pp: *mut *mut c_void,
    ) -> HRESULT,
    pub EnumItemsInCategory: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rcatid: *const GUID,
        pp: *mut *mut c_void,
    ) -> HRESULT,
    pub FindClosestCategory: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rguid: *const GUID,
        pcatid: *mut GUID,
        ppcatid_list: *const *const GUID,
        ul_count: u32,
    ) -> HRESULT,
    pub RegisterGUIDDescription: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rclsid: *const GUID,
        rguid: *const GUID,
        pch_desc: PCWSTR,
        cch: u32,
    ) -> HRESULT,
    pub UnregisterGUIDDescription: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rclsid: *const GUID,
        rguid: *const GUID,
    ) -> HRESULT,
    pub GetGUIDDescription: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rguid: *const GUID,
        pbstr: *mut BSTR,
    ) -> HRESULT,
    pub RegisterGUIDDWORD: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rclsid: *const GUID,
        rguid: *const GUID,
        dw: u32,
    ) -> HRESULT,
    pub UnregisterGUIDDWORD: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rclsid: *const GUID,
        rguid: *const GUID,
    ) -> HRESULT,
    pub GetGUIDDWORD: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rguid: *const GUID,
        pdw: *mut u32,
    ) -> HRESULT,
    pub RegisterGUID: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        rguid: *const GUID,
        pguidatom: *mut TfGuidAtom,
    ) -> HRESULT,
    pub GetGUID: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        guidatom: TfGuidAtom,
        pguid: *mut GUID,
    ) -> HRESULT,
    pub IsEqualTfGuidAtom: unsafe extern "system" fn(
        this: *mut ITfCategoryMgr,
        guidatom: TfGuidAtom,
        rguid: *const GUID,
        pf_equal: *mut BOOL,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfCategoryMgr {
    pub lpVtbl: *const ITfCategoryMgrVtbl,
}

#[repr(C)]
pub struct ITfLangBarItemMgrVtbl {
    pub base: IUnknownVtbl,
    pub EnumItems:
        unsafe extern "system" fn(this: *mut ITfLangBarItemMgr, pp: *mut *mut c_void) -> HRESULT,
    pub GetItem: unsafe extern "system" fn(
        this: *mut ITfLangBarItemMgr,
        rguid: *const GUID,
        pp: *mut *mut c_void,
    ) -> HRESULT,
    pub AddItem:
        unsafe extern "system" fn(this: *mut ITfLangBarItemMgr, punk: *mut c_void) -> HRESULT,
    pub RemoveItem:
        unsafe extern "system" fn(this: *mut ITfLangBarItemMgr, punk: *mut c_void) -> HRESULT,
    pub AdviseItemSink: unsafe extern "system" fn(
        this: *mut ITfLangBarItemMgr,
        punk: *mut c_void,
        pdw_cookie: *mut u32,
        rguid_item: *const GUID,
    ) -> HRESULT,
    pub UnadviseItemSink:
        unsafe extern "system" fn(this: *mut ITfLangBarItemMgr, dw_cookie: u32) -> HRESULT,
    pub GetItemFloatingRect: unsafe extern "system" fn(
        this: *mut ITfLangBarItemMgr,
        dw_thread_id: u32,
        rguid: *const GUID,
        prc: *mut RECT,
    ) -> HRESULT,
    pub GetItemsStatus: unsafe extern "system" fn(
        this: *mut ITfLangBarItemMgr,
        ul_count: u32,
        prgguid: *const GUID,
        pdw_status: *mut u32,
    ) -> HRESULT,
    pub GetItemNum:
        unsafe extern "system" fn(this: *mut ITfLangBarItemMgr, pul_count: *mut u32) -> HRESULT,
    pub GetItems: unsafe extern "system" fn(
        this: *mut ITfLangBarItemMgr,
        ul_count: u32,
        pp_item: *mut *mut c_void,
        p_info: *mut TF_LANGBARITEMINFO,
        pdw_status: *mut u32,
        pc_fetched: *mut u32,
    ) -> HRESULT,
    pub AdviseItemsSink: unsafe extern "system" fn(
        this: *mut ITfLangBarItemMgr,
        ul_count: u32,
        ppunk: *mut *mut c_void,
        pguid_item: *const GUID,
        pdw_cookie: *mut u32,
    ) -> HRESULT,
    pub UnadviseItemsSink: unsafe extern "system" fn(
        this: *mut ITfLangBarItemMgr,
        ul_count: u32,
        pdw_cookie: *mut u32,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfLangBarItemMgr {
    pub lpVtbl: *const ITfLangBarItemMgrVtbl,
}

#[repr(C)]
pub struct ITfLangBarItemButtonVtbl {
    pub base: IUnknownVtbl,
    // ITfLangBarItem methods
    pub GetInfo:
        unsafe extern "system" fn(this: *mut c_void, p_info: *mut TF_LANGBARITEMINFO) -> HRESULT,
    pub GetStatus: unsafe extern "system" fn(this: *mut c_void, pdw_status: *mut u32) -> HRESULT,
    pub Show: unsafe extern "system" fn(this: *mut c_void, f_show: BOOL) -> HRESULT,
    pub GetTooltipString:
        unsafe extern "system" fn(this: *mut c_void, pbstr_tooltip: *mut BSTR) -> HRESULT,
    // ITfLangBarItemButton methods
    pub OnClick: unsafe extern "system" fn(
        this: *mut c_void,
        click: TfLBIClick,
        pt: POINT,
        prc_area: *const RECT,
    ) -> HRESULT,
    pub InitMenu: unsafe extern "system" fn(this: *mut c_void, p_menu: *mut ITfMenu) -> HRESULT,
    pub OnMenuSelect: unsafe extern "system" fn(this: *mut c_void, w_id: u32) -> HRESULT,
    pub GetIcon: unsafe extern "system" fn(this: *mut c_void, ph_icon: *mut HICON) -> HRESULT,
    pub GetText: unsafe extern "system" fn(this: *mut c_void, pbstr_text: *mut BSTR) -> HRESULT,
}

#[repr(C)]
pub struct ITfLangBarItemSinkVtbl {
    pub base: IUnknownVtbl,
    pub OnUpdate:
        unsafe extern "system" fn(this: *mut ITfLangBarItemSink, dw_flags: u32) -> HRESULT,
}

#[repr(C)]
pub struct ITfLangBarItemSink {
    pub lpVtbl: *const ITfLangBarItemSinkVtbl,
}

#[repr(C)]
pub struct ITfMenuVtbl {
    pub base: IUnknownVtbl,
    pub AddMenuItem: unsafe extern "system" fn(
        this: *mut ITfMenu,
        u_id: u32,
        dw_flags: u32,
        hbmp: HBITMAP,
        hbmp_mask: HBITMAP,
        pch: PCWSTR,
        cch: u32,
        pp_menu: *mut *mut ITfMenu,
    ) -> HRESULT,
}

#[repr(C)]
pub struct ITfMenu {
    pub lpVtbl: *const ITfMenuVtbl,
}

#[repr(C)]
pub struct ITfUIElementMgrVtbl {
    pub base: IUnknownVtbl,
    pub BeginUIElement: unsafe extern "system" fn(
        this: *mut ITfUIElementMgr,
        element: *mut c_void,
        pb_show: *mut BOOL,
        pdw_ui_element_id: *mut u32,
    ) -> HRESULT,
    pub UpdateUIElement:
        unsafe extern "system" fn(this: *mut ITfUIElementMgr, dw_ui_element_id: u32) -> HRESULT,
    pub EndUIElement:
        unsafe extern "system" fn(this: *mut ITfUIElementMgr, dw_ui_element_id: u32) -> HRESULT,
    pub GetUIElement: unsafe extern "system" fn(
        this: *mut ITfUIElementMgr,
        dw_ui_element_id: u32,
        pp_element: *mut *mut c_void,
    ) -> HRESULT,
    pub EnumUIElements:
        unsafe extern "system" fn(this: *mut ITfUIElementMgr, pp: *mut *mut c_void) -> HRESULT,
}

#[repr(C)]
pub struct ITfUIElementMgr {
    pub lpVtbl: *const ITfUIElementMgrVtbl,
}

#[repr(C)]
pub struct ITfCandidateListUIElementBehaviorVtbl {
    pub base: IUnknownVtbl,
    // ITfUIElement methods
    pub GetDescription:
        unsafe extern "system" fn(this: *mut c_void, pbstr_desc: *mut BSTR) -> HRESULT,
    pub GetGUID: unsafe extern "system" fn(this: *mut c_void, pguid: *mut GUID) -> HRESULT,
    pub Show: unsafe extern "system" fn(this: *mut c_void, b_show: BOOL) -> HRESULT,
    pub IsShown: unsafe extern "system" fn(this: *mut c_void, pb_show: *mut BOOL) -> HRESULT,
    // ITfCandidateListUIElement methods
    pub GetUpdatedFlags:
        unsafe extern "system" fn(this: *mut c_void, pdw_flags: *mut u32) -> HRESULT,
    pub GetDocumentMgr:
        unsafe extern "system" fn(this: *mut c_void, ppdim: *mut *mut ITfDocumentMgr) -> HRESULT,
    pub GetCount: unsafe extern "system" fn(this: *mut c_void, pu_count: *mut u32) -> HRESULT,
    pub GetSelection: unsafe extern "system" fn(this: *mut c_void, pu_index: *mut u32) -> HRESULT,
    pub GetString:
        unsafe extern "system" fn(this: *mut c_void, u_index: u32, pstr: *mut BSTR) -> HRESULT,
    pub GetPageIndex: unsafe extern "system" fn(
        this: *mut c_void,
        p_index: *mut u32,
        u_size: u32,
        pu_page_cnt: *mut u32,
    ) -> HRESULT,
    pub SetPageIndex:
        unsafe extern "system" fn(this: *mut c_void, p_index: *mut u32, u_page_cnt: u32) -> HRESULT,
    pub GetCurrentPage: unsafe extern "system" fn(this: *mut c_void, pu_page: *mut u32) -> HRESULT,
    // ITfCandidateListUIElementBehavior methods
    pub SetSelection: unsafe extern "system" fn(this: *mut c_void, n_index: u32) -> HRESULT,
    pub Finalize: unsafe extern "system" fn(this: *mut c_void) -> HRESULT,
    pub Abort: unsafe extern "system" fn(this: *mut c_void) -> HRESULT,
}

// -----------------------------------------------------------------------------
// Small Safe COM Helpers
// -----------------------------------------------------------------------------

/// Releases a non-null COM interface pointer.
///
/// # Safety
/// `ptr_val` must be null or a valid COM interface pointer whose vtable begins with `IUnknownVtbl`.
pub unsafe fn com_release<T>(ptr_val: *mut T) {
    if !ptr_val.is_null() {
        let unk = ptr_val.cast::<IUnknown>();
        ((*(*unk).lpVtbl).Release)(ptr_val.cast::<c_void>());
    }
}

/// Increments the COM reference count of a non-null interface pointer.
///
/// # Safety
/// `ptr_val` must be null or a valid COM interface pointer whose vtable begins with `IUnknownVtbl`.
pub unsafe fn com_add_ref<T>(ptr_val: *mut T) {
    if !ptr_val.is_null() {
        let unk = ptr_val.cast::<IUnknown>();
        ((*(*unk).lpVtbl).AddRef)(ptr_val.cast::<c_void>());
    }
}

/// Queries a COM interface pointer for `iid`.
///
/// # Safety
/// `src` must be null or a valid COM interface pointer whose vtable begins with `IUnknownVtbl`.
pub unsafe fn com_query_interface<Src, Dst>(src: *mut Src, iid: &GUID) -> Option<*mut Dst> {
    if src.is_null() {
        return None;
    }
    let mut out: *mut c_void = ptr::null_mut();
    let unk = src.cast::<IUnknown>();
    let hr = ((*(*unk).lpVtbl).QueryInterface)(src.cast::<c_void>(), iid, &mut out);
    if hr >= 0 && !out.is_null() {
        Some(out.cast::<Dst>())
    } else {
        None
    }
}

pub fn alloc_bstr(s: &str) -> BSTR {
    let utf16: Vec<u16> = s.encode_utf16().collect();
    // SAFETY: `utf16.as_ptr()` is valid for `utf16.len()` UTF-16 code units.
    unsafe { SysAllocStringLen(utf16.as_ptr(), utf16.len() as u32) }
}

pub fn make_variant_i4(val: i32) -> VARIANT {
    let mut v: VARIANT = unsafe { std::mem::zeroed() };
    unsafe {
        VariantInit(&mut v);
        v.Anonymous.Anonymous.vt = VT_I4;
        v.Anonymous.Anonymous.Anonymous.lVal = val;
    }
    v
}

pub fn variant_as_i4(v: &VARIANT) -> Option<i32> {
    // SAFETY: Reading `vt` tag first before accessing union field `lVal`.
    unsafe {
        if v.Anonymous.Anonymous.vt == VT_I4 {
            Some(v.Anonymous.Anonymous.Anonymous.lVal)
        } else {
            None
        }
    }
}
