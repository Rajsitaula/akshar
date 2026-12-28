<!--
  Admin Voice Moderation Dictionary & Pipeline Thresholds (/moderate -> Moderation & Thresholds tab).
  Live editable voice_moderation_terms + live voice_pipeline_config thresholds without redeployment.
-->
<script lang="ts">
	import { onMount } from 'svelte';
	import {
		createModerationTerm,
		deleteModerationTerm,
		getVoicePipelineConfig,
		listModerationTerms,
		updateModerationTerm,
		updateVoicePipelineConfig,
		type ModerationTermCategory,
		type ModerationTermLanguage,
		type ModerationTermMatchMode,
		type ModerationTermSeverity,
		type VoiceModerationTerm,
		type VoicePipelineConfig
	} from '$lib/client/api';
	import { describeError, formatNumber } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const num = (v: number) => formatNumber(v, prefs.locale);

	// Pipeline config state
	let config = $state<VoicePipelineConfig>({
		werHighMax: 0.1,
		werNormalMax: 0.3,
		werPriorityMax: 0.5,
		minPositiveReviews: 2,
		difficultPositiveReviews: 3,
		maxRecordingsPerPrompt: 15,
		maxSpeakerSharePct: 15,
		minReviewMs: 1500
	});
	let configLoading = $state(true);
	let configSaving = $state(false);
	let configSaved = $state('');
	let configError = $state<string | null>(null);
	let configApiError = $state.raw<unknown>(null);

	// Moderation terms state
	let terms = $state<VoiceModerationTerm[]>([]);
	let termsLoading = $state(true);
	let termsError = $state.raw<unknown>(null);
	let termFeedback = $state('');
	let termBusyId = $state<string | null>(null);

	let searchQuery = $state('');
	let filterLang = $state<ModerationTermLanguage | ''>('');

	const langFilterItems = $derived<ConnectedButtonItem[]>([
		{ id: '', label: t('All', 'सबै'), lang: prefs.locale },
		{ id: 'ne_deva', label: 'ne_deva', lang: 'en' },
		{ id: 'ne_roman', label: 'ne_roman', lang: 'en' },
		{ id: 'hi', label: 'hi', lang: 'en' },
		{ id: 'en', label: 'en', lang: 'en' }
	]);

	// New term form
	let newTerm = $state('');
	let newLanguage = $state<ModerationTermLanguage>('ne_deva');
	let newCategory = $state<ModerationTermCategory>('profanity');
	let newSeverity = $state<ModerationTermSeverity>('quarantine');
	let newMatchMode = $state<ModerationTermMatchMode>('word');
	let newNotes = $state('');
	let addingTerm = $state(false);

	const filteredTerms = $derived.by(() => {
		const q = searchQuery.trim().toLowerCase();
		return terms.filter((item) => {
			if (filterLang && item.language !== filterLang) return false;
			if (!q) return true;
			return (
				item.term.toLowerCase().includes(q) ||
				(item.notes ?? '').toLowerCase().includes(q) ||
				item.category.toLowerCase().includes(q)
			);
		});
	});

	async function loadConfig() {
		configLoading = true;
		configApiError = null;
		try {
			const res = await getVoicePipelineConfig();
			if (res?.config) {
				config = { ...config, ...res.config };
			}
		} catch (error) {
			configApiError = error;
			session.noteFailure(error);
		} finally {
			configLoading = false;
		}
	}

	async function saveConfig(event: SubmitEvent) {
		event.preventDefault();
		configError = null;
		configApiError = null;
		configSaved = '';

		if (
			!(
				config.werHighMax > 0 &&
				config.werHighMax < config.werNormalMax &&
				config.werNormalMax < config.werPriorityMax &&
				config.werPriorityMax <= 1
			)
		) {
			configError = t(
				'WER thresholds must satisfy 0 < High < Normal < Priority <= 1.',
				'WER सीमाहरू 0 < उच्च < सामान्य < प्राथमिकता <= 1 क्रममा हुनुपर्छ।'
			);
			return;
		}

		configSaving = true;
		try {
			const res = await updateVoicePipelineConfig({
				werHighMax: Number(config.werHighMax),
				werNormalMax: Number(config.werNormalMax),
				werPriorityMax: Number(config.werPriorityMax),
				minPositiveReviews: Math.round(Number(config.minPositiveReviews)),
				difficultPositiveReviews: Math.round(Number(config.difficultPositiveReviews)),
				maxRecordingsPerPrompt: Math.round(Number(config.maxRecordingsPerPrompt)),
				maxSpeakerSharePct: Number(config.maxSpeakerSharePct),
				minReviewMs: Math.round(Number(config.minReviewMs))
			});
			if (res?.config) config = { ...config, ...res.config };
			configSaved = t('Pipeline thresholds updated live.', 'पाइपलाइन सीमाहरू तुरुन्त अद्यावधिक भए।');
		} catch (error) {
			configApiError = error;
			session.noteFailure(error);
		} finally {
			configSaving = false;
		}
	}

	async function loadTerms() {
		termsLoading = true;
		termsError = null;
		try {
			terms = (await listModerationTerms()).terms ?? [];
		} catch (error) {
			termsError = error;
			session.noteFailure(error);
		} finally {
			termsLoading = false;
		}
	}

	async function handleAddTerm(event: SubmitEvent) {
		event.preventDefault();
		const cleaned = newTerm.normalize('NFC').trim();
		if (cleaned.length < 2 || addingTerm) return;
		addingTerm = true;
		termsError = null;
		termFeedback = '';
		try {
			const res = await createModerationTerm({
				term: cleaned,
				language: newLanguage,
				category: newCategory,
				severity: newSeverity,
				matchMode: newMatchMode,
				active: true,
				notes: newNotes.trim() || undefined
			});
			if (res?.term) {
				terms = [res.term, ...terms];
			} else {
				await loadTerms();
			}
			newTerm = '';
			newNotes = '';
			termFeedback = t('Moderation term added.', 'मोडरेसन शब्द थपियो।');
		} catch (error) {
			termsError = error;
			session.noteFailure(error);
		} finally {
			addingTerm = false;
		}
	}

	async function toggleTermActive(item: VoiceModerationTerm) {
		if (termBusyId) return;
		termBusyId = item.id;
		termsError = null;
		termFeedback = '';
		try {
			const res = await updateModerationTerm(item.id, { active: !item.active });
			terms = terms.map((row) => (row.id === item.id ? (res?.term ?? { ...row, active: !row.active }) : row));
		} catch (error) {
			termsError = error;
			session.noteFailure(error);
		} finally {
			termBusyId = null;
		}
	}

	async function toggleTermSeverity(item: VoiceModerationTerm) {
		if (termBusyId) return;
		termBusyId = item.id;
		termsError = null;
		const next: ModerationTermSeverity = item.severity === 'quarantine' ? 'flag' : 'quarantine';
		try {
			const res = await updateModerationTerm(item.id, { severity: next });
			terms = terms.map((row) => (row.id === item.id ? (res?.term ?? { ...row, severity: next }) : row));
		} catch (error) {
			termsError = error;
			session.noteFailure(error);
		} finally {
			termBusyId = null;
		}
	}

	async function removeTerm(item: VoiceModerationTerm) {
		if (termBusyId) return;
		termBusyId = item.id;
		termsError = null;
		termFeedback = '';
		try {
			await deleteModerationTerm(item.id);
			terms = terms.filter((row) => row.id !== item.id);
			termFeedback = t('Moderation term deleted.', 'मोडरेसन शब्द मेटाइयो।');
		} catch (error) {
			termsError = error;
			session.noteFailure(error);
		} finally {
			termBusyId = null;
		}
	}

	onMount(() => {
		void loadConfig();
		void loadTerms();
	});
</script>

<div class="config-panel stack-lg">
	<!-- 1. Voice Pipeline Thresholds Form -->
	<section class="card stack-md" aria-labelledby="{uid}-cfg">
		<div class="section-head">
			<div>
				<h2 id="{uid}-cfg">{t('Voice Pipeline Thresholds', 'आवाज पाइपलाइन सीमाहरू')}</h2>
				<p class="muted">
					{t(
						'Changes apply live to ASR confidence routing, human verification consensus, diversity caps, and anti-abuse checks.',
						'परिवर्तनहरू ASR विश्वास वर्गीकरण, मानव प्रमाणीकरण सहमति, विविधता सीमा र दुरुपयोग रोकथाममा तुरुन्त लागू हुन्छन्।'
					)}
				</p>
			</div>
		</div>

		{#if configLoading}
			<div class="loading-row" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading configuration', 'सेटिङ लोड हुँदैछ')} />
				<span>{t('Loading pipeline configuration…', 'पाइपलाइन सेटिङ लोड हुँदैछ…')}</span>
			</div>
		{:else}
			<form class="stack-md" onsubmit={saveConfig}>
				<div class="cfg-grid">
					<div class="form-field">
						<label for="{uid}-wer-high">{t('High-confidence max WER', 'उच्च विश्वास अधिकतम WER')}</label>
						<input id="{uid}-wer-high" type="number" step="0.01" min="0.01" max="0.95" bind:value={config.werHighMax} required />
						<span class="form-hint">{t('Default: 0.10 (10%)', 'पूर्वनिर्धारित: 0.10 (10%)')}</span>
					</div>

					<div class="form-field">
						<label for="{uid}-wer-norm">{t('Normal tier max WER', 'सामान्य स्तर अधिकतम WER')}</label>
						<input id="{uid}-wer-norm" type="number" step="0.01" min="0.02" max="0.98" bind:value={config.werNormalMax} required />
						<span class="form-hint">{t('Default: 0.30 (30%)', 'पूर्वनिर्धारित: 0.30 (30%)')}</span>
					</div>

					<div class="form-field">
						<label for="{uid}-wer-prio">{t('Priority review max WER', 'प्राथमिकता समीक्षा अधिकतम WER')}</label>
						<input id="{uid}-wer-prio" type="number" step="0.01" min="0.05" max="1" bind:value={config.werPriorityMax} required />
						<span class="form-hint">{t('Default: 0.50 (>50% routes to suspicious)', 'पूर्वनिर्धारित: 0.50 (>50% संदिग्ध समीक्षामा)')}</span>
					</div>

					<div class="form-field">
						<label for="{uid}-min-pos">{t('Min positive human reviews', 'न्यूनतम सकारात्मक मानव समीक्षा')}</label>
						<input id="{uid}-min-pos" type="number" step="1" min="2" max="5" bind:value={config.minPositiveReviews} required />
						<span class="form-hint">{t('Default: 2 independent reviewers', 'पूर्वनिर्धारित: २ स्वतन्त्र समीक्षक')}</span>
					</div>

					<div class="form-field">
						<label for="{uid}-diff-pos">{t('Difficult / priority reviews', 'कठिन / प्राथमिकता समीक्षा')}</label>
						<input id="{uid}-diff-pos" type="number" step="1" min="2" max="7" bind:value={config.difficultPositiveReviews} required />
						<span class="form-hint">{t('Default: 3 independent reviewers', 'पूर्वनिर्धारित: ३ स्वतन्त्र समीक्षक')}</span>
					</div>

					<div class="form-field">
						<label for="{uid}-max-prompt">{t('Max recordings per prompt', 'प्रति वाक्य अधिकतम रेकर्डिङ')}</label>
						<input id="{uid}-max-prompt" type="number" step="1" min="1" max="500" bind:value={config.maxRecordingsPerPrompt} required />
						<span class="form-hint">{t('Default: 15 distinct speakers', 'पूर्वनिर्धारित: १५ वक्ता')}</span>
					</div>

					<div class="form-field">
						<label for="{uid}-spk-cap">{t('Speaker dominance cap (%)', 'एकल वक्ता अधिकतम अंश (%)')}</label>
						<input id="{uid}-spk-cap" type="number" step="0.5" min="1" max="100" bind:value={config.maxSpeakerSharePct} required />
						<span class="form-hint">{t('Default: 15.0%', 'पूर्वनिर्धारित: 15.0%')}</span>
					</div>

					<div class="form-field">
						<label for="{uid}-min-ms">{t('Min review duration (ms)', 'न्यूनतम समीक्षा समय (ms)')}</label>
						<input id="{uid}-min-ms" type="number" step="100" min="0" max="30000" bind:value={config.minReviewMs} required />
						<span class="form-hint">{t('Default: 1500 ms (rapid-vote guard)', 'पूर्वनिर्धारित: 1500 ms')}</span>
					</div>
				</div>

				{#if configError}<Notice kind="error">{configError}</Notice>{/if}
				{#if configApiError}<Notice kind="error">{describeError(configApiError, prefs.locale)}</Notice>{/if}
				{#if configSaved}<Notice kind="ok">{configSaved}</Notice>{/if}

				<div>
					<button type="submit" class="btn btn-primary" disabled={configSaving}>
						{configSaving ? t('Saving…', 'सुरक्षित हुँदैछ…') : t('Save pipeline thresholds', 'पाइपलाइन सीमा सुरक्षित गर्नुहोस्')}
					</button>
				</div>
			</form>
		{/if}
	</section>

	<!-- 2. Editable Moderation Terms Dictionary -->
	<section class="card stack-md" aria-labelledby="{uid}-terms">
		<div>
			<h2 id="{uid}-terms">{t('Voice Moderation Terms Dictionary', 'आवाज मोडरेसन शब्दकोश')}</h2>
			<p class="muted">
				{t(
					'Editable profanity, harassment, sexual, threat, and spam rules checked across Nepali Devanagari, Romanized Nepali, Hindi, and English transcripts.',
					'नेपाली देवनागरी, रोमनाइज्ड नेपाली, हिन्दी र अङ्ग्रेजी पाठमा जाँचिने अपशब्द, दुर्व्यवहार, धम्की र स्प्याम नियमहरू।'
				)}
			</p>
		</div>

		<!-- Add Term Form -->
		<form class="add-term-form card-subtle" onsubmit={handleAddTerm}>
			<div class="form-field">
				<label for="{uid}-term">{t('Term / phrase', 'शब्द / वाक्यांश')}</label>
				<input
					id="{uid}-term"
					type="text"
					required
					minlength="2"
					maxlength="120"
					placeholder={t('Enter word or phrase…', 'शब्द वा वाक्यांश लेख्नुहोस्…')}
					bind:value={newTerm}
				/>
			</div>
			<div class="form-field">
				<label for="{uid}-lang">{t('Language', 'भाषा')}</label>
				<select id="{uid}-lang" bind:value={newLanguage}>
					<option value="ne_deva">{t('Nepali (Devanagari)', 'नेपाली (देवनागरी)')}</option>
					<option value="ne_roman">{t('Nepali (Romanized)', 'नेपाली (रोमनाइज्ड)')}</option>
					<option value="hi">{t('Hindi', 'हिन्दी')}</option>
					<option value="en">{t('English', 'अङ्ग्रेजी')}</option>
				</select>
			</div>
			<div class="form-field">
				<label for="{uid}-cat">{t('Category', 'श्रेणी')}</label>
				<select id="{uid}-cat" bind:value={newCategory}>
					<option value="profanity">profanity</option>
					<option value="harassment">harassment</option>
					<option value="sexual">sexual</option>
					<option value="threat">threat</option>
					<option value="spam">spam</option>
				</select>
			</div>
			<div class="form-field">
				<label for="{uid}-sev">{t('Severity', 'गम्भीरता')}</label>
				<select id="{uid}-sev" bind:value={newSeverity}>
					<option value="quarantine">quarantine</option>
					<option value="flag">flag</option>
				</select>
			</div>
			<div class="form-field">
				<label for="{uid}-mode">{t('Match mode', 'मिलान विधि')}</label>
				<select id="{uid}-mode" bind:value={newMatchMode}>
					<option value="word">word</option>
					<option value="stem">stem</option>
					<option value="obfuscated">obfuscated</option>
				</select>
			</div>
			<div class="form-field">
				<label for="{uid}-notes">{t('Notes (optional)', 'टिप्पणी (ऐच्छिक)')}</label>
				<input id="{uid}-notes" type="text" maxlength="300" bind:value={newNotes} />
			</div>
			<div class="add-btn-wrap">
				<button type="submit" class="btn btn-primary" disabled={addingTerm || newTerm.trim().length < 2}>
					{addingTerm ? t('Adding…', 'थपिँदै…') : t('Add term', 'शब्द थप्नुहोस्')}
				</button>
			</div>
		</form>

		{#if termsError}<Notice kind="error">{describeError(termsError, prefs.locale)}</Notice>{/if}
		{#if termFeedback}<Notice kind="ok">{termFeedback}</Notice>{/if}

		<!-- Filter & Table -->
		<div class="term-filters">
			<input
				type="search"
				placeholder={t('Filter terms or notes…', 'शब्द वा टिप्पणी खोज्नुहोस्…')}
				aria-label={t('Filter moderation terms', 'मोडरेसन शब्द खोज्नुहोस्')}
				bind:value={searchQuery}
			/>
			<ConnectedButtonGroup
				items={langFilterItems}
				value={filterLang}
				onchange={(next) => (filterLang = next as ModerationTermLanguage | '')}
				ariaLabel={t('Filter by language', 'भाषाअनुसार छान्नुहोस्')}
				size="sm"
				variant="tonal"
				wrap={true}
			/>
			<span class="muted count-pill">
				{t(`${num(filteredTerms.length)} terms`, `${num(filteredTerms.length)} शब्द`)}
			</span>
		</div>

		{#if termsLoading}
			<div class="loading-row" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading moderation terms', 'मोडरेसन शब्द लोड हुँदैछ')} />
				<span>{t('Loading moderation terms…', 'मोडरेसन शब्दहरू लोड हुँदैछन्…')}</span>
			</div>
		{:else if filteredTerms.length === 0}
			<p class="muted">{t('No moderation terms match this filter.', 'कुनै मोडरेसन शब्द भेटिएन।')}</p>
		{:else}
			<div class="table-wrap">
				<table>
					<thead>
						<tr>
							<th>{t('Term', 'शब्द')}</th>
							<th>{t('Lang', 'भाषा')}</th>
							<th>{t('Category', 'श्रेणी')}</th>
							<th>{t('Severity', 'गम्भीरता')}</th>
							<th>{t('Match', 'मिलान')}</th>
							<th>{t('Status', 'अवस्था')}</th>
							<th>{t('Actions', 'कार्य')}</th>
						</tr>
					</thead>
					<tbody>
						{#each filteredTerms as item (item.id)}
							<tr class:inactive={!item.active}>
								<td>
									<strong>{item.term}</strong>
									{#if item.notes}<div class="muted small">{item.notes}</div>{/if}
								</td>
								<td><code>{item.language}</code></td>
								<td>{item.category}</td>
								<td>
									<button
										type="button"
										class={`badge-btn ${item.severity === 'quarantine' ? 'badge badge-crimson' : 'badge badge-amber'}`}
										disabled={termBusyId !== null}
										title={t('Toggle flag / quarantine', 'flag / quarantine बदल्नुहोस्')}
										onclick={() => void toggleTermSeverity(item)}
									>
										{item.severity}
									</button>
								</td>
								<td><code>{item.matchMode}</code></td>
								<td>
									<span class={item.active ? 'badge badge-forest' : 'badge'}>
										{item.active ? t('Active', 'सक्रिय') : t('Inactive', 'निष्क्रिय')}
									</span>
								</td>
								<td>
									<div class="row-wrap">
										<button
											type="button"
											class="btn btn-outline btn-sm"
											disabled={termBusyId !== null}
											onclick={() => void toggleTermActive(item)}
										>
											{item.active ? t('Disable', 'बन्द') : t('Enable', 'सक्रिय')}
										</button>
										<button
											type="button"
											class="btn btn-ghost btn-sm"
											disabled={termBusyId !== null}
											onclick={() => void removeTerm(item)}
										>
											{t('Delete', 'मेटाउनुहोस्')}
										</button>
									</div>
								</td>
							</tr>
						{/each}
					</tbody>
				</table>
			</div>
		{/if}
	</section>
</div>

<style>
	.config-panel {
		width: 100%;
		min-width: 0;
	}

	h2,
	p {
		margin: 0;
	}

	.loading-row {
		display: flex;
		align-items: center;
		gap: 0.75rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.muted {
		color: var(--ink-muted);
	}

	.small {
		font-size: var(--type-meta);
	}

	.cfg-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(220px, 100%), 1fr));
		gap: 0.9rem;
	}

	.cfg-grid input[type='number'] {
		width: 100%;
		font-family: inherit;
		font-size: 1rem;
		padding: 0.6rem 0.8rem;
		border-radius: var(--radius-md);
		border: 1px solid var(--border-control);
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		font-variant-numeric: tabular-nums;
	}

	.add-term-form {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(175px, 100%), 1fr));
		gap: 0.75rem;
		align-items: end;
	}

	.add-btn-wrap {
		display: flex;
		align-items: flex-end;
	}

	.term-filters {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.65rem;
	}

	.term-filters input {
		flex: 1 1 15rem;
		min-height: 40px;
	}

	.count-pill {
		font-size: var(--type-meta);
		font-variant-numeric: tabular-nums;
	}

	tr.inactive {
		opacity: 0.6;
	}

	.badge-btn {
		border: 0;
		cursor: pointer;
	}
</style>
