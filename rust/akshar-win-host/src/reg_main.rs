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

//! Standalone TSF registration utility (`akshar-win-reg.exe`).
//!
//! Commands:
//! - `install [--dll PATH] [--dll-x86 PATH]` (Administrator required)
//! - `uninstall` (Administrator required)
//! - `status` (read-only; no Administrator required)
//!
//! Touches ONLY Akshar's own COM CLSID keys (`HKLM\SOFTWARE\Classes\CLSID\{CLSID_AKSHAR_TIP}`
//! in native 64-bit and optional 32-bit WOW64 views), Akshar's Nepali (`ne-NP`, `0x0461`)
//! TSF language profile, and Akshar's TSF category registrations. Rolls back cleanly on
//! partial install failure.

#![cfg_attr(not(windows), forbid(unsafe_code))]

use std::env;
use std::path::PathBuf;
use std::process::ExitCode;

#[derive(Debug, Clone, PartialEq, Eq)]
enum Command {
    Install {
        dll_native: Option<PathBuf>,
        dll_x86: Option<PathBuf>,
    },
    Uninstall,
    Status,
    Help,
    Version,
}

fn parse_args<I: IntoIterator<Item = String>>(args: I) -> Result<Command, String> {
    let mut iter = args.into_iter();
    let Some(cmd) = iter.next() else {
        return Ok(Command::Help);
    };
    match cmd.as_str() {
        "install" => {
            let mut dll_native = None;
            let mut dll_x86 = None;
            while let Some(flag) = iter.next() {
                match flag.as_str() {
                    "--dll" | "--dll-x64" | "--dll-arm64" => {
                        let p = iter.next().ok_or(format!("{flag} requires a DLL path"))?;
                        dll_native = Some(PathBuf::from(p));
                    }
                    "--dll-x86" => {
                        let p = iter.next().ok_or("--dll-x86 requires a DLL path")?;
                        dll_x86 = Some(PathBuf::from(p));
                    }
                    other => return Err(format!("unknown install option: {other}")),
                }
            }
            Ok(Command::Install {
                dll_native,
                dll_x86,
            })
        }
        "uninstall" => {
            if let Some(extra) = iter.next() {
                return Err(format!("unexpected argument to uninstall: {extra}"));
            }
            Ok(Command::Uninstall)
        }
        "status" => {
            if let Some(extra) = iter.next() {
                return Err(format!("unexpected argument to status: {extra}"));
            }
            Ok(Command::Status)
        }
        "-h" | "--help" | "help" => Ok(Command::Help),
        "-V" | "--version" => Ok(Command::Version),
        other => Err(format!("unknown command: {other}")),
    }
}

fn print_usage() {
    println!("akshar-win-reg {}", env!("CARGO_PKG_VERSION"));
    println!("Usage:");
    println!("  akshar-win-reg install [--dll PATH] [--dll-x86 PATH]");
    println!("  akshar-win-reg uninstall");
    println!("  akshar-win-reg status");
}

fn main() -> ExitCode {
    let cmd = match parse_args(env::args().skip(1)) {
        Ok(c) => c,
        Err(msg) => {
            eprintln!("akshar-win-reg: {msg}");
            print_usage();
            return ExitCode::FAILURE;
        }
    };

    match cmd {
        Command::Help => {
            print_usage();
            return ExitCode::SUCCESS;
        }
        Command::Version => {
            println!("akshar-win-reg {}", env!("CARGO_PKG_VERSION"));
            return ExitCode::SUCCESS;
        }
        _ => {}
    }

    #[cfg(windows)]
    {
        match win_reg::run(cmd) {
            Ok(()) => ExitCode::SUCCESS,
            Err(err) => {
                eprintln!("akshar-win-reg: {err}");
                ExitCode::FAILURE
            }
        }
    }

    #[cfg(not(windows))]
    {
        let _ = cmd;
        eprintln!("akshar-win-reg: Windows TSF registration can only run on Windows");
        ExitCode::FAILURE
    }
}

#[cfg(windows)]
#[allow(unsafe_code, non_snake_case, dead_code)]
mod win_reg {
    use std::ffi::c_void;
    use std::path::{Path, PathBuf};
    use std::ptr;

    use akshar_win_proto::{
        GuidBytes, CLSID_AKSHAR_TIP, GUID_PROFILE_NEPALI, NEPALI_LANG_ID, PROFILE_DESCRIPTION,
        SERVICE_DESCRIPTION,
    };
    use windows_sys::core::{BOOL, GUID, HRESULT, PCWSTR};
    use windows_sys::Win32::Foundation::{ERROR_FILE_NOT_FOUND, ERROR_SUCCESS};
    use windows_sys::Win32::System::Com::{
        CoCreateInstance, CoInitializeEx, CoUninitialize, CLSCTX_INPROC_SERVER,
        COINIT_APARTMENTTHREADED,
    };
    use windows_sys::Win32::System::Registry::{
        RegCloseKey, RegCreateKeyExW, RegDeleteTreeW, RegOpenKeyExW, RegQueryValueExW,
        RegSetValueExW, HKEY, HKEY_LOCAL_MACHINE, KEY_READ, KEY_WOW64_32KEY, KEY_WOW64_64KEY,
        KEY_WRITE, REG_SZ,
    };
    use windows_sys::Win32::UI::Input::KeyboardAndMouse::HKL;
    use windows_sys::Win32::UI::TextServices::{
        CLSID_TF_CategoryMgr, CLSID_TF_InputProcessorProfiles, GUID_TFCAT_DISPLAYATTRIBUTEPROVIDER,
        GUID_TFCAT_TIPCAP_COMLESS, GUID_TFCAT_TIPCAP_IMMERSIVESUPPORT,
        GUID_TFCAT_TIPCAP_INPUTMODECOMPARTMENT, GUID_TFCAT_TIPCAP_SYSTRAYSUPPORT,
        GUID_TFCAT_TIPCAP_UIELEMENTENABLED, GUID_TFCAT_TIP_KEYBOARD, TF_INPUTPROCESSORPROFILE,
        TF_PROFILETYPE_INPUTPROCESSOR,
    };

    use super::Command;

    const IID_ITF_INPUT_PROCESSOR_PROFILES: GUID =
        GUID::from_u128(0x1f02b6c5_7842_4ee6_8a0b_9a24183a95ca);
    const IID_ITF_INPUT_PROCESSOR_PROFILE_MGR: GUID =
        GUID::from_u128(0x71c6e74c_0f28_11d8_a82a_00065b84435c);
    const IID_ITF_CATEGORY_MGR: GUID = GUID::from_u128(0xc3acefb5_f69d_4905_938f_fcadcf4be830);

    const fn to_win_guid(g: GuidBytes) -> GUID {
        GUID::from_u128(g.to_u128())
    }

    /// TSF categories registered for Akshar.
    /// Deliberately omits `GUID_TFCAT_TIPCAP_SECUREMODE` so Windows keeps Akshar
    /// out of lock-screen and secure password contexts by policy.
    fn akshar_categories() -> &'static [GUID] {
        &[
            GUID_TFCAT_TIP_KEYBOARD,
            GUID_TFCAT_TIPCAP_IMMERSIVESUPPORT,
            GUID_TFCAT_TIPCAP_SYSTRAYSUPPORT,
            GUID_TFCAT_TIPCAP_UIELEMENTENABLED,
            GUID_TFCAT_TIPCAP_INPUTMODECOMPARTMENT,
            GUID_TFCAT_DISPLAYATTRIBUTEPROVIDER,
            GUID_TFCAT_TIPCAP_COMLESS,
        ]
    }

    #[repr(C)]
    struct IUnknownVtbl {
        QueryInterface:
            unsafe extern "system" fn(*mut c_void, *const GUID, *mut *mut c_void) -> HRESULT,
        AddRef: unsafe extern "system" fn(*mut c_void) -> u32,
        Release: unsafe extern "system" fn(*mut c_void) -> u32,
    }

    #[repr(C)]
    struct IUnknown {
        lpVtbl: *const IUnknownVtbl,
    }

    #[repr(C)]
    struct ITfInputProcessorProfilesVtbl {
        base: IUnknownVtbl,
        Register: unsafe extern "system" fn(*mut ITfInputProcessorProfiles, *const GUID) -> HRESULT,
        Unregister:
            unsafe extern "system" fn(*mut ITfInputProcessorProfiles, *const GUID) -> HRESULT,
    }

    #[repr(C)]
    struct ITfInputProcessorProfiles {
        lpVtbl: *const ITfInputProcessorProfilesVtbl,
    }

    #[repr(C)]
    struct ITfInputProcessorProfileMgrVtbl {
        base: IUnknownVtbl,
        ActivateProfile: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            u32,
            u16,
            *const GUID,
            *const GUID,
            HKL,
            u32,
        ) -> HRESULT,
        DeactivateProfile: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            u32,
            u16,
            *const GUID,
            *const GUID,
            HKL,
            u32,
        ) -> HRESULT,
        GetProfile: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            u32,
            u16,
            *const GUID,
            *const GUID,
            HKL,
            *mut TF_INPUTPROCESSORPROFILE,
        ) -> HRESULT,
        EnumProfiles: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            u16,
            *mut *mut c_void,
        ) -> HRESULT,
        ReleaseInputProcessor: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            *const GUID,
            u32,
        ) -> HRESULT,
        RegisterProfile: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            *const GUID,
            u16,
            *const GUID,
            PCWSTR,
            u32,
            PCWSTR,
            u32,
            u32,
            HKL,
            u32,
            BOOL,
            u32,
        ) -> HRESULT,
        UnregisterProfile: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            *const GUID,
            u16,
            *const GUID,
            u32,
        ) -> HRESULT,
        GetActiveProfile: unsafe extern "system" fn(
            *mut ITfInputProcessorProfileMgr,
            *const GUID,
            *mut TF_INPUTPROCESSORPROFILE,
        ) -> HRESULT,
    }

    #[repr(C)]
    struct ITfInputProcessorProfileMgr {
        lpVtbl: *const ITfInputProcessorProfileMgrVtbl,
    }

    #[repr(C)]
    struct ITfCategoryMgrVtbl {
        base: IUnknownVtbl,
        RegisterCategory: unsafe extern "system" fn(
            *mut ITfCategoryMgr,
            *const GUID,
            *const GUID,
            *const GUID,
        ) -> HRESULT,
        UnregisterCategory: unsafe extern "system" fn(
            *mut ITfCategoryMgr,
            *const GUID,
            *const GUID,
            *const GUID,
        ) -> HRESULT,
    }

    #[repr(C)]
    struct ITfCategoryMgr {
        lpVtbl: *const ITfCategoryMgrVtbl,
    }

    struct ComGuard;
    impl ComGuard {
        fn init() -> Result<Self, String> {
            let hr = unsafe { CoInitializeEx(ptr::null(), COINIT_APARTMENTTHREADED as u32) };
            if hr < 0 {
                return Err(format!(
                    "CoInitializeEx failed (HRESULT 0x{:08X})",
                    hr as u32
                ));
            }
            Ok(Self)
        }
    }
    impl Drop for ComGuard {
        fn drop(&mut self) {
            unsafe {
                CoUninitialize();
            }
        }
    }

    unsafe fn com_release<T>(p: *mut T) {
        if !p.is_null() {
            let u = p.cast::<IUnknown>();
            ((*(*u).lpVtbl).Release)(p.cast::<c_void>());
        }
    }

    pub fn run(cmd: Command) -> Result<(), String> {
        match cmd {
            Command::Install {
                dll_native,
                dll_x86,
            } => install(dll_native, dll_x86),
            Command::Uninstall => uninstall(),
            Command::Status => status(),
            Command::Help | Command::Version => Ok(()),
        }
    }

    fn resolve_default_dll(explicit: Option<PathBuf>) -> Result<PathBuf, String> {
        let candidate = match explicit {
            Some(p) => p,
            None => {
                let exe = std::env::current_exe()
                    .map_err(|e| format!("cannot locate current executable: {e}"))?;
                let dir = exe
                    .parent()
                    .ok_or_else(|| "executable has no parent directory".to_string())?;
                dir.join("akshar_tsf.dll")
            }
        };
        let abs = std::fs::canonicalize(&candidate).unwrap_or(candidate);
        if !abs.is_file() {
            return Err(format!("akshar_tsf.dll not found at {}", abs.display()));
        }
        Ok(strip_verbatim_prefix(abs))
    }

    fn strip_verbatim_prefix(p: PathBuf) -> PathBuf {
        let s = p.to_string_lossy();
        if let Some(rest) = s.strip_prefix(r"\\?\") {
            PathBuf::from(rest)
        } else {
            p
        }
    }

    fn install(dll_native: Option<PathBuf>, dll_x86: Option<PathBuf>) -> Result<(), String> {
        let native_path = resolve_default_dll(dll_native)?;
        let x86_path = match dll_x86 {
            Some(p) => Some(resolve_default_dll(Some(p))?),
            None => {
                let sibling = native_path
                    .parent()
                    .map(|d| d.join("x86").join("akshar_tsf.dll"));
                sibling.filter(|p| p.is_file()).map(strip_verbatim_prefix)
            }
        };

        let _com = ComGuard::init()?;

        // Step 1: Register COM CLSID InprocServer32 (native 64-bit view, plus optional 32-bit WOW64 view).
        let native_view = if cfg!(target_pointer_width = "64") {
            KEY_WOW64_64KEY
        } else {
            KEY_WOW64_32KEY
        };
        if let Err(err) = write_clsid_registration(&native_path, native_view) {
            return Err(format!(
                "failed writing COM CLSID registration (run as Administrator): {err}"
            ));
        }
        if let Some(ref p32) = x86_path {
            if let Err(err) = write_clsid_registration(p32, KEY_WOW64_32KEY) {
                let _ = delete_clsid_registration(native_view);
                return Err(format!(
                    "failed writing 32-bit COM CLSID registration: {err}"
                ));
            }
        }

        // Step 2: Register TSF Nepali (ne-NP) profile and categories; roll back everything on error.
        if let Err(err) = register_tsf_profile_and_categories(&native_path) {
            let _ = unregister_tsf_profile_and_categories();
            let _ = delete_clsid_registration(KEY_WOW64_64KEY);
            let _ = delete_clsid_registration(KEY_WOW64_32KEY);
            return Err(err);
        }

        println!("Installed Akshar TSF keyboard successfully.");
        println!("  CLSID:   {}", CLSID_AKSHAR_TIP.to_braced_string());
        println!(
            "  Profile: {} (ne-NP 0x{:04X})",
            GUID_PROFILE_NEPALI.to_braced_string(),
            NEPALI_LANG_ID
        );
        println!("  DLL:     {}", native_path.display());
        if let Some(ref p32) = x86_path {
            println!("  DLL x86: {}", p32.display());
        }
        Ok(())
    }

    fn uninstall() -> Result<(), String> {
        let _com = ComGuard::init()?;
        let mut errors = Vec::new();

        if let Err(e) = unregister_tsf_profile_and_categories() {
            errors.push(e);
        }
        if let Err(e) = delete_clsid_registration(KEY_WOW64_64KEY) {
            errors.push(format!("64-bit CLSID cleanup: {e}"));
        }
        if let Err(e) = delete_clsid_registration(KEY_WOW64_32KEY) {
            errors.push(format!("32-bit CLSID cleanup: {e}"));
        }

        if errors.is_empty() {
            println!(
                "Uninstalled Akshar TSF keyboard cleanly ({}).",
                CLSID_AKSHAR_TIP.to_braced_string()
            );
            Ok(())
        } else {
            Err(errors.join("; "))
        }
    }

    fn status() -> Result<(), String> {
        let _com = ComGuard::init()?;
        let clsid = CLSID_AKSHAR_TIP.to_braced_string();
        let dll64 = read_clsid_inproc_path(KEY_WOW64_64KEY);
        let dll32 = read_clsid_inproc_path(KEY_WOW64_32KEY);
        let profile_ok = check_profile_registered();

        println!("Akshar TSF Registration Status");
        println!("  CLSID:         {clsid}");
        println!(
            "  64-bit DLL:    {}",
            dll64.as_deref().unwrap_or("<not registered>")
        );
        if let Some(ref p) = dll64 {
            println!("  64-bit exists: {}", Path::new(p).is_file());
        }
        println!(
            "  32-bit DLL:    {}",
            dll32.as_deref().unwrap_or("<not registered>")
        );
        println!(
            "  ne-NP Profile: {}",
            if profile_ok {
                "registered"
            } else {
                "not registered"
            }
        );
        Ok(())
    }

    fn write_clsid_registration(dll_path: &Path, view_flag: u32) -> Result<(), String> {
        let clsid = CLSID_AKSHAR_TIP.to_braced_string();
        let clsid_key_path = format!(r"SOFTWARE\Classes\CLSID\{clsid}");
        let inproc_key_path = format!(r"{clsid_key_path}\InprocServer32");

        let clsid_key = create_hklm_key(&clsid_key_path, view_flag)?;
        let res1 = set_reg_sz(clsid_key, None, SERVICE_DESCRIPTION);
        unsafe {
            RegCloseKey(clsid_key);
        }
        res1?;

        let inproc_key = create_hklm_key(&inproc_key_path, view_flag)?;
        let dll_str = dll_path.to_string_lossy();
        let res2 = set_reg_sz(inproc_key, None, &dll_str);
        let res3 = set_reg_sz(inproc_key, Some("ThreadingModel"), "Apartment");
        unsafe {
            RegCloseKey(inproc_key);
        }
        res2?;
        res3?;
        Ok(())
    }

    fn delete_clsid_registration(view_flag: u32) -> Result<(), String> {
        let parent_wide = to_wide_nul(r"SOFTWARE\Classes\CLSID");
        let sub_wide = to_wide_nul(&CLSID_AKSHAR_TIP.to_braced_string());
        let mut parent: HKEY = ptr::null_mut();
        let open = unsafe {
            RegOpenKeyExW(
                HKEY_LOCAL_MACHINE,
                parent_wide.as_ptr(),
                0,
                KEY_WRITE | view_flag,
                &mut parent,
            )
        };
        if open == ERROR_FILE_NOT_FOUND {
            return Ok(());
        }
        if open != ERROR_SUCCESS {
            return Err(format!("RegOpenKeyExW failed with error {open}"));
        }
        let del = unsafe { RegDeleteTreeW(parent, sub_wide.as_ptr()) };
        unsafe {
            RegCloseKey(parent);
        }
        if del == ERROR_SUCCESS || del == ERROR_FILE_NOT_FOUND {
            Ok(())
        } else {
            Err(format!("RegDeleteTreeW failed with error {del}"))
        }
    }

    fn read_clsid_inproc_path(view_flag: u32) -> Option<String> {
        let sub = format!(
            r"SOFTWARE\Classes\CLSID\{}\InprocServer32",
            CLSID_AKSHAR_TIP.to_braced_string()
        );
        let sub_wide = to_wide_nul(&sub);
        let mut hkey: HKEY = ptr::null_mut();
        let open = unsafe {
            RegOpenKeyExW(
                HKEY_LOCAL_MACHINE,
                sub_wide.as_ptr(),
                0,
                KEY_READ | view_flag,
                &mut hkey,
            )
        };
        if open != ERROR_SUCCESS || hkey.is_null() {
            return None;
        }
        let mut reg_type: u32 = 0;
        let mut byte_len: u32 = 0;
        let q1 = unsafe {
            RegQueryValueExW(
                hkey,
                ptr::null(),
                ptr::null(),
                &mut reg_type,
                ptr::null_mut(),
                &mut byte_len,
            )
        };
        if q1 != ERROR_SUCCESS || reg_type != REG_SZ || byte_len == 0 || byte_len > 32_768 {
            unsafe {
                RegCloseKey(hkey);
            }
            return None;
        }
        let mut buf = vec![0u16; (byte_len as usize).div_ceil(2)];
        let q2 = unsafe {
            RegQueryValueExW(
                hkey,
                ptr::null(),
                ptr::null(),
                &mut reg_type,
                buf.as_mut_ptr().cast::<u8>(),
                &mut byte_len,
            )
        };
        unsafe {
            RegCloseKey(hkey);
        }
        if q2 != ERROR_SUCCESS {
            return None;
        }
        while buf.last() == Some(&0) {
            buf.pop();
        }
        Some(String::from_utf16_lossy(&buf))
    }

    fn create_hklm_key(subkey: &str, view_flag: u32) -> Result<HKEY, String> {
        let wide = to_wide_nul(subkey);
        let mut hkey: HKEY = ptr::null_mut();
        let mut disp: u32 = 0;
        let rc = unsafe {
            RegCreateKeyExW(
                HKEY_LOCAL_MACHINE,
                wide.as_ptr(),
                0,
                ptr::null(),
                0,
                KEY_WRITE | view_flag,
                ptr::null(),
                &mut hkey,
                &mut disp,
            )
        };
        if rc != ERROR_SUCCESS || hkey.is_null() {
            return Err(format!("RegCreateKeyExW({subkey}) failed with error {rc}"));
        }
        Ok(hkey)
    }

    fn set_reg_sz(hkey: HKEY, name: Option<&str>, value: &str) -> Result<(), String> {
        let name_wide = name.map(to_wide_nul);
        let val_wide = to_wide_nul(value);
        let rc = unsafe {
            RegSetValueExW(
                hkey,
                name_wide.as_ref().map_or(ptr::null(), |v| v.as_ptr()),
                0,
                REG_SZ,
                val_wide.as_ptr().cast::<u8>(),
                (val_wide.len() * std::mem::size_of::<u16>()) as u32,
            )
        };
        if rc != ERROR_SUCCESS {
            return Err(format!("RegSetValueExW failed with error {rc}"));
        }
        Ok(())
    }

    fn register_tsf_profile_and_categories(dll_path: &Path) -> Result<(), String> {
        let clsid = to_win_guid(CLSID_AKSHAR_TIP);
        let profile_guid = to_win_guid(GUID_PROFILE_NEPALI);

        let mut mgr_raw: *mut c_void = ptr::null_mut();
        let hr = unsafe {
            CoCreateInstance(
                &CLSID_TF_InputProcessorProfiles,
                ptr::null_mut(),
                CLSCTX_INPROC_SERVER,
                &IID_ITF_INPUT_PROCESSOR_PROFILE_MGR,
                &mut mgr_raw,
            )
        };
        if hr < 0 || mgr_raw.is_null() {
            return Err(format!(
                "CoCreateInstance(ITfInputProcessorProfileMgr) failed: 0x{:08X}",
                hr as u32
            ));
        }
        let mgr = mgr_raw.cast::<ITfInputProcessorProfileMgr>();
        let desc: Vec<u16> = PROFILE_DESCRIPTION.encode_utf16().collect();
        let icon_str = dll_path.to_string_lossy();
        let icon_wide: Vec<u16> = icon_str.encode_utf16().collect();

        let hr_reg = unsafe {
            ((*(*mgr).lpVtbl).RegisterProfile)(
                mgr,
                &clsid,
                NEPALI_LANG_ID,
                &profile_guid,
                desc.as_ptr(),
                desc.len() as u32,
                icon_wide.as_ptr(),
                icon_wide.len() as u32,
                0,
                ptr::null_mut(),
                0,
                1,
                0,
            )
        };
        unsafe {
            com_release(mgr);
        }
        if hr_reg < 0 {
            return Err(format!(
                "ITfInputProcessorProfileMgr::RegisterProfile failed: 0x{:08X}",
                hr_reg as u32
            ));
        }

        let mut cat_raw: *mut c_void = ptr::null_mut();
        let hr_cat = unsafe {
            CoCreateInstance(
                &CLSID_TF_CategoryMgr,
                ptr::null_mut(),
                CLSCTX_INPROC_SERVER,
                &IID_ITF_CATEGORY_MGR,
                &mut cat_raw,
            )
        };
        if hr_cat < 0 || cat_raw.is_null() {
            return Err(format!(
                "CoCreateInstance(ITfCategoryMgr) failed: 0x{:08X}",
                hr_cat as u32
            ));
        }
        let cat = cat_raw.cast::<ITfCategoryMgr>();
        for catid in akshar_categories() {
            let hr_one = unsafe { ((*(*cat).lpVtbl).RegisterCategory)(cat, &clsid, catid, &clsid) };
            if hr_one < 0 {
                unsafe {
                    com_release(cat);
                }
                return Err(format!(
                    "ITfCategoryMgr::RegisterCategory failed: 0x{:08X}",
                    hr_one as u32
                ));
            }
        }
        unsafe {
            com_release(cat);
        }
        Ok(())
    }

    fn unregister_tsf_profile_and_categories() -> Result<(), String> {
        let clsid = to_win_guid(CLSID_AKSHAR_TIP);
        let profile_guid = to_win_guid(GUID_PROFILE_NEPALI);

        let mut cat_raw: *mut c_void = ptr::null_mut();
        if unsafe {
            CoCreateInstance(
                &CLSID_TF_CategoryMgr,
                ptr::null_mut(),
                CLSCTX_INPROC_SERVER,
                &IID_ITF_CATEGORY_MGR,
                &mut cat_raw,
            )
        } >= 0
            && !cat_raw.is_null()
        {
            let cat = cat_raw.cast::<ITfCategoryMgr>();
            for catid in akshar_categories() {
                unsafe {
                    let _ = ((*(*cat).lpVtbl).UnregisterCategory)(cat, &clsid, catid, &clsid);
                }
            }
            unsafe {
                com_release(cat);
            }
        }

        let mut mgr_raw: *mut c_void = ptr::null_mut();
        if unsafe {
            CoCreateInstance(
                &CLSID_TF_InputProcessorProfiles,
                ptr::null_mut(),
                CLSCTX_INPROC_SERVER,
                &IID_ITF_INPUT_PROCESSOR_PROFILE_MGR,
                &mut mgr_raw,
            )
        } >= 0
            && !mgr_raw.is_null()
        {
            let mgr = mgr_raw.cast::<ITfInputProcessorProfileMgr>();
            unsafe {
                let _ = ((*(*mgr).lpVtbl).UnregisterProfile)(
                    mgr,
                    &clsid,
                    NEPALI_LANG_ID,
                    &profile_guid,
                    0,
                );
                com_release(mgr);
            }
        }

        // Also remove the top-level CLSID entry from TSF TIP list via ITfInputProcessorProfiles::Unregister.
        let mut prof_raw: *mut c_void = ptr::null_mut();
        if unsafe {
            CoCreateInstance(
                &CLSID_TF_InputProcessorProfiles,
                ptr::null_mut(),
                CLSCTX_INPROC_SERVER,
                &IID_ITF_INPUT_PROCESSOR_PROFILES,
                &mut prof_raw,
            )
        } >= 0
            && !prof_raw.is_null()
        {
            let prof = prof_raw.cast::<ITfInputProcessorProfiles>();
            unsafe {
                let _ = ((*(*prof).lpVtbl).Unregister)(prof, &clsid);
                com_release(prof);
            }
        }

        Ok(())
    }

    fn check_profile_registered() -> bool {
        let clsid = to_win_guid(CLSID_AKSHAR_TIP);
        let profile_guid = to_win_guid(GUID_PROFILE_NEPALI);
        let mut mgr_raw: *mut c_void = ptr::null_mut();
        if unsafe {
            CoCreateInstance(
                &CLSID_TF_InputProcessorProfiles,
                ptr::null_mut(),
                CLSCTX_INPROC_SERVER,
                &IID_ITF_INPUT_PROCESSOR_PROFILE_MGR,
                &mut mgr_raw,
            )
        } < 0
            || mgr_raw.is_null()
        {
            return false;
        }
        let mgr = mgr_raw.cast::<ITfInputProcessorProfileMgr>();
        let mut profile: TF_INPUTPROCESSORPROFILE = unsafe { std::mem::zeroed() };
        let hr = unsafe {
            ((*(*mgr).lpVtbl).GetProfile)(
                mgr,
                TF_PROFILETYPE_INPUTPROCESSOR,
                NEPALI_LANG_ID,
                &clsid,
                &profile_guid,
                ptr::null_mut(),
                &mut profile,
            )
        };
        unsafe {
            com_release(mgr);
        }
        hr >= 0
    }

    fn to_wide_nul(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::{parse_args, Command};
    use std::path::PathBuf;

    #[test]
    fn cli_argument_parsing_covers_install_uninstall_and_status() {
        assert_eq!(parse_args(["status".to_string()]).unwrap(), Command::Status);
        assert_eq!(
            parse_args(["uninstall".to_string()]).unwrap(),
            Command::Uninstall
        );
        assert_eq!(
            parse_args([
                "install".to_string(),
                "--dll".to_string(),
                "C:\\Akshar\\akshar_tsf.dll".to_string(),
                "--dll-x86".to_string(),
                "C:\\Akshar\\x86\\akshar_tsf.dll".to_string(),
            ])
            .unwrap(),
            Command::Install {
                dll_native: Some(PathBuf::from("C:\\Akshar\\akshar_tsf.dll")),
                dll_x86: Some(PathBuf::from("C:\\Akshar\\x86\\akshar_tsf.dll")),
            }
        );
        assert!(parse_args(["bogus".to_string()]).is_err());
    }
}
