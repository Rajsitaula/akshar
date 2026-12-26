<script lang="ts">
	import { describeError } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	let busy = $state(false);

	async function retry() {
		busy = true;
		await session.refresh();
		busy = false;
	}
</script>

<section class="card stack-sm" aria-labelledby="unavailable-title">
	{#if session.availability === 'failed'}
		<h2 id="unavailable-title">{t('Your account could not be loaded', 'तपाईंको खाता लोड हुन सकेन')}</h2>
		<p role="alert">{describeError(session.error, prefs.locale)}</p>
		<div>
			<button type="button" class="btn btn-primary" disabled={busy} onclick={retry}>
				{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
			</button>
		</div>
	{:else}
		<h2 id="unavailable-title">{t('Accounts are not open yet', 'खाता सुविधा अझै खुलेको छैन')}</h2>
		<p>
			{t(
				'Sign-in with Google, GitHub or email still has to be set up on this server. Until then nobody can create an account, and nothing is wrong on your side.',
				'यो सर्भरमा Google, GitHub वा इमेलबाट साइन इन गर्ने व्यवस्था अझै मिलाउन बाँकी छ। त्यतिन्जेल कसैले पनि खाता बनाउन सक्दैन, तपाईंतर्फ कुनै समस्या छैन।'
			)}
		</p>
		<p>
			{t(
				'You do not need an account for the keyboard, transliteration or anonymous Language Lab contributions.',
				'किबोर्ड, रूपान्तरण र भाषा ल्याबमा बेनामी योगदानका लागि खाता चाहिँदैन।'
			)}
		</p>
		<div class="row-wrap">
			<a class="btn btn-primary" href="/keyboard">{t('Try the keyboard', 'किबोर्ड चलाउनुहोस्')}</a>
			<a class="btn btn-outline" href="/transliteration">{t('Transliteration', 'रूपान्तरण')}</a>
			<a class="btn btn-outline" href="/lab">{t('Language Lab', 'भाषा ल्याब')}</a>
		</div>
	{/if}
</section>

<style>
	h2 {
		font-size: var(--type-h3);
		font-weight: 700;
		margin: 0;
	}

	p {
		margin: 0;
		max-width: var(--prose-max);
	}

	.row-wrap {
		margin-top: 0.5rem;
	}
</style>
