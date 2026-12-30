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

/**
 * Types for the files emitted by `scripts/web/sync-keyboard-assets.mjs`.
 *
 * Everything under `src/lib/keyboard/generated/` and `static/keyboard/emoji-catalog.json` is
 * produced from the Android app's own assets. Never edit those files by hand; re-run
 * `node scripts/web/sync-keyboard-assets.mjs` instead.
 */

// ---------------------------------------------------------------------------------------------
// layouts.json
// ---------------------------------------------------------------------------------------------

/**
 * One concrete key as the Android app defines it (FlorisBoard `KeyData`).
 *
 * - `label` is what is drawn on the keycap. A standalone matra carries a dotted circle there
 *   (`◌ा`, U+25CC) purely as an illustration.
 * - `output` is the text inserted into the field. It NEVER contains U+25CC.
 * - Keys with a negative `code` are special (shift, delete, view switches, currency slots, ...)
 *   and have `action` (the KeyCode.kt constant name) instead of `output`.
 */
export interface KeyLeaf {
	/** Android key code. Absent on multi-code-point text keys such as `ज्ञ`. */
	code?: number;
	label?: string;
	output?: string;
	/** `KeyCode.kt` constant name for negative codes, e.g. `SHIFT`, `DELETE`, `VIEW_SYMBOLS`. */
	action?: string;
	/** Present on `CURRENCY_SLOT_1..6`: index into the subtype's currency set. */
	currencySlot?: number;
	type?: 'modifier' | 'enter_editing' | 'system_gui' | 'numeric' | 'placeholder' | string;
	/** Key group for shared styling/width (1 = comma, 2 = full stop, 3 = enter). */
	groupId?: number;
	popup?: KeyPopup;
}

export interface KeyPopup {
	/** Opens first on long press (shown highlighted). */
	main?: KeyLeaf;
	relevant?: KeyLeaf[];
}

/** Shift selects `lower` / `upper`. */
export interface CaseSelectorKey {
	$: 'case_selector';
	lower: KeyDef;
	upper: KeyDef;
}

/** Input-field type selects the variant; `default` applies when the type has no entry. */
export interface VariationSelectorKey {
	$: 'variation_selector';
	default: KeyDef;
	email?: KeyDef;
	uri?: KeyDef;
	password?: KeyDef;
	normal?: KeyDef;
}

/** Used by the western number row: `shiftedManual` while Shift is held, else `default`. */
export interface ShiftStateSelectorKey {
	$: 'shift_state_selector';
	default: KeyDef;
	shiftedManual?: KeyDef;
	shiftedAutomatic?: KeyDef;
	capsLock?: KeyDef;
}

export type KeySelector = CaseSelectorKey | VariationSelectorKey | ShiftStateSelectorKey;
export type KeyDef = KeyLeaf | KeySelector;
export type KeyRow = KeyDef[];

export type LayoutType =
	| 'characters'
	| 'charactersMod'
	| 'symbols'
	| 'symbolsMod'
	| 'symbols2'
	| 'symbols2Mod'
	| 'numeric'
	| 'numericAdvanced'
	| 'numericRow';

export interface LayoutEntry {
	label?: string;
	direction?: 'ltr' | 'rtl';
	/** Characters layouts only: id of the `charactersMod` layout that supplies shift/bottom rows. */
	modifier?: string;
	rows: KeyRow[];
}

export interface SubtypeLayoutMap {
	characters: string;
	symbols: string;
	symbols2: string;
	numeric: string;
	numericAdvanced: string;
	numericRow: string;
}

export interface KeyboardSubtype {
	/** Android subtype id 1..6. */
	id: number;
	/** `characters` layout id, e.g. `nepali_bakaman`. Stable identifier for a keyboard. */
	layout: string;
	locale: string;
	secondaryLocales: string[];
	composer: 'devanagari-unicode' | 'appender' | string;
	currencySet: string;
	popupMapping: string;
	nlpProvider: string;
	/** True for the four layouts enabled on first launch. */
	defaultEnabled: boolean;
	defaultOrder: number | null;
	/** Position in the app's "known presets" list. */
	presetOrder: number;
	sortPriority: number | null;
	/** Flag/mode badge shown on the Smartbar language button. */
	badge: string;
	pickerName: string;
	/** True when the app computes this label from the runtime locale (English US). */
	pickerNameIsDerived: boolean;
	accessibilityLabel: string;
	subtitle: string | null;
	spaceBarLabel: { native: string; system: string } | null;
	/** Whisper-subtle brand text on the space bar: `अक्षर` (Nepali) or `AKSHAR` (Latin). */
	spaceWatermark: string;
	layoutMap: SubtypeLayoutMap;
}

export interface CurrencySet {
	label: string;
	slots: { code: number; label: string; output: string }[];
}

/** Popup entries by the label of the key they belong to (`~right`, `~left`, `~enter` are specials). */
export type PopupGroup = Record<string, KeyPopup>;

/** `all` applies everywhere, `uri` replaces/extends it in URL fields. */
export interface PopupMapping {
	all?: PopupGroup;
	uri?: PopupGroup;
	[group: string]: PopupGroup | undefined;
}

export interface KeyboardLayoutData {
	schema: 1;
	generator: string;
	license: string;
	notes: Record<string, string>;
	/** Negative key codes used anywhere in the data -> KeyCode.kt name. */
	keyCodes: Record<string, string>;
	currencySets: Record<string, CurrencySet>;
	subtypes: KeyboardSubtype[];
	layouts: Record<LayoutType, Record<string, LayoutEntry>>;
	popupMappings: Record<string, PopupMapping>;
}

// ---------------------------------------------------------------------------------------------
// themes.json
// ---------------------------------------------------------------------------------------------

export interface KeyboardTheme {
	id: string;
	label: string;
	isNight: boolean;
	/** Id of the day/night counterpart in the same extension, or null for unpaired legacy themes. */
	counterpart: string | null;
	/** Short English display name shared by both halves of a pair. */
	name: string | null;
	/** Short Nepali display name shared by both halves of a pair. */
	nameNe: string | null;
	group: 'plain' | 'picture' | 'classic';
	borderless: boolean;
	/** Absolute site path of the background picture, e.g. `/keyboard/themes/everest.png`. */
	backgroundImage: string | null;
	contentScale: string | null;
	/** Snygg `@defines` colours with their CSS custom-property names (`--primary`, ...). */
	colors: Record<string, string>;
	shapes: Record<string, string>;
	/** Keyboard-relevant Snygg rules (units still dp/sp, `var(--x)` references intact). */
	rules: Record<string, Record<string, string>>;
}

export interface KeyboardThemePair {
	day: KeyboardTheme;
	night: KeyboardTheme;
	name: string;
	nameNe: string;
}

export interface KeyboardThemeData {
	schema: 1;
	generator: string;
	license: string;
	source: string;
	note: string;
	themes: KeyboardTheme[];
}

// ---------------------------------------------------------------------------------------------
// stickers.json / art-text-stickers.json
// ---------------------------------------------------------------------------------------------

export interface StickerItem {
	id: string;
	pack: string;
	category: string;
	text: string;
	subtitle: string;
	/** Id into `StickerData.styles`. */
	style: string;
	character: string | null;
	animation: string;
	svg: string;
	/** Second animation key-frame (Momo Couple stickers only). */
	altSvg: string | null;
}

export interface StickerStyle {
	id: string;
	labelEn: string;
	labelNe: string;
	bgTop: string;
	bgBottom: string;
	border: string;
	text: string;
	subtitle: string;
}

export interface StickerData {
	schema: 1;
	generator: string;
	license: string;
	licenseNote: string;
	packs: Record<string, { label: string; count: number; frames?: number; loopSeconds?: number }>;
	categories: { id: string; labelEn: string; labelNe: string }[];
	styles: StickerStyle[];
	animations: string[];
	stickers: StickerItem[];
}

export interface ArtTextSticker {
	id: string;
	category: string;
	text: string;
	font: string;
	design: string;
	palette: string;
	animation: string;
	tiltDeg: number;
}

export interface ArtTextData {
	schema: 1;
	generator: string;
	license: string;
	licenseNote: string;
	packId: string;
	fonts: {
		id: string;
		labelEn: string;
		labelNe: string;
		license: 'OFL-1.1';
		source: string;
		bytes: number;
		gzipBytes: number;
		copiedToWebsite: boolean;
	}[];
	designs: { id: string }[];
	palettes: {
		id: string;
		fillTop: string;
		fillBottom: string;
		extrusion: string;
		outline: string;
		accent: string;
	}[];
	categories: { id: string; labelEn: string; labelNe: string; count: number }[];
	stickers: ArtTextSticker[];
}

// ---------------------------------------------------------------------------------------------
// static/keyboard/emoji-catalog.json (fetched lazily, never bundled)
// ---------------------------------------------------------------------------------------------

/** `[emoji, englishName, "kw|kw|...", variants?]` */
export type EmojiEntry = [emoji: string, name: string, keywords: string, variants?: string[]];

export interface EmojiGroup {
	id: string;
	label: string;
	emojis: EmojiEntry[];
}

/** `[nepaliName, "nepali|keywords", "romanized|keywords", "english|keywords"]` */
export type NepaliEmojiTerms = [name: string, nepali: string, romanized: string, english: string];

export interface EmojiCatalog {
	schema: 1;
	generator: string;
	license: 'Unicode-3.0';
	attribution: string;
	format: Record<string, string>;
	counts: {
		groups: number;
		baseEmoji: number;
		nepaliEntries: number;
		nepaliMatchedToGroups: number;
		nepaliUnmatched: string[];
	};
	groups: EmojiGroup[];
	nepali: Record<string, NepaliEmojiTerms>;
}
