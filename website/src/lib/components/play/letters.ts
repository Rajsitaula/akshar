/** The Nepali alphabet in six rounds of eight: each finished question or recording earns one letter. */
export const ROUND_SIZE = 8;

export const LETTERS = (
	'अ आ इ ई उ ऊ ए ऐ ओ औ अं अः क ख ग घ ङ च छ ज झ ञ ट ठ ' +
	'ड ढ ण त थ द ध न प फ ब भ म य र ल व श ष स ह क्ष त्र ज्ञ'
).split(' ');

export interface LetterRound {
	letters: string[];
	earned: number;
	/** True exactly when the last letter of a round was just earned. */
	complete: boolean;
}

/** The round on show after `count` finished questions; after the last letter it starts again. */
export function letterRound(count: number): LetterRound {
	const done = Math.max(0, Math.floor(count));
	const round = done === 0 ? 0 : Math.floor((done - 1) / ROUND_SIZE);
	const start = (round * ROUND_SIZE) % LETTERS.length;
	const earned = done - round * ROUND_SIZE;
	return {
		letters: LETTERS.slice(start, start + ROUND_SIZE),
		earned,
		complete: earned === ROUND_SIZE
	};
}
