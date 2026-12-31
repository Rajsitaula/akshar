<script lang="ts">
	import { untrack } from 'svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import {
		MAX_PHRASES,
		MAX_SHORTCUT_CHARS,
		MAX_TEXT_CHARS,
		searchPhrases,
		type SmartPhrase,
		type SmartPhraseDraft,
		type SmartPhraseError,
		type SmartPhraseField,
		type SmartPhraseResult
	} from './smartPhrase';

	interface Props {
		phrases: readonly SmartPhrase[];
		/** Opens the form for this phrase at once. */
		editing?: SmartPhrase | null;
		/** What the visitor selected or typed, offered as the text of a new phrase. */
		composerText: string;
		toNepali: (roman: string) => Promise<string>;
		onInsert: (phrase: SmartPhrase) => void;
		onSave: (draft: SmartPhraseDraft, id: number | null) => SmartPhraseResult;
		onDelete: (id: number) => SmartPhrase | null;
		onRestore: (phrase: SmartPhrase) => SmartPhraseResult;
		onClose: () => void;
	}

	let {
		phrases,
		editing = null,
		composerText,
		toNepali,
		onInsert,
		onSave,
		onDelete,
		onRestore,
		onClose
	}: Props = $props();

	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const uid = $props.id();
	const EMPTY: SmartPhraseDraft = { text: '', nepaliShortcut: '', romanShortcut: '' };

	let formOpen = $state(false);
	let formId = $state<number | null>(null);
	let draft = $state<SmartPhraseDraft>({ ...EMPTY });
	let error = $state<SmartPhraseError | null>(null);
	let query = $state('');
	let queryNepali = $state('');
	let deleted = $state<SmartPhrase | null>(null);
	let notice = $state('');

	const found = $derived(searchPhrases(phrases, [query, queryNepali]));

	untrack(() => {
		if (editing) openForm(editing);
	});

	$effect(() => {
		const typed = query.trim();
		queryNepali = '';
		if (!/[a-z]/i.test(typed)) return;
		let current = true;
		void toNepali(typed).then((nepali) => {
			if (current) queryNepali = nepali;
		});
		return () => {
			current = false;
		};
	});

	function openForm(phrase: SmartPhrase | null) {
		formId = phrase?.id ?? null;
		draft = phrase
			? {
					text: phrase.text,
					nepaliShortcut: phrase.nepaliShortcut ?? '',
					romanShortcut: phrase.romanShortcut ?? ''
				}
			: { ...EMPTY };
		error = null;
		deleted = null;
		notice = '';
		formOpen = true;
	}

	function submit(e: SubmitEvent) {
		e.preventDefault();
		const result = onSave($state.snapshot(draft), formId);
		if ('error' in result) {
			error = result.error;
			return;
		}
		query = '';
		formOpen = false;
	}

	function remove(phrase: SmartPhrase) {
		deleted = onDelete(phrase.id);
		notice = deleted ? '' : t('Could not delete Smart Phrase.', 'स्मार्ट वाक्यांश हटाउन सकिएन।');
	}

	function undoDelete() {
		if (!deleted) return;
		const result = onRestore(deleted);
		deleted = null;
		if ('error' in result) notice = t('Could not restore Smart Phrase', 'स्मार्ट वाक्यांश फर्काउन सकिएन');
	}

	async function convert(field: 'text' | 'nepaliShortcut') {
		const before = draft[field];
		const nepali = await toNepali(before);
		if (nepali && draft[field] === before) draft[field] = nepali;
	}

	function clearError(field: SmartPhraseField) {
		if (error && (error.field === null || error.field === field)) error = null;
	}

	function message(e: SmartPhraseError): string {
		switch (e.kind) {
			case 'emptyText':
				return t('Enter the phrase text.', 'वाक्यांश लेख्नुहोस्।');
			case 'textTooLong':
				return t(
					`Phrase can be at most ${MAX_TEXT_CHARS} characters.`,
					`वाक्यांश बढीमा ${MAX_TEXT_CHARS} अक्षरको हुन सक्छ।`
				);
			case 'noShortcut':
				return t(
					'Enter a Nepali shortcut, a Roman shortcut, or both.',
					'कम्तीमा एउटा नेपाली वा रोमन सर्टकट लेख्नुहोस्।'
				);
			case 'shortcutHasSpace':
				return t('Shortcuts cannot contain spaces.', 'सर्टकटमा खाली ठाउँ (स्पेस) राख्न मिल्दैन।');
			case 'shortcutTooLong':
				return t(
					`Shortcut can be at most ${MAX_SHORTCUT_CHARS} characters.`,
					`सर्टकट बढीमा ${MAX_SHORTCUT_CHARS} अक्षरको हुन सक्छ।`
				);
			case 'shortcutTaken': {
				const owner = e.owner.text.trim().slice(0, 40);
				return t(`Already used by "${owner}"`, `"${owner}" ले पहिले नै प्रयोग गरिसकेको छ`);
			}
			case 'tooMany':
				return t(
					`You can save up to ${MAX_PHRASES} Smart Phrases.`,
					`तपाईंले बढीमा ${MAX_PHRASES} स्मार्ट वाक्यांश सुरक्षित गर्न सक्नुहुन्छ।`
				);
			case 'notFound':
				return t('This Smart Phrase no longer exists.', 'यो स्मार्ट वाक्यांश अब उपलब्ध छैन।');
			case 'notSaved':
				return t(
					'Your browser did not allow saving this phrase.',
					'तपाईंको ब्राउजरले यो वाक्यांश सुरक्षित गर्न दिएन।'
				);
		}
	}

	function keepFocus(e: PointerEvent) {
		e.preventDefault();
	}
</script>

{#snippet fieldError(field: SmartPhraseField | null)}
	{#if error && error.field === field}
		<p class="error" role="alert">{message(error)}</p>
	{/if}
{/snippet}

{#snippet convertButton(field: 'text' | 'nepaliShortcut')}
	{#if /[a-z]/i.test(draft[field])}
		<button type="button" class="pill" onpointerdown={keepFocus} onclick={() => void convert(field)}>
			{t('Convert to Nepali', 'नेपालीमा बदल्नुहोस्')}
		</button>
	{/if}
{/snippet}

<div class="sp-panel" role="region" aria-label={t('Smart Phrase', 'स्मार्ट वाक्यांश')}>
	<div class="topbar">
		<button
			type="button"
			class="round"
			onpointerdown={keepFocus}
			onclick={() => (formOpen ? (formOpen = false) : onClose())}
			aria-label={formOpen
				? t('Back to Smart Phrases', 'स्मार्ट वाक्यांशमा फर्कनुहोस्')
				: t('Back to keyboard', 'किबोर्डमा फर्कनुहोस्')}
		>
			<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
				<path d="M19 12H5M11 6l-6 6 6 6" />
			</svg>
		</button>
		{#if formOpen}
			<strong class="title">
				{formId === null
					? t('Add Smart Phrase', 'स्मार्ट वाक्यांश थप्नुहोस्')
					: t('Edit Smart Phrase', 'स्मार्ट वाक्यांश सम्पादन गर्नुहोस्')}
			</strong>
		{:else}
			{#if phrases.length > 0}
				<input
					type="search"
					class="field"
					bind:value={query}
					autocomplete="off"
					placeholder={t('Search phrases or shortcuts', 'वाक्यांश वा सर्टकट खोज्नुहोस्')}
					aria-label={t('Search Smart Phrases', 'स्मार्ट वाक्यांश खोज्नुहोस्')}
				/>
			{:else}
				<strong class="title">{t('Smart Phrase', 'स्मार्ट वाक्यांश')}</strong>
			{/if}
			<button
				type="button"
				class="round add"
				onpointerdown={keepFocus}
				onclick={() => openForm(null)}
				aria-label={t('Add Smart Phrase', 'स्मार्ट वाक्यांश थप्नुहोस्')}
			>
				<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path d="M12 5v14M5 12h14" /></svg>
			</button>
		{/if}
	</div>

	{#if formOpen}
		<form class="body form" onsubmit={submit} novalidate>
			<div class="wide">
				<div class="label-row">
					<label for="{uid}-text">{t('Phrase', 'वाक्यांश')}</label>
					{#if !draft.text && composerText.trim()}
						<button
							type="button"
							class="pill"
							onpointerdown={keepFocus}
							onclick={() => {
								draft.text = composerText.trim();
								clearError('text');
							}}
						>
							{t('Use my text', 'मेरो पाठ राख्नुहोस्')}
						</button>
					{/if}
					{@render convertButton('text')}
				</div>
				<textarea
					id="{uid}-text"
					class="field"
					rows="2"
					autocomplete="off"
					bind:value={draft.text}
					oninput={() => clearError('text')}
					placeholder={t('Type the full phrase to insert', 'थप्न चाहेको पूरा वाक्यांश लेख्नुहोस्')}
				></textarea>
				{@render fieldError('text')}
			</div>
			<div>
				<div class="label-row">
					<label for="{uid}-ne">{t('Nepali shortcut', 'नेपाली सर्टकट')}</label>
					{@render convertButton('nepaliShortcut')}
				</div>
				<input
					id="{uid}-ne"
					class="field"
					lang="ne"
					autocomplete="off"
					bind:value={draft.nepaliShortcut}
					oninput={() => clearError('nepaliShortcut')}
					placeholder={t('e.g. मसछ', 'जस्तै: मसछ')}
				/>
				{@render fieldError('nepaliShortcut')}
			</div>
			<div>
				<div class="label-row"><label for="{uid}-en">{t('Roman shortcut', 'रोमन सर्टकट')}</label></div>
				<input
					id="{uid}-en"
					class="field"
					lang="en"
					autocomplete="off"
					autocapitalize="off"
					spellcheck="false"
					bind:value={draft.romanShortcut}
					oninput={() => clearError('romanShortcut')}
					placeholder={t('e.g. ias', 'जस्तै: ias')}
				/>
				{@render fieldError('romanShortcut')}
			</div>
			<div class="wide actions">
				<button type="submit" class="pill primary">{t('Save', 'सुरक्षित गर्नुहोस्')}</button>
				{#if error && error.field === null}
					{@render fieldError(null)}
				{:else}
					<p class="note">
						{t(
							'One shortcut is enough. Saved only in this browser.',
							'एउटा सर्टकट भए पुग्छ। यही ब्राउजरमा मात्र सुरक्षित हुन्छ।'
						)}
					</p>
				{/if}
			</div>
		</form>
	{:else}
		<div class="body">
			<div aria-live="polite">
				{#if deleted}
					<div class="undo">
						<span>{t('Smart Phrase deleted', 'स्मार्ट वाक्यांश मेटियो')}</span>
						<button type="button" class="pill" onpointerdown={keepFocus} onclick={undoDelete}>
							{t('Undo', 'फर्काउनुहोस्')}
						</button>
					</div>
				{:else if notice}
					<p class="error">{notice}</p>
				{/if}
			</div>
			{#if phrases.length === 0}
				<div class="empty">
					<strong>{t('No Smart Phrases yet', 'अहिलेसम्म स्मार्ट वाक्यांश छैन')}</strong>
					<p class="note">
						{t(
							'Save phrases you type often with a Nepali or Roman shortcut.',
							'बारम्बार टाइप गर्ने वाक्यांश नेपाली वा रोमन सर्टकटसहित सुरक्षित गर्नुहोस्।'
						)}
					</p>
					<button type="button" class="pill primary" onpointerdown={keepFocus} onclick={() => openForm(null)}>
						{t('Add Smart Phrase', 'स्मार्ट वाक्यांश थप्नुहोस्')}
					</button>
				</div>
			{:else if found.length === 0}
				<p class="note empty">{t('No matching Smart Phrases', 'मिल्ने स्मार्ट वाक्यांश भेटिएन')}</p>
			{:else}
				<ul>
					{#each found as phrase (phrase.id)}
						<li>
							<button type="button" class="insert" onpointerdown={keepFocus} onclick={() => onInsert(phrase)}>
								<span class="text">{phrase.text.trim()}</span>
								<span class="chips">
									{#if phrase.nepaliShortcut}<span lang="ne">{phrase.nepaliShortcut}</span>{/if}
									{#if phrase.romanShortcut}<span lang="en">{phrase.romanShortcut}</span>{/if}
								</span>
							</button>
							<button
								type="button"
								class="icon"
								onpointerdown={keepFocus}
								onclick={() => openForm(phrase)}
								aria-label={t('Edit Smart Phrase', 'स्मार्ट वाक्यांश सम्पादन गर्नुहोस्')}
							>
								<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
									<path d="M4 20l1-4L16 5l3 3L8 19l-4 1z" />
								</svg>
							</button>
							<button
								type="button"
								class="icon"
								onpointerdown={keepFocus}
								onclick={() => remove(phrase)}
								aria-label={t('Delete Smart Phrase', 'स्मार्ट वाक्यांश हटाउनुहोस्')}
							>
								<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
									<path d="M6 6l12 12M18 6L6 18" />
								</svg>
							</button>
						</li>
					{/each}
				</ul>
			{/if}
		</div>
	{/if}
</div>

<style>
	.sp-panel {
		display: flex;
		flex-direction: column;
		height: 100%;
		color: var(--kb-on-bg);
		overflow: hidden;
	}

	.topbar {
		display: flex;
		align-items: center;
		gap: 8px;
		height: 48px;
		padding: 4px 10px;
		flex-shrink: 0;
	}

	.title {
		flex: 1;
		font-size: 0.94rem;
	}

	.round,
	.icon {
		width: 38px;
		height: 38px;
		border: 0;
		border-radius: 50%;
		background: transparent;
		color: inherit;
		display: inline-grid;
		place-items: center;
		cursor: pointer;
		flex-shrink: 0;
	}

	.round {
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
	}

	.round.add {
		background: var(--kb-primary);
		color: var(--kb-on-primary);
	}

	svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.body {
		flex: 1;
		overflow-y: auto;
		width: 100%;
		max-width: 820px;
		margin: 0 auto;
		padding: 6px 12px 12px;
	}

	.form {
		display: grid;
		grid-template-columns: 1fr 1fr;
		gap: 8px 12px;
		align-content: start;
	}

	.wide {
		grid-column: 1 / -1;
	}

	.label-row {
		display: flex;
		align-items: center;
		flex-wrap: wrap;
		gap: 4px 8px;
		min-height: 28px;
	}

	label {
		font-size: 0.8rem;
		font-weight: 600;
	}

	.field {
		flex: 1;
		width: 100%;
		min-width: 0;
		padding: 8px 12px;
		border-radius: 14px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font: inherit;
		/* Safari on iPhone zooms the page in for anything smaller. */
		font-size: 1rem;
		resize: none;
	}

	.pill {
		padding: 5px 12px;
		border-radius: 999px;
		border: 0;
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font-size: 0.78rem;
		font-weight: 600;
		cursor: pointer;
	}

	.pill.primary {
		padding: 9px 20px;
		background: var(--kb-primary);
		color: var(--kb-on-primary);
		font-size: 0.88rem;
	}

	.actions,
	.undo {
		display: flex;
		align-items: center;
		gap: 12px;
	}

	.undo {
		justify-content: center;
		padding-bottom: 8px;
		font-size: 0.86rem;
	}

	.note,
	.error {
		margin: 0;
		font-size: 0.8rem;
		color: inherit;
	}

	.error {
		margin-top: 4px;
		font-weight: 700;
	}

	.empty {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 10px;
		padding-top: 18px;
		text-align: center;
	}

	ul {
		list-style: none;
		margin: 0;
		padding: 0;
		display: grid;
		gap: 6px;
	}

	li {
		display: flex;
		align-items: center;
		border-radius: 16px;
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
	}

	.insert {
		flex: 1;
		min-width: 0;
		display: flex;
		align-items: center;
		gap: 10px;
		padding: 9px 4px 9px 14px;
		border: 0;
		background: transparent;
		color: inherit;
		font: inherit;
		text-align: left;
		cursor: pointer;
	}

	.text {
		flex: 1;
		min-width: 0;
		display: -webkit-box;
		-webkit-box-orient: vertical;
		-webkit-line-clamp: 2;
		line-clamp: 2;
		overflow: hidden;
		white-space: pre-line;
		overflow-wrap: anywhere;
	}

	.chips {
		display: flex;
		flex-wrap: wrap;
		justify-content: flex-end;
		gap: 4px;
		max-width: 45%;
	}

	.chips span {
		max-width: 100%;
		padding: 2px 9px;
		border-radius: 999px;
		background: var(--kb-auto-commit-bg);
		color: var(--kb-on-auto-commit);
		font-size: 0.78rem;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}
</style>
