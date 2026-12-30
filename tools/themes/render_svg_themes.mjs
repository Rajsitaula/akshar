#!/usr/bin/env node
/*
 * Copyright (C) 2026 The Akshar Contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Deterministic SVG -> 1080x720 PNG renderer for Akshar built-in keyboard themes.
 * Uses local headless Chromium (playwright-core) with zero network access and
 * re-encodes each screenshot as an optimally filtered 24-bit RGB PNG (<= 150 KB).
 *
 * Usage:
 *   node tools/themes/render_svg_themes.mjs                # render all tools/themes/svg/*.svg
 *   node tools/themes/render_svg_themes.mjs shivaratri_day # render specific stem(s)
 */

import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import zlib from 'node:zlib';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '..', '..');
const SVG_DIR = path.join(__dirname, 'svg');
const OUT_DIR = path.join(
	ROOT,
	'app',
	'src',
	'main',
	'assets',
	'ime',
	'theme',
	'org.projectakshar.themes',
	'images'
);

const WIDTH = 1080;
const HEIGHT = 720;
const MAX_BYTES = 150 * 1024;

const PLAYWRIGHT_CORE =
	process.env.PLAYWRIGHT_CORE_PATH ??
	'/home/blackkspydo/.npm/_npx/9833c18b2d85bc59/node_modules/playwright-core';
const CHROMIUM_EXEC =
	process.env.CHROMIUM_EXEC_PATH ??
	'/home/blackkspydo/.cache/ms-playwright/chromium_headless_shell-1217/chrome-linux/headless_shell';

// ---------------------------------------------------------------------------
// Stdlib PNG decoder + optimal RGB re-encoder (zero dependencies)
// ---------------------------------------------------------------------------

const PNG_SIG = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);

const CRC_TABLE = (() => {
	const t = new Uint32Array(256);
	for (let n = 0; n < 256; n++) {
		let c = n;
		for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
		t[n] = c >>> 0;
	}
	return t;
})();

function crc32(buf) {
	let c = 0xffffffff;
	for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
	return (c ^ 0xffffffff) >>> 0;
}

function pngChunk(type, payload) {
	const typeBuf = Buffer.from(type, 'ascii');
	const lenBuf = Buffer.alloc(4);
	lenBuf.writeUInt32BE(payload.length, 0);
	const crcInput = Buffer.concat([typeBuf, payload]);
	const crcBuf = Buffer.alloc(4);
	crcBuf.writeUInt32BE(crc32(crcInput), 0);
	return Buffer.concat([lenBuf, typeBuf, payload, crcBuf]);
}

function paeth(a, b, c) {
	const p = a + b - c;
	const pa = Math.abs(p - a);
	const pb = Math.abs(p - b);
	const pc = Math.abs(p - c);
	if (pa <= pb && pa <= pc) return a;
	if (pb <= pc) return b;
	return c;
}

function decodePngToRgb(pngBuf) {
	if (!pngBuf.subarray(0, 8).equals(PNG_SIG)) throw new Error('Invalid PNG signature');
	let pos = 8;
	let width = 0;
	let height = 0;
	let bitDepth = 0;
	let colorType = 0;
	const idatParts = [];
	while (pos < pngBuf.length) {
		const len = pngBuf.readUInt32BE(pos);
		const type = pngBuf.subarray(pos + 4, pos + 8).toString('ascii');
		const payload = pngBuf.subarray(pos + 8, pos + 8 + len);
		pos += 12 + len;
		if (type === 'IHDR') {
			width = payload.readUInt32BE(0);
			height = payload.readUInt32BE(4);
			bitDepth = payload[8];
			colorType = payload[9];
		} else if (type === 'IDAT') {
			idatParts.push(payload);
		}
	}
	if (bitDepth !== 8 || (colorType !== 2 && colorType !== 6)) {
		throw new Error(`Unsupported PNG format: bitDepth=${bitDepth} colorType=${colorType}`);
	}
	const bpp = colorType === 6 ? 4 : 3;
	const stride = width * bpp;
	const raw = zlib.inflateSync(Buffer.concat(idatParts));
	const recon = Buffer.alloc(height * stride);

	for (let y = 0; y < height; y++) {
		const filter = raw[y * (stride + 1)];
		const srcOff = y * (stride + 1) + 1;
		const dstOff = y * stride;
		const prevOff = (y - 1) * stride;
		for (let i = 0; i < stride; i++) {
			const x = raw[srcOff + i];
			const a = i >= bpp ? recon[dstOff + i - bpp] : 0;
			const b = y > 0 ? recon[prevOff + i] : 0;
			const c = y > 0 && i >= bpp ? recon[prevOff + i - bpp] : 0;
			let v;
			if (filter === 0) v = x;
			else if (filter === 1) v = (x + a) & 0xff;
			else if (filter === 2) v = (x + b) & 0xff;
			else if (filter === 3) v = (x + ((a + b) >>> 1)) & 0xff;
			else if (filter === 4) v = (x + paeth(a, b, c)) & 0xff;
			else throw new Error(`Unknown PNG filter ${filter}`);
			recon[dstOff + i] = v;
		}
	}

	if (bpp === 3) return { width, height, rgb: recon };
	const rgb = Buffer.alloc(width * height * 3);
	for (let p = 0, q = 0; p < recon.length; p += 4, q += 3) {
		rgb[q] = recon[p];
		rgb[q + 1] = recon[p + 1];
		rgb[q + 2] = recon[p + 2];
	}
	return { width, height, rgb };
}

function encodeRgbPngAdaptive(width, height, rgb) {
	const bpp = 3;
	const stride = width * bpp;
	const out = Buffer.alloc((stride + 1) * height);
	const cand = [
		Buffer.alloc(stride),
		Buffer.alloc(stride),
		Buffer.alloc(stride),
		Buffer.alloc(stride),
		Buffer.alloc(stride)
	];

	for (let y = 0; y < height; y++) {
		const rowOff = y * stride;
		const prevOff = (y - 1) * stride;
		let bestF = 0;
		let bestScore = Infinity;

		for (let f = 0; f < 5; f++) {
			const buf = cand[f];
			let score = 0;
			for (let i = 0; i < stride; i++) {
				const x = rgb[rowOff + i];
				const a = i >= bpp ? rgb[rowOff + i - bpp] : 0;
				const b = y > 0 ? rgb[prevOff + i] : 0;
				const c = y > 0 && i >= bpp ? rgb[prevOff + i - bpp] : 0;
				let pred = 0;
				if (f === 1) pred = a;
				else if (f === 2) pred = b;
				else if (f === 3) pred = (a + b) >>> 1;
				else if (f === 4) pred = paeth(a, b, c);
				const diff = (x - pred) & 0xff;
				buf[i] = diff;
				score += diff < 128 ? diff : 256 - diff;
			}
			if (score < bestScore) {
				bestScore = score;
				bestF = f;
			}
		}

		const dstOff = y * (stride + 1);
		out[dstOff] = bestF;
		cand[bestF].copy(out, dstOff + 1);
	}

	const ihdr = Buffer.alloc(13);
	ihdr.writeUInt32BE(width, 0);
	ihdr.writeUInt32BE(height, 4);
	ihdr[8] = 8; // bit depth
	ihdr[9] = 2; // truecolor RGB
	ihdr[10] = 0;
	ihdr[11] = 0;
	ihdr[12] = 0;

	// Flat artwork usually packs better unfiltered, gradients better filtered: keep the smaller one.
	const unfiltered = Buffer.alloc((stride + 1) * height);
	for (let y = 0; y < height; y++) rgb.copy(unfiltered, y * (stride + 1) + 1, y * stride, (y + 1) * stride);
	const packed = [out, unfiltered].map((data) => zlib.deflateSync(data, { level: 9 }));
	const idat = packed[0].length <= packed[1].length ? packed[0] : packed[1];
	return Buffer.concat([PNG_SIG, pngChunk('IHDR', ihdr), pngChunk('IDAT', idat), pngChunk('IEND', Buffer.alloc(0))]);
}

function quantizeStep(rgb, step) {
	const half = step >> 1;
	const q = Buffer.alloc(rgb.length);
	for (let i = 0; i < rgb.length; i++) {
		const v = Math.min(255, Math.round((rgb[i] + 0) / step) * step);
		q[i] = v > 255 ? 255 : v < 0 ? 0 : v;
		if (q[i] === 0 && rgb[i] >= half) q[i] = Math.min(255, step);
	}
	return q;
}

function optimizePng(rawPngBuf) {
	const { width, height, rgb } = decodePngToRgb(rawPngBuf);
	if (width !== WIDTH || height !== HEIGHT) {
		throw new Error(`Expected ${WIDTH}x${HEIGHT}, got ${width}x${height}`);
	}
	let encoded = encodeRgbPngAdaptive(width, height, rgb);
	if (encoded.length <= MAX_BYTES) {
		return { buf: encoded, mode: 'lossless-rgb' };
	}
	for (const step of [2, 3, 4, 6, 8]) {
		const qRgb = quantizeStep(rgb, step);
		encoded = encodeRgbPngAdaptive(width, height, qRgb);
		if (encoded.length <= MAX_BYTES) {
			return { buf: encoded, mode: `step-${step}` };
		}
	}
	throw new Error(`PNG still ${encoded.length} bytes (> ${MAX_BYTES}) after optimization`);
}

// ---------------------------------------------------------------------------
// Main render loop
// ---------------------------------------------------------------------------

async function main() {
	const filterStems = new Set(process.argv.slice(2).map((s) => s.replace(/\.svg$/, '')));
	const svgFiles = fs
		.readdirSync(SVG_DIR)
		.filter((f) => f.endsWith('.svg'))
		.sort()
		.filter((f) => filterStems.size === 0 || filterStems.has(f.slice(0, -4)));

	if (svgFiles.length === 0) {
		console.error('No SVG files matched.');
		process.exit(1);
	}

	const require = createRequire(import.meta.url);
	const { chromium } = require(PLAYWRIGHT_CORE);

	const browser = await chromium.launch({
		executablePath: CHROMIUM_EXEC,
		headless: true,
		args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage']
	});

	try {
		const context = await browser.newContext({
			viewport: { width: WIDTH, height: HEIGHT },
			deviceScaleFactor: 1
		});
		const page = await context.newPage();

		fs.mkdirSync(OUT_DIR, { recursive: true });

		for (const file of svgFiles) {
			const stem = file.slice(0, -4);
			const svgMarkup = fs.readFileSync(path.join(SVG_DIR, file), 'utf8');
			const html =
				`<!doctype html><html><head><meta charset="utf-8"><style>` +
				`html,body{margin:0;padding:0;width:${WIDTH}px;height:${HEIGHT}px;overflow:hidden;background:#000}` +
				`svg{display:block;width:${WIDTH}px;height:${HEIGHT}px}` +
				`</style></head><body>${svgMarkup}</body></html>`;
			await page.setContent(html, { waitUntil: 'load' });
			const rawBuf = await page.screenshot({
				type: 'png',
				clip: { x: 0, y: 0, width: WIDTH, height: HEIGHT }
			});
			const { buf, mode } = optimizePng(rawBuf);
			const outPath = path.join(OUT_DIR, `${stem}.png`);
			fs.writeFileSync(outPath, buf);
			console.log(
				`Rendered ${stem}.png: ${(buf.length / 1024).toFixed(1)} KB (${buf.length} bytes, ${mode})`
			);
		}
	} finally {
		await browser.close();
	}
}

main().catch((err) => {
	console.error(err);
	process.exit(1);
});
