<script lang="ts">
	import { say, type Mode } from '$lib/client/account';
	import { payloadLines } from '$lib/client/payload';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	let { mode, payload }: { mode: Mode; payload: Record<string, unknown> | null } = $props();
	const prefs = usePreferences();
	const lines = $derived(payloadLines(mode, payload, prefs.locale));
</script>

{#if lines.length === 0}
	<p class="gone">
		{pickText(prefs.locale, 'The text of this entry has been erased.', 'यो प्रविष्टिको पाठ मेटाइएको छ।')}
	</p>
{:else}
	<dl>
		{#each lines as line (line.label[0])}
			<div>
				<dt>{say(prefs.locale, line.label)}</dt>
				<dd lang={line.lang ?? undefined}>{line.value}</dd>
			</div>
		{/each}
	</dl>
{/if}

<style>
	dl {
		margin: 0;
		display: grid;
		gap: 0.2rem;
	}

	dl div {
		display: grid;
		grid-template-columns: minmax(6.5rem, 9rem) minmax(0, 1fr);
		gap: 0.75rem;
	}

	dt {
		color: var(--ink-muted);
		font-size: 0.88rem;
		line-height: 1.8;
	}

	dd {
		margin: 0;
		line-height: 1.7;
		overflow-wrap: anywhere;
	}

	.gone {
		margin: 0;
		color: var(--ink-muted);
	}
</style>
