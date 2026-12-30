#!/usr/bin/env node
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
 * Project Akshar - keyboard asset pipeline for the website.
 *
 * Extracts the authentic Android keyboard assets straight from this repository into `website/`
 * so that layouts, popups, themes, stickers and emoji metadata are NEVER copied by hand.
 *
 *   node scripts/web/sync-keyboard-assets.mjs          # (re)generate everything
 *   node scripts/web/sync-keyboard-assets.mjs --check  # exit 1 if any generated file is stale
 *
 * Properties: zero dependencies (Node >= 18 built-ins only), zero network access, deterministic
 * (no timestamps, stable key order, sorted directory listings) and idempotent (a file is only
 * written when its bytes change, so a second run reports "0 changed").
 *
 * Outputs (all under website/):
 *   src/lib/keyboard/generated/layouts.json          6 subtypes, layouts, mods, popups, currency sets
 *   src/lib/keyboard/generated/themes.json           32 Akshar themes (14 day/night pairs + 4 legacy)
 *   src/lib/keyboard/generated/stickers.json         36 curated stickers (24 characters + 12 Momo Couple)
 *   src/lib/keyboard/generated/art-text-stickers.json 116 art-text stickers + fonts/palettes/designs
 *   src/lib/keyboard/generated/manifest.json         source hashes + output sizes
 *   static/keyboard/emoji-catalog.json               lazy-loadable emoji groups + Nepali search terms
 *   static/keyboard/themes/*.png                     20 theme background pictures
 *   static/stickers/*.svg                            48 Android VectorDrawables converted to SVG
 *   static/brand/akshar-logo.svg, og-image.png       official brand mark + social preview
 *   static/favicon.svg                               pure-vector favicon derived from the logo
 *   static/{keyboard,stickers}/NOTICE.txt, LICENSE*  licence notices
 */

import { createHash } from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import zlib from 'node:zlib';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '..', '..');
const WEB = path.join(ROOT, 'website');
const CHECK_ONLY = process.argv.includes('--check');

const APP = path.join(ROOT, 'app', 'src', 'main');
const IME = path.join(APP, 'assets', 'ime');
const LAYOUT_EXT = path.join(IME, 'keyboard', 'org.florisboard.layouts');
const POPUP_DIR = path.join(IME, 'keyboard', 'org.florisboard.localization', 'popupMappings');
const CURRENCY_EXT = path.join(IME, 'keyboard', 'org.florisboard.currencysets', 'extension.json');
const THEME_DIR = path.join(IME, 'theme', 'org.projectakshar.themes');
const KT = path.join(APP, 'kotlin', 'dev', 'patrickgold', 'florisboard', 'ime');

const OUT_GEN = path.join(WEB, 'src', 'lib', 'keyboard', 'generated');
const OUT_STATIC = path.join(WEB, 'static');

const GENERATOR = 'scripts/web/sync-keyboard-assets.mjs';
const FORBIDDEN_DOTTED_CIRCLE = '\u25CC';

// ---------------------------------------------------------------------------------------------
// Tiny IO helpers (idempotent writes, change tracking)
// ---------------------------------------------------------------------------------------------

/** @type {{path: string, bytes: number, gzip: number, changed: boolean, kind: string}[]} */
const outputs = [];
/** @type {Map<string, string>} repo-relative source path -> sha256 */
const sources = new Map();
/** @type {Set<string>} absolute paths of every generated file (for stale-file cleanup) */
const generatedPaths = new Set();

const rel = (abs) => path.relative(ROOT, abs).split(path.sep).join('/');
const sha256 = (buf) => createHash('sha256').update(buf).digest('hex');

function readSource(abs, encoding = 'utf8') {
	const buf = fs.readFileSync(abs);
	sources.set(rel(abs), sha256(buf));
	return encoding ? buf.toString(encoding) : buf;
}

function readJson(abs) {
	return JSON.parse(readSource(abs));
}

function writeIfChanged(abs, data, kind) {
	const buf = Buffer.isBuffer(data) ? data : Buffer.from(data, 'utf8');
	generatedPaths.add(abs);
	let changed = true;
	if (fs.existsSync(abs)) {
		changed = !fs.readFileSync(abs).equals(buf);
	}
	if (changed && !CHECK_ONLY) {
		fs.mkdirSync(path.dirname(abs), { recursive: true });
		fs.writeFileSync(abs, buf);
	}
	outputs.push({
		path: rel(abs),
		bytes: buf.length,
		gzip: zlib.gzipSync(buf, { level: 9 }).length,
		changed,
		kind
	});
}

const writeJson = (abs, value, kind = 'json') =>
	writeIfChanged(abs, JSON.stringify(value) + '\n', kind);

/** Remove files in `dir` matching `ext` that this run did not generate (keeps the tree in sync). */
function pruneStale(dir, ext) {
	if (!fs.existsSync(dir)) return;
	for (const name of fs.readdirSync(dir).sort()) {
		const abs = path.join(dir, name);
		if (name.endsWith(ext) && !generatedPaths.has(abs)) {
			outputs.push({ path: rel(abs), bytes: 0, gzip: 0, changed: true, kind: 'stale-removed' });
			if (!CHECK_ONLY) fs.rmSync(abs);
		}
	}
}

function fail(message) {
	throw new Error(`[sync-keyboard-assets] ${message}`);
}

function assert(cond, message) {
	if (!cond) fail(message);
}

// ---------------------------------------------------------------------------------------------
// Kotlin source helpers (the app's .kt files are the single source of truth for names/labels)
// ---------------------------------------------------------------------------------------------

function unescapeKotlin(s) {
	return s.replace(/\\(u[0-9a-fA-F]{4}|.)/g, (_, c) => {
		if (c[0] === 'u' && c.length === 5) return String.fromCharCode(parseInt(c.slice(1), 16));
		return { n: '\n', t: '\t', r: '\r', b: '\b', '"': '"', "'": "'", '\\': '\\', $: '$' }[c] ?? c;
	});
}

/** Parse `const val NAME = "..."` string constants of a Kotlin object (with $NAME interpolation). */
function parseStringConsts(src) {
	const consts = new Map();
	const re = /const val (\w+) = "((?:[^"\\]|\\.)*)"/g;
	for (let m; (m = re.exec(src)); ) {
		const raw = m[2].replace(/\$\{(\w+)\}|\$(\w+)/g, (_, a, b) => consts.get(a ?? b) ?? '');
		consts.set(m[1], unescapeKotlin(raw));
	}
	return consts;
}

/** Return the text of `fun <name>(...) { ... }` (brace balanced), or '' when absent. */
function functionBody(src, name) {
	const start = src.search(new RegExp(`fun ${name}\\(`));
	if (start < 0) return '';
	const open = src.indexOf('{', src.indexOf(')', start));
	let depth = 0;
	for (let i = open; i < src.length; i++) {
		if (src[i] === '{') depth++;
		else if (src[i] === '}' && --depth === 0) return src.slice(open + 1, i);
	}
	return '';
}

/** Return the body of `enum class Name(...) { ... }` up to the closing brace at column 0. */
function enumBody(src, name) {
	const start = src.search(new RegExp(`enum class ${name}\\b`));
	assert(start >= 0, `enum ${name} not found`);
	const end = src.indexOf('\n}', start);
	return src.slice(start, end);
}

/** Kotlin string-interpolating resolver: "$FLAG_NEPAL नेपाली" -> real string. */
function interpolate(raw, consts) {
	const out = raw.replace(/\$\{(\w+)\}|\$(\w+)/g, (_, a, b) => {
		const v = consts.get(a ?? b);
		assert(v !== undefined, `unknown Kotlin constant in string: ${a ?? b}`);
		return v;
	});
	return unescapeKotlin(out);
}

const argbToCss = (argb) => {
	const v = argb.replace(/^0x/i, '').replace(/\.toInt\(\)$/, '');
	assert(/^[0-9a-fA-F]{8}$/.test(v), `bad ARGB int ${argb}`);
	return androidColorToCss(`#${v}`);
};

// ---------------------------------------------------------------------------------------------
// Android colour handling (the part that is easy to get wrong: ARGB vs CSS RGBA)
// ---------------------------------------------------------------------------------------------

/**
 * Convert an Android colour (`#RGB`, `#ARGB`, `#RRGGBB`, `#AARRGGBB` - ALPHA FIRST) to CSS.
 * @returns {{hex: string, opacity: number}} hex is `#rrggbb`, opacity in [0, 1].
 */
function parseAndroidColor(value) {
	const m = /^#([0-9a-fA-F]+)$/.exec(value.trim());
	assert(m, `unsupported Android colour: ${value}`);
	let h = m[1].toLowerCase();
	if (h.length === 3 || h.length === 4) h = [...h].map((c) => c + c).join('');
	assert(h.length === 6 || h.length === 8, `unsupported Android colour length: ${value}`);
	const hasAlpha = h.length === 8;
	const a = hasAlpha ? parseInt(h.slice(0, 2), 16) : 255;
	const rgb = hasAlpha ? h.slice(2) : h;
	return { hex: `#${rgb}`, opacity: Math.round((a / 255) * 1000) / 1000 };
}

function androidColorToCss(value) {
	const { hex, opacity } = parseAndroidColor(value);
	if (opacity >= 1) return hex;
	// CSS Color 4 `#RRGGBBAA`: alpha goes LAST, unlike Android.
	return hex + Math.round(opacity * 255).toString(16).padStart(2, '0');
}

const fmtNum = (n) => String(Math.round(n * 1000) / 1000);

// ---------------------------------------------------------------------------------------------
// 1. Layouts & popups
// ---------------------------------------------------------------------------------------------

function parseKeyCodes() {
	const src = readSource(path.join(KT, 'text', 'key', 'KeyCode.kt'));
	/** @type {Record<number, string>} */
	const byCode = {};
	const re = /const val (\w+)\s*=\s*(-?\d+)/g;
	for (let m; (m = re.exec(src)); ) {
		const code = Number(m[2]);
		if (code <= 0 && byCode[code] === undefined) byCode[code] = m[1];
	}
	return byCode;
}

const usedKeyCodes = new Set();

/**
 * Normalise one Android key definition. Selectors are kept (the web keyboard resolves them from
 * Shift / field type), except layout_direction_selector which is resolved to LTR (all six Akshar
 * subtypes are LTR).
 */
function normalizeKey(def, keyCodes) {
	assert(def && typeof def === 'object', 'key definition must be an object');
	switch (def.$) {
		case 'layout_direction_selector':
			return normalizeKey(def.ltr, keyCodes);
		case 'case_selector':
		case 'variation_selector':
		case 'shift_state_selector': {
			const out = { $: def.$ };
			for (const [name, child] of Object.entries(def)) {
				if (name === '$') continue;
				out[name] = normalizeKey(child, keyCodes);
			}
			return out;
		}
		default:
			break;
	}
	const known = new Set(['$', 'code', 'label', 'codePoints', 'type', 'groupId', 'popup']);
	for (const k of Object.keys(def)) assert(known.has(k), `unexpected key field "${k}"`);
	assert(
		def.$ === undefined || def.$ === 'auto_text_key' || def.$ === 'multi_text_key',
		`unexpected key kind ${def.$}`
	);
	const key = {};
	const hasCodePoints = Array.isArray(def.codePoints);
	if (!hasCodePoints && def.code !== undefined) key.code = def.code;
	if (def.label !== undefined) key.label = def.label;
	if (hasCodePoints) {
		key.output = String.fromCodePoint(...def.codePoints);
	} else if (def.code > 0) {
		key.output = String.fromCodePoint(def.code);
	} else if (def.code < 0) {
		const action = keyCodes[def.code];
		assert(action, `unknown special key code ${def.code}`);
		key.action = action;
		usedKeyCodes.add(def.code);
		const slot = /^CURRENCY_SLOT_(\d)$/.exec(action);
		if (slot) key.currencySlot = Number(slot[1]);
	}
	if (def.type !== undefined) key.type = def.type;
	if (def.groupId !== undefined) key.groupId = def.groupId;
	if (def.popup) {
		const popup = {};
		if (def.popup.main) popup.main = normalizeKey(def.popup.main, keyCodes);
		if (def.popup.relevant) popup.relevant = def.popup.relevant.map((k) => normalizeKey(k, keyCodes));
		for (const k of Object.keys(def.popup)) assert(k === 'main' || k === 'relevant', `popup field ${k}`);
		key.popup = popup;
	}
	// The dotted circle is a keycap illustration only; it must never reach the text field.
	assert(
		key.output === undefined || !key.output.includes(FORBIDDEN_DOTTED_CIRCLE),
		`U+25CC leaked into output of key ${JSON.stringify(def)}`
	);
	return key;
}

const normalizeRows = (rows, keyCodes) => rows.map((row) => row.map((k) => normalizeKey(k, keyCodes)));

function parseSubtypes() {
	const src = readSource(path.join(KT, 'core', 'AksharDefaultSubtypes.kt'));
	const subtypeSrc = readSource(path.join(KT, 'core', 'Subtype.kt'));
	const display = readSource(path.join(KT, 'core', 'AksharSubtypeDisplay.kt'));

	// Layout defaults from Subtype.kt (used when a subtype only sets `characters`).
	const defaults = {};
	for (const m of subtypeSrc.matchAll(/private val (\w+)_DEFAULT =\s+extCoreLayout\("([^"]+)"\)/g)) {
		defaults[m[1].toLowerCase()] = m[2];
	}
	const typeKey = {
		characters: 'characters',
		symbols: 'symbols',
		symbols2: 'symbols2',
		numeric: 'numeric',
		numeric_advanced: 'numericAdvanced',
		numeric_row: 'numericRow'
	};
	const layoutDefaults = {};
	for (const [k, v] of Object.entries(typeKey)) {
		assert(defaults[k], `missing default layout for ${k}`);
		layoutDefaults[v] = defaults[k];
	}

	const locales = {};
	for (const m of src.matchAll(/private val (LOCALE_\w+) = FlorisLocale\.from\("(\w+)", "(\w+)"\)/g)) {
		locales[m[1]] = `${m[2]}-${m[3]}`;
	}

	// Display constants and per-function when-maps.
	const consts = parseStringConsts(display);
	const whenPairs = (fnName, { resolveIdentifiers = false } = {}) => {
		const body = functionBody(display, fnName);
		const map = {};
		for (const m of body.matchAll(/"(\w+)"\s*->\s*(?:"((?:[^"\\]|\\.)*)"|([A-Z_]+)\b|(\d+))/g)) {
			if (m[2] !== undefined) map[m[1]] = interpolate(m[2], consts);
			else if (m[3] !== undefined && resolveIdentifiers && consts.has(m[3])) map[m[1]] = consts.get(m[3]);
			else if (m[4] !== undefined) map[m[1]] = Number(m[4]);
		}
		return map;
	};
	const flagBadge = whenPairs('flagBadge', { resolveIdentifiers: true });
	const pickerName = whenPairs('pickerDisplayName');
	const accessibility = whenPairs('accessibilityLabel');
	const subtitle = whenPairs('presetPickerSubtitle');
	const sortPriority = whenPairs('presetSortPriority');
	const spaceLabels = {};
	{
		const body = functionBody(display, 'spaceBarLabel');
		for (const m of body.matchAll(
			/"(\w+)"\s*->\s*(?:"((?:[^"\\]|\\.)*)"|when\s*\([^)]*\)\s*\{\s*DisplayLanguageNamesIn\.NATIVE_LOCALE\s*->\s*"((?:[^"\\]|\\.)*)"\s*DisplayLanguageNamesIn\.SYSTEM_LOCALE\s*->\s*"((?:[^"\\]|\\.)*)")/g
		)) {
			spaceLabels[m[1]] =
				m[2] !== undefined
					? { native: unescapeKotlin(m[2]), system: unescapeKotlin(m[2]) }
					: { native: unescapeKotlin(m[3]), system: unescapeKotlin(m[4]) };
		}
	}

	const listIds = (name) => {
		const m = new RegExp(`val ${name}: List<Subtype> = listOf\\(([^)]*)\\)`).exec(src);
		assert(m, `list ${name} not found in AksharDefaultSubtypes.kt`);
		return m[1].split(',').map((s) => s.trim()).filter(Boolean);
	};
	const defaultVals = listIds('ALL');
	const presetVals = listIds('ALL_KNOWN_PRESETS');

	const blocks = [...src.matchAll(/val (\w+) = Subtype\(([\s\S]*?)\n    \)\n/g)];
	assert(blocks.length === 6, `expected 6 subtype blocks, found ${blocks.length}`);

	const subtypes = blocks.map(([, valName, body]) => {
		const pick = (re, label) => {
			const m = re.exec(body);
			assert(m, `${valName}: missing ${label}`);
			return m[1];
		};
		const layoutMap = { ...layoutDefaults };
		for (const [kt, json] of [
			['characters', 'characters'],
			['symbols', 'symbols'],
			['symbols2', 'symbols2'],
			['numeric', 'numeric'],
			['numericAdvanced', 'numericAdvanced'],
			['numericRow', 'numericRow']
		]) {
			const m = new RegExp(`\\b${kt} = extCoreLayout\\("([^"]+)"\\)`).exec(body);
			if (m) layoutMap[json] = m[1];
		}
		const layoutId = layoutMap.characters;
		const primary = locales[pick(/primaryLocale = (LOCALE_\w+)/, 'primaryLocale')];
		const secondary = [...(/secondaryLocales = listOf\(([^)]*)\)/.exec(body)?.[1] ?? '').matchAll(/LOCALE_\w+/g)].map(
			(m) => locales[m[0]]
		);
		const isNepali = layoutId.startsWith('nepali_');
		const badge = flagBadge[layoutId] ?? (primary === 'en-US' ? consts.get('FLAG_US') : consts.get('FLAG_NEPAL'));
		const generic = !(layoutId in pickerName);
		return {
			id: Number(pick(/\bid = (\d+)L/, 'id')),
			layout: layoutId,
			locale: primary,
			secondaryLocales: secondary,
			composer: pick(/composer = extCoreComposer\("([^"]+)"\)/, 'composer'),
			currencySet: pick(/currencySet = extCoreCurrencySet\("([^"]+)"\)/, 'currencySet'),
			popupMapping: pick(/popupMapping = extCorePopupMapping\("([^"]+)"\)/, 'popupMapping'),
			// NLP provider that the Android app wires to this subtype (informational for the engine).
			nlpProvider: pick(/suggestion = (\w+)\.ProviderId/, 'suggestion provider'),
			defaultEnabled: defaultVals.includes(valName),
			defaultOrder: defaultVals.includes(valName) ? defaultVals.indexOf(valName) : null,
			presetOrder: presetVals.indexOf(valName),
			sortPriority: sortPriority[layoutId] ?? null,
			badge,
			// Generic (non-Nepali) subtypes use the runtime locale display name in the app.
			pickerName: generic ? `${badge} English (United States)` : pickerName[layoutId],
			pickerNameIsDerived: generic,
			accessibilityLabel: generic ? 'English (United States)' : accessibility[layoutId],
			subtitle: subtitle[layoutId] ?? null,
			spaceBarLabel: spaceLabels[layoutId] ?? null,
			spaceWatermark: isNepali
				? consts.get('SPACE_WATERMARK_NEPALI')
				: consts.get('SPACE_WATERMARK_LATIN'),
			layoutMap
		};
	});
	subtypes.sort((a, b) => a.id - b.id);
	assert(subtypes.map((s) => s.id).join() === '1,2,3,4,5,6', 'subtype ids must be 1..6');
	for (const s of subtypes) {
		assert(s.pickerName && s.accessibilityLabel, `${s.layout}: missing picker/accessibility label`);
	}
	return subtypes;
}

function buildLayouts() {
	const keyCodes = parseKeyCodes();
	const extension = readJson(path.join(LAYOUT_EXT, 'extension.json'));
	const meta = (type, id) => {
		const m = extension.layouts[type]?.find((l) => l.id === id);
		assert(m, `layout ${type}/${id} missing from extension.json`);
		return m;
	};
	const subtypes = parseSubtypes();

	const wanted = {};
	for (const s of subtypes) {
		for (const [type, id] of Object.entries(s.layoutMap)) (wanted[type] ??= new Set()).add(id);
	}

	const layouts = {};
	const loadLayout = (type, id) => {
		const file = path.join(LAYOUT_EXT, 'layouts', type, `${id}.json`);
		return normalizeRows(readJson(file), keyCodes);
	};

	const modsNeeded = { charactersMod: new Set(), symbolsMod: new Set(['default']), symbols2Mod: new Set(['default']) };
	for (const type of Object.keys(wanted).sort()) {
		layouts[type] = {};
		for (const id of [...wanted[type]].sort()) {
			const m = meta(type, id);
			const entry = { label: m.label ?? id };
			if (m.direction) entry.direction = m.direction;
			if (type === 'characters') {
				const modId = m.modifier ? m.modifier.split(':')[1] : 'default';
				entry.modifier = modId;
				modsNeeded.charactersMod.add(modId);
			}
			entry.rows = loadLayout(type, id);
			layouts[type][id] = entry;
		}
	}
	for (const type of Object.keys(modsNeeded).sort()) {
		layouts[type] = {};
		for (const id of [...modsNeeded[type]].sort()) layouts[type][id] = { rows: loadLayout(type, id) };
	}

	// Popup mappings
	const popupIds = [...new Set(subtypes.map((s) => s.popupMapping))].sort();
	const popupMappings = {};
	for (const id of [...popupIds, 'default']) {
		const raw = readJson(path.join(POPUP_DIR, `${id}.json`));
		const mapping = {};
		for (const group of Object.keys(raw).sort()) {
			mapping[group] = {};
			for (const keyLabel of Object.keys(raw[group])) {
				const e = raw[group][keyLabel];
				const out = {};
				if (e.main) out.main = normalizeKey(e.main, keyCodes);
				if (e.relevant) out.relevant = e.relevant.map((k) => normalizeKey(k, keyCodes));
				mapping[group][keyLabel] = out;
			}
		}
		popupMappings[id] = mapping;
	}

	// Currency sets
	const currencyExt = readJson(CURRENCY_EXT);
	const currencySets = {};
	for (const id of [...new Set(subtypes.map((s) => s.currencySet))].sort()) {
		const set = currencyExt.currencySets.find((c) => c.id === id);
		assert(set && set.slots.length === 6, `currency set ${id} must have 6 slots`);
		currencySets[id] = {
			label: set.label,
			slots: set.slots.map((s) => ({ code: s.code, label: s.label, output: String.fromCodePoint(s.code) }))
		};
	}
	assert(
		currencySets.nepalese_rupee.slots.map((s) => s.output).join(' ') === '₨ ₹ $ € £ ¥',
		'Nepalese rupee currency set drifted from ₨ ₹ $ € £ ¥'
	);

	return {
		schema: 1,
		generator: GENERATOR,
		license: 'Apache-2.0',
		notes: {
			merge:
				'LayoutManager.mergeLayouts: optional number row first; last character row is spliced into the modifier row between the first (shift) and last (delete) key; the bottom row is appended. A layout\'s own `modifier` overrides `default`.',
			dottedCircle:
				'`label` of a standalone matra carries U+25CC for the keycap only; `output` never contains it.',
			selectors:
				'case_selector = [lower, upper] (Shift); variation_selector = field type (default/email/uri/password); shift_state_selector = [default, shiftedManual]. layout_direction_selector is resolved to LTR.',
			specialKeys: 'Keys with a negative code have `action` (KeyCode.kt name) and no `output`.'
		},
		keyCodes: Object.fromEntries(
			[...usedKeyCodes].sort((a, b) => b - a).map((c) => [String(c), keyCodes[c]])
		),
		currencySets,
		subtypes,
		layouts,
		popupMappings
	};
}

// ---------------------------------------------------------------------------------------------
// 2. Themes
// ---------------------------------------------------------------------------------------------

function buildThemes() {
	const ext = readJson(path.join(THEME_DIR, 'extension.json'));
	const imagesDir = path.join(THEME_DIR, 'images');
	const picked = /^(window$|key|smartbar$|smartbar-candidate-word|smartbar-shared-actions-toggle|smartbar-extended-actions-toggle|smartbar-action-key|media-emoji-key)/;
	const themes = ext.themes.map((t) => {
		const sheet = readJson(path.join(THEME_DIR, 'stylesheets', `${t.id}.json`));
		const vars = sheet['@defines'];
		assert(vars, `${t.id}: no @defines`);
		const rules = {};
		for (const [selector, style] of Object.entries(sheet)) {
			if (selector.startsWith('$') || selector === '@defines') continue;
			if (picked.test(selector)) rules[selector] = style;
		}
		const bg = sheet.window?.['background-image'];
		let backgroundImage = null;
		if (bg) {
			const m = /uri\(`flex:\/images\/([\w.-]+\.png)`\)/.exec(bg);
			assert(m, `${t.id}: unrecognised background image ${bg}`);
			backgroundImage = `/keyboard/themes/${m[1]}`;
		}
		const group = backgroundImage
			? 'picture'
			: /^akshar_(day|night|pure_night)/.test(t.id)
				? 'classic'
				: 'plain';
		const colors = {};
		for (const [name, value] of Object.entries(vars)) {
			if (!name.startsWith('--shape')) colors[name] = value;
		}
		return {
			id: t.id,
			label: t.label,
			isNight: t.isNight,
			counterpart: t.counterpart ?? null,
			name: t.name ?? null,
			nameNe: t.nameNe ?? null,
			group,
			borderless: t.id.endsWith('_borderless'),
			backgroundImage,
			contentScale: sheet.window?.['content-scale'] ?? null,
			colors,
			shapes: Object.fromEntries(Object.entries(vars).filter(([n]) => n.startsWith('--shape'))),
			rules
		};
	});
	assert(themes.length === 32, `expected 32 themes, found ${themes.length}`);
	const byId = new Map(themes.map((t) => [t.id, t]));
	const pairedDays = themes.filter((t) => t.counterpart && !t.isNight);
	assert(pairedDays.length === 14, `expected 14 paired day themes, found ${pairedDays.length}`);
	for (const day of pairedDays) {
		const night = byId.get(day.counterpart);
		assert(night && night.isNight && night.counterpart === day.id, `${day.id}: invalid counterpart ${day.counterpart}`);
		assert(day.name && day.name === night.name, `${day.id}: mismatched pair name`);
		assert(day.nameNe && day.nameNe === night.nameNe, `${day.id}: mismatched pair nameNe`);
	}

	const images = fs.existsSync(imagesDir) ? fs.readdirSync(imagesDir).filter((f) => f.endsWith('.png')).sort() : [];
	assert(images.length === 20, `expected 20 theme pictures, found ${images.length}`);
	for (const name of images) {
		writeIfChanged(
			path.join(OUT_STATIC, 'keyboard', 'themes', name),
			readSource(path.join(imagesDir, name), null),
			'theme-image'
		);
	}
	pruneStale(path.join(OUT_STATIC, 'keyboard', 'themes'), '.png');
	for (const t of themes) {
		if (t.backgroundImage) {
			assert(images.includes(path.basename(t.backgroundImage)), `${t.id}: picture missing`);
		}
	}
	return {
		schema: 1,
		generator: GENERATOR,
		license: ext.meta.license,
		source: 'app/src/main/assets/ime/theme/org.projectakshar.themes',
		note:
			'Colour values are exactly as shipped (CSS order, #RRGGBBAA). Dynamic color themes (org.projectakshar.themes.my) are Android wallpaper-driven and are excluded. `rules` keep Snygg units (dp/sp) and var(--x) references.',
		themes
	};
}

// ---------------------------------------------------------------------------------------------
// 3. Stickers (Android VectorDrawable -> SVG) and the art-text catalog
// ---------------------------------------------------------------------------------------------

const escAttr = (s) => s.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;');

function vectorDrawableToSvg(xml, name) {
	const vector = /<vector\b([^>]*)>/.exec(xml);
	assert(vector, `${name}: no <vector>`);
	const attrs = Object.fromEntries([...vector[1].matchAll(/android:(\w+)="([^"]*)"/g)].map((m) => [m[1], m[2]]));
	const num = (v) => {
		const n = parseFloat(v);
		assert(Number.isFinite(n), `${name}: bad number ${v}`);
		return n;
	};
	const vw = num(attrs.viewportWidth);
	const vh = num(attrs.viewportHeight);
	const w = num(attrs.width);
	const h = num(attrs.height);
	assert(!/<group\b|<clip-path\b|<gradient\b|<aapt/.test(xml), `${name}: unsupported VectorDrawable element`);

	const lines = [];
	const pathRe = /<path\b([\s\S]*?)\/>/g;
	let count = 0;
	for (let m; (m = pathRe.exec(xml)); ) {
		const pa = Object.fromEntries([...m[1].matchAll(/android:(\w+)="([^"]*)"/g)].map((x) => [x[1], x[2]]));
		const known = new Set(['fillColor', 'strokeColor', 'strokeWidth', 'strokeLineCap', 'strokeLineJoin', 'pathData']);
		for (const k of Object.keys(pa)) assert(known.has(k), `${name}: unsupported path attribute ${k}`);
		assert(pa.pathData, `${name}: path without pathData`);
		const out = [`d="${escAttr(pa.pathData)}"`];
		if (pa.fillColor) {
			const c = parseAndroidColor(pa.fillColor);
			out.push(`fill="${c.hex}"`);
			if (c.opacity < 1) out.push(`fill-opacity="${fmtNum(c.opacity)}"`);
		} else {
			out.push('fill="none"'); // Android: no fillColor means no fill; SVG would default to black.
		}
		if (pa.strokeColor) {
			const c = parseAndroidColor(pa.strokeColor);
			out.push(`stroke="${c.hex}"`);
			if (c.opacity < 1) out.push(`stroke-opacity="${fmtNum(c.opacity)}"`);
			if (pa.strokeWidth) out.push(`stroke-width="${fmtNum(num(pa.strokeWidth))}"`);
			if (pa.strokeLineCap) out.push(`stroke-linecap="${pa.strokeLineCap}"`);
			if (pa.strokeLineJoin) out.push(`stroke-linejoin="${pa.strokeLineJoin}"`);
		}
		lines.push(`<path ${out.join(' ')}/>`);
		count++;
	}
	assert(count > 0, `${name}: no paths`);
	const expected = (xml.match(/<path\b/g) ?? []).length;
	assert(expected === count, `${name}: parsed ${count} of ${expected} paths`);
	return {
		count,
		svg:
			`<?xml version="1.0" encoding="UTF-8"?>\n` +
			`<!-- Apache-2.0 - The Akshar Contributors. Generated from ${name}.xml by ${GENERATOR}; do not edit. -->\n` +
			`<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${fmtNum(vw)} ${fmtNum(vh)}" width="${fmtNum(w)}" height="${fmtNum(h)}">\n` +
			lines.join('\n') +
			`\n</svg>\n`
	};
}

function parseEnumEntries(src, enumName, re) {
	return [...enumBody(src, enumName).matchAll(re)];
}

function buildStickers() {
	const drawDir = path.join(APP, 'res', 'drawable');
	const files = fs.readdirSync(drawDir).filter((f) => /^akshar_sticker_.*\.xml$/.test(f)).sort();
	assert(files.length === 48, `expected 48 sticker drawables, found ${files.length}`);
	const svgFiles = [];
	for (const f of files) {
		const id = f.replace(/^akshar_sticker_/, '').replace(/\.xml$/, '');
		const { svg } = vectorDrawableToSvg(readSource(path.join(drawDir, f)), f.replace(/\.xml$/, ''));
		writeIfChanged(path.join(OUT_STATIC, 'stickers', `${id}.svg`), svg, 'sticker-svg');
		svgFiles.push(id);
	}
	pruneStale(path.join(OUT_STATIC, 'stickers'), '.svg');

	const src = readSource(path.join(KT, 'utilities', 'NepaliStickerPacks.kt'));
	const artSrc = readSource(path.join(KT, 'utilities', 'NepaliArtTextStickers.kt'));
	const consts = parseStringConsts(src);
	const intConst = (name) => Number(new RegExp(`const val ${name} = (\\d+)`).exec(src)?.[1]);

	const styles = parseEnumEntries(
		src,
		'NepaliStickerStyle',
		/(\w+)\(\s*id = "(\w+)",\s*labelEn = "([^"]*)",\s*labelNe = "([^"]*)",\s*bgTopArgb = (0x[0-9A-Fa-f]+)\.toInt\(\),\s*bgBottomArgb = (0x[0-9A-Fa-f]+)\.toInt\(\),\s*borderArgb = (0x[0-9A-Fa-f]+)\.toInt\(\),\s*textArgb = (0x[0-9A-Fa-f]+)\.toInt\(\),\s*subtitleArgb = (0x[0-9A-Fa-f]+)\.toInt\(\)/g
	);
	assert(styles.length === 6, `expected 6 sticker styles, found ${styles.length}`);
	const styleById = new Map(styles.map((m) => [m[1], m[2]]));
	const categories = parseEnumEntries(src, 'NepaliStickerCategory', /(\w+)\("([^"]*)", "([^"]*)"\)/g);
	assert(categories.length === 5, 'expected 5 sticker categories');
	const catById = new Map(categories.map((m) => [m[1], m[1].toLowerCase()]));
	const animations = [...enumBody(artSrc, 'StickerAnimationPreset').matchAll(/^\s+(\w+)\("(\w+)"\)/gm)];
	const animById = new Map(animations.map((m) => [m[1], m[2]]));

	// Item blocks: `NepaliStickerItem(` ... matching `),` on the same indent.
	const items = [];
	const lines = src.split(/\r?\n/);
	for (let i = 0; i < lines.length; i++) {
		const open = /^(\s*)NepaliStickerItem\($/.exec(lines[i]);
		if (!open) continue;
		const fields = {};
		let j = i + 1;
		for (; j < lines.length && !new RegExp(`^${open[1]}\\),?$`).test(lines[j]); j++) {
			const m = /^\s*(\w+) = (.*?),?$/.exec(lines[j]);
			if (m) fields[m[1]] = m[2];
		}
		items.push(fields);
		i = j;
	}
	assert(items.length === 36, `expected 36 curated stickers, found ${items.length}`);

	const packOf = (v) => (v === 'PACK_ID' ? consts.get('PACK_ID') : v === 'MOMO_COUPLE_PACK_ID' ? consts.get('MOMO_COUPLE_PACK_ID') : v);
	const drawableId = (v) => {
		const m = /^R\.drawable\.akshar_sticker_(\w+)$/.exec(v ?? '');
		return m ? m[1] : null;
	};
	const referenced = new Set();
	const stickers = items.map((f) => {
		const id = f.id.replace(/^"|"$/g, '');
		const frame = drawableId(f.drawableRes);
		const alt = drawableId(f.altDrawableRes);
		assert(frame && svgFiles.includes(frame), `${id}: drawable ${f.drawableRes} has no SVG`);
		referenced.add(frame);
		if (alt) {
			assert(svgFiles.includes(alt), `${id}: alt drawable ${f.altDrawableRes} has no SVG`);
			referenced.add(alt);
		}
		const str = (v) => unescapeKotlin(v.replace(/^"|"$/g, ''));
		const styleKey = f.defaultStyle.replace('NepaliStickerStyle.', '');
		const catKey = f.category.replace('NepaliStickerCategory.', '');
		const animKey = (f.animationPreset ?? 'StickerAnimationPreset.BOUNCE_CHEER').replace('StickerAnimationPreset.', '');
		assert(styleById.has(styleKey) && catById.has(catKey) && animById.has(animKey), `${id}: unknown enum ref`);
		return {
			id,
			pack: packOf(f.packId),
			category: catById.get(catKey),
			text: str(f.text),
			subtitle: str(f.subtitle),
			style: styleById.get(styleKey),
			character: f.characterTag ? str(f.characterTag) : null,
			animation: animById.get(animKey),
			svg: `/stickers/${frame}.svg`,
			altSvg: alt ? `/stickers/${alt}.svg` : null
		};
	});
	assert(referenced.size === 48, `curated catalog references ${referenced.size} of 48 drawables`);
	assert(stickers.filter((s) => s.altSvg).length === 12, 'expected 12 Momo Couple stickers with alt frames');

	return {
		schema: 1,
		generator: GENERATOR,
		license: 'Apache-2.0',
		licenseNote: 'Original Akshar VectorDrawable illustrations (Apache-2.0); see /stickers/LICENSE.',
		packs: {
			[consts.get('PACK_ID')]: { label: 'Nepali characters', count: 24 },
			[consts.get('MOMO_COUPLE_PACK_ID')]: {
				label: 'Momo Couple',
				count: 12,
				frames: 2,
				loopSeconds: (intConst('MOMO_COUPLE_FRAME_COUNT') * intConst('MOMO_COUPLE_FRAME_DELAY_CS')) / 100
			}
		},
		categories: categories.map((m) => ({ id: m[1].toLowerCase(), labelEn: m[2], labelNe: m[3] })),
		styles: styles.map((m) => ({
			id: m[2],
			labelEn: m[3],
			labelNe: m[4],
			bgTop: argbToCss(m[5]),
			bgBottom: argbToCss(m[6]),
			border: argbToCss(m[7]),
			text: argbToCss(m[8]),
			subtitle: argbToCss(m[9])
		})),
		animations: animations.map((m) => m[2]),
		stickers
	};
}

function buildArtText() {
	const src = readSource(path.join(KT, 'utilities', 'NepaliArtTextStickers.kt'));
	const fonts = parseEnumEntries(
		src,
		'ArtisticFontStyle',
		/(\w+)\(\s*id = "(\w+)",\s*fontRes = R\.font\.(\w+),\s*labelEn = "([^"]*)",\s*labelNe = "([^"]*)"/g
	);
	assert(fonts.length === 3, 'expected 3 art fonts');
	const designs = parseEnumEntries(src, 'ArtisticTextDesign', /^\s+(\w+)\("(\w+)"\)/gm);
	assert(designs.length === 6, 'expected 6 art designs');
	const palettes = parseEnumEntries(
		src,
		'ArtisticTextPalette',
		/(\w+)\(\s*id = "(\w+)",\s*fillTopArgb = (0x[0-9A-Fa-f]+)\.toInt\(\),\s*fillBottomArgb = (0x[0-9A-Fa-f]+)\.toInt\(\),\s*extrusionArgb = (0x[0-9A-Fa-f]+)\.toInt\(\),\s*outlineArgb = (0x[0-9A-Fa-f]+)\.toInt\(\),\s*accentArgb = (0x[0-9A-Fa-f]+)\.toInt\(\)/g
	);
	assert(palettes.length === 10, 'expected 10 art palettes');
	const cats = parseEnumEntries(src, 'ArtisticTextCategory', /(\w+)\("(\w+)", "([^"]*)", "([^"]*)"\)/g);
	assert(cats.length === 5, 'expected 5 art-text categories');
	const anims = [...enumBody(src, 'StickerAnimationPreset').matchAll(/^\s+(\w+)\("(\w+)"\)/gm)];
	const animById = new Map(anims.map((m) => [m[1], m[2]]));

	const idOf = (list, idx) => new Map(list.map((m) => [m[1], m[idx]]));
	const fontIds = idOf(fonts, 2);
	const designIds = idOf(designs, 2);
	const paletteIds = idOf(palettes, 2);
	const catIds = idOf(cats, 2);

	const stickers = [];
	const re =
		/^\s*s\("(\w+)", ArtisticTextCategory\.(\w+), "((?:[^"\\]|\\.)*)", ArtisticFontStyle\.(\w+), ArtisticTextDesign\.(\w+), ArtisticTextPalette\.(\w+), StickerAnimationPreset\.(\w+)(?:, (-?[\d.]+)f)?\),?\s*$/;
	for (const line of src.split(/\r?\n/)) {
		const m = re.exec(line);
		if (!m) continue;
		assert(catIds.has(m[2]) && fontIds.has(m[4]) && designIds.has(m[5]) && paletteIds.has(m[6]) && animById.has(m[7]), `art sticker ${m[1]}: unknown enum ref`);
		stickers.push({
			id: m[1],
			category: catIds.get(m[2]),
			text: unescapeKotlin(m[3]),
			font: fontIds.get(m[4]),
			design: designIds.get(m[5]),
			palette: paletteIds.get(m[6]),
			animation: animById.get(m[7]),
			tiltDeg: m[8] === undefined ? -4 : Number(m[8])
		});
	}
	assert(stickers.length === 116, `expected 116 art-text stickers, found ${stickers.length}`);
	assert(new Set(stickers.map((s) => s.id)).size === 116, 'art-text sticker ids must be unique');
	const perCategory = Object.fromEntries(cats.map((c) => [c[2], stickers.filter((s) => s.category === c[2]).length]));
	assert(
		JSON.stringify(perCategory) ===
			JSON.stringify({ greetings: 20, hype: 18, reactions: 30, banter: 32, love_food: 16 }),
		`art-text group sizes drifted: ${JSON.stringify(perCategory)}`
	);

	// Fonts are inventoried, not copied: no WOFF2 subsetter is available offline and the TTFs are
	// 276-461 KB. Shipping them needs a subset + the OFL-1.1 text (see manifest notes).
	const fontDir = path.join(APP, 'res', 'font');
	const fontInventory = fonts.map((m) => {
		const file = path.join(fontDir, `${m[3]}.ttf`);
		const buf = readSource(file, null);
		return {
			id: m[2],
			labelEn: m[4],
			labelNe: m[5],
			license: 'OFL-1.1',
			source: rel(file),
			bytes: buf.length,
			gzipBytes: zlib.gzipSync(buf, { level: 9 }).length,
			copiedToWebsite: false
		};
	});

	return {
		schema: 1,
		generator: GENERATOR,
		license: 'Apache-2.0',
		licenseNote:
			'Catalog data is Apache-2.0. The three display fonts are SIL OFL-1.1 and are NOT copied by this pipeline; ship WOFF2 subsets together with their OFL text before rendering art text on the web.',
		packId: /const val PACK_ID = "([^"]+)"/.exec(src)[1],
		fonts: fontInventory,
		designs: designs.map((m) => ({ id: m[2] })),
		palettes: palettes.map((m) => ({
			id: m[2],
			fillTop: argbToCss(m[3]),
			fillBottom: argbToCss(m[4]),
			extrusion: argbToCss(m[5]),
			outline: argbToCss(m[6]),
			accent: argbToCss(m[7])
		})),
		categories: cats.map((m) => ({ id: m[2], labelEn: m[3], labelNe: m[4], count: perCategory[m[2]] })),
		stickers
	};
}

// ---------------------------------------------------------------------------------------------
// 4. Emoji catalog + Nepali search terms
// ---------------------------------------------------------------------------------------------

function buildEmojiCatalog() {
	const emojiDir = path.join(IME, 'media', 'emoji');
	const en = readSource(path.join(emojiDir, 'en.txt'));
	const strings = readSource(path.join(APP, 'res', 'values', 'strings.xml'));
	const label = (id) => {
		const m = new RegExp(`name="emoji__category__${id}"[^>]*>([^<]*)<`).exec(strings);
		return m ? m[1].replace(/&amp;/g, '&') : id;
	};

	/** @type {{id: string, label: string, emojis: any[]}[]} */
	const groups = [];
	let current = null;
	let last = null;
	for (const line of en.split(/\r?\n/)) {
		if (line.startsWith('#') || line.trim() === '') continue;
		const g = /^\[(\w+)\]$/.exec(line);
		if (g) {
			current = { id: g[1], label: label(g[1]), emojis: [] };
			groups.push(current);
			continue;
		}
		const parts = line.trim().split(';');
		if (parts.length !== 3 || !current) continue;
		if (line.startsWith('\t')) {
			(last[3] ??= []).push(parts[0]); // skin-tone / hair variant of the previous base emoji
		} else {
			last = [parts[0], parts[1], parts[2]];
			current.emojis.push(last);
		}
	}
	assert(groups.length === 9, `expected 9 emoji groups, found ${groups.length}`);

	// Nepali CLDR + Akshar aliases (TSV: emoji, name, ne keywords, romanized, english).
	const tsvPath = path.join(IME, 'emoji', 'akshar_emoji_ne.tsv');
	const prov = readJson(path.join(IME, 'emoji', 'PROVENANCE.json'));
	const bases = new Map();
	const strip = (s) => s.replace(/\uFE0F/g, '');
	for (const g of groups) for (const e of g.emojis) bases.set(strip(e[0]), e[0]);
	const nepali = {};
	let matched = 0;
	let total = 0;
	const unmatched = [];
	for (const line of readSource(tsvPath).split(/\r?\n/)) {
		if (!line || line.startsWith('#')) continue;
		const c = line.split('\t');
		assert(c.length === 5, `bad Nepali emoji row: ${line.slice(0, 40)}`);
		total++;
		const base = bases.get(strip(c[0]));
		if (base) matched++;
		else unmatched.push(c[0]);
		nepali[base ?? c[0]] = [c[1], c[2], c[3], c[4]];
	}
	assert(total === prov.counts.total_entries, `Nepali emoji rows ${total} != provenance ${prov.counts.total_entries}`);

	const count = groups.reduce((n, g) => n + g.emojis.length, 0);
	return {
		schema: 1,
		generator: GENERATOR,
		license: 'Unicode-3.0',
		attribution: prov.attribution,
		format: {
			groups:
				'groups[].emojis[] = [emoji, englishName, "kw|kw|...", variants?: string[]] (skin-tone/hair variants of the base emoji)',
			nepali:
				'nepali[emoji] = [nepaliName, "nepali|keywords", "romanized|keywords", "english|keywords"]; keys are base emoji exactly as in groups where possible'
		},
		counts: {
			groups: groups.length,
			baseEmoji: count,
			nepaliEntries: total,
			nepaliMatchedToGroups: matched,
			nepaliUnmatched: unmatched
		},
		groups,
		nepali
	};
}

// ---------------------------------------------------------------------------------------------
// 5. Brand mark, favicon, licence notices
// ---------------------------------------------------------------------------------------------

function buildBrand() {
	const logoPath = path.join(ROOT, '.github', 'akshar-logo.svg');
	const logo = readSource(logoPath);
	writeIfChanged(path.join(OUT_STATIC, 'brand', 'akshar-logo.svg'), logo, 'brand');
	writeIfChanged(
		path.join(OUT_STATIC, 'brand', 'og-image.png'),
		readSource(path.join(ROOT, '.github', 'social-preview.png'), null),
		'brand'
	);

	// Favicon: same vector artwork as the logo (shapes only, no <text>), tightly cropped.
	const inner = /<svg\b[^>]*>([\s\S]*?)<\/svg>/.exec(logo)[1];
	assert(!/<text\b/.test(inner), 'logo must not contain <text>');
	const body = inner
		.replace(/<!--[\s\S]*?-->/g, '')
		.split(/\r?\n/)
		.map((l) => l.trim())
		.filter(Boolean)
		.join('\n\t');
	const favicon =
		`<svg xmlns="http://www.w3.org/2000/svg" viewBox="4 4 100 100" role="img" aria-label="Akshar">\n\t` +
		`<!-- Generated from .github/akshar-logo.svg by ${GENERATOR}; vector paths only. -->\n\t` +
		body +
		`\n</svg>\n`;
	writeIfChanged(path.join(OUT_STATIC, 'favicon.svg'), favicon, 'brand');
}

function buildNotices() {
	const apache = readSource(path.join(ROOT, 'LICENSE'));
	writeIfChanged(path.join(OUT_STATIC, 'stickers', 'LICENSE'), apache, 'license');
	writeIfChanged(
		path.join(OUT_STATIC, 'stickers', 'NOTICE.txt'),
		[
			'Akshar sticker illustrations',
			'',
			'The SVG files in this directory are mechanical conversions of the original Akshar Android',
			'VectorDrawables (app/src/main/res/drawable/akshar_sticker_*.xml), created by',
			'tools/stickers/generate_sticker_vectors.py. Copyright (C) 2026 The Akshar Contributors.',
			'Licensed under the Apache License, Version 2.0 (see LICENSE in this directory).',
			'',
			`Generated by ${GENERATOR}. Do not edit by hand.`,
			''
		].join('\n'),
		'license'
	);
	writeIfChanged(
		path.join(OUT_STATIC, 'keyboard', 'NOTICE.txt'),
		[
			'Akshar keyboard web assets',
			'',
			'- Layouts, popup maps, currency sets and themes (and the six theme pictures in themes/):',
			'  Copyright 2020-2026 The FlorisBoard Contributors; modified 2026 by The Akshar Contributors.',
			'  Apache License 2.0 (see /stickers/LICENSE for the full text).',
			'- emoji-catalog.json: emoji names and keywords derive from Unicode CLDR v48 (annotations en',
			'  and ne), Copyright (C) 1991-2026 Unicode, Inc., licensed under the Unicode License v3',
			'  (Unicode-3.0, https://www.unicode.org/license.txt). Romanized Nepali aliases are Apache-2.0.',
			'- Display fonts used by art-text stickers (Kalam Bold, Rozha One, Yatra One) are SIL OFL 1.1.',
			'  They are not shipped here; add the OFL text next to any font file you publish.',
			'',
			`Generated by ${GENERATOR}. Do not edit by hand.`,
			''
		].join('\n'),
		'license'
	);
}

// ---------------------------------------------------------------------------------------------
// main
// ---------------------------------------------------------------------------------------------

function main() {
	const layouts = buildLayouts();
	writeJson(path.join(OUT_GEN, 'layouts.json'), layouts);

	const themes = buildThemes();
	writeJson(path.join(OUT_GEN, 'themes.json'), themes);
	pruneStale(path.join(OUT_STATIC, 'keyboard', 'themes'), '.png');

	const stickers = buildStickers();
	writeJson(path.join(OUT_GEN, 'stickers.json'), stickers);
	writeJson(path.join(OUT_GEN, 'art-text-stickers.json'), buildArtText());

	writeJson(path.join(OUT_STATIC, 'keyboard', 'emoji-catalog.json'), buildEmojiCatalog(), 'emoji');

	buildBrand();
	buildNotices();

	// Manifest last: it records source hashes and the sizes of everything above.
	const manifest = {
		schema: 1,
		generator: GENERATOR,
		sources: Object.fromEntries([...sources.entries()].sort(([a], [b]) => (a < b ? -1 : 1))),
		outputs: outputs
			.filter((o) => o.kind !== 'stale-removed')
			.map(({ path: p, bytes, gzip, kind }) => ({ path: p, bytes, gzip, kind }))
			.sort((a, b) => (a.path < b.path ? -1 : 1))
	};
	writeJson(path.join(OUT_GEN, 'manifest.json'), manifest, 'manifest');

	// Report
	const changed = outputs.filter((o) => o.changed);
	const byKind = new Map();
	for (const o of outputs) {
		const k = byKind.get(o.kind) ?? { files: 0, bytes: 0, gzip: 0 };
		k.files++;
		k.bytes += o.bytes;
		k.gzip += o.gzip;
		byKind.set(o.kind, k);
	}
	console.log(`sync-keyboard-assets: ${outputs.length} files, ${changed.length} ${CHECK_ONLY ? 'stale' : 'changed'}`);
	for (const [kind, k] of [...byKind].sort()) {
		console.log(`  ${kind.padEnd(14)} ${String(k.files).padStart(3)} files  ${String(k.bytes).padStart(8)} B raw  ${String(k.gzip).padStart(8)} B gzip (per-file)`);
	}
	for (const o of changed) console.log(`  ${CHECK_ONLY ? 'STALE  ' : 'wrote  '} ${o.path}`);
	if (CHECK_ONLY && changed.length > 0) {
		console.error('Generated keyboard assets are stale; run `node scripts/web/sync-keyboard-assets.mjs`.');
		process.exit(1);
	}
}

main();
