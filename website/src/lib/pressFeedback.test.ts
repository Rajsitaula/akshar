import { describe, expect, it, vi } from 'vitest';
import { installPressFeedback } from './pressFeedback';

/** The few DOM parts the module uses; the look itself needs a real browser. */
function page({ calm = false } = {}) {
	const listeners = new Map<string, (event: unknown) => void>();
	const vibrate = vi.fn();
	const doc = {
		defaultView: { matchMedia: () => ({ matches: calm }), navigator: { vibrate } },
		addEventListener: (type: string, fn: (event: unknown) => void) => listeners.set(type, fn),
		removeEventListener: (type: string) => listeners.delete(type)
	};
	const stop = installPressFeedback(doc as unknown as Document);
	const fire = (type: string, event: object = {}) => listeners.get(type)?.({ button: 0, ...event });
	return { fire, vibrate, listeners, stop };
}

function button(kind: { key?: boolean; disabled?: boolean; silent?: boolean } = {}) {
	const animate = vi.fn((..._args: unknown[]) => ({ finished: Promise.resolve(), cancel: vi.fn() }));
	const element = {
		animate,
		matches: (selector: string) =>
			selector.includes('.keycap') ? !!kind.key : selector.includes(':disabled') && !!kind.disabled,
		closest: (selector: string): unknown =>
			selector === '[data-no-haptic]' ? (kind.silent ? element : null) : element
	};
	return element;
}

describe('press feedback', () => {
	it('presses at once and springs back only after release', async () => {
		const { fire } = page();
		const target = button();
		fire('pointerdown', { target });
		await Promise.resolve();
		expect(target.animate).toHaveBeenCalledTimes(1);
		fire('pointerup');
		fire('pointercancel');
		await Promise.resolve();
		expect(target.animate).toHaveBeenCalledTimes(2);
		expect((target.animate.mock.calls[1][0] as unknown[]).at(-1)).toEqual({ scale: '1', translate: '0 0' });
	});

	it('leaves letter keys, disabled buttons and the right mouse button alone', () => {
		const { fire } = page();
		for (const target of [button({ key: true }), button({ disabled: true })]) {
			fire('pointerdown', { target });
			expect(target.animate).not.toHaveBeenCalled();
		}
		const target = button();
		fire('pointerdown', { target, button: 2 });
		expect(target.animate).not.toHaveBeenCalled();
	});

	it('does not move anything for people who asked for less motion', () => {
		const { fire } = page({ calm: true });
		const target = button();
		fire('pointerdown', { target });
		expect(target.animate).not.toHaveBeenCalled();
	});

	it('vibrates for a finger tap only, and never for a recording button', () => {
		const { fire, vibrate } = page();
		fire('pointerdown', { target: button(), pointerType: 'touch' });
		fire('click', { target: button(), pointerType: 'mouse' });
		fire('click', { target: button({ silent: true }), pointerType: 'touch' });
		expect(vibrate).not.toHaveBeenCalled();
		fire('click', { target: button(), pointerType: 'touch' });
		expect(vibrate).toHaveBeenCalledTimes(1);
	});

	it('removes its listeners', () => {
		const { listeners, stop } = page();
		stop();
		expect(listeners.size).toBe(0);
	});
});
