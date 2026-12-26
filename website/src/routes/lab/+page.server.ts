import type { PageServerLoad } from './$types';
import { getContributionService } from '$lib/server/contributions';

export const load: PageServerLoad = async () => {
	const service = getContributionService();
	const [stats, recentVerified] = await Promise.all([
		service.getStats(),
		service.listPublicContributions({ status: 'verified', limit: 6 })
	]);
	return { stats, recentVerified };
};
