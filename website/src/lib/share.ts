/**
 * What a link to the website shows when it is shared in a chat or on a social network. Each part of the
 * site has its own title, text and card, so people see what a link opens. Link readers keep no cookies, so
 * the words are always the same. Cards: scripts/brand/readme/capture.mjs ("share").
 */
export interface ShareCard {
	title: string;
	description: string;
	image: string;
}

type Entry = [card: string, title: string, description: string];

const HOME: Entry = [
	'home',
	'Akshar (अक्षर): Nepali Keyboard',
	'Type Nepali the way you speak. A free, open-source keyboard for Android that works offline, with no ads.'
];

const LAB_TEXT = 'Help improve Nepali typing. Add a word, a spelling or a sentence. No account needed.';

/** The longest matching path wins, so a new page under /lab shows the card of the lab. */
const ROUTES: Record<string, Entry> = {
	'/': HOME,
	'/keyboard': [
		'keyboard',
		'Akshar Web Keyboard',
		'Type Nepali in your browser. Romanized, Bakaman, Preeti, Unicode Phonetic and more, with nothing to install.'
	],
	'/transliteration': [
		'transliteration',
		'Roman to Nepali: Akshar',
		'Write Nepali in English letters and get it in Devanagari. Tap any word to see other choices.'
	],
	'/playground': [
		'playground',
		'Language Playground: Akshar',
		'Quick Nepali word rounds. Every checked answer helps open Nepali data. Play as a guest.'
	],
	'/voice': [
		'voice',
		'Voice Lab: Akshar',
		'Read a Nepali sentence aloud and help phones understand Nepali. For adults. You can remove your recordings anytime.'
	],
	'/lab': ['lab', 'Akshar Language Lab', LAB_TEXT],
	'/lab/dictionary': ['lab', 'Add a Nepali Word: Akshar Language Lab', LAB_TEXT],
	'/lab/sentences': ['lab', 'Add a Nepali Sentence: Akshar Language Lab', LAB_TEXT],
	'/lab/transliteration': ['lab', 'Add a Roman Spelling: Akshar Language Lab', LAB_TEXT],
	'/lab/verify': ['words', 'Check Community Entries: Akshar Language Lab', 'Look at what others added and say if it is right.'],
	'/lab/words': ['words', 'Check Words: Akshar Language Lab', 'Is it a real Nepali word? One tap to answer, and "I do not know" is fine too.'],
	'/lab/words/suggest': ['words', 'Report or Suggest a Word: Akshar Language Lab', 'Tell us about a wrong or missing Nepali word.'],
	'/download': ['download', 'Get Akshar for Android', 'Free Nepali keyboard for Android. No account, no ads, works offline.'],
	'/releases': ['download', 'Akshar Releases', 'Every version of the Akshar keyboard, with checksums to verify your download.'],
	'/changelog': ['download', "What's New in Akshar", 'What changed in each version of the Akshar keyboard.'],
	'/features': ['features', 'Akshar Features', 'Nepali calendar, stickers, emoji, themes and every common Nepali layout in one keyboard.'],
	'/community': ['community', 'Akshar Community', 'Join the people building better Nepali typing together.'],
	'/contributors': ['community', 'Akshar Contributors', 'The people and projects behind Akshar.'],
	'/support': ['community', 'Support Akshar', 'How you can help Akshar: donate, test, contribute, or spread the word.'],
	'/docs': ['docs', 'Akshar Docs', 'How Akshar works: the engine, the data, privacy and security.'],
	'/developers': ['docs', 'Akshar for Developers', 'Build Akshar, read the source and use its Nepali typing engine.'],
	'/datasets': ['data', 'Open Nepali Datasets: Akshar', 'Nepali word data, with its sources, that anyone can check.'],
	'/corpus': ['data', 'Akshar Corpus', 'The Nepali words behind Akshar, and where each list comes from.'],
	'/benchmarks': ['data', 'Akshar Benchmarks', 'How we measure Nepali typing quality, and what we have not measured yet.'],
	'/benchmark': ['data', 'Akshar Benchmarks', 'How we measure Nepali typing quality, and what we have not measured yet.'],
	'/about': ['about', 'About Akshar', 'Who makes Akshar and why: an open Nepali keyboard that belongs to everyone.'],
	'/vision': ['about', 'Our Language, Our Script: Akshar', 'Why Akshar exists and where Nepali typing should go next.'],
	'/roadmap': ['about', 'Akshar Roadmap', 'What we are building now and what comes next.'],
	'/privacy': ['privacy', 'Akshar Privacy Policy', 'What you type on your phone stays there. What the website and labs keep, in plain words.'],
	'/security': ['privacy', 'Akshar Security', 'How Akshar protects your typing, and how to report a problem privately.'],
	'/terms': ['privacy', 'Akshar Terms of Use', 'The terms for using Akshar and contributing to it.'],
	'/licenses': ['docs', 'Akshar Licences and Credits', 'The open-source work Akshar builds on.']
};

export function shareCard(pathname: string): ShareCard {
	let path = pathname.replace(/\/+$/, '');
	while (path && !ROUTES[path]) path = path.slice(0, path.lastIndexOf('/'));
	const [card, title, description] = ROUTES[path] ?? HOME;
	return { title, description, image: `/share/${card}.jpg` };
}
