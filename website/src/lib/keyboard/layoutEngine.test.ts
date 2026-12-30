import { describe, expect, it } from 'vitest';
import { composeDevanagari, mapHardwareKey } from './engineBridge';
import { keyboardThemes } from './data';
import {
	LAYOUT_CYCLE_ORDER,
	buildKeyboardRows,
	buildThemeCssStyle,
	formatKeycapDisplay,
	getDefaultThemeForMode,
	getNextLayoutId,
	getThemePairs,
	isSameThemePair,
	resolveThemeForMode,
	type AksharLayoutId
} from './layoutEngine';

describe('Akshar native keyboard layoutEngine', () => {
	it('cycles through all 6 Akshar layouts in canonical order', () => {
		let cur: AksharLayoutId = LAYOUT_CYCLE_ORDER[0];
		const visited: AksharLayoutId[] = [cur];
		for (let i = 0; i < LAYOUT_CYCLE_ORDER.length - 1; i++) {
			cur = getNextLayoutId(cur);
			visited.push(cur);
		}
		expect(visited).toEqual([...LAYOUT_CYCLE_ORDER]);
		expect(getNextLayoutId(cur)).toBe(LAYOUT_CYCLE_ORDER[0]);
	});

	it('adds dotted circle U+25CC to standalone matras on keycaps while NEVER emitting U+25CC in output', () => {
		expect(formatKeycapDisplay('ा')).toBe('◌ा');
		expect(formatKeycapDisplay('ि')).toBe('◌ि');
		expect(formatKeycapDisplay('◌े')).toBe('◌े');
		expect(formatKeycapDisplay('क')).toBe('क');

		for (const layoutId of LAYOUT_CYCLE_ORDER) {
			for (const shiftState of ['unshifted', 'shifted'] as const) {
				const rows = buildKeyboardRows({
					layoutId,
					mode: 'characters',
					shiftState,
					fieldType: 'default',
					showNumberRow: false
				});
				expect(rows.length).toBeGreaterThanOrEqual(4);
				for (const row of rows) {
					for (const key of row) {
						expect(key.output).not.toContain('\u25CC');
						for (const item of key.popupItems) {
							expect(item.output).not.toContain('\u25CC');
						}
					}
				}
			}
		}
	});

	it('reproduces exact Android hints on QWERTY, Romanized, and Bakaman', () => {
		const enRows = buildKeyboardRows({
			layoutId: 'qwerty',
			mode: 'characters',
			shiftState: 'unshifted',
			fieldType: 'default',
			showNumberRow: false
		});
		expect(enRows[0].map((k) => k.hint)).toEqual(['1', '2', '3', '4', '5', '6', '7', '8', '9', '0']);
		expect(enRows[1].map((k) => k.hint)).toEqual(['@', '#', '$', '%', '&', '-', '+', '(', ')']);
		expect(enRows[2].slice(1, -1).map((k) => k.hint)).toEqual(['*', '"', "'", ':', ';', '!', '?']);

		const romRows = buildKeyboardRows({
			layoutId: 'nepali_romanized',
			mode: 'characters',
			shiftState: 'unshifted',
			fieldType: 'default',
			showNumberRow: false
		});
		expect(romRows[0].map((k) => k.hint)).toEqual(['१', '२', '३', '४', '५', '६', '७', '८', '९', '०']);
		expect(romRows[1].map((k) => k.hint)).toEqual(['@', '#', 'Rs', '%', '&', '-', '+', '(', ')']);
		expect(romRows[2].slice(1, -1).map((k) => k.hint)).toEqual(['।', '*', '"', "'", ':', ';', '!']);

		const bakRows = buildKeyboardRows({
			layoutId: 'nepali_bakaman',
			mode: 'characters',
			shiftState: 'unshifted',
			fieldType: 'default',
			showNumberRow: false
		});
		expect(bakRows).toHaveLength(5);
		expect(bakRows[0].map((k) => k.hint)).toEqual([
			'१',
			'२',
			'३',
			'४',
			'५',
			'६',
			'७',
			'८',
			'९',
			'०',
			null
		]);
		expect(bakRows[2].map((k) => k.hint)).toEqual([
			'@',
			'#',
			'Rs',
			'%',
			'&',
			'-',
			'+',
			'(',
			')',
			'/',
			null
		]);
		expect(bakRows[3].slice(1, -1).map((k) => k.hint)).toEqual([
			'।',
			'*',
			'"',
			"'",
			':',
			';',
			'!',
			'?',
			null
		]);
		// Bottom row includes joiner ▸|◂ with ◂|▸ hint
		const joiner = bakRows[4].find((k) => k.code === 8205);
		expect(joiner?.displayLabel).toBe('▸|◂');
		expect(joiner?.hint).toBe('◂|▸');
	});

	it('puts emoji between the comma and Space on the bottom row of every layout', () => {
		for (const layoutId of LAYOUT_CYCLE_ORDER) {
			const rows = buildKeyboardRows({
				layoutId,
				mode: 'characters',
				shiftState: 'unshifted',
				fieldType: 'default',
				showNumberRow: false
			});
			const bottom = rows[rows.length - 1];
			expect(bottom.slice(0, 4).map((k) => k.ariaLabel.replace(/ \(.*/, '')), layoutId).toEqual([
				'Symbols',
				bottom[1].ariaLabel,
				'Emoji',
				'Space'
			]);
			expect(bottom[1].output, layoutId).toBe(',');
			expect(bottom[bottom.length - 1].isEnter, layoutId).toBe(true);
		}
	});

	it('generates CSS tokens for all 32 Akshar themes and resolves all 14 day/night pairs', () => {
		expect(keyboardThemes.themes).toHaveLength(32);
		expect(getDefaultThemeForMode('light').id).toBe('akshar_parchment_day');
		expect(getDefaultThemeForMode('dark').id).toBe('akshar_himalayan_night');

		const pairs = getThemePairs();
		expect(pairs).toHaveLength(14);
		expect(pairs.map((p) => p.name)).toEqual([
			'Akshar',
			'Shivaratri',
			'Dashain',
			'Tihar',
			'Kumari',
			'Everest',
			'Chandra Surya',
			'Jhanda',
			'Rastriya',
			'Dhaka',
			'Daura',
			'Rhododendron',
			'Black & White',
			'Classic'
		]);
		expect(pairs[1].nameNe).toBe('शिवरात्री');
		expect(pairs[2].nameNe).toBe('दशैं');
		expect(pairs[3].nameNe).toBe('तिहार');
		expect(pairs[4].nameNe).toBe('कुमारी');

		for (const pair of pairs) {
			expect(resolveThemeForMode(pair.day.id, 'light').id).toBe(pair.day.id);
			expect(resolveThemeForMode(pair.day.id, 'dark').id).toBe(pair.night.id);
			expect(resolveThemeForMode(pair.night.id, 'light').id).toBe(pair.day.id);
			expect(resolveThemeForMode(pair.night.id, 'dark').id).toBe(pair.night.id);
			expect(isSameThemePair(pair.day.id, pair.night.id)).toBe(true);
			expect(isSameThemePair(pair.night.id, pair.day.id)).toBe(true);
		}
		expect(resolveThemeForMode(null, 'light').id).toBe('akshar_parchment_day');
		expect(resolveThemeForMode(null, 'dark').id).toBe('akshar_himalayan_night');

		for (const theme of keyboardThemes.themes) {
			const css = buildThemeCssStyle(theme);
			expect(css).toContain('--kb-primary:');
			expect(css).toContain('--kb-bg:');
			expect(css).toContain('--kb-surface:');
			expect(css).toContain('--kb-func-surface:');
			expect(css).toContain('--kb-on-func:');
			expect(css).toContain('--kb-space-surface:');
			expect(css).toContain('--kb-surface-pressed:');
			expect(css).toContain('--kb-active-bg:');
			expect(css).toContain('--kb-key-shadow: none');
			expect(css).toContain('--kb-shape-letter: 12px');
			expect(css).toContain('--kb-shape-func: 16px');
			expect(css).toContain('--kb-shape-pill: 9999px');
		}

		// Verify function-key classification aligns with M3 Expressive key[code=...] rules.
		const romRows = buildKeyboardRows({
			layoutId: 'nepali_romanized',
			mode: 'characters',
			shiftState: 'unshifted',
			fieldType: 'default',
			showNumberRow: false
		});
		const shiftRow = romRows[2];
		const bottomRow = romRows[3];
		expect(shiftRow[0].isFunctionKey).toBe(true); // Shift
		expect(shiftRow[1].isFunctionKey).toBe(false); // Letter
		expect(shiftRow[shiftRow.length - 1].isFunctionKey).toBe(true); // Delete
		expect(bottomRow[0].isFunctionKey).toBe(true); // ?123
		expect(bottomRow[1].isFunctionKey).toBe(true); // ,
		expect(bottomRow[2].isFunctionKey).toBe(true); // Emoji
		expect(bottomRow[3].isFunctionKey).toBe(false); // Space (pill, own role)
		expect(bottomRow[4].isFunctionKey).toBe(true); // ।
		expect(bottomRow[5].isFunctionKey).toBe(false); // Enter (primary pill)
	});

	it('separates Preeti Half-Shift from Traditional Bakaman on both normal and shifted layers with authentic hints, popups, aria labels, and composition', () => {
		const bakNormal = buildKeyboardRows({
			layoutId: 'nepali_bakaman',
			mode: 'characters',
			shiftState: 'unshifted',
			fieldType: 'default',
			showNumberRow: false
		});
		const bakShifted = buildKeyboardRows({
			layoutId: 'nepali_bakaman',
			mode: 'characters',
			shiftState: 'shifted',
			fieldType: 'default',
			showNumberRow: false
		});
		const preetiNormal = buildKeyboardRows({
			layoutId: 'nepali_bakaman_preeti',
			mode: 'characters',
			shiftState: 'unshifted',
			fieldType: 'default',
			showNumberRow: false
		});
		const preetiShifted = buildKeyboardRows({
			layoutId: 'nepali_bakaman_preeti',
			mode: 'characters',
			shiftState: 'shifted',
			fieldType: 'default',
			showNumberRow: false
		});

		// Distinct faces on BOTH normal and shifted layers
		expect(preetiNormal[0].map((k) => k.output)).not.toEqual(bakNormal[0].map((k) => k.output));
		expect(preetiShifted[2].map((k) => k.output)).not.toEqual(bakShifted[2].map((k) => k.output));

		// Preeti Row 0: ञ ज्ञ द्द घ द्ध छ ट ठ ड ढ ण्; shifted hints ञ् १..०
		expect(preetiNormal[0].map((k) => k.output)).toEqual([
			'ञ',
			'ज्ञ',
			'द्द',
			'घ',
			'द्ध',
			'छ',
			'ट',
			'ठ',
			'ड',
			'ढ',
			'ण्'
		]);
		expect(preetiNormal[0].map((k) => k.hint)).toEqual([
			'ञ्',
			'१',
			'२',
			'३',
			'४',
			'५',
			'६',
			'७',
			'८',
			'९',
			'०'
		]);

		// Shifted home row displays direct half-consonants with spoken Nepali aria labels
		const shiftedK = preetiShifted[2].find((k) => k.output === 'क्');
		expect(shiftedK?.displayLabel).toBe('क्');
		expect(shiftedK?.ariaLabel).toBe('आधा क');

		const shiftedKsha = preetiShifted[1].find((k) => k.output === 'क्ष्');
		expect(shiftedKsha?.ariaLabel).toBe('आधा क्ष');

		// Bottom row danda key shows श्र hint and outputs श्र when shifted
		const preetiDandaNormal = preetiNormal[4].find((k) => k.output === '।');
		expect(preetiDandaNormal?.hint).toBe('श्र');
		const preetiDandaShifted = preetiShifted[4].find((k) => k.output === 'श्र');
		expect(preetiDandaShifted?.displayLabel).toBe('श्र');

		// Section 6 long-press conjuncts are reachable on ne-preeti popup mappings
		const ghaKey = preetiNormal[0].find((k) => k.output === 'घ');
		expect(ghaKey?.popupItems.map((p) => p.output)).toContain('घ्');
		const daKey = preetiNormal[3].find((k) => k.output === 'द');
		expect(daKey?.popupItems.map((p) => p.output)).toEqual(
			expect.arrayContaining(['द्य', 'द्व', 'द्र', 'द्द', 'द्ध'])
		);
		const taKey = preetiNormal[0].find((k) => k.output === 'ट');
		expect(taKey?.popupItems.map((p) => p.output)).toEqual(expect.arrayContaining(['ट्ट', 'ट्ठ']));
		const thaKey = preetiNormal[0].find((k) => k.output === 'ठ');
		expect(thaKey?.popupItems.map((p) => p.output)).toEqual(expect.arrayContaining(['ठ्ठ']));

		// End-to-end Kotlin/JS composition via engineBridge with preetiFullMode=true
		const typePreetiPhysical = (keys: Array<[string, boolean]>): string => {
			let out = '';
			for (const [code, shift] of keys) {
				const mapped = mapHardwareKey('nepali_bakaman_preeti', code, shift);
				if (!mapped) continue;
				const edit = composeDevanagari(out.slice(-12), mapped, true, true);
				if (edit.deleteBefore > 0) out = out.slice(0, out.length - edit.deleteBefore);
				out += edit.insert;
			}
			return out;
		};

		// wd{ -> धर्म
		expect(
			typePreetiPhysical([
				['KeyW', false],
				['KeyD', false],
				['BracketLeft', true]
			])
		).toBe('धर्म');
		// lIf -> क्षि
		expect(
			typePreetiPhysical([
				['KeyL', false],
				['KeyI', true],
				['KeyF', false]
			])
		).toBe('क्षि');
		// 0f -> ण
		expect(
			typePreetiPhysical([
				['Digit0', false],
				['KeyF', false]
			])
		).toBe('ण');
		// km -> फ
		expect(
			typePreetiPhysical([
				['KeyK', false],
				['KeyM', false]
			])
		).toBe('फ');
	});
});
