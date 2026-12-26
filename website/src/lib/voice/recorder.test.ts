import { afterEach, describe, expect, it, vi } from 'vitest';
import { RecorderError, startRecording } from './recorder';

function fakeBrowser(options: { deny?: boolean; workletFails?: boolean } = {}) {
	const track = { stop: vi.fn(), addEventListener: vi.fn() };
	const closed = vi.fn(async () => {});
	const asked: unknown[] = [];
	let port: { onmessage: ((e: unknown) => void) | null; postMessage: () => void };

	vi.stubGlobal('navigator', {
		mediaDevices: {
			getUserMedia: async (constraints: unknown) => {
				asked.push(constraints);
				if (options.deny) throw Object.assign(new Error('no'), { name: 'NotAllowedError' });
				return { getTracks: () => [track] };
			}
		}
	});
	vi.stubGlobal(
		'AudioContext',
		class {
			sampleRate = 48000;
			state = 'running';
			destination = {};
			audioWorklet = {
				addModule: async () => {
					if (options.workletFails) throw new Error('blocked');
				}
			};
			createMediaStreamSource = () => ({ connect: () => {} });
			close = closed;
		}
	);
	vi.stubGlobal(
		'AudioWorkletNode',
		class {
			port = (port = {
				onmessage: null,
				postMessage: () => queueMicrotask(() => port.onmessage?.({ data: { done: true } }))
			});
			connect() {}
			disconnect() {}
		}
	);
	const feed = (seconds: number) => {
		const samples = new Float32Array(48000 * seconds).map((_, i) => 0.3 * Math.sin(i / 17));
		port.onmessage?.({ data: { samples } });
	};
	return { track, closed, asked, feed };
}

afterEach(() => vi.unstubAllGlobals());

describe('recorder', () => {
	it('asks for mono audio and releases the microphone on stop', async () => {
		const browser = fakeBrowser();
		const recording = await startRecording();
		expect(browser.asked).toEqual([
			{ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true } }
		]);
		browser.feed(1);
		const result = await recording.stop();
		expect(browser.track.stop).toHaveBeenCalled();
		expect(browser.closed).toHaveBeenCalled();
		expect(result.metrics.durationSeconds).toBe(1);
		expect(result.errors).toEqual([]);
	});

	it('cuts at the prompt maximum and says so once', async () => {
		const browser = fakeBrowser();
		const onLimit = vi.fn();
		const recording = await startRecording({ maxSeconds: 2, onLimit });
		browser.feed(1.5);
		browser.feed(1.5);
		browser.feed(1);
		expect(onLimit).toHaveBeenCalledTimes(1);
		expect((await recording.stop()).metrics.durationSeconds).toBe(2);
	});

	it('releases the microphone on cancel and on abort', async () => {
		const browser = fakeBrowser();
		(await startRecording()).cancel();
		expect(browser.track.stop).toHaveBeenCalledTimes(1);

		const controller = new AbortController();
		await startRecording({ signal: controller.signal });
		controller.abort();
		expect(browser.track.stop).toHaveBeenCalledTimes(2);
	});

	it('releases the microphone when abandoned while permission was pending', async () => {
		const browser = fakeBrowser();
		const controller = new AbortController();
		const pending = startRecording({ signal: controller.signal });
		controller.abort();
		await expect(pending).rejects.toMatchObject({ name: 'AbortError' });
		expect(browser.track.stop).toHaveBeenCalled();
	});

	it('releases the microphone when the audio setup fails', async () => {
		const browser = fakeBrowser({ workletFails: true });
		await expect(startRecording()).rejects.toMatchObject({ code: 'failed' });
		expect(browser.track.stop).toHaveBeenCalled();
	});

	it('reports a refused permission', async () => {
		fakeBrowser({ deny: true });
		const error = await startRecording().catch((e: unknown) => e);
		expect(error).toBeInstanceOf(RecorderError);
		expect(error).toMatchObject({ code: 'denied' });
	});
});
