import { describe, expect, it } from 'vitest';
import { describePrompt } from './prompt';

describe('voice prompt labels', () => {
	it('reads Devanagari sentences, words and numbers', () => {
		const sentence = describePrompt({ text: 'कृपया ढोका बिस्तारै बन्द गरिदिनुहोस्।', minSeconds: 1, maxSeconds: 15 });
		expect(sentence).toMatchObject({ kind: 'nepali_sentence', minSeconds: 1, maxSeconds: 15 });
		expect(describePrompt({ text: 'पँधेरो' }).kind).toBe('numbers_words');
		expect(describePrompt({ text: '१२ ४५ ३००' }).kind).toBe('numbers_words');
		expect(describePrompt({ text: '2081' }).kind).toBe('numbers_words');
	});

	it('does not guess the language of Latin text', () => {
		expect(describePrompt({ text: 'mero ghar pokhara ho' }).kind).toBe('latin');
		expect(describePrompt({ text: 'mero ghar', kind: 'romanized', reference: 'मेरो घर' })).toMatchObject({
			kind: 'romanized',
			reference: 'मेरो घर'
		});
		expect(describePrompt({ text: 'The door is open.', kind: 'english' }).kind).toBe('english');
	});

	it('uses the kind a task declares over the shape of its text', () => {
		expect(describePrompt({ text: 'एक, दुई, तीन, चार, पाँच, छ', kind: 'numbers_words' }).kind).toBe(
			'numbers_words'
		);
		expect(describePrompt({ text: 'नमस्ते', kind: 'nepali_sentence' }).kind).toBe('nepali_sentence');
		expect(describePrompt({ text: 'नमस्ते', kind: 'singing' }).kind).toBe('numbers_words');
	});
});
