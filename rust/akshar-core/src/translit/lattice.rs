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

//! Beam-search phonetic syllable lattice for out-of-vocabulary Romanized Nepali words.
//!
//! Mirrors `PhoneticSyllableLattice.kt`.

use std::collections::HashSet;

use crate::translit::unicode::{normalize_devanagari, VIRAMA, VOWEL_SIGN_VOCALIC_R};

/// One generated Devanagari spelling and its log-score.
#[derive(Debug, Clone, PartialEq)]
pub struct GeneratedSpelling {
    pub text: String,
    pub log_score: f64,
}

#[derive(Clone, Copy)]
struct Opt {
    text: &'static str,
    weight: f64,
}

/// Exact precomputed `ln(w)` matching OpenJDK / FDLIBM `Math.log` for all fixed lattice weights,
/// avoiding runtime `libm` calls and platform-dependent 1-ULP tie-break differences.
#[inline]
fn ln_weight(w: f64) -> f64 {
    match w.to_bits() {
        0x3fc3333333333333 => f64::from_bits(0xbffe5a9a7c3ac418), // 0.15
        0x3fc70a3d70a3d70a => f64::from_bits(0xbffb6fd079fe314a), // 0.18
        0x3fc999999999999a => f64::from_bits(0xbff9c041f7ed8d33), // 0.20
        0x3fd0000000000000 => f64::from_bits(0xbff62e42fefa39ef), // 0.25
        0x3fd3333333333333 => f64::from_bits(0xbff34378fcbda721), // 0.30
        0x3fd6666666666666 => f64::from_bits(0xbff0cc1248b56ccc), // 0.35
        0x3fd999999999999a => f64::from_bits(0xbfed5240f0e0e077), // 0.40
        0x3fdae147ae147ae1 => f64::from_bits(0xbfebc2908cf1b3fa), // 0.42
        0x3fdccccccccccccd => f64::from_bits(0xbfe98d60031b821b), // 0.45
        0x3fe0000000000000 => f64::from_bits(0xbfe62e42fefa39ef), // 0.50
        0x3fe199999999999a => f64::from_bits(0xbfe3217b0fd2b116), // 0.55
        0x3fe3333333333333 => f64::from_bits(0xbfe058aefa811452), // 0.60
        0x3fe4cccccccccccd => f64::from_bits(0xbfdb91f28212ba02), // 0.65
        0x3fe5c28f5c28f5c3 => f64::from_bits(0xbfd8aeb1af986dcb), // 0.68
        0x3fe6666666666666 => f64::from_bits(0xbfd6d3c324e13f50), // 0.70
        0x3fe70a3d70a3d70a => f64::from_bits(0xbfd50635ec0fdd69), // 0.72
        0x3fe8000000000000 => f64::from_bits(0xbfd269621134db92), // 0.75
        0x3fe999999999999a => f64::from_bits(0xbfcc8ff7c79a9a20), // 0.80
        0x3fea3d70a3d70a3d => f64::from_bits(0xbfc966d721d6f61b), // 0.82
        0x3feb333333333333 => f64::from_bits(0xbfc4cd6b97964179), // 0.85
        0x3fec28f5c28f5c29 => f64::from_bits(0xbfc05cd80afc76be), // 0.88
        0x3feccccccccccccd => f64::from_bits(0xbfbaf8e8210a415c), // 0.90
        0x3fee666666666666 => f64::from_bits(0xbfaa431d5bcc193e), // 0.95
        0x3ff0000000000000 => 0.0,                                // 1.00
        _ => w.ln(),
    }
}

impl Opt {
    #[inline]
    fn log_weight(self) -> f64 {
        ln_weight(self.weight)
    }
}

enum LatticeUnit {
    Cons {
        latin: &'static str,
        options: &'static [Opt],
        nasal_modifiers: &'static [Opt],
    },
    Vow {
        latin: &'static str,
        matra: &'static [Opt],
        independent: &'static [Opt],
    },
}

struct State {
    text: String,
    score: f64,
    pending_consonant: bool,
    skip_next: bool,
}

const BEAM_WIDTH: usize = 48;

const NASAL_VOWEL_PATTERNS: &[&str] = &["aaun", "aun", "aen", "ain"];

const VOWEL_PATTERNS: &[&str] = &[
    "aai", "aau", "aa", "ai", "au", "ae", "ao", "ee", "ii", "oo", "uu", "ei", "ou", "ia", "iu",
    "ui", "eo", "oe", "a", "i", "u", "e", "o",
];

const CONSONANT_PATTERNS: &[&str] = &[
    "ksh", "chh", "shr", "kx", "kh", "gh", "ch", "jh", "th", "dh", "ph", "bh", "sh", "gy", "jn",
    "k", "g", "c", "j", "t", "d", "n", "p", "f", "b", "m", "y", "r", "l", "v", "w", "s", "h", "x",
    "q", "z",
];

const SANSKRIT_X_INITIAL_STEMS: &[&str] = &[
    "xetra", "xama", "xamta", "xaya", "xatri", "xetri", "xiti", "xati",
];

const SANSKRIT_JN_PREFIXES: &[&str] = &[
    "", "a", "vi", "bi", "san", "sam", "pra", "su", "abhi", "anu", "upa", "pari",
];

const OPT_EMPTY: &[Opt] = &[];
const OPT_EMPTY_STR: &[Opt] = &[Opt {
    text: "",
    weight: 1.0,
}];
const NASAL_MEDIAL: &[Opt] = &[
    Opt {
        text: "\u{0902}",
        weight: 0.5,
    },
    Opt {
        text: "\u{0901}",
        weight: 0.3,
    },
];
const NASAL_FINAL: &[Opt] = &[
    Opt {
        text: "\u{0902}",
        weight: 0.3,
    },
    Opt {
        text: "\u{0901}",
        weight: 0.2,
    },
];
const NASAL_FINAL_NG: &[Opt] = &[
    Opt {
        text: "\u{0902}",
        weight: 0.35,
    },
    Opt {
        text: "\u{0901}",
        weight: 0.2,
    },
];
const OPT_HARU: &[Opt] = &[
    Opt {
        text: "\u{0939}\u{0930}\u{0942}",
        weight: 0.95,
    },
    Opt {
        text: "\u{0939}\u{0930}\u{0941}",
        weight: 0.35,
    },
];
const OPT_FINAL_NG: &[Opt] = &[
    Opt {
        text: "\u{0919}",
        weight: 0.9,
    },
    Opt {
        text: "\u{0919}\u{094D}\u{0917}",
        weight: 0.3,
    },
];

const OPT_KSH: &[Opt] = &[Opt {
    text: "\u{0915}\u{094D}\u{0937}",
    weight: 1.0,
}];
const OPT_CHH: &[Opt] = &[Opt {
    text: "\u{091B}",
    weight: 1.0,
}];
const OPT_SHR: &[Opt] = &[
    Opt {
        text: "\u{0936}\u{094D}\u{0930}",
        weight: 1.0,
    },
    Opt {
        text: "\u{0938}\u{094D}\u{0930}",
        weight: 0.3,
    },
];
const OPT_KX_SANSKRIT: &[Opt] = &[
    Opt {
        text: "\u{0915}\u{094D}\u{0937}",
        weight: 0.95,
    },
    Opt {
        text: "\u{0915}\u{094D}\u{091B}",
        weight: 0.35,
    },
];
const OPT_KX_CHAT: &[Opt] = &[
    Opt {
        text: "\u{0915}\u{094D}\u{091B}",
        weight: 0.95,
    },
    Opt {
        text: "\u{0915}\u{094D}\u{0937}",
        weight: 0.35,
    },
];
const OPT_KH: &[Opt] = &[Opt {
    text: "\u{0916}",
    weight: 1.0,
}];
const OPT_GH: &[Opt] = &[Opt {
    text: "\u{0918}",
    weight: 1.0,
}];
const OPT_CH: &[Opt] = &[
    Opt {
        text: "\u{091A}",
        weight: 0.85,
    },
    Opt {
        text: "\u{091B}",
        weight: 0.6,
    },
];
const OPT_JH: &[Opt] = &[Opt {
    text: "\u{091D}",
    weight: 1.0,
}];
const OPT_TH: &[Opt] = &[
    Opt {
        text: "\u{0925}",
        weight: 0.8,
    },
    Opt {
        text: "\u{0920}",
        weight: 0.6,
    },
];
const OPT_DH: &[Opt] = &[
    Opt {
        text: "\u{0927}",
        weight: 0.8,
    },
    Opt {
        text: "\u{0922}",
        weight: 0.5,
    },
];
const OPT_PH: &[Opt] = &[Opt {
    text: "\u{092B}",
    weight: 1.0,
}];
const OPT_BH: &[Opt] = &[Opt {
    text: "\u{092D}",
    weight: 1.0,
}];
const OPT_SH: &[Opt] = &[
    Opt {
        text: "\u{0936}",
        weight: 0.8,
    },
    Opt {
        text: "\u{0937}",
        weight: 0.6,
    },
    Opt {
        text: "\u{0938}",
        weight: 0.3,
    },
];
const OPT_GY: &[Opt] = &[
    Opt {
        text: "\u{091C}\u{094D}\u{091E}",
        weight: 0.85,
    },
    Opt {
        text: "\u{0917}\u{094D}\u{092F}",
        weight: 0.45,
    },
];
const OPT_K: &[Opt] = &[Opt {
    text: "\u{0915}",
    weight: 1.0,
}];
const OPT_G: &[Opt] = &[Opt {
    text: "\u{0917}",
    weight: 1.0,
}];
const OPT_C_HARD: &[Opt] = &[
    Opt {
        text: "\u{0915}",
        weight: 0.85,
    },
    Opt {
        text: "\u{091A}",
        weight: 0.55,
    },
    Opt {
        text: "\u{091B}",
        weight: 0.3,
    },
];
const OPT_C_SOFT: &[Opt] = &[
    Opt {
        text: "\u{0938}",
        weight: 0.70,
    },
    Opt {
        text: "\u{091A}",
        weight: 0.65,
    },
    Opt {
        text: "\u{0915}",
        weight: 0.35,
    },
];
const OPT_C_DEFAULT: &[Opt] = &[
    Opt {
        text: "\u{091A}",
        weight: 0.7,
    },
    Opt {
        text: "\u{091B}",
        weight: 0.4,
    },
    Opt {
        text: "\u{0915}",
        weight: 0.3,
    },
];
const OPT_J: &[Opt] = &[Opt {
    text: "\u{091C}",
    weight: 1.0,
}];
const OPT_T: &[Opt] = &[
    Opt {
        text: "\u{0924}",
        weight: 0.8,
    },
    Opt {
        text: "\u{091F}",
        weight: 0.6,
    },
];
const OPT_D: &[Opt] = &[
    Opt {
        text: "\u{0926}",
        weight: 0.8,
    },
    Opt {
        text: "\u{0921}",
        weight: 0.6,
    },
];
const OPT_N_VELAR: &[Opt] = &[
    Opt {
        text: "\u{0919}",
        weight: 0.75,
    },
    Opt {
        text: "\u{0928}",
        weight: 0.45,
    },
];
const OPT_N_PALATAL_ENH: &[Opt] = &[
    Opt {
        text: "\u{091E}",
        weight: 0.72,
    },
    Opt {
        text: "\u{0928}",
        weight: 0.68,
    },
];
const OPT_N_PALATAL: &[Opt] = &[
    Opt {
        text: "\u{0928}",
        weight: 0.7,
    },
    Opt {
        text: "\u{091E}",
        weight: 0.5,
    },
];
const OPT_N_PLAIN: &[Opt] = &[Opt {
    text: "\u{0928}",
    weight: 1.0,
}];
const OPT_N_VOWEL: &[Opt] = &[
    Opt {
        text: "\u{0928}",
        weight: 1.0,
    },
    Opt {
        text: "\u{0923}",
        weight: 0.15,
    },
];
const OPT_P: &[Opt] = &[Opt {
    text: "\u{092A}",
    weight: 1.0,
}];
const OPT_F: &[Opt] = &[Opt {
    text: "\u{092B}",
    weight: 1.0,
}];
const OPT_B: &[Opt] = &[
    Opt {
        text: "\u{092C}",
        weight: 0.9,
    },
    Opt {
        text: "\u{0935}",
        weight: 0.4,
    },
];
const OPT_M: &[Opt] = &[Opt {
    text: "\u{092E}",
    weight: 1.0,
}];
const OPT_Y: &[Opt] = &[Opt {
    text: "\u{092F}",
    weight: 1.0,
}];
const OPT_R: &[Opt] = &[Opt {
    text: "\u{0930}",
    weight: 1.0,
}];
const OPT_L: &[Opt] = &[Opt {
    text: "\u{0932}",
    weight: 1.0,
}];
const OPT_V: &[Opt] = &[Opt {
    text: "\u{0935}",
    weight: 1.0,
}];
const OPT_S: &[Opt] = &[
    Opt {
        text: "\u{0938}",
        weight: 0.9,
    },
    Opt {
        text: "\u{0936}",
        weight: 0.4,
    },
    Opt {
        text: "\u{0937}",
        weight: 0.25,
    },
];
const OPT_H: &[Opt] = &[Opt {
    text: "\u{0939}",
    weight: 1.0,
}];
const OPT_X_SANSKRIT: &[Opt] = &[
    Opt {
        text: "\u{0915}\u{094D}\u{0937}",
        weight: 0.95,
    },
    Opt {
        text: "\u{091B}",
        weight: 0.35,
    },
    Opt {
        text: "\u{0915}\u{094D}\u{0938}",
        weight: 0.2,
    },
];
const OPT_X_CHAT: &[Opt] = &[
    Opt {
        text: "\u{091B}",
        weight: 0.95,
    },
    Opt {
        text: "\u{0915}\u{094D}\u{0937}",
        weight: 0.35,
    },
    Opt {
        text: "\u{0915}\u{094D}\u{0938}",
        weight: 0.15,
    },
];

// Vowel tables
const VOW_AAUN_M: &[Opt] = &[
    Opt {
        text: "\u{093E}\u{0909}\u{0901}",
        weight: 0.9,
    },
    Opt {
        text: "\u{093E}\u{090A}\u{0901}",
        weight: 0.8,
    },
    Opt {
        text: "\u{093E}\u{0914}\u{0902}",
        weight: 0.55,
    },
];
const VOW_AAUN_I: &[Opt] = &[
    Opt {
        text: "\u{0906}\u{0909}\u{0901}",
        weight: 0.9,
    },
    Opt {
        text: "\u{0906}\u{090A}\u{0901}",
        weight: 0.8,
    },
];
const VOW_AUN_FINAL_M: &[Opt] = &[
    Opt {
        text: "\u{093E}\u{0909}\u{0901}",
        weight: 0.85,
    },
    Opt {
        text: "\u{094C}\u{0902}",
        weight: 0.85,
    },
    Opt {
        text: "\u{093E}\u{090A}\u{0901}",
        weight: 0.75,
    },
    Opt {
        text: "\u{094C}\u{0928}",
        weight: 0.35,
    },
];
const VOW_AUN_FINAL_I: &[Opt] = &[
    Opt {
        text: "\u{0914}\u{0902}",
        weight: 0.85,
    },
    Opt {
        text: "\u{0909}\u{0901}",
        weight: 0.75,
    },
    Opt {
        text: "\u{0906}\u{0909}\u{0901}",
        weight: 0.7,
    },
    Opt {
        text: "\u{0914}\u{0928}",
        weight: 0.35,
    },
];
const VOW_AUN_MEDIAL_M: &[Opt] = &[
    Opt {
        text: "\u{093E}\u{0909}\u{0901}",
        weight: 0.85,
    },
    Opt {
        text: "\u{094C}\u{0902}",
        weight: 0.8,
    },
    Opt {
        text: "\u{094C}\u{0928}",
        weight: 0.35,
    },
];
const VOW_AUN_MEDIAL_I: &[Opt] = &[
    Opt {
        text: "\u{0906}\u{0909}\u{0901}",
        weight: 0.85,
    },
    Opt {
        text: "\u{0914}\u{0902}",
        weight: 0.75,
    },
    Opt {
        text: "\u{0909}\u{0901}",
        weight: 0.65,
    },
];
const VOW_AEN_M: &[Opt] = &[
    Opt {
        text: "\u{090F}\u{0901}",
        weight: 0.85,
    },
    Opt {
        text: "\u{093E}\u{090F}\u{0901}",
        weight: 0.8,
    },
    Opt {
        text: "\u{090F}\u{0928}",
        weight: 0.4,
    },
];
const VOW_AEN_I: &[Opt] = &[
    Opt {
        text: "\u{0906}\u{090F}\u{0901}",
        weight: 0.85,
    },
    Opt {
        text: "\u{090F}\u{0901}",
        weight: 0.7,
    },
    Opt {
        text: "\u{0906}\u{090F}\u{0928}",
        weight: 0.4,
    },
];
const VOW_AIN_M: &[Opt] = &[
    Opt {
        text: "\u{0948}\u{0902}",
        weight: 0.85,
    },
    Opt {
        text: "\u{0907}\u{0901}",
        weight: 0.5,
    },
    Opt {
        text: "\u{0948}\u{0928}",
        weight: 0.45,
    },
];
const VOW_AIN_I: &[Opt] = &[
    Opt {
        text: "\u{0910}\u{0902}",
        weight: 0.85,
    },
    Opt {
        text: "\u{0905}\u{0907}\u{0901}",
        weight: 0.65,
    },
    Opt {
        text: "\u{0910}\u{0928}",
        weight: 0.45,
    },
];
const VOW_A_IND: &[Opt] = &[
    Opt {
        text: "\u{0905}",
        weight: 0.8,
    },
    Opt {
        text: "\u{0906}",
        weight: 0.5,
    },
];
const VOW_A_FINAL_AA_M: &[Opt] = &[
    Opt {
        text: "\u{093E}",
        weight: 0.82,
    },
    Opt {
        text: "",
        weight: 0.50,
    },
];
const VOW_A_FINAL_M: &[Opt] = &[
    Opt {
        text: "",
        weight: 0.65,
    },
    Opt {
        text: "\u{093E}",
        weight: 0.6,
    },
];
const VOW_A_MEDIAL_M: &[Opt] = &[
    Opt {
        text: "",
        weight: 0.8,
    },
    Opt {
        text: "\u{093E}",
        weight: 0.55,
    },
];
const VOW_AA_M: &[Opt] = &[Opt {
    text: "\u{093E}",
    weight: 1.0,
}];
const VOW_AA_I: &[Opt] = &[Opt {
    text: "\u{0906}",
    weight: 1.0,
}];
const VOW_AI_M: &[Opt] = &[
    Opt {
        text: "\u{0948}",
        weight: 0.75,
    },
    Opt {
        text: "\u{093E}\u{0908}",
        weight: 0.55,
    },
    Opt {
        text: "\u{093E}\u{0907}",
        weight: 0.35,
    },
];
const VOW_AI_I: &[Opt] = &[
    Opt {
        text: "\u{0910}",
        weight: 0.75,
    },
    Opt {
        text: "\u{0906}\u{0908}",
        weight: 0.5,
    },
];
const VOW_AAI_M: &[Opt] = &[
    Opt {
        text: "\u{093E}\u{0908}",
        weight: 0.8,
    },
    Opt {
        text: "\u{093E}\u{0907}",
        weight: 0.5,
    },
];
const VOW_AAI_I: &[Opt] = &[
    Opt {
        text: "\u{0906}\u{0908}",
        weight: 0.8,
    },
    Opt {
        text: "\u{0906}\u{0907}",
        weight: 0.5,
    },
];
const VOW_AU_NU_M: &[Opt] = &[
    Opt {
        text: "\u{093E}\u{0909}",
        weight: 0.88,
    },
    Opt {
        text: "\u{094C}",
        weight: 0.55,
    },
];
const VOW_AU_NU_I: &[Opt] = &[
    Opt {
        text: "\u{0906}\u{0909}",
        weight: 0.88,
    },
    Opt {
        text: "\u{0914}",
        weight: 0.55,
    },
];
const VOW_AU_M: &[Opt] = &[
    Opt {
        text: "\u{094C}",
        weight: 0.75,
    },
    Opt {
        text: "\u{093E}\u{0909}",
        weight: 0.55,
    },
];
const VOW_AU_I: &[Opt] = &[
    Opt {
        text: "\u{0914}",
        weight: 0.75,
    },
    Opt {
        text: "\u{0906}\u{0909}",
        weight: 0.5,
    },
];
const VOW_AAU_M: &[Opt] = &[
    Opt {
        text: "\u{093E}\u{0909}",
        weight: 0.85,
    },
    Opt {
        text: "\u{093E}\u{0909}\u{0901}",
        weight: 0.7,
    },
    Opt {
        text: "\u{094C}",
        weight: 0.3,
    },
];
const VOW_AAU_I: &[Opt] = &[
    Opt {
        text: "\u{0906}\u{0909}",
        weight: 0.85,
    },
    Opt {
        text: "\u{0906}\u{0909}\u{0901}",
        weight: 0.75,
    },
];
const VOW_AE_FINAL_M: &[Opt] = &[
    Opt {
        text: "\u{090F}",
        weight: 0.75,
    },
    Opt {
        text: "\u{093E}\u{090F}",
        weight: 0.65,
    },
    Opt {
        text: "\u{090F}\u{0901}",
        weight: 0.55,
    },
    Opt {
        text: "\u{093E}\u{090F}\u{0901}",
        weight: 0.5,
    },
    Opt {
        text: "\u{0948}",
        weight: 0.4,
    },
];
const VOW_AE_FINAL_I: &[Opt] = &[
    Opt {
        text: "\u{0906}\u{090F}",
        weight: 0.75,
    },
    Opt {
        text: "\u{090F}",
        weight: 0.7,
    },
    Opt {
        text: "\u{0906}\u{090F}\u{0901}",
        weight: 0.55,
    },
    Opt {
        text: "\u{0910}",
        weight: 0.45,
    },
];
const VOW_AE_MEDIAL_M: &[Opt] = &[
    Opt {
        text: "\u{090F}",
        weight: 0.75,
    },
    Opt {
        text: "\u{093E}\u{090F}",
        weight: 0.65,
    },
    Opt {
        text: "\u{0948}",
        weight: 0.45,
    },
];
const VOW_AE_MEDIAL_I: &[Opt] = &[
    Opt {
        text: "\u{0906}\u{090F}",
        weight: 0.75,
    },
    Opt {
        text: "\u{090F}",
        weight: 0.7,
    },
    Opt {
        text: "\u{0910}",
        weight: 0.45,
    },
];
const VOW_AO_M: &[Opt] = &[
    Opt {
        text: "\u{093E}\u{0913}",
        weight: 0.75,
    },
    Opt {
        text: "\u{094B}",
        weight: 0.65,
    },
    Opt {
        text: "\u{0913}",
        weight: 0.45,
    },
];
const VOW_AO_I: &[Opt] = &[
    Opt {
        text: "\u{0906}\u{0913}",
        weight: 0.75,
    },
    Opt {
        text: "\u{0913}",
        weight: 0.7,
    },
];
const VOW_IA_M: &[Opt] = &[
    Opt {
        text: "\u{093F}\u{092F}\u{093E}",
        weight: 0.75,
    },
    Opt {
        text: "\u{093F}\u{0906}",
        weight: 0.4,
    },
];
const VOW_IA_I: &[Opt] = &[
    Opt {
        text: "\u{0907}\u{092F}\u{093E}",
        weight: 0.75,
    },
    Opt {
        text: "\u{0907}\u{0906}",
        weight: 0.4,
    },
];
const VOW_IU_M: &[Opt] = &[
    Opt {
        text: "\u{093F}\u{0909}",
        weight: 0.85,
    },
    Opt {
        text: "\u{093F}\u{0909}\u{0901}",
        weight: 0.5,
    },
];
const VOW_IU_I: &[Opt] = &[Opt {
    text: "\u{0907}\u{0909}",
    weight: 0.85,
}];
const VOW_UI_M: &[Opt] = &[
    Opt {
        text: "\u{0941}\u{0908}",
        weight: 0.75,
    },
    Opt {
        text: "\u{0941}\u{0907}",
        weight: 0.7,
    },
];
const VOW_UI_I: &[Opt] = &[
    Opt {
        text: "\u{0909}\u{0907}",
        weight: 0.75,
    },
    Opt {
        text: "\u{0909}\u{0908}",
        weight: 0.65,
    },
];
const VOW_EO_M: &[Opt] = &[Opt {
    text: "\u{0947}\u{0913}",
    weight: 0.8,
}];
const VOW_EO_I: &[Opt] = &[Opt {
    text: "\u{090F}\u{0913}",
    weight: 0.8,
}];
const VOW_OE_M: &[Opt] = &[Opt {
    text: "\u{094B}\u{090F}",
    weight: 0.8,
}];
const VOW_OE_I: &[Opt] = &[Opt {
    text: "\u{0913}\u{090F}",
    weight: 0.8,
}];
const VOW_I_FINAL_M: &[Opt] = &[
    Opt {
        text: "\u{0940}",
        weight: 0.75,
    },
    Opt {
        text: "\u{093F}",
        weight: 0.7,
    },
];
const VOW_I_FINAL_I: &[Opt] = &[
    Opt {
        text: "\u{0907}",
        weight: 0.8,
    },
    Opt {
        text: "\u{0908}",
        weight: 0.6,
    },
];
const VOW_I_MEDIAL_M: &[Opt] = &[
    Opt {
        text: "\u{093F}",
        weight: 0.8,
    },
    Opt {
        text: "\u{0940}",
        weight: 0.55,
    },
];
const VOW_I_MEDIAL_I: &[Opt] = &[
    Opt {
        text: "\u{0907}",
        weight: 0.8,
    },
    Opt {
        text: "\u{0908}",
        weight: 0.5,
    },
];
const VOW_EE_M: &[Opt] = &[Opt {
    text: "\u{0940}",
    weight: 1.0,
}];
const VOW_EE_I: &[Opt] = &[Opt {
    text: "\u{0908}",
    weight: 1.0,
}];
const VOW_U_M: &[Opt] = &[
    Opt {
        text: "\u{0941}",
        weight: 0.8,
    },
    Opt {
        text: "\u{0942}",
        weight: 0.5,
    },
];
const VOW_U_I: &[Opt] = &[
    Opt {
        text: "\u{0909}",
        weight: 0.8,
    },
    Opt {
        text: "\u{090A}",
        weight: 0.45,
    },
];
const VOW_OO_M: &[Opt] = &[Opt {
    text: "\u{0942}",
    weight: 1.0,
}];
const VOW_OO_I: &[Opt] = &[Opt {
    text: "\u{090A}",
    weight: 1.0,
}];
const VOW_E_M: &[Opt] = &[Opt {
    text: "\u{0947}",
    weight: 1.0,
}];
const VOW_E_I: &[Opt] = &[Opt {
    text: "\u{090F}",
    weight: 1.0,
}];
const VOW_EI_M: &[Opt] = &[
    Opt {
        text: "\u{0948}",
        weight: 0.6,
    },
    Opt {
        text: "\u{0947}\u{0908}",
        weight: 0.4,
    },
];
const VOW_EI_I: &[Opt] = &[
    Opt {
        text: "\u{0910}",
        weight: 0.6,
    },
    Opt {
        text: "\u{090F}\u{0908}",
        weight: 0.4,
    },
];
const VOW_O_M: &[Opt] = &[Opt {
    text: "\u{094B}",
    weight: 1.0,
}];
const VOW_O_I: &[Opt] = &[Opt {
    text: "\u{0913}",
    weight: 1.0,
}];
const VOW_OU_M: &[Opt] = &[
    Opt {
        text: "\u{094C}",
        weight: 0.8,
    },
    Opt {
        text: "\u{094B}\u{0909}",
        weight: 0.3,
    },
];
const VOW_OU_I: &[Opt] = &[Opt {
    text: "\u{0914}",
    weight: 0.8,
}];

/// Generates top `max_results` Devanagari spellings for an OOV Romanized Nepali word.
pub fn generate(
    latin_word: &str,
    max_results: usize,
    enhanced_mode: bool,
) -> Vec<GeneratedSpelling> {
    if max_results == 0 || latin_word.is_empty() {
        return Vec::new();
    }
    let cleaned_owned: String;
    let clean: &str = if latin_word.bytes().all(|b| b.is_ascii_lowercase()) {
        latin_word
    } else {
        cleaned_owned = latin_word
            .chars()
            .filter_map(|c| {
                if c.is_ascii_lowercase() {
                    Some(c)
                } else if c.is_ascii_uppercase() {
                    Some(c.to_ascii_lowercase())
                } else {
                    let lo = c.to_lowercase().next()?;
                    lo.is_ascii_lowercase().then_some(lo)
                }
            })
            .collect();
        &cleaned_owned
    };
    let units = tokenize_clean(clean, enhanced_mode);
    if units.is_empty() {
        return Vec::new();
    }

    let log_schwa_between = ln_weight(0.42);
    let log_final_halanta = ln_weight(0.18);

    let mut beam = Vec::with_capacity(BEAM_WIDTH);
    beam.push(State {
        text: String::new(),
        score: 0.0,
        pending_consonant: false,
        skip_next: false,
    });
    let mut next = Vec::with_capacity(BEAM_WIDTH * 4);

    for (index, unit) in units.iter().enumerate() {
        next.clear();
        let following = units.get(index + 1);
        for state in &beam {
            if state.skip_next {
                next.push(State {
                    text: state.text.clone(),
                    score: state.score,
                    pending_consonant: false,
                    skip_next: false,
                });
                continue;
            }
            match unit {
                LatticeUnit::Cons {
                    latin,
                    options,
                    nasal_modifiers,
                } => expand_consonant(
                    state,
                    latin,
                    options,
                    nasal_modifiers,
                    following,
                    log_schwa_between,
                    &mut next,
                ),
                LatticeUnit::Vow {
                    matra, independent, ..
                } => {
                    let opts = if state.pending_consonant {
                        *matra
                    } else {
                        *independent
                    };
                    for o in opts {
                        let mut t = String::with_capacity(state.text.len() + o.text.len());
                        t.push_str(&state.text);
                        t.push_str(o.text);
                        next.push(State {
                            text: t,
                            score: state.score + o.log_weight(),
                            pending_consonant: false,
                            skip_next: false,
                        });
                    }
                }
            }
        }
        prune_into(&mut next, &mut beam);
    }

    let mut finals = Vec::with_capacity(beam.len() * 2);
    for state in beam {
        if state.pending_consonant {
            let mut with_virama = String::with_capacity(state.text.len() + VIRAMA.len_utf8());
            with_virama.push_str(&state.text);
            with_virama.push(VIRAMA);
            let score = state.score + log_final_halanta;
            finals.push(state);
            finals.push(State {
                text: with_virama,
                score,
                pending_consonant: false,
                skip_next: false,
            });
        } else {
            finals.push(state);
        }
    }

    finals.sort_by(|a, b| b.score.total_cmp(&a.score));

    let mut out: Vec<GeneratedSpelling> = Vec::with_capacity(max_results);
    let mut seen_large: Option<HashSet<String>> = if max_results > 16 {
        Some(HashSet::with_capacity(max_results * 2))
    } else {
        None
    };
    for s in finals {
        if s.text.is_empty() {
            continue;
        }
        let normalized = normalize_devanagari(&s.text);
        let is_new = match seen_large.as_mut() {
            Some(set) => {
                if set.contains(normalized.as_ref()) {
                    false
                } else {
                    set.insert(normalized.as_ref().to_owned());
                    true
                }
            }
            None => !out.iter().any(|g| g.text == normalized.as_ref()),
        };
        if is_new {
            let text = match normalized {
                std::borrow::Cow::Borrowed(_) => s.text,
                std::borrow::Cow::Owned(owned) => owned,
            };
            out.push(GeneratedSpelling {
                text,
                log_score: s.score,
            });
            if out.len() >= max_results {
                break;
            }
        }
    }
    out
}

fn expand_consonant(
    state: &State,
    latin: &str,
    options: &[Opt],
    nasal_modifiers: &[Opt],
    following: Option<&LatticeUnit>,
    log_schwa_between: f64,
    out: &mut Vec<State>,
) {
    let vocalic_r = latin == "r"
        && state.pending_consonant
        && matches!(following, Some(LatticeUnit::Vow { latin: "i", .. }));

    for o in options {
        let lw = o.log_weight();
        if state.pending_consonant {
            let mut t1 = String::with_capacity(state.text.len() + VIRAMA.len_utf8() + o.text.len());
            t1.push_str(&state.text);
            t1.push(VIRAMA);
            t1.push_str(o.text);
            out.push(State {
                text: t1,
                score: state.score + lw,
                pending_consonant: true,
                skip_next: false,
            });

            let mut t2 = String::with_capacity(state.text.len() + o.text.len());
            t2.push_str(&state.text);
            t2.push_str(o.text);
            out.push(State {
                text: t2,
                score: state.score + lw + log_schwa_between,
                pending_consonant: true,
                skip_next: false,
            });
        } else {
            let mut t = String::with_capacity(state.text.len() + o.text.len());
            t.push_str(&state.text);
            t.push_str(o.text);
            out.push(State {
                text: t,
                score: state.score + lw,
                pending_consonant: true,
                skip_next: false,
            });
        }
    }

    if vocalic_r {
        let weight = vocalic_r_weight(state.text.chars().next_back());
        let mut t = String::with_capacity(state.text.len() + VOWEL_SIGN_VOCALIC_R.len_utf8());
        t.push_str(&state.text);
        t.push(VOWEL_SIGN_VOCALIC_R);
        out.push(State {
            text: t,
            score: state.score + ln_weight(weight),
            pending_consonant: false,
            skip_next: true,
        });
    }

    if !state.pending_consonant && !state.text.is_empty() {
        for m in nasal_modifiers {
            let mut t = String::with_capacity(state.text.len() + m.text.len());
            t.push_str(&state.text);
            t.push_str(m.text);
            out.push(State {
                text: t,
                score: state.score + m.log_weight(),
                pending_consonant: false,
                skip_next: false,
            });
        }
    }
}

#[inline]
const fn vocalic_r_weight(consonant: Option<char>) -> f64 {
    match consonant {
        Some('\u{0915}' | '\u{092E}') => 0.95,
        Some('\u{0926}' | '\u{0917}' | '\u{0939}' | '\u{0927}') => 0.9,
        Some('\u{0928}' | '\u{0935}' | '\u{092C}') => 0.75,
        Some('\u{0938}' | '\u{0936}' | '\u{092A}') => 0.6,
        Some('\u{0924}') => 0.35,
        _ => 0.5,
    }
}

fn prune_into(states: &mut [State], out: &mut Vec<State>) {
    states.sort_by(|a, b| b.score.total_cmp(&a.score));
    let mut keep = [0usize; BEAM_WIDTH];
    let mut keep_len = 0usize;
    {
        let mut seen: HashSet<(&str, u8)> = HashSet::with_capacity(BEAM_WIDTH * 2);
        for (idx, s) in states.iter().enumerate() {
            let flags = (u8::from(s.skip_next) << 1) | u8::from(s.pending_consonant);
            if seen.insert((s.text.as_str(), flags)) {
                keep[keep_len] = idx;
                keep_len += 1;
                if keep_len >= BEAM_WIDTH {
                    break;
                }
            }
        }
    }
    out.clear();
    for &idx in &keep[..keep_len] {
        let s = &mut states[idx];
        out.push(State {
            text: std::mem::take(&mut s.text),
            score: s.score,
            pending_consonant: s.pending_consonant,
            skip_next: s.skip_next,
        });
    }
}

#[inline]
fn is_vowel_start(s: &[u8], i: usize) -> bool {
    i < s.len() && matches!(s[i], b'a' | b'e' | b'i' | b'o' | b'u')
}

fn is_sanskrit_jn_context(s: &str, start: usize) -> bool {
    let prefix = &s[..start];
    SANSKRIT_JN_PREFIXES
        .iter()
        .any(|&p| prefix == p || (p.len() >= 2 && prefix.ends_with(p)))
}

fn tokenize_clean(s: &str, enhanced_mode: bool) -> Vec<LatticeUnit> {
    let sb = s.as_bytes();
    let mut units = Vec::with_capacity(s.len());
    let mut i = 0;
    while i < s.len() {
        let rest = &s[i..];
        if enhanced_mode && i >= 2 && rest.starts_with("haru") {
            let after_haru = &s[i + 4..];
            let looks_like_plural = after_haru.is_empty()
                || matches!(
                    after_haru,
                    "ko" | "ka"
                        | "ki"
                        | "le"
                        | "lai"
                        | "ma"
                        | "bata"
                        | "sanga"
                        | "sita"
                        | "samma"
                        | "dekhi"
                        | "prati"
                        | "mathi"
                        | "dwara"
                )
                || after_haru.starts_with("madhye");
            if looks_like_plural {
                units.push(LatticeUnit::Cons {
                    latin: "haru",
                    options: OPT_HARU,
                    nasal_modifiers: OPT_EMPTY,
                });
                i += 4;
                continue;
            }
        }

        if let Some(&nasal_vowel) = NASAL_VOWEL_PATTERNS
            .iter()
            .find(|&&pat| rest.starts_with(pat) && !is_vowel_start(sb, i + pat.len()))
        {
            let is_final = i + nasal_vowel.len() == s.len();
            units.push(nasal_vowel_unit(nasal_vowel, is_final));
            i += nasal_vowel.len();
            continue;
        }

        if let Some(&vowel) = VOWEL_PATTERNS.iter().find(|&&pat| rest.starts_with(pat)) {
            let is_final = i + vowel.len() == s.len();
            units.push(vowel_unit(vowel, is_final, s, i, enhanced_mode));
            i += vowel.len();
            continue;
        }

        let mut pattern: &'static str = CONSONANT_PATTERNS
            .iter()
            .copied()
            .find(|&pat| rest.starts_with(pat))
            .unwrap_or("");
        if (pattern == "gy" || pattern == "jn") && !is_vowel_start(sb, i + 2) {
            pattern = if pattern == "gy" { "g" } else { "j" };
        }
        if enhanced_mode && pattern == "jn" && !is_sanskrit_jn_context(s, i) {
            pattern = "j";
        }
        let pat_len = if pattern.is_empty() { 1 } else { pattern.len() };
        let end = i + pat_len;

        // Word-final "ng" is ङ (भन्ज्याङ, सुरुङ).
        if pattern == "n" && end < sb.len() && sb[end] == b'g' && end + 1 == sb.len() {
            units.push(LatticeUnit::Cons {
                latin: "ng",
                options: OPT_FINAL_NG,
                nasal_modifiers: NASAL_FINAL_NG,
            });
            i = end + 1;
            continue;
        }

        let prev_is_vowel = matches!(units.last(), Some(LatticeUnit::Vow { .. }));
        units.push(consonant_unit(
            pattern,
            s,
            i,
            end,
            prev_is_vowel,
            enhanced_mode,
        ));
        i = end;
    }
    units
}

fn is_sanskrit_x_context(s: &str, start: usize, end: usize, is_kx: bool) -> bool {
    let prefix = &s[..start];
    let tail = &s[end..];
    if is_kx {
        if (prefix == "si" || prefix == "pa") && matches!(tail, "u" | "au" | "in" | "an" | "aun") {
            return false;
        }
        return matches!(
            prefix,
            "a" | "pa" | "mo" | "su" | "di" | "bi" | "bhi" | "si" | "shi" | "la" | "ka" | "da"
        ) || prefix.ends_with("ri")
            || prefix.ends_with("ra")
            || prefix.ends_with("pe")
            || prefix.ends_with("mi")
            || prefix.ends_with("ti")
            || prefix.ends_with("ya");
    }
    if start == 0 {
        if SANSKRIT_X_INITIAL_STEMS
            .iter()
            .any(|&stem| s.starts_with(stem))
        {
            return true;
        }
        return s.starts_with("xan") && s.len() > 3;
    }
    prefix.ends_with("la")
        || prefix.ends_with("ra")
        || prefix.ends_with("si")
        || prefix.ends_with("shi")
        || prefix.ends_with("pari")
        || prefix.ends_with("prati")
        || prefix.ends_with("sami")
        || matches!(prefix, "da" | "di" | "su" | "ri" | "bi" | "bhi")
}

fn consonant_unit(
    p: &'static str,
    s: &str,
    start: usize,
    end: usize,
    prev_is_vowel: bool,
    enhanced_mode: bool,
) -> LatticeUnit {
    let sb = s.as_bytes();
    let next_is_consonant = end < sb.len() && !is_vowel_start(sb, end);
    let at_end = end >= sb.len();
    let next_ch = if end < sb.len() { sb[end] } else { 0 };
    let options: &'static [Opt] = match p {
        "ksh" => OPT_KSH,
        "chh" => OPT_CHH,
        "shr" => OPT_SHR,
        "kx" => {
            if is_sanskrit_x_context(s, start, end, true) {
                OPT_KX_SANSKRIT
            } else {
                OPT_KX_CHAT
            }
        }
        "kh" => OPT_KH,
        "gh" => OPT_GH,
        "ch" => OPT_CH,
        "jh" => OPT_JH,
        "th" => OPT_TH,
        "dh" => OPT_DH,
        "ph" => OPT_PH,
        "bh" => OPT_BH,
        "sh" => OPT_SH,
        "gy" | "jn" => OPT_GY,
        "k" => OPT_K,
        "g" => OPT_G,
        "c" => {
            if enhanced_mode
                && (at_end || matches!(next_ch, b'a' | b'o' | b'u' | b'l' | b'r' | b'k' | b't'))
            {
                OPT_C_HARD
            } else if enhanced_mode && matches!(next_ch, b'i' | b'e' | b'y') {
                OPT_C_SOFT
            } else {
                OPT_C_DEFAULT
            }
        }
        "j" => OPT_J,
        "t" => OPT_T,
        "d" => OPT_D,
        "n" => {
            if matches!(next_ch, b'k' | b'g') {
                OPT_N_VELAR
            } else if matches!(next_ch, b'c' | b'j') {
                if enhanced_mode {
                    OPT_N_PALATAL_ENH
                } else {
                    OPT_N_PALATAL
                }
            } else if at_end || next_is_consonant {
                OPT_N_PLAIN
            } else {
                OPT_N_VOWEL
            }
        }
        "p" => OPT_P,
        "f" => OPT_F,
        "b" => OPT_B,
        "m" => OPT_M,
        "y" => OPT_Y,
        "r" => OPT_R,
        "l" => OPT_L,
        "v" | "w" => OPT_V,
        "s" => OPT_S,
        "h" => OPT_H,
        "x" => {
            if is_sanskrit_x_context(s, start, end, false) {
                OPT_X_SANSKRIT
            } else {
                OPT_X_CHAT
            }
        }
        "q" => OPT_K,
        "z" => OPT_J,
        _ => OPT_EMPTY,
    };
    let nasal_modifiers: &'static [Opt] =
        if (p == "n" || p == "m") && prev_is_vowel && next_is_consonant {
            NASAL_MEDIAL
        } else if p == "n" && prev_is_vowel && at_end {
            NASAL_FINAL
        } else {
            OPT_EMPTY
        };
    LatticeUnit::Cons {
        latin: p,
        options,
        nasal_modifiers,
    }
}

fn nasal_vowel_unit(v: &'static str, is_final: bool) -> LatticeUnit {
    let (matra, independent) = match v {
        "aaun" => (VOW_AAUN_M, VOW_AAUN_I),
        "aun" => {
            if is_final {
                (VOW_AUN_FINAL_M, VOW_AUN_FINAL_I)
            } else {
                (VOW_AUN_MEDIAL_M, VOW_AUN_MEDIAL_I)
            }
        }
        "aen" => (VOW_AEN_M, VOW_AEN_I),
        "ain" => (VOW_AIN_M, VOW_AIN_I),
        _ => (OPT_EMPTY_STR, OPT_EMPTY_STR),
    };
    LatticeUnit::Vow {
        latin: v,
        matra,
        independent,
    }
}

fn vowel_unit(
    v: &'static str,
    is_final: bool,
    full_word: &str,
    start_index: usize,
    enhanced_mode: bool,
) -> LatticeUnit {
    let (matra, independent) = match v {
        "a" => {
            if is_final {
                let favor_final_aa = enhanced_mode
                    && full_word.len() >= 5
                    && (full_word.ends_with("ma")
                        || full_word.ends_with("ka")
                        || full_word.ends_with("ta")
                        || full_word.ends_with("dwara")
                        || full_word.ends_with("bata"));
                if favor_final_aa {
                    (VOW_A_FINAL_AA_M, VOW_A_IND)
                } else {
                    (VOW_A_FINAL_M, VOW_A_IND)
                }
            } else {
                (VOW_A_MEDIAL_M, VOW_A_IND)
            }
        }
        "aa" => (VOW_AA_M, VOW_AA_I),
        "ai" => (VOW_AI_M, VOW_AI_I),
        "aai" => (VOW_AAI_M, VOW_AAI_I),
        "au" => {
            if enhanced_mode && full_word[start_index + 2..].starts_with("nu") {
                (VOW_AU_NU_M, VOW_AU_NU_I)
            } else {
                (VOW_AU_M, VOW_AU_I)
            }
        }
        "aau" => (VOW_AAU_M, VOW_AAU_I),
        "ae" => {
            if is_final {
                (VOW_AE_FINAL_M, VOW_AE_FINAL_I)
            } else {
                (VOW_AE_MEDIAL_M, VOW_AE_MEDIAL_I)
            }
        }
        "ao" => (VOW_AO_M, VOW_AO_I),
        "ia" => (VOW_IA_M, VOW_IA_I),
        "iu" => (VOW_IU_M, VOW_IU_I),
        "ui" => (VOW_UI_M, VOW_UI_I),
        "eo" => (VOW_EO_M, VOW_EO_I),
        "oe" => (VOW_OE_M, VOW_OE_I),
        "i" => {
            if is_final {
                (VOW_I_FINAL_M, VOW_I_FINAL_I)
            } else {
                (VOW_I_MEDIAL_M, VOW_I_MEDIAL_I)
            }
        }
        "ee" | "ii" => (VOW_EE_M, VOW_EE_I),
        "u" => (VOW_U_M, VOW_U_I),
        "oo" | "uu" => (VOW_OO_M, VOW_OO_I),
        "e" => (VOW_E_M, VOW_E_I),
        "ei" => (VOW_EI_M, VOW_EI_I),
        "o" => (VOW_O_M, VOW_O_I),
        "ou" => (VOW_OU_M, VOW_OU_I),
        _ => (OPT_EMPTY_STR, OPT_EMPTY_STR),
    };
    LatticeUnit::Vow {
        latin: v,
        matra,
        independent,
    }
}
