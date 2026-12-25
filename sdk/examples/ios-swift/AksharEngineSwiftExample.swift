/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import Foundation

// Build the XCFramework on macOS (Xcode 16+, JDK 17) before compiling this example:
//   ./gradlew :core:nepali-linguistics:assembleNepaliLinguisticsKitXCFramework
//
// Link `core/nepali-linguistics/build/XCFrameworks/release/NepaliLinguisticsKit.xcframework`
// into your Xcode target with Embed = "Do Not Embed" (it is packaged as a static framework).
#if canImport(NepaliLinguisticsKit)
import NepaliLinguisticsKit

/// Standalone Swift walkthrough for Akshar SDK (`NepaliLinguisticsKit.xcframework`).
///
/// Demonstrates:
/// 1. Devanagari Unicode composition (logical order + Preeti visual-order `ि` reorder)
/// 2. Romanized Nepali transliteration (including mixed Nepali–English preservation & bypass)
/// 3. Per-unit Devanagari backspace & UTF-16 akshara cursor boundary segmentation
/// 4. Phase 2 KMP APIs (dictionary loading, Bikram Sambat calendar, Preeti converter, snippets)
public enum AksharEngineSwiftExample {

    /// Runs all quickstart demonstrations and prints their results.
    public static func runAll() {
        demoDevanagariComposition()
        demoRomanizedTransliteration()
        demoAksharaBoundariesAndBackspace()
        demoPhase2KmpApis()
    }

    // MARK: - 1. Devanagari Unicode Composition

    /// Applies a KMP `ComposeAction` to a Swift `String`.
    ///
    /// `ComposeAction.deleteCharsBeforeCursor` counts **UTF-16 code units** (matching Kotlin `String`
    /// and Objective-C `NSString` indexing), so slicing through `String.utf16` avoids grapheme-cluster
    /// mismatches when removing trailing combining marks or viramas.
    private static func apply(_ action: ComposeAction, to text: String) -> String {
        let deleteCount = Int(action.deleteCharsBeforeCursor)
        guard deleteCount > 0 else {
            return text + action.insertText
        }
        let utf16 = text.utf16
        let keepCount = max(0, utf16.count - deleteCount)
        let cutoff = utf16.index(utf16.startIndex, offsetBy: keepCount)
        let prefix = String(utf16[utf16.startIndex..<cutoff]) ?? ""
        return prefix + action.insertText
    }

    private static func composeSequence(_ pieces: [String], preetiIkarReorder: Bool = false) -> String {
        var buffer = ""
        for piece in pieces {
            let action = DevanagariUnicodeComposer.shared.compose(
                precedingText: buffer,
                toInsert: piece,
                preetiIkarReorder: preetiIkarReorder
            )
            buffer = apply(action, to: buffer)
        }
        return buffer
    }

    private static func demoDevanagariComposition() {
        print("=== 1. DevanagariUnicodeComposer ===")

        // Standard logical-order typing
        let logical = composeSequence(["व", "ि", "द्य", "ा", "र्", "थ", "ी"])
        print("Logical entry       : \(logical)") // विद्यार्थी

        // Double-virama guard prevents accidental stacked halantas
        let guarded = composeSequence(["क", "्", "्", "ष"])
        print("Double-virama guard : \(guarded)") // क्ष

        // Preeti visual-order `ि` reorder (opt-in): `ि` pressed before its consonant cluster
        let preeti = composeSequence(["ि", "स", "्", "त"], preetiIkarReorder: true)
        print("Preeti `ि` reorder  : \(preeti)") // स्ति

        // Canonicalization fixes out-of-order marks and normalizes eyelash-ra to र्‍ (RA + VIRAMA + ZWJ)
        let normalized = DevanagariUnicodeComposer.shared.normalizeDevanagari(text: "कंा")
        let eyelashRa = DevanagariUnicodeComposer.shared.toPreferredEyelashRa(text: "गऱ्यो")
        print("Normalized          : \(normalized) | Eyelash-ra: \(eyelashRa)")
    }

    // MARK: - 2. Romanized Nepali Transliteration

    private static func demoRomanizedTransliteration() {
        print("\n=== 2. RomanizedNepaliTransliterator ===")

        // Note: Kotlin/Native appends `_` to `default()` because `default` is a C/ObjC keyword.
        let lexicon = NepaliCoreLexicon.companion.default_()
        let transliterator = RomanizedNepaliTransliterator(
            lexicon: lexicon,
            englishEngine: nil
        )

        let namaste = transliterator.transliterate(
            romanizedWord: "namaste",
            previousNepaliWord: nil,
            maxCandidates: 5,
            overlay: nil,
            allowPossiblyOffensive: false,
            englishEngine: nil,
            previousPreviousNepaliWord: nil,
            languageModel: nil
        )
        let summary = namaste.map { "\($0.text)(auto=\($0.isAutoCommit), verbatim=\($0.isVerbatim))" }
        print("namaste -> \(summary.joined(separator: ", "))")

        // Bypass guard keeps URLs, emails, handles, and identifiers untouched
        let handle = "@akshar_np"
        print("Bypassed '\(handle)' : \(transliterator.isBypassedToken(token: handle))") // true

        // Mixed Nepali–English code-switching preserves common English words verbatim
        let tokens = ["aaja", "office", "jaana", "ali", "dhila", "hunchha"]
        var previousNepali: String? = nil
        var committed: [String] = []

        for token in tokens {
            let candidates = transliterator.transliterate(
                romanizedWord: token,
                previousNepaliWord: previousNepali,
                maxCandidates: 5,
                overlay: nil,
                allowPossiblyOffensive: false,
                englishEngine: nil,
                previousPreviousNepaliWord: nil,
                languageModel: nil
            )
            if let chosen = candidates.first(where: { $0.isAutoCommit }) ?? candidates.first {
                committed.append(chosen.text)
                if !chosen.isVerbatim {
                    previousNepali = chosen.text
                }
            }
        }
        print("Mixed sentence      : \(committed.joined(separator: " "))") // आज office जान अलि ढिला हुन्छ
    }

    // MARK: - 3. Akshara Cursor Boundaries & Per-Unit Backspace

    /// Segments a string into Devanagari aksharas using UTF-16 boundary indices from
    /// `DevanagariDeletionEngine`.
    public static func segmentAksharas(in text: String) -> [String] {
        var aksharas: [String] = []
        let utf16 = text.utf16
        var offset = 0

        while offset < utf16.count {
            let next = Int(
                DevanagariDeletionEngine.shared.nextAksharaBoundary(
                    text: text,
                    cursorIndex: Int32(offset)
                )
            )
            guard next > offset else { break }
            let startIdx = utf16.index(utf16.startIndex, offsetBy: offset)
            let endIdx = utf16.index(utf16.startIndex, offsetBy: next)
            if let segment = String(utf16[startIdx..<endIdx]) {
                aksharas.append(segment)
            }
            offset = next
        }
        return aksharas
    }

    private static func demoAksharaBoundariesAndBackspace() {
        print("\n=== 3. DevanagariDeletionEngine ===")

        let word = "राष्ट्रियता"
        let segments = segmentAksharas(in: word)
        print("Akshara segments    : \(segments.joined(separator: " | "))") // रा | ष्ट्रि | य | ता

        let prevBoundary = Int(
            DevanagariDeletionEngine.shared.previousAksharaBoundary(
                text: word,
                cursorIndex: Int32(word.utf16.count)
            )
        )
        print("Prev boundary of end: UTF-16 offset \(prevBoundary)") // 9

        // Kotlin nullable `Int?` bridges to Swift as `KotlinInt?`.
        if let devDelete = DevanagariDeletionEngine.shared.charsToDeleteBeforeCursor(textBeforeCursor: "नमस्ते") {
            print("Backspace 'नमस्ते'   : delete \(devDelete.intValue) UTF-16 unit") // 1
        }
        let emojiDelete = DevanagariDeletionEngine.shared.charsToDeleteBeforeCursor(textBeforeCursor: "🇳🇵")
        print("Backspace '🇳🇵'      : \(emojiDelete == nil ? "nil (delegate to iOS grapheme delete)" : "unexpected")")
    }

    // MARK: - 4. Phase 2 KMP APIs

    private static func demoPhase2KmpApis() {
        print("\n=== 4. Phase 2 KMP APIs ===")

        // Load an external `akshar-dict-v1` TSV wordlist on top of the starter lexicon
        let tsv = """
        # akshar-dict-v1 locale=ne-NP license=CC0-1.0
        अक्षर\t250\t0
        """
        let enriched = AksharDictionaryLoader.shared.loadNepaliLexicon(
            content: tsv,
            base: NepaliCoreLexicon.companion.default_(),
            overrideFrequencies: false
        )
        let predictor = NepaliWordPredictor(lexicon: enriched)
        let completions = predictor.predictCompletions(
            devanagariPrefix: "अक्",
            previousNepaliWord: nil,
            maxCandidates: 3,
            overlay: nil,
            allowPossiblyOffensive: false,
            previousPreviousNepaliWord: nil,
            languageModel: nil
        )
        print("Completions('अक्')  : \(completions.map(\.text))")

        // Pure-Kotlin Bikram Sambat calendar (no java.time or platform locale dependence)
        let bsNewYear = BikramSambatCalendar.shared.adToBs(date: AdDate(year: 2026, month: 4, day: 14))
        let formatted = BikramSambatCalendar.shared.formatNepaliWithWeekday(date: bsNewYear)
        print("BS 2083 New Year    : \(formatted)") // मंगलबार, २०८३ बैशाख १

        // Clean-room Preeti -> Unicode conversion
        let converted = PreetiUnicodeConverter.shared.preetiToUnicode(input: "ljBfyL{")
        print("Preeti -> Unicode   : \(converted)") // विद्यार्थी

        // Ready-made Nepali snippets searchable by Romanized hint
        let greetings = NepaliSnippets.shared.search(query: "namaste").map(\.text)
        print("Snippets('namaste') : \(greetings)")
    }
}
#else
/// Placeholder notice when opened before building `NepaliLinguisticsKit.xcframework` on macOS.
public enum AksharEngineSwiftExample {
    public static func runAll() {
        print(
            """
            NepaliLinguisticsKit.xcframework is not linked in this build.
            Assemble it on macOS with:
              ./gradlew :core:nepali-linguistics:assembleNepaliLinguisticsKitXCFramework
            """
        )
    }
}
#endif
