<script lang="ts" generics="T extends { id: string }">
	import { describeError } from '$lib/client/account';
	import type { PagedList } from '$lib/client/pagedList.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import Notice from './Notice.svelte';

	let { list }: { list: PagedList<T> } = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
</script>

{#if list.error}
	<Notice kind="error">
		{describeError(list.error, prefs.locale)}
		<button type="button" class="btn btn-outline btn-sm" onclick={() => list.reload()}>
			{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
		</button>
	</Notice>
{:else if list.loading && !list.loaded}
	<p role="status">{t('Loading.', 'लोड हुँदै।')}</p>
{:else if list.cursor}
	<div>
		<button type="button" class="btn btn-outline" disabled={list.loading} onclick={() => list.more()}>
			{t('Load more', 'थप देखाउनुहोस्')}
		</button>
	</div>
{/if}

<style>
	p {
		margin: 0;
		color: var(--ink-muted);
	}

	button {
		margin-top: 0.4rem;
	}
</style>
