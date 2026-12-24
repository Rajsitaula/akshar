import type { PageServerLoad } from './$types';
import { voterFingerprint } from '$lib/server/vocabHttp';
import { getVocabularyService } from '$lib/server/vocabulary';

export const load: PageServerLoad = async (event) => {
	const review = await getVocabularyService().listForReview({
		voterFingerprint: voterFingerprint(event),
		limit: 10
	});
	return { review };
};
