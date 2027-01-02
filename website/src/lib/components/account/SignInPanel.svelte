<script lang="ts">
	import { onMount } from 'svelte';
	import { listIdentities, listSessions, revokeSession, signInUrl, unlinkIdentity } from '$lib/client/api';
	import {
		describeError,
		formatDate,
		isCode,
		PROVIDER_LABELS,
		providerLabel,
		type ActiveSession,
		type Identity,
		type Provider
	} from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';
	import EmailSignIn from './EmailSignIn.svelte';
	import Notice from './Notice.svelte';
	import ReauthLink from './ReauthLink.svelte';

	/** sessionsOnly: an account awaiting deletion may still end its sessions, nothing more. */
	let { sessionsOnly = false }: { sessionsOnly?: boolean } = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const HERE = '/profile?tab=signin';

	let identities = $state.raw<Identity[] | null>(null);
	let sessions = $state.raw<ActiveSession[] | null>(null);
	let busy = $state(false);
	let error = $state.raw<unknown>(null);
	let notice = $state('');
	let reauth = $state(false);
	let removing = $state.raw<Identity | null>(null);
	let addingEmail = $state(false);

	const offered = $derived(
		(Object.keys(PROVIDER_LABELS) as Provider[]).filter(
			(provider) => session.features?.signIn[provider] && !identities?.some((item) => item.provider === provider)
		)
	);

	async function load() {
		error = null;
		try {
			const [methods, active] = await Promise.all([sessionsOnly ? null : listIdentities(), listSessions()]);
			identities = methods ? (methods.items as unknown as Identity[]) : null;
			sessions = active.items as unknown as ActiveSession[];
		} catch (failure) {
			error = failure;
			session.noteFailure(failure);
		}
	}
	onMount(load);

	async function run(action: () => Promise<void>, message: string) {
		busy = true;
		error = null;
		notice = '';
		try {
			await action();
			notice = message;
			await load();
		} catch (failure) {
			if (isCode(failure, 'recent_sign_in_required')) reauth = true;
			else error = failure;
			session.noteFailure(failure);
		} finally {
			busy = false;
			removing = null;
		}
	}

	/** The provider page answers an old sign-in with bare JSON, so it is checked here first. */
	async function link(provider: Provider) {
		busy = true;
		await session.refresh();
		busy = false;
		if (!session.user) return;
		if (!session.user.recentlySignedIn) reauth = true;
		else if (provider === 'email') addingEmail = true;
		else window.location.assign(signInUrl(provider, HERE, true));
	}

	async function emailVerified() {
		const before = session.user?.id;
		await session.refresh();
		addingEmail = false;
		if (before && session.user && session.user.id !== before) {
			// Proving control of an address signs in to the account that already has it.
			window.location.assign('/profile');
			return;
		}
		notice = t('Email sign-in was added.', 'इमेल साइन इन थपियो।');
		await load();
	}

	async function revoke(item: ActiveSession) {
		if (item.current) {
			await revokeCurrent(item);
			return;
		}
		await run(() => revokeSession(item.id), t('That session was ended.', 'त्यो सत्र अन्त्य गरियो।'));
	}

	async function revokeCurrent(item: ActiveSession) {
		busy = true;
		try {
			await revokeSession(item.id);
			session.clear();
		} catch (failure) {
			error = failure;
		} finally {
			busy = false;
		}
	}
</script>

<div class="stack-lg">
	<div aria-live="polite">{#if notice}<Notice kind="ok">{notice}</Notice>{/if}</div>
	{#if error}<Notice kind="error">{describeError(error, prefs.locale)}</Notice>{/if}
	{#if reauth}<ReauthLink returnTo={HERE} />{/if}

	{#if !sessionsOnly}
		<section class="stack-sm" aria-labelledby="methods-title">
			<h2 id="methods-title">{t('Sign-in methods', 'साइन इन माध्यम')}</h2>
			<p class="muted-copy">
				{t(
					'Link a second method so you do not lose the account if you lose the first. All of them open this same account.',
					'एउटा माध्यम गुमे पनि खाता नगुमोस् भनेर अर्को पनि जोड्नुहोस्। सबैले यही खाता खोल्छन्।'
				)}
			</p>
			{#if identities}
				<ul class="tonal-list">
					{#each identities as item (item.id)}
						<li class="account-row">
							<div>
								<strong>{providerLabel(item.provider, prefs.locale)}</strong>
								{#if item.email}<span class="meta">{item.email}</span>{/if}
								<span class="meta">
									{t('Linked', 'जोडिएको')}
									{formatDate(item.createdAt, prefs.locale)}
								</span>
							</div>
							{#if identities.length > 1}
								<button type="button" class="btn btn-ghost btn-sm" disabled={busy} onclick={() => (removing = item)}>
									{t('Remove', 'हटाउनुहोस्')}
								</button>
							{:else}
								<span class="meta">{t('Your only method', 'एक मात्र माध्यम')}</span>
							{/if}
						</li>
					{/each}
				</ul>
				{#if offered.length > 0 && !addingEmail}
					<div class="row-wrap">
						{#each offered as provider (provider)}
							<button type="button" class="btn btn-tonal" disabled={busy} onclick={() => link(provider)}>
								{t(`Link ${PROVIDER_LABELS[provider][0]}`, `${PROVIDER_LABELS[provider][1]} जोड्नुहोस्`)}
							</button>
						{/each}
					</div>
				{/if}
				{#if addingEmail}
					<div class="card email">
						<p class="muted-copy">
							{t(
								'Use an address that has no other Akshar account. If it has one, the code signs you in to that account instead.',
								'अर्को अक्षर खाता नभएको ठेगाना प्रयोग गर्नुहोस्। त्यसको छुट्टै खाता भए कोडले त्यही खातामा साइन इन गराउँछ।'
							)}
						</p>
						<EmailSignIn
							siteKey={session.features?.turnstileSiteKey ?? null}
							returnTo={HERE}
							onverified={emailVerified}
						/>
						<button type="button" class="btn btn-ghost btn-sm" onclick={() => (addingEmail = false)}>
							{t('Cancel', 'रद्द गर्नुहोस्')}
						</button>
					</div>
				{/if}
			{:else if !error}
				<p role="status">{t('Loading.', 'लोड हुँदै।')}</p>
			{/if}
		</section>
	{/if}

	<section class="stack-sm" aria-labelledby="sessions-title">
		<h2 id="sessions-title">{t('Active sessions', 'चालु सत्र')}</h2>
		<p class="muted-copy">
			{t(
				'We store no address or device details, only how and when each session started.',
				'हामी ठेगाना वा उपकरणको विवरण राख्दैनौँ, सत्र कसरी र कहिले सुरु भयो भन्ने मात्र राख्छौँ।'
			)}
		</p>
		{#if sessions}
			<ul class="tonal-list">
				{#each sessions as item (item.id)}
					<li class="account-row">
						<div>
							<strong>{providerLabel(item.authMethod, prefs.locale)}</strong>
							{#if item.current}<span class="badge badge-forest">{t('This browser', 'यही ब्राउजर')}</span>{/if}
							<span class="meta">{t('Started', 'सुरु')} {formatDate(item.createdAt, prefs.locale, true)}</span>
							<span class="meta">{t('Last used', 'पछिल्लो प्रयोग')} {formatDate(item.lastSeenAt, prefs.locale, true)}</span>
						</div>
						<button type="button" class="btn btn-ghost btn-sm" disabled={busy} onclick={() => revoke(item)}>
							{item.current ? t('Sign out', 'साइन आउट') : t('End session', 'सत्र अन्त्य गर्नुहोस्')}
						</button>
					</li>
				{/each}
			</ul>
		{/if}
	</section>
</div>

<ConfirmDialog
	bind:open={() => removing !== null, (open) => !open && (removing = null)}
	title={t('Remove this sign-in method?', 'यो साइन इन माध्यम हटाउने?')}
	confirmLabel={t('Remove method', 'माध्यम हटाउनुहोस्')}
	{busy}
	onconfirm={() => {
		const item = removing;
		if (item) void run(() => unlinkIdentity(item.id), t('The method was removed.', 'माध्यम हटाइयो।'));
	}}
>
	{#if removing}
		<p>
			{t(
				`You will no longer be able to sign in with ${PROVIDER_LABELS[removing.provider][0]}.`,
				`अब ${PROVIDER_LABELS[removing.provider][1]} बाट साइन इन गर्न मिल्ने छैन।`
			)}
		</p>
	{/if}
</ConfirmDialog>

<style>
	p {
		max-width: var(--prose-max);
	}

	h2 {
		margin: 0;
	}

	.account-row {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.6rem 1rem;
	}

	.account-row > div {
		display: flex;
		flex-wrap: wrap;
		align-items: baseline;
		gap: 0.25rem 0.9rem;
		min-width: 0;
	}

	.meta {
		color: var(--ink-muted);
		font-size: 0.9rem;
		overflow-wrap: anywhere;
	}

	.email {
		max-width: 34rem;
		display: grid;
		gap: 0.85rem;
		justify-items: start;
	}

	.email > :global(*) {
		width: 100%;
	}

	.email > button {
		width: auto;
	}
</style>
