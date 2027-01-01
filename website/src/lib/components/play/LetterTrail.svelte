<!--
  Progress as letters hanging from one headline, the way Nepali is written. Each finished
  question or recording draws the line further and earns the next letter of the alphabet.
-->
<script lang="ts">
	import { pickText, type Locale } from '$lib/i18n';
	import { letterRound, ROUND_SIZE } from './letters';

	interface Props {
		locale: Locale;
		count: number;
	}

	let { locale, count }: Props = $props();

	const round = $derived(letterRound(count));
	const label = $derived(pickText(locale, 'Letters collected', 'जम्मा भएका अक्षर'));
</script>

<div
	class={['trail', round.complete && 'complete']}
	role="progressbar"
	aria-label={label}
	aria-valuemin={0}
	aria-valuemax={ROUND_SIZE}
	aria-valuenow={round.earned}
>
	<div class="line" aria-hidden="true">
		<span style:transform={`scaleX(${round.earned / ROUND_SIZE})`}></span>
	</div>
	<div class="letters" lang="ne" aria-hidden="true">
		{#each round.letters as letter, i (letter)}
			<span class={['letter', `tone-${i % 4}`, i < round.earned && 'earned']} style:--i={i}>
				{letter}
			</span>
		{/each}
	</div>
</div>

<style>
	.line {
		height: 6px;
		border-radius: var(--radius-pill);
		background: var(--surface-container-highest);
		overflow: hidden;
	}

	.line span {
		display: block;
		height: 100%;
		border-radius: inherit;
		background: var(--accent-primary);
		transform-origin: left center;
		transition: transform var(--motion-spatial-default);
	}

	.letters {
		display: grid;
		grid-template-columns: repeat(8, minmax(0, 1fr));
		gap: 0.3rem;
	}

	.letter {
		position: relative;
		display: grid;
		place-items: center;
		height: 2.5rem;
		margin-top: 0.55rem;
		border-radius: var(--radius-sm);
		background: transparent;
		color: var(--ink-muted);
		font-family: var(--font-display);
		font-size: 1.1rem;
		font-weight: 600;
		line-height: 1;
		transform-origin: 50% -0.55rem;
	}

	/* The string each letter hangs from. */
	.letter::before {
		content: '';
		position: absolute;
		left: 50%;
		bottom: 100%;
		width: 2px;
		height: 0.55rem;
		margin-left: -1px;
		background: var(--surface-container-highest);
	}

	.letter.earned {
		animation: swing 620ms var(--ease-spring-snappy);
	}

	.letter.earned::before {
		background: var(--accent-primary);
	}

	.tone-0.earned {
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	.tone-1.earned {
		background: var(--tertiary-container);
		color: var(--on-tertiary-container);
	}

	.tone-2.earned {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	.tone-3.earned {
		background: var(--status-success-bg);
		color: var(--status-success);
	}

	/* A full row waves once. */
	.complete .letter {
		animation: swing 620ms var(--ease-spring-snappy) calc(var(--i) * 70ms) backwards;
	}

	@keyframes swing {
		0% {
			transform: rotate(-22deg) scale(0.7);
		}
		35% {
			transform: rotate(15deg) scale(1.12);
		}
		65% {
			transform: rotate(-7deg) scale(1);
		}
		100% {
			transform: none;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.letter.earned,
		.complete .letter {
			animation: none;
		}
	}
</style>
