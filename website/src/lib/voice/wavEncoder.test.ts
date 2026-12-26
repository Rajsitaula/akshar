import { describe, expect, it } from 'vitest';
import {
	analyzePcm,
	checkQuality,
	durationBounds,
	encodeRecording,
	encodeWav,
	mixToMono,
	resample,
	toInt16
} from './wavEncoder';

function tone(seconds: number, rate: number, hz = 440, amplitude = 0.3): Float32Array {
	const out = new Float32Array(Math.round(seconds * rate));
	for (let i = 0; i < out.length; i++) out[i] = amplitude * Math.sin((2 * Math.PI * hz * i) / rate);
	return out;
}

const rms = (samples: Float32Array) =>
	Math.sqrt(samples.reduce((sum, v) => sum + v * v, 0) / samples.length);

const ascii = (bytes: Uint8Array, from: number, to: number) =>
	String.fromCharCode(...bytes.slice(from, to));

describe('WAV header', () => {
	it('is the canonical mono 16-bit PCM RIFF/WAVE header', () => {
		const buffer = encodeWav(Int16Array.from([0, 1, -1, 32767, -32768]));
		const bytes = new Uint8Array(buffer);
		const view = new DataView(buffer);
		expect(buffer.byteLength).toBe(44 + 10);
		expect(ascii(bytes, 0, 4)).toBe('RIFF');
		expect(view.getUint32(4, true)).toBe(buffer.byteLength - 8);
		expect(ascii(bytes, 8, 16)).toBe('WAVEfmt ');
		expect(view.getUint32(16, true)).toBe(16);
		expect(view.getUint16(20, true)).toBe(1);
		expect(view.getUint16(22, true)).toBe(1);
		expect(view.getUint32(24, true)).toBe(16000);
		expect(view.getUint32(28, true)).toBe(32000);
		expect(view.getUint16(32, true)).toBe(2);
		expect(view.getUint16(34, true)).toBe(16);
		expect(ascii(bytes, 36, 40)).toBe('data');
		expect(view.getUint32(40, true)).toBe(10);
		// Little-endian samples.
		expect([...bytes.slice(44)]).toEqual([0, 0, 1, 0, 255, 255, 255, 127, 0, 128]);
	});

	it('clamps out-of-range floats', () => {
		expect([...toInt16(Float32Array.from([2, -2, 0, NaN]))]).toEqual([32767, -32768, 0, 0]);
	});
});

describe('resampling and mixdown', () => {
	it.each([8000, 16000, 22050, 44100, 48000, 96000])('turns one second at %i Hz into 16000 samples', (rate) => {
		expect(resample(tone(1, rate), rate, 16000)).toHaveLength(16000);
	});

	it('keeps speech frequencies and removes what would alias', () => {
		const kept = resample(tone(0.5, 48000, 1000), 48000, 16000);
		expect(rms(kept) / rms(tone(0.5, 48000, 1000))).toBeCloseTo(1, 2);
		// 12 kHz would fold to 4 kHz without a low-pass.
		const removed = resample(tone(0.5, 48000, 12000), 48000, 16000);
		expect(rms(removed)).toBeLessThan(0.003);
	});

	it('averages channels', () => {
		const mono = mixToMono([Float32Array.from([1, 0.5, 0]), Float32Array.from([0, 0.5, -1])]);
		expect([...mono]).toEqual([0.5, 0.5, -0.5]);
	});
});

describe('quality checks', () => {
	it('accepts ordinary speech level audio and reports its duration', () => {
		const result = encodeRecording([tone(2, 48000), tone(2, 48000)], 48000);
		expect(result.metrics.durationSeconds).toBe(2);
		expect(result.metrics.rmsDbfs).toBeCloseTo(-13.5, 0);
		expect(result.errors).toEqual([]);
		expect(result.warnings).toEqual([]);
		expect(result.wav.type).toBe('audio/wav');
		expect(result.wav.size).toBe(44 + 2 * 32000);
	});

	it('detects silence, also a short sound in a long pause', () => {
		expect(encodeRecording([new Float32Array(32000)], 16000).errors).toContain('silent');
		const blip = new Float32Array(16000 * 10);
		blip.set(tone(1, 16000, 440, 0.8));
		expect(encodeRecording([blip], 16000).errors).toEqual(['silent']);
	});

	it('warns about a quiet recording', () => {
		const result = encodeRecording([tone(2, 16000, 440, 0.008)], 16000);
		expect(result.errors).toEqual([]);
		expect(result.warnings).toEqual(['quiet']);
	});

	it('detects clipping', () => {
		const loud = encodeRecording([tone(2, 16000, 440, 1.6)], 16000);
		expect(loud.metrics.clippedRatio).toBeGreaterThan(0.01);
		expect(loud.errors).toEqual(['clipped']);

		const slight = tone(2, 16000);
		for (let i = 0; i < 100; i++) slight[i * 300] = 1;
		expect(encodeRecording([slight], 16000).warnings).toEqual(['some_clipping']);
	});

	it('applies the service and prompt duration limits', () => {
		expect(encodeRecording([tone(0.3, 16000)], 16000).errors).toContain('too_short');
		expect(encodeRecording([tone(31, 16000)], 16000).errors).toContain('too_long');
		expect(encodeRecording([tone(3, 16000)], 16000, { minSeconds: 4 }).errors).toContain('too_short');
		expect(encodeRecording([tone(3, 16000)], 16000, { maxSeconds: 2 }).errors).toContain('too_long');
		expect(durationBounds({ minSeconds: 0, maxSeconds: 90 })).toEqual({ min: 0.5, max: 30 });
	});

	it('flags a constant or offset signal and an oversized file', () => {
		const constant = analyzePcm(new Int16Array(16000).fill(8000));
		expect(checkQuality(constant, 32044).errors).toContain('corrupt');
		const offset = encodeRecording([tone(2, 16000).map((v) => v + 0.2)], 16000);
		expect(offset.errors).toContain('corrupt');
		expect(checkQuality(constant, (3 << 20) + 1).errors).toContain('too_large');
	});
});
