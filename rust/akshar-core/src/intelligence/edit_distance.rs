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

//! Weighted Damerau-Levenshtein distance (optimal string alignment variant) on UTF-16 code units.
//!
//! Mirrors `WeightedEditDistance.kt`.

/// Returned when the distance exceeds the requested bound.
pub const EXCEEDED: f64 = f64::MAX;

/// Sentinel passed as `previous` to insertion/deletion callbacks at index 0 (no prior code unit).
pub const NO_PREV_CHAR: u16 = 0;

/// Reusable scratch buffers for zero-allocation repeated distance calls.
#[derive(Debug, Default)]
pub struct EditDistanceScratch {
    pub buf0: Vec<f64>,
    pub buf1: Vec<f64>,
    pub buf2: Vec<f64>,
    pub a_utf16: Vec<u16>,
    pub b_utf16: Vec<u16>,
}

impl EditDistanceScratch {
    pub fn with_capacity(max_len: usize) -> Self {
        let cap = max_len + 1;
        Self {
            buf0: vec![0.0; cap],
            buf1: vec![0.0; cap],
            buf2: vec![0.0; cap],
            a_utf16: Vec::with_capacity(max_len),
            b_utf16: Vec::with_capacity(max_len),
        }
    }

    pub fn ensure_row_len(&mut self, needed: usize) {
        if self.buf0.len() < needed {
            self.buf0.resize(needed, 0.0);
        }
        if self.buf1.len() < needed {
            self.buf1.resize(needed, 0.0);
        }
        if self.buf2.len() < needed {
            self.buf2.resize(needed, 0.0);
        }
    }
}

/// Computes weighted Damerau-Levenshtein distance on UTF-16 slices reusing caller row buffers.
///
/// `buf0`, `buf1`, and `buf2` must each have length at least `b.len() + 1`.
#[allow(clippy::too_many_arguments)]
pub fn distance_utf16_with_bufs<FS, FI, FD>(
    a: &[u16],
    b: &[u16],
    max_cost: f64,
    buf0: &mut [f64],
    buf1: &mut [f64],
    buf2: &mut [f64],
    mut substitution: FS,
    mut insertion: FI,
    mut deletion: FD,
    transposition: f64,
) -> f64
where
    FS: FnMut(u16, u16) -> f64,
    FI: FnMut(u16, u16) -> f64,
    FD: FnMut(u16, u16) -> f64,
{
    let n = a.len();
    let m = b.len();

    let mut prev_prev = buf0;
    let mut prev = buf1;
    let mut cur = buf2;

    prev[0] = 0.0;
    for j in 1..=m {
        let prev_b = if j >= 2 { b[j - 2] } else { NO_PREV_CHAR };
        prev[j] = prev[j - 1] + insertion(b[j - 1], prev_b);
    }

    for i in 1..=n {
        let ca = a[i - 1];
        let prev_a = if i >= 2 { a[i - 2] } else { NO_PREV_CHAR };
        let del_cost = deletion(ca, prev_a);
        cur[0] = prev[0] + del_cost;
        let mut row_min = cur[0];
        for j in 1..=m {
            let cb = b[j - 1];
            let mut best = prev[j - 1] + if ca == cb { 0.0 } else { substitution(ca, cb) };
            let del = prev[j] + del_cost;
            if del < best {
                best = del;
            }
            let prev_b = if j >= 2 { b[j - 2] } else { NO_PREV_CHAR };
            let ins = cur[j - 1] + insertion(cb, prev_b);
            if ins < best {
                best = ins;
            }
            if i >= 2 && j >= 2 && ca == b[j - 2] && a[i - 2] == cb && ca != cb {
                let t = prev_prev[j - 2] + transposition;
                if t < best {
                    best = t;
                }
            }
            cur[j] = best;
            if best < row_min {
                row_min = best;
            }
        }
        if row_min > max_cost {
            return EXCEEDED;
        }
        let tmp = prev_prev;
        prev_prev = prev;
        prev = cur;
        cur = tmp;
    }

    let d = prev[m];
    if d > max_cost {
        EXCEEDED
    } else {
        d
    }
}

/// Computes weighted Damerau-Levenshtein distance between two UTF-8 strings on UTF-16 code units,
/// using caller-provided scratch buffers to avoid allocations.
#[allow(clippy::too_many_arguments)]
pub fn distance_with_scratch<FS, FI, FD>(
    a: &str,
    b: &str,
    max_cost: f64,
    scratch: &mut EditDistanceScratch,
    substitution: FS,
    insertion: FI,
    deletion: FD,
    transposition: f64,
) -> f64
where
    FS: FnMut(u16, u16) -> f64,
    FI: FnMut(u16, u16) -> f64,
    FD: FnMut(u16, u16) -> f64,
{
    scratch.a_utf16.clear();
    scratch.a_utf16.extend(a.encode_utf16());
    scratch.b_utf16.clear();
    scratch.b_utf16.extend(b.encode_utf16());
    let needed = scratch.b_utf16.len() + 1;
    scratch.ensure_row_len(needed);
    distance_utf16_with_bufs(
        &scratch.a_utf16,
        &scratch.b_utf16,
        max_cost,
        &mut scratch.buf0,
        &mut scratch.buf1,
        &mut scratch.buf2,
        substitution,
        insertion,
        deletion,
        transposition,
    )
}

/// Zero-allocation stack-buffered variant of [`distance`] for typical short words (< 64 UTF-16
/// code units), falling back to heap allocation for longer inputs.
#[allow(clippy::too_many_arguments)]
pub fn distance<FS, FI, FD>(
    a: &str,
    b: &str,
    max_cost: f64,
    substitution: FS,
    insertion: FI,
    deletion: FD,
    transposition: f64,
) -> f64
where
    FS: FnMut(u16, u16) -> f64,
    FI: FnMut(u16, u16) -> f64,
    FD: FnMut(u16, u16) -> f64,
{
    const STACK_CAP: usize = 64;
    let mut a_stack = [0u16; STACK_CAP];
    let mut b_stack = [0u16; STACK_CAP];
    let mut a_len = 0usize;
    let mut b_len = 0usize;
    let mut fits = true;
    for u in a.encode_utf16() {
        if a_len < STACK_CAP {
            a_stack[a_len] = u;
            a_len += 1;
        } else {
            fits = false;
            break;
        }
    }
    if fits {
        for u in b.encode_utf16() {
            if b_len < STACK_CAP - 1 {
                b_stack[b_len] = u;
                b_len += 1;
            } else {
                fits = false;
                break;
            }
        }
    }
    if fits {
        let mut b0 = [0.0f64; STACK_CAP];
        let mut b1 = [0.0f64; STACK_CAP];
        let mut b2 = [0.0f64; STACK_CAP];
        return distance_utf16_with_bufs(
            &a_stack[..a_len],
            &b_stack[..b_len],
            max_cost,
            &mut b0[..=b_len],
            &mut b1[..=b_len],
            &mut b2[..=b_len],
            substitution,
            insertion,
            deletion,
            transposition,
        );
    }
    let a_u16: Vec<u16> = a.encode_utf16().collect();
    let b_u16: Vec<u16> = b.encode_utf16().collect();
    let needed = b_u16.len() + 1;
    let mut b0 = vec![0.0; needed];
    let mut b1 = vec![0.0; needed];
    let mut b2 = vec![0.0; needed];
    distance_utf16_with_bufs(
        &a_u16,
        &b_u16,
        max_cost,
        &mut b0,
        &mut b1,
        &mut b2,
        substitution,
        insertion,
        deletion,
        transposition,
    )
}
