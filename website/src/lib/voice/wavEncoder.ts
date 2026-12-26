/**
 * Pure PCM to 16 kHz mono 16-bit WAV encoder with the pre-upload quality checks.
 * The header and the measurements mirror website/api/internal/voice/wav.go, so what passes here
 * passes there. Nothing in this module touches a browser device or the network.
 */

export const TARGET_SAMPLE_RATE = 16_000;
export const MIN_SECONDS = 0.5;
export const MAX_SECONDS = 30;
export const MAX_BYTES = 3 << 20;

const HEADER_BYTES = 44;
const SILENCE_DBFS = -50;
const QUIET_DBFS = -38;
const MIN_VOICED_SHARE = 0.2;
const REJECT_CLIPPED = 0.01;
const FLAG_CLIPPED = 0.001;
const MAX_DC_OFFSET = 0.1;

export interface Metrics {
	durationSeconds: number;
	/** RMS level relative to full scale; -120 for digital silence. */
	rmsDbfs: number;
	/** Share of samples at full scale in the encoded file. */
	clippedRatio: number;
	/** Share of 30 ms frames louder than the silence threshold. */
	voicedShare: number;
	dcOffset: number;
	constant: boolean;
}

/** Reasons the server would refuse the file. */
export type QualityError = 'too_short' | 'too_long' | 'silent' | 'clipped' | 'corrupt' | 'too_large';
export type QualityWarning = 'quiet' | 'some_clipping';

export interface Bounds {
	/** The prompt's own limits in seconds; 0 or missing means none. */
	minSeconds?: number;
	maxSeconds?: number;
}

export interface EncodedRecording {
	wav: Blob;
	metrics: Metrics;
	errors: QualityError[];
	warnings: QualityWarning[];
}

export function durationBounds(bounds: Bounds = {}): { min: number; max: number } {
	return {
		min: Math.max(MIN_SECONDS, bounds.minSeconds || 0),
		max: Math.min(MAX_SECONDS, bounds.maxSeconds || MAX_SECONDS)
	};
}

export function mixToMono(channels: Float32Array[]): Float32Array {
	if (channels.length === 0) return new Float32Array(0);
	if (channels.length === 1) return channels[0];
	const length = Math.min(...channels.map((c) => c.length));
	const mono = new Float32Array(length);
	for (let i = 0; i < length; i++) {
		let sum = 0;
		for (const channel of channels) sum += channel[i];
		mono[i] = sum / channels.length;
	}
	return mono;
}

const PHASES = 512;

/** Windowed-sinc low-pass, tabulated once per conversion. */
function kernel(cutoff: number, half: number): Float32Array {
	const table = new Float32Array(half * PHASES + 1);
	for (let i = 0; i < table.length; i++) {
		const x = i / PHASES;
		const angle = Math.PI * cutoff * x;
		const sinc = angle === 0 ? 1 : Math.sin(angle) / angle;
		const t = (Math.PI * x) / half;
		const blackman = 0.42 + 0.5 * Math.cos(t) + 0.08 * Math.cos(2 * t);
		table[i] = sinc * blackman;
	}
	return table;
}

/** Band-limited sample rate conversion, so that high frequencies do not fold into speech. */
export function resample(input: Float32Array, fromRate: number, toRate: number): Float32Array {
	if (!(fromRate > 0) || !(toRate > 0)) throw new RangeError('Sample rates must be positive.');
	if (fromRate === toRate) return input.slice();
	const step = fromRate / toRate;
	const output = new Float32Array(Math.floor((input.length * toRate) / fromRate));
	// Just under the lower Nyquist frequency, relative to the input's.
	const cutoff = Math.min(1, toRate / fromRate) * 0.92;
	const half = Math.ceil(16 / cutoff);
	const table = kernel(cutoff, half);
	for (let n = 0; n < output.length; n++) {
		const centre = n * step;
		const first = Math.max(0, Math.ceil(centre - half));
		const last = Math.min(input.length - 1, Math.floor(centre + half));
		let sum = 0;
		let weight = 0;
		for (let i = first; i <= last; i++) {
			const w = table[Math.round(Math.abs(i - centre) * PHASES)];
			sum += input[i] * w;
			weight += w;
		}
		output[n] = weight === 0 ? 0 : sum / weight;
	}
	return output;
}

export function toInt16(samples: Float32Array): Int16Array {
	const pcm = new Int16Array(samples.length);
	for (let i = 0; i < samples.length; i++) {
		const v = Math.max(-1, Math.min(1, samples[i] || 0));
		pcm[i] = Math.round(v < 0 ? v * 32768 : v * 32767);
	}
	return pcm;
}

/** The only header the server stores: RIFF, one fmt chunk, one data chunk, little-endian. */
export function encodeWav(pcm: Int16Array, sampleRate = TARGET_SAMPLE_RATE): ArrayBuffer {
	const dataBytes = pcm.length * 2;
	const buffer = new ArrayBuffer(HEADER_BYTES + dataBytes);
	const view = new DataView(buffer);
	const text = (offset: number, value: string) => {
		for (let i = 0; i < value.length; i++) view.setUint8(offset + i, value.charCodeAt(i));
	};
	text(0, 'RIFF');
	view.setUint32(4, 36 + dataBytes, true);
	text(8, 'WAVEfmt ');
	view.setUint32(16, 16, true);
	view.setUint16(20, 1, true); // PCM
	view.setUint16(22, 1, true); // mono
	view.setUint32(24, sampleRate, true);
	view.setUint32(28, sampleRate * 2, true);
	view.setUint16(32, 2, true);
	view.setUint16(34, 16, true);
	text(36, 'data');
	view.setUint32(40, dataBytes, true);
	for (let i = 0; i < pcm.length; i++) view.setInt16(HEADER_BYTES + i * 2, pcm[i], true);
	return buffer;
}

function dbfs(sumSquares: number, count: number): number {
	if (count === 0 || sumSquares === 0) return -120;
	return Math.max(-120, 10 * Math.log10(sumSquares / count / (32768 * 32768)));
}

export function analyzePcm(pcm: Int16Array, sampleRate = TARGET_SAMPLE_RATE): Metrics {
	const frame = Math.floor((sampleRate * 30) / 1000);
	let sum = 0;
	let sumSquares = 0;
	let frameSquares = 0;
	let inFrame = 0;
	let frames = 0;
	let voiced = 0;
	let clipped = 0;
	let constant = true;
	for (let i = 0; i < pcm.length; i++) {
		const s = pcm[i];
		sum += s;
		sumSquares += s * s;
		frameSquares += s * s;
		if (s === 32767 || s <= -32767) clipped++;
		if (s !== pcm[0]) constant = false;
		if (++inFrame === frame) {
			frames++;
			if (dbfs(frameSquares, frame) > SILENCE_DBFS) voiced++;
			inFrame = 0;
			frameSquares = 0;
		}
	}
	return {
		durationSeconds: pcm.length / sampleRate,
		rmsDbfs: dbfs(sumSquares, pcm.length),
		clippedRatio: pcm.length ? clipped / pcm.length : 0,
		voicedShare: frames ? voiced / frames : 1,
		dcOffset: pcm.length ? Math.abs(sum / pcm.length) / 32768 : 0,
		constant: constant && pcm.length > 0 && pcm[0] !== 0
	};
}

/** `sourceClipped` is the clipped share before resampling, which smooths peaks away. */
export function checkQuality(
	metrics: Metrics,
	bytes: number,
	bounds: Bounds = {},
	sourceClipped = 0
): { errors: QualityError[]; warnings: QualityWarning[] } {
	const { min, max } = durationBounds(bounds);
	const errors: QualityError[] = [];
	const warnings: QualityWarning[] = [];
	if (bytes > MAX_BYTES) errors.push('too_large');
	if (metrics.durationSeconds < min) errors.push('too_short');
	if (metrics.durationSeconds > max) errors.push('too_long');
	const silent = metrics.rmsDbfs < SILENCE_DBFS || metrics.voicedShare < MIN_VOICED_SHARE;
	if (silent) errors.push('silent');
	if (metrics.constant || metrics.dcOffset > MAX_DC_OFFSET) errors.push('corrupt');
	if (metrics.clippedRatio > REJECT_CLIPPED) errors.push('clipped');
	else if (Math.max(metrics.clippedRatio, sourceClipped) > FLAG_CLIPPED) warnings.push('some_clipping');
	if (!silent && metrics.rmsDbfs < QUIET_DBFS) warnings.push('quiet');
	return { errors, warnings };
}

function clippedShare(samples: Float32Array): number {
	let clipped = 0;
	for (let i = 0; i < samples.length; i++) if (Math.abs(samples[i]) >= 0.999) clipped++;
	return samples.length ? clipped / samples.length : 0;
}

/** Captured audio at the device's rate to the file that would be uploaded, with its checks. */
export function encodeRecording(
	channels: Float32Array[],
	sampleRate: number,
	bounds: Bounds = {}
): EncodedRecording {
	const mono = mixToMono(channels);
	const pcm = toInt16(resample(mono, sampleRate, TARGET_SAMPLE_RATE));
	const buffer = encodeWav(pcm);
	const metrics = analyzePcm(pcm);
	return {
		wav: new Blob([buffer], { type: 'audio/wav' }),
		metrics,
		...checkQuality(metrics, buffer.byteLength, bounds, clippedShare(mono))
	};
}
