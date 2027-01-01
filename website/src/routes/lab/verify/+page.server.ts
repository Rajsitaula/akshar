import type { PageServerLoad } from './$types';
import { getContributionService } from '$lib/server/contributions';
import type { ContributionKind, ContributionRecord, ContributionStatus } from '$lib/server/types';
import { voterFingerprint } from '$lib/server/vocabHttp';
import { getVocabularyService } from '$lib/server/vocabulary';

export const load: PageServerLoad = async (event) => {
	const { url, locals } = event;
	const service = getContributionService();
	const rawStatus = url.searchParams.get('status') ?? 'pending';
	const rawKind = url.searchParams.get('kind') ?? 'all';

	const validStatuses = new Set(['pending', 'verified', 'rejected', 'disputed', 'all']);
	const validKinds = new Set(['transliteration', 'dictionary', 'sentence', 'all']);

	const status = (validStatuses.has(rawStatus) ? rawStatus : 'pending') as
		| ContributionStatus
		| 'all';
	const kind = (validKinds.has(rawKind) ? rawKind : 'all') as ContributionKind | 'all';

	// Server-rendered data is public too: the same restriction as GET /api/contributions applies.
	const filter = { status, kind, limit: 60 };
	const [items, words] = await Promise.all([
		locals.isAdmin
			? service.listContributions(filter)
			: (service.listPublicContributions(filter) as Promise<ContributionRecord[]>),
		getVocabularyService().listForReview({
			voterFingerprint: voterFingerprint(event),
			view: 'validated',
			limit: 60
		})
	]);

	return { items, words: words.items, initialStatus: status, initialKind: kind, isAdmin: locals.isAdmin === true };
};
