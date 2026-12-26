// Audio worklet for the Voice Lab: mixes the microphone to mono and hands it to the page in
// blocks. A static same-origin file because the CSP allows no blob: or data: scripts.
class PcmCapture extends AudioWorkletProcessor {
	constructor() {
		super();
		this.buffer = new Float32Array(2048);
		this.length = 0;
		this.done = false;
		this.port.onmessage = () => {
			this.flush();
			this.done = true;
			this.port.postMessage({ done: true });
		};
	}

	flush() {
		if (this.length === 0) return;
		const samples = this.buffer.slice(0, this.length);
		this.port.postMessage({ samples }, [samples.buffer]);
		this.length = 0;
	}

	process(inputs) {
		if (this.done) return false;
		const channels = inputs[0];
		if (channels && channels.length > 0) {
			for (let i = 0; i < channels[0].length; i++) {
				let sum = 0;
				for (const channel of channels) sum += channel[i];
				this.buffer[this.length++] = sum / channels.length;
				if (this.length === this.buffer.length) this.flush();
			}
		}
		return true;
	}
}

registerProcessor('akshar-pcm-capture', PcmCapture);
