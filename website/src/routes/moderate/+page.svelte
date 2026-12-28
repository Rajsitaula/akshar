<script lang="ts">
	import { onMount } from 'svelte';
	import type { PageData } from './$types';
	import { signInPath } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import AccountsUnavailable from '$lib/components/account/AccountsUnavailable.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import ModerationTermsPanel from '$lib/components/moderate/ModerationTermsPanel.svelte';
	import QueuePanel from '$lib/components/moderate/QueuePanel.svelte';
	import SnapshotsPanel from '$lib/components/moderate/SnapshotsPanel.svelte';
	import TasksPanel from '$lib/components/moderate/TasksPanel.svelte';
	import TranslitAdminPanel from '$lib/components/moderate/TranslitAdminPanel.svelte';
	import VoiceAdminPanel from '$lib/components/moderate/VoiceAdminPanel.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	type TabId = 'queue' | 'voice_dashboard' | 'translit_dashboard' | 'voice_config' | 'tasks' | 'snapshots';

	let { data }: { data: PageData } = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	let active = $state<TabId>('queue');

	const tabs = $derived<ConnectedButtonItem[]>(
		session.isAdmin
			? [
					{ id: 'queue', label: t('Review Queue', 'समीक्षा लाम'), lang: prefs.locale },
					{ id: 'voice_dashboard', label: t('Voice Lab', 'स्वर प्रयोगशाला'), lang: prefs.locale },
					{ id: 'translit_dashboard', label: t('Roman–Nepali Dataset', 'रोमन–नेपाली डेटासेट'), lang: prefs.locale },
					{ id: 'voice_config', label: t('Moderation & Thresholds', 'मोडरेसन र सीमा'), lang: prefs.locale },
					{ id: 'tasks', label: t('Tasks', 'कार्य'), lang: prefs.locale },
					{ id: 'snapshots', label: t('Snapshots', 'स्न्यापसट'), lang: prefs.locale }
				]
			: [
					{ id: 'queue', label: t('Review Queue', 'समीक्षा लाम'), lang: prefs.locale },
					{ id: 'voice_dashboard', label: t('Voice Lab', 'स्वर प्रयोगशाला'), lang: prefs.locale },
					{ id: 'translit_dashboard', label: t('Roman–Nepali Dataset', 'रोमन–नेपाली डेटासेट'), lang: prefs.locale }
				]
	);

	const activeTabLabel = $derived(
		tabs.find((item) => item.id === active)?.label ?? t('Moderation', 'मोडरेसन')
	);

	onMount(() => void session.start(data.apiConfigured));
</script>

<svelte:head>
	<title>{t('Moderation: Akshar', 'मोडरेसन: अक्षर')}</title>
	<meta name="robots" content="noindex, nofollow" />
</svelte:head>

<section class="mod-header">
	<div class="container mod-header-row">
		<div>
			<h1>{t('Moderation Console', 'मोडरेसन कन्सोल')}</h1>
			<p class="mod-lead">
				{t(
					'Fast, audited review for community submissions, Voice Lab recordings, and Roman–Nepali datasets.',
					'सामुदायिक योगदान, स्वर प्रयोगशाला रेकर्डिङ र रोमन–नेपाली डेटासेटको छिटो र अभिलेखबद्ध समीक्षा।'
				)}
			</p>
		</div>
		<nav aria-label={t('Older consoles', 'पुराना कन्सोल')}>
			<a href="/admin" class="btn btn-ghost btn-sm">{t('Older Lab queue', 'पुरानो ल्याब लाम')}</a>
			<a href="/admin/vocabulary" class="btn btn-ghost btn-sm">{t('Vocabulary console', 'शब्दावली कन्सोल')}</a>
		</nav>
	</div>
</section>

<div class="container moderate">
	{#if !session.ready}
		<div class="state-card loading-card" role="status" aria-live="polite">
			<ExpressiveLoadingIndicator
				size="md"
				contained={true}
				label={t('Checking access', 'पहुँच जाँच्दै')}
			/>
			<span>{t('Checking your moderator access…', 'तपाईंको मोडरेटर पहुँच जाँचिँदैछ…')}</span>
		</div>
		<noscript><p>{t('This page needs JavaScript.', 'यो पृष्ठलाई JavaScript चाहिन्छ।')}</p></noscript>
	{:else if !session.accountsAvailable}
		<AccountsUnavailable />
	{:else if !session.user}
		<section class="state-card stack-md" aria-labelledby="mod-signin-heading">
			<h2 id="mod-signin-heading">
				{t('Moderator sign-in required', 'मोडरेटर साइन इन आवश्यक छ')}
			</h2>
			<p>
				{t(
					'This console needs a moderator or site administrator session, so that every decision is audited.',
					'प्रत्येक निर्णय अभिलेखमा रहोस् भनेर यहाँ मोडरेटर वा साइट प्रशासक सत्र चाहिन्छ।'
				)}
			</p>
			<div class="row-wrap">
				{#if session.features?.signIn.google || session.features?.signIn.github || session.features?.signIn.email}
					<a class="btn btn-primary" href={signInPath('/moderate')}>{t('Sign in', 'साइन इन')}</a>
				{/if}
				<a class="btn btn-tonal" href="/admin">
					{t('Sign in as site admin (/admin)', 'साइट प्रशासकका रूपमा साइन इन (/admin)')}
				</a>
			</div>
		</section>
	{:else if !session.isModerator}
		<div class="state-card">
			<Notice>
				{t('Your account is not a moderator account.', 'तपाईंको खाता मोडरेटर खाता होइन।')}
				<a href="/profile">{t('Open your profile', 'आफ्नो प्रोफाइल खोल्नुहोस्')}</a>
			</Notice>
		</div>
	{:else}
		<div class="section-nav">
			<ConnectedButtonGroup
				items={tabs}
				value={active}
				onchange={(id) => (active = id as TabId)}
				ariaLabel={t('Console sections', 'कन्सोल खण्ड')}
				size="sm"
				variant="primary"
				wrap={true}
			/>
		</div>
		<div class="panel" role="region" id="panel-{active}" aria-label={activeTabLabel}>
			{#if active === 'queue'}
				<QueuePanel />
			{:else if active === 'voice_dashboard'}
				<VoiceAdminPanel />
			{:else if active === 'translit_dashboard'}
				<TranslitAdminPanel />
			{:else if active === 'voice_config' && session.isAdmin}
				<ModerationTermsPanel />
			{:else if active === 'tasks' && session.isAdmin}
				<TasksPanel />
			{:else if session.isAdmin}
				<SnapshotsPanel />
			{:else}
				<QueuePanel />
			{/if}
		</div>
	{/if}
</div>

<style>
	.mod-header {
		padding: clamp(1.5rem, 3vw, 2.25rem) 0 1.35rem;
		background: var(--surface-container-low);
		border-bottom: 1px solid var(--outline-hairline);
	}

	.mod-header-row {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-end;
		justify-content: space-between;
		gap: 0.85rem 1.5rem;
	}

	.mod-header h1 {
		margin: 0 0 0.25rem;
		font-size: var(--type-headline-emphasized);
	}

	.mod-lead {
		margin: 0;
		font-size: 0.95rem;
		color: var(--ink-secondary);
		max-width: 62ch;
	}

	nav {
		display: flex;
		flex-wrap: wrap;
		gap: 0.35rem;
	}

	.moderate {
		padding-top: 1.5rem;
		padding-bottom: 4.25rem;
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 1.25rem;
	}

	.section-nav {
		display: flex;
		align-items: center;
	}

	.state-card {
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		padding: clamp(1.35rem, 3vw, 2rem);
		max-width: 46rem;
	}

	.state-card h2 {
		margin: 0;
		font-size: var(--type-title-emphasized);
	}

	.state-card p {
		margin: 0;
		max-width: var(--prose-max);
	}

	.loading-card {
		display: flex;
		align-items: center;
		gap: 0.9rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.panel {
		padding-top: 0.35rem;
		min-height: 24rem;
	}

	@media (prefers-contrast: more) {
		.state-card {
			border-color: var(--border-control);
		}
	}
</style>
