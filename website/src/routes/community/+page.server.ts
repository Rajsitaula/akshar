import type { PageServerLoad } from './$types';
import { getContributionService } from '$lib/server/contributions';

export const load: PageServerLoad = async () => {
	const service = getContributionService();
	const [stats, recentVerified] = await Promise.all([
		service.getStats(),
		service.listPublicContributions({ status: 'verified', kind: 'all', limit: 10, offset: 0 })
	]);

	return {
		stats,
		recentVerified
	};
};
