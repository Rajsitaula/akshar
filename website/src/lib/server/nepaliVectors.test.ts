import { describe, expect, it } from 'vitest';
import vectors from '../../../spec/nepali-validation-vectors.json';
import { checkJudgedText, checkNepaliEntry, nearDuplicateKey, normalizeNepali } from './devanagari';
import { detectPii, detectSpam, normalizeDevanagariText } from './validation';

/** The same file is run by `go test ./internal/nepali/...`: a change here is a change there. */
describe('shared Nepali validation vectors', () => {
	it.each(vectors.words)('word $input', (v) => {
		const normalized = normalizeNepali(v.input);
		expect({
			normalized,
			entryError: checkNepaliEntry(normalized),
			judgedError: checkJudgedText(normalized),
			nearDuplicateKey: nearDuplicateKey(v.input)
		}).toEqual({
			normalized: v.normalized,
			entryError: v.entryError,
			judgedError: v.judgedError,
			nearDuplicateKey: v.nearDuplicateKey
		});
	});

	it.each(vectors.texts)('text $input', (v) => {
		expect({
			normalizedText: normalizeDevanagariText(v.input),
			pii: detectPii(v.input).reasons,
			spam: detectSpam(v.input)
		}).toEqual({ normalizedText: v.normalizedText, pii: v.pii, spam: v.spam });
	});
});
