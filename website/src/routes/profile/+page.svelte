<script lang="ts">
	import { onMount, untrack } from 'svelte';
	import { page } from '$app/state';
	import { goto } from '$app/navigation';
	import type { PageData } from './$types';
	import { cancelDeletion, getMe, getMyPoints, listMySubmissions, type Points } from '$lib/client/api';
	import {
		authResultMessage,
		badgeProgress,
		describeError,
		formatDate,
		signInPath,
		type EarnedBadge,
		type LedgerRow,
		type Me,
		type MySubmission
	} from '$lib/client/account';
	import { PagedList } from '$lib/client/pagedList.svelte';
	import { session } from '$lib/client/session.svelte';
	import AccountsUnavailable from '$lib/components/account/AccountsUnavailable.svelte';
	import BadgeGrid from '$lib/components/account/BadgeGrid.svelte';
	import ContributionsPanel from '$lib/components/account/ContributionsPanel.svelte';
	import ExportButton from '$lib/components/account/ExportButton.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import PointsPanel from '$lib/components/account/PointsPanel.svelte';
	import PointsSummary from '$lib/components/account/PointsSummary.svelte';
	import PrivacyPanel from '$lib/components/account/PrivacyPanel.svelte';
	import RecordingsPanel from '$lib/components/account/RecordingsPanel.svelte';
	import SignInPanel from '$lib/components/account/SignInPanel.svelte';
	import Tabs from '$lib/components/account/Tabs.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	const TAB_IDS = ['dashboard', 'contributions', 'points', 'voice', 'signin', 'privacy'] as const;
	type TabId = (typeof TAB_IDS)[number];
	/** Enough for the lower badges; a longer history only makes a count a minimum. */
	const PROGRESS_PAGES = 5;

	let { data }: { data: PageData } = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let active = $state<TabId>(
		untrack(() => TAB_IDS.find((id) => id === page.url.searchParams.get('tab')) ?? 'dashboard')
	);
	/** Why linking a provider failed; the callback puts it in the address. */
	const authFailure = untrack(() => page.url.searchParams.get('auth'));
	let me = $state.raw<Me | null>(null);
	let points = $state.raw<Points | null>(null);
	let error = $state.raw<unknown>(null);
	let busy = $state(false);
	let deletionDue = $state<string | null>(null);

	const submissions = new PagedList<MySubmission>(listMySubmissions);
	const ledger = new PagedList<LedgerRow>(async (cursor) => {
		points = await getMyPoints(cursor);
		return { items: points.ledger, nextCursor: points.nextCursor };
	});

	const pendingDeletion = $derived(me?.status === 'deletion_pending');
	const badges = $derived(badgeProgress((points?.badges ?? []) as unknown as EarnedBadge[], submissions.items));
	const badgesComplete = $derived(submissions.loaded && submissions.cursor === null);
	const tabs = $derived<{ id: TabId; label: string }[]>([
		{ id: 'dashboard', label: t('Dashboard', 'ड्यासबोर्ड') },
		{ id: 'contributions', label: t('My contributions', 'मेरा योगदान') },
		{ id: 'points', label: t('Points and badges', 'अंक र पदक') },
		{ id: 'voice', label: t('My recordings', 'मेरा रेकर्ड') },
		{ id: 'signin', label: t('Sign-in and sessions', 'साइन इन र सत्र') },
		{ id: 'privacy', label: t('Privacy and data', 'गोपनीयता र डेटा') }
	]);

	async function load() {
		error = null;
		try {
			me = (await getMe()).user as unknown as Me;
		} catch (failure) {
			error = failure;
			session.noteFailure(failure);
			return;
		}
		if (me.status === 'active') void Promise.all([ledger.reload(), submissions.fill(PROGRESS_PAGES)]);
	}

	onMount(async () => {
		await session.start(data.apiConfigured);
		if (session.user) await load();
	});

	function select(id: TabId) {
		active = id;
		void goto(id === 'dashboard' ? '/profile' : `/profile?tab=${id}`, {
			shallow: true,
			replace: true,
			state: page.state
		});
	}

	async function run(action: () => Promise<void>) {
		busy = true;
		error = null;
		try {
			await action();
		} catch (failure) {
			error = failure;
			session.noteFailure(failure);
		} finally {
			busy = false;
		}
	}

	const keepAccount = () =>
		run(async () => {
			await cancelDeletion();
			await session.refresh();
			await load();
		});
</script>

<svelte:head>
	<title>{t('Your profile: Akshar', 'तपाईंको प्रोफाइल: अक्षर')}</title>
	<meta name="robots" content="noindex" />
</svelte:head>

<div class="container profile">
	{#if deletionDue}
		<h1>{t('Your account is scheduled for deletion', 'तपाईंको खाता मेटाउने तालिकामा छ')}</h1>
		<p>
			{t(
				`You are signed out everywhere. The account is erased after ${formatDate(deletionDue, 'en', true)} (Nepal time). To keep it, sign in before then and choose Keep my account.`,
				`तपाईं सबै ठाउँबाट साइन आउट हुनुभयो। ${formatDate(deletionDue, 'ne', true)} (नेपाली समय) पछि खाता मेटिन्छ। कायम राख्न त्यसअघि साइन इन गरेर "मेरो खाता कायम राख्नुहोस्" रोज्नुहोस्।`
			)}
		</p>
		<div class="row-wrap">
			<a class="btn btn-outline" href="/">{t('Go to the home page', 'गृहपृष्ठमा जानुहोस्')}</a>
		</div>
	{:else if !session.ready}
		<h1>{t('Your profile', 'तपाईंको प्रोफाइल')}</h1>
		<p class="wait" role="status">{t('Loading your profile.', 'प्रोफाइल लोड हुँदै।')}</p>
		<noscript><p>{t('This page needs JavaScript.', 'यो पृष्ठलाई JavaScript चाहिन्छ।')}</p></noscript>
	{:else if !session.accountsAvailable}
		<h1>{t('Your profile', 'तपाईंको प्रोफाइल')}</h1>
		<AccountsUnavailable />
	{:else if !session.user}
		<h1>{t('Your profile', 'तपाईंको प्रोफाइल')}</h1>
		<p>
			{t(
				'Sign in to see your contributions, points, recordings and privacy settings.',
				'आफ्ना योगदान, अंक, रेकर्ड र गोपनीयता सेटिङ हेर्न साइन इन गर्नुहोस्।'
			)}
		</p>
		<div>
			<a class="btn btn-primary" href={signInPath(active === 'dashboard' ? '/profile' : `/profile?tab=${active}`)}>
				{t('Sign in', 'साइन इन')}
			</a>
		</div>
	{:else}
		<header>
			<div>
				<h1>{me?.displayName ?? session.user.displayName ?? t('Your profile', 'तपाईंको प्रोफाइल')}</h1>
				{#if me}
					<p class="who">
						<span>
							{me.leaderboardName
								? t(`Pseudonym: ${me.leaderboardName}`, `उपनाम: ${me.leaderboardName}`)
								: t('No public pseudonym', 'सार्वजनिक उपनाम छैन')}
						</span>
						<span class="badge" class:badge-forest={!pendingDeletion} class:badge-amber={pendingDeletion}>
							{pendingDeletion ? t('Deletion scheduled', 'मेटाउने तालिकामा') : t('Active account', 'सक्रिय खाता')}
						</span>
						<span>{t('Since', 'सुरु')} {formatDate(me.createdAt, prefs.locale)}</span>
					</p>
				{/if}
			</div>
			<div class="row-wrap">
				{#if session.isModerator}
					<a class="btn btn-ghost btn-sm" href="/moderate">{t('Moderate', 'मोडरेसन')}</a>
				{/if}
				<button type="button" class="btn btn-ghost btn-sm" disabled={busy} onclick={() => run(() => session.signOut())}>
					{t('Sign out', 'साइन आउट')}
				</button>
			</div>
		</header>

		{#if authFailure}<Notice kind="error">{authResultMessage(authFailure, prefs.locale)}</Notice>{/if}
		{#if error}
			<Notice kind="error">
				{describeError(error, prefs.locale)}
				{#if !me}
					<button type="button" class="btn btn-outline btn-sm" onclick={load}>
						{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
					</button>
				{/if}
			</Notice>
		{/if}

		{#if me && pendingDeletion}
			<section class="stack-sm" aria-labelledby="pending-title">
				<h2 id="pending-title">{t('This account will be deleted', 'यो खाता मेटिनेछ')}</h2>
				<p>
					{me.deletionDue
						? t(
								`Everything is erased after ${formatDate(me.deletionDue, 'en', true)} (Nepal time). Until then you can keep the account.`,
								`${formatDate(me.deletionDue, 'ne', true)} (नेपाली समय) पछि सबै मेटिन्छ। त्यसअघि खाता कायम राख्न सकिन्छ।`
							)
						: t('Until it is erased you can keep the account.', 'मेटिनुअघि खाता कायम राख्न सकिन्छ।')}
				</p>
				<div>
					<button type="button" class="btn btn-primary" disabled={busy} onclick={keepAccount}>
						{t('Keep my account', 'मेरो खाता कायम राख्नुहोस्')}
					</button>
				</div>
				<ExportButton />
			</section>
			<SignInPanel sessionsOnly />
		{:else if me}
			<Tabs {tabs} {active} label={t('Profile sections', 'प्रोफाइल खण्ड')} onselect={select} />
			<div class="panel" role="tabpanel" id="panel-{active}" aria-labelledby="tab-{active}" tabindex="0">
				{#if active === 'dashboard'}
					<div class="stack-lg">
						<PointsSummary {points} />
						{#if ledger.error}<Notice kind="error">{describeError(ledger.error, prefs.locale)}</Notice>{/if}
						<div class="row-wrap">
							<a class="btn btn-primary" href="/playground">{t('Open the Playground', 'प्रयोगशाला खोल्नुहोस्')}</a>
							<a class="btn btn-outline" href="/voice" data-sveltekit-reload>
								{t('Record in the Voice Lab', 'स्वर प्रयोगशालामा रेकर्ड गर्नुहोस्')}
							</a>
						</div>
						<section class="stack-md" aria-labelledby="dash-badges">
							<h2 id="dash-badges">{t('Badges', 'पदक')}</h2>
							<BadgeGrid {badges} complete={badgesComplete} />
						</section>
					</div>
				{:else if active === 'contributions'}
					<ContributionsPanel
						list={submissions}
						onpointschange={() => void ledger.reload()}
						onshowvoice={() => select('voice')}
					/>
				{:else if active === 'points'}
					<PointsPanel {points} {ledger} {badges} {badgesComplete} {me} onmechange={(next) => (me = next)} />
				{:else if active === 'voice'}
					<RecordingsPanel
						onchange={() => void Promise.all([ledger.reload(), submissions.fill(PROGRESS_PAGES)])}
					/>
				{:else if active === 'signin'}
					<SignInPanel />
				{:else}
					<PrivacyPanel
						{me}
						onmechange={(next) => (me = next)}
						ondeletion={(due) => {
							deletionDue = due;
							session.clear();
						}}
					/>
				{/if}
			</div>
		{:else if !error}
			<p class="wait" role="status">{t('Loading your profile.', 'प्रोफाइल लोड हुँदै।')}</p>
		{/if}
	{/if}
</div>

<style>
	.profile {
		padding-top: 2.5rem;
		padding-bottom: 4rem;
		max-width: 68rem;
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 1.25rem;
	}

	h1,
	p {
		margin: 0;
	}

	.profile > p,
	section > p {
		max-width: var(--prose-max);
	}

	header {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-start;
		justify-content: space-between;
		gap: 0.75rem 1.5rem;
	}

	header > div {
		min-width: 0;
	}

	.who {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.3rem 0.9rem;
		margin-top: 0.4rem;
		color: var(--ink-muted);
		font-size: 0.93rem;
		overflow-wrap: anywhere;
	}

	.wait {
		min-height: 20rem;
		color: var(--ink-muted);
	}

	.panel {
		padding-top: 0.75rem;
		min-height: 24rem;
	}
</style>
