/**
 * Microphone capture for the Voice Lab. The page imports this module only when someone presses
 * Record, and the microphone is asked for only inside startRecording. Every way out (stop,
 * cancel, abort, failure, device loss) stops the tracks at once, so the browser's microphone
 * indicator goes off. Audio stays in memory; this module never sends anything.
 */
import { durationBounds, encodeRecording, type Bounds, type EncodedRecording } from './wavEncoder';

const WORKLET_URL = '/worklets/pcm-capture.js';

export type RecorderErrorCode = 'unsupported' | 'denied' | 'no_device' | 'busy' | 'failed';

export class RecorderError extends Error {
	constructor(readonly code: RecorderErrorCode) {
		super(code);
		this.name = 'RecorderError';
	}
}

export interface RecordingOptions extends Bounds {
	/** RMS of the latest block, 0 to 1, for the meter. */
	onLevel?: (level: number) => void;
	onElapsed?: (seconds: number) => void;
	/** The maximum length was reached or the device went away: the caller should stop(). */
	onLimit?: () => void;
	/** Aborting releases the microphone, even while the permission prompt is still open. */
	signal?: AbortSignal;
}

export interface ActiveRecording {
	stop(): Promise<EncodedRecording>;
	cancel(): void;
}

function classify(error: unknown): RecorderError {
	if (error instanceof RecorderError) return error;
	const name = error instanceof Error ? error.name : '';
	if (name === 'NotAllowedError' || name === 'SecurityError') return new RecorderError('denied');
	if (name === 'NotFoundError' || name === 'OverconstrainedError') return new RecorderError('no_device');
	if (name === 'NotReadableError') return new RecorderError('busy');
	return new RecorderError('failed');
}

const aborted = () => new DOMException('Recording cancelled.', 'AbortError');

export async function startRecording(options: RecordingOptions = {}): Promise<ActiveRecording> {
	const { signal, onLevel, onElapsed, onLimit } = options;
	if (
		typeof navigator === 'undefined' ||
		!navigator.mediaDevices?.getUserMedia ||
		typeof AudioContext === 'undefined' ||
		typeof AudioWorkletNode === 'undefined'
	) {
		throw new RecorderError('unsupported');
	}
	if (signal?.aborted) throw aborted();

	let stream: MediaStream;
	try {
		stream = await navigator.mediaDevices.getUserMedia({
			audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true }
		});
	} catch (error) {
		throw classify(error);
	}

	let context: AudioContext | null = null;
	let node: AudioWorkletNode | null = null;
	let closed = false;
	const chunks: Float32Array[] = [];

	const releaseMicrophone = () => {
		for (const track of stream.getTracks()) track.stop();
	};
	const close = () => {
		if (closed) return;
		closed = true;
		releaseMicrophone();
		signal?.removeEventListener('abort', cancel);
		node?.disconnect();
		if (node) node.port.onmessage = null;
		void context?.close().catch(() => {});
	};
	const cancel = () => {
		chunks.length = 0;
		close();
	};

	// The permission prompt may have been answered after the person left or pressed cancel.
	if (signal?.aborted) {
		cancel();
		throw aborted();
	}
	signal?.addEventListener('abort', cancel);

	const { max } = durationBounds(options);
	let samples = 0;
	let limit = Infinity;
	let limitSignalled = false;
	let flushed: () => void = () => {};
	const reachedLimit = () => {
		if (limitSignalled || closed) return;
		limitSignalled = true;
		onLimit?.();
	};

	try {
		context = new AudioContext();
		limit = Math.floor(max * context.sampleRate);
		await context.audioWorklet.addModule(WORKLET_URL);
		if (context.state !== 'running') await context.resume();
		if (closed) throw aborted();

		node = new AudioWorkletNode(context, 'akshar-pcm-capture');
		node.port.onmessage = (event: MessageEvent<{ samples?: Float32Array; done?: boolean }>) => {
			const block = event.data.samples;
			if (block && samples < limit) {
				const kept = block.subarray(0, limit - samples);
				chunks.push(kept);
				samples += kept.length;
				let sum = 0;
				for (let i = 0; i < kept.length; i++) sum += kept[i] * kept[i];
				onLevel?.(Math.sqrt(sum / Math.max(1, kept.length)));
				onElapsed?.(samples / context!.sampleRate);
				if (samples >= limit) reachedLimit();
			}
			if (event.data.done) flushed();
		};
		context.createMediaStreamSource(stream).connect(node);
		// The worklet writes no output; being connected keeps it running in every browser.
		node.connect(context.destination);
		for (const track of stream.getTracks()) track.addEventListener('ended', reachedLimit);
	} catch (error) {
		close();
		if (signal?.aborted) throw aborted();
		throw classify(error);
	}

	const sampleRate = context.sampleRate;

	return {
		cancel,
		async stop() {
			if (closed) throw aborted();
			// The microphone goes off first; the worklet still holds the last block.
			releaseMicrophone();
			await new Promise<void>((resolve) => {
				const timer = setTimeout(resolve, 500);
				flushed = () => {
					clearTimeout(timer);
					resolve();
				};
				node?.port.postMessage('flush');
			});
			if (closed) throw aborted();
			close();
			const audio = new Float32Array(samples);
			let offset = 0;
			for (const chunk of chunks) {
				audio.set(chunk, offset);
				offset += chunk.length;
			}
			chunks.length = 0;
			return encodeRecording([audio], sampleRate, options);
		}
	};
}
