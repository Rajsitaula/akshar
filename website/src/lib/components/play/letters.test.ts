import { describe, expect, it } from 'vitest';
import { LETTERS, letterRound, ROUND_SIZE } from './letters';

describe('letter rounds', () => {
	it('holds 48 different letters in full rounds', () => {
		expect(LETTERS).toHaveLength(48);
		expect(new Set(LETTERS).size).toBe(48);
		expect(LETTERS.length % ROUND_SIZE).toBe(0);
	});

	it('earns one letter at a time and keeps a full round on show', () => {
		expect(letterRound(0)).toMatchObject({ earned: 0, complete: false });
		expect(letterRound(1)).toMatchObject({ earned: 1, complete: false });
		expect(letterRound(8)).toMatchObject({ earned: 8, complete: true });
		expect(letterRound(8).letters[0]).toBe('अ');
		expect(letterRound(9)).toMatchObject({ earned: 1, complete: false });
		expect(letterRound(9).letters[0]).toBe('ओ');
	});

	it('starts again after the last letter', () => {
		expect(letterRound(48).letters.at(-1)).toBe('ज्ञ');
		expect(letterRound(49).letters[0]).toBe('अ');
	});
});
