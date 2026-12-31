/**
 * Press feedback for every button of the site: it shrinks and sinks slightly under the finger or
 * the mouse, springs back on release, and a completed tap gives a light vibration on phones that
 * allow it. One set of listeners on the document covers buttons that appear later too.
 *
 * `data-no-haptic` keeps a button silent. The recording buttons use it, because the microphone
 * would pick the vibration up.
 */

const PRESSABLE = 'button, .btn, .voice-btn, [role="button"], [role="tab"], input[type="submit"]';
/** The letter keys of the on-screen keyboard have their own pressed look. */
const EXCLUDED = '.keycap';

const REST = { scale: '1', translate: '0 0' };
const PRESSED = { scale: '0.95', translate: '0 1px' };
const PRESS_MS = 70;
const RELEASE_MS = 300;
const VIBRATION_MS = 12;

type Pressable = Pick<Element, 'matches' | 'animate'>;

export function pressTarget(target: EventTarget | null): HTMLElement | null {
	const element = (target as Element | null)?.closest?.<HTMLElement>(PRESSABLE) ?? null;
	if (!element || element.matches(EXCLUDED)) return null;
	return element.matches(':disabled, [aria-disabled="true"]') ? null : element;
}

/** Starts the pressed state and returns the function that lets the button spring back. */
export function press(element: Pressable): () => void {
	const down = element.animate([REST, PRESSED], {
		duration: PRESS_MS,
		easing: 'ease-out',
		fill: 'forwards'
	});
	let released = false;
	return () => {
		if (released) return;
		released = true;
		// A quick tap ends before the button is down: finish that first, so that it can be seen.
		down.finished
			.then(() => {
				element.animate(
					[
						PRESSED,
						{ scale: '1.02', translate: '0 -0.5px', offset: 0.45 },
						{ scale: '0.995', translate: '0 0', offset: 0.75 },
						REST
					],
					{ duration: RELEASE_MS, easing: 'ease-out' }
				);
				down.cancel();
			})
			.catch(() => {});
	};
}

/** Installs the listeners; the result removes them. */
export function installPressFeedback(doc: Document = document): () => void {
	const view = doc.defaultView;
	const calm = view?.matchMedia?.('(prefers-reduced-motion: reduce)');
	let release: (() => void) | null = null;

	const onUp = () => {
		release?.();
		release = null;
	};
	const onDown = (event: PointerEvent) => {
		onUp();
		if (event.button !== 0 || calm?.matches) return;
		const element = pressTarget(event.target);
		if (element && typeof element.animate === 'function') release = press(element);
	};
	// On click, not on touch: scrolling past a button must not vibrate, and browsers refuse a
	// vibration before the first completed tap.
	const onClick = (event: MouseEvent) => {
		if ((event as PointerEvent).pointerType !== 'touch') return;
		const element = pressTarget(event.target);
		if (element && !element.closest('[data-no-haptic]')) view?.navigator.vibrate?.(VIBRATION_MS);
	};

	// Capture: some buttons stop their own events.
	const options = { capture: true, passive: true };
	doc.addEventListener('pointerdown', onDown, options);
	doc.addEventListener('pointerup', onUp, options);
	doc.addEventListener('pointercancel', onUp, options);
	doc.addEventListener('click', onClick, options);
	return () => {
		onUp();
		doc.removeEventListener('pointerdown', onDown, options);
		doc.removeEventListener('pointerup', onUp, options);
		doc.removeEventListener('pointercancel', onUp, options);
		doc.removeEventListener('click', onClick, options);
	};
}
