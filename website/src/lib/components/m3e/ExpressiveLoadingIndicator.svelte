<script lang="ts">
	interface Props {
		size?: 'sm' | 'md' | 'lg';
		contained?: boolean;
		label?: string;
	}

	let {
		size = 'md',
		contained = false,
		label = 'Loading'
	}: Props = $props();
</script>

<span
	class="m3e-loader"
	class:size-sm={size === 'sm'}
	class:size-md={size === 'md'}
	class:size-lg={size === 'lg'}
	class:contained
	role="status"
	aria-live="polite"
	aria-label={label}
>
	<svg class="m3e-loader-svg" viewBox="0 0 48 48" aria-hidden="true">
		<g class="rotor">
			<!-- 1. M3E 7-lobe scalloped burst (also static fallback under prefers-reduced-motion) -->
			<path
				class="shape shape-1"
				d="M 17.28 10.03 Q 24 1.5 30.72 10.03 Q 41.59 9.97 39.11 20.55 Q 45.94 29.01 36.12 33.66 Q 33.76 44.27 24 39.5 Q 14.24 44.27 11.88 33.66 Q 2.06 29.01 8.89 20.55 Q 6.41 9.97 17.28 10.03 Z"
			/>
			<!-- 2. M3E 4-leaf organic clover -->
			<path
				class="shape shape-2"
				d="M 24 6 C 32 6 35 11 33.5 14.5 C 37 13 42 16 42 24 C 42 32 37 35 33.5 33.5 C 35 37 32 42 24 42 C 16 42 13 37 14.5 33.5 C 11 35 6 32 6 24 C 6 16 11 13 14.5 14.5 C 13 11 16 6 24 6 Z"
			/>
			<!-- 3. M3E soft capsule pill -->
			<rect class="shape shape-3" x="6" y="13" width="36" height="22" rx="11" />
			<!-- 4. M3E 5-lobe rounded blossom -->
			<path
				class="shape shape-4"
				d="M 15.07 11.7 Q 24 1.2 32.93 11.7 Q 45.68 16.95 38.46 28.7 Q 37.4 42.45 24 39.2 Q 10.6 42.45 9.54 28.7 Q 2.32 16.95 15.07 11.7 Z"
			/>
			<!-- 5. M3E rounded squircle -->
			<path
				class="shape shape-5"
				d="M 24 7 C 35.8 7 41 12.2 41 24 C 41 35.8 35.8 41 24 41 C 12.2 41 7 35.8 7 24 C 7 12.2 12.2 7 24 7 Z"
			/>
		</g>
	</svg>
	<span class="sr-only">{label}</span>
</span>

<style>
	.m3e-loader {
		display: inline-grid;
		place-items: center;
		flex-shrink: 0;
		color: var(--accent-primary);
		vertical-align: middle;
	}

	.m3e-loader.contained {
		border-radius: 50%;
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	.size-sm {
		width: 18px;
		height: 18px;
	}

	.size-sm.contained {
		width: 30px;
		height: 30px;
		padding: 6px;
	}

	.size-md {
		width: 28px;
		height: 28px;
	}

	.size-md.contained {
		width: 44px;
		height: 44px;
		padding: 9px;
	}

	.size-lg {
		width: 40px;
		height: 40px;
	}

	.size-lg.contained {
		width: 58px;
		height: 58px;
		padding: 11px;
	}

	.m3e-loader-svg {
		width: 100%;
		height: 100%;
		display: block;
		overflow: visible;
	}

	.rotor {
		transform-origin: 24px 24px;
		animation: m3e-loader-spin 3.5s linear infinite;
	}

	.shape {
		fill: currentColor;
		transform-origin: 24px 24px;
		opacity: 0;
		animation: m3e-shape-cycle 3.5s cubic-bezier(0.22, 1.08, 0.36, 1) infinite;
	}

	.shape-1 {
		animation-delay: 0s;
	}
	.shape-2 {
		animation-delay: -0.7s;
	}
	.shape-3 {
		animation-delay: -1.4s;
	}
	.shape-4 {
		animation-delay: -2.1s;
	}
	.shape-5 {
		animation-delay: -2.8s;
	}

	@keyframes m3e-loader-spin {
		from {
			transform: rotate(0deg);
		}
		to {
			transform: rotate(360deg);
		}
	}

	@keyframes m3e-shape-cycle {
		0% {
			opacity: 0;
			transform: scale(0.72) rotate(-24deg);
		}
		6% {
			opacity: 1;
			transform: scale(1) rotate(0deg);
		}
		18% {
			opacity: 1;
			transform: scale(0.98) rotate(12deg);
		}
		24% {
			opacity: 0;
			transform: scale(0.74) rotate(28deg);
		}
		100% {
			opacity: 0;
			transform: scale(0.74) rotate(28deg);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.rotor {
			animation: none;
		}
		.shape {
			animation: none;
			opacity: 0;
		}
		.shape-1 {
			opacity: 1;
			transform: none;
		}
	}
</style>
