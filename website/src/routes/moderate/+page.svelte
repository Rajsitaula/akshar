<script lang="ts">
	import { onMount } from 'svelte';
	import type { PageData } from './$types';
	import { signInPath } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import AccountsUnavailable from '$lib/components/account/AccountsUnavailable.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import Tabs from '$lib/components/account/Tabs.svelte';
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

	const tabs = $derived<{ id: TabId; label: string }[]>(
		session.isAdmin
			? [
					{ id: 'queue', label: t('Review queue', 'समीक्षा लाम') },
					{ id: 'voice_dashboard', label: t('Voice Dashboard', 'आवाज ड्यासबोर्ड') },
					{ id: 'translit_dashboard', label: t('Roman–Nepali Dataset', 'रोमन–नेपाली डेटासेट') },
					{ id: 'voice_config', label: t('Moderation & Thresholds', 'मोडरेसन र सीमा') },
					{ id: 'tasks', label: t('Tasks', 'कार्य') },
					{ id: 'snapshots', label: t('Dataset snapshots', 'सङ्ग्रह स्न्यापसट') }
				]
			: [
					{ id: 'queue', label: t('Review queue', 'समीक्षा लाम') },
					{ id: 'voice_dashboard', label: t('Voice Dashboard', 'आवाज ड्यासबोर्ड') },
					{ id: 'translit_dashboard', label: t('Roman–Nepali Dataset', 'रोमन–नेपाली डेटासेट') }
				]
	);

	onMount(() => void session.start(data.apiConfigured));
</script>

<svelte:head>
	<title>{t('Moderation: Akshar', 'मोडरेसन: अक्षर')}</title>
	<meta name="robots" content="noindex, nofollow" />
</svelte:head>

<div class="container moderate">
	<header>
		<h1>{t('Moderation', 'मोडरेसन')}</h1>
		<nav aria-label={t('Older consoles', 'पुराना कन्सोल')}>
			<a href="/admin">{t('Older Lab queue', 'पुरानो ल्याब लाम')}</a>
			<a href="/admin/vocabulary">{t('Vocabulary console', 'शब्दावली कन्सोल')}</a>
		</nav>
	</header>

	{#if !session.ready}
		<p class="wait" role="status">{t('Checking your access.', 'पहुँच जाँच्दै।')}</p>
		<noscript><p>{t('This page needs JavaScript.', 'यो पृष्ठलाई JavaScript चाहिन्छ।')}</p></noscript>
	{:else if !session.accountsAvailable}
		<AccountsUnavailable />
	{:else if !session.user}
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
			<a class="btn btn-outline" href="/admin">
				{t('Sign in as site admin (/admin)', 'साइट प्रशासकका रूपमा साइन इन (/admin)')}
			</a>
		</div>
	{:else if !session.isModerator}
		<Notice>
			{t('Your account is not a moderator account.', 'तपाईंको खाता मोडरेटर खाता होइन।')}
			<a href="/profile">{t('Open your profile', 'आफ्नो प्रोफाइल खोल्नुहोस्')}</a>
		</Notice>
	{:else}
		<Tabs {tabs} {active} label={t('Console sections', 'कन्सोल खण्ड')} onselect={(id) => (active = id)} />
		<div class="panel" role="tabpanel" id="panel-{active}" aria-labelledby="tab-{active}" tabindex="0">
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
	.moderate {
		padding-top: 2.5rem;
		padding-bottom: 4rem;
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 1.25rem;
	}

	header {
		display: flex;
		flex-wrap: wrap;
		align-items: baseline;
		justify-content: space-between;
		gap: 0.5rem 1.5rem;
	}

	h1,
	p {
		margin: 0;
	}

	nav {
		display: flex;
		flex-wrap: wrap;
		gap: 0.3rem 1.2rem;
		font-size: 0.93rem;
	}

	nav a {
		text-decoration: underline;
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
