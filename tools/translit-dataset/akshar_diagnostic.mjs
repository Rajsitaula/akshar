#!/usr/bin/env node
/*
 * Copyright (C) 2026 The Akshar Contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * What does Akshar's own engine make of these Roman sentences?
 *
 * stdin:  one JSON object per line: {id, roman_text, unicode_text, alternative_unicode_targets?}
 * stdout: {id, akshar_engine_output, akshar_engine_version, akshar_disagrees, akshar_cer}
 *
 * This is a DIAGNOSTIC. A disagreement may be a weakness of the engine just as well as an error in
 * the data, and an agreement proves nothing: never use the output as ground truth.
 *
 * It runs the engine the website ships (compiled from core/nepali-linguistics) with the app's full
 * dictionaries, after checking both against the hashes of the manifest.
 */

import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';
import { gunzipSync } from 'node:zlib';

const website = new URL('../../website/', import.meta.url);
const generated = new URL('src/lib/engine/generated/', website);
const manifest = JSON.parse(readFileSync(new URL('akshar-core.manifest.json', generated), 'utf8'));

function verified(bytes, expected, name) {
	const actual = createHash('sha256').update(bytes).digest('hex');
	if (actual !== expected) throw new Error(`${name} does not match akshar-core.manifest.json`);
	return bytes;
}

const modulePath = new URL('akshar-core.mjs', generated);
verified(readFileSync(modulePath), manifest.modules['akshar-core.mjs'].sha256, 'akshar-core.mjs');
const engine = await import(modulePath);

const asset = ({ url, sha256 }) =>
	verified(gunzipSync(readFileSync(new URL(`static${url}`, website))), sha256, url);
const { nepali, aliases, english } = manifest.dictionaries;
engine.loadDictionaries(
	new Uint8Array(asset(nepali)),
	asset(aliases).toString('utf8'),
	asset(english).toString('utf8')
);
const info = engine.engineInfo();
if (!info.fullDictLoaded) throw new Error('the full dictionary did not load');

// URLs, e-mail addresses, handles and file names are nothing to transliterate.
const PROTECTED =
	/(?:https?:\/\/|www\.)\S+[^\s.,?!;:)]|[\w.%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+|(?<![\w@])[@#][A-Za-z_][\w.]*\w|\b[A-Za-z0-9-]+\.(?:com|org|net|np|io|dev|py|js|ts|txt|pdf|csv|json)(?:\.np)?\b/g;

function transliterate(roman) {
	let output = '';
	let last = 0;
	for (const match of roman.matchAll(PROTECTED)) {
		output += sentence(roman.slice(last, match.index)) + match[0];
		last = match.index + match[0].length;
	}
	output += sentence(roman.slice(last));
	engine.endInputSession();
	// The keyboard sets the full stop by its own key; for a comparison it is the same sign.
	return output.replace(/(?<=[\u0900-\u097f])\s*\.(?=\s|$)/g, '।').normalize('NFC');
}

const sentence = (text) => (text.trim() ? engine.transliterateSentence(text, null, 1).output : text);

/** Punctuation, spacing, letter case, digit script and invisible joiners are not disagreements. */
const comparable = (text) =>
	text
		.normalize('NFC')
		.replace(/[\u200b-\u200d\ufeff]/g, '')
		.replace(/[०-९]/g, (d) => String(d.charCodeAt(0) - 0x966))
		.replace(/[।?!.,;:"'“”‘’()…-]+/g, ' ')
		.replace(/\s+/g, ' ')
		.trim()
		.toLowerCase();

function editDistance(a, b) {
	let row = Array.from({ length: b.length + 1 }, (_, i) => i);
	for (let i = 1; i <= a.length; i++) {
		const next = [i];
		for (let j = 1; j <= b.length; j++) {
			next[j] = Math.min(row[j] + 1, next[j - 1] + 1, row[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
		}
		row = next;
	}
	return row[b.length];
}

function characterErrorRate(output, target) {
	const reference = [...comparable(target)];
	const rate = editDistance([...comparable(output)], reference) / Math.max(1, reference.length);
	return Math.min(10, Math.round(rate * 1e4) / 1e4);
}

function diagnose({ id, roman_text, unicode_text, alternative_unicode_targets = [] }) {
	const output = transliterate(roman_text);
	const targets = [unicode_text, ...alternative_unicode_targets];
	return {
		id,
		akshar_engine_output: output,
		akshar_engine_version: info.engineVersion,
		akshar_disagrees: !targets.some((target) => comparable(target) === comparable(output)),
		akshar_cer: Math.min(...targets.map((target) => characterErrorRate(output, target)))
	};
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
	for await (const line of createInterface({ input: process.stdin, crlfDelay: Infinity })) {
		if (!line.trim()) continue;
		const answer = JSON.stringify(diagnose(JSON.parse(line))) + '\n';
		if (!process.stdout.write(answer)) await new Promise((done) => process.stdout.once('drain', done));
	}
}
