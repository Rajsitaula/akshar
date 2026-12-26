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
 * Transcribes one recording with the Shrota acoustic model, offline.
 *
 *   AKSHAR_SHROTA_MODEL_DIR=/models/shrota node scripts/shrota-asr.mjs < recording.wav
 *   AKSHAR_SHROTA_MODEL_DIR=/models/shrota node scripts/shrota-asr.mjs recording.wav
 *
 * Input is 16 kHz mono 16-bit PCM WAV. Output is one line of JSON on stdout:
 *   {"model":"shrota-tiny-v9","modelVersion":"v9-int8","transcript":"...","latencyMs":123}
 * Any failure prints a reason to stderr and exits with a non-zero status.
 *
 * The features and the decoder follow the Android keyboard's ShrotaFeatures.kt and ShrotaCtc.kt,
 * so both give the model the same input. The model (Nikit Hamal, CC BY 4.0) and onnxruntime-node
 * are not part of this repository's website dependencies and have to be installed separately.
 */

import { readFile, realpath } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const MODEL = 'shrota-tiny-v9';
const MODEL_VERSION = 'v9-int8';

const SAMPLE_RATE = 16000;
const WINDOW = 400;
const HOP = 160;
const HISTORY = WINDOW - HOP; // zero samples before the first frame
const BINS = WINDOW / 2 + 1;
const NUM_MELS = 80;
const MEL_LOW_HZ = 20;
const MEL_HIGH_HZ = 7600;
const LOG_FLOOR = 1e-10;
const BLANK = 0;
const WORD_START = '\u2581';
const MAX_INPUT_BYTES = 8 * 1024 * 1024;

class UsageError extends Error {}

const hzToMel = (hz) => 2595 * Math.log10(1 + hz / 700);
const melToHz = (mel) => 700 * (10 ** (mel / 2595) - 1);

/** Returns the samples of a 16 kHz mono 16-bit PCM WAV as floats in -1..1. */
export function readWav(buffer) {
	if (buffer.length < 44 || buffer.toString('latin1', 0, 4) !== 'RIFF' || buffer.toString('latin1', 8, 12) !== 'WAVE') {
		throw new UsageError('input is not a RIFF/WAVE file');
	}
	let formatSeen = false;
	for (let offset = 12; offset + 8 <= buffer.length; ) {
		const id = buffer.toString('latin1', offset, offset + 4);
		const size = buffer.readUInt32LE(offset + 4);
		const start = offset + 8;
		if (start + size > buffer.length) throw new UsageError('the WAV file is truncated');
		if (id === 'fmt ') {
			if (
				size < 16 ||
				buffer.readUInt16LE(start) !== 1 ||
				buffer.readUInt16LE(start + 2) !== 1 ||
				buffer.readUInt32LE(start + 4) !== SAMPLE_RATE ||
				buffer.readUInt16LE(start + 14) !== 16
			) {
				throw new UsageError('the WAV file must be 16 kHz mono 16-bit PCM');
			}
			formatSeen = true;
		} else if (id === 'data') {
			if (!formatSeen) throw new UsageError('the WAV file has no format before its data');
			const samples = new Float32Array(size >> 1);
			for (let i = 0; i < samples.length; i++) samples[i] = buffer.readInt16LE(start + 2 * i) / 32768;
			return samples;
		}
		offset = start + size + (size & 1);
	}
	throw new UsageError('the WAV file has no audio data');
}

function melFilters() {
	const low = hzToMel(MEL_LOW_HZ);
	const high = hzToMel(MEL_HIGH_HZ);
	const edges = Array.from({ length: NUM_MELS + 2 }, (_, i) => melToHz(low + ((high - low) * i) / (NUM_MELS + 1)));
	return Array.from({ length: NUM_MELS }, (_, i) => {
		const [left, center, right] = edges.slice(i, i + 3);
		const norm = 2 / Math.max(right - left, 1e-8);
		const weights = [];
		let first = -1;
		for (let k = 0; k < BINS; k++) {
			const f = (k * SAMPLE_RATE) / WINDOW;
			const rising = (f - left) / Math.max(center - left, 1e-8);
			const falling = (right - f) / Math.max(right - center, 1e-8);
			// The reference keeps the filter bank as float32, so round the same way.
			const weight = Math.fround(Math.max(0, Math.min(rising, falling)) * norm);
			if (weight > 0) {
				if (first < 0) first = k;
				weights.push(weight);
			}
		}
		return { first: Math.max(first, 0), weights: Float64Array.from(weights) };
	});
}

/** Log-mel features after global CMVN: `frames` rows of 80 floats. */
export function computeFeatures(samples, cmvn) {
	if (cmvn?.mean?.length !== NUM_MELS || cmvn?.std?.length !== NUM_MELS) {
		throw new Error(`cmvn.json must hold ${NUM_MELS} means and deviations`);
	}
	const total = HISTORY + samples.length;
	const frames = total < WINDOW ? 0 : Math.floor((total - WINDOW) / HOP) + 1;
	const features = new Float32Array(frames * NUM_MELS);
	const mean = Float64Array.from(cmvn.mean, Math.fround);
	const inverse = Float64Array.from(cmvn.std, (v) => 1 / Math.max(Math.fround(v), 1e-5));
	const cos = Float64Array.from({ length: WINDOW }, (_, i) => Math.cos((2 * Math.PI * i) / WINDOW));
	const sin = Float64Array.from({ length: WINDOW }, (_, i) => Math.sin((2 * Math.PI * i) / WINDOW));
	const filters = melFilters();
	const windowed = new Float64Array(WINDOW);
	const power = new Float64Array(BINS);

	for (let f = 0; f < frames; f++) {
		const start = f * HOP - HISTORY;
		for (let n = 0; n < WINDOW; n++) {
			// A periodic Hann window is 0.5 - 0.5 cos(2 pi n / N).
			windowed[n] = start + n < 0 ? 0 : samples[start + n] * (0.5 - 0.5 * cos[n]);
		}
		// 400 is not a power of two; a table-driven DFT stays exact and costs less than the model.
		for (let k = 0; k < BINS; k++) {
			let re = 0;
			let im = 0;
			let phase = 0;
			for (let n = 0; n < WINDOW; n++) {
				re += windowed[n] * cos[phase];
				im -= windowed[n] * sin[phase];
				phase += k;
				if (phase >= WINDOW) phase -= WINDOW;
			}
			power[k] = re * re + im * im;
		}
		for (let m = 0; m < NUM_MELS; m++) {
			const { first, weights } = filters[m];
			let energy = 0;
			for (let k = 0; k < weights.length; k++) energy += weights[k] * power[first + k];
			features[f * NUM_MELS + m] = (Math.log(Math.max(energy, LOG_FLOOR)) - mean[m]) * inverse[m];
		}
	}
	return { features, frames };
}

/** Greedy CTC: take the best piece of each frame, collapse repeats, drop blanks. */
export function greedyDecode(logProbs, frames, vocab, pieces) {
	if (vocab !== pieces.length) throw new Error(`model vocabulary ${vocab} does not match tokenizer ${pieces.length}`);
	let text = '';
	let previous = -1;
	for (let t = 0; t < frames; t++) {
		let best = 0;
		for (let v = 1; v < vocab; v++) {
			if (logProbs[t * vocab + v] > logProbs[t * vocab + best]) best = v;
		}
		if (best !== previous && best !== BLANK) text += pieces[best];
		previous = best;
	}
	return text.replaceAll(WORD_START, ' ').trim().replace(/\s+/g, ' ');
}

async function readInput(file) {
	if (file) return readFile(file);
	if (process.stdin.isTTY) throw new UsageError('pass a WAV file as an argument or on stdin');
	const chunks = [];
	let size = 0;
	for await (const chunk of process.stdin) {
		size += chunk.length;
		if (size > MAX_INPUT_BYTES) throw new UsageError('the input is too large');
		chunks.push(chunk);
	}
	return Buffer.concat(chunks);
}

async function loadRuntime() {
	try {
		const module = await import('onnxruntime-node');
		return module.default ?? module;
	} catch (error) {
		throw new Error(`onnxruntime-node is not available; install it with "npm install onnxruntime-node" (${error.code ?? error.message})`);
	}
}

async function loadModelFile(dir, name, options) {
	try {
		return await readFile(path.join(dir, name), options);
	} catch (error) {
		throw new Error(`cannot read ${name} in AKSHAR_SHROTA_MODEL_DIR (${error.code ?? error.message})`);
	}
}

export async function transcribe(wav, modelDir) {
	const samples = readWav(wav);
	const [cmvn, tokenizer, model] = await Promise.all([
		loadModelFile(modelDir, 'cmvn.json', 'utf8').then(JSON.parse),
		loadModelFile(modelDir, 'tokenizer.json', 'utf8').then(JSON.parse),
		loadModelFile(modelDir, 'model.int8.onnx')
	]);
	const ort = await loadRuntime();
	const session = await ort.InferenceSession.create(model, {
		intraOpNumThreads: Math.max(1, Number.parseInt(process.env.AKSHAR_SHROTA_THREADS ?? '', 10) || 2),
		interOpNumThreads: 1,
		logSeverityLevel: 3
	});

	const started = performance.now();
	const { features, frames } = computeFeatures(samples, cmvn);
	let transcript = '';
	if (frames > 0) {
		const input = new ort.Tensor('float32', features, [1, frames, NUM_MELS]);
		const output = (await session.run({ feats: input }))[session.outputNames[0]];
		transcript = greedyDecode(output.data, output.dims[1], output.dims[2], tokenizer.pieces);
	}
	const latencyMs = Math.round(performance.now() - started);
	return { model: MODEL, modelVersion: MODEL_VERSION, transcript, latencyMs };
}

async function main() {
	const modelDir = process.env.AKSHAR_SHROTA_MODEL_DIR?.trim();
	if (!modelDir) throw new UsageError('AKSHAR_SHROTA_MODEL_DIR is not set');
	const result = await transcribe(await readInput(process.argv[2]), modelDir);
	process.stdout.write(`${JSON.stringify(result)}\n`);
}

const invoked = process.argv[1] && (await realpath(process.argv[1]).catch(() => ''));
if (invoked === fileURLToPath(import.meta.url)) {
	main().catch((error) => {
		process.stderr.write(`shrota-asr: ${error.message}\n`);
		process.exitCode = error instanceof UsageError ? 2 : 1;
	});
}
