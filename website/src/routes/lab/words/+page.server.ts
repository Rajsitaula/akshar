import type { PageServerLoad } from './$types';
import { getContributionService } from '$lib/server/contributions';
import type { ContributionRecord } from '$lib/server/types';
import { voterFingerprint } from '$lib/server/vocabHttp';
import { getVocabularyService } from '$lib/server/vocabulary';

export const load: PageServerLoad = async (event) => {
	const [review, entries] = await Promise.all([
		getVocabularyService().listForReview({ voterFingerprint: voterFingerprint(event), limit: 10 }),
		getContributionService().listPublicContributions({ status: 'pending', limit: 20 })
	]);
	return { words: review.items, entries: entries as ContributionRecord[] };
};
