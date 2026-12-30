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

import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { artTextCatalog, keyboardLayouts, keyboardThemes, stickerCatalog } from './data';
import type {
	EmojiCatalog,
	KeyDef,
	KeyLeaf,
	KeyPopup,
	KeyRow
} from './types';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(HERE, '..', '..', '..', '..');
const WEB = path.join(ROOT, 'website');
const IME = path.join(ROOT, 'app', 'src', 'main', 'assets', 'ime');
const LAYOUTS = path.join(IME, 'keyboard', 'org.florisboard.layouts', 'layouts');
const DOTTED_CIRCLE = '\u25CC';

const readJson = (p: string) => JSON.parse(fs.readFileSync(p, 'utf8'));

// ---- helpers ---------------------------------------------------------------------------------

/** Every leaf key reachable from a key definition, including popups. */
function* leaves(def: KeyDef): Generator<KeyLeaf> {
	if ('$' in def && def.$ !== undefined) {
		for (const [name, child] of Object.entries(def)) {
			if (name !== '$') yield* leaves(child as KeyDef);
		}
		return;
	}
	const leaf = def as KeyLeaf;
	yield leaf;
	if (leaf.popup) yield* popupLeaves(leaf.popup);
}

function* popupLeaves(popup: KeyPopup): Generator<KeyLeaf> {
	if (popup.main) yield* leaves(popup.main);
	for (const k of popup.relevant ?? []) yield* leaves(k);
}

function* rowLeaves(rows: KeyRow[]): Generator<KeyLeaf> {
	for (const row of rows) for (const key of row) yield* leaves(key);
}

/** All key leaves in the whole layouts.json (layouts, mods, popup mappings, currency sets). */
function* allLeaves(): Generator<KeyLeaf> {
	for (const byId of Object.values(keyboardLayouts.layouts)) {
		for (const entry of Object.values(byId)) yield* rowLeaves(entry.rows);
	}
	for (const mapping of Object.values(keyboardLayouts.popupMappings)) {
		for (const group of Object.values(mapping)) {
			for (const popup of Object.values(group ?? {})) yield* popupLeaves(popup);
		}
	}
}

/** Number of positional keys in an Android source row (selectors count as one key). */
const countRows = (rows: unknown[][]) => rows.map((r) => r.length);

/** CSS colour validation covering what the stylesheets use: hex, rgb[a](), hsl[a](), keywords. */
const HEX = /^#(?:[0-9a-f]{3}|[0-9a-f]{4}|[0-9a-f]{6}|[0-9a-f]{8})$/i;
const FUNC = /^(rgb|rgba|hsl|hsla)\(\s*[\d.]+%?\s*[,\s]\s*[\d.]+%?\s*[,\s]\s*[\d.]+%?\s*(?:[,/]\s*[\d.]+%?\s*)?\)$/i;
const isCssColor = (v: string) =>
	HEX.test(v.trim()) || FUNC.test(v.trim()) || v.trim() === 'transparent';

/** Minimal XML well-formedness check (nesting, quoted attributes, no stray text). */
function assertWellFormedSvg(xml: string, name: string) {
	const body = xml.replace(/<\?xml[^>]*\?>/, '').replace(/<!--[\s\S]*?-->/g, '').trim();
	const stack: string[] = [];
	let pos = 0;
	const tag = /<(\/?)([a-zA-Z][\w:-]*)((?:\s+[\w:-]+="[^"<]*")*)\s*(\/?)>/g;
	for (let m; (m = tag.exec(body)); ) {
		expect(body.slice(pos, m.index).trim(), `${name}: stray text`).toBe('');
		pos = tag.lastIndex;
		if (m[1]) {
			expect(stack.pop(), `${name}: mismatched </${m[2]}>`).toBe(m[2]);
		} else if (!m[4]) {
			stack.push(m[2]);
		}
	}
	expect(body.slice(pos).trim(), `${name}: trailing garbage`).toBe('');
	expect(stack, `${name}: unclosed tags`).toEqual([]);
	expect(body.startsWith('<svg'), `${name}: root must be <svg>`).toBe(true);
}

// ---- layouts ---------------------------------------------------------------------------------

const SUBTYPES = [
	'nepali_bakaman',
	'nepali_romanized',
	'nepali_alphabet',
	'qwerty',
	'nepali_unicode_phonetic',
	'nepali_bakaman_preeti'
];

describe('generated layouts', () => {
	it('contains the six Akshar subtypes in id order with the expected defaults', () => {
		const { subtypes } = keyboardLayouts;
		expect(subtypes.map((s) => s.layout)).toEqual(SUBTYPES);
		expect(subtypes.map((s) => s.id)).toEqual([1, 2, 3, 4, 5, 6]);
		expect(subtypes.filter((s) => s.defaultEnabled).map((s) => s.layout)).toEqual([
			'nepali_bakaman',
			'nepali_romanized',
			'nepali_alphabet',
			'qwerty'
		]);
		expect(subtypes.map((s) => s.popupMapping)).toEqual([
			'ne-bakaman',
			'ne-romanized',
			'ne-alphabet',
			'en',
			'ne-unicode-phonetic',
			'ne-preeti'
		]);
		expect(subtypes.map((s) => s.composer)).toEqual([
			'devanagari-unicode',
			'appender',
			'devanagari-unicode',
			'appender',
			'devanagari-unicode',
			'devanagari-unicode'
		]);
		expect(subtypes[0].badge).toBe('🇳🇵');
		expect(subtypes[1].badge).toBe('🇺🇸→🇳🇵');
		expect(subtypes[4].badge).toBe('🇳🇵य');
		expect(subtypes[5].badge).toBe('🇳🇵प');
		expect(subtypes[0].spaceWatermark).toBe('अक्षर');
		expect(subtypes[3].spaceWatermark).toBe('AKSHAR');
		expect(subtypes[0].accessibilityLabel).toBe('नेपाली बकमान (Nepali Traditional Bakaman)');
	});

	it.each(SUBTYPES)('%s matches the Android JSON row and key counts exactly', (id) => {
		const source = readJson(path.join(LAYOUTS, 'characters', `${id}.json`)) as unknown[][];
		const generated = keyboardLayouts.layouts.characters[id].rows;
		expect(generated.length).toBe(source.length);
		expect(countRows(generated)).toEqual(countRows(source));
	});

	it('matches the documented row shapes', () => {
		const shape = (id: string) => countRows(keyboardLayouts.layouts.characters[id].rows).join('/');
		expect(shape('nepali_bakaman')).toBe('11/11/11/9');
		expect(shape('nepali_bakaman_preeti')).toBe('11/11/11/9');
		expect(shape('nepali_alphabet')).toBe('10/10/9/8');
		expect(shape('nepali_unicode_phonetic')).toBe('11/11/8');
		expect(shape('nepali_romanized')).toBe('10/9/7');
		expect(shape('qwerty')).toBe('10/9/7');
	});

	it('reproduces every normal and Shift face from the Android JSON', () => {
		for (const id of SUBTYPES) {
			const source = readJson(path.join(LAYOUTS, 'characters', `${id}.json`)) as any[][];
			const faces = (def: any): string[] =>
				def.$ === 'case_selector'
					? [def.lower.label, def.upper.label]
					: [def.label, def.label];
			const generated = keyboardLayouts.layouts.characters[id].rows;
			source.forEach((row, r) =>
				row.forEach((key, c) => {
					const g = generated[r][c] as any;
					expect(faces(g), `${id}[${r}][${c}]`).toEqual(faces(key));
				})
			);
		}
	});

	it('emits exact text for multi-code-point keys (conjuncts, ZWJ)', () => {
		const rows = keyboardLayouts.layouts.characters.nepali_bakaman.rows;
		const key = (r: number, c: number) => rows[r][c] as any;
		expect(key(0, 1).lower.output).toBe('\u091C\u094D\u091E'); // ज्ञ
		expect(key(0, 1).upper.output).toBe('\u0936\u094D\u0930'); // श्र
		expect(key(0, 10).upper.output).toBe('\u0930\u094D\u200D'); // र्‍
	});

	it('NEVER emits U+25CC in any output, but keeps it on standalone matra labels', () => {
		let withCircleLabel = 0;
		let total = 0;
		for (const leaf of allLeaves()) {
			total++;
			if (leaf.output !== undefined) {
				expect(leaf.output.includes(DOTTED_CIRCLE), JSON.stringify(leaf)).toBe(false);
			}
			if (leaf.label?.includes(DOTTED_CIRCLE)) {
				withCircleLabel++;
				// Label is the dotted circle plus the combining mark that is actually inserted.
				expect(leaf.output, JSON.stringify(leaf)).toBeDefined();
				expect(leaf.label).toBe(DOTTED_CIRCLE + leaf.output);
				expect(/^\p{M}+$/u.test(leaf.output!), JSON.stringify(leaf)).toBe(true);
			}
		}
		expect(total).toBeGreaterThan(1000);
		expect(withCircleLabel).toBeGreaterThan(20);
		for (const c of keyboardLayouts.currencySets.nepalese_rupee.slots) {
			expect(c.output.includes(DOTTED_CIRCLE)).toBe(false);
		}
		// The raw JSON text of the generated file carries U+25CC only inside "label" values.
		const raw = fs.readFileSync(
			path.join(HERE, 'generated', 'layouts.json'),
			'utf8'
		);
		const outputs = [...raw.matchAll(/"output":"((?:[^"\\]|\\.)*)"/g)].map((m) => m[1]);
		expect(outputs.length).toBeGreaterThan(1000);
		for (const o of outputs) expect(o.includes(DOTTED_CIRCLE) || o.includes('\\u25cc')).toBe(false);
	});

	it('carries the joiner keys on exactly the four direct Devanagari layouts', () => {
		const joinerOf = (id: string) => {
			const mod = keyboardLayouts.layouts.charactersMod[keyboardLayouts.layouts.characters[id].modifier!];
			const row = mod.rows[1];
			return row.find(
				(k) => (k as any).$ === 'case_selector' && (k as any).lower?.output === '\u200D'
			) as any;
		};
		for (const id of [
			'nepali_bakaman',
			'nepali_bakaman_preeti',
			'nepali_alphabet',
			'nepali_unicode_phonetic'
		]) {
			const j = joinerOf(id);
			expect(j, id).toBeDefined();
			expect(j.lower.label).toBe('▸|◂');
			expect(j.lower.output).toBe('\u200D'); // ZWJ
			expect(j.upper.label).toBe('◂|▸');
			expect(j.upper.output).toBe('\u200C'); // ZWNJ
			expect(j.lower.popup.main.output).toBe('\u200C');
			expect(j.upper.popup.main.output).toBe('\u200D');
		}
		for (const id of ['nepali_romanized', 'qwerty']) {
			const mod = keyboardLayouts.layouts.charactersMod[keyboardLayouts.layouts.characters[id].modifier!];
			expect(
				mod.rows[1].some((k) => (k as any).$ === 'case_selector' && (k as any).lower?.output === '\u200D'),
				id
			).toBe(false);
		}
	});

	it('applies the danda / full stop rules per field type', () => {
		const bottom = (mod: string) => keyboardLayouts.layouts.charactersMod[mod].rows[1];
		// Traditional Bakaman: always ।
		const bakamanStop = bottom('nepali_bakaman')[4] as KeyLeaf;
		expect(bakamanStop.output).toBe('।');
		// Preeti Half-Shift: unshifted ।, shifted श्र; comma shifts to ?
		const preetiStop = bottom('nepali_bakaman_preeti')[4] as any;
		expect(preetiStop.$).toBe('case_selector');
		expect(preetiStop.lower.output).toBe('।');
		expect(preetiStop.upper.output).toBe('श्र');
		const preetiComma = bottom('nepali_bakaman_preeti')[1] as any;
		expect(preetiComma.default.lower.output).toBe(',');
		expect(preetiComma.default.upper.output).toBe('?');
		// Romanized: ।, but . in e-mail / URL / password; password long-presses to ।
		const rom = bottom('nepali_romanized')[4] as any;
		expect(rom.$).toBe('variation_selector');
		expect(rom.default.output).toBe('।');
		expect(rom.default.popup.main.output).toBe('.');
		for (const t of ['email', 'uri', 'password']) expect(rom[t].output).toBe('.');
		expect(rom.password.popup.main.output).toBe('।');
		// English: .
		expect((bottom('default')[4] as KeyLeaf).output).toBe('.');
		// Comma key: @ in e-mail, / in URL.
		const comma = bottom('nepali_bakaman')[1] as any;
		expect([comma.default.output, comma.email.output, comma.uri.output]).toEqual([',', '@', '/']);
	});

	it('resolves symbols, numbers and the Devanagari number row', () => {
		const L = keyboardLayouts.layouts;
		expect(L.symbols.nepali.rows[0].length).toBe(10);
		expect(L.symbols2.nepali.rows.length).toBe(3);
		expect(L.numeric.nepali.rows.map((r) => r.length)).toEqual([4, 4, 4, 4]);
		expect(L.numericAdvanced.nepali.rows.length).toBe(4);
		const numberRow = L.numericRow.devanagari.rows[0] as KeyLeaf[];
		expect(numberRow.map((k) => k.output).join('')).toBe('१२३४५६७८९०');
		expect(numberRow.map((k) => k.popup?.main?.output).join('')).toBe('1234567890');
		expect(L.numericRow.western_arabic.rows[0].length).toBe(10);
		expect(L.symbols.western.rows.length).toBeGreaterThan(0);
		// Currency: ₨ ₹ $ € £ ¥ for Nepali subtypes.
		expect(keyboardLayouts.currencySets.nepalese_rupee.slots.map((s) => s.output).join(' ')).toBe(
			'₨ ₹ $ € £ ¥'
		);
		for (const s of keyboardLayouts.subtypes.filter((s) => s.layout.startsWith('nepali_'))) {
			expect(s.currencySet).toBe('nepalese_rupee');
			expect(s.layoutMap.numericRow).toBe('devanagari');
			expect(s.layoutMap.symbols).toBe('nepali');
		}
		expect(keyboardLayouts.subtypes[3].layoutMap.symbols).toBe('western');
		expect(keyboardLayouts.keyCodes['-11']).toBe('SHIFT');
		expect(keyboardLayouts.keyCodes['-801']).toBe('CURRENCY_SLOT_1');
	});

	it('includes every popup map with the same key sets as the source', () => {
		const dir = path.join(IME, 'keyboard', 'org.florisboard.localization', 'popupMappings');
		for (const id of [
			'ne-bakaman',
			'ne-preeti',
			'ne-romanized',
			'ne-alphabet',
			'ne-unicode-phonetic',
			'en',
			'default'
		]) {
			const source = readJson(path.join(dir, `${id}.json`));
			const generated = keyboardLayouts.popupMappings[id];
			expect(Object.keys(generated).sort(), id).toEqual(Object.keys(source).sort());
			for (const group of Object.keys(source)) {
				expect(Object.keys(generated[group]!).sort(), `${id}/${group}`).toEqual(
					Object.keys(source[group]).sort()
				);
			}
		}
		const phonetic = keyboardLayouts.popupMappings['ne-unicode-phonetic'].all!;
		expect(phonetic['◌ौ'].main?.output).toBe('२');
		expect(phonetic['◌ा'].main?.output).toBe('आ');
	});
});

// ---- themes ----------------------------------------------------------------------------------

describe('generated themes', () => {
	const stylesheetDir = path.join(IME, 'theme', 'org.projectakshar.themes', 'stylesheets');

	it('has all 32 web-reproducible Akshar themes (14 mutual day/night pairs + 4 legacy)', () => {
		expect(keyboardThemes.themes.length).toBe(32);
		expect(new Set(keyboardThemes.themes.map((t) => t.id)).size).toBe(32);
		expect(keyboardThemes.themes.some((t) => t.id.includes('_my'))).toBe(false); // exclude Android dynamic color themes
		const byId = new Map(keyboardThemes.themes.map((t) => [t.id, t]));
		const pairedDays = keyboardThemes.themes.filter((t) => !t.isNight && t.counterpart);
		const pairedNights = keyboardThemes.themes.filter((t) => t.isNight && t.counterpart);
		const unpaired = keyboardThemes.themes.filter((t) => !t.counterpart);
		expect(pairedDays).toHaveLength(14);
		expect(pairedNights).toHaveLength(14);
		expect(unpaired).toHaveLength(4);

		for (const day of pairedDays) {
			const night = byId.get(day.counterpart!);
			expect(night, `${day.id} missing counterpart`).toBeDefined();
			expect(night!.isNight).toBe(true);
			expect(night!.counterpart).toBe(day.id);
			expect(day.name).toBeTruthy();
			expect(day.nameNe).toBeTruthy();
			expect(night!.name).toBe(day.name);
			expect(night!.nameNe).toBe(day.nameNe);
		}
		for (const legacy of unpaired) {
			expect(legacy.name).toBeNull();
			expect(legacy.nameNe).toBeNull();
		}
	});

	it('uses valid CSS colour values copied verbatim from the stylesheets', () => {
		for (const theme of keyboardThemes.themes) {
			const source = readJson(path.join(stylesheetDir, `${theme.id}.json`))['@defines'] as Record<
				string,
				string
			>;
			for (const [name, value] of Object.entries(theme.colors)) {
				expect(isCssColor(value), `${theme.id} ${name}=${value}`).toBe(true);
				expect(value, `${theme.id} ${name}`).toBe(source[name]);
			}
			for (const required of ['--primary', '--background', '--surface', '--on-surface', '--popup-surface']) {
				expect(theme.colors[required], `${theme.id} ${required}`).toBeDefined();
			}
		}
		const parchment = keyboardThemes.themes.find((t) => t.id === 'akshar_parchment_day')!;
		expect(parchment.colors['--background'].toLowerCase()).toBe('#f4e6d4');
		expect(parchment.colors['--primary'].toLowerCase()).toBe('#c8102e');
		const everest = keyboardThemes.themes.find((t) => t.id === 'akshar_everest_day')!;
		expect(everest.colors['--surface'].toLowerCase()).toBe('#ffffff9e'); // CSS order: alpha last
		for (const t of keyboardThemes.themes) {
			expect(t.rules.key?.['shadow-elevation'], `${t.id} 0dp key shadow`).toBe('0dp');
			expect(t.shapes['--shape'], `${t.id} 12dp letter shape`).toBe('rounded-corner(12dp, 12dp, 12dp, 12dp)');
			expect(t.shapes['--shape-variant'], `${t.id} 16dp variant shape`).toBe('rounded-corner(16dp, 16dp, 16dp, 16dp)');
			expect(t.shapes['--shape-large'], `${t.id} 28dp large shape`).toBe('rounded-corner(28dp, 28dp, 28dp, 28dp)');
			expect(t.shapes['--shape-full'], `${t.id} 50% pill shape`).toBe('rounded-corner(50%, 50%, 50%, 50%)');
			expect(t.colors['--secondary-container'], `${t.id} secondary-container`).toBeDefined();
			expect(t.colors['--tertiary-container'], `${t.id} tertiary-container`).toBeDefined();
		}
		for (const pic of keyboardThemes.themes.filter((t) => t.backgroundImage)) {
			expect(pic.colors['--panel-surface'], `${pic.id} opaque --panel-surface`).toMatch(/^#[0-9a-f]{6}$/i);
		}
	});

	it('ships all 22 theme pictures it references', () => {
		const pictures = keyboardThemes.themes.filter((t) => t.backgroundImage);
		expect(pictures.length).toBe(22);
		for (const t of pictures) {
			const file = path.join(WEB, 'static', t.backgroundImage!);
			expect(fs.existsSync(file), t.backgroundImage!).toBe(true);
			const source = path.join(
				IME,
				'theme',
				'org.projectakshar.themes',
				'images',
				path.basename(t.backgroundImage!)
			);
			expect(fs.readFileSync(file).equals(fs.readFileSync(source))).toBe(true);
		}
	});
});

// ---- stickers --------------------------------------------------------------------------------

/** Independent Android colour decoder used to cross-check the converter. */
function androidColor(value: string) {
	let h = value.slice(1).toLowerCase();
	if (h.length <= 4) h = [...h].map((c) => c + c).join('');
	const hasAlpha = h.length === 8;
	return {
		hex: '#' + (hasAlpha ? h.slice(2) : h),
		opacity: hasAlpha ? Math.round((parseInt(h.slice(0, 2), 16) / 255) * 1000) / 1000 : 1
	};
}

describe('generated stickers', () => {
	const drawables = path.join(ROOT, 'app', 'src', 'main', 'res', 'drawable');
	const sources = fs
		.readdirSync(drawables)
		.filter((f) => /^akshar_sticker_.*\.xml$/.test(f))
		.sort();
	const stickerDir = path.join(WEB, 'static', 'stickers');

	it('converts all 48 Android vector drawables to SVG files on disk', () => {
		expect(sources.length).toBe(48);
		for (const f of sources) {
			const id = f.replace(/^akshar_sticker_/, '').replace(/\.xml$/, '');
			expect(fs.existsSync(path.join(stickerDir, `${id}.svg`)), id).toBe(true);
		}
		const svgs = fs.readdirSync(stickerDir).filter((f) => f.endsWith('.svg'));
		expect(svgs.length).toBe(48);
	});

	it('parses cleanly, with no 8-digit alpha-first colours left over', () => {
		for (const f of fs.readdirSync(stickerDir).filter((f) => f.endsWith('.svg'))) {
			const xml = fs.readFileSync(path.join(stickerDir, f), 'utf8');
			assertWellFormedSvg(xml, f);
			expect(xml, f).toContain('xmlns="http://www.w3.org/2000/svg"');
			expect(xml, f).toMatch(/viewBox="0 0 \d+ \d+"/);
			expect(xml, f).not.toMatch(/android:/);
			expect(xml, f).not.toMatch(/#[0-9a-fA-F]{8}\b/); // raw #AARRGGBB (or #RRGGBBAA) artefacts
			expect(xml, f).not.toMatch(/#[0-9a-fA-F]{3,4}\b(?![0-9a-fA-F])/); // unexpanded shorthand
			for (const m of xml.matchAll(/\b(?:fill|stroke)="([^"]*)"/g)) {
				expect(m[1] === 'none' || /^#[0-9a-f]{6}$/.test(m[1]), `${f}: ${m[0]}`).toBe(true);
			}
			for (const m of xml.matchAll(/\b(?:fill|stroke)-opacity="([^"]*)"/g)) {
				const v = Number(m[1]);
				expect(v > 0 && v < 1, `${f}: ${m[0]}`).toBe(true);
			}
		}
	});

	it('converts every path with the right colour order (alpha is first in Android, last in CSS)', () => {
		let alphaPaths = 0;
		for (const f of sources) {
			const id = f.replace(/^akshar_sticker_/, '').replace(/\.xml$/, '');
			const xml = fs.readFileSync(path.join(drawables, f), 'utf8');
			const svg = fs.readFileSync(path.join(stickerDir, `${id}.svg`), 'utf8');
			const srcPaths = [...xml.matchAll(/<path\b([\s\S]*?)\/>/g)].map((m) => m[1]);
			const outPaths = [...svg.matchAll(/<path\b([^>]*)\/>/g)].map((m) => m[1]);
			expect(outPaths.length, id).toBe(srcPaths.length);
			const attr = (s: string, re: RegExp) => re.exec(s)?.[1];
			srcPaths.forEach((p, i) => {
				const o = outPaths[i];
				expect(attr(o, /\bd="([^"]*)"/), `${id}#${i} d`).toBe(attr(p, /android:pathData="([^"]*)"/));
				const fill = attr(p, /android:fillColor="([^"]*)"/);
				if (fill) {
					const c = androidColor(fill);
					expect(attr(o, /\bfill="([^"]*)"/), `${id}#${i} fill`).toBe(c.hex);
					const op = attr(o, /fill-opacity="([^"]*)"/);
					expect(op === undefined ? 1 : Number(op), `${id}#${i} fill-opacity`).toBeCloseTo(c.opacity, 3);
					if (c.opacity < 1) alphaPaths++;
				} else {
					expect(attr(o, /\bfill="([^"]*)"/), `${id}#${i} no fill`).toBe('none');
				}
				const stroke = attr(p, /android:strokeColor="([^"]*)"/);
				if (stroke) {
					const c = androidColor(stroke);
					expect(attr(o, /\bstroke="([^"]*)"/), `${id}#${i} stroke`).toBe(c.hex);
					const op = attr(o, /stroke-opacity="([^"]*)"/);
					expect(op === undefined ? 1 : Number(op), `${id}#${i} stroke-opacity`).toBeCloseTo(c.opacity, 3);
					expect(Number(attr(o, /stroke-width="([^"]*)"/)), `${id}#${i} width`).toBeCloseTo(
						Number(attr(p, /android:strokeWidth="([^"]*)"/)),
						3
					);
				} else {
					expect(o).not.toMatch(/\bstroke="/);
				}
			});
		}
		expect(alphaPaths).toBeGreaterThan(100); // the semi-transparent paths were really exercised
	});

	it('catalogs 36 curated stickers that reference every SVG exactly once', () => {
		const { stickers } = stickerCatalog;
		expect(stickers.length).toBe(36);
		expect(stickers.filter((s) => !s.altSvg).length).toBe(24);
		expect(stickers.filter((s) => s.altSvg).length).toBe(12);
		const refs = stickers.flatMap((s) => [s.svg, s.altSvg].filter(Boolean) as string[]);
		expect(new Set(refs).size).toBe(48);
		for (const ref of refs) expect(fs.existsSync(path.join(WEB, 'static', ref)), ref).toBe(true);
		expect(stickerCatalog.packs['akshar_momo_couple_v1'].loopSeconds).toBe(2.4);
		expect(stickerCatalog.license).toBe('Apache-2.0');
		expect(fs.readFileSync(path.join(stickerDir, 'LICENSE'), 'utf8')).toContain('Apache License');
		const styleIds = new Set(stickerCatalog.styles.map((s) => s.id));
		for (const s of stickers) expect(styleIds.has(s.style), s.id).toBe(true);
		for (const st of stickerCatalog.styles) {
			for (const c of [st.bgTop, st.bgBottom, st.border, st.text, st.subtitle]) {
				expect(c).toMatch(/^#[0-9a-f]{6}$/);
			}
		}
	});

	it('catalogs the 116 art-text stickers in their five groups', () => {
		expect(artTextCatalog.stickers.length).toBe(116);
		expect(new Set(artTextCatalog.stickers.map((s) => s.id)).size).toBe(116);
		const count = (c: string) => artTextCatalog.stickers.filter((s) => s.category === c).length;
		expect(['greetings', 'hype', 'reactions', 'banter', 'love_food'].map(count)).toEqual([
			20, 18, 30, 32, 16
		]);
		expect(artTextCatalog.palettes.length).toBe(10);
		expect(artTextCatalog.designs.length).toBe(6);
		expect(artTextCatalog.fonts.map((f) => f.id).sort()).toEqual(['kalam', 'rozha', 'yatra']);
		const palettes = new Set(artTextCatalog.palettes.map((p) => p.id));
		const designs = new Set(artTextCatalog.designs.map((d) => d.id));
		const fonts = new Set(artTextCatalog.fonts.map((f) => f.id));
		for (const s of artTextCatalog.stickers) {
			expect(palettes.has(s.palette) && designs.has(s.design) && fonts.has(s.font), s.id).toBe(true);
			expect(s.text.length).toBeGreaterThan(0);
		}
		expect(artTextCatalog.stickers[0]).toMatchObject({ id: 'art_namaste', text: 'नमस्ते!', tiltDeg: -3 });
	});
});

// ---- emoji, brand, bundle hygiene, idempotency -----------------------------------------------

describe('emoji catalog and brand assets', () => {
	const catalogPath = path.join(WEB, 'static', 'keyboard', 'emoji-catalog.json');

	it('exports nine emoji groups and Nepali search terms as a lazy static file', () => {
		const catalog = readJson(catalogPath) as EmojiCatalog;
		expect(catalog.groups.length).toBe(9);
		expect(catalog.counts.baseEmoji).toBe(catalog.groups.reduce((n, g) => n + g.emojis.length, 0));
		expect(catalog.counts.nepaliEntries).toBe(267);
		expect(catalog.counts.nepaliUnmatched).toEqual([]);
		expect(Object.keys(catalog.nepali).length).toBe(267);
		const smile = catalog.nepali['😀'];
		expect(smile[0]).toBe('हँसिलो अनुहार');
		expect(smile[2].split('|')).toContain('khusi');
		expect(catalog.groups[0].emojis[0][0]).toBe('😀');
		expect(catalog.license).toBe('Unicode-3.0');
		const bases = new Set(catalog.groups.flatMap((g) => g.emojis.map((e) => e[0])));
		for (const emoji of Object.keys(catalog.nepali)) expect(bases.has(emoji), emoji).toBe(true);
	});

	it('is not imported into the JS bundle', () => {
		const data = fs.readFileSync(path.join(HERE, 'data.ts'), 'utf8');
		const imports = [...data.matchAll(/^import .* from '([^']+)'/gm)].map((m) => m[1]);
		expect(imports.some((i) => i.includes('emoji-catalog'))).toBe(false);
		expect(fs.existsSync(catalogPath)).toBe(true);
	});

	it('copies the official brand mark and builds a text-free vector favicon', () => {
		const brand = path.join(WEB, 'static', 'brand');
		expect(fs.readFileSync(path.join(brand, 'akshar-logo.svg'), 'utf8')).toBe(
			fs.readFileSync(path.join(ROOT, '.github', 'akshar-logo.svg'), 'utf8')
		);
		const og = fs.readFileSync(path.join(brand, 'og-image.png'));
		expect(og.equals(fs.readFileSync(path.join(ROOT, '.github', 'social-preview.png')))).toBe(true);
		expect(og.subarray(1, 4).toString('latin1')).toBe('PNG');
		const favicon = fs.readFileSync(path.join(WEB, 'static', 'favicon.svg'), 'utf8');
		assertWellFormedSvg(favicon, 'favicon.svg');
		expect(favicon).not.toMatch(/<text\b/);
		expect(favicon).toMatch(/<path\b/);
		expect(favicon).toContain('#C8102E');
	});

	it('keeps the existing screenshot assets in place', () => {
		const dir = path.join(WEB, 'static', 'screenshots');
		expect(fs.readdirSync(dir).length).toBeGreaterThanOrEqual(9);
	});
});

describe('generator idempotency', () => {
	it('`--check` reports no stale generated file (a second run would change nothing)', () => {
		const script = path.join(ROOT, 'scripts', 'web', 'sync-keyboard-assets.mjs');
		const out = execFileSync(process.execPath, [script, '--check'], { encoding: 'utf8' });
		expect(out).toMatch(/ 0 stale/);
	});
});
