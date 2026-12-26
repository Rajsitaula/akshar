import type { PageServerLoad } from './$types';
import { accountsApiConfigured } from '$lib/server/accounts';

export const load: PageServerLoad = () => ({ apiConfigured: accountsApiConfigured() });
