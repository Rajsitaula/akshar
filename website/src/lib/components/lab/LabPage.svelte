<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	/** The frame of every small Lab page: three tabs, a short heading, one thing to do. */
	import type { Snippet } from 'svelte';
	import LabTabs, { type LabTab } from './LabTabs.svelte';

	interface Props {
		active: LabTab;
		title: string;
		line?: string;
		children: Snippet;
	}

	let { active, title, line = '', children }: Props = $props();
</script>

<section class="container lab-page">
	<LabTabs {active} />
	<header>
		<h1>{title}</h1>
		{#if line}<p>{line}</p>{/if}
	</header>
	{@render children()}
</section>

<style>
	.lab-page {
		display: flex;
		flex-direction: column;
		gap: 1.25rem;
		max-width: 36rem;
		padding-top: 1.25rem;
		padding-bottom: 3rem;
	}

	h1 {
		margin: 0;
		font-size: clamp(1.5rem, 5vw, 2rem);
	}

	header p {
		margin: 0.25rem 0 0;
		color: var(--ink-secondary);
	}
</style>
