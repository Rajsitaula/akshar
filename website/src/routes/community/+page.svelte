<script lang="ts">
	import { goto } from '$app/navigation';
	import type { PageData } from './$types';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		SplitButton,
		type ConnectedButtonItem,
		type SplitButtonMenuItem
	} from '$lib/components/m3e';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { getDailyChallenges, getLeaderboard } from '$lib/client/api';

	interface Props {
		data: PageData;
	}

	interface ChallengeItem {
		id?: string;
		title?: string;
		titleEn?: string;
		titleNe?: string;
		description?: string;
		mode?: string;
		target?: number;
		progress?: number;
	}

	interface LeaderboardEntry {
		rank?: number;
		name?: string;
		leaderboardName?: string;
		handle?: string;
		points?: number;
		verifiedPoints?: number;
		verifiedCount?: number;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	const isNe = $derived(prefs.locale === 'ne');

	let period = $state<'all' | '30d'>('all');
	let challengesState = $state<'loading' | 'ready' | 'empty' | 'unavailable'>('loading');
	let challenges = $state<ChallengeItem[]>([]);

	let leaderboardState = $state<'loading' | 'ready' | 'empty' | 'unavailable'>('loading');
	let leaderboardEntries = $state<LeaderboardEntry[]>([]);

	const periodItems = $derived<ConnectedButtonItem[]>([
		{ id: 'all', label: pickText(prefs.locale, 'All time', 'सबै समय'), lang: prefs.locale },
		{ id: '30d', label: pickText(prefs.locale, 'Last 30 days', 'पछिल्लो ३० दिन'), lang: prefs.locale }
	]);

	const heroMenuItems = $derived<SplitButtonMenuItem[]>([
		{
			id: 'verify',
			label: pickText(prefs.locale, 'Review queue', 'समीक्षा लाम'),
			description: pickText(prefs.locale, 'Verify pending community entries', 'विचाराधीन सामुदायिक प्रविष्टि जाँच्नुहोस्'),
			lang: prefs.locale,
			onSelect: () => void goto('/lab/verify')
		},
		{
			id: 'words',
			label: pickText(prefs.locale, 'Word Review queue', 'शब्द समीक्षा लाम'),
			description: pickText(prefs.locale, 'Blind verification of Nepali spellings', 'नेपाली हिज्जेको निष्पक्ष प्रमाणीकरण'),
			lang: prefs.locale,
			onSelect: () => void goto('/lab/words')
		},
		{
			id: 'voice',
			label: pickText(prefs.locale, 'Voice Lab', 'स्वर प्रयोगशाला'),
			description: pickText(prefs.locale, 'Opt-in 18+ Nepali speech reading', '१८+ नेपाली बोली योगदान'),
			lang: prefs.locale,
			onSelect: () => {
				if (typeof window !== 'undefined') window.location.assign('/voice');
			}
		},
		{
			id: 'contributors',
			label: pickText(prefs.locale, 'Named contributors', 'योगदानकर्ता सूची'),
			description: pickText(prefs.locale, 'People who opted into public credit', 'सार्वजनिक आभारमा नाम राखिएका सहयोगीहरू'),
			lang: prefs.locale,
			onSelect: () => void goto('/contributors')
		}
	]);

	const pathways = $derived([
		{
			href: '/playground',
			title: pickText(prefs.locale, 'Test and report typing', 'टाइपिङ परीक्षण र सुधार'),
			desc: pickText(
				prefs.locale,
				'Try all Nepali layouts locally in your browser and send explicit corrections when a spelling misses.',
				'ब्राउजरमै सबै नेपाली लेआउट चलाएर हेर्नुहोस् र कुनै हिज्जे गलत भए स्पष्ट सहमतिसहित सुधार पठाउनुहोस्।'
			),
			action: pickText(prefs.locale, 'Open Playground', 'प्रयोगशाला खोल्नुहोस्')
		},
		{
			href: '/transliteration',
			title: pickText(prefs.locale, 'Romanized transliteration', 'रोमनाइज्ड रूपान्तरण'),
			desc: pickText(
				prefs.locale,
				'Explore how everyday spellings map to Devanagari and contribute verified pairs through the Language Lab.',
				'दैनिक रोमनाइज्ड हिज्जे कसरी देवनागरी बन्छ हेर्नुहोस् र भाषा ल्याबबाट प्रमाणित जोडी योगदान गर्नुहोस्।'
			),
			action: pickText(prefs.locale, 'Explore transliteration', 'रूपान्तरण हेर्नुहोस्')
		},
		{
			href: '/voice',
			title: pickText(prefs.locale, 'Voice Lab', 'स्वर प्रयोगशाला'),
			desc: pickText(
				prefs.locale,
				'Optional, 18+ Nepali speech reading with separate explicit consent for open speech research.',
				'१८ वर्षमाथिका लागि अलग स्पष्ट सहमतिसहित खुला नेपाली बोली अनुसन्धानमा ऐच्छिक सहभागिता।'
			),
			action: pickText(prefs.locale, 'Visit Voice Lab', 'स्वर प्रयोगशाला जानुहोस्'),
			reload: true
		},
		{
			href: '/lab/words',
			title: pickText(prefs.locale, 'Word Review queue', 'शब्द समीक्षा लाम'),
			desc: pickText(
				prefs.locale,
				'Review Nepali words blindly alongside other native speakers to verify standard spellings and regional forms.',
				'मानक हिज्जे र क्षेत्रीय रूप प्रमाणित गर्न अन्य नेपाली भाषीहरूसँगै शब्द समीक्षा गर्नुहोस्।'
			),
			action: pickText(prefs.locale, 'Review words', 'शब्द समीक्षा गर्नुहोस्')
		}
	]);

	const badges = [
		{
			name: 'पहिलो अक्षर',
			enTitle: 'First Letter',
			descEn: 'Your first accepted contribution in the Language Lab.',
			descNe: 'भाषा ल्याबमा तपाईंको पहिलो स्वीकृत योगदान।',
			icon: 'letter'
		},
		{
			name: 'शब्द साथी',
			enTitle: 'Word Companion',
			descEn: 'Consistent help verifying everyday Nepali vocabulary and spellings.',
			descNe: 'दैनिक नेपाली शब्द र हिज्जे प्रमाणीकरणमा निरन्तर सहयोग।',
			icon: 'book'
		},
		{
			name: 'भाषा सहयोगी',
			enTitle: 'Language Helper',
			descEn: 'Contributions across transliteration pairs, dictionary words, or sentences.',
			descNe: 'रूपान्तरण जोडी, शब्दकोश वा वाक्यमा बहुआयामिक योगदान।',
			icon: 'layers'
		},
		{
			name: 'स्वर साथी',
			enTitle: 'Voice Companion',
			descEn: 'Opt-in Voice Lab participation with explicit speech recording consent.',
			descNe: 'स्पष्ट सहमतिसहित स्वर प्रयोगशालामा ऐच्छिक सहभागिता।',
			icon: 'mic'
		},
		{
			name: 'वाक्य साधक',
			enTitle: 'Sentence Builder',
			descEn: 'Careful Romanized and Devanagari parallel sentences for real evaluation.',
			descNe: 'गुणस्तर मापनका लागि स्पष्ट रोमनाइज्ड र देवनागरी वाक्य योगदान।',
			icon: 'quote'
		},
		{
			name: 'अक्षर संरक्षक',
			enTitle: 'Akshar Steward',
			descEn: 'Sustained peer review and linguistic care keeping open Nepali data clean.',
			descNe: 'खुला नेपाली तथ्याङ्क शुद्ध राख्न निरन्तर सहकर्मी समीक्षा र हेरचाह।',
			icon: 'shield'
		}
	] as const;

	function extractChallenges(raw: Record<string, unknown>): ChallengeItem[] {
		const candidate = raw.challenges ?? raw.items;
		if (!Array.isArray(candidate)) return [];
		return candidate.filter((item): item is ChallengeItem => Boolean(item && typeof item === 'object'));
	}

	function extractLeaderboard(raw: Record<string, unknown>): LeaderboardEntry[] {
		const candidate = raw.items ?? raw.entries ?? raw.leaderboard;
		if (!Array.isArray(candidate)) return [];
		return candidate.filter((item): item is LeaderboardEntry => Boolean(item && typeof item === 'object'));
	}

	async function loadChallenges() {
		challengesState = 'loading';
		try {
			const result = await getDailyChallenges();
			const list = extractChallenges(result);
			challenges = list;
			challengesState = list.length > 0 ? 'ready' : 'empty';
		} catch {
			challenges = [];
			challengesState = 'unavailable';
		}
	}

	async function loadLeaderboard(selected: 'all' | '30d') {
		leaderboardState = 'loading';
		try {
			const result = await getLeaderboard(selected);
			const list = extractLeaderboard(result);
			leaderboardEntries = list;
			leaderboardState = list.length > 0 ? 'ready' : 'empty';
		} catch {
			leaderboardEntries = [];
			leaderboardState = 'unavailable';
		}
	}

	function selectPeriod(next: 'all' | '30d') {
		if (period === next) return;
		period = next;
		void loadLeaderboard(next);
	}

	function kindLabel(kind: string): string {
		if (kind === 'transliteration') return pickText(prefs.locale, 'Transliteration', 'रूपान्तरण');
		if (kind === 'dictionary') return pickText(prefs.locale, 'Dictionary', 'शब्दकोश');
		if (kind === 'sentence') return pickText(prefs.locale, 'Sentence', 'वाक्य');
		return kind;
	}

	function formatShortDate(iso: string | null): string {
		if (!iso) return '';
		try {
			return new Intl.DateTimeFormat(isNe ? 'ne-NP' : 'en-US', {
				year: 'numeric',
				month: 'short',
				day: 'numeric'
			}).format(new Date(iso));
		} catch {
			return iso.slice(0, 10);
		}
	}

	$effect(() => {
		void loadChallenges();
	});

	$effect(() => {
		void loadLeaderboard('all');
	});
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Community: Akshar', 'समुदाय: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Join the Akshar community: explore daily language challenges, contribution pathways, recognition badges, opt-in leaderboard, and recent verified Nepali work.',
			'अक्षर समुदायसँग जोडिनुहोस्: दैनिक भाषा चुनौती, योगदान माध्यम, पहिचान ब्याज, ऐच्छिक तालिका र हालै प्रमाणित नेपाली कार्यहरू हेर्नुहोस्।'
		)}
	/>
</svelte:head>

<section class="page-header community-hero">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Akshar Community', 'अक्षर समुदाय')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'An open Nepali keyboard gets better when speakers, writers, and reviewers shape it together. Every submission is explicit, peer reviewed, and dedicated to the public commons.',
				'वक्ता, लेखक र समीक्षकहरूले सँगै मिलेर काम गर्दा खुला नेपाली किबोर्ड अझ राम्रो हुन्छ। हरेक योगदान स्पष्ट, सहकर्मीद्वारा समीक्षित र सार्वजनिक हितका लागि समर्पित हुन्छ।'
			)}
		</p>
		<div class="row-wrap header-actions">
			<SplitButton
				primaryLabel={pickText(prefs.locale, 'Open Language Lab', 'भाषा ल्याब खोल्नुहोस्')}
				onPrimary={() => void goto('/lab')}
				menuItems={heroMenuItems}
				variant="primary"
				size="md"
				align="start"
				primaryLang={prefs.locale}
				toggleAriaLabel={pickText(prefs.locale, 'More contribution places', 'थप योगदान माध्यमहरू')}
				menuAriaLabel={pickText(prefs.locale, 'Community contribution shortcuts', 'सामुदायिक योगदान सर्टकटहरू')}
			/>
			<a href="/playground" class="btn btn-tonal">
				{pickText(prefs.locale, 'Open Playground', 'प्रयोगशाला खोल्नुहोस्')}
			</a>
			<a href="/contributors" class="btn btn-ghost">
				{pickText(prefs.locale, 'Named contributors', 'योगदानकर्ता सूची')}
			</a>
		</div>
	</div>
</section>

<div class="container stack-xl community-body">
	<section class="stack-md" aria-labelledby="pathways-heading">
		<div class="section-head">
			<h2 id="pathways-heading">
				{pickText(prefs.locale, 'Ways to contribute', 'योगदान गर्ने माध्यमहरू')}
			</h2>
			<p class="section-lead">
				{pickText(
					prefs.locale,
					'Choose the kind of help that fits your time. No account is required for core Language Lab contributions.',
					'आफ्नो समयअनुसार मिल्ने योगदान रोज्नुहोस्। मुख्य भाषा ल्याब योगदानका लागि खाता आवश्यक छैन।'
				)}
			</p>
		</div>

		<div class="pathway-grid">
			{#each pathways as item (item.href)}
				<article class="card pathway-card">
					<div class="stack-sm">
						<h3>{item.title}</h3>
						<p class="pathway-desc">{item.desc}</p>
					</div>
					<a
						href={item.href}
						class="text-action"
						data-sveltekit-reload={item.reload ? '' : undefined}
					>
						{item.action}
					</a>
				</article>
			{/each}
		</div>
	</section>

	<section class="stack-md" aria-labelledby="challenges-heading">
		<div class="section-head">
			<h2 id="challenges-heading">
				{pickText(prefs.locale, 'Daily language challenges', 'दैनिक भाषा चुनौतीहरू')}
			</h2>
			<p class="section-lead">
				{pickText(
					prefs.locale,
					'Small focused prompts loaded live from the Akshar community API when enabled.',
					'सक्रिय हुँदा अक्षर समुदाय API बाट प्रत्यक्ष प्राप्त हुने स-साना लक्षित अभ्यासहरू।'
				)}
			</p>
		</div>

		{#if challengesState === 'loading'}
			<div class="surface-note loading-note" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator
					size="sm"
					contained={true}
					label={pickText(prefs.locale, 'Checking daily challenges', 'दैनिक चुनौती जाँच गरिँदैछ')}
				/>
				<span>
					{pickText(
						prefs.locale,
						'Checking for active daily challenges…',
						'सक्रिय दैनिक चुनौतीहरू जाँच गरिँदैछ…'
					)}
				</span>
			</div>
		{:else if challengesState === 'ready'}
			<div class="grid-2">
				{#each challenges as challenge, idx (challenge.id ?? idx)}
					<article class="tonal-card stack-sm">
						<h3>
							{pickText(
								prefs.locale,
								challenge.titleEn ?? challenge.title ?? 'Community challenge',
								challenge.titleNe ?? challenge.title ?? 'सामुदायिक चुनौती'
							)}
						</h3>
						{#if challenge.description}
							<p class="muted-copy">{challenge.description}</p>
						{/if}
						{#if typeof challenge.target === 'number'}
							<p class="tabular meta-line">
								{pickText(prefs.locale, 'Goal', 'लक्ष्य')}: {challenge.progress ?? 0} / {challenge.target}
							</p>
						{/if}
					</article>
				{/each}
			</div>
		{:else if challengesState === 'empty'}
			<div class="surface-note">
				<p class="note-title">
					{pickText(
						prefs.locale,
						'No daily challenge is active right now.',
						'अहिले कुनै दैनिक चुनौती सक्रिय छैन।'
					)}
				</p>
				<p class="note-copy">
					{pickText(
						prefs.locale,
						'You can still help directly in the open Word Review queue or submit everyday transliteration pairs in Akshar Lab.',
						'तपाईं अहिले पनि शब्द समीक्षा लाममा सहयोग गर्न वा अक्षर ल्याबमा दैनिक रोमनाइज्ड जोडी पठाउन सक्नुहुन्छ।'
					)}
				</p>
				<a href="/lab/words" class="btn btn-outline btn-sm">
					{pickText(prefs.locale, 'Open Word Review', 'शब्द समीक्षा खोल्नुहोस्')}
				</a>
			</div>
		{:else}
			<div class="surface-note">
				<p class="note-title">
					{pickText(
						prefs.locale,
						'Daily challenges are coming with the community accounts service.',
						'दैनिक चुनौतीहरू सामुदायिक खाता सेवा सुरु भएपछि उपलब्ध हुनेछन्।'
					)}
				</p>
				<p class="note-copy">
					{pickText(
						prefs.locale,
						'Until that endpoint is live on this deployment, all contribution tasks remain open without an account in Akshar Lab.',
						'यो सेवा सक्रिय नहुँदासम्म सबै योगदान कार्यहरू खाता बिना नै अक्षर ल्याबमा खुला छन्।'
					)}
				</p>
				<a href="/lab" class="btn btn-outline btn-sm">
					{pickText(prefs.locale, 'Go to Akshar Lab', 'अक्षर ल्याबमा जानुहोस्')}
				</a>
			</div>
		{/if}
	</section>

	<section class="stack-md" aria-labelledby="badges-heading">
		<div class="section-head">
			<h2 id="badges-heading">
				{pickText(prefs.locale, 'Akshar recognition badges', 'अक्षर पहिचान ब्याजहरू')}
			</h2>
			<p class="section-lead">
				{pickText(
					prefs.locale,
					'Earned through human-reviewed contributions and never sold, boosted, or tied to donations.',
					'यी ब्याजहरू मानव समीक्षाबाट स्वीकृत योगदानमार्फत मात्र प्राप्त हुन्छन्; यिनको खरिदबिक्री वा आर्थिक सहयोगसँग कुनै सम्बन्ध हुँदैन।'
				)}
			</p>
		</div>

		<ul class="badge-grid">
			{#each badges as badge (badge.name)}
				<li class="badge-item">
					<span class="badge-icon" aria-hidden="true">
						{#if badge.icon === 'letter'}
							<svg viewBox="0 0 24 24" width="20" height="20"
								><path d="M5 19L12 5l7 14M7.5 14h9" /></svg
							>
						{:else if badge.icon === 'book'}
							<svg viewBox="0 0 24 24" width="20" height="20"
								><path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20M4 4.5A2.5 2.5 0 0 1 6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5Z" /></svg
							>
						{:else if badge.icon === 'layers'}
							<svg viewBox="0 0 24 24" width="20" height="20"
								><path d="m12 3 9 4.5-9 4.5-9-4.5L12 3Zm-9 9 9 4.5 9-4.5M3 16.5 12 21l9-4.5" /></svg
							>
						{:else if badge.icon === 'mic'}
							<svg viewBox="0 0 24 24" width="20" height="20"
								><rect x="9" y="3" width="6" height="11" rx="3" /><path d="M5 11a7 7 0 0 0 14 0M12 18v3M8 21h8" /></svg
							>
						{:else if badge.icon === 'quote'}
							<svg viewBox="0 0 24 24" width="20" height="20"
								><path d="M4 6h16M4 12h12M4 18h8" /></svg
							>
						{:else}
							<svg viewBox="0 0 24 24" width="20" height="20"
								><path d="M12 3l7 3v5c0 4.5-3 8.5-7 10-4-1.5-7-5.5-7-10V6l7-3Z" /><path d="m9 12 2 2 4-4" /></svg
							>
						{/if}
					</span>
					<div class="stack-xs">
						<strong class="badge-name" lang="ne">{badge.name}</strong>
						{#if !isNe}
							<span class="badge-en">{badge.enTitle}</span>
						{/if}
						<p class="badge-desc">{pickText(prefs.locale, badge.descEn, badge.descNe)}</p>
					</div>
				</li>
			{/each}
		</ul>
	</section>

	<section class="stack-md" aria-labelledby="leaderboard-heading">
		<div class="row-between">
			<div class="section-head">
				<h2 id="leaderboard-heading">
					{pickText(prefs.locale, 'Opt-in community leaderboard', 'ऐच्छिक सामुदायिक तालिका')}
				</h2>
				<p class="section-lead">
					{pickText(
						prefs.locale,
						'Only contributors who explicitly opt in appear here. Anonymous contributions remain equally valued.',
						'स्पष्ट सहमति दिएका योगदानकर्ताहरू मात्र यहाँ देखिन्छन्। गोप्य योगदानको मूल्य उत्तिकै उच्च हुन्छ।'
					)}
				</p>
			</div>

			<ConnectedButtonGroup
				items={periodItems}
				value={period}
				onchange={(next) => selectPeriod(next === '30d' ? '30d' : 'all')}
				ariaLabel={pickText(prefs.locale, 'Leaderboard period', 'तालिका अवधि')}
				size="sm"
				variant="primary"
			/>
		</div>

		{#if leaderboardState === 'loading'}
			<div class="surface-note loading-note" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator
					size="sm"
					contained={true}
					label={pickText(prefs.locale, 'Loading leaderboard', 'तालिका लोड हुँदैछ')}
				/>
				<span>{pickText(prefs.locale, 'Loading leaderboard…', 'तालिका लोड हुँदैछ…')}</span>
			</div>
		{:else if leaderboardState === 'ready'}
			<div class="table-wrap">
				<table>
					<thead>
						<tr>
							<th>{pickText(prefs.locale, 'Rank', 'स्थान')}</th>
							<th>{pickText(prefs.locale, 'Contributor', 'योगदानकर्ता')}</th>
							<th>{pickText(prefs.locale, 'Verified points', 'प्रमाणित अङ्क')}</th>
						</tr>
					</thead>
					<tbody>
						{#each leaderboardEntries as entry, idx (entry.handle ?? entry.leaderboardName ?? entry.name ?? idx)}
							<tr>
								<td class="tabular"><strong>{entry.rank ?? idx + 1}</strong></td>
								<td>{entry.leaderboardName ?? entry.name ?? entry.handle ?? pickText(prefs.locale, 'Contributor', 'योगदानकर्ता')}</td>
								<td class="tabular">{entry.verifiedPoints ?? entry.points ?? entry.verifiedCount ?? 0}</td>
							</tr>
						{/each}
					</tbody>
				</table>
			</div>
		{:else if leaderboardState === 'empty'}
			<div class="surface-note">
				<p class="note-title">
					{pickText(
						prefs.locale,
						'No opted-in contributors are listed for this period yet.',
						'यस अवधिका लागि सहमति दिएका योगदानकर्ताहरू अझै सूचीकृत भएका छैनन्।'
					)}
				</p>
				<p class="note-copy">
					{pickText(
						prefs.locale,
						'Anonymous contributions still count toward verified Nepali datasets without attaching a public name.',
						'सार्वजनिक नाम नराखी गरिएका योगदानहरू पनि प्रमाणित नेपाली तथ्याङ्कमा समावेश हुन्छन्।'
					)}
				</p>
			</div>
		{:else}
			<div class="surface-note">
				<p class="note-title">
					{pickText(
						prefs.locale,
						'The opt-in account leaderboard is not live on this deployment yet.',
						'यो तैनाथीमा ऐच्छिक खाता तालिका अझै सक्रिय छैन।'
					)}
				</p>
				<p class="note-copy">
					{pickText(
						prefs.locale,
						'You can view verified named contributors recorded in the Language Lab database right now.',
						'भाषा ल्याब डेटाबेसमा हाल दर्ता भएका प्रमाणित योगदानकर्ताहरू अहिल्यै हेर्न सक्नुहुन्छ।'
					)}
				</p>
				<a href="/contributors" class="btn btn-outline btn-sm">
					{pickText(prefs.locale, 'View Contributors', 'योगदानकर्ता हेर्नुहोस्')}
				</a>
			</div>
		{/if}
	</section>

	<section class="stack-md" aria-labelledby="recent-heading">
		<div class="row-between">
			<div class="section-head">
				<h2 id="recent-heading">
					{pickText(prefs.locale, 'Recent verified work', 'हालै प्रमाणित कार्यहरू')}
				</h2>
				<p class="section-lead">
					{pickText(
						prefs.locale,
						'Latest verified CC0-1.0 entries from the public Language Lab ledger.',
						'सार्वजनिक भाषा ल्याबबाट हालै प्रमाणित भएका CC0-1.0 प्रविष्टिहरू।'
					)}
				</p>
			</div>
			<a href="/lab/verify?status=verified" class="text-action">
				{pickText(prefs.locale, 'Browse verified queue', 'प्रमाणित सूची हेर्नुहोस्')}
			</a>
		</div>

		{#if data.recentVerified.length === 0}
			<div class="surface-note">
				<p class="note-title">
					{pickText(
						prefs.locale,
						'No verified public entries yet in this instance.',
						'यस प्रणालीमा हालसम्म कुनै प्रमाणित सार्वजनिक प्रविष्टि छैन।'
					)}
				</p>
				<p class="note-copy">
					{pickText(
						prefs.locale,
						'Submit a word or review open items in Akshar Lab to help build the first verified set.',
						'पहिलो प्रमाणित सूची तयार गर्न अक्षर ल्याबमा शब्द थप्नुहोस् वा खुला प्रविष्टि समीक्षा गर्नुहोस्।'
					)}
				</p>
			</div>
		{:else}
			<ul class="recent-list">
				{#each data.recentVerified as item (item.id)}
					<li class="recent-row">
						<div class="recent-main">
							<span class="badge">{kindLabel(item.kind)}</span>
							<div class="recent-text">
								{#if item.romanizedInput}
									<span class="roman-input">{item.romanizedInput}</span>
								{/if}
								<strong lang="ne" class="deva-output">{item.devanagariText}</strong>
							</div>
						</div>
						<div class="recent-meta">
							<span class="tabular">
								{pickText(prefs.locale, `${item.confirmCount} confirmations`, `${item.confirmCount} पुष्टि`)}
							</span>
							{#if item.verifiedAt}
								<span>{formatShortDate(item.verifiedAt)}</span>
							{/if}
						</div>
					</li>
				{/each}
			</ul>
		{/if}
	</section>

	<section class="card support-strip" aria-labelledby="support-card-heading">
		<div class="stack-xs">
			<h2 id="support-card-heading">
				{pickText(prefs.locale, 'Help keep Akshar open', 'अक्षरलाई खुला राख्न सहयोग गर्नुहोस्')}
			</h2>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					'Akshar has no ads and no tracking. Read how support sustains infrastructure and open Nepali tools, or help through code and linguistic review.',
					'अक्षरमा न विज्ञापन छ न ट्र्याकिङ। सहयोगले पूर्वाधार र खुला नेपाली उपकरण कसरी धान्छ पढ्नुहोस्, वा कोड र भाषा समीक्षामार्फत साथ दिनुहोस्।'
				)}
			</p>
		</div>
		<a href="/support" class="btn btn-outline">
			{pickText(prefs.locale, 'Support Akshar', 'अक्षरलाई सहयोग')}
		</a>
	</section>
</div>

<style>
	.community-hero {
		background: var(--surface-container-low);
		border-bottom: 1px solid var(--outline-hairline);
	}

	.community-hero h1 {
		font-size: var(--type-headline-emphasized);
	}

	.community-body {
		padding-bottom: 4.25rem;
	}

	.stack-xl {
		display: flex;
		flex-direction: column;
		gap: 3.25rem;
	}

	.stack-xs {
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.header-actions {
		margin-top: 1.35rem;
	}

	.section-head h2 {
		margin-bottom: 0.35rem;
	}

	.section-lead {
		margin: 0;
		max-width: var(--prose-max);
		color: var(--ink-secondary);
	}

	.row-between {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-end;
		justify-content: space-between;
		gap: 1rem;
	}

	.pathway-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(255px, 100%), 1fr));
		gap: 1.1rem;
	}

	.pathway-card {
		display: flex;
		flex-direction: column;
		justify-content: space-between;
		gap: 1.35rem;
		background: var(--surface-container-low);
		border: 1px solid transparent;
		border-radius: var(--radius-2xl);
		box-shadow: none;
		padding: 1.45rem;
		transition: background-color var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.pathway-card:hover {
			background: var(--surface-container);
		}
	}

	.pathway-card h3 {
		margin: 0;
	}

	.pathway-desc,
	.muted-copy {
		margin: 0;
		font-size: 0.95rem;
		color: var(--ink-secondary);
	}

	.text-action {
		font-weight: 600;
		font-size: 0.93rem;
		align-self: flex-start;
		text-decoration: underline;
		text-underline-offset: 0.22em;
	}

	.tonal-card {
		padding: 1.4rem;
		border-radius: var(--radius-2xl);
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
	}

	.surface-note {
		padding: 1.4rem 1.55rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.55rem;
	}

	.loading-note {
		flex-direction: row;
		align-items: center;
		gap: 0.85rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.note-title {
		margin: 0;
		font-weight: 700;
		color: var(--ink-primary);
	}

	.note-copy {
		margin: 0;
		max-width: var(--prose-max);
		color: var(--ink-secondary);
		font-size: 0.94rem;
	}

	.badge-grid {
		list-style: none;
		margin: 0;
		padding: 0;
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(260px, 100%), 1fr));
		gap: 1rem;
	}

	.badge-item {
		display: flex;
		align-items: flex-start;
		gap: 0.95rem;
		padding: 1.15rem 1.25rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		border: 1px solid transparent;
	}

	.badge-icon {
		width: 42px;
		height: 42px;
		border-radius: var(--radius-md);
		background: var(--secondary-container);
		color: var(--on-secondary-container);
		display: inline-grid;
		place-items: center;
		flex-shrink: 0;
	}

	.badge-icon svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.8;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.badge-name {
		font-family: var(--font-display);
		font-size: 1.16rem;
		color: var(--ink-primary);
		line-height: 1.3;
	}

	.badge-en {
		font-size: 0.84rem;
		font-weight: 600;
		color: var(--ink-muted);
	}

	.badge-desc {
		margin: 0.12rem 0 0;
		font-size: 0.9rem;
		color: var(--ink-secondary);
	}

	.recent-list {
		list-style: none;
		margin: 0;
		padding: 0.25rem 1.25rem;
		border-radius: var(--radius-2xl);
		background: var(--surface-container-lowest);
		border: 1px solid var(--outline-hairline);
		box-shadow: var(--shadow-tonal);
	}

	.recent-row {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem 1.25rem;
		padding: 0.95rem 0;
		border-bottom: 1px solid var(--outline-hairline);
	}

	.recent-row:last-child {
		border-bottom: 0;
	}

	.recent-main {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.65rem 0.9rem;
		min-width: 0;
	}

	.recent-text {
		display: flex;
		flex-wrap: wrap;
		align-items: baseline;
		gap: 0.35rem 0.7rem;
	}

	.roman-input {
		font-family: var(--font-mono);
		font-size: 0.9rem;
		color: var(--ink-muted);
	}

	.deva-output {
		font-size: 1.06rem;
		color: var(--ink-primary);
	}

	.recent-meta {
		display: flex;
		flex-wrap: wrap;
		gap: 0.75rem;
		font-size: 0.86rem;
		color: var(--ink-muted);
	}

	.tabular {
		font-variant-numeric: tabular-nums;
	}

	.meta-line {
		margin: 0;
		font-size: 0.88rem;
		color: var(--ink-muted);
	}

	.support-strip {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 1.25rem;
		background: var(--surface-container-low);
		border-radius: var(--radius-2xl);
		border: 1px solid var(--outline-hairline);
		box-shadow: none;
		padding: clamp(1.35rem, 3vw, 1.85rem);
	}

	.support-strip h2 {
		margin: 0;
		font-size: var(--type-h2);
	}

	.support-strip p {
		max-width: 58ch;
	}

	@media (prefers-contrast: more) {
		.pathway-card,
		.badge-item,
		.tonal-card,
		.surface-note,
		.recent-list,
		.support-strip {
			border-color: var(--border-control);
		}
	}
</style>
