<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	/** The Turnstile box for pages that send many small answers: each answer uses a new token. */
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';

	interface Props {
		siteKey: string;
	}

	let { siteKey }: Props = $props();
	let token = $state('');
	let reset = $state(0);

	export async function take(): Promise<string> {
		if (!siteKey) return '';
		for (let waited = 0; !token && waited < 8000; waited += 100) {
			await new Promise((resolve) => setTimeout(resolve, 100));
		}
		const taken = token;
		token = '';
		reset += 1;
		return taken;
	}
</script>

<TurnstileWidget {siteKey} resetKey={reset} onToken={(next) => (token = next)} />
