<script lang="ts">
	import { untrack } from 'svelte';
	import { updateMe } from '$lib/client/api';
	import { describeError, type Me } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import Notice from './Notice.svelte';

	interface Props {
		me: Me;
		onchange: (me: Me) => void;
	}

	let { me, onchange }: Props = $props();
	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let optIn = $state(untrack(() => me.leaderboardOptIn));
	let name = $state(untrack(() => me.leaderboardName ?? ''));
	let busy = $state(false);
	let saved = $state(false);
	let error = $state.raw<unknown>(null);

	async function save(event: SubmitEvent) {
		event.preventDefault();
		busy = true;
		saved = false;
		error = null;
		try {
			const { user } = await updateMe({ leaderboardOptIn: optIn, leaderboardName: name.trim() });
			onchange(user as unknown as Me);
			saved = true;
		} catch (failure) {
			error = failure;
			session.noteFailure(failure);
		} finally {
			busy = false;
		}
	}
</script>

<form class="stack-sm" onsubmit={save}>
	<p>
		{t(
			'The leaderboard is off unless you turn it on. It shows the name you choose here, your verified points and your badges, never your email or pending points.',
			'आफैँले नखोलेसम्म अग्रसूचीमा तपाईं देखिनुहुन्न। त्यहाँ यहीँ रोजेको नाम, प्रमाणित अंक र पदक मात्र देखिन्छ, इमेल वा पर्खाइमा रहेका अंक कहिल्यै देखिँदैन।'
		)}
	</p>
	<div class="form-field">
		<label for="{uid}-name">{t('Public pseudonym', 'सार्वजनिक उपनाम')}</label>
		<input
			id="{uid}-name"
			type="text"
			minlength="2"
			maxlength="30"
			autocomplete="off"
			required={optIn}
			aria-describedby="{uid}-hint"
			bind:value={name}
		/>
		<span class="form-hint" id="{uid}-hint">
			{t('2 to 30 characters. It does not have to be your real name.', '२ देखि ३० अक्षर। वास्तविक नाम हुनु पर्दैन।')}
		</span>
	</div>
	<label class="checkbox-row">
		<input type="checkbox" bind:checked={optIn} />
		<span>{t('Show me on the public leaderboard', 'मलाई सार्वजनिक अग्रसूचीमा देखाउनुहोस्')}</span>
	</label>
	{#if error}<Notice kind="error">{describeError(error, prefs.locale)}</Notice>{/if}
	{#if saved}
		<Notice kind="ok">
			{t('Saved. The public list follows within 5 minutes.', 'सुरक्षित भयो। सार्वजनिक सूची ५ मिनेटभित्र बदलिन्छ।')}
		</Notice>
	{/if}
	<div>
		<button type="submit" class="btn btn-outline" disabled={busy}>
			{t('Save leaderboard choice', 'अग्रसूची रोजाइ सुरक्षित गर्नुहोस्')}
		</button>
	</div>
</form>

<style>
	p {
		margin: 0;
		max-width: var(--prose-max);
	}
</style>
