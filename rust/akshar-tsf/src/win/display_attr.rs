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

//! TSF `ITfDisplayAttributeInfo` and `IEnumTfDisplayAttributeInfo` COM objects
//! providing underline styling for Akshar composing text.

use std::ffi::c_void;
use std::ptr;
use std::sync::atomic::{AtomicU32, Ordering};

use akshar_win_proto::{GUID_DISPLAY_ATTR_CONVERTED, GUID_DISPLAY_ATTR_INPUT};
use windows_sys::core::{BSTR, GUID, HRESULT};
use windows_sys::Win32::Foundation::{
    E_INVALIDARG, E_NOINTERFACE, E_OUTOFMEMORY, E_POINTER, S_FALSE, S_OK,
};
use windows_sys::Win32::UI::TextServices::{
    TF_ATTR_INPUT, TF_ATTR_TARGET_CONVERTED, TF_CT_NONE, TF_DA_COLOR, TF_DA_COLOR_0,
    TF_DISPLAYATTRIBUTE, TF_LS_DOT, TF_LS_SOLID,
};

use crate::win::com::{
    alloc_bstr, guid_eq, to_win_guid, IEnumTfDisplayAttributeInfoVtbl, ITfDisplayAttributeInfoVtbl,
    IUnknownVtbl, IID_IENUM_TF_DISPLAY_ATTRIBUTE_INFO, IID_ITF_DISPLAY_ATTRIBUTE_INFO,
    IID_IUNKNOWN,
};
use crate::win::exports::{module_add_ref, module_release};
use crate::win::{com_boundary, com_u32_boundary};

fn default_da_color() -> TF_DA_COLOR {
    TF_DA_COLOR {
        r#type: TF_CT_NONE,
        Anonymous: TF_DA_COLOR_0 { nIndex: 0 },
    }
}

/// Default display attribute for active composing text (dotted underline, app theme colors).
pub fn input_display_attribute() -> TF_DISPLAYATTRIBUTE {
    TF_DISPLAYATTRIBUTE {
        crText: default_da_color(),
        crBk: default_da_color(),
        lsStyle: TF_LS_DOT,
        fBoldLine: 0,
        crLine: default_da_color(),
        bAttr: TF_ATTR_INPUT,
    }
}

/// Default display attribute for converted/selected composition text (solid underline).
pub fn converted_display_attribute() -> TF_DISPLAYATTRIBUTE {
    TF_DISPLAYATTRIBUTE {
        crText: default_da_color(),
        crBk: default_da_color(),
        lsStyle: TF_LS_SOLID,
        fBoldLine: 1,
        crLine: default_da_color(),
        bAttr: TF_ATTR_TARGET_CONVERTED,
    }
}

#[repr(C)]
pub struct AksharDisplayAttrInfo {
    vtbl: *const ITfDisplayAttributeInfoVtbl,
    ref_count: AtomicU32,
    guid: GUID,
    desc: &'static str,
    default_attr: TF_DISPLAYATTRIBUTE,
    current_attr: TF_DISPLAYATTRIBUTE,
}

static DISPLAY_ATTR_INFO_VTBL: ITfDisplayAttributeInfoVtbl = ITfDisplayAttributeInfoVtbl {
    base: IUnknownVtbl {
        QueryInterface: info_query_interface,
        AddRef: info_add_ref,
        Release: info_release,
    },
    GetGUID: info_get_guid,
    GetDescription: info_get_description,
    GetAttributeInfo: info_get_attribute_info,
    SetAttributeInfo: info_set_attribute_info,
    Reset: info_reset,
};

impl AksharDisplayAttrInfo {
    pub fn create_for_guid(guid: &GUID) -> Option<*mut c_void> {
        let g_input = to_win_guid(GUID_DISPLAY_ATTR_INPUT);
        let g_conv = to_win_guid(GUID_DISPLAY_ATTR_CONVERTED);
        let (desc, attr) = if guid_eq(guid, &g_input) {
            ("Akshar Input", input_display_attribute())
        } else if guid_eq(guid, &g_conv) {
            ("Akshar Converted", converted_display_attribute())
        } else {
            return None;
        };

        module_add_ref();
        let obj = Box::new(Self {
            vtbl: &DISPLAY_ATTR_INFO_VTBL,
            ref_count: AtomicU32::new(1),
            guid: *guid,
            desc,
            default_attr: attr,
            current_attr: attr,
        });
        Some(Box::into_raw(obj).cast::<c_void>())
    }
}

unsafe extern "system" fn info_query_interface(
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
        if guid_eq(iid, &IID_IUNKNOWN) || guid_eq(iid, &IID_ITF_DISPLAY_ATTRIBUTE_INFO) {
            let obj = &*(this.cast::<AksharDisplayAttrInfo>());
            obj.ref_count.fetch_add(1, Ordering::Relaxed);
            *ppv = this;
            S_OK
        } else {
            E_NOINTERFACE
        }
    })
}

unsafe extern "system" fn info_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        let obj = &*(this.cast::<AksharDisplayAttrInfo>());
        obj.ref_count.fetch_add(1, Ordering::Relaxed) + 1
    })
}

unsafe extern "system" fn info_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        let obj = &*(this.cast::<AksharDisplayAttrInfo>());
        let prev = obj.ref_count.fetch_sub(1, Ordering::AcqRel);
        if prev == 1 {
            drop(Box::from_raw(this.cast::<AksharDisplayAttrInfo>()));
            module_release();
            0
        } else {
            prev.saturating_sub(1)
        }
    })
}

unsafe extern "system" fn info_get_guid(this: *mut c_void, pguid: *mut GUID) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pguid.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharDisplayAttrInfo>());
        *pguid = obj.guid;
        S_OK
    })
}

unsafe extern "system" fn info_get_description(this: *mut c_void, pbstr: *mut BSTR) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pbstr.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharDisplayAttrInfo>());
        let bstr = alloc_bstr(obj.desc);
        if bstr.is_null() {
            return E_OUTOFMEMORY;
        }
        *pbstr = bstr;
        S_OK
    })
}

unsafe extern "system" fn info_get_attribute_info(
    this: *mut c_void,
    pda: *mut TF_DISPLAYATTRIBUTE,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pda.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharDisplayAttrInfo>());
        *pda = obj.current_attr;
        S_OK
    })
}

unsafe extern "system" fn info_set_attribute_info(
    this: *mut c_void,
    pda: *const TF_DISPLAYATTRIBUTE,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pda.is_null() {
            return E_INVALIDARG;
        }
        let obj = &mut *(this.cast::<AksharDisplayAttrInfo>());
        obj.current_attr = *pda;
        S_OK
    })
}

unsafe extern "system" fn info_reset(this: *mut c_void) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = &mut *(this.cast::<AksharDisplayAttrInfo>());
        obj.current_attr = obj.default_attr;
        S_OK
    })
}

// -----------------------------------------------------------------------------
// IEnumTfDisplayAttributeInfo
// -----------------------------------------------------------------------------

#[repr(C)]
pub struct AksharDisplayAttrEnum {
    vtbl: *const IEnumTfDisplayAttributeInfoVtbl,
    ref_count: AtomicU32,
    index: usize,
}

static DISPLAY_ATTR_ENUM_VTBL: IEnumTfDisplayAttributeInfoVtbl = IEnumTfDisplayAttributeInfoVtbl {
    base: IUnknownVtbl {
        QueryInterface: enum_query_interface,
        AddRef: enum_add_ref,
        Release: enum_release,
    },
    Clone: enum_clone,
    Next: enum_next,
    Reset: enum_reset,
    Skip: enum_skip,
};

impl AksharDisplayAttrEnum {
    pub fn create(start_index: usize) -> *mut c_void {
        module_add_ref();
        Box::into_raw(Box::new(Self {
            vtbl: &DISPLAY_ATTR_ENUM_VTBL,
            ref_count: AtomicU32::new(1),
            index: start_index.min(2),
        }))
        .cast::<c_void>()
    }
}

unsafe extern "system" fn enum_query_interface(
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
        if guid_eq(iid, &IID_IUNKNOWN) || guid_eq(iid, &IID_IENUM_TF_DISPLAY_ATTRIBUTE_INFO) {
            let obj = &*(this.cast::<AksharDisplayAttrEnum>());
            obj.ref_count.fetch_add(1, Ordering::Relaxed);
            *ppv = this;
            S_OK
        } else {
            E_NOINTERFACE
        }
    })
}

unsafe extern "system" fn enum_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        let obj = &*(this.cast::<AksharDisplayAttrEnum>());
        obj.ref_count.fetch_add(1, Ordering::Relaxed) + 1
    })
}

unsafe extern "system" fn enum_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        let obj = &*(this.cast::<AksharDisplayAttrEnum>());
        let prev = obj.ref_count.fetch_sub(1, Ordering::AcqRel);
        if prev == 1 {
            drop(Box::from_raw(this.cast::<AksharDisplayAttrEnum>()));
            module_release();
            0
        } else {
            prev.saturating_sub(1)
        }
    })
}

unsafe extern "system" fn enum_clone(this: *mut c_void, pp_enum: *mut *mut c_void) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || pp_enum.is_null() {
            return E_INVALIDARG;
        }
        let obj = &*(this.cast::<AksharDisplayAttrEnum>());
        *pp_enum = AksharDisplayAttrEnum::create(obj.index);
        S_OK
    })
}

unsafe extern "system" fn enum_next(
    this: *mut c_void,
    ul_count: u32,
    rg_info: *mut *mut c_void,
    pc_fetched: *mut u32,
) -> HRESULT {
    com_boundary(|| {
        if this.is_null() || (ul_count > 0 && rg_info.is_null()) {
            return E_INVALIDARG;
        }
        let obj = &mut *(this.cast::<AksharDisplayAttrEnum>());
        let guids = [
            to_win_guid(GUID_DISPLAY_ATTR_INPUT),
            to_win_guid(GUID_DISPLAY_ATTR_CONVERTED),
        ];
        let mut fetched = 0u32;
        while fetched < ul_count && obj.index < guids.len() {
            if let Some(item) = AksharDisplayAttrInfo::create_for_guid(&guids[obj.index]) {
                *rg_info.add(fetched as usize) = item;
                fetched += 1;
            }
            obj.index += 1;
        }
        if !pc_fetched.is_null() {
            *pc_fetched = fetched;
        }
        if fetched == ul_count {
            S_OK
        } else {
            S_FALSE
        }
    })
}

unsafe extern "system" fn enum_reset(this: *mut c_void) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = &mut *(this.cast::<AksharDisplayAttrEnum>());
        obj.index = 0;
        S_OK
    })
}

unsafe extern "system" fn enum_skip(this: *mut c_void, ul_count: u32) -> HRESULT {
    com_boundary(|| {
        if this.is_null() {
            return E_INVALIDARG;
        }
        let obj = &mut *(this.cast::<AksharDisplayAttrEnum>());
        let target = obj.index.saturating_add(ul_count as usize);
        if target <= 2 {
            obj.index = target;
            S_OK
        } else {
            obj.index = 2;
            S_FALSE
        }
    })
}
