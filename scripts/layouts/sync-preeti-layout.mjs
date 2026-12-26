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
 * Generates (or checks with --check) Akshar's Android Preeti Half-Shift layout assets
 * directly from the canonical specification `specs/layouts/preeti_half_shift.json`.
 *
 * Outputs:
 *   - app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_bakaman_preeti.json
 *   - app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/charactersMod/nepali_bakaman_preeti.json
 *   - app/src/main/assets/ime/keyboard/org.florisboard.localization/popupMappings/ne-preeti.json
 */

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(HERE, '..', '..');
const CHECK = process.argv.includes('--check');

const SPEC_PATH = path.join(ROOT, 'specs', 'layouts', 'preeti_half_shift.json');
const CHARS_OUT = path.join(
	ROOT,
	'app',
	'src',
	'main',
	'assets',
	'ime',
	'keyboard',
	'org.florisboard.layouts',
	'layouts',
	'characters',
	'nepali_bakaman_preeti.json'
);
const MOD_OUT = path.join(
	ROOT,
	'app',
	'src',
	'main',
	'assets',
	'ime',
	'keyboard',
	'org.florisboard.layouts',
	'layouts',
	'charactersMod',
	'nepali_bakaman_preeti.json'
);
const POPUP_OUT = path.join(
	ROOT,
	'app',
	'src',
	'main',
	'assets',
	'ime',
	'keyboard',
	'org.florisboard.localization',
	'popupMappings',
	'ne-preeti.json'
);

const spec = JSON.parse(fs.readFileSync(SPEC_PATH, 'utf8'));

function toKeyLeaf(token) {
	if (token === 'ZWJ') return { code: 8205, label: 'ZWJ' };
	if (token === 'ZWNJ') return { code: 8204, label: 'ZWNJ' };
	const cps = [...token].map((ch) => ch.codePointAt(0));
	if (cps.length === 1) {
		return { code: cps[0], label: token };
	}
	return { $: 'multi_text_key', codePoints: cps, label: token };
}

// 1. Characters layout (4 rows: 11/11/11/9)
const charactersLayout = spec.virtual_layout_rows.map((row) =>
	row.map((cell) => ({
		$: 'case_selector',
		lower: toKeyLeaf(cell.lower),
		upper: toKeyLeaf(cell.upper)
	}))
);

// 2. Characters modifier layout (comma -> ?, danda -> श्र, ZWJ/ZWNJ joiner)
const charactersMod = [
	[
		{ code: -11, label: 'shift', type: 'modifier' },
		{ code: 0, type: 'placeholder' },
		{ code: -7, label: 'delete', type: 'enter_editing' }
	],
	[
		{ code: -202, label: 'view_symbols', type: 'system_gui' },
		{
			$: 'variation_selector',
			default: {
				$: 'case_selector',
				lower: { code: 44, label: ',', groupId: 1 },
				upper: { code: 63, label: '?', groupId: 1 }
			},
			email: { code: 64, label: '@', groupId: 1 },
			uri: { code: 47, label: '/', groupId: 1 }
		},
		{ code: -212, label: 'ime_ui_mode_media', type: 'system_gui' },
		{ code: 32, label: 'space' },
		{
			$: 'case_selector',
			lower: { code: 2404, label: '।', groupId: 2 },
			upper: { $: 'multi_text_key', codePoints: [2358, 2381, 2352], label: 'श्र', groupId: 2 }
		},
		{
			$: 'case_selector',
			lower: {
				code: 8205,
				label: '▸|◂',
				popup: {
					main: { code: 8204, label: '◂|▸' }
				}
			},
			upper: {
				code: 8204,
				label: '◂|▸',
				popup: {
					main: { code: 8205, label: '▸|◂' }
				}
			}
		},
		{ code: 10, label: 'enter', groupId: 3, type: 'enter_editing' }
	]
];

// 3. Dedicated Preeti popup mapping (`ne-preeti.json`)
const popupAll = {};
for (const [key, entry] of Object.entries(spec.popup_mapping.all)) {
	popupAll[key] = {
		main: toKeyLeaf(entry.main),
		relevant: (entry.relevant ?? []).map(toKeyLeaf)
	};
}
const popupMapping = {
	all: popupAll,
	uri: {
		'~right': {
			main: { code: -255, label: '.np' },
			relevant: [
				{ code: -255, label: '.com.np' },
				{ code: -255, label: '.gov.np' },
				{ code: -255, label: '.edu.np' },
				{ code: -255, label: '.org.np' },
				{ code: -255, label: '.com' },
				{ code: -255, label: '.org' },
				{ code: -255, label: '.net' }
			]
		}
	}
};

const outputs = [
	[CHARS_OUT, JSON.stringify(charactersLayout, null, 2) + '\n'],
	[MOD_OUT, JSON.stringify(charactersMod, null, 2) + '\n'],
	[POPUP_OUT, JSON.stringify(popupMapping, null, 2) + '\n']
];

let stale = 0;
for (const [filePath, content] of outputs) {
	const existing = fs.existsSync(filePath) ? fs.readFileSync(filePath, 'utf8') : null;
	if (existing !== content) {
		stale++;
		if (CHECK) {
			console.error(`STALE: ${path.relative(ROOT, filePath)}`);
		} else {
			fs.mkdirSync(path.dirname(filePath), { recursive: true });
			fs.writeFileSync(filePath, content, 'utf8');
			console.log(`WROTE: ${path.relative(ROOT, filePath)}`);
		}
	}
}

if (CHECK && stale > 0) {
	console.error(`sync-preeti-layout: ${stale} stale file(s). Run: node scripts/layouts/sync-preeti-layout.mjs`);
	process.exit(1);
}
console.log(`sync-preeti-layout: ${outputs.length} files, ${stale} ${CHECK ? 'stale' : 'updated'}`);
