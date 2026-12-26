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

#if canImport(NepaliLinguisticsKit)
import NepaliLinguisticsKit
#endif

// MARK: - Swifty Value Types (Isolated from KMP / Objective-C Interop)

/// Active keyboard input mode supported by Akshar on iOS.
public enum AksharInputMode: String, CaseIterable, Hashable, Sendable {
    /// Traditional Nepali Bakaman (बकमान) layout (MPP Traditional or Preeti Half-Consonant shift variant).
    case bakaman
    /// Romanized Nepali phonetic typing with hybrid lexicon + syllable lattice and English code-switching.
    case romanized
    /// Direct Nepali Alphabet (कखग) beginner-friendly layout.
    case directAlphabet
    /// Bilingual English QWERTY layout.
    case english

    /// Human-readable English label for UI/accessibility.
    public var displayName: String {
        switch self {
        case .bakaman: return "Bakaman"
        case .romanized: return "Romanized"
        case .directAlphabet: return "Alphabet"
        case .english: return "English"
        }
    }

    /// Native Nepali label for keycaps and VoiceOver localization.
    public var nepaliDisplayName: String {
        switch self {
        case .bakaman: return "बकमान"
        case .romanized: return "रोमनाइज्ड"
        case .directAlphabet: return "कखग"
        case .english: return "ABC"
        }
    }

    /// `true` when keystrokes produce Devanagari directly and pass through `DevanagariUnicodeComposer`.
    public var usesDevanagariComposition: Bool {
        switch self {
        case .bakaman, .directAlphabet: return true
        case .romanized, .english: return false
        }
    }

    /// `true` when Latin keystrokes accumulate in a composing buffer before space/candidate commit.
    public var usesLatinComposingBuffer: Bool {
        switch self {
        case .romanized, .english: return true
        case .bakaman, .directAlphabet: return false
        }
    }
}

/// Traditional Bakaman shift-key variant (matches `BakamanKeyMapper.Variant` in KMP).
public enum AksharBakamanVariant: String, CaseIterable, Hashable, Sendable {
    /// Standard MPP/LTK traditional Unicode shift conjuncts (e.g. Shift+S = ङ्क).
    case mppTraditional
    /// Same physical layout with 11 Preeti-style half-consonant shift overrides (e.g. Shift+S = क्).
    case preetiHalfConsonant
}

/// Pure Swift representation of a suggestion/transliteration candidate from `:core:nepali-linguistics`.
public struct AksharCandidate: Identifiable, Hashable, Sendable {
    public let id: String
    public let text: String
    public let confidence: Double
    public let isAutoCommit: Bool
    public let isVerbatim: Bool

    public init(
        text: String,
        confidence: Double,
        isAutoCommit: Bool,
        isVerbatim: Bool = false
    ) {
        self.id = "\(text)|\(isVerbatim ? "v" : "c")"
        self.text = text
        self.confidence = confidence
        self.isAutoCommit = isAutoCommit
        self.isVerbatim = isVerbatim
    }
}

/// Editor-agnostic text edit matching `ComposeAction` from `:core:nepali-linguistics`.
///
/// `deleteUtf16UnitsBeforeCursor` counts **UTF-16 code units** immediately preceding the cursor
/// (matching Kotlin `String` / `NSString` indexing). Hosts apply the edit atomically by deleting
/// `deleteUtf16UnitsBeforeCursor` UTF-16 units and then inserting `insertText`.
public struct AksharComposeResult: Equatable, Hashable, Sendable {
    public let deleteUtf16UnitsBeforeCursor: Int
    public let insertText: String

    public init(deleteUtf16UnitsBeforeCursor: Int, insertText: String) {
        self.deleteUtf16UnitsBeforeCursor = max(0, deleteUtf16UnitsBeforeCursor)
        self.insertText = insertText
    }

    /// Convenience helper for applying this edit to an in-memory Swift `String` using UTF-16 slicing.
    public func applying(to precedingText: String) -> String {
        guard deleteUtf16UnitsBeforeCursor > 0 else {
            return precedingText + insertText
        }
        let utf16 = precedingText.utf16
        let keepCount = max(0, utf16.count - deleteUtf16UnitsBeforeCursor)
        let cutoff = utf16.index(utf16.startIndex, offsetBy: keepCount)
        let prefix = String(utf16[utf16.startIndex..<cutoff]) ?? ""
        return prefix + insertText
    }
}

/// Errors raised by the iOS KMP bridge when `NepaliLinguisticsKit.xcframework` is absent or data is invalid.
public enum AksharBridgeError: Error, LocalizedError, Equatable, Sendable {
    /// `NepaliLinguisticsKit.xcframework` has not been built and linked into this Xcode target yet.
    case xcframeworkNotLinked(message: String)
    /// Provided `akshar-dict-v1` or `akshar-user-lexicon v1` payload was empty or malformed.
    case invalidDictionaryContent(reason: String)

    public var errorDescription: String? {
        switch self {
        case .xcframeworkNotLinked(let message):
            return message
        case .invalidDictionaryContent(let reason):
            return "Invalid Akshar dictionary content: \(reason)"
        }
    }

    public static let defaultUnlinkedMessage: String = """
        NepaliLinguisticsKit.xcframework is not linked in this build. \
        Assemble it on macOS with: \
        ./gradlew :core:nepali-linguistics:assembleNepaliLinguisticsKitXCFramework \
        and link core/nepali-linguistics/build/XCFrameworks/release/NepaliLinguisticsKit.xcframework \
        with Embed = "Do Not Embed" (static framework).
        """
}

// MARK: - Engine Abstraction Protocol

/// Clean Swift boundary isolating all iOS keyboard/UI code from `NepaliLinguisticsKit`.
///
/// Architectural rule: never duplicate Devanagari composition, Bakaman mapping, transliteration,
/// or prediction logic in Swift. Production builds use `KmpAksharLinguisticsBridge`; unit tests and
/// SwiftUI previews can inject lightweight test doubles conforming to this protocol.
public protocol AksharLinguisticsEngine: AnyObject {
    /// `true` when backed by the compiled KMP `NepaliLinguisticsKit.xcframework`.
    var isNativeCoreLinked: Bool { get }

    /// Non-nil when running on a compile-time fallback stub without `NepaliLinguisticsKit`.
    var bridgeUnavailableError: AksharBridgeError? { get }

    // Devanagari Unicode Composition
    func compose(precedingText: String, toInsert: String, preetiIkarReorder: Bool) -> AksharComposeResult
    func normalizeDevanagari(_ text: String) -> String

    // Per-Unit Backspace & Akshara Navigation (UTF-16 indices)
    func utf16UnitsToDeleteBeforeCursor(in textBeforeCursor: String) -> Int?
    func previousAksharaBoundary(in text: String, utf16CursorIndex: Int) -> Int
    func nextAksharaBoundary(in text: String, utf16CursorIndex: Int) -> Int

    // Hardware/ASCII Bakaman Mapping
    func mapBakamanAsciiKey(_ key: Character, variant: AksharBakamanVariant) -> String?

    // Romanized Transliteration, Nepali Prediction/Autocorrect & Bilingual English
    func isBypassedRomanizedToken(_ token: String) -> Bool
    func transliterateRomanized(
        _ romanizedWord: String,
        previousNepaliWord: String?,
        maxCandidates: Int,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate]
    func predictNepaliCompletions(
        devanagariPrefix: String,
        previousNepaliWord: String?,
        maxCandidates: Int,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate]
    func predictNepaliNextWords(
        previousNepaliWord: String,
        maxCandidates: Int,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate]
    func suggestNepaliCorrections(
        typed: String,
        previousWord: String?,
        maxCandidates: Int,
        conservativeAutocorrectOptIn: Bool,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate]
    func suggestEnglish(
        composing: String,
        previousWord: String?,
        maxCandidates: Int,
        autocorrectEnabled: Bool,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate]

    // Personal Overlay & Runtime Dictionary Loading
    @discardableResult
    func recordAutocorrectRejection(rawTyped: String, rejectedText: String, isPrivateSession: Bool) -> Bool
    func loadNepaliDictionaryTsv(_ tsv: String, overrideFrequencies: Bool) throws
    func loadEnglishDictionaryTsv(_ tsv: String, bigramsTsv: String) throws
    @discardableResult
    func importUserOverlayTsv(_ tsv: String, replace: Bool) throws -> Int
    func exportUserOverlayTsv() throws -> String

    // iOS Jetsam Memory Pressure Hook
    func purgeTransientCaches()
}

// MARK: - Live KMP Bridge Implementation

#if canImport(NepaliLinguisticsKit)

/// Production Swift adapter delegating 100% of linguistic logic to `NepaliLinguisticsKit.xcframework`
/// (`:core:nepali-linguistics`).
///
/// Memory discipline for iOS Keyboard Extensions (~30–48 MB Jetsam limit):
/// - Mode-specific wrappers (`transliterator`, `predictor`, `autocorrectEngine`) are allocated lazily
///   so Bakaman-only sessions do not materialize Romanized phonetic maps or length buckets.
/// - `purgeTransientCaches()` releases transient engine wrappers on `didReceiveMemoryWarning()` while
///   preserving the loaded lexicons and `UserLexiconOverlay`.
public final class KmpAksharLinguisticsBridge: AksharLinguisticsEngine {
    public let isNativeCoreLinked: Bool = true
    public let bridgeUnavailableError: AksharBridgeError? = nil

    private var nepaliLexicon: NepaliCoreLexicon
    private var englishEngine: EnglishWordEngine
    private let userOverlay: UserLexiconOverlay

    private var cachedTransliterator: RomanizedNepaliTransliterator?
    private var cachedPredictor: NepaliWordPredictor?
    private var cachedAutocorrect: NepaliAutocorrectEngine?

    /// Creates a bridge initialized with the Apache-2.0 built-in offline starter lexicons.
    /// Call `loadNepaliDictionaryTsv(_:overrideFrequencies:)` and `loadEnglishDictionaryTsv(_:bigramsTsv:)`
    /// to layer bundled or App Group `akshar-dict-v1` packs at runtime.
    public init() throws {
        self.nepaliLexicon = NepaliCoreLexicon.companion.`default`()
        self.englishEngine = EnglishWordEngine.companion.builtIn()
        self.userOverlay = UserLexiconOverlay(initial: UserLexiconOverlay.Snapshot.companion.EMPTY)
    }

    private func transliterator() -> RomanizedNepaliTransliterator {
        if let existing = cachedTransliterator {
            return existing
        }
        let created = RomanizedNepaliTransliterator(
            lexicon: nepaliLexicon,
            englishEngine: englishEngine
        )
        cachedTransliterator = created
        return created
    }

    private func predictor() -> NepaliWordPredictor {
        if let existing = cachedPredictor {
            return existing
        }
        let created = NepaliWordPredictor(lexicon: nepaliLexicon)
        cachedPredictor = created
        return created
    }

    private func autocorrect() -> NepaliAutocorrectEngine {
        if let existing = cachedAutocorrect {
            return existing
        }
        let created = NepaliAutocorrectEngine(lexicon: nepaliLexicon)
        cachedAutocorrect = created
        return created
    }

    private static func mapCandidate(_ candidate: TransliterationCandidate) -> AksharCandidate {
        AksharCandidate(
            text: candidate.text,
            confidence: candidate.confidence,
            isAutoCommit: candidate.isAutoCommit,
            isVerbatim: candidate.isVerbatim
        )
    }

    // MARK: Composition

    public func compose(
        precedingText: String,
        toInsert: String,
        preetiIkarReorder: Bool,
        preetiFullMode: Bool = false
    ) -> AksharComposeResult {
        let action = DevanagariUnicodeComposer.shared.compose(
            precedingText: precedingText,
            toInsert: toInsert,
            preetiIkarReorder: preetiIkarReorder,
            preetiFullMode: preetiFullMode
        )
        return AksharComposeResult(
            deleteUtf16UnitsBeforeCursor: Int(action.deleteCharsBeforeCursor),
            insertText: action.insertText
        )
    }

    public func normalizeDevanagari(_ text: String) -> String {
        DevanagariUnicodeComposer.shared.normalizeDevanagari(text: text)
    }

    // MARK: Backspace & Akshara Boundaries

    public func utf16UnitsToDeleteBeforeCursor(in textBeforeCursor: String) -> Int? {
        DevanagariDeletionEngine.shared
            .charsToDeleteBeforeCursor(textBeforeCursor: textBeforeCursor)?
            .intValue
    }

    public func previousAksharaBoundary(in text: String, utf16CursorIndex: Int) -> Int {
        Int(
            DevanagariDeletionEngine.shared.previousAksharaBoundary(
                text: text,
                cursorIndex: Int32(utf16CursorIndex)
            )
        )
    }

    public func nextAksharaBoundary(in text: String, utf16CursorIndex: Int) -> Int {
        Int(
            DevanagariDeletionEngine.shared.nextAksharaBoundary(
                text: text,
                cursorIndex: Int32(utf16CursorIndex)
            )
        )
    }

    // MARK: Bakaman Mapping

    public func mapBakamanAsciiKey(_ key: Character, variant: AksharBakamanVariant) -> String? {
        guard key.utf16.count == 1, let codeUnit = key.utf16.first else {
            return nil
        }
        let kmpVariant: BakamanKeyMapper.Variant = {
            switch variant {
            case .mppTraditional: return .mppTraditional
            case .preetiHalfConsonant: return .preetiHalfConsonant
            }
        }()
        return BakamanKeyMapper.shared.mapAsciiKey(key: codeUnit, variant: kmpVariant)
    }

    // MARK: Transliteration, Prediction & Autocorrect

    public func isBypassedRomanizedToken(_ token: String) -> Bool {
        transliterator().isBypassedToken(token: token)
    }

    public func transliterateRomanized(
        _ romanizedWord: String,
        previousNepaliWord: String?,
        maxCandidates: Int,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate] {
        transliterator().transliterate(
            romanizedWord: romanizedWord,
            previousNepaliWord: previousNepaliWord,
            maxCandidates: Int32(max(0, maxCandidates)),
            overlay: userOverlay,
            allowPossiblyOffensive: allowPossiblyOffensive,
            englishEngine: englishEngine,
            previousPreviousNepaliWord: nil,
            languageModel: nil,
            contextRule: nil
        ).map(Self.mapCandidate)
    }

    public func predictNepaliCompletions(
        devanagariPrefix: String,
        previousNepaliWord: String?,
        maxCandidates: Int,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate] {
        predictor().predictCompletions(
            devanagariPrefix: devanagariPrefix,
            previousNepaliWord: previousNepaliWord,
            maxCandidates: Int32(max(0, maxCandidates)),
            overlay: userOverlay,
            allowPossiblyOffensive: allowPossiblyOffensive,
            previousPreviousNepaliWord: nil,
            languageModel: nil
        ).map(Self.mapCandidate)
    }

    public func predictNepaliNextWords(
        previousNepaliWord: String,
        maxCandidates: Int,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate] {
        predictor().predictNextWords(
            previousNepaliWord: previousNepaliWord,
            maxCandidates: Int32(max(0, maxCandidates)),
            overlay: userOverlay,
            allowPossiblyOffensive: allowPossiblyOffensive,
            previousPreviousNepaliWord: nil,
            languageModel: nil
        ).map(Self.mapCandidate)
    }

    public func suggestNepaliCorrections(
        typed: String,
        previousWord: String?,
        maxCandidates: Int,
        conservativeAutocorrectOptIn: Bool,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate] {
        autocorrect().suggest(
            typed: typed,
            previousWord: previousWord,
            maxCandidates: Int32(max(0, maxCandidates)),
            conservativeAutocorrectOptIn: conservativeAutocorrectOptIn,
            autoCommitThreshold: NepaliAutocorrectEngine.companion.DEFAULT_AUTO_COMMIT_THRESHOLD,
            allowPossiblyOffensive: allowPossiblyOffensive,
            overlay: userOverlay,
            isLikelyProperNoun: false,
            previousPreviousWord: nil,
            languageModel: nil
        ).map(Self.mapCandidate)
    }

    public func suggestEnglish(
        composing: String,
        previousWord: String?,
        maxCandidates: Int,
        autocorrectEnabled: Bool,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate] {
        englishEngine.suggest(
            composing: composing,
            previousWord: previousWord,
            maxCandidates: Int32(max(0, maxCandidates)),
            allowPossiblyOffensive: allowPossiblyOffensive,
            autocorrectEnabled: autocorrectEnabled,
            overlay: userOverlay
        ).map(Self.mapCandidate)
    }

    // MARK: User Overlay & Dictionary Pack Loading

    @discardableResult
    public func recordAutocorrectRejection(
        rawTyped: String,
        rejectedText: String,
        isPrivateSession: Bool
    ) -> Bool {
        userOverlay.recordRejection(
            rawTyped: rawTyped,
            rejectedText: rejectedText,
            isPrivateSession: isPrivateSession
        )
    }

    public func loadNepaliDictionaryTsv(_ tsv: String, overrideFrequencies: Bool = false) throws {
        guard !tsv.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw AksharBridgeError.invalidDictionaryContent(reason: "Nepali dictionary TSV is empty.")
        }
        let merged = AksharDictionaryLoader.shared.loadNepaliLexicon(
            content: tsv,
            base: nepaliLexicon,
            overrideFrequencies: overrideFrequencies
        )
        nepaliLexicon = merged
        purgeTransientCaches()
    }

    public func loadEnglishDictionaryTsv(_ tsv: String, bigramsTsv: String = "") throws {
        guard !tsv.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw AksharBridgeError.invalidDictionaryContent(reason: "English dictionary TSV is empty.")
        }
        englishEngine = EnglishWordEngine.companion.fromTsv(content: tsv, bigramsTsv: bigramsTsv)
        cachedTransliterator = nil
    }

    @discardableResult
    public func importUserOverlayTsv(_ tsv: String, replace: Bool = false) throws -> Int {
        Int(userOverlay.importFromTsv(tsv: tsv, replace: replace))
    }

    public func exportUserOverlayTsv() throws -> String {
        userOverlay.exportToTsv()
    }

    public func purgeTransientCaches() {
        cachedTransliterator = nil
        cachedPredictor = nil
        cachedAutocorrect = nil
    }
}

#else

/// Throwing placeholder when `NepaliLinguisticsKit.xcframework` has not yet been assembled locally.
///
/// Attempting to initialize `KmpAksharLinguisticsBridge()` throws `AksharBridgeError.xcframeworkNotLinked`
/// with exact Gradle build instructions rather than silently shipping fake Swift linguistic logic.
public final class KmpAksharLinguisticsBridge: AksharLinguisticsEngine {
    public let isNativeCoreLinked: Bool = false
    public let bridgeUnavailableError: AksharBridgeError? = .xcframeworkNotLinked(
        message: AksharBridgeError.defaultUnlinkedMessage
    )

    public init() throws {
        throw AksharBridgeError.xcframeworkNotLinked(
            message: AksharBridgeError.defaultUnlinkedMessage
        )
    }

    public func compose(precedingText: String, toInsert: String, preetiIkarReorder: Bool) -> AksharComposeResult {
        AksharComposeResult(deleteUtf16UnitsBeforeCursor: 0, insertText: toInsert)
    }

    public func normalizeDevanagari(_ text: String) -> String { text }
    public func utf16UnitsToDeleteBeforeCursor(in textBeforeCursor: String) -> Int? { nil }
    public func previousAksharaBoundary(in text: String, utf16CursorIndex: Int) -> Int { max(0, utf16CursorIndex - 1) }
    public func nextAksharaBoundary(in text: String, utf16CursorIndex: Int) -> Int { min(text.utf16.count, utf16CursorIndex + 1) }
    public func mapBakamanAsciiKey(_ key: Character, variant: AksharBakamanVariant) -> String? { nil }
    public func isBypassedRomanizedToken(_ token: String) -> Bool { true }
    public func transliterateRomanized(_ romanizedWord: String, previousNepaliWord: String?, maxCandidates: Int, allowPossiblyOffensive: Bool) -> [AksharCandidate] { [] }
    public func predictNepaliCompletions(devanagariPrefix: String, previousNepaliWord: String?, maxCandidates: Int, allowPossiblyOffensive: Bool) -> [AksharCandidate] { [] }
    public func predictNepaliNextWords(previousNepaliWord: String, maxCandidates: Int, allowPossiblyOffensive: Bool) -> [AksharCandidate] { [] }
    public func suggestNepaliCorrections(typed: String, previousWord: String?, maxCandidates: Int, conservativeAutocorrectOptIn: Bool, allowPossiblyOffensive: Bool) -> [AksharCandidate] { [] }
    public func suggestEnglish(composing: String, previousWord: String?, maxCandidates: Int, autocorrectEnabled: Bool, allowPossiblyOffensive: Bool) -> [AksharCandidate] { [] }
    public func recordAutocorrectRejection(rawTyped: String, rejectedText: String, isPrivateSession: Bool) -> Bool { false }
    public func loadNepaliDictionaryTsv(_ tsv: String, overrideFrequencies: Bool = false) throws {
        throw AksharBridgeError.xcframeworkNotLinked(message: AksharBridgeError.defaultUnlinkedMessage)
    }
    public func loadEnglishDictionaryTsv(_ tsv: String, bigramsTsv: String = "") throws {
        throw AksharBridgeError.xcframeworkNotLinked(message: AksharBridgeError.defaultUnlinkedMessage)
    }
    @discardableResult
    public func importUserOverlayTsv(_ tsv: String, replace: Bool = false) throws -> Int {
        throw AksharBridgeError.xcframeworkNotLinked(message: AksharBridgeError.defaultUnlinkedMessage)
    }
    public func exportUserOverlayTsv() throws -> String {
        throw AksharBridgeError.xcframeworkNotLinked(message: AksharBridgeError.defaultUnlinkedMessage)
    }
    public func purgeTransientCaches() {}
}

#endif

// MARK: - Explicit Fallback Stub for Previews / Unbuilt Workspaces

/// Non-throwing compile-time stub for SwiftUI previews or diagnostics when
/// `NepaliLinguisticsKit.xcframework` has not yet been built locally.
///
/// Intentionally performs **zero** Nepali linguistic processing and exposes `bridgeUnavailableError`
/// so the UI can display an honest diagnostic banner instead of pretending the engine is active.
public final class UnlinkedAksharLinguisticsStub: AksharLinguisticsEngine {
    public let isNativeCoreLinked: Bool = false
    public let bridgeUnavailableError: AksharBridgeError?

    public init(message: String = AksharBridgeError.defaultUnlinkedMessage) {
        self.bridgeUnavailableError = .xcframeworkNotLinked(message: message)
    }

    public func compose(precedingText: String, toInsert: String, preetiIkarReorder: Bool) -> AksharComposeResult {
        AksharComposeResult(deleteUtf16UnitsBeforeCursor: 0, insertText: toInsert)
    }

    public func normalizeDevanagari(_ text: String) -> String { text }
    public func utf16UnitsToDeleteBeforeCursor(in textBeforeCursor: String) -> Int? { nil }

    public func previousAksharaBoundary(in text: String, utf16CursorIndex: Int) -> Int {
        max(0, min(text.utf16.count, utf16CursorIndex) - 1)
    }

    public func nextAksharaBoundary(in text: String, utf16CursorIndex: Int) -> Int {
        min(text.utf16.count, max(0, utf16CursorIndex) + 1)
    }

    public func mapBakamanAsciiKey(_ key: Character, variant: AksharBakamanVariant) -> String? { nil }
    public func isBypassedRomanizedToken(_ token: String) -> Bool { true }

    public func transliterateRomanized(
        _ romanizedWord: String,
        previousNepaliWord: String?,
        maxCandidates: Int,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate] {
        guard !romanizedWord.isEmpty, maxCandidates > 0 else { return [] }
        return [AksharCandidate(text: romanizedWord, confidence: 1.0, isAutoCommit: false, isVerbatim: true)]
    }

    public func predictNepaliCompletions(
        devanagariPrefix: String,
        previousNepaliWord: String?,
        maxCandidates: Int,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate] { [] }

    public func predictNepaliNextWords(
        previousNepaliWord: String,
        maxCandidates: Int,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate] { [] }

    public func suggestNepaliCorrections(
        typed: String,
        previousWord: String?,
        maxCandidates: Int,
        conservativeAutocorrectOptIn: Bool,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate] { [] }

    public func suggestEnglish(
        composing: String,
        previousWord: String?,
        maxCandidates: Int,
        autocorrectEnabled: Bool,
        allowPossiblyOffensive: Bool
    ) -> [AksharCandidate] {
        guard !composing.isEmpty, maxCandidates > 0 else { return [] }
        return [AksharCandidate(text: composing, confidence: 1.0, isAutoCommit: false, isVerbatim: true)]
    }

    @discardableResult
    public func recordAutocorrectRejection(rawTyped: String, rejectedText: String, isPrivateSession: Bool) -> Bool {
        false
    }

    public func loadNepaliDictionaryTsv(_ tsv: String, overrideFrequencies: Bool = false) throws {
        throw bridgeUnavailableError ?? .xcframeworkNotLinked(message: AksharBridgeError.defaultUnlinkedMessage)
    }

    public func loadEnglishDictionaryTsv(_ tsv: String, bigramsTsv: String = "") throws {
        throw bridgeUnavailableError ?? .xcframeworkNotLinked(message: AksharBridgeError.defaultUnlinkedMessage)
    }

    @discardableResult
    public func importUserOverlayTsv(_ tsv: String, replace: Bool = false) throws -> Int {
        throw bridgeUnavailableError ?? .xcframeworkNotLinked(message: AksharBridgeError.defaultUnlinkedMessage)
    }

    public func exportUserOverlayTsv() throws -> String {
        throw bridgeUnavailableError ?? .xcframeworkNotLinked(message: AksharBridgeError.defaultUnlinkedMessage)
    }

    public func purgeTransientCaches() {}
}
