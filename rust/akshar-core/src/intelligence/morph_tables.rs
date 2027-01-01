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

//! Static morphological tables built once via [`OnceLock`]:
//! - `RulePriorTable` (`morph/RulePriorTable.kt`)
//! - `VerbParadigm` reversed-tail flat trie & copulas (`morph/VerbParadigm.kt`)
//! - `FormCells` paradigm cell tables (`morph/FormCells.kt`)

use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

use crate::intelligence::helpers::{char_len, LETTER_RA, VIRAMA, ZWJ};
use crate::intelligence::morphology::{
    Morph, MorphTag, NominalMorphology, RootClass, RuleLabels, Spelling, VerbFeatures, VerbTense,
};
use crate::intelligence::verb_forms::{Finiteness, Person};

// -----------------------------------------------------------------------------
// RulePriorTable (mirrors morph/RulePriorTable.kt)
// -----------------------------------------------------------------------------

pub const DEFAULT_PRIOR_STEPS: i32 = 23;

pub struct RulePriorTables {
    pub by_category: HashMap<&'static str, i32>,
    pub by_rule: HashMap<&'static str, i32>,
}

static RULE_PRIOR_TABLES: OnceLock<RulePriorTables> = OnceLock::new();

pub fn rule_prior_tables() -> &'static RulePriorTables {
    RULE_PRIOR_TABLES.get_or_init(|| {
        let mut by_category: HashMap<&'static str, i32> = HashMap::with_capacity(188);
        let mut put_cat = |steps: i32, keys: &[&'static str]| {
            for &k in keys {
                by_category.insert(k, steps);
            }
        };
        put_cat(
            0,
            &[
                "VERB.COMPOUND_CONTINUOUS.PERFECT_PARTICIPLE",
                "VERB.INFINITIVE",
                "VERB.PERFECT_PARTICIPLE",
                "VERB.PROSPECTIVE_PARTICIPLE",
            ],
        );
        put_cat(4, &["VERB.SIMPLE_PAST.THIRD"]);
        put_cat(
            5,
            &[
                "VERB.CAUSATIVE.IMPERFECTIVE_PARTICIPLE",
                "VERB.CONVERB",
                "VERB.PROSPECTIVE_PARTICIPLE.NEGATIVE_PREFIX",
            ],
        );
        put_cat(7, &["VERB.PRESENT.THIRD"]);
        put_cat(
            8,
            &[
                "NOUN.EMPHATIC",
                "VERB.CAUSATIVE.CONVERB",
                "VERB.CAUSATIVE.INFINITIVE",
                "VERB.HONORIFIC",
                "VERB.PERFECT_PARTICIPLE.NEGATIVE_PREFIX",
            ],
        );
        put_cat(
            9,
            &[
                "VERB.PERFECT_PARTICIPLE.FEMININE",
                "VERB.PRESENT.FIRST_SINGULAR",
            ],
        );
        put_cat(
            10,
            &[
                "ADJECTIVE.EMPHATIC",
                "VERB.CAUSATIVE.PROSPECTIVE_PARTICIPLE",
            ],
        );
        put_cat(12, &["ADJECTIVE.PLURAL", "VERB.SIMPLE_PAST.THIRD.FEMININE"]);
        put_cat(14, &["PRONOUN.CASE", "VERB.INFINITIVE+CASE"]);
        put_cat(
            15,
            &[
                "VERB.IMPERATIVE.SECOND",
                "VERB.OBLIGATION",
                "VERB.PASSIVE.CONVERB",
                "VERB.PASSIVE.PROSPECTIVE_PARTICIPLE",
                "VERB.SIMPLE_PAST.THIRD+POSTPOSITION",
            ],
        );
        put_cat(
            16,
            &[
                "VERB.CAUSATIVE.PERFECT_PARTICIPLE",
                "VERB.CAUSATIVE.SIMPLE_PAST.THIRD",
                "VERB.PASSIVE.PRESENT.THIRD.NEGATIVE",
                "VERB.SIMPLE_PAST.THIRD+CASE",
            ],
        );
        put_cat(
            17,
            &[
                "VERB.FUTURE.THIRD",
                "VERB.PASSIVE.OPTATIVE.THIRD",
                "VERB.PRESENT.THIRD.NEGATIVE",
            ],
        );
        put_cat(
            18,
            &[
                "NOUN_DIRECT.PLURAL",
                "VERB.PASSIVE.HABITUAL_PAST.THIRD",
                "VERB.PASSIVE.PRESENT.THIRD",
                "VERB.PASSIVE.PROBABLE.THIRD",
                "VERB.PASSIVE.SIMPLE_PAST.THIRD.NEGATIVE",
                "VERB.PASSIVE.UNKNOWN_PAST.THIRD",
                "VERB.PROSPECTIVE_PARTICIPLE+CASE",
            ],
        );
        put_cat(19, &["VERB.PROBABLE.THIRD"]);
        put_cat(
            20,
            &[
                "VERB.IMPERFECTIVE_PARTICIPLE",
                "VERB.PASSIVE.FUTURE.THIRD",
                "VERB.PASSIVE.IMPERFECTIVE_PARTICIPLE",
                "VERB.PASSIVE.PERFECT_PARTICIPLE",
                "VERB.PASSIVE.SIMPLE_PAST.THIRD",
            ],
        );
        put_cat(
            21,
            &[
                "VERB.FUTURE.FIRST_SINGULAR",
                "VERB.PRESENT.FIRST_PLURAL",
                "VERB.PRESENT.THIRD.FEMININE",
            ],
        );
        put_cat(
            22,
            &[
                "NOUN_DIRECT.CASE",
                "VERB.HABITUAL_PAST.THIRD",
                "VERB.OPTATIVE.FIRST_PLURAL",
                "VERB.OPTATIVE.FIRST_SINGULAR",
                "VERB.OPTATIVE.THIRD",
                "VERB.SIMPLE_PAST.THIRD.NEGATIVE",
            ],
        );
        put_cat(
            23,
            &[
                "ADJECTIVE.FEMININE",
                "NOUN.CASE",
                "NOUN.PLURAL",
                "NOUN.PLURAL+CASE",
                "NOUN.PLURAL+POSTPOSITION",
                "NOUN.POSTPOSITION",
                "NOUN_DIRECT.PLURAL+CASE",
                "NOUN_DIRECT.POSTPOSITION",
                "NUMERAL.CASE",
                "NUMERAL.POSTPOSITION",
                "PRONOUN.PLURAL+CASE",
                "PRONOUN.PLURAL+POSTPOSITION",
                "PRONOUN.POSTPOSITION",
                "VERB.FUTURE.FIRST_PLURAL",
                "VERB.FUTURE.FIRST_PLURAL.NEGATIVE",
                "VERB.FUTURE.SECOND",
                "VERB.FUTURE.SECOND.NEGATIVE",
                "VERB.FUTURE.THIRD.NEGATIVE",
                "VERB.HABITUAL_PAST.FIRST_PLURAL",
                "VERB.HABITUAL_PAST.FIRST_SINGULAR",
                "VERB.HABITUAL_PAST.SECOND",
                "VERB.HABITUAL_PAST.THIRD.FEMININE",
                "VERB.HABITUAL_PAST.THIRD.NEGATIVE",
                "VERB.IMPERFECTIVE_PARTICIPLE.FEMININE",
                "VERB.OPTATIVE.SECOND",
                "VERB.PRESENT.FIRST_PLURAL.NEGATIVE",
                "VERB.PRESENT.SECOND",
                "VERB.PRESENT.SECOND.NEGATIVE",
                "VERB.PRESENT.THIRD.NEGATIVE.FEMININE",
                "VERB.PROBABLE.FIRST_PLURAL",
                "VERB.SIMPLE_PAST.FIRST_PLURAL",
                "VERB.SIMPLE_PAST.FIRST_PLURAL.NEGATIVE",
                "VERB.SIMPLE_PAST.SECOND",
                "VERB.SIMPLE_PAST.SECOND.NEGATIVE",
                "VERB.SIMPLE_PAST.THIRD.NEGATIVE.FEMININE",
                "VERB.UNKNOWN_PAST.FIRST_PLURAL",
                "VERB.UNKNOWN_PAST.SECOND",
                "VERB.UNKNOWN_PAST.THIRD",
            ],
        );

        let mut by_rule: HashMap<&'static str, i32> = HashMap::with_capacity(182);
        let mut put_rule = |steps: i32, keys: &[&'static str]| {
            for &k in keys {
                by_rule.insert(k, steps);
            }
        };
        put_rule(
            0,
            &[
                "VERB.CONVERB:ेर",
                "VERB.IMPERATIVE.SECOND:",
                "VERB.IMPERFECTIVE_PARTICIPLE:्दै",
            ],
        );
        put_rule(
            2,
            &[
                "VERB.INFINITIVE:न",
                "VERB.SIMPLE_PAST.THIRD:े",
                "VERB.SIMPLE_PAST.THIRD:्\u{200D}यो",
            ],
        );
        put_rule(3, &["VERB.SIMPLE_PAST.THIRD:ए"]);
        put_rule(4, &["VERB.HONORIFIC:्नु+होस्"]);
        put_rule(5, &["VERB.PRESENT.THIRD:्छ"]);
        put_rule(
            6,
            &[
                "VERB.IMPERFECTIVE_PARTICIPLE:्दा",
                "VERB.PRESENT.FIRST_SINGULAR:्छु",
                "VERB.PRESENT.THIRD:्छन्",
            ],
        );
        put_rule(7, &["VERB.PERFECT_PARTICIPLE.FEMININE:एकी"]);
        put_rule(8, &["VERB.SIMPLE_PAST.THIRD.FEMININE:िन्"]);
        put_rule(10, &["VERB.PRESENT.THIRD:उँछ"]);
        put_rule(
            11,
            &["VERB.PRESENT.THIRD.NEGATIVE:्दैन", "VERB.PRESENT.THIRD:न्छन्"],
        );
        put_rule(12, &["VERB.HABITUAL_PAST.THIRD:्थे"]);
        put_rule(
            13,
            &[
                "VERB.PERFECT_PARTICIPLE:एका",
                "VERB.PRESENT.THIRD:उँछन्",
                "VERB.PRESENT.THIRD:न्छ",
            ],
        );
        put_rule(
            14,
            &[
                "VERB.CONVERB:ई",
                "VERB.IMPERFECTIVE_PARTICIPLE:ँदै",
                "VERB.PASSIVE.CONVERB:ि+एर",
                "VERB.PASSIVE.SIMPLE_PAST.THIRD:ि+ए",
            ],
        );
        put_rule(
            15,
            &[
                "VERB.FUTURE.THIRD:नेछ",
                "VERB.OPTATIVE.THIRD:योस्",
                "VERB.PASSIVE.PERFECT_PARTICIPLE:ि+एका",
                "VERB.SIMPLE_PAST.THIRD.FEMININE:इन्",
            ],
        );
        put_rule(
            16,
            &[
                "VERB.HABITUAL_PAST.THIRD.NEGATIVE:ँदैनथ्यो",
                "VERB.IMPERFECTIVE_PARTICIPLE:ँदा",
                "VERB.PASSIVE.HABITUAL_PAST.THIRD:ि+न्थ्यो",
                "VERB.PASSIVE.PERFECT_PARTICIPLE:ि+एको",
                "VERB.PASSIVE.PRESENT.THIRD:ि+न्छ",
                "VERB.PASSIVE.PROSPECTIVE_PARTICIPLE:ि+ने",
                "VERB.PASSIVE.SIMPLE_PAST.THIRD:ि+यो",
                "VERB.PRESENT.SECOND:्छौ",
                "VERB.PRESENT.THIRD.FEMININE:उँछिन्",
                "VERB.PRESENT.THIRD.FEMININE:्छिन्",
                "VERB.SIMPLE_PAST.THIRD.NEGATIVE:ेनन्",
            ],
        );
        put_rule(
            17,
            &[
                "VERB.FUTURE.FIRST_SINGULAR:्नेछु",
                "VERB.IMPERATIVE.SECOND:ऊ",
                "VERB.PRESENT.FIRST_SINGULAR:उँछु",
                "VERB.SIMPLE_PAST.SECOND:यौ",
            ],
        );
        put_rule(
            18,
            &[
                "VERB.IMPERFECTIVE_PARTICIPLE:ँदो",
                "VERB.OPTATIVE.FIRST_PLURAL:ौँ",
                "VERB.PASSIVE.PERFECT_PARTICIPLE:इ+एका",
                "VERB.PASSIVE.PROSPECTIVE_PARTICIPLE:इ+ने",
                "VERB.PASSIVE.SIMPLE_PAST.THIRD:इ+ए",
                "VERB.PASSIVE.SIMPLE_PAST.THIRD:इ+यो",
            ],
        );
        put_rule(
            19,
            &[
                "NOUN.CASE:को",
                "NOUN.CASE:मा",
                "NOUN_DIRECT.CASE:को",
                "NOUN_DIRECT.CASE:मा",
                "VERB.FUTURE.THIRD:उनेछ",
                "VERB.OPTATIVE.THIRD:ओस्",
                "VERB.PRESENT.THIRD.NEGATIVE:ँदैन",
            ],
        );
        put_rule(
            20,
            &[
                "VERB.CONVERB:एर",
                "VERB.FUTURE.FIRST_PLURAL:्नेछौँ",
                "VERB.FUTURE.SECOND:्नेछौ",
                "VERB.HABITUAL_PAST.THIRD:्थ्यो",
                "VERB.INFINITIVE:उन",
                "VERB.PRESENT.FIRST_PLURAL:्छौँ",
                "VERB.PRESENT.FIRST_SINGULAR:न्छु",
                "VERB.PROSPECTIVE_PARTICIPLE:उने",
                "VERB.SIMPLE_PAST.THIRD.NEGATIVE.FEMININE:िन",
                "VERB.SIMPLE_PAST.THIRD:यो",
            ],
        );
        put_rule(
            21,
            &[
                "VERB.FUTURE.THIRD.NEGATIVE:नेछैन",
                "VERB.HABITUAL_PAST.THIRD.FEMININE:न्थिन्",
                "VERB.HABITUAL_PAST.THIRD:न्थे",
                "VERB.HABITUAL_PAST.THIRD:न्थ्यो",
                "VERB.PRESENT.SECOND:न्छौ",
                "VERB.PRESENT.THIRD.NEGATIVE:ँदैनन्",
            ],
        );
        put_rule(
            22,
            &[
                "NOUN.CASE:का",
                "NOUN.CASE:ले",
                "VERB.FUTURE.THIRD:उनेछन्",
                "VERB.FUTURE.THIRD:्नेछ",
                "VERB.SIMPLE_PAST.FIRST_PLURAL.NEGATIVE:एनौँ",
                "VERB.UNKNOWN_PAST.THIRD:एछ",
            ],
        );
        put_rule(
            23,
            &[
                "NOUN_DIRECT.CASE:बाट",
                "NOUN_DIRECT.CASE:लाई",
                "VERB.FUTURE.FIRST_SINGULAR:उनेछु",
                "VERB.HABITUAL_PAST.THIRD:उँथे",
                "VERB.HABITUAL_PAST.THIRD:उँथ्यो",
                "VERB.IMPERATIVE.SECOND:्",
                "VERB.IMPERFECTIVE_PARTICIPLE:्दो",
                "VERB.PRESENT.FIRST_PLURAL:उँछौँ",
                "VERB.PRESENT.THIRD.FEMININE:उँछे",
                "VERB.PRESENT.THIRD.FEMININE:्छे",
                "VERB.PRESENT.THIRD.NEGATIVE:उँदैनन्",
                "VERB.PROBABLE.THIRD:एला",
            ],
        );

        RulePriorTables {
            by_category,
            by_rule,
        }
    })
}

// -----------------------------------------------------------------------------
// VerbParadigm (mirrors morph/VerbParadigm.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Host {
    None,
    PerfectO,
    PerfectA,
    PerfectI,
    Agent,
    Infinitive,
    Purpose,
    When,
    After,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
enum Joint {
    Ch,
    D,
    N,
    L,
    Nn,
    Past,
    PastY,
    Opt,
    OptO,
    ImpU,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum StemClass {
    Consonant,
    Cluster,
    IStem,
    UStem,
    Irregular,
}

impl StemClass {
    pub const ALL: [Self; 5] = [
        Self::Consonant,
        Self::Cluster,
        Self::IStem,
        Self::UStem,
        Self::Irregular,
    ];

    pub const fn infinitive_tail(self) -> &'static str {
        match self {
            Self::Consonant => "्नु",
            Self::Cluster => "नु",
            Self::IStem => "नु",
            Self::UStem => "उनु",
            Self::Irregular => "",
        }
    }

    pub const fn root_class(self) -> RootClass {
        match self {
            Self::Consonant => RootClass::VerbConsonant,
            Self::Cluster => RootClass::VerbCluster,
            Self::IStem => RootClass::VerbI,
            Self::UStem => RootClass::VerbU,
            Self::Irregular => RootClass::VerbIrregular,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Ending {
    pub features: VerbFeatures,
    pub spelling: Spelling,
    pub rarity: u8,
    pub host: Host,
    pub is_infinitive: bool,
    pub takes_negative_prefix: bool,
}

impl Ending {
    const fn with_spelling(self, spelling: Spelling) -> Self {
        Self { spelling, ..self }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Irregular {
    pub infinitive: &'static str,
    pub present: &'static str,
    pub past: &'static str,
    pub optative: &'static str,
    pub probable: &'static str,
    pub participle: &'static str,
}

pub const IRREGULARS: &[Irregular] = &[
    Irregular {
        infinitive: "हुनु",
        present: "हु",
        past: "भ",
        optative: "हो",
        probable: "हो",
        participle: "भइ",
    },
    Irregular {
        infinitive: "जानु",
        present: "जा",
        past: "ग",
        optative: "जा",
        probable: "जा",
        participle: "गइ",
    },
    Irregular {
        infinitive: "दिनु",
        present: "दि",
        past: "दि",
        optative: "दि",
        probable: "दे",
        participle: "दिइ",
    },
    Irregular {
        infinitive: "लिनु",
        present: "लि",
        past: "लि",
        optative: "लि",
        probable: "ले",
        participle: "लिइ",
    },
    Irregular {
        infinitive: "खानु",
        present: "खा",
        past: "खा",
        optative: "खा",
        probable: "खा",
        participle: "खाइ",
    },
    Irregular {
        infinitive: "लानु",
        present: "ला",
        past: "",
        optative: "ला",
        probable: "ला",
        participle: "",
    },
    Irregular {
        infinitive: "रुनु",
        present: "रु",
        past: "रो",
        optative: "रो",
        probable: "रो",
        participle: "रोइ",
    },
    Irregular {
        infinitive: "धुनु",
        present: "धु",
        past: "धो",
        optative: "धो",
        probable: "धो",
        participle: "धोइ",
    },
    Irregular {
        infinitive: "छुनु",
        present: "छु",
        past: "छो",
        optative: "छो",
        probable: "छो",
        participle: "छोइ",
    },
];

pub const EXTRA_IRREGULAR_AAUNU: Irregular = Irregular {
    infinitive: "आउनु",
    present: "",
    past: "",
    optative: "",
    probable: "",
    participle: "",
};

#[derive(Debug, Clone)]
pub struct ParadigmMatch {
    pub tail: String,
    pub tail_chars: usize,
    pub tail_first: char,
    pub tail_second: Option<char>,
    pub cls: StemClass,
    pub ending: Ending,
    pub irregular: Option<Irregular>,
}

impl ParadigmMatch {
    fn new(tail: String, cls: StemClass, ending: Ending, irregular: Option<Irregular>) -> Self {
        let mut chars = tail.chars();
        let tail_first = chars.next().unwrap_or('\0');
        let tail_second = chars.next();
        let tail_chars = char_len(&tail);
        Self {
            tail,
            tail_chars,
            tail_first,
            tail_second,
            cls,
            ending,
            irregular,
        }
    }
}

struct ParadigmRow {
    text: String,
    joint: Joint,
    ending: Ending,
}

pub struct VerbParadigmData {
    pub matches: Vec<ParadigmMatch>,
    letters: Vec<char>,
    first_child: Vec<i32>,
    next_sibling: Vec<i32>,
    node_matches: Vec<Vec<usize>>,
    pub copulas: HashMap<&'static str, VerbFeatures>,
}

impl VerbParadigmData {
    pub fn step(&self, node: usize, letter: char) -> Option<usize> {
        let mut child = self.first_child[node];
        while child >= 0 {
            let idx = child as usize;
            if self.letters[idx] == letter {
                return Some(idx);
            }
            child = self.next_sibling[idx];
        }
        None
    }

    pub fn matches_at(&self, node: usize) -> &[usize] {
        &self.node_matches[node]
    }

    #[allow(dead_code)]
    pub fn node_count(&self) -> usize {
        self.letters.len()
    }

    pub fn matches_of_class(&self, cls: StemClass) -> Vec<&ParadigmMatch> {
        self.matches.iter().filter(|m| m.cls == cls).collect()
    }

    pub fn matches_of_irregular(&self, infinitive: &str) -> Vec<&ParadigmMatch> {
        self.matches
            .iter()
            .filter(|m| m.irregular.is_some_and(|ir| ir.infinitive == infinitive))
            .collect()
    }
}

static VERB_PARADIGM: OnceLock<VerbParadigmData> = OnceLock::new();

pub fn verb_paradigm() -> &'static VerbParadigmData {
    VERB_PARADIGM.get_or_init(build_verb_paradigm)
}

#[allow(clippy::too_many_arguments)]
fn add_rows(
    rows: &mut Vec<ParadigmRow>,
    joint: Joint,
    tense: VerbTense,
    person: Person,
    texts: &[&str],
    finiteness: Finiteness,
    negative: bool,
    imperative: bool,
    rarity: u8,
    host: Host,
    negatable: bool,
) {
    for &raw in texts {
        let feminine = raw.ends_with('*');
        let variant = raw.starts_with('~');
        let text = raw
            .strip_prefix('~')
            .unwrap_or(raw)
            .strip_suffix('*')
            .unwrap_or_else(|| raw.strip_prefix('~').unwrap_or(raw));
        rows.push(ParadigmRow {
            text: text.to_owned(),
            joint,
            ending: Ending {
                features: VerbFeatures {
                    tense,
                    person,
                    finiteness,
                    is_negative: negative,
                    is_imperative: imperative,
                    is_feminine: feminine,
                },
                spelling: if variant {
                    Spelling::Variant
                } else {
                    Spelling::Standard
                },
                rarity: if feminine { rarity.max(1) } else { rarity },
                host,
                is_infinitive: tense == VerbTense::Infinitive && text == "नु",
                takes_negative_prefix: negatable,
            },
        });
    }
}

fn with_vowel_sign(text: &str) -> String {
    let mut chars = text.chars();
    let first = chars.next().unwrap_or('\0');
    let sign = match first {
        'ए' => 'े',
        'इ' => 'ि',
        'ई' => 'ी',
        'औ' => 'ौ',
        'ऊ' => 'ू',
        'उ' => 'ु',
        'ओ' => 'ो',
        other => other,
    };
    let mut out = String::with_capacity(text.len());
    out.push(sign);
    out.push_str(chars.as_str());
    out
}

fn tail_for(row: &ParadigmRow, cls: StemClass) -> Option<String> {
    match cls {
        StemClass::Consonant => match row.joint {
            Joint::Ch | Joint::D | Joint::N | Joint::L | Joint::PastY => {
                let mut s = String::with_capacity(row.text.len() + 3);
                s.push(VIRAMA);
                s.push_str(&row.text);
                Some(s)
            }
            Joint::Nn | Joint::ImpU => None,
            Joint::Past | Joint::Opt | Joint::OptO => Some(with_vowel_sign(&row.text)),
        },
        StemClass::Cluster => match row.joint {
            Joint::Ch => Some(format!("न्{}", row.text)),
            Joint::D => Some(format!("ँ{}", row.text)),
            Joint::N | Joint::L | Joint::Nn => Some(row.text.clone()),
            Joint::PastY => {
                let mut s = String::with_capacity(row.text.len() + 3);
                s.push(VIRAMA);
                s.push_str(&row.text);
                Some(s)
            }
            Joint::ImpU => None,
            Joint::Past | Joint::Opt | Joint::OptO => Some(with_vowel_sign(&row.text)),
        },
        StemClass::IStem => match row.joint {
            Joint::Ch => Some(format!("न्{}", row.text)),
            Joint::D => Some(format!("ँ{}", row.text)),
            Joint::ImpU => None,
            _ => Some(row.text.clone()),
        },
        StemClass::UStem => match row.joint {
            Joint::Ch | Joint::D => Some(format!("उँ{}", row.text)),
            Joint::N | Joint::L | Joint::Nn => Some(format!("उ{}", row.text)),
            _ => Some(row.text.clone()),
        },
        StemClass::Irregular => None,
    }
}

fn irregular_surface(row: &ParadigmRow, v: &Irregular) -> Option<String> {
    match row.joint {
        Joint::Ch => Some(format!("{}न्{}", v.present, row.text)),
        Joint::D => Some(format!("{}ँ{}", v.present, row.text)),
        Joint::N | Joint::Nn => Some(format!("{}{}", v.present, row.text)),
        Joint::L | Joint::OptO | Joint::ImpU => Some(format!("{}{}", v.probable, row.text)),
        Joint::Opt => Some(format!("{}{}", v.optative, row.text)),
        Joint::Past | Joint::PastY => {
            if v.past.is_empty() {
                None
            } else {
                Some(format!("{}{}", v.past, row.text))
            }
        }
    }
}

fn build_verb_paradigm() -> VerbParadigmData {
    use Finiteness::{Finite as F, NonFinite as N, Weak as W};
    use Person::{
        FirstPlural as P1P, FirstSingular as P1S, Honorific as PH, Second as P2, Third as P3,
        Unknown as PX,
    };

    let mut rows = Vec::new();

    // present()
    let t = VerbTense::Present;
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P3,
        &["छ", "छन्"],
        F,
        false,
        false,
        0,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P3,
        &["छे*", "छिन्*"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P1S,
        &["छु"],
        F,
        false,
        false,
        0,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P1P,
        &["छौँ", "~छौं"],
        F,
        false,
        false,
        0,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P2,
        &["छौ", "छस्"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P2,
        &["~छेस्*", "~छ्यौ*"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P3,
        &["दछ", "दछन्"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P3,
        &["दछे*", "दछिन्*"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P1S,
        &["दछु"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P1P,
        &["दछौँ", "~दछौं"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P2,
        &["दछौ", "दछस्"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P3,
        &["दैन", "दैनन्"],
        F,
        true,
        false,
        0,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P3,
        &["दिन*", "दिनन्*"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P1S,
        &["दिनँ", "~दिनं"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P1P,
        &["दैनौँ", "~दैनौं"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P2,
        &["दैनौ", "दैनस्"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P2,
        &["दिनस्*"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Nn,
        t,
        P3,
        &["न्न", "न्नन्"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Nn,
        t,
        P1S,
        &["न्नँ", "~न्नं"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Nn,
        t,
        P1P,
        &["न्नौँ", "~न्नौं"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Nn,
        t,
        P2,
        &["न्नौ", "न्नस्"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );

    // habitual()
    let t = VerbTense::HabitualPast;
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P3,
        &["थ्यो", "थे"],
        F,
        false,
        false,
        0,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P3,
        &["थी*", "थिन्*"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P1S,
        &["थेँ", "~थें"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P1P,
        &["थ्यौँ", "~थ्यौं"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Ch,
        t,
        P2,
        &["थ्यौ", "थिस्"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P3,
        &["दथ्यो", "दथे"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P3,
        &["दथी*", "दथिन्*"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P1S,
        &["दथेँ", "~दथें"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P1P,
        &["दथ्यौँ", "~दथ्यौं"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P2,
        &["दथ्यौ", "दथिस्"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P3,
        &["दैनथ्यो", "दैनथे"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P3,
        &["दिनथी*", "दिनथिन्*", "~दैनथी*", "~दैनथिन्*"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P1S,
        &["दिनथेँ", "~दैनथेँ", "~दिनथें", "~दैनथें"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P1P,
        &["दैनथ्यौँ", "~दैनथ्यौं"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::D,
        t,
        P2,
        &["दैनथ्यौ", "दैनथिस्"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Nn,
        t,
        P3,
        &["न्नथ्यो", "न्नथे"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );

    // futureAndProbable()
    let t = VerbTense::Future;
    add_rows(
        &mut rows,
        Joint::N,
        t,
        P3,
        &["नेछ", "नेछन्"],
        F,
        false,
        false,
        0,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::N,
        t,
        P3,
        &["नेछे*", "नेछिन्*"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::N,
        t,
        P1S,
        &["नेछु"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::N,
        t,
        P1P,
        &["नेछौँ", "~नेछौं"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::N,
        t,
        P2,
        &["नेछौ", "नेछस्"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::N,
        t,
        P3,
        &["नेछैन", "नेछैनन्"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::N,
        t,
        P1S,
        &["नेछैनँ", "~नेछैनं"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::N,
        t,
        P1P,
        &["नेछैनौँ", "~नेछैनौं"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::N,
        t,
        P2,
        &["नेछैनौ", "नेछैनस्"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    let p = VerbTense::Probable;
    add_rows(
        &mut rows,
        Joint::L,
        p,
        P3,
        &["ला", "लान्"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::L,
        p,
        P3,
        &["ली*", "लिन्*"],
        F,
        false,
        false,
        2,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::L,
        p,
        P2,
        &["लास्"],
        F,
        false,
        false,
        2,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Opt,
        p,
        P1S,
        &["उँला", "~उंला", "~ऊँला"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Opt,
        p,
        P1P,
        &["औँला", "~औंला"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Opt,
        p,
        P2,
        &["औला"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );

    // past()
    let t = VerbTense::SimplePast;
    add_rows(
        &mut rows,
        Joint::PastY,
        t,
        P3,
        &["यो"],
        F,
        false,
        false,
        0,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::PastY,
        t,
        P1P,
        &["यौँ", "~यौं"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::PastY,
        t,
        P2,
        &["यौ"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P3,
        &["ए"],
        W,
        false,
        false,
        0,
        Host::After,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P1S,
        &["एँ", "~एं"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P3,
        &["इन्*"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P2,
        &["इस्"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P3,
        &["एन", "एनन्"],
        F,
        true,
        false,
        0,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P1P,
        &["एनौँ", "~एनौं"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P2,
        &["एनौ"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P1S,
        &["इनँ", "~इनं"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P3,
        &["इन*"],
        W,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P3,
        &["इनन्*"],
        F,
        true,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        t,
        P2,
        &["इनस्"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    let u = VerbTense::UnknownPast;
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P3,
        &["एछ", "एछन्"],
        F,
        false,
        false,
        1,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P3,
        &["इछे*", "~इछ*", "इछिन्*"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P1S,
        &["एछु"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P1P,
        &["एछौँ", "~एछौं"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P2,
        &["एछौ", "एछस्"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P2,
        &["~इछेस्*", "~इछ्यौ*"],
        F,
        false,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P3,
        &["एनछ", "एनछन्"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P3,
        &["इनछे*", "इनछिन्*"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P1S,
        &["एनछु"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P1P,
        &["एनछौँ", "~एनछौं"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        u,
        P2,
        &["एनछौ", "एनछस्"],
        F,
        true,
        false,
        2,
        Host::None,
        false,
    );

    // imperativeAndOptative()
    let i = VerbTense::Imperative;
    add_rows(
        &mut rows,
        Joint::ImpU,
        i,
        P2,
        &["ऊ"],
        F,
        false,
        true,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::N,
        i,
        PH,
        &["नुस्"],
        F,
        false,
        true,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::N,
        i,
        PH,
        &["~नोस्", "~नुहोस"],
        F,
        false,
        true,
        2,
        Host::None,
        true,
    );
    let o = VerbTense::Optative;
    add_rows(
        &mut rows,
        Joint::Opt,
        o,
        P1S,
        &["ऊँ", "~ऊं", "~उँ"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Opt,
        o,
        P1P,
        &["औँ", "~औं"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Opt,
        o,
        P3,
        &["ऊन्", "~उन्"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::OptO,
        o,
        P3,
        &["ओस्"],
        F,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        o,
        P2,
        &["एस्"],
        F,
        false,
        false,
        2,
        Host::None,
        true,
    );

    // nonFinite()
    let inf = VerbTense::Infinitive;
    add_rows(
        &mut rows,
        Joint::N,
        inf,
        PX,
        &["नु"],
        N,
        false,
        false,
        0,
        Host::Infinitive,
        true,
    );
    add_rows(
        &mut rows,
        Joint::N,
        inf,
        PX,
        &["न"],
        N,
        false,
        false,
        0,
        Host::Purpose,
        true,
    );
    add_rows(
        &mut rows,
        Joint::N,
        inf,
        PX,
        &["नै"],
        N,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::N,
        inf,
        PX,
        &["~नू"],
        N,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::N,
        inf,
        PX,
        &["नाले", "नाका", "नाको", "नासाथ"],
        N,
        false,
        false,
        2,
        Host::None,
        true,
    );
    let ne = VerbTense::ProspectiveParticiple;
    add_rows(
        &mut rows,
        Joint::N,
        ne,
        PX,
        &["ने"],
        N,
        false,
        false,
        0,
        Host::Agent,
        true,
    );
    let d = VerbTense::ImperfectiveParticiple;
    add_rows(
        &mut rows,
        Joint::D,
        d,
        PX,
        &["दै"],
        N,
        false,
        false,
        0,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::D,
        d,
        PX,
        &["दा"],
        N,
        false,
        false,
        0,
        Host::When,
        true,
    );
    add_rows(
        &mut rows,
        Joint::D,
        d,
        PX,
        &["दो", "दी*", "दाखेरि", "दैमा"],
        N,
        false,
        false,
        2,
        Host::None,
        true,
    );
    let e = VerbTense::PerfectParticiple;
    add_rows(
        &mut rows,
        Joint::Past,
        e,
        PX,
        &["एको"],
        N,
        false,
        false,
        0,
        Host::PerfectO,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        e,
        PX,
        &["एका"],
        N,
        false,
        false,
        0,
        Host::PerfectA,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        e,
        PX,
        &["एकी*"],
        N,
        false,
        false,
        1,
        Host::PerfectI,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        e,
        PX,
        &["एकै"],
        N,
        false,
        false,
        2,
        Host::None,
        true,
    );
    let c = VerbTense::Converb;
    add_rows(
        &mut rows,
        Joint::Past,
        c,
        PX,
        &["एर"],
        N,
        false,
        false,
        0,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        c,
        PX,
        &["एरै", "ईकन"],
        N,
        false,
        false,
        2,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        c,
        PX,
        &["ई"],
        N,
        false,
        false,
        1,
        Host::None,
        true,
    );
    add_rows(
        &mut rows,
        Joint::Past,
        c,
        PX,
        &["~इ", "~इकन"],
        N,
        false,
        false,
        2,
        Host::None,
        true,
    );

    // buildMatches()
    let mut matches = Vec::new();
    for row in &rows {
        for cls in StemClass::ALL {
            let Some(tail) = tail_for(row, cls) else {
                continue;
            };
            let variant = cls == StemClass::IStem && row.joint == Joint::L;
            let ending = if variant {
                row.ending.with_spelling(Spelling::Variant)
            } else {
                row.ending
            };
            matches.push(ParadigmMatch::new(tail, cls, ending, None));
            if cls == StemClass::IStem && row.joint == Joint::L {
                matches.push(ParadigmMatch::new(
                    format!("ए{}", row.text),
                    cls,
                    row.ending,
                    None,
                ));
            }
            if cls == StemClass::Consonant && row.joint == Joint::PastY {
                let mut eyelash_tail = String::with_capacity(row.text.len() + 6);
                eyelash_tail.push(VIRAMA);
                eyelash_tail.push(ZWJ);
                eyelash_tail.push_str(&row.text);
                matches.push(ParadigmMatch::new(eyelash_tail, cls, row.ending, None));
            }
        }
        for v in IRREGULARS {
            let Some(surface) = irregular_surface(row, v) else {
                continue;
            };
            matches.push(ParadigmMatch::new(
                surface,
                StemClass::Irregular,
                row.ending,
                Some(*v),
            ));
        }
    }

    let simple = |features: VerbFeatures, spelling: Spelling, rarity: u8| Ending {
        features,
        spelling,
        rarity,
        host: Host::None,
        is_infinitive: false,
        takes_negative_prefix: true,
    };
    let opt = VerbFeatures {
        tense: VerbTense::Optative,
        person: P3,
        finiteness: F,
        is_negative: false,
        is_imperative: false,
        is_feminine: false,
    };
    for text in ["योस्", "यून्"] {
        matches.push(ParadigmMatch::new(
            text.to_owned(),
            StemClass::IStem,
            simple(opt, Spelling::Standard, 1),
            None,
        ));
    }
    let mut add_irreg =
        |infinitive: &'static str, features: VerbFeatures, spelling: Spelling, forms: &[&str]| {
            let v = IRREGULARS
                .iter()
                .copied()
                .find(|x| x.infinitive == infinitive)
                .unwrap_or(EXTRA_IRREGULAR_AAUNU);
            for &form in forms {
                matches.push(ParadigmMatch::new(
                    form.to_owned(),
                    StemClass::Irregular,
                    simple(features, spelling, 1),
                    Some(v),
                ));
            }
        };
    let imp = VerbFeatures {
        tense: VerbTense::Imperative,
        person: P2,
        finiteness: F,
        is_negative: false,
        is_imperative: true,
        is_feminine: false,
    };
    add_irreg("दिनु", imp, Spelling::Standard, &["देओ", "दे"]);
    add_irreg("लिनु", imp, Spelling::Standard, &["लेओ", "ले"]);
    add_irreg("दिनु", opt, Spelling::Variant, &["दिओस्", "देऊन्", "देउन्"]);
    add_irreg("लिनु", opt, Spelling::Variant, &["लिओस्", "लेऊन्", "लेउन्"]);
    add_irreg("हुनु", opt, Spelling::Standard, &["होस्", "हुन्"]);
    add_irreg(
        "हुनु",
        VerbFeatures {
            tense: VerbTense::Probable,
            person: P1S,
            finiteness: F,
            is_negative: false,
            is_imperative: false,
            is_feminine: false,
        },
        Spelling::Standard,
        &["हुँला"],
    );
    add_irreg("जानु", imp, Spelling::Standard, &["जा"]);
    add_irreg("खानु", imp, Spelling::Standard, &["खा"]);
    add_irreg("आउनु", imp, Spelling::Standard, &["आइज"]);

    // Build flat reversed-tail trie.
    struct TempNode {
        letter: char,
        children: Vec<usize>,
        matches: Vec<usize>,
    }
    let mut temp_nodes = vec![TempNode {
        letter: '\0',
        children: Vec::new(),
        matches: Vec::new(),
    }];
    for (m_idx, m) in matches.iter().enumerate() {
        let mut node = 0usize;
        for c in m.tail.chars().rev() {
            let found = temp_nodes[node]
                .children
                .iter()
                .copied()
                .find(|&ch| temp_nodes[ch].letter == c);
            node = match found {
                Some(id) => id,
                None => {
                    let id = temp_nodes.len();
                    temp_nodes.push(TempNode {
                        letter: c,
                        children: Vec::new(),
                        matches: Vec::new(),
                    });
                    temp_nodes[node].children.push(id);
                    id
                }
            };
        }
        temp_nodes[node].matches.push(m_idx);
    }

    // BFS flatten into parallel arrays (identical order to Kotlin init).
    let mut order: Vec<usize> = Vec::with_capacity(temp_nodes.len());
    order.push(0);
    let mut first_child: Vec<i32> = Vec::with_capacity(temp_nodes.len());
    let mut next_sibling: Vec<i32> = Vec::with_capacity(temp_nodes.len());
    next_sibling.push(-1);
    let mut i = 0;
    while i < order.len() {
        let children = temp_nodes[order[i]].children.clone();
        if children.is_empty() {
            first_child.push(-1);
        } else {
            first_child.push(order.len() as i32);
        }
        for (k, &child) in children.iter().enumerate() {
            if k == children.len() - 1 {
                next_sibling.push(-1);
            } else {
                next_sibling.push((order.len() + 1) as i32);
            }
            order.push(child);
        }
        i += 1;
    }
    let letters: Vec<char> = order.iter().map(|&n| temp_nodes[n].letter).collect();
    let node_matches: Vec<Vec<usize>> = order
        .iter()
        .map(|&n| temp_nodes[n].matches.clone())
        .collect();

    // COPULAS
    let mut copulas = HashMap::new();
    let mut put_cop =
        |person: Person, negative: bool, finiteness: Finiteness, words: &[&'static str]| {
            for &w in words {
                copulas.insert(
                    w,
                    VerbFeatures {
                        tense: VerbTense::Copula,
                        person,
                        finiteness,
                        is_negative: negative,
                        is_imperative: w == "होस्",
                        is_feminine: false,
                    },
                );
            }
        };
    put_cop(
        P3,
        false,
        F,
        &[
            "छ",
            "छन्",
            "छे",
            "छिन्",
            "हो",
            "हुन्",
            "थियो",
            "थिए",
            "थिई",
            "थिइन्",
        ],
    );
    put_cop(P1S, false, F, &["छु", "हुँ", "हुं", "थिएँ", "थिएं"]);
    put_cop(P1P, false, F, &["छौँ", "छौं", "हौँ", "हौं", "थियौँ", "थियौं"]);
    put_cop(
        P2,
        false,
        F,
        &["छौ", "छस्", "छ्यौ", "छेस्", "हौ", "होस्", "थियौ", "थिइस्"],
    );
    put_cop(
        P3,
        true,
        F,
        &[
            "छैन",
            "छैनन्",
            "होइन",
            "होइनन्",
            "हैन",
            "हैनन्",
            "थिएन",
            "थिएनन्",
            "थिइनन्",
        ],
    );
    put_cop(P3, true, W, &["थिइन"]);
    put_cop(P1S, true, F, &["छैनँ", "छुइनँ", "होइनँ", "थिइनँ"]);
    put_cop(P1P, true, F, &["छैनौँ", "छैनौं", "होइनौँ", "थिएनौँ", "थिएनौं"]);
    put_cop(P2, true, F, &["छैनौ", "छैनस्", "होइनौ", "थिएनौ", "थिइनस्"]);

    VerbParadigmData {
        matches,
        letters,
        first_child,
        next_sibling,
        node_matches,
        copulas,
    }
}

// -----------------------------------------------------------------------------
// FormCells (mirrors morph/FormCells.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum UnsureRule {
    Passive,
    AuxiliaryGive,
    AuxiliaryHaste,
    NegatedPast,
    Plural,
    ObliqueSingular,
    DirectSingular,
    FeminineAdjective,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CellCondition {
    None,
    AfterRa,
    NotAfterRa,
    LongStem,
}

#[derive(Debug, Clone)]
pub struct FormCell {
    pub prefix: String,
    pub tail: String,
    pub morphs: Vec<Morph>,
    pub category: String,
    pub label: String,
    pub rarity: u8,
    pub spelling: Spelling,
    pub condition: CellCondition,
    pub vector: Option<&'static str>,
    pub unsure: Option<UnsureRule>,
    pub is_plural: bool,
}

impl FormCell {
    #[allow(clippy::too_many_arguments)]
    fn new(
        prefix: String,
        tail: String,
        morphs: Vec<Morph>,
        category: String,
        rarity: u8,
        spelling: Spelling,
        condition: CellCondition,
        vector: Option<&'static str>,
        unsure: Option<UnsureRule>,
    ) -> Self {
        let mut label = String::with_capacity(category.len() + 16);
        label.push_str(&category);
        label.push(':');
        for (idx, m) in morphs.iter().enumerate() {
            if idx > 0 {
                label.push('+');
            }
            label.push_str(&m.surface);
        }
        let is_plural = morphs.iter().any(|m| m.tag == MorphTag::Plural);
        Self {
            prefix,
            tail,
            morphs,
            category,
            label,
            rarity,
            spelling,
            condition,
            vector,
            unsure,
            is_plural,
        }
    }

    pub fn fits(&self, stem: &str) -> bool {
        match self.condition {
            CellCondition::None => true,
            CellCondition::AfterRa => stem.ends_with(LETTER_RA),
            CellCondition::LongStem => char_len(stem) >= 2,
            CellCondition::NotAfterRa => !stem.ends_with(LETTER_RA),
        }
    }
}

pub struct FormCellsData {
    by_class: HashMap<StemClass, Vec<FormCell>>,
    by_irregular: HashMap<&'static str, Vec<FormCell>>,
    pub noun: Vec<FormCell>,
    pub name: Vec<FormCell>,
    pub noun_direct: Vec<FormCell>,
    pub noun_oblique: Vec<FormCell>,
    pub noun_after_halanta: Vec<FormCell>,
    pub pronoun: Vec<FormCell>,
    pub pronoun_plural: Vec<FormCell>,
    pub numeral: Vec<FormCell>,
    pub ordinal: FormCell,
    pub own_pronoun: FormCell,
    pub adjective_o: Vec<FormCell>,
    pub derived: Vec<FormCell>,
    pub derived_by_sandhi: Vec<FormCell>,
    pub causative: Vec<FormCell>,
    pub lemma: FormCell,
}

impl FormCellsData {
    pub fn of_class(&self, cls: StemClass) -> &[FormCell] {
        self.by_class.get(&cls).map(Vec::as_slice).unwrap_or(&[])
    }

    pub fn of_irregular(&self, infinitive: &str) -> Option<&[FormCell]> {
        self.by_irregular.get(infinitive).map(Vec::as_slice)
    }
}

static FORM_CELLS: OnceLock<FormCellsData> = OnceLock::new();

pub fn form_cells() -> &'static FormCellsData {
    FORM_CELLS.get_or_init(build_form_cells)
}

fn drop_first_chars(s: &str, count: usize) -> &str {
    let mut it = s.char_indices();
    for _ in 0..count {
        if it.next().is_none() {
            return "";
        }
    }
    match it.next() {
        Some((idx, _)) => &s[idx..],
        None => "",
    }
}

fn cell_condition(m: &ParadigmMatch) -> CellCondition {
    if m.cls != StemClass::Consonant || m.tail_chars < 3 || m.tail_first != VIRAMA {
        return CellCondition::None;
    }
    match m.tail_second {
        Some(ZWJ) => CellCondition::AfterRa,
        Some('य') => CellCondition::NotAfterRa,
        _ => CellCondition::None,
    }
}

struct Chain {
    morphs: Vec<Morph>,
    rarity: u8,
    text: String,
    name: String,
}

impl Chain {
    fn new(morphs: Vec<Morph>, rarity: u8) -> Self {
        let mut text = String::new();
        let mut name = String::new();
        for (i, m) in morphs.iter().enumerate() {
            text.push_str(&m.surface);
            if i > 0 {
                name.push('+');
            }
            name.push_str(m.tag.as_str());
        }
        Self {
            morphs,
            rarity,
            text,
            name,
        }
    }
}

fn cases_chains(rarity: u8, texts: &[&str]) -> Vec<Chain> {
    texts
        .iter()
        .map(|&t| Chain::new(vec![Morph::new(t, MorphTag::Case)], rarity))
        .collect()
}

fn posts_chains(rarity: u8, texts: &[&str]) -> Vec<Chain> {
    texts
        .iter()
        .map(|&t| Chain::new(vec![Morph::new(t, MorphTag::Postposition)], rarity))
        .collect()
}

fn plural_chains(chains: &[Chain], rarity_fn: impl Fn(&Chain) -> u8) -> Vec<Chain> {
    chains
        .iter()
        .map(|c| {
            let mut m = Vec::with_capacity(c.morphs.len() + 1);
            m.push(Morph::new("हरू", MorphTag::Plural));
            m.extend(c.morphs.iter().cloned());
            Chain::new(m, rarity_fn(c))
        })
        .collect()
}

fn nominal_cells(
    word: &str,
    chains: &[Chain],
    before: &[Morph],
    at_least: u8,
    unsure: Option<UnsureRule>,
) -> Vec<FormCell> {
    let lead: String = before.iter().map(|m| m.surface.as_str()).collect();
    chains
        .iter()
        .map(|c| {
            let mut morphs = Vec::with_capacity(before.len() + c.morphs.len());
            morphs.extend(before.iter().cloned());
            morphs.extend(c.morphs.iter().cloned());
            let mut name = String::from(word);
            name.push('.');
            for (i, m) in morphs.iter().enumerate() {
                if i > 0 {
                    name.push('+');
                }
                name.push_str(m.tag.as_str());
            }
            FormCell::new(
                String::new(),
                format!("{lead}{}", c.text),
                morphs,
                name,
                c.rarity.max(at_least),
                Spelling::Standard,
                CellCondition::None,
                None,
                unsure,
            )
        })
        .collect()
}

fn single_cell(surface: &str, tag: MorphTag, category: &str, rarity: u8, prefix: bool) -> FormCell {
    FormCell::new(
        if prefix {
            surface.to_owned()
        } else {
            String::new()
        },
        if prefix {
            String::new()
        } else {
            surface.to_owned()
        },
        vec![Morph::new(surface, tag)],
        category.to_owned(),
        rarity,
        Spelling::Standard,
        CellCondition::None,
        None,
        None,
    )
}

fn build_form_cells() -> FormCellsData {
    let paradigm = verb_paradigm();

    let people = cases_chains(2, &["ले", "लाई", "को", "का", "मा"]);
    let mut noun_uses: HashMap<Host, Vec<Chain>> = HashMap::new();
    {
        let mut agent = cases_chains(2, &["ले", "लाई", "को", "का", "मा"]);
        agent.push(Chain::new(vec![Morph::new("हरू", MorphTag::Plural)], 1));
        agent.extend(plural_chains(&people, |_| 2));
        noun_uses.insert(Host::Agent, agent);

        let mut perf_a = cases_chains(2, &["ले", "लाई", "को", "मा"]);
        perf_a.push(Chain::new(vec![Morph::new("हरू", MorphTag::Plural)], 1));
        perf_a.extend(plural_chains(&people, |_| 2));
        noun_uses.insert(Host::PerfectA, perf_a);

        let mut perf_o = cases_chains(2, &["ले", "मा"]);
        perf_o.extend(posts_chains(2, &["भन्दा", "जस्तो"]));
        noun_uses.insert(Host::PerfectO, perf_o);

        let mut inf = posts_chains(1, &["अघि"]);
        inf.extend(cases_chains(2, &["को", "मा"]));
        inf.extend(posts_chains(2, &["भन्दा", "सँगै"]));
        noun_uses.insert(Host::Infinitive, inf);

        let mut purp = cases_chains(1, &["का"]);
        purp.extend(cases_chains(2, &["को", "लाई", "बाट"]));
        noun_uses.insert(Host::Purpose, purp);

        let mut when = posts_chains(2, &["सम्म"]);
        when.extend(cases_chains(2, &["को", "का"]));
        noun_uses.insert(Host::When, when);

        let mut after = posts_chains(1, &["पछि"]);
        after.extend(posts_chains(2, &["सम्म", "जस्तो", "झैँ", "जति"]));
        after.extend(cases_chains(2, &["मा"]));
        noun_uses.insert(Host::After, after);
    }

    let honorific_forms: &[(&str, u8)] = &[
        ("हुन्छ", 0),
        ("भयो", 0),
        ("भएको", 0),
        ("होस्", 0),
        ("हुने", 1),
        ("भएका", 1),
        ("हुँदै", 1),
        ("हुन्न", 1),
        ("हुँदैन", 1),
        ("हुन्थ्यो", 1),
        ("हुनेछ", 1),
        ("भएर", 1),
        ("भएन", 1),
        ("होला", 1),
        ("भए", 1),
        ("भई", 2),
        ("हुनेछैन", 2),
        ("हुन्नथ्यो", 2),
        ("भएछ", 2),
        ("भएनछ", 2),
    ];
    let negatable_honorifics: HashSet<&str> = ["होस्", "भएको", "भएका", "हुने", "भए", "भई", "होला"]
        .into_iter()
        .collect();
    let obligation_forms: &[(&str, u8)] = &[
        ("पर्छ", 0),
        ("पर्ने", 0),
        ("पर्\u{200D}यो", 1),
        ("पर्दैन", 1),
        ("पर्थ्यो", 1),
        ("पर्दछ", 1),
        ("पर्नेछ", 1),
        ("परेको", 1),
        ("पर्दा", 1),
        ("परे", 1),
    ];
    let plural_passives: HashSet<&str> = [
        "न्छन्",
        "ँदछन्",
        "ँदैनन्",
        "न्नन्",
        "न्थे",
        "ँदैनथे",
        "नेछन्",
        "नेछैनन्",
        "एलान्",
        "लान्",
        "एनन्",
        "एछन्",
        "यून्",
    ]
    .into_iter()
    .collect();

    let build_verb_cells = |matches: &[&ParadigmMatch],
                            cls: StemClass,
                            infinitive: &str,
                            participle: &str,
                            passive: bool|
     -> Vec<FormCell> {
        let mut cells = Vec::new();
        let neg_morph = Morph::new("न", MorphTag::Negative);

        for &m in matches {
            let e = m.ending;
            let own = vec![Morph::new(&m.tail, MorphTag::VerbEnding)];
            let cat = format!(
                "VERB.{}",
                RuleLabels::verb_features_category(&e.features, e.features.is_negative)
            );
            let cond = cell_condition(m);
            cells.push(FormCell::new(
                String::new(),
                m.tail.clone(),
                own.clone(),
                cat.clone(),
                e.rarity,
                e.spelling,
                cond,
                None,
                None,
            ));
            if e.takes_negative_prefix {
                let rarity = e.rarity.max(1);
                let name = format!("{cat}.NEGATIVE_PREFIX");
                let past = e.features.tense == VerbTense::SimplePast && e.host != Host::After;
                let unsure = if past {
                    Some(UnsureRule::NegatedPast)
                } else {
                    None
                };
                let mut neg_morphs = Vec::with_capacity(2);
                neg_morphs.push(neg_morph.clone());
                neg_morphs.extend(own);
                cells.push(FormCell::new(
                    String::from("न"),
                    m.tail.clone(),
                    neg_morphs,
                    name,
                    rarity,
                    e.spelling,
                    cond,
                    None,
                    unsure,
                ));
            }
            if e.spelling == Spelling::Standard {
                if let Some(suffixes) = noun_uses.get(&e.host) {
                    let own_m = Morph::new(&m.tail, MorphTag::VerbEnding);
                    for s in suffixes {
                        let mut ms = Vec::with_capacity(1 + s.morphs.len());
                        ms.push(own_m.clone());
                        ms.extend(s.morphs.iter().cloned());
                        cells.push(FormCell::new(
                            String::new(),
                            format!("{}{}", m.tail, s.text),
                            ms,
                            format!("{cat}+{}", s.name),
                            s.rarity.max(e.rarity),
                            Spelling::Standard,
                            CellCondition::None,
                            None,
                            None,
                        ));
                    }
                }
            }
        }

        // bareImperative
        let bare_tails: &[&str] = match cls {
            StemClass::Consonant => &["", "्"],
            StemClass::Cluster => &[""],
            _ => &[],
        };
        for &tail in bare_tails {
            let morph = Morph::new(tail, MorphTag::VerbEnding);
            cells.push(FormCell::new(
                String::new(),
                tail.to_owned(),
                vec![morph.clone()],
                String::from("VERB.IMPERATIVE.SECOND"),
                1,
                Spelling::Standard,
                CellCondition::None,
                None,
                None,
            ));
            cells.push(FormCell::new(
                String::from("न"),
                tail.to_owned(),
                vec![neg_morph.clone(), morph],
                String::from("VERB.IMPERATIVE.SECOND.NEGATIVE_PREFIX"),
                1,
                Spelling::Standard,
                CellCondition::None,
                None,
                None,
            ));
        }

        // honorific
        let nu_h = Morph::new(infinitive, MorphTag::Honorific);
        for &(aux, rarity) in honorific_forms {
            let morphs = vec![nu_h.clone(), Morph::new(aux, MorphTag::VerbEnding)];
            let full_tail = format!("{infinitive}{aux}");
            cells.push(FormCell::new(
                String::new(),
                full_tail.clone(),
                morphs.clone(),
                String::from("VERB.HONORIFIC"),
                rarity,
                Spelling::Standard,
                CellCondition::None,
                None,
                None,
            ));
            if negatable_honorifics.contains(aux) {
                let mut neg_m = Vec::with_capacity(3);
                neg_m.push(neg_morph.clone());
                neg_m.extend(morphs);
                cells.push(FormCell::new(
                    String::from("न"),
                    full_tail,
                    neg_m,
                    String::from("VERB.HONORIFIC.NEGATIVE_PREFIX"),
                    1,
                    Spelling::Standard,
                    CellCondition::None,
                    None,
                    None,
                ));
            }
        }

        // obligation
        let nu_o = Morph::new(infinitive, MorphTag::VerbEnding);
        for &(aux, rarity) in obligation_forms {
            let aux_tail = drop_first_chars(aux, 2);
            let morphs = vec![
                nu_o.clone(),
                Morph::new("पर्", MorphTag::Obligation),
                Morph::new(aux_tail, MorphTag::VerbEnding),
            ];
            cells.push(FormCell::new(
                String::new(),
                format!("{infinitive}{aux}"),
                morphs,
                String::from("VERB.OBLIGATION"),
                rarity,
                Spelling::Standard,
                CellCondition::None,
                None,
                None,
            ));
        }

        // compound
        if !participle.is_empty() || cls == StemClass::IStem {
            let mut add_compound = |vector: &'static str, text: &str, m: &ParadigmMatch| {
                let e = m.ending;
                if e.spelling != Spelling::Standard || e.rarity > 1 {
                    return;
                }
                if vector == "दि" && char_len(text) <= 2 {
                    return;
                }
                let everyday = vector == "रह" && e.features.tense == VerbTense::PerfectParticiple;
                let mut morphs = Vec::with_capacity(3);
                if !participle.is_empty() {
                    morphs.push(Morph::new(participle, MorphTag::VerbEnding));
                }
                morphs.push(Morph::new(vector, MorphTag::VectorVerb));
                let end_surf = if vector == "दि" {
                    text
                } else {
                    drop_first_chars(text, char_len(vector))
                };
                morphs.push(Morph::new(end_surf, MorphTag::VerbEnding));
                let vname = RuleLabels::vector_name(vector);
                let cat = format!(
                    "VERB.COMPOUND_{vname}.{}",
                    RuleLabels::verb_features_category(&e.features, e.features.is_negative)
                );
                let unsure = match vector {
                    "दि" => Some(UnsureRule::AuxiliaryGive),
                    "हाल" => Some(UnsureRule::AuxiliaryHaste),
                    _ => None,
                };
                cells.push(FormCell::new(
                    String::new(),
                    format!("{participle}{text}"),
                    morphs,
                    cat,
                    if everyday { 1 } else { 2 },
                    Spelling::Standard,
                    CellCondition::None,
                    Some(vector),
                    unsure,
                ));
            };
            for (base, vcls) in [
                ("रह", StemClass::Cluster),
                ("सक", StemClass::Consonant),
                ("हाल", StemClass::Consonant),
            ] {
                for m in paradigm.matches_of_class(vcls) {
                    if cell_condition(m) != CellCondition::AfterRa {
                        let text = format!("{base}{}", m.tail);
                        add_compound(base, &text, m);
                    }
                }
            }
            for m in paradigm.matches_of_irregular("दिनु") {
                add_compound("दि", &m.tail, m);
            }
        }

        // passive
        if passive && !participle.is_empty() {
            for m in paradigm.matches_of_class(StemClass::IStem) {
                let e = m.ending;
                let f = e.features;
                if e.spelling != Spelling::Standard
                    || e.rarity > 1
                    || f.is_feminine
                    || f.is_imperative
                {
                    continue;
                }
                if f.person != Person::Third && f.person != Person::Unknown {
                    continue;
                }
                if plural_passives.contains(m.tail.as_str()) {
                    continue;
                }
                let morphs = vec![
                    Morph::new(participle, MorphTag::Passive),
                    Morph::new(&m.tail, MorphTag::VerbEnding),
                ];
                let cond = if char_len(participle) == 1 {
                    CellCondition::LongStem
                } else {
                    CellCondition::None
                };
                let rarity = if e.rarity == 0 { 1 } else { 2 };
                let name = format!(
                    "VERB.PASSIVE.{}",
                    RuleLabels::verb_features_category(&f, f.is_negative)
                );
                cells.push(FormCell::new(
                    String::new(),
                    format!("{participle}{}", m.tail),
                    morphs,
                    name,
                    rarity,
                    Spelling::Standard,
                    cond,
                    None,
                    Some(UnsureRule::Passive),
                ));
            }
        }

        cells
    };

    let mut by_class = HashMap::new();
    for cls in [
        StemClass::Consonant,
        StemClass::Cluster,
        StemClass::IStem,
        StemClass::UStem,
    ] {
        let participle = match cls {
            StemClass::Consonant | StemClass::Cluster => "ि",
            StemClass::UStem => "इ",
            _ => "",
        };
        let ms = paradigm.matches_of_class(cls);
        let built = build_verb_cells(
            &ms,
            cls,
            cls.infinitive_tail(),
            participle,
            cls != StemClass::IStem,
        );
        by_class.insert(cls, built);
    }

    let mut by_irregular = HashMap::new();
    for v in IRREGULARS {
        let passive = char_len(v.participle) > 2;
        let ms = paradigm.matches_of_irregular(v.infinitive);
        let built = build_verb_cells(
            &ms,
            StemClass::Irregular,
            v.infinitive,
            v.participle,
            passive,
        );
        by_irregular.insert(v.infinitive, built);
    }

    // Nouns, pronouns, numerals
    let mut singular = cases_chains(0, &["को", "का", "मा", "ले", "लाई", "बाट"]);
    singular.extend(posts_chains(0, &["सँग"]));
    singular.extend(cases_chains(1, &["की", "कै", "मै"]));
    singular.extend(posts_chains(
        1,
        &["देखि", "सम्म", "द्वारा", "तिर", "भन्दा", "प्रति", "माथि"],
    ));
    singular.extend(cases_chains(2, &["बाटै"]));
    singular.extend(posts_chains(
        2,
        &[
            "भित्र",
            "पछि",
            "सहित",
            "सँगै",
            "बाहिर",
            "मुनि",
            "अघि",
            "नजिक",
            "बीच",
            "भर",
            "भरि",
            "मध्ये",
            "लगायत",
            "विरुद्ध",
            "अन्तर्गत",
            "बाहेक",
            "अनुसार",
            "मार्फत",
            "बारे",
            "बिना",
            "सम्बन्धी",
            "समेत",
            "जस्तो",
            "जस्ता",
            "जस्तै",
            "झैँ",
        ],
    ));
    for post in ["सँग", "देखि", "सम्म", "प्रति", "माथि", "भित्र", "बीच", "पछि"]
    {
        for case_m in ["को", "का"] {
            singular.push(Chain::new(
                vec![
                    Morph::new(post, MorphTag::Postposition),
                    Morph::new(case_m, MorphTag::Case),
                ],
                2,
            ));
        }
    }

    let mut plurals = vec![Chain::new(vec![Morph::new("हरू", MorphTag::Plural)], 0)];
    plurals.extend(plural_chains(
        &singular,
        |c| if c.rarity == 0 { 0 } else { 2 },
    ));

    let oblique = [Morph::new("ा", MorphTag::Oblique)];

    let mut noun = nominal_cells("NOUN", &plurals, &[], 0, Some(UnsureRule::Plural));
    noun.extend(nominal_cells("NOUN", &singular, &[], 0, None));
    let name = nominal_cells("NAME", &singular, &[], 0, None);
    let noun_direct = nominal_cells(
        "NOUN_DIRECT",
        &singular,
        &[],
        1,
        Some(UnsureRule::DirectSingular),
    );
    let mut noun_oblique = nominal_cells("NOUN", &plurals, &oblique, 1, Some(UnsureRule::Plural));
    noun_oblique.extend(nominal_cells(
        "NOUN",
        &singular,
        &oblique,
        1,
        Some(UnsureRule::ObliqueSingular),
    ));
    noun_oblique.push(FormCell::new(
        String::new(),
        String::from("ा"),
        vec![Morph::new("ा", MorphTag::Oblique)],
        String::from("NOUN.OBLIQUE"),
        0,
        Spelling::Standard,
        CellCondition::None,
        None,
        Some(UnsureRule::ObliqueSingular),
    ));
    let noun_after_halanta: Vec<FormCell> = noun
        .iter()
        .filter(|c| c.morphs[0].tag != MorphTag::Postposition)
        .cloned()
        .collect();

    let pronoun = nominal_cells("PRONOUN", &singular, &[], 0, None);
    let pronoun_plural = nominal_cells("PRONOUN", &plurals, &[], 0, None);

    let singular_lt2: Vec<Chain> = singular.into_iter().filter(|c| c.rarity < 2).collect();
    let mut numeral = nominal_cells("NUMERAL", &singular_lt2, &[], 1, None);
    for cl in ["वटा", "जना", "पटक"] {
        numeral.push(FormCell::new(
            String::new(),
            cl.to_owned(),
            vec![Morph::new(cl, MorphTag::Classifier)],
            String::from("NUMERAL.CLASSIFIER"),
            0,
            Spelling::Standard,
            CellCondition::None,
            None,
            None,
        ));
    }

    let ordinal = single_cell("ौँ", MorphTag::Ordinal, "NUMERAL.ORDINAL", 1, false);
    let own_pronoun = single_cell("", MorphTag::Case, "PRONOUN.OWN_STEM", 0, false);
    let lemma = single_cell("", MorphTag::Case, "LEMMA", 0, false);

    let adjective_o = vec![
        single_cell("ा", MorphTag::Agreement, "ADJECTIVE.PLURAL", 0, false),
        FormCell::new(
            String::new(),
            String::from("ी"),
            vec![Morph::new("ी", MorphTag::Agreement)],
            String::from("ADJECTIVE.FEMININE"),
            1,
            Spelling::Standard,
            CellCondition::None,
            None,
            Some(UnsureRule::FeminineAdjective),
        ),
        single_cell("ै", MorphTag::Emphatic, "ADJECTIVE.EMPHATIC", 1, false),
    ];

    let mut derived = Vec::new();
    for &f in NominalMorphology::FORMATIVE_LIST {
        derived.push(single_cell(
            f,
            MorphTag::DerivationSuffix,
            "DERIVED.SUFFIX",
            1,
            false,
        ));
    }
    for f in ["ता", "पन"] {
        derived.push(single_cell(
            f,
            MorphTag::DerivationSuffix,
            "DERIVED.SUFFIX",
            1,
            false,
        ));
    }
    for &p in NominalMorphology::PREFIXES {
        derived.push(single_cell(
            p,
            MorphTag::DerivationPrefix,
            "DERIVED.PREFIX",
            1,
            true,
        ));
    }
    let derived_by_sandhi: Vec<FormCell> = NominalMorphology::SANDHI_FORMATIVES
        .iter()
        .map(|&f| single_cell(f, MorphTag::DerivationSuffix, "DERIVED.SANDHI", 1, false))
        .collect();

    let causative: Vec<FormCell> = by_class
        .get(&StemClass::UStem)
        .map(Vec::as_slice)
        .unwrap_or(&[])
        .iter()
        .filter(|c| c.vector.is_none() && c.spelling == Spelling::Standard)
        .map(|c| {
            let lead = usize::from(!c.prefix.is_empty());
            let mut morphs = Vec::with_capacity(c.morphs.len() + 1);
            morphs.extend(c.morphs[..lead].iter().cloned());
            morphs.push(Morph::new("ा", MorphTag::Causative));
            morphs.extend(c.morphs[lead..].iter().cloned());
            let cat = format!(
                "VERB.CAUSATIVE.{}",
                c.category.strip_prefix("VERB.").unwrap_or(&c.category)
            );
            FormCell::new(
                c.prefix.clone(),
                format!("ा{}", c.tail),
                morphs,
                cat,
                c.rarity.max(1),
                c.spelling,
                c.condition,
                None,
                c.unsure,
            )
        })
        .collect();

    FormCellsData {
        by_class,
        by_irregular,
        noun,
        name,
        noun_direct,
        noun_oblique,
        noun_after_halanta,
        pronoun,
        pronoun_plural,
        numeral,
        ordinal,
        own_pronoun,
        adjective_o,
        derived,
        derived_by_sandhi,
        causative,
        lemma,
    }
}
