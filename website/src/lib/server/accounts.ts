/**
 * Whether this deployment has the accounts API at all. Account pages read it so that a site
 * without one shows its explanation straight away, with no request that is bound to fail.
 */
export const accountsApiConfigured = (): boolean => Boolean(process.env.AKSHAR_API_ORIGIN?.trim());
