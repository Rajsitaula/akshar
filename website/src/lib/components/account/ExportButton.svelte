<script lang="ts">
	import { exportMyData } from '$lib/client/api';
	import { describeError, isCode } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import Notice from './Notice.svelte';
	import ReauthLink from './ReauthLink.svelte';

	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	let busy = $state(false);
	let error = $state.raw<unknown>(null);

	async function download() {
		busy = true;
		error = null;
		try {
			const url = URL.createObjectURL(await exportMyData());
			const link = document.createElement('a');
			link.href = url;
			link.download = 'akshar-data-export.json';
			link.click();
			setTimeout(() => URL.revokeObjectURL(url), 10_000);
		} catch (failure) {
			error = failure;
			session.noteFailure(failure);
		} finally {
			busy = false;
		}
	}
</script>

<div class="stack-sm">
	{#if isCode(error, 'recent_sign_in_required')}
		<ReauthLink returnTo="/profile?tab=privacy" />
	{:else if error}
		<Notice kind="error">{describeError(error, prefs.locale)}</Notice>
	{/if}
	<div>
		<button type="button" class="btn btn-outline" disabled={busy} onclick={download}>
			{t('Download my data', 'मेरो डेटा डाउनलोड गर्नुहोस्')}
		</button>
	</div>
</div>
