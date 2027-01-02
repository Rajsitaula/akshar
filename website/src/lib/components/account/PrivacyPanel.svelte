<script lang="ts">
	import { untrack } from 'svelte';
	import { requestDeletion, updateMe } from '$lib/client/api';
	import { describeError, isCode, type Locale, type Me } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';
	import ExportButton from './ExportButton.svelte';
	import LeaderboardForm from './LeaderboardForm.svelte';
	import Notice from './Notice.svelte';
	import ReauthLink from './ReauthLink.svelte';

	interface Props {
		me: Me;
		onmechange: (me: Me) => void;
		ondeletion: (due: string) => void;
	}

	let { me, onmechange, ondeletion }: Props = $props();
	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let displayName = $state(untrack(() => me.displayName ?? ''));
	let locale = $state<Locale>(untrack(() => me.locale));
	let busy = $state(false);
	let saved = $state(false);
	let error = $state.raw<unknown>(null);

	let deleting = $state(false);
	let understood = $state(false);
	let recordingsNow = $state(false);
	let deletionError = $state.raw<unknown>(null);

	async function save(event: SubmitEvent) {
		event.preventDefault();
		busy = true;
		saved = false;
		error = null;
		try {
			const { user } = await updateMe({ displayName: displayName.trim(), locale });
			onmechange(user as unknown as Me);
			prefs.setLocale(locale);
			saved = true;
		} catch (failure) {
			error = failure;
			session.noteFailure(failure);
		} finally {
			busy = false;
		}
	}

	async function remove() {
		busy = true;
		deletionError = null;
		try {
			const { deletionDue } = await requestDeletion(recordingsNow);
			deleting = false;
			// The server has ended every session, this one included.
			ondeletion(deletionDue);
		} catch (failure) {
			deleting = false;
			deletionError = failure;
			session.noteFailure(failure);
		} finally {
			busy = false;
		}
	}
</script>

<div class="stack-lg">
	<div class="tonal-list">
		<section class="tonal-item stack-sm" aria-labelledby="prefs-title">
			<h2 id="prefs-title">{t('Preferences', 'रोजाइ')}</h2>
			<form class="stack-sm" onsubmit={save}>
				<div class="form-field">
					<label for="{uid}-name">{t('Display name', 'देखिने नाम')}</label>
					<input
						id="{uid}-name"
						type="text"
						maxlength="60"
						autocomplete="nickname"
						aria-describedby="{uid}-name-hint"
						bind:value={displayName}
					/>
					<span class="form-hint" id="{uid}-name-hint">
						{t('Only you see it. Leave it empty to remove it.', 'तपाईंले मात्र देख्नुहुन्छ। हटाउन खाली छोड्नुहोस्।')}
					</span>
				</div>
				<div class="form-field">
					<label for="{uid}-locale">{t('Language for this site and emails', 'साइट र इमेलको भाषा')}</label>
					<select id="{uid}-locale" bind:value={locale}>
						<option value="en" lang="en">English</option>
						<option value="ne" lang="ne">नेपाली</option>
					</select>
				</div>
				{#if error}<Notice kind="error">{describeError(error, prefs.locale)}</Notice>{/if}
				{#if saved}<Notice kind="ok">{t('Saved.', 'सुरक्षित भयो।')}</Notice>{/if}
				<div>
					<button type="submit" class="btn btn-primary" disabled={busy}>
						{t('Save preferences', 'रोजाइ सुरक्षित गर्नुहोस्')}
					</button>
				</div>
			</form>
		</section>

		<section class="tonal-item stack-sm" aria-labelledby="board-title">
			<h2 id="board-title">{t('Leaderboard', 'अग्रसूची')}</h2>
			<LeaderboardForm {me} onchange={onmechange} />
		</section>
	</div>

	<div class="tonal-list">
		<section class="tonal-item stack-sm" aria-labelledby="export-title">
			<h2 id="export-title">{t('Your data', 'तपाईंको डेटा')}</h2>
			<p class="muted-copy">
				{t(
					'One JSON file with your profile, sign-in methods, sessions, contributions, reviews, points, badges, voice consents and recording details. Up to 3 downloads a day.',
					'प्रोफाइल, साइन इन माध्यम, सत्र, योगदान, समीक्षा, अंक, पदक, स्वर सहमति र रेकर्ड विवरण भएको एउटा JSON फाइल। दिनमा ३ पटकसम्म।'
				)}
			</p>
			<ExportButton />
		</section>

		<section class="tonal-item stack-sm" aria-labelledby="delete-title">
			<h2 id="delete-title">{t('Delete my account', 'मेरो खाता मेटाउने')}</h2>
			<p class="muted-copy">
				{t(
					'Deleting signs you out everywhere and starts a 7-day wait. Until it ends you can sign in and keep the account. After that it cannot be brought back.',
					'मेटाउँदा सबै ठाउँबाट साइन आउट हुन्छ र ७ दिनको पर्खाइ सुरु हुन्छ। त्यसभित्र साइन इन गरेर खाता कायम राख्न सकिन्छ। त्यसपछि फिर्ता ल्याउन सकिँदैन।'
				)}
			</p>
			{#if isCode(deletionError, 'recent_sign_in_required')}
				<ReauthLink returnTo="/profile?tab=privacy" />
			{:else if deletionError}
				<Notice kind="error">{describeError(deletionError, prefs.locale)}</Notice>
			{/if}
			<div class="danger">
				<button
					type="button"
					class="btn btn-danger-tonal"
					onclick={() => {
						understood = false;
						recordingsNow = false;
						deleting = true;
					}}
				>
					{t('Delete my account', 'मेरो खाता मेटाउनुहोस्')}
				</button>
			</div>
		</section>
	</div>
</div>

<ConfirmDialog
	bind:open={deleting}
	title={t('Delete your account?', 'आफ्नो खाता मेटाउने?')}
	confirmLabel={t('Schedule deletion', 'मेटाउने तालिका राख्नुहोस्')}
	{busy}
	disabled={!understood}
	onconfirm={remove}
>
	<p>{t('After 7 days:', '७ दिनपछि:')}</p>
	<ul>
		<li>
			{t(
				'Your email, names, sign-in methods, sessions and badges are erased.',
				'तपाईंको इमेल, नाम, साइन इन माध्यम, सत्र र पदक मेटिन्छन्।'
			)}
		</li>
		<li>
			{t(
				'Contributions not yet accepted are withdrawn and their text is erased.',
				'स्वीकृत नभएका योगदान फिर्ता हुन्छन् र तिनको पाठ मेटिन्छ।'
			)}
		</li>
		<li>
			{t(
				'Accepted CC0 text stays in the open corpus without your name, because CC0 cannot be taken back.',
				'स्वीकृत CC0 पाठ तपाईंको नामबिना खुला सङ्ग्रहमा रहन्छ, किनकि CC0 फिर्ता लिन मिल्दैन।'
			)}
		</li>
		<li>
			{t(
				'All voice recordings are destroyed. Models already trained with them cannot forget them.',
				'सबै स्वर रेकर्ड नष्ट हुन्छन्। तिनबाट तालिम पाइसकेका मोडेलले भने बिर्सन सक्दैनन्।'
			)}
		</li>
	</ul>
	<label class="checkbox-row">
		<input type="checkbox" bind:checked={recordingsNow} />
		<span>
			{t(
				'Delete my voice recordings now, without the 7-day wait. Keeping the account later does not bring them back.',
				'मेरा स्वर रेकर्ड ७ दिन नपर्खी अहिल्यै मेटाउनुहोस्। पछि खाता कायम राखे पनि ती फर्कँदैनन्।'
			)}
		</span>
	</label>
	<label class="checkbox-row">
		<input type="checkbox" bind:checked={understood} />
		<span>{t('I understand what will be deleted', 'के-के मेटिन्छ, मैले बुझेँ')}</span>
	</label>
</ConfirmDialog>

<style>
	section > p {
		max-width: var(--prose-max);
	}

	h2 {
		margin: 0;
	}

	form {
		max-width: 34rem;
	}

	ul {
		margin: 0;
		padding-left: 1.2rem;
	}

	.danger {
		margin-top: 0.25rem;
	}

	.btn-danger-tonal {
		background: var(--status-danger-bg);
		color: var(--status-danger);
	}

	@media (prefers-contrast: more) {
		.btn-danger-tonal {
			border-color: var(--status-danger);
		}
	}
</style>
