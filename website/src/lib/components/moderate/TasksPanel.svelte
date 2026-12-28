<script lang="ts">
	import { createTask, listTasks, publishTask, retireTask, type LabTask, type TextMode } from '$lib/client/api';
	import { describeError, formatNumber, MODE_LABELS, MODES, say, type Bilingual, type Mode } from '$lib/client/account';
	import { payloadLines } from '$lib/client/payload';
	import { session } from '$lib/client/session.svelte';
	import { REGION_OPTIONS } from '$lib/vocabTaxonomy';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import { ExpressiveLoadingIndicator } from '$lib/components/m3e';

	type TaskStatus = 'draft' | 'published' | 'retired';
	interface Handled {
		id: string;
		name: string;
		status: TaskStatus;
	}

	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	/** The one text each mode shows people, and the payload field it goes into. */
	const PROMPTS: Record<Mode, { field: string; label: Bilingual }> = {
		transliteration: { field: 'roman', label: ['Romanized text to convert', 'नेपालीमा बदल्ने रोमन पाठ'] },
		reverse_transliteration: { field: 'devanagari', label: ['Nepali text to romanize', 'रोमनमा लेख्ने नेपाली पाठ'] },
		vocabulary_verify: { field: 'word', label: ['Word to check', 'जाँच्ने शब्द'] },
		word_correction: { field: 'observed', label: ['Word as it was seen', 'देखिएको शब्द'] },
		best_suggestion: { field: 'input', label: ['What was typed', 'टाइप गरिएको पाठ'] },
		translation: { field: 'sourceText', label: ['Text to translate', 'अनुवाद गर्ने पाठ'] },
		sentence_improvement: { field: 'original', label: ['Sentence to improve', 'सुधार्ने वाक्य'] },
		voice_prompt: { field: 'text', label: ['Sentence to read aloud', 'पढ्ने वाक्य'] }
	};

	let mode = $state<Mode>('transliteration');
	let taskKey = $state('');
	let prompt = $state('');
	let sourceLang = $state<'en' | 'ne'>('en');
	let offered = $state('');
	let sourceId = $state('akshar-starter');
	let variety = $state('');
	let engineVersion = $state('');
	let datasetVersion = $state('');

	let busy = $state(false);
	let error = $state.raw<unknown>(null);
	let notice = $state('');
	let handled = $state.raw<Handled[]>([]);
	let knownId = $state('');
	let liveMode = $state<TextMode>('transliteration');
	let live = $state.raw<LabTask[] | null>(null);

	async function run(action: () => Promise<void>) {
		busy = true;
		error = null;
		notice = '';
		try {
			await action();
		} catch (failure) {
			error = failure;
			session.noteFailure(failure);
		} finally {
			busy = false;
		}
	}

	function create(event: SubmitEvent) {
		event.preventDefault();
		const payload: Record<string, unknown> = { [PROMPTS[mode].field]: prompt.trim() };
		if (mode === 'translation') payload.sourceLang = sourceLang;
		if (mode === 'best_suggestion') payload.offered = offered.split('\n').map((line) => line.trim()).filter(Boolean);
		void run(async () => {
			const { task } = await createTask({
				taskKey: taskKey.trim(),
				mode,
				payload,
				sourceId: sourceId.trim(),
				variety: variety || undefined,
				engineVersion: engineVersion.trim() || undefined,
				datasetVersion: datasetVersion.trim() || undefined
			});
			handled = [{ id: task.id, name: `${task.taskKey} v${task.version}`, status: 'draft' }, ...handled];
			prompt = '';
			offered = '';
			notice = t('Draft created. Publish it when it is ready.', 'मस्यौदा बन्यो। तयार भएपछि प्रकाशित गर्नुहोस्।');
		});
	}

	const change = (id: string, name: string, status: 'published' | 'retired') =>
		run(async () => {
			await (status === 'published' ? publishTask(id) : retireTask(id));
			handled = [{ id, name, status }, ...handled.filter((task) => task.id !== id)];
			if (status === 'retired') live = live?.filter((task) => task.id !== id) ?? null;
			notice =
				status === 'published' ? t('Task published.', 'कार्य प्रकाशित भयो।') : t('Task retired.', 'कार्य हटाइयो।');
		});

	const statusText = $derived<Record<TaskStatus, string>>({
		draft: t('Draft', 'मस्यौदा'),
		published: t('Published', 'प्रकाशित'),
		retired: t('Retired', 'हटाइएको')
	});
</script>

<div class="stack-lg">
	<div aria-live="polite">{#if notice}<Notice kind="ok">{notice}</Notice>{/if}</div>
	{#if error}<Notice kind="error">{describeError(error, prefs.locale)}</Notice>{/if}

	<section class="panel-card" aria-labelledby="{uid}-new">
		<h2 id="{uid}-new">{t('New task', 'नयाँ कार्य')}</h2>
		<p>
			{t(
				'A published task never changes. Using the same key again makes a new version, and publishing that one retires the old one. Use only text whose licence is cleared.',
				'प्रकाशित कार्य बदलिँदैन। उही key फेरि प्रयोग गर्दा नयाँ संस्करण बन्छ, र त्यो प्रकाशित गर्दा पुरानो हट्छ। इजाजत स्पष्ट भएको पाठ मात्र प्रयोग गर्नुहोस्।'
			)}
		</p>
		<form class="fields" onsubmit={create}>
			<div class="form-field">
				<label for="{uid}-mode">{t('Task type', 'कार्यको प्रकार')}</label>
				<select id="{uid}-mode" bind:value={mode}>
					{#each MODES as id (id)}<option value={id}>{say(prefs.locale, MODE_LABELS[id])}</option>{/each}
				</select>
			</div>
			<div class="form-field">
				<label for="{uid}-key">{t('Task key', 'कार्यको key')}</label>
				<input
					id="{uid}-key"
					type="text"
					required
					pattern="[a-z0-9][a-z0-9\-]{'{'}1,79{'}'}"
					autocomplete="off"
					aria-describedby="{uid}-key-hint"
					bind:value={taskKey}
				/>
				<span class="form-hint" id="{uid}-key-hint">
					{t('Lower-case letters, digits and hyphens', 'साना अङ्ग्रेजी अक्षर, अङ्क र हाइफन')}
				</span>
			</div>
			<div class="form-field wide">
				<label for="{uid}-prompt">{say(prefs.locale, PROMPTS[mode].label)}</label>
				<textarea id="{uid}-prompt" rows="2" maxlength="500" required bind:value={prompt}></textarea>
			</div>
			{#if mode === 'translation'}
				<div class="form-field">
					<label for="{uid}-lang">{t('Language of the text', 'पाठको भाषा')}</label>
					<select id="{uid}-lang" bind:value={sourceLang}>
						<option value="en" lang="en">English</option>
						<option value="ne" lang="ne">नेपाली</option>
					</select>
				</div>
			{/if}
			{#if mode === 'best_suggestion'}
				<div class="form-field wide">
					<label for="{uid}-offered">{t('Suggestions, one per line (2 to 10)', 'सुझाव, प्रति लाइन एउटा (२ देखि १०)')}</label>
					<textarea id="{uid}-offered" rows="4" required bind:value={offered}></textarea>
				</div>
			{/if}
			<div class="form-field">
				<label for="{uid}-source">{t('Source ID', 'स्रोत ID')}</label>
				<input
					id="{uid}-source"
					type="text"
					required
					autocomplete="off"
					aria-describedby="{uid}-source-hint"
					bind:value={sourceId}
				/>
				<span class="form-hint" id="{uid}-source-hint">
					{t('A registered source, such as akshar-starter', 'दर्ता भएको स्रोत, जस्तै akshar-starter')}
				</span>
			</div>
			<div class="form-field">
				<label for="{uid}-variety">{t('Region (optional)', 'क्षेत्र (ऐच्छिक)')}</label>
				<select id="{uid}-variety" bind:value={variety}>
					<option value="">{t('Any', 'जुनसुकै')}</option>
					{#each REGION_OPTIONS as region (region.id)}
						<option value={region.id}>{prefs.locale === 'ne' ? region.labelNe : region.labelEn}</option>
					{/each}
				</select>
			</div>
			<div class="form-field">
				<label for="{uid}-engine">{t('Engine version (optional)', 'इन्जिन संस्करण (ऐच्छिक)')}</label>
				<input id="{uid}-engine" type="text" maxlength="40" autocomplete="off" bind:value={engineVersion} />
			</div>
			<div class="form-field">
				<label for="{uid}-dataset">{t('Dataset version (optional)', 'सङ्ग्रह संस्करण (ऐच्छिक)')}</label>
				<input id="{uid}-dataset" type="text" maxlength="40" autocomplete="off" bind:value={datasetVersion} />
			</div>
			<div class="wide">
				<button type="submit" class="btn btn-primary" disabled={busy}>
					{#if busy}
						<ExpressiveLoadingIndicator size="sm" label={t('Working', 'हुँदैछ')} />
					{/if}
					<span>{t('Create draft', 'मस्यौदा बनाउनुहोस्')}</span>
				</button>
			</div>
		</form>
	</section>

	<section class="panel-card" aria-labelledby="{uid}-handled">
		<h2 id="{uid}-handled">{t('Drafts and changes on this page', 'यस पृष्ठमा गरिएका मस्यौदा र परिवर्तन')}</h2>
		<p>
			{t(
				'The server cannot list drafts yet, so this list is lost when you leave. Note the ID of a draft you want to publish later.',
				'सर्भरले अझै मस्यौदाको सूची दिन सक्दैन, त्यसैले पृष्ठ छोडेपछि यो सूची हराउँछ। पछि प्रकाशित गर्ने मस्यौदाको ID टिप्नुहोस्।'
			)}
		</p>
		<ul>
			{#each handled as task (task.id)}
				<li>
					<div>
						<strong>{task.name}</strong> <span class="badge">{statusText[task.status]}</span>
						<code>{task.id}</code>
					</div>
					{#if task.status === 'draft'}
						<button
							type="button"
							class="btn btn-outline btn-sm"
							disabled={busy}
							onclick={() => change(task.id, task.name, 'published')}>{t('Publish', 'प्रकाशित गर्नुहोस्')}</button
						>
					{:else if task.status === 'published'}
						<button
							type="button"
							class="btn btn-ghost btn-sm"
							disabled={busy}
							onclick={() => change(task.id, task.name, 'retired')}>{t('Retire', 'हटाउनुहोस्')}</button
						>
					{/if}
				</li>
			{/each}
		</ul>
		<div class="known">
			<div class="form-field">
				<label for="{uid}-known">{t('Task ID', 'कार्य ID')}</label>
				<input id="{uid}-known" type="text" autocomplete="off" bind:value={knownId} />
			</div>
			<button
				type="button"
				class="btn btn-outline"
				disabled={busy || !knownId.trim()}
				onclick={() => change(knownId.trim(), t('Task by ID', 'ID बाट कार्य'), 'published')}
			>
				{t('Publish', 'प्रकाशित गर्नुहोस्')}
			</button>
			<button
				type="button"
				class="btn btn-ghost"
				disabled={busy || !knownId.trim()}
				onclick={() => change(knownId.trim(), t('Task by ID', 'ID बाट कार्य'), 'retired')}
			>
				{t('Retire', 'हटाउनुहोस्')}
			</button>
		</div>
	</section>

	<section class="panel-card" aria-labelledby="{uid}-live">
		<h2 id="{uid}-live">{t('Published text tasks', 'प्रकाशित पाठ कार्य')}</h2>
		<p>
			{t(
				'Up to 100 published tasks you have not answered yourself, in random order.',
				'तपाईं आफैँले उत्तर नदिएका बढीमा १०० प्रकाशित कार्य, जथाभावी क्रममा।'
			)}
		</p>
		<div class="known">
			<div class="form-field">
				<label for="{uid}-live-mode">{t('Task type', 'कार्यको प्रकार')}</label>
				<select id="{uid}-live-mode" bind:value={liveMode} onchange={() => (live = null)}>
					{#each MODES.filter((id) => id !== 'voice_prompt') as id (id)}
						<option value={id}>{say(prefs.locale, MODE_LABELS[id])}</option>
					{/each}
				</select>
			</div>
			<button
				type="button"
				class="btn btn-tonal"
				disabled={busy}
				onclick={() => run(async () => void (live = (await listTasks(liveMode, undefined, 100)).tasks))}
			>
				{#if busy}
					<ExpressiveLoadingIndicator size="sm" label={t('Loading tasks', 'कार्य लोड हुँदैछ')} />
				{/if}
				<span>{t('Show tasks', 'कार्य देखाउनुहोस्')}</span>
			</button>
		</div>
		{#if live}
			<p role="status">
				{t(`${live.length} shown`, `${formatNumber(live.length, 'ne')} वटा देखाइयो`)}
			</p>
			<ul>
				{#each live as task (task.id)}
					{@const [line] = payloadLines(task.mode, task.payload, prefs.locale)}
					<li>
						<div>
							<span lang={line?.lang ?? undefined}>{line?.value ?? ''}</span>
							<code>{task.id}</code>
						</div>
						<button
							type="button"
							class="btn btn-ghost btn-sm"
							disabled={busy}
							onclick={() => change(task.id, line?.value ?? task.id, 'retired')}>{t('Retire', 'हटाउनुहोस्')}</button
						>
					</li>
				{/each}
			</ul>
		{/if}
	</section>
</div>

<style>
	.panel-card {
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		padding: clamp(1.2rem, 2.5vw, 1.65rem);
	}

	h2 {
		margin-bottom: 0.4rem;
		font-size: var(--type-title-emphasized);
	}

	p {
		max-width: var(--prose-max);
		margin-bottom: 0.85rem;
	}

	.fields {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(16rem, 100%), 1fr));
		gap: 1rem;
		max-width: 48rem;
	}

	.wide {
		grid-column: 1 / -1;
	}

	ul {
		list-style: none;
		margin: 0 0 1rem;
		padding: 0;
	}

	li {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem 1rem;
		padding: 0.72rem 0;
		border-top: 1px solid var(--outline-hairline);
	}

	li > div {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.3rem 0.8rem;
		min-width: 0;
		overflow-wrap: anywhere;
	}

	.known {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-end;
		gap: 0.6rem;
	}

	.known .form-field {
		flex: 1 1 16rem;
		max-width: 26rem;
	}

	@media (prefers-contrast: more) {
		.panel-card {
			border-color: var(--border-control);
		}
	}
</style>
