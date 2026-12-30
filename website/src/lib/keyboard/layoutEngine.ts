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
 * Pure layout merger, keycap decorator, popup resolver, and theme CSS token builder
 * driven 100% by the generated Android Akshar assets (`layouts.json` & `themes.json`).
 */

import { keyboardLayouts, keyboardThemes } from './data';
import { accessibleKeyDescription } from './engineBridge';
import type {
	KeyDef,
	KeyLeaf,
	KeyPopup,
	KeyboardSubtype,
	KeyboardTheme,
	KeyboardThemePair,
	PopupGroup
} from './types';

export type KeyboardViewMode = 'characters' | 'symbols' | 'symbols2' | 'numeric' | 'numericAdvanced';
export type ShiftState = 'unshifted' | 'shifted' | 'caps_lock';
export type InputFieldType = 'default' | 'email' | 'uri' | 'password';

export interface ResolvedKey {
	id: string;
	code?: number;
	action?: string;
	label: string;
	displayLabel: string;
	output: string;
	hint: string | null;
	type: string;
	groupId?: number;
	/** Relative weight in keyboard units (`u`): normal letter = 1, modifiers = 1.56, space = flex. */
	weight: number;
	isSpace: boolean;
	isEnter: boolean;
	isShift: boolean;
	isDelete: boolean;
	isModifier: boolean;
	isFunctionKey: boolean;
	popupItems: ResolvedPopupItem[];
	ariaLabel: string;
}

const FUNCTION_KEY_CODES = new Set([
	-227, -212, -205, -204, -203, -202, -201, -13, -11, -7, 44, 46, 2404, 8204, 8205
]);

const FUNCTION_KEY_ACTIONS = new Set([
	'LANGUAGE_SWITCH',
	'IME_UI_MODE_MEDIA',
	'VIEW_NUMERIC_ADVANCED',
	'VIEW_NUMERIC',
	'VIEW_SYMBOLS2',
	'VIEW_SYMBOLS',
	'VIEW_CHARACTERS',
	'CAPS_LOCK',
	'SHIFT',
	'DELETE'
]);

export interface ResolvedPopupItem {
	label: string;
	displayLabel: string;
	output: string;
	action?: string;
	isMain?: boolean;
}

/**
 * Canonical cycle order for the Flag button:
 * Romanized -> Traditional Bakaman -> Varnamala -> English US -> Unicode Phonetic -> Preeti/Bakaman
 */
export const LAYOUT_CYCLE_ORDER = [
	'nepali_romanized',
	'nepali_bakaman',
	'nepali_alphabet',
	'qwerty',
	'nepali_unicode_phonetic',
	'nepali_bakaman_preeti'
] as const;

export type AksharLayoutId = (typeof LAYOUT_CYCLE_ORDER)[number];

const SUBTYPES_BY_LAYOUT = new Map<string, KeyboardSubtype>(
	keyboardLayouts.subtypes.map((s) => [s.layout, s])
);

const THEMES_BY_ID = new Map<string, KeyboardTheme>(keyboardThemes.themes.map((t) => [t.id, t]));

export function getSubtype(layoutId: string): KeyboardSubtype {
	return SUBTYPES_BY_LAYOUT.get(layoutId) ?? keyboardLayouts.subtypes[0];
}

export function getAllSubtypesOrdered(): KeyboardSubtype[] {
	return LAYOUT_CYCLE_ORDER.map((id) => getSubtype(id));
}

export function getNextLayoutId(currentId: string): AksharLayoutId {
	const idx = LAYOUT_CYCLE_ORDER.indexOf(currentId as AksharLayoutId);
	if (idx < 0) return LAYOUT_CYCLE_ORDER[0];
	return LAYOUT_CYCLE_ORDER[(idx + 1) % LAYOUT_CYCLE_ORDER.length];
}

export function getThemeById(themeId: string): KeyboardTheme {
	return THEMES_BY_ID.get(themeId) ?? keyboardThemes.themes[0];
}

export function getDefaultThemeForMode(mode: 'light' | 'dark'): KeyboardTheme {
	return getThemeById(mode === 'dark' ? 'akshar_himalayan_night' : 'akshar_parchment_day');
}

const THEME_PAIRS: KeyboardThemePair[] = keyboardThemes.themes
	.filter((t) => !t.isNight && Boolean(t.counterpart) && Boolean(t.name) && Boolean(t.nameNe))
	.map((day) => {
		const night = THEMES_BY_ID.get(day.counterpart!) ?? day;
		return {
			day,
			night,
			name: day.name!,
			nameNe: day.nameNe!
		};
	});

/** Returns the 14 bundled day/night theme pairs in manifest order. */
export function getThemePairs(): KeyboardThemePair[] {
	return THEME_PAIRS;
}

/** Resolves a chosen theme (or pair half) to its day or night half matching the current mode. */
export function resolveThemeForMode(themeId: string | null, mode: 'light' | 'dark'): KeyboardTheme {
	if (!themeId) return getDefaultThemeForMode(mode);
	const theme = THEMES_BY_ID.get(themeId);
	if (!theme) return getDefaultThemeForMode(mode);
	if (!theme.counterpart) return theme;
	const wantNight = mode === 'dark';
	if (theme.isNight === wantNight) return theme;
	return THEMES_BY_ID.get(theme.counterpart) ?? theme;
}

/** True when two theme ids are the same theme or day/night counterparts of the same pair. */
export function isSameThemePair(aId: string, bId: string): boolean {
	if (aId === bId) return true;
	const a = THEMES_BY_ID.get(aId);
	return Boolean(a?.counterpart && a.counterpart === bId);
}

export function isDevanagariDirectLayout(layoutId: string): boolean {
	return getSubtype(layoutId).composer === 'devanagari-unicode';
}

export function isNepaliLayout(layoutId: string): boolean {
	return getSubtype(layoutId).locale.startsWith('ne');
}

/**
 * Formats a keycap label so standalone Devanagari combining marks (matras, halanta, anusvara,
 * chandrabindu, visarga, nukta) ALWAYS display with dotted circle `◌` (U+25CC).
 * Never alters emitted `output`!
 */
export function formatKeycapDisplay(label: string): string {
	if (!label) return '';
	if (label.startsWith('\u25CC')) return label;
	const first = label.codePointAt(0) ?? 0;
	const isCombiningDeva =
		(first >= 0x0901 && first <= 0x0903) ||
		(first >= 0x093a && first <= 0x094f) ||
		(first >= 0x0951 && first <= 0x0957) ||
		(first >= 0x0962 && first <= 0x0963);
	if (isCombiningDeva) {
		return `\u25CC${label}`;
	}
	return label;
}

/** Removes any dotted circle placeholder so emitted output NEVER contains U+25CC. */
export function stripDottedCircle(text: string): string {
	return text.replaceAll('\u25CC', '');
}

/**
 * Unwraps nested FlorisBoard key selectors (`case_selector`, `variation_selector`,
 * `shift_state_selector`) into a concrete `KeyLeaf`.
 */
export function resolveKeyDef(
	def: KeyDef,
	shiftState: ShiftState,
	fieldType: InputFieldType
): KeyLeaf {
	if (!('$' in def)) return def;
	const shifted = shiftState !== 'unshifted';
	switch (def.$) {
		case 'case_selector':
			return resolveKeyDef(shifted ? def.upper : def.lower, shiftState, fieldType);
		case 'variation_selector': {
			const variant =
				fieldType === 'email'
					? def.email
					: fieldType === 'uri'
						? def.uri
						: fieldType === 'password'
							? def.password
							: def.normal;
			return resolveKeyDef(variant ?? def.default, shiftState, fieldType);
		}
		case 'shift_state_selector': {
			const selected =
				shiftState === 'caps_lock'
					? (def.capsLock ?? def.shiftedManual ?? def.default)
					: shiftState === 'shifted'
						? (def.shiftedManual ?? def.shiftedAutomatic ?? def.default)
						: def.default;
			return resolveKeyDef(selected, shiftState, fieldType);
		}
	}
}

function resolveCurrencyLeaf(leaf: KeyLeaf, subtype: KeyboardSubtype): KeyLeaf {
	if (!leaf.currencySlot) return leaf;
	const set = keyboardLayouts.currencySets[subtype.currencySet];
	const slot = set?.slots[leaf.currencySlot - 1];
	if (!slot) return leaf;
	return {
		...leaf,
		code: slot.code,
		label: slot.label,
		output: slot.output,
		action: undefined
	};
}

/**
 * Exact top-right hints matching the real Android Akshar screenshots (Screenshots 1–3).
 */
const DEVA_NUM_HINTS = ['१', '२', '३', '४', '५', '६', '७', '८', '९', '०'];
const LATIN_NUM_HINTS = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '0'];
const EN_ROW2_HINTS = ['@', '#', '$', '%', '&', '-', '+', '(', ')'];
const EN_ROW3_HINTS = ['*', '"', "'", ':', ';', '!', '?'];
const NE_ROW2_HINTS_9 = ['@', '#', 'Rs', '%', '&', '-', '+', '(', ')'];
const NE_ROW2_HINTS_10 = ['@', '#', 'Rs', '%', '&', '-', '+', '(', ')', '/'];
const NE_ROW3_HINTS_7 = ['।', '*', '"', "'", ':', ';', '!'];
const NE_ROW3_HINTS_8 = ['।', '*', '"', "'", ':', ';', '!', '?'];

function computeCharacterHint(
	layoutId: string,
	rowIndex: number,
	charColIndex: number,
	totalCharRows: number,
	showNumberRow: boolean,
	leaf: KeyLeaf
): string | null {
	if (leaf.code === 2404) return layoutId === 'nepali_bakaman_preeti' ? 'श्र' : '.';
	if (leaf.code === 8205) return '◂|▸'; // ZWJ hints ZWNJ
	if (leaf.code === 8204) return '▸|◂'; // ZWNJ hints ZWJ

	// Authentic Preeti Half-Shift Row 0: col 0 (`) hints ञ्, cols 1..10 (1..0) hint Nepali digits १..०.
	if (layoutId === 'nepali_bakaman_preeti' && !showNumberRow && rowIndex === 0) {
		if (charColIndex === 0) return 'ञ्';
		return DEVA_NUM_HINTS[charColIndex - 1] ?? null;
	}

	// Row 0 number hints when number row is hidden
	if (!showNumberRow && rowIndex === 0 && charColIndex < 10) {
		return layoutId === 'qwerty' ? LATIN_NUM_HINTS[charColIndex] : DEVA_NUM_HINTS[charColIndex];
	}

	if (layoutId === 'qwerty') {
		if (rowIndex === 1) return EN_ROW2_HINTS[charColIndex] ?? null;
		if (rowIndex === 2) return EN_ROW3_HINTS[charColIndex] ?? null;
		return null;
	}

	if (layoutId === 'nepali_romanized') {
		if (rowIndex === 1) return NE_ROW2_HINTS_9[charColIndex] ?? null;
		if (rowIndex === 2) return NE_ROW3_HINTS_7[charColIndex] ?? null;
		return null;
	}

	// 4-row Nepali layouts (Bakaman, Preeti/Bakaman, Varnamala):
	// Row 0 = digits (1-0), Row 1 = none, Row 2 = @ # Rs % & - + ( ) /, Row 3 = । * " ' : ; ! ?
	if (totalCharRows === 4) {
		if (rowIndex === 2) return NE_ROW2_HINTS_10[charColIndex] ?? null;
		if (rowIndex === 3) return NE_ROW3_HINTS_8[charColIndex] ?? null;
		return null;
	}

	// 3-row Nepali layout (Unicode Phonetic):
	// Row 0 = digits (1-0), Row 1 = @ # Rs % & - + ( ) /, Row 2 = । * " ' : ; ! ?
	if (totalCharRows === 3) {
		if (rowIndex === 1) return NE_ROW2_HINTS_10[charColIndex] ?? null;
		if (rowIndex === 2) return NE_ROW3_HINTS_8[charColIndex] ?? null;
		return null;
	}

	return null;
}

function collectPopupItems(
	leaf: KeyLeaf,
	subtype: KeyboardSubtype,
	fieldType: InputFieldType,
	hint: string | null
): ResolvedPopupItem[] {
	const items: ResolvedPopupItem[] = [];
	const seen = new Set<string>();

	const pushLeaf = (candidate: KeyLeaf | undefined, isMain = false) => {
		if (!candidate) return;
		const resolved = resolveCurrencyLeaf(candidate, subtype);
		if (resolved.action && !resolved.output && resolved.action !== 'URI_COMPONENT_TLD') {
			return;
		}
		const output =
			resolved.action === 'URI_COMPONENT_TLD'
				? (resolved.label ?? '')
				: stripDottedCircle(resolved.output ?? resolved.label ?? '');
		const label = resolved.label ?? output;
		if (!label || seen.has(output)) return;
		seen.add(output);
		items.push({
			label,
			displayLabel: formatKeycapDisplay(label),
			output,
			action: resolved.action,
			isMain
		});
	};

	const pushPopup = (popup: KeyPopup | undefined) => {
		if (!popup) return;
		if (popup.main) pushLeaf(popup.main, items.length === 0);
		for (const rel of popup.relevant ?? []) {
			pushLeaf(rel, false);
		}
	};

	// 1. Key-local popup first
	pushPopup(leaf.popup);

	// 2. Subtype popup mapping (`all` + `uri` if URI field)
	const mapping = keyboardLayouts.popupMappings[subtype.popupMapping];
	const lookupGroup = (group: PopupGroup | undefined, key: string) => {
		if (!group) return;
		pushPopup(group[key]);
	};

	if (leaf.groupId === 2) {
		if (fieldType === 'uri') lookupGroup(mapping?.uri, '~right');
		lookupGroup(mapping?.all, '~right');
	} else if (leaf.label) {
		const rawLabel = leaf.label;
		const stripped = stripDottedCircle(rawLabel);
		const lower = stripped.toLowerCase();
		lookupGroup(mapping?.all, rawLabel);
		if (stripped !== rawLabel) lookupGroup(mapping?.all, stripped);
		if (lower !== stripped) lookupGroup(mapping?.all, lower);
	}

	// 3. Include visible top-right hint so long-pressing a hinted key ALWAYS lets you pick that hint!
	if (hint && !seen.has(hint)) {
		const hintOutput = hint === 'Rs' ? '₨' : hint === '◂|▸' ? '\u200C' : hint === '▸|◂' ? '\u200D' : hint;
		if (!seen.has(hintOutput)) {
			seen.add(hintOutput);
			items.splice(items.length > 0 ? 1 : 0, 0, {
				label: hint,
				displayLabel: formatKeycapDisplay(hint),
				output: hintOutput,
				isMain: items.length === 0
			});
		}
	}

	return items;
}

function getActionLabel(action: string | undefined, subtype: KeyboardSubtype): string {
	switch (action) {
		case 'VIEW_SYMBOLS':
			return '?123';
		case 'VIEW_SYMBOLS2':
			return '=\\<';
		case 'VIEW_CHARACTERS':
			return subtype.locale.startsWith('ne') ? 'कखग' : 'ABC';
		case 'VIEW_NUMERIC_ADVANCED':
			return subtype.locale.startsWith('ne') ? '१२\n३४' : '12\n34';
		case 'SHIFT':
			return 'shift';
		case 'DELETE':
			return 'delete';
		default:
			return '';
	}
}

function getAriaLabel(leaf: KeyLeaf, displayLabel: string, subtype: KeyboardSubtype): string {
	if (leaf.action === 'SHIFT') return 'Shift';
	if (leaf.action === 'DELETE') return 'Backspace';
	if (leaf.action === 'IME_UI_MODE_MEDIA') return 'Emoji';
	if (leaf.action === 'VIEW_SYMBOLS') return 'Symbols';
	if (leaf.action === 'VIEW_SYMBOLS2') return 'More symbols';
	if (leaf.action === 'VIEW_CHARACTERS') return 'Letters';
	if (leaf.action === 'VIEW_NUMERIC_ADVANCED') return 'Number pad';
	if (leaf.code === 32) return `Space (${subtype.spaceWatermark})`;
	if (leaf.code === 10) return 'Enter';
	if (leaf.code === 8205) return 'Zero Width Joiner';
	if (leaf.code === 8204) return 'Zero Width Non-Joiner';
	if (leaf.code === 2404) return 'Purna Viram (Nepali full stop)';
	const spoken = accessibleKeyDescription(stripDottedCircle(leaf.output ?? leaf.label ?? displayLabel));
	if (spoken) return spoken;
	return displayLabel || leaf.label || 'Key';
}

function buildResolvedKey(
	rawLeaf: KeyLeaf,
	subtype: KeyboardSubtype,
	fieldType: InputFieldType,
	rowIdx: number,
	colIdx: number,
	hint: string | null,
	isShiftRowEdge: boolean
): ResolvedKey {
	const leaf = resolveCurrencyLeaf(rawLeaf, subtype);
	const isSpace = leaf.code === 32;
	const isEnter = leaf.code === 10;
	const isShift = leaf.action === 'SHIFT';
	const isDelete = leaf.action === 'DELETE';
	const isViewSwitch =
		leaf.action === 'VIEW_SYMBOLS' ||
		leaf.action === 'VIEW_SYMBOLS2' ||
		leaf.action === 'VIEW_CHARACTERS' ||
		leaf.action === 'VIEW_NUMERIC_ADVANCED';
	const isModifier = isShift || isDelete || isViewSwitch || leaf.type === 'modifier' || leaf.type === 'system_gui';
	const isFunctionKey =
		!isSpace &&
		!isEnter &&
		((leaf.code !== undefined && FUNCTION_KEY_CODES.has(leaf.code)) ||
			(leaf.action !== undefined && FUNCTION_KEY_ACTIONS.has(leaf.action)));

	let label = leaf.label ?? '';
	if (isViewSwitch) {
		label = getActionLabel(leaf.action, subtype);
	} else if (isSpace) {
		label = subtype.spaceWatermark;
	} else if (isEnter) {
		label = '↵';
	} else if (isShift) {
		label = '⇧';
	} else if (isDelete) {
		label = '⌫';
	}

	const displayLabel = isSpace || isModifier || isEnter ? label : formatKeycapDisplay(label);
	const output = stripDottedCircle(leaf.output ?? '');

	// Weight matching FlorisBoard/Akshar geometry (§4.1):
	// Letter = 1.0, Shift/Delete/?123/ABC/=\</Enter = 1.56, Space = flex (4.2+)
	let weight = 1;
	if (isSpace) weight = 4.6;
	else if (isEnter) weight = 1.6;
	else if (isShift || isDelete || isShiftRowEdge) weight = 1.5;
	else if (leaf.action === 'VIEW_SYMBOLS' || leaf.action === 'VIEW_CHARACTERS') weight = 1.52;
	else if (leaf.action === 'VIEW_SYMBOLS2') weight = 1.5;
	else if (leaf.action === 'VIEW_NUMERIC_ADVANCED') weight = 1.08;
	else if (leaf.code === 8205 || leaf.code === 8204) weight = 0.92;
	else if (leaf.groupId === 1 || leaf.groupId === 2) weight = 1.0;

	const popupItems = isSpace || isShift || isDelete || isEnter ? [] : collectPopupItems(leaf, subtype, fieldType, hint);

	return {
		id: `${rowIdx}-${colIdx}-${leaf.code ?? leaf.action ?? label}`,
		code: leaf.code,
		action: leaf.action,
		label,
		displayLabel,
		output,
		hint,
		type: leaf.type ?? 'character',
		groupId: leaf.groupId,
		weight,
		isSpace,
		isEnter,
		isShift,
		isDelete,
		isModifier,
		isFunctionKey,
		popupItems,
		ariaLabel: getAriaLabel(leaf, displayLabel, subtype)
	};
}

/**
 * Merges character/symbol/numeric rows with modifier rows exactly as FlorisBoard's
 * `LayoutManager.mergeLayouts` does in the shipped Android Akshar app.
 */
export function buildKeyboardRows(options: {
	layoutId: string;
	mode: KeyboardViewMode;
	shiftState: ShiftState;
	fieldType: InputFieldType;
	showNumberRow: boolean;
}): ResolvedKey[][] {
	const { layoutId, mode, shiftState, fieldType, showNumberRow } = options;
	const subtype = getSubtype(layoutId);
	const rows: ResolvedKey[][] = [];

	if (mode === 'numeric' || mode === 'numericAdvanced') {
		const layoutKey = mode === 'numeric' ? subtype.layoutMap.numeric : subtype.layoutMap.numericAdvanced;
		const entry = keyboardLayouts.layouts[mode][layoutKey];
		if (!entry) return rows;
		entry.rows.forEach((rawRow, rIdx) => {
			const resolved = rawRow.map((def, cIdx) => {
				const leaf = resolveKeyDef(def, shiftState, fieldType);
				const hint = leaf.popup?.main?.label ?? null;
				return buildResolvedKey(leaf, subtype, fieldType, rIdx, cIdx, hint, false);
			});
			rows.push(resolved);
		});
		return rows;
	}

	// Optional top number row in characters mode
	if (mode === 'characters' && showNumberRow) {
		const numRowEntry = keyboardLayouts.layouts.numericRow[subtype.layoutMap.numericRow];
		if (numRowEntry?.rows[0]) {
			const numKeys = numRowEntry.rows[0].map((def, cIdx) => {
				const leaf = resolveKeyDef(def, shiftState, fieldType);
				const hint = leaf.popup?.main?.label ?? null;
				return buildResolvedKey(leaf, subtype, fieldType, 0, cIdx, hint, false);
			});
			rows.push(numKeys);
		}
	}

	const mainLayoutName =
		mode === 'characters'
			? subtype.layoutMap.characters
			: mode === 'symbols'
				? subtype.layoutMap.symbols
				: subtype.layoutMap.symbols2;

	const mainEntry = keyboardLayouts.layouts[mode][mainLayoutName];
	if (!mainEntry) return rows;

	const modType = mode === 'characters' ? 'charactersMod' : mode === 'symbols' ? 'symbolsMod' : 'symbols2Mod';
	const modKey = mode === 'characters' ? (mainEntry.modifier ?? 'default') : 'default';
	const modEntry = keyboardLayouts.layouts[modType][modKey] ?? keyboardLayouts.layouts[modType]['default'];

	const mainRows = mainEntry.rows;
	const modRows = modEntry?.rows ?? [];
	const totalCharRows = mainRows.length;

	// Upper rows (all except the last main row, which gets spliced into modRows[0])
	for (let r = 0; r < mainRows.length - 1; r++) {
		const rawRow = mainRows[r];
		const outRow: ResolvedKey[] = [];
		rawRow.forEach((def, cIdx) => {
			const leaf = resolveKeyDef(def, shiftState, fieldType);
			// QWERTY uppercase when shifted
			if (layoutId === 'qwerty' && mode === 'characters' && shiftState !== 'unshifted' && leaf.label && /^[a-z]$/.test(leaf.label)) {
				leaf.label = leaf.label.toUpperCase();
				leaf.output = leaf.output?.toUpperCase();
			}
			const hint =
				mode === 'characters'
					? computeCharacterHint(layoutId, r, cIdx, totalCharRows, showNumberRow, leaf)
					: (leaf.popup?.main?.label ?? null);
			outRow.push(buildResolvedKey(leaf, subtype, fieldType, rows.length, cIdx, hint, false));
		});
		rows.push(outRow);
	}

	// Spliced shift/modifier row: modRows[0] with `placeholder` replaced by mainRows[last]
	const lastMainRow = mainRows[mainRows.length - 1] ?? [];
	const modShiftRow = modRows[0] ?? [];
	const splicedRow: ResolvedKey[] = [];
	const lastMainRowIdx = mainRows.length - 1;

	for (const def of modShiftRow) {
		const leaf = resolveKeyDef(def, shiftState, fieldType);
		if (leaf.type === 'placeholder' || leaf.code === 0) {
			lastMainRow.forEach((charDef, cIdx) => {
				const charLeaf = resolveKeyDef(charDef, shiftState, fieldType);
				if (
					layoutId === 'qwerty' &&
					mode === 'characters' &&
					shiftState !== 'unshifted' &&
					charLeaf.label &&
					/^[a-z]$/.test(charLeaf.label)
				) {
					charLeaf.label = charLeaf.label.toUpperCase();
					charLeaf.output = charLeaf.output?.toUpperCase();
				}
				const hint =
					mode === 'characters'
						? computeCharacterHint(layoutId, lastMainRowIdx, cIdx, totalCharRows, showNumberRow, charLeaf)
						: (charLeaf.popup?.main?.label ?? null);
				splicedRow.push(
					buildResolvedKey(charLeaf, subtype, fieldType, rows.length, splicedRow.length, hint, false)
				);
			});
		} else {
			splicedRow.push(
				buildResolvedKey(leaf, subtype, fieldType, rows.length, splicedRow.length, null, true)
			);
		}
	}
	if (splicedRow.length > 0) rows.push(splicedRow);

	// Bottom row: modRows[1]
	const modBottomRow = modRows[1] ?? [];
	if (modBottomRow.length > 0) {
		const bottomRow: ResolvedKey[] = [];
		for (const def of modBottomRow) {
			const leaf = resolveKeyDef(def, shiftState, fieldType);
			const hint =
				leaf.code === 2404
					? layoutId === 'nepali_bakaman_preeti'
						? 'श्र'
						: '.'
					: leaf.code === 8205
						? '◂|▸'
						: leaf.code === 8204
							? '▸|◂'
							: (leaf.popup?.main?.label ?? null);
			bottomRow.push(
				buildResolvedKey(leaf, subtype, fieldType, rows.length, bottomRow.length, hint, false)
			);
		}
		rows.push(bottomRow);
	}

	return rows;
}

/**
 * Generates scoped inline CSS custom properties from any real Akshar theme in `themes.json`.
 */
export function buildThemeCssStyle(theme: KeyboardTheme): string {
	const c = theme.colors;
	const primary = c['--primary'] ?? '#C8102E';
	const primaryVariant = c['--primary-variant'] ?? '#A20D25';
	const primaryContainer = c['--primary-container'] ?? c['--surface-variant'] ?? '#FFD6D4';
	const onPrimaryContainer = c['--on-primary-container'] ?? c['--on-surface'] ?? '#1B2A4A';
	const secondary = c['--secondary'] ?? '#565B6C';
	const secondaryContainer = c['--secondary-container'] ?? c['--surface'] ?? '#DADFF3';
	const onSecondaryContainer = c['--on-secondary-container'] ?? c['--on-surface'] ?? '#1B2A4A';
	const tertiaryContainer = c['--tertiary-container'] ?? c['--auto-commit-surface'] ?? '#FFD9AE';
	const onTertiaryContainer = c['--on-tertiary-container'] ?? c['--on-auto-commit-surface'] ?? '#402700';
	const background = c['--background'] ?? '#F4E6D4';
	const backgroundVariant = c['--background-variant'] ?? '#FCEFDE';
	const surface = c['--surface'] ?? '#FFFFFF';
	const panelSurface = c['--panel-surface'] ?? surface;
	const funcSurface = c['--key-function-surface'] ?? secondaryContainer;
	const spaceSurface = c['--key-space-surface'] ?? c['--surface-container-high'] ?? surface;
	const onPrimary = c['--on-primary'] ?? '#FFFFFF';
	const onBackground = c['--on-background'] ?? '#1B2A4A';
	const onBackgroundDisabled = c['--on-background-disabled'] ?? 'rgba(27,42,74,0.35)';
	const onSurface = c['--on-surface'] ?? '#1B2A4A';
	const onSurfaceVariant = c['--on-surface-variant'] ?? '#4A5878';
	const autoCommitBg = c['--auto-commit-surface'] ?? tertiaryContainer;
	const onAutoCommit = c['--on-auto-commit-surface'] ?? onTertiaryContainer;
	const popupBg = c['--popup-surface'] ?? c['--surface-container-highest'] ?? panelSurface;
	const popupFocus = c['--focused-popup-surface'] ?? primaryContainer;
	// M3 Expressive: plain keys rely on tonal contrast, not outlines; hairline only when stylesheet sets --key-border.
	const capBorder = theme.borderless ? 'transparent' : (c['--key-border'] ?? 'transparent');
	const panelBorder =
		c['--outline-variant'] ?? (theme.isNight ? 'rgba(255,255,255,0.14)' : 'rgba(27,42,74,0.14)');
	const keyBorder = c['--key-border'] ?? panelBorder;
	const spacer = c['--spacer-color'] ?? (theme.isNight ? 'rgba(255,255,255,0.2)' : 'rgba(27,42,74,0.2)');
	const noKeyShadow =
		theme.borderless ||
		theme.isNight ||
		theme.rules?.key?.['shadow-elevation'] === '0dp' ||
		Boolean(theme.backgroundImage);
	const keyShadow = noKeyShadow
		? 'none'
		: '0 1.5px 0 rgba(27, 42, 74, 0.14), 0 1px 2px rgba(27, 42, 74, 0.06)';
	const smartbarBg = c['--smartbar-background'] ?? 'transparent';

	const vars = [
		`--kb-primary: ${primary}`,
		`--kb-primary-variant: ${primaryVariant}`,
		`--kb-primary-container: ${primaryContainer}`,
		`--kb-on-primary-container: ${onPrimaryContainer}`,
		`--kb-secondary: ${secondary}`,
		`--kb-secondary-container: ${secondaryContainer}`,
		`--kb-on-secondary-container: ${onSecondaryContainer}`,
		`--kb-tertiary-container: ${tertiaryContainer}`,
		`--kb-on-tertiary-container: ${onTertiaryContainer}`,
		`--kb-bg: ${background}`,
		`--kb-bg-variant: ${backgroundVariant}`,
		`--kb-smartbar-bg: ${smartbarBg}`,
		`--kb-surface: ${theme.borderless ? 'transparent' : surface}`,
		`--kb-surface-solid: ${panelSurface}`,
		`--kb-func-surface: ${theme.borderless ? 'transparent' : funcSurface}`,
		`--kb-on-func: ${theme.borderless ? onSurface : onSecondaryContainer}`,
		`--kb-space-surface: ${spaceSurface}`,
		`--kb-surface-pressed: ${primaryContainer}`,
		`--kb-on-pressed: ${onPrimaryContainer}`,
		`--kb-active-bg: ${tertiaryContainer}`,
		`--kb-on-active: ${onTertiaryContainer}`,
		`--kb-on-primary: ${onPrimary}`,
		`--kb-on-bg: ${onBackground}`,
		`--kb-on-bg-disabled: ${onBackgroundDisabled}`,
		`--kb-on-surface: ${onSurface}`,
		`--kb-on-surface-variant: ${onSurfaceVariant}`,
		`--kb-auto-commit-bg: ${autoCommitBg}`,
		`--kb-on-auto-commit: ${onAutoCommit}`,
		`--kb-popup-bg: ${popupBg}`,
		`--kb-popup-focus: ${popupFocus}`,
		`--kb-cap-border: ${capBorder}`,
		`--kb-key-border: ${keyBorder}`,
		`--kb-panel-border: ${panelBorder}`,
		`--kb-spacer: ${spacer}`,
		`--kb-key-shadow: ${keyShadow}`,
		`--kb-shape-letter: 12px`,
		`--kb-shape-pressed-letter: 20px`,
		`--kb-shape-func: 16px`,
		`--kb-shape-large: 28px`,
		`--kb-shape-pill: 9999px`
	];

	if (theme.backgroundImage) {
		vars.push(`--kb-bg-image: url('${theme.backgroundImage}')`);
	} else {
		vars.push(`--kb-bg-image: none`);
	}

	return vars.join('; ');
}
