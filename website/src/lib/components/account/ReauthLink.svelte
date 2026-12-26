<script lang="ts">
	import { signInPath } from '$lib/client/account';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import Notice from './Notice.svelte';

	let { returnTo }: { returnTo: string } = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
</script>

<Notice>
	<p>
		{t(
			'For your safety this step needs a sign-in from the last 10 minutes.',
			'तपाईंको सुरक्षाका लागि यो चरणमा पछिल्लो १० मिनेटभित्रको साइन इन चाहिन्छ।'
		)}
	</p>
	<a class="btn btn-outline btn-sm" href={signInPath(returnTo, true)}>
		{t('Confirm it is you', 'तपाईं नै हो भनी पुष्टि गर्नुहोस्')}
	</a>
</Notice>

<style>
	p {
		margin-bottom: 0.6rem;
	}
</style>
