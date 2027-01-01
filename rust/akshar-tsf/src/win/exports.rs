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

//! DLL entrypoints and COM `IClassFactory` implementation for `akshar_tsf.dll`.
//!
//! Exports (also pinned undecorated in `exports.def` across x64, x86, and ARM64):
//! - `DllMain`
//! - `DllGetClassObject`
//! - `DllCanUnloadNow`
//! - `DllRegisterServer` (returns `E_NOTIMPL`; `akshar-win-reg.exe` owns registration)
//! - `DllUnregisterServer` (returns `E_NOTIMPL`; `akshar-win-reg.exe` owns registration)

use std::ffi::c_void;
use std::ptr;
use std::sync::atomic::{AtomicPtr, AtomicU32, Ordering};

use akshar_win_proto::CLSID_AKSHAR_TIP;
use windows_sys::core::{BOOL, GUID, HRESULT};
use windows_sys::Win32::Foundation::{
    CLASS_E_CLASSNOTAVAILABLE, CLASS_E_NOAGGREGATION, E_INVALIDARG, E_NOINTERFACE, E_NOTIMPL,
    E_POINTER, HMODULE, S_FALSE, S_OK,
};
use windows_sys::Win32::System::LibraryLoader::DisableThreadLibraryCalls;

use crate::win::com::{
    com_query_interface, com_release, guid_eq, to_win_guid, IClassFactoryVtbl, IUnknownVtbl,
    IID_ICLASSFACTORY, IID_IUNKNOWN,
};
use crate::win::tip::AksharTip;
use crate::win::{com_boundary, com_u32_boundary};

const DLL_PROCESS_ATTACH: u32 = 1;

static DLL_MODULE: AtomicPtr<c_void> = AtomicPtr::new(ptr::null_mut());
static MODULE_REF_COUNT: AtomicU32 = AtomicU32::new(0);

/// Increments the DLL active object / server lock reference count.
#[inline]
pub fn module_add_ref() {
    MODULE_REF_COUNT.fetch_add(1, Ordering::Relaxed);
}

/// Decrements the DLL active object / server lock reference count.
#[inline]
pub fn module_release() {
    let mut cur = MODULE_REF_COUNT.load(Ordering::Acquire);
    while cur > 0 {
        match MODULE_REF_COUNT.compare_exchange_weak(
            cur,
            cur - 1,
            Ordering::AcqRel,
            Ordering::Acquire,
        ) {
            Ok(_) => break,
            Err(next) => cur = next,
        }
    }
}

/// Returns the cached `HMODULE` of `akshar_tsf.dll`.
#[inline]
pub fn dll_module() -> HMODULE {
    DLL_MODULE.load(Ordering::Acquire)
}

#[repr(C)]
struct AksharClassFactory {
    vtbl: *const IClassFactoryVtbl,
    ref_count: AtomicU32,
}

static CLASS_FACTORY_VTBL: IClassFactoryVtbl = IClassFactoryVtbl {
    base: IUnknownVtbl {
        QueryInterface: cf_query_interface,
        AddRef: cf_add_ref,
        Release: cf_release,
    },
    CreateInstance: cf_create_instance,
    LockServer: cf_lock_server,
};

impl AksharClassFactory {
    fn create() -> *mut Self {
        module_add_ref();
        Box::into_raw(Box::new(Self {
            vtbl: &CLASS_FACTORY_VTBL,
            ref_count: AtomicU32::new(1),
        }))
    }
}

unsafe extern "system" fn cf_query_interface(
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
        if guid_eq(iid, &IID_IUNKNOWN) || guid_eq(iid, &IID_ICLASSFACTORY) {
            let obj = &*(this.cast::<AksharClassFactory>());
            obj.ref_count.fetch_add(1, Ordering::Relaxed);
            *ppv = this;
            S_OK
        } else {
            E_NOINTERFACE
        }
    })
}

unsafe extern "system" fn cf_add_ref(this: *mut c_void) -> u32 {
    com_u32_boundary(1, || {
        if this.is_null() {
            return 0;
        }
        let obj = &*(this.cast::<AksharClassFactory>());
        obj.ref_count.fetch_add(1, Ordering::Relaxed) + 1
    })
}

unsafe extern "system" fn cf_release(this: *mut c_void) -> u32 {
    com_u32_boundary(0, || {
        if this.is_null() {
            return 0;
        }
        let obj = &*(this.cast::<AksharClassFactory>());
        let prev = obj.ref_count.fetch_sub(1, Ordering::AcqRel);
        if prev == 1 {
            drop(Box::from_raw(this.cast::<AksharClassFactory>()));
            module_release();
            0
        } else {
            prev.saturating_sub(1)
        }
    })
}

unsafe extern "system" fn cf_create_instance(
    _this: *mut c_void,
    punk_outer: *mut c_void,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if ppv.is_null() {
            return E_POINTER;
        }
        *ppv = ptr::null_mut();
        if riid.is_null() {
            return E_INVALIDARG;
        }
        if !punk_outer.is_null() {
            return CLASS_E_NOAGGREGATION;
        }

        let tip = AksharTip::create(dll_module());
        let qi = com_query_interface::<AksharTip, c_void>(tip, &*riid);
        com_release(tip);

        match qi {
            Some(iface) => {
                *ppv = iface;
                S_OK
            }
            None => E_NOINTERFACE,
        }
    })
}

unsafe extern "system" fn cf_lock_server(_this: *mut c_void, flock: BOOL) -> HRESULT {
    com_boundary(|| {
        if flock != 0 {
            module_add_ref();
        } else {
            module_release();
        }
        S_OK
    })
}

/// Standard Win32 DLL entry point.
///
/// # Safety
/// Invoked by the Windows loader with valid `HMODULE` and reason flags.
#[no_mangle]
pub unsafe extern "system" fn DllMain(hinst: HMODULE, reason: u32, _reserved: *mut c_void) -> BOOL {
    if reason == DLL_PROCESS_ATTACH {
        DLL_MODULE.store(hinst, Ordering::Release);
        let _ = DisableThreadLibraryCalls(hinst);
    }
    1
}

/// Standard COM class factory entrypoint exported by `akshar_tsf.dll`.
///
/// # Safety
/// `rclsid`, `riid`, and `ppv` must follow COM `DllGetClassObject` pointer rules.
#[no_mangle]
pub unsafe extern "system" fn DllGetClassObject(
    rclsid: *const GUID,
    riid: *const GUID,
    ppv: *mut *mut c_void,
) -> HRESULT {
    com_boundary(|| {
        if ppv.is_null() {
            return E_POINTER;
        }
        *ppv = ptr::null_mut();
        if rclsid.is_null() || riid.is_null() {
            return E_INVALIDARG;
        }

        let expected = to_win_guid(CLSID_AKSHAR_TIP);
        if !guid_eq(&*rclsid, &expected) {
            return CLASS_E_CLASSNOTAVAILABLE;
        }

        let factory = AksharClassFactory::create();
        let hr = cf_query_interface(factory.cast::<c_void>(), riid, ppv);
        cf_release(factory.cast::<c_void>());
        hr
    })
}

/// Standard COM unload query exported by `akshar_tsf.dll`.
///
/// # Safety
/// Invoked by COM via the standard `DllCanUnloadNow` ABI.
#[no_mangle]
pub unsafe extern "system" fn DllCanUnloadNow() -> HRESULT {
    com_boundary(|| {
        if MODULE_REF_COUNT.load(Ordering::Acquire) == 0 {
            S_OK
        } else {
            S_FALSE
        }
    })
}

/// Self-registration is intentionally handled by the standalone `akshar-win-reg.exe`
/// tool rather than `regsvr32` so registration touches only Akshar's own keys and
/// rolls back cleanly on failure.
///
/// # Safety
/// Invoked by COM / `regsvr32` via the standard `DllRegisterServer` ABI.
#[no_mangle]
pub unsafe extern "system" fn DllRegisterServer() -> HRESULT {
    com_boundary(|| E_NOTIMPL)
}

/// Companion to [`DllRegisterServer`]; use `akshar-win-reg.exe uninstall`.
///
/// # Safety
/// Invoked by COM / `regsvr32` via the standard `DllUnregisterServer` ABI.
#[no_mangle]
pub unsafe extern "system" fn DllUnregisterServer() -> HRESULT {
    com_boundary(|| E_NOTIMPL)
}
