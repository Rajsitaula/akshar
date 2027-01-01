<!--
  The Akshar key with a face. It is decoration only: everything it shows is also said in words.
  While someone records, its mouth follows their voice.
-->
<script lang="ts">
	export type BuddyMood = 'idle' | 'happy' | 'think' | 'listen' | 'rest';

	interface Props {
		mood?: BuddyMood;
		/** Loudness from 0 to 1 while listening. */
		level?: number;
		/** Changes each time the buddy should hop. */
		hop?: number;
	}

	let { mood = 'idle', level = 0, hop = 0 }: Props = $props();

	const mouth = $derived(1.5 + Math.max(0, Math.min(1, level)) * 9);
</script>

<div class="buddy" aria-hidden="true">
	{#key hop}
		<svg viewBox="0 0 96 92" class={['body', mood, hop > 0 && 'hop']}>
			<rect class="side" x="6" y="12" width="84" height="78" rx="22" />
			<rect class="frame" x="6" y="4" width="84" height="78" rx="22" />
			<rect class="face" x="15" y="12" width="66" height="60" rx="15" />
			<rect class="headline" x="23" y="21" width="50" height="6" rx="3" />

			{#if mood === 'happy'}
				<path class="stroke" d="M29 45q5-8 10 0M57 45q5-8 10 0" />
				<path class="ink" d="M37 52h22a11 11 0 0 1-22 0z" />
				<path class="tongue" d="M42 60.5q6-4 12 0-6 4.5-12 0z" />
			{:else if mood === 'rest'}
				<path class="stroke" d="M29 43q5 5 10 0M57 43q5 5 10 0M43 57q5 3 10 0" />
			{:else}
				<g class="eyes">
					<circle class="ink" cx={mood === 'think' ? 37 : 34} cy={mood === 'think' ? 39 : 42} r="4.6" />
					<circle class="ink" cx={mood === 'think' ? 65 : 62} cy={mood === 'think' ? 39 : 42} r="4.6" />
				</g>
				{#if mood === 'listen'}
					<ellipse class="ink" cx="48" cy="57" rx={6 + mouth * 0.25} ry={mouth} />
				{:else if mood === 'think'}
					<path class="stroke" d="M42 58q6-4 12 0" />
				{:else}
					<path class="stroke" d="M40 54q8 8 16 0" />
				{/if}
			{/if}
			{#if mood === 'happy' || mood === 'idle'}
				<circle class="cheek" cx="25" cy="53" r="4.5" />
				<circle class="cheek" cx="71" cy="53" r="4.5" />
			{/if}
		</svg>
	{/key}
</div>

<style>
	.buddy {
		width: 100%;
		pointer-events: none;
	}

	.body {
		display: block;
		width: 100%;
		height: auto;
		overflow: visible;
		transform-origin: 50% 100%;
	}

	/* Brand colours in both themes: the buddy is the logo. */
	.side {
		fill: #0c1528;
	}

	.frame {
		fill: #1b2a4a;
	}

	.face {
		fill: #fffdf9;
	}

	.headline {
		fill: #c8102e;
	}

	.ink {
		fill: #1b2a4a;
	}

	.tongue,
	.cheek {
		fill: #f2a7b1;
	}

	.stroke {
		fill: none;
		stroke: #1b2a4a;
		stroke-width: 3.6;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	:global([data-theme='dark']) .frame {
		fill: #3d5687;
	}

	:global([data-theme='dark']) .side {
		fill: #2a3d63;
	}

	.hop {
		animation: hop 560ms var(--ease-spring-snappy);
	}

	@keyframes hop {
		0% {
			transform: scale(1.08, 0.86);
		}
		40% {
			transform: translateY(-18%) scale(0.95, 1.07);
		}
		72% {
			transform: scale(1.05, 0.94);
		}
		100% {
			transform: none;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.hop {
			animation: none;
		}
	}
</style>
