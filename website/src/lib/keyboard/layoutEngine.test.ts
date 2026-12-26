import { describe, expect, it } from 'vitest';
import { keyboardThemes } from './data';
import {
	LAYOUT_CYCLE_ORDER,
	buildKeyboardRows,
	buildThemeCssStyle,
	formatKeycapDisplay,
	getDefaultThemeForMode,
	getNextLayoutId,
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
		// Bottom row hides ime_ui_mode_media and includes joiner ▸|◂ with ◂|▸ hint
		const joiner = bakRows[4].find((k) => k.code === 8205);
		expect(joiner?.displayLabel).toBe('▸|◂');
		expect(joiner?.hint).toBe('◂|▸');
		expect(bakRows[4].some((k) => k.action === 'IME_UI_MODE_MEDIA')).toBe(false);
	});

	it('generates CSS tokens for all 16 Akshar themes', () => {
		expect(keyboardThemes.themes).toHaveLength(16);
		expect(getDefaultThemeForMode('light').id).toBe('akshar_parchment_day');
		expect(getDefaultThemeForMode('dark').id).toBe('akshar_himalayan_night');

		for (const theme of keyboardThemes.themes) {
			const css = buildThemeCssStyle(theme);
			expect(css).toContain('--kb-primary:');
			expect(css).toContain('--kb-bg:');
			expect(css).toContain('--kb-surface:');
		}
	});
});
