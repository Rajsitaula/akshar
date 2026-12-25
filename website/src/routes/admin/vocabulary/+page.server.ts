import type { PageServerLoad } from './$types';
import { getVocabularyService } from '$lib/server/vocabulary';

export const load: PageServerLoad = async ({ locals }) => {
	if (!locals.isAdmin) return { authenticated: false, overview: null };
	return { authenticated: true, overview: await getVocabularyService().adminOverview() };
};
