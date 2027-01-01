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

//! Coarse JNI boundary for `akshar-core` (owned by Part 6: `integration`).
//!
//! Safety invariants:
//! - Engine lifetimes are managed through a generational [`HandleTable`] storing
//!   `Arc<AksharEngine>`, eliminating raw-pointer use-after-free across concurrent threads.
//! - Every `extern "system"` entrypoint wraps execution in `std::panic::catch_unwind`
//!   so no Rust panic can ever unwind across the JNI boundary.

pub mod mmap;

use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Arc, OnceLock, RwLock};

use akshar_core::{wire, AksharEngine, CancelToken, CoreError, ENGINE_ABI_VERSION};
use jni::objects::{JByteArray, JClass};
use jni::sys::{jbyteArray, jint, jlong};
use jni::JNIEnv;

struct EngineHandle {
    engine: Arc<AksharEngine>,
    cancel: Arc<CancelToken>,
}

#[derive(Default)]
struct HandleTable {
    next_id: u64,
    engines: HashMap<u64, EngineHandle>,
}

static HANDLES: OnceLock<RwLock<HandleTable>> = OnceLock::new();

fn handles() -> &'static RwLock<HandleTable> {
    HANDLES.get_or_init(|| RwLock::new(HandleTable::default()))
}

/// Inserts an engine into the generational handle table and returns its non-zero handle.
pub fn register_engine(engine: AksharEngine) -> u64 {
    let Ok(mut table) = handles().write() else {
        return 0;
    };
    table.next_id = table.next_id.wrapping_add(1).max(1);
    let id = table.next_id;
    table.engines.insert(
        id,
        EngineHandle {
            engine: Arc::new(engine),
            cancel: Arc::new(CancelToken::new()),
        },
    );
    id
}

/// Clones a shared handle to a live engine, or `None` if invalid/destroyed.
pub fn lookup_engine(handle: u64) -> Option<Arc<AksharEngine>> {
    let table = handles().read().ok()?;
    table.engines.get(&handle).map(|h| Arc::clone(&h.engine))
}

fn lookup_entry(handle: u64) -> Option<(Arc<AksharEngine>, Arc<CancelToken>)> {
    let table = handles().read().ok()?;
    table
        .engines
        .get(&handle)
        .map(|h| (Arc::clone(&h.engine), Arc::clone(&h.cancel)))
}

/// Removes an engine from the handle table and cancels any in-flight requests.
pub fn unregister_engine(handle: u64) -> bool {
    let Ok(mut table) = handles().write() else {
        return false;
    };
    if let Some(entry) = table.engines.remove(&handle) {
        entry.cancel.cancel_and_bump();
        true
    } else {
        false
    }
}

fn run_wire_call<F>(env: &JNIEnv, handle: jlong, req: JByteArray, f: F) -> jbyteArray
where
    F: FnOnce(&AksharEngine, &CancelToken, &[u8]) -> Vec<u8>,
{
    let response_bytes = match catch_unwind(AssertUnwindSafe(|| {
        let Ok(handle_u64) = u64::try_from(handle) else {
            return wire::encode_error_frame(&CoreError::InvalidHandle);
        };
        let Some((engine, cancel)) = lookup_entry(handle_u64) else {
            return wire::encode_error_frame(&CoreError::InvalidHandle);
        };
        let Ok(input) = env.convert_byte_array(req) else {
            return wire::encode_error_frame(&CoreError::InvalidWire("jni byte array read failed"));
        };
        f(&engine, &cancel, &input)
    })) {
        Ok(bytes) => bytes,
        Err(_) => wire::encode_error_frame(&CoreError::Internal("panic caught at JNI boundary")),
    };

    match env.byte_array_from_slice(&response_bytes) {
        Ok(arr) => arr.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// Returns [`ENGINE_ABI_VERSION`] so Kotlin verifies binary compatibility before enabling Rust.
#[no_mangle]
pub extern "system" fn Java_org_akshar_nativecore_AksharNativeBridge_nativeAbiVersion(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    ENGINE_ABI_VERSION as jint
}

/// Creates a skeleton stub engine handle for early integration testing (Part 6 replaces with asset load).
#[no_mangle]
pub extern "system" fn Java_org_akshar_nativecore_AksharNativeBridge_nativeCreateStubEngine(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    catch_unwind(|| register_engine(AksharEngine::stub()) as jlong).unwrap_or_default()
}

/// Destroys an engine handle safely; any concurrent in-flight calls finish on their cloned `Arc`.
#[no_mangle]
pub extern "system" fn Java_org_akshar_nativecore_AksharNativeBridge_nativeDestroyEngine(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(|| {
        if let Ok(id) = u64::try_from(handle) {
            unregister_engine(id);
        }
    });
}

/// Cooperative cancellation: bumps generation and returns the new generation id.
#[no_mangle]
pub extern "system" fn Java_org_akshar_nativecore_AksharNativeBridge_nativeCancelAll(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jlong {
    catch_unwind(|| {
        let Ok(id) = u64::try_from(handle) else {
            return 0;
        };
        lookup_entry(id).map_or(0, |(_, cancel)| cancel.cancel_and_bump() as jlong)
    })
    .unwrap_or_default()
}

/// Clears session-scoped caches (`RecognitionCache`) when an input field session ends.
#[no_mangle]
pub extern "system" fn Java_org_akshar_nativecore_AksharNativeBridge_nativeEndInputSession(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(|| {
        if let Ok(id) = u64::try_from(handle) {
            if let Some(engine) = lookup_engine(id) {
                engine.end_input_session();
            }
        }
    });
}

/// Single coarse per-keystroke suggestion call: packed `SuggestionRequest` in, packed response out.
#[no_mangle]
pub extern "system" fn Java_org_akshar_nativecore_AksharNativeBridge_nativeSuggest(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    req_bytes: JByteArray,
) -> jbyteArray {
    run_wire_call(&env, handle, req_bytes, |engine, cancel, input| {
        let result = wire::decode_suggestion_request(input).and_then(|req| {
            let check = (req.generation > 0).then(|| cancel.check_for(req.generation));
            engine.suggest(&req, check)
        });
        wire::encode_suggestion_response(&result)
    })
}

/// Single coarse per-swipe glide evaluation call: packed `GlideRequest` in, packed `GlideResult` out.
#[no_mangle]
pub extern "system" fn Java_org_akshar_nativecore_AksharNativeBridge_nativeEvaluateGlide(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    req_bytes: JByteArray,
) -> jbyteArray {
    run_wire_call(&env, handle, req_bytes, |engine, cancel, input| {
        let result = wire::decode_glide_request(input).and_then(|req| {
            let check = (req.generation > 0).then(|| cancel.check_for(req.generation));
            engine.evaluate_glide(&req, check)
        });
        wire::encode_glide_response(&result)
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use akshar_core::{FieldPolicy, InputMode, PrivacyMode, SuggestionRequest};

    #[test]
    fn handle_table_lifecycle_is_safe_on_double_destroy() {
        let h = register_engine(AksharEngine::stub());
        assert_ne!(h, 0);
        let engine = lookup_engine(h).expect("handle is live");

        let req = SuggestionRequest {
            mode: InputMode::RomanizedNepali,
            composing: String::from("namaste"),
            text_before_cursor: String::from("namaste"),
            text_after_cursor: String::new(),
            previous_word: None,
            previous_previous_word: None,
            max_candidates: 8,
            privacy: PrivacyMode::Normal,
            can_use_personal_data: false,
            field: FieldPolicy::default(),
            epoch_day: 20_818,
            generation: 0,
        };
        let packed = wire::encode_suggestion_request(&req);
        let out = engine.handle_wire_suggest(&packed, None);
        assert!(matches!(
            wire::decode_suggestion_response(&out),
            Err(CoreError::Unsupported { .. })
        ));

        assert!(unregister_engine(h));
        assert!(!unregister_engine(h));
        assert!(lookup_engine(h).is_none());
    }
}
