<script lang="ts">
	/**
	 * Crisp native inline SVG flag & layout badge matching Android Akshar's Smartbar flag button
	 * (Screenshots 1-3). Renders identically on Linux, macOS, Windows, Android, and iOS without
	 * relying on OS emoji flag font support.
	 */
	interface Props {
		layoutId: string;
		size?: 'sm' | 'md';
	}

	let { layoutId, size = 'md' }: Props = $props();

	const suffix = $derived(
		layoutId === 'nepali_alphabet'
			? 'अ'
			: layoutId === 'nepali_unicode_phonetic'
				? 'य'
				: layoutId === 'nepali_bakaman_preeti'
					? 'प'
					: ''
	);
</script>

<span class="flag-badge" class:sm={size === 'sm'} aria-hidden="true">
	{#if layoutId === 'qwerty'}
		<!-- US Flag (Screenshot 1) -->
		<svg class="flag-us" aria-hidden="true" viewBox="0 0 28 20" width={size === 'sm' ? 20 : 25} height={size === 'sm' ? 14 : 18}>
			<rect width="28" height="20" rx="2" fill="#ffffff" />
			<rect y="0" width="28" height="1.54" fill="#b22234" />
			<rect y="3.08" width="28" height="1.54" fill="#b22234" />
			<rect y="6.15" width="28" height="1.54" fill="#b22234" />
			<rect y="9.23" width="28" height="1.54" fill="#b22234" />
			<rect y="12.31" width="28" height="1.54" fill="#b22234" />
			<rect y="15.38" width="28" height="1.54" fill="#b22234" />
			<rect y="18.46" width="28" height="1.54" fill="#b22234" />
			<rect width="12.5" height="10.77" rx="1" fill="#3c3b6e" />
			<g fill="#ffffff">
				<circle cx="2.2" cy="2" r="0.6" /><circle cx="5" cy="2" r="0.6" /><circle cx="7.8" cy="2" r="0.6" /><circle cx="10.5" cy="2" r="0.6" />
				<circle cx="3.6" cy="4.2" r="0.6" /><circle cx="6.4" cy="4.2" r="0.6" /><circle cx="9.2" cy="4.2" r="0.6" />
				<circle cx="2.2" cy="6.4" r="0.6" /><circle cx="5" cy="6.4" r="0.6" /><circle cx="7.8" cy="6.4" r="0.6" /><circle cx="10.5" cy="6.4" r="0.6" />
				<circle cx="3.6" cy="8.6" r="0.6" /><circle cx="6.4" cy="8.6" r="0.6" /><circle cx="9.2" cy="8.6" r="0.6" />
			</g>
		</svg>
	{:else if layoutId === 'nepali_romanized'}
		<!-- US -> Nepal Flag (Screenshot 3) -->
		<svg class="flag-us-mini" aria-hidden="true" viewBox="0 0 28 20" width={size === 'sm' ? 16 : 19} height={size === 'sm' ? 12 : 14}>
			<rect width="28" height="20" rx="2" fill="#ffffff" />
			<rect y="0" width="28" height="1.6" fill="#b22234" />
			<rect y="3.2" width="28" height="1.6" fill="#b22234" />
			<rect y="6.4" width="28" height="1.6" fill="#b22234" />
			<rect y="9.6" width="28" height="1.6" fill="#b22234" />
			<rect y="12.8" width="28" height="1.6" fill="#b22234" />
			<rect y="16" width="28" height="1.6" fill="#b22234" />
			<rect y="18.6" width="28" height="1.4" fill="#b22234" />
			<rect width="12.5" height="11" rx="1" fill="#3c3b6e" />
		</svg>
		<span class="arrow">→</span>
		<svg class="flag-np" aria-hidden="true" viewBox="0 0 18 22" width={size === 'sm' ? 12 : 14} height={size === 'sm' ? 15 : 17}>
			<polygon points="1,1 16,10 6.5,10 17,21 1,21" fill="#dc143c" stroke="#003893" stroke-width="1.5" stroke-linejoin="miter" />
			<path d="M4.2 7.5a2.3 2.3 0 0 0 3.8 0a1.7 1.7 0 0 1 -3.8 0Z" fill="#ffffff" />
			<circle cx="6.2" cy="16.2" r="2.1" fill="#ffffff" />
		</svg>
	{:else}
		<!-- Nepal Double-Pennant Flag (Screenshot 2) + optional layout letter -->
		<svg class="flag-np" aria-hidden="true" viewBox="0 0 18 22" width={size === 'sm' ? 14 : 17} height={size === 'sm' ? 17 : 21}>
			<polygon points="1,1 16,10 6.5,10 17,21 1,21" fill="#dc143c" stroke="#003893" stroke-width="1.5" stroke-linejoin="miter" />
			<path d="M4.2 7.5a2.3 2.3 0 0 0 3.8 0a1.7 1.7 0 0 1 -3.8 0Z" fill="#ffffff" />
			<circle cx="6.2" cy="16.2" r="2.1" fill="#ffffff" />
		</svg>
		{#if suffix}
			<span class="suffix" lang="ne">{suffix}</span>
		{/if}
	{/if}
</span>

<style>
	.flag-badge {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		gap: 2px;
		line-height: 1;
		user-select: none;
	}

	.arrow {
		font-size: 0.72rem;
		font-weight: 700;
		color: currentColor;
		opacity: 0.85;
	}

	.suffix {
		font-size: 0.82rem;
		font-weight: 700;
		color: currentColor;
		margin-left: 1px;
	}

	.sm .suffix {
		font-size: 0.72rem;
	}
</style>
