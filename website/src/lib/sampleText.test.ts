import { describe, expect, it } from 'vitest';
import { isEditingKey, replaceSample } from './sampleText';

const key = (name: string, extra = {}) => ({
	key: name,
	ctrlKey: false,
	metaKey: false,
	isComposing: false,
	...extra
});

class FakeField extends EventTarget {
	selection = [0, 0];
	constructor(public value: string) {
		super();
	}
	setSelectionRange(start: number, end: number) {
		this.selection = [start, end];
	}
}

describe('sample text', () => {
	it('counts typing and deleting as edits, but not shortcuts and cursor keys', () => {
		for (const name of ['a', 'क', ' ', 'Backspace', 'Enter', 'Unidentified']) {
			expect(isEditingKey(key(name)), name).toBe(true);
		}
		for (const name of ['ArrowLeft', 'Shift', 'Tab', 'Escape']) {
			expect(isEditingKey(key(name)), name).toBe(false);
		}
		expect(isEditingKey(key('c', { ctrlKey: true }))).toBe(false);
		expect(isEditingKey(key('a', { isComposing: true }))).toBe(false);
		expect(isEditingKey(key('@', { ctrlKey: true, getModifierState: () => true }))).toBe(true);
	});

	it('selects the whole sample, and leaves the text of the visitor alone', () => {
		const field = new FakeField('sample');
		let sample = true;
		const action = replaceSample(field as unknown as HTMLTextAreaElement, () => sample);
		field.dispatchEvent(new Event('focus'));
		expect(field.selection).toEqual([0, 6]);

		field.selection = [3, 3];
		sample = false;
		field.dispatchEvent(new Event('click'));
		field.dispatchEvent(new Event('paste'));
		expect(field.selection).toEqual([3, 3]);

		sample = true;
		action.destroy();
		field.dispatchEvent(new Event('focus'));
		expect(field.selection).toEqual([3, 3]);
	});
});
