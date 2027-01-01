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

//! Shared immutable data types passed between `akshar-core` subsystems and FFI hosts.

use std::fmt;
use std::ops::Deref;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;

use crate::error::{CoreError, CoreResult};

/// Shared read-only byte backing handed into `akshar-core`.
///
/// Hosts pass owned buffers (`Vec<u8>`), static slices, or memory-mapped wrappers
/// created outside `akshar-core` so `akshar-core` stays `#![forbid(unsafe_code)]`.
#[derive(Clone)]
pub struct Bytes(Arc<dyn AsRef<[u8]> + Send + Sync>);

impl Bytes {
    /// Wraps an owned `Vec<u8>`.
    pub fn from_vec(data: Vec<u8>) -> Self {
        Self(Arc::new(data))
    }

    /// Wraps a static byte slice without copying.
    pub fn from_static(data: &'static [u8]) -> Self {
        Self(Arc::new(data))
    }

    /// Wraps any thread-safe byte-slice owner (for example an `mmap` wrapper in `akshar-jni`).
    pub fn from_backing<B>(backing: B) -> Self
    where
        B: AsRef<[u8]> + Send + Sync + 'static,
    {
        Self(Arc::new(backing))
    }

    /// Returns the underlying byte slice.
    pub fn as_slice(&self) -> &[u8] {
        (*self.0).as_ref()
    }
}

impl AsRef<[u8]> for Bytes {
    fn as_ref(&self) -> &[u8] {
        self.as_slice()
    }
}

impl Deref for Bytes {
    type Target = [u8];

    fn deref(&self) -> &Self::Target {
        self.as_slice()
    }
}

impl fmt::Debug for Bytes {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "Bytes(len={})", self.len())
    }
}

/// Monotonic cooperative cancellation token shared between the host and an engine instance.
#[derive(Clone, Debug, Default)]
pub struct CancelToken {
    generation: Arc<AtomicU64>,
}

impl CancelToken {
    /// Creates a token initialized at generation 0.
    pub fn new() -> Self {
        Self {
            generation: Arc::new(AtomicU64::new(0)),
        }
    }

    /// Advances the generation and returns the new generation id.
    /// Any in-flight request carrying an older generation will observe cancellation.
    pub fn cancel_and_bump(&self) -> u64 {
        self.generation.fetch_add(1, Ordering::AcqRel) + 1
    }

    /// Reads the current generation id.
    pub fn current(&self) -> u64 {
        self.generation.load(Ordering::Acquire)
    }

    /// Builds a lightweight check guard for a specific request generation.
    pub fn check_for(&self, expected_generation: u64) -> CancelCheck<'_> {
        CancelCheck {
            token: self,
            expected_generation,
        }
    }
}

/// Per-request cooperative cancellation check passed into hot-path subsystem calls.
#[derive(Clone, Copy, Debug)]
pub struct CancelCheck<'a> {
    token: &'a CancelToken,
    expected_generation: u64,
}

impl<'a> CancelCheck<'a> {
    /// Returns `Err(CoreError::Cancelled)` if a newer request has superseded this one.
    pub fn check(self) -> CoreResult<()> {
        if self.token.current() != self.expected_generation {
            Err(CoreError::Cancelled)
        } else {
            Ok(())
        }
    }

    /// Returns `true` when this request has been superseded.
    pub fn is_cancelled(self) -> bool {
        self.token.current() != self.expected_generation
    }
}

// -----------------------------------------------------------------------------
// Lexicon & eligibility types (mirrors LexiconEligibility.kt, LexiconAliases.kt)
// -----------------------------------------------------------------------------

/// Bitflags stored in the low nibble of an entry's `flags` byte (`DictionaryRow`).
pub const FLAG_POSSIBLY_OFFENSIVE: u8 = 1;
pub const FLAG_SECONDARY_VARIANT: u8 = 2;
pub const FLAG_EXTENDED_VOCABULARY: u8 = 4;
pub const FLAG_COMPOUND: u8 = 8;

/// High-nibble tier code written into an `AKD1` entry's `flags` byte (`LexiconTier`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
#[repr(u8)]
pub enum LexiconTier {
    Unclassified = 0,
    Common = 1,
    Rare = 2,
    Inflected = 3,
    Regional = 4,
    ProperNoun = 5,
    BoundMarker = 6,
    Unverified = 7,
    Fragment = 8,
    Misspelling = 9,
}

impl LexiconTier {
    /// Decodes the tier from an entry flags byte, matching `LexiconTier.ofFlags`.
    pub const fn of_flags(flags: u8) -> Self {
        match (flags >> 4) & 0x0F {
            0 => {
                if (flags & FLAG_EXTENDED_VOCABULARY) != 0 {
                    Self::Rare
                } else {
                    Self::Common
                }
            }
            1 => Self::Common,
            2 => Self::Rare,
            3 => Self::Inflected,
            4 => Self::Regional,
            5 => Self::ProperNoun,
            6 => Self::BoundMarker,
            7 => Self::Unverified,
            8 => Self::Fragment,
            9 => Self::Misspelling,
            _ => Self::Unverified,
        }
    }
}

/// Keyboard feature querying eligibility (`LexiconFeature`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum LexiconFeature {
    VoiceRecognition = 0,
    Transliteration = 1,
    GlideTyping = 2,
    Autocorrection = 3,
    NextWordPrediction = 4,
    WordCompletion = 5,
    DictionaryLookup = 6,
}

/// Permission level returned by eligibility checks (`CandidateUse`), ordered least to most permissive.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
#[repr(u8)]
pub enum CandidateUse {
    Never = 0,
    ExactOnly = 1,
    Penalized = 2,
    Normal = 3,
}

/// Result of an eligibility check (`LexiconEligibility`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct LexiconEligibility {
    pub recognized: bool,
    pub candidate_use: CandidateUse,
    pub correctable: bool,
}

/// Tunable eligibility margins mirroring `LexiconEligibilityConfig.DEFAULT`.
#[derive(Debug, Clone, PartialEq)]
pub struct EligibilityConfig {
    pub tiers_enabled: bool,
    pub correction_margin: f64,
    pub completion_margin: f64,
    pub transliteration_margin: f64,
    pub transliteration_lattice_margin: f64,
    pub transliteration_completion_margin: f64,
    pub transliteration_short_form_margin: f64,
    pub neural_fusion_margin: f64,
    pub voice_penalized_bonus: f64,
    pub weak_typed_word_max_frequency: u16,
    pub weak_typed_word_min_neighbour_frequency: u16,
    pub weak_typed_word_max_edit_cost: f64,
    pub weak_form_max_weight: u16,
    pub recognition_tail_roots: bool,
    pub recognition_only_neighbour_max_edit_cost: f64,
    pub recognition_only_missing_conjunct_member: bool,
}

impl Default for EligibilityConfig {
    fn default() -> Self {
        Self {
            tiers_enabled: true,
            correction_margin: 0.35,
            completion_margin: 0.55,
            transliteration_margin: 0.75,
            transliteration_lattice_margin: 0.45,
            transliteration_completion_margin: 0.40,
            transliteration_short_form_margin: 1.0,
            neural_fusion_margin: 1.0,
            voice_penalized_bonus: 0.5,
            weak_typed_word_max_frequency: 50,
            weak_typed_word_min_neighbour_frequency: 350,
            weak_typed_word_max_edit_cost: 0.60,
            weak_form_max_weight: 0,
            recognition_tail_roots: false,
            recognition_only_neighbour_max_edit_cost: 0.0,
            recognition_only_missing_conjunct_member: false,
        }
    }
}

/// One phonetic Romanized match returned by [`crate::traits::NepaliLexiconStore::lookup_romanized`],
/// mirroring `NepaliCoreLexicon.RomanMatch`.
#[derive(Debug, Clone, PartialEq)]
pub struct RomanMatch {
    pub entry: LexiconEntry,
    pub quality: f64,
    pub explicit_alias: bool,
    pub auto_exact: bool,
    pub romanization: String,
    pub in_core_lexicon: bool,
    pub listed_spelling: bool,
}

impl RomanMatch {
    #[inline]
    pub const fn is_exact(&self) -> bool {
        self.explicit_alias || self.auto_exact || self.listed_spelling
    }
}

/// One lexicon entry (`NepaliCoreLexicon.Entry`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LexiconEntry {
    pub word: String,
    pub frequency: u16,
    pub aliases: Vec<String>,
    pub flags: u8,
}

impl LexiconEntry {
    pub const fn is_possibly_offensive(&self) -> bool {
        (self.flags & FLAG_POSSIBLY_OFFENSIVE) != 0
    }

    pub const fn is_secondary_variant(&self) -> bool {
        (self.flags & FLAG_SECONDARY_VARIANT) != 0
    }

    pub const fn is_extended_vocabulary(&self) -> bool {
        (self.flags & FLAG_EXTENDED_VOCABULARY) != 0
    }

    pub const fn is_compound(&self) -> bool {
        (self.flags & FLAG_COMPOUND) != 0
    }

    pub const fn tier(&self) -> LexiconTier {
        LexiconTier::of_flags(self.flags)
    }
}

/// Reason a correction alias maps `input` to `preferred` (`LexiconAliasKind`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum LexiconAliasKind {
    Misspelling = 0,
    Joiner = 1,
    ConjunctOrder = 2,
    Eyelash = 3,
    Variant = 4,
    Other = 5,
}

impl LexiconAliasKind {
    pub const fn is_correction(self) -> bool {
        !matches!(self, Self::Variant | Self::Other)
    }
}

/// One row of `akshar_ne_aliases_v1.tsv` (`LexiconAlias`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LexiconAlias {
    pub input: String,
    pub preferred: String,
    pub kind: LexiconAliasKind,
}

/// Result of `MisspellingIndex.find` for Romanized one-consonant typos.
#[derive(Debug, Clone, PartialEq)]
pub struct MisspellingMatch {
    pub entry: LexiconEntry,
    pub distance: f64,
    pub is_confident: bool,
}

/// One next-word prediction from `LanguageModelStore::predict`.
#[derive(Debug, Clone, PartialEq)]
pub struct LmPrediction {
    pub word_id: u32,
    pub word: String,
    pub log_prob: f32,
}

// -----------------------------------------------------------------------------
// Typing request/response & privacy types
// -----------------------------------------------------------------------------

/// Active typing mode matching Akshar's three NLP providers.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum InputMode {
    RomanizedNepali = 0,
    DevanagariDirect = 1,
    EnglishLatin = 2,
}

/// Centralized privacy posture enforced inside both Kotlin and `akshar-core`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum PrivacyMode {
    /// Ordinary prose field with personalization allowed.
    Normal = 0,
    /// Incognito or `IME_FLAG_NO_PERSONALIZED_LEARNING`: never learns; reads overlay only if allowed.
    PrivateSession = 1,
    /// Password, PIN, email, or non-text field: empty suggestions, no LM, no overlay, no learning.
    SensitiveField = 2,
}

/// Bilingual vs Nepali-only transliteration preference (`TransliterationMode`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum TransliterationMode {
    BilingualMixed = 0,
    NepaliOnly = 1,
}

/// Per-field behavioural flags evaluated once by Kotlin `AksharInputPolicy`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FieldPolicy {
    pub allow_auto_commit: bool,
    pub allow_suggestions: bool,
    pub allow_language_model: bool,
    pub allow_possibly_offensive: bool,
    pub autocorrect_opt_in: bool,
    pub devanagari_digit_candidate: bool,
    pub transliteration_mode: TransliterationMode,
}

impl Default for FieldPolicy {
    fn default() -> Self {
        Self {
            allow_auto_commit: true,
            allow_suggestions: true,
            allow_language_model: true,
            allow_possibly_offensive: false,
            autocorrect_opt_in: false,
            devanagari_digit_candidate: false,
            transliteration_mode: TransliterationMode::BilingualMixed,
        }
    }
}

/// Coarse single-call keystroke suggestion request.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SuggestionRequest {
    pub mode: InputMode,
    pub composing: String,
    pub text_before_cursor: String,
    pub text_after_cursor: String,
    pub previous_word: Option<String>,
    pub previous_previous_word: Option<String>,
    pub max_candidates: u8,
    pub privacy: PrivacyMode,
    pub can_use_personal_data: bool,
    pub field: FieldPolicy,
    pub epoch_day: i64,
    pub generation: u64,
}

/// Category of a returned suggestion candidate.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum CandidateKind {
    Word = 0,
    SmartPhrase = 1,
    Date = 2,
    DevanagariDigit = 3,
}

/// Ranked candidate returned to the IME strip or benchmark parity recorder.
#[derive(Debug, Clone, PartialEq)]
pub struct Candidate {
    pub text: String,
    pub secondary_text: Option<String>,
    pub raw_typed_text: Option<String>,
    pub confidence: f64,
    pub kind: CandidateKind,
    pub is_auto_commit: bool,
    pub is_verbatim: bool,
    pub is_eligible_for_user_removal: bool,
}

/// Coarse single-call keystroke suggestion response.
#[derive(Debug, Clone, PartialEq)]
pub struct SuggestionResponse {
    pub candidates: Vec<Candidate>,
    pub auto_commit_index: Option<u8>,
    pub smart_phrase_replace_utf16: u32,
    pub generation: u64,
}

/// Stateless Devanagari key composition edit (`ComposeAction`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ComposeAction {
    /// Number of UTF-16 code units before the cursor to replace.
    pub delete_utf16_before_cursor: u32,
    pub insert_text: String,
}

/// Script-aware Backspace plan (`DevanagariDeletionEngine`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct DeletionPlan {
    /// `Some(n)` deletes `n` UTF-16 code units; `None` delegates to platform ICU grapheme delete.
    pub delete_utf16_before_cursor: Option<u32>,
}

// -----------------------------------------------------------------------------
// Morphology, autocorrect, personalization, glide, Smart Phrase, voice types
// -----------------------------------------------------------------------------

/// Spelling quality classification of a morphological analysis (`morph.Spelling`).
///
/// Exact Kotlin `morph.Spelling` order:
/// `Standard (0) < Variant (1) < Joined (2) < Alternative (3) < Misspelt (4)`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
#[repr(u8)]
pub enum SpellingLevel {
    Standard = 0,
    Variant = 1,
    Joined = 2,
    Alternative = 3,
    Misspelt = 4,
}

impl SpellingLevel {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Standard => "STANDARD",
            Self::Variant => "VARIANT",
            Self::Joined => "JOINED",
            Self::Alternative => "ALTERNATIVE",
            Self::Misspelt => "MISSPELT",
        }
    }

    pub const fn from_ordinal(ord: u8) -> Option<Self> {
        match ord {
            0 => Some(Self::Standard),
            1 => Some(Self::Variant),
            2 => Some(Self::Joined),
            3 => Some(Self::Alternative),
            4 => Some(Self::Misspelt),
            _ => None,
        }
    }
}

/// Word recognition snapshot shared across features (`morph.WordRecognition`).
///
/// Uses `Arc<str>` for `word` and `root` to avoid cloning strings on hot cache-hit paths.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WordRecognition {
    pub word: Arc<str>,
    pub is_listed: bool,
    pub is_personal: bool,
    pub is_form: bool,
    pub is_weak_form: bool,
    pub flags: u8,
    pub weight: u16,
    pub root: Option<Arc<str>>,
    /// Best spelling level (`analysis_spelling`, or `weak_spelling` when `analysis_spelling` is `None`).
    pub spelling: Option<SpellingLevel>,
    /// Spelling level of the strong (non-weak-root) morphological analysis, if present.
    pub analysis_spelling: Option<SpellingLevel>,
    /// Spelling level of the weak-root morphological analysis, if present.
    pub weak_spelling: Option<SpellingLevel>,
}

impl WordRecognition {
    /// Exact Kotlin `WordRecognition.isKnown(upTo, weakRoots)`.
    pub fn is_known(
        &self,
        up_to: SpellingLevel,
        weak_roots: bool,
        config: &EligibilityConfig,
    ) -> bool {
        if self.is_personal {
            return true;
        }
        if self.is_listed {
            let tier = if config.tiers_enabled {
                LexiconTier::of_flags(self.flags)
            } else {
                LexiconTier::of_flags(self.flags & 0x0F)
            };
            return !config.tiers_enabled
                || !matches!(tier, LexiconTier::Fragment | LexiconTier::Misspelling);
        }
        if let Some(sp) = self.analysis_spelling {
            if sp <= up_to {
                return weak_roots || self.weight > config.weak_form_max_weight;
            }
        }
        weak_roots && self.weak_spelling.is_some_and(|sp| sp <= up_to)
    }
}

/// One Devanagari spelling correction (`NepaliAutocorrectEngine.Correction`).
#[derive(Debug, Clone, PartialEq)]
pub struct SpellingCorrection {
    pub word: String,
    pub cost: f64,
    pub confidence: f64,
    pub frequency: u16,
    pub is_personal: bool,
    pub is_recorded_alias: bool,
}

/// User personal word entry (`UserLexiconOverlay.PersonalWord`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PersonalWord {
    pub word: String,
    pub frequency: u16,
    pub locale_tag: String,
    pub is_explicit: bool,
    pub confirm_count: u32,
    pub last_used_epoch_day: i64,
}

/// Manual user dictionary entry synced from Android Room / System User Dictionary.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ManualDictionaryEntry {
    pub word: String,
    pub frequency: u16,
    pub locale_tag: String,
    pub shortcut: Option<String>,
}

/// User Romanized input-to-target preference (`UserLexiconOverlay.RomanizedPreference`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RomanizedPreference {
    pub roman_key: String,
    pub target_word: String,
    pub is_verbatim: bool,
    pub accept_count: u32,
    pub reject_count: u32,
    pub last_used_epoch_day: i64,
}

/// Personalization state mutation sent from Kotlin/desktop hosts to `akshar-core`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum OverlayMutation {
    SyncManualEntries(Vec<ManualDictionaryEntry>),
    AddWord {
        word: String,
        frequency: u16,
        locale_tag: Option<String>,
    },
    RemoveWord {
        word: String,
    },
    AddShortcut {
        shortcut: String,
        expansion: String,
    },
    RemoveShortcut {
        shortcut: String,
    },
    RecordCommit {
        word: String,
        previous_word: Option<String>,
        privacy: PrivacyMode,
    },
    RecordConfirmedWord {
        word: String,
        is_explicit_tap: bool,
        known_in_static_lexicon: bool,
        epoch_day: i64,
        locale_tag: Option<String>,
        privacy: PrivacyMode,
    },
    RollbackWordConfirmation {
        word: String,
        was_explicit_tap: bool,
        privacy: PrivacyMode,
    },
    RecordRomanizedPreference {
        roman_input: String,
        target_word: String,
        is_verbatim: bool,
        is_auto_committed: bool,
        epoch_day: i64,
        privacy: PrivacyMode,
    },
    RecordRejection {
        raw_typed: String,
        rejected_text: String,
        epoch_day: i64,
        privacy: PrivacyMode,
    },
    BlockWord {
        word: String,
        privacy: PrivacyMode,
    },
    UnblockWord {
        word: String,
        privacy: PrivacyMode,
    },
    ClearLearnedHistory,
    ApplyDailyMaintenance {
        epoch_day: i64,
    },
    ImportLearnedTsv(String),
    ImportFullTsv {
        tsv: String,
        replace: bool,
    },
}

/// Glide routing mode (`GlideRoutingMode`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum GlideMode {
    Disabled = 0,
    LatinDirect = 1,
    RomanizedNepali = 2,
}

/// Single alphabetic key geometry (`GlideKeyGeometry`).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct KeyGeometry {
    pub codepoint: u32,
    pub center_x: f32,
    pub center_y: f32,
    pub width: f32,
    pub height: f32,
}

/// Single 2D touch sample along a glide path.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct GlidePoint {
    pub x: f32,
    pub y: f32,
}

/// Coarse glide evaluation request.
#[derive(Debug, Clone, PartialEq)]
pub struct GlideRequest {
    pub mode: GlideMode,
    pub points: Vec<GlidePoint>,
    pub previous_word: Option<String>,
    pub previous_previous_word: Option<String>,
    pub max_candidates: u8,
    pub privacy: PrivacyMode,
    pub can_use_personal_data: bool,
    pub allow_possibly_offensive: bool,
    pub generation: u64,
}

/// Resolved glide output (`ResolvedGlideResult`).
#[derive(Debug, Clone, PartialEq)]
pub struct GlideResult {
    pub primary_commit_text: Option<String>,
    pub raw_source_text: Option<String>,
    pub captured_key_path: Option<String>,
    pub candidates: Vec<Candidate>,
}

/// User-saved Smart Phrase entry (mirrors `feat/smart-phrase` `SmartPhrase`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SmartPhrase {
    pub id: i64,
    pub text: String,
    pub nepali_shortcut: Option<String>,
    pub roman_shortcut: Option<String>,
}

/// Smart Phrase match directly before cursor (`SmartPhraseMatch`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SmartPhraseMatch {
    pub phrase: SmartPhrase,
    pub typed: String,
    pub replace_utf16: u32,
}

/// Punctuation mark decided between voice segments (`NepaliSentenceBoundary.Mark`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum SentenceBoundaryMark {
    None = 0,
    Danda = 1,
    Question = 2,
    Exclamation = 3,
    Comma = 4,
}

/// Output of voice segment post-processing (`NepaliSpeechPostProcessor`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VoiceSegmentResult {
    pub words: Vec<String>,
    pub boundary_mark: SentenceBoundaryMark,
}

/// Asset bundle handed into `AksharEngine` constructors without direct FS access.
#[derive(Clone, Debug, Default)]
pub struct EngineAssets {
    pub nepali_akd: Option<Bytes>,
    pub nepali_aliases_tsv: Option<Bytes>,
    pub nepali_roman_tsv: Option<Bytes>,
    pub english_tsv: Option<Bytes>,
    pub mixed_case_names: Option<Bytes>,
    pub language_model_aklm: Vec<Bytes>,
    pub eligibility: EligibilityConfig,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bytes_wraps_vec_and_static_without_copy() {
        let a = Bytes::from_static(b"AKD1");
        let b = Bytes::from_vec(vec![1, 2, 3, 4]);
        assert_eq!(&*a, b"AKD1");
        assert_eq!(b.as_slice(), &[1, 2, 3, 4]);
    }

    #[test]
    fn cancel_token_detects_bump() {
        let token = CancelToken::new();
        let g1 = token.cancel_and_bump();
        let check1 = token.check_for(g1);
        assert!(check1.check().is_ok());
        assert!(!check1.is_cancelled());

        let g2 = token.cancel_and_bump();
        assert_eq!(g2, g1 + 1);
        assert_eq!(check1.check(), Err(CoreError::Cancelled));
        assert!(token.check_for(g2).check().is_ok());
    }

    #[test]
    fn lexicon_tier_decodes_flags_like_kotlin() {
        assert_eq!(LexiconTier::of_flags(0), LexiconTier::Common);
        assert_eq!(
            LexiconTier::of_flags(FLAG_EXTENDED_VOCABULARY),
            LexiconTier::Rare
        );
        assert_eq!(LexiconTier::of_flags(7 << 4), LexiconTier::Unverified);
        assert_eq!(LexiconTier::of_flags(9 << 4), LexiconTier::Misspelling);
        assert_eq!(LexiconTier::of_flags(15 << 4), LexiconTier::Unverified);
    }
}
