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
 * Loads the app's dictionaries. This is the only engine module that may use the network, and it can
 * ask for nothing but the dictionary files of the manifest, from the page's own origin. It is
 * never given anything the visitor typed. `coreParity.test.ts` checks both.
 */

import manifest from './generated/akshar-core.manifest.json';

interface Asset {
	url: string;
	sha256: string;
}

export interface Dictionaries {
	/** `akshar_ne_v1.akd` */
	nepali: Uint8Array;
	/** `akshar_ne_aliases_v1.tsv` */
	aliases: string;
	/** `akshar_ne_roman_v1.tsv` */
	roman: string;
	/** `akshar_en_v1.tsv` */
	english: string;
	/** `akshar_names_v1.txt` */
	names: string;
}

/** Size of the download, to show next to a button. */
export const DICTIONARY_DOWNLOAD_BYTES = Object.values(manifest.dictionaries).reduce(
	(sum, asset) => sum + asset.gzipBytes,
	0
);

const ASSET_PATH = /^\/engine\/akshar_[a-z0-9_]+\.[0-9a-f]{8}\.(?:akd|tsv|txt)\.gz$/;

/** `true` when the visitor asked their browser to save data. */
export function prefersReducedData(): boolean {
	const connection = (globalThis.navigator as { connection?: { saveData?: boolean } } | undefined)
		?.connection;
	return connection?.saveData === true;
}

export async function loadDictionaryAssets(): Promise<Dictionaries> {
	const { nepali, aliases, roman, english, names } = manifest.dictionaries;
	const [nepaliBytes, ...texts] = await Promise.all(
		[nepali, aliases, roman, english, names].map(loadAsset)
	);
	const decoder = new TextDecoder('utf-8', { fatal: true });
	const [aliasText, romanText, englishText, namesText] = texts.map((bytes) => decoder.decode(bytes));
	return {
		nepali: nepaliBytes,
		aliases: aliasText,
		roman: romanText,
		english: englishText,
		names: namesText
	};
}

export async function loadAsset(asset: Asset): Promise<Uint8Array> {
	// The name holds the content's hash, so a stored copy is right however old it is.
	const stored = await download(asset.url, 'force-cache');
	if ((await sha256(stored)) === asset.sha256) return stored;
	// A damaged copy in the browser's cache: once more, from the server.
	const fresh = await download(asset.url, 'reload');
	if ((await sha256(fresh)) === asset.sha256) return fresh;
	throw new Error(`${asset.url} is damaged`);
}

async function download(path: string, cache: RequestCache): Promise<Uint8Array> {
	if (!ASSET_PATH.test(path)) throw new Error(`not an engine asset: ${path}`);
	const response = await fetch(new URL(path, globalThis.location.origin), {
		mode: 'same-origin',
		credentials: 'omit',
		redirect: 'error',
		referrerPolicy: 'no-referrer',
		cache
	});
	if (!response.ok) throw new Error(`${path}: HTTP ${response.status}`);
	const bytes = new Uint8Array(await response.arrayBuffer());
	// A server that labels .gz files `Content-Encoding: gzip`, as the site's own does, has the
	// browser unpack them. Others hand over the file as it is.
	const isPacked = bytes[0] === 0x1f && bytes[1] === 0x8b;
	return isPacked ? unpack(bytes) : bytes;
}

async function unpack(bytes: Uint8Array): Promise<Uint8Array> {
	const stream = new Blob([bytes as BlobPart]).stream().pipeThrough(new DecompressionStream('gzip'));
	return new Uint8Array(await new Response(stream).arrayBuffer());
}

async function sha256(bytes: Uint8Array): Promise<string> {
	const digest = await crypto.subtle.digest('SHA-256', bytes as BufferSource);
	return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('');
}
