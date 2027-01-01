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

//! Tier-based lexicon eligibility rules mirrored from `LexiconEligibility.kt`.

use crate::types::{
    CandidateUse, EligibilityConfig, LexiconEligibility, LexiconFeature, LexiconTier,
    FLAG_EXTENDED_VOCABULARY, FLAG_POSSIBLY_OFFENSIVE,
};

const TRUSTED: LexiconEligibility = LexiconEligibility {
    recognized: true,
    candidate_use: CandidateUse::Normal,
    correctable: false,
};

const RECOGNIZED_PENALIZED: LexiconEligibility = LexiconEligibility {
    recognized: true,
    candidate_use: CandidateUse::Penalized,
    correctable: false,
};

const RECOGNIZED_EXACT: LexiconEligibility = LexiconEligibility {
    recognized: true,
    candidate_use: CandidateUse::ExactOnly,
    correctable: false,
};

const RECOGNIZED_ONLY: LexiconEligibility = LexiconEligibility {
    recognized: true,
    candidate_use: CandidateUse::Never,
    correctable: false,
};

const CORRECTABLE: LexiconEligibility = LexiconEligibility {
    recognized: false,
    candidate_use: CandidateUse::Never,
    correctable: true,
};

const REJECTED: LexiconEligibility = LexiconEligibility {
    recognized: false,
    candidate_use: CandidateUse::Never,
    correctable: false,
};

/// Replaces the high-nibble tier code in `flags` while preserving the low nibble.
#[inline]
pub const fn with_tier(flags: u8, tier: LexiconTier) -> u8 {
    (flags & 0x0F) | ((tier as u8) << 4)
}

/// Clears the tier code in `flags`, leaving only the low-nibble flag bits.
#[inline]
pub const fn without_tier_code(flags: u8) -> u8 {
    flags & 0x0F
}

/// Merges tier nibbles of two sources (`LexiconTier.mergedTierBits`): `primary` wins when non-zero.
#[inline]
pub const fn merged_tier_bits(primary: u8, secondary: u8) -> u8 {
    let own = primary & 0xF0;
    if own != 0 {
        own
    } else {
        secondary & 0xF0
    }
}

/// Merges two flags bytes (`LexiconTier.mergeFlags`): ORs non-extended low bits, sets `extended`,
/// and picks the tier nibble with `primary` winning over `secondary`.
#[inline]
pub const fn merge_flags(primary: u8, secondary: u8, extended: bool) -> u8 {
    let low = (primary | secondary) & 0x0F & !FLAG_EXTENDED_VOCABULARY;
    let ext_bit = if extended {
        FLAG_EXTENDED_VOCABULARY
    } else {
        0
    };
    low | ext_bit | merged_tier_bits(primary, secondary)
}

#[inline]
const fn offensive_use(feature: LexiconFeature) -> CandidateUse {
    match feature {
        LexiconFeature::VoiceRecognition
        | LexiconFeature::Transliteration
        | LexiconFeature::DictionaryLookup => CandidateUse::ExactOnly,
        LexiconFeature::GlideTyping
        | LexiconFeature::Autocorrection
        | LexiconFeature::NextWordPrediction
        | LexiconFeature::WordCompletion => CandidateUse::Never,
    }
}

#[inline]
const fn min_candidate_use(a: CandidateUse, b: CandidateUse) -> CandidateUse {
    if (a as u8) <= (b as u8) {
        a
    } else {
        b
    }
}

#[inline]
const fn cap_offensive(
    feature: LexiconFeature,
    base: LexiconEligibility,
    flags: u8,
    allow_offensive: bool,
) -> LexiconEligibility {
    let offensive = (flags & FLAG_POSSIBLY_OFFENSIVE) != 0;
    if !offensive || allow_offensive || matches!(base.candidate_use, CandidateUse::Never) {
        return base;
    }
    LexiconEligibility {
        recognized: base.recognized,
        candidate_use: min_candidate_use(base.candidate_use, offensive_use(feature)),
        correctable: base.correctable,
    }
}

/// Eligibility of a non-offensive entry of `tier` for `feature` (`LexiconEligibilityPolicy.ofTier`).
#[inline]
pub const fn eligibility_of_tier(feature: LexiconFeature, tier: LexiconTier) -> LexiconEligibility {
    match tier {
        LexiconTier::Unclassified
        | LexiconTier::Common
        | LexiconTier::Inflected
        | LexiconTier::ProperNoun => TRUSTED,
        LexiconTier::Rare | LexiconTier::Regional => match feature {
            LexiconFeature::DictionaryLookup => TRUSTED,
            LexiconFeature::NextWordPrediction => RECOGNIZED_ONLY,
            _ => RECOGNIZED_PENALIZED,
        },
        LexiconTier::BoundMarker => match feature {
            LexiconFeature::Autocorrection | LexiconFeature::NextWordPrediction => RECOGNIZED_ONLY,
            LexiconFeature::GlideTyping | LexiconFeature::WordCompletion => RECOGNIZED_PENALIZED,
            _ => TRUSTED,
        },
        LexiconTier::Unverified => match feature {
            LexiconFeature::DictionaryLookup | LexiconFeature::Transliteration => RECOGNIZED_EXACT,
            LexiconFeature::VoiceRecognition => RECOGNIZED_PENALIZED,
            _ => RECOGNIZED_ONLY,
        },
        LexiconTier::Fragment | LexiconTier::Misspelling => match feature {
            LexiconFeature::Autocorrection => CORRECTABLE,
            _ => REJECTED,
        },
    }
}

/// Eligibility of an entry with `flags` for `feature` (`LexiconEligibilityPolicy.of`).
#[inline]
pub const fn eligibility_of(
    feature: LexiconFeature,
    flags: u8,
    allow_offensive: bool,
) -> LexiconEligibility {
    cap_offensive(
        feature,
        eligibility_of_tier(feature, LexiconTier::of_flags(flags)),
        flags,
        allow_offensive,
    )
}

/// Eligibility of a personal dictionary / learned word (`LexiconEligibilityPolicy.ofPersonal`).
#[inline]
pub const fn eligibility_of_personal(
    feature: LexiconFeature,
    flags: u8,
    allow_offensive: bool,
) -> LexiconEligibility {
    cap_offensive(feature, TRUSTED, flags, allow_offensive)
}

/// Pre-tier ablation eligibility (`LexiconEligibilityPolicy.withoutTiers`).
#[inline]
pub const fn eligibility_without_tiers(
    feature: LexiconFeature,
    flags: u8,
    allow_offensive: bool,
) -> LexiconEligibility {
    let extended = (flags & FLAG_EXTENDED_VOCABULARY) != 0;
    let base = if !extended
        || matches!(
            feature,
            LexiconFeature::NextWordPrediction | LexiconFeature::DictionaryLookup
        ) {
        TRUSTED
    } else {
        RECOGNIZED_PENALIZED
    };
    cap_offensive(feature, base, flags, allow_offensive)
}

/// Coarse feature-independent pool rank class (`LexiconEligibilityPolicy.rankClass`).
#[inline]
pub const fn policy_rank_class(flags: u8) -> u8 {
    match LexiconTier::of_flags(flags) {
        LexiconTier::Unclassified
        | LexiconTier::Common
        | LexiconTier::Inflected
        | LexiconTier::ProperNoun
        | LexiconTier::BoundMarker => 0,
        LexiconTier::Rare | LexiconTier::Regional => 1,
        LexiconTier::Unverified => 2,
        LexiconTier::Fragment | LexiconTier::Misspelling => 3,
    }
}

/// Precomputed 256-entry lookup tables for fast eligibility queries under an [`EligibilityConfig`].
#[derive(Debug, Clone)]
pub struct EligibilityTable {
    tiers_enabled: bool,
    rank_classes: [u8; 256],
    word_flags: [bool; 256],
}

impl EligibilityTable {
    /// Builds precomputed tables for `config`.
    pub fn new(config: &EligibilityConfig) -> Self {
        Self::from_tiers_enabled(config.tiers_enabled)
    }

    /// Builds precomputed tables given `tiers_enabled`.
    pub const fn from_tiers_enabled(tiers_enabled: bool) -> Self {
        let mut rank_classes = [0u8; 256];
        let mut word_flags = [false; 256];
        let mut i = 0usize;
        while i < 256 {
            let f = i as u8;
            rank_classes[i] = if tiers_enabled {
                policy_rank_class(f)
            } else if (f & FLAG_EXTENDED_VOCABULARY) != 0 {
                1
            } else {
                0
            };
            let elig = if tiers_enabled {
                eligibility_of(LexiconFeature::DictionaryLookup, f, true)
            } else {
                eligibility_without_tiers(LexiconFeature::DictionaryLookup, f, true)
            };
            word_flags[i] = elig.recognized;
            i += 1;
        }
        Self {
            tiers_enabled,
            rank_classes,
            word_flags,
        }
    }

    #[inline]
    pub const fn tiers_enabled(&self) -> bool {
        self.tiers_enabled
    }

    /// `true` when an entry with `flags` is a valid word (`LexiconEligibilityConfig.isWord`).
    #[inline]
    pub const fn is_word(&self, flags: u8) -> bool {
        self.word_flags[flags as usize]
    }

    /// Pool order rank class (`LexiconEligibilityConfig.rankClass`). Smaller ranks first.
    #[inline]
    pub const fn rank_class(&self, flags: u8) -> u8 {
        self.rank_classes[flags as usize]
    }

    /// Evaluates eligibility for `feature` and `flags` (`LexiconEligibilityConfig.of`).
    #[inline]
    pub const fn of(
        &self,
        feature: LexiconFeature,
        flags: u8,
        allow_offensive: bool,
    ) -> LexiconEligibility {
        if self.tiers_enabled {
            eligibility_of(feature, flags, allow_offensive)
        } else {
            eligibility_without_tiers(feature, flags, allow_offensive)
        }
    }

    /// Evaluates eligibility for a personal word (`LexiconEligibilityConfig.ofPersonal`).
    #[inline]
    pub const fn of_personal(
        &self,
        feature: LexiconFeature,
        flags: u8,
        allow_offensive: bool,
    ) -> LexiconEligibility {
        eligibility_of_personal(feature, flags, allow_offensive)
    }

    /// Effective tier read from `flags` under this configuration (`LexiconEligibilityConfig.tierOf`).
    #[inline]
    pub const fn tier_of(&self, flags: u8) -> LexiconTier {
        LexiconTier::of_flags(if self.tiers_enabled {
            flags
        } else {
            without_tier_code(flags)
        })
    }
}
