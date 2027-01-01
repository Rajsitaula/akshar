import { describe, expect, it } from 'vitest';
import { replaceLatinWord, trailingLatinWord } from './nepaliInput';

describe('typing Nepali in one box', () => {
	it('finds only the English letters still being typed', () => {
		expect(trailingLatinWord('ghar')).toBe('ghar');
		expect(trailingLatinWord('मेरो ghar')).toBe('ghar');
		expect(trailingLatinWord('मेरो घर')).toBe('');
		expect(trailingLatinWord('office ')).toBe('');
		expect(trailingLatinWord('')).toBe('');
	});

	it('changes that word and leaves the rest alone', () => {
		expect(replaceLatinWord('ghar', 'घर')).toBe('घर');
		expect(replaceLatinWord('आज office ma', 'मा')).toBe('आज office मा');
		expect(replaceLatinWord('घर', 'घर')).toBe('घरघर');
	});
});
