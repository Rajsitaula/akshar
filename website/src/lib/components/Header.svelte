<script lang="ts">
	import { page } from '$app/state';
	import { onMount, tick } from 'svelte';
	import { pickText, SITE_COPY } from '$lib/i18n';
	import { session } from '$lib/client/session.svelte';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		githubRepoUrl: string;
	}

	let { githubRepoUrl }: Props = $props();
	const prefs = usePreferences();
	const t = $derived(SITE_COPY[prefs.locale]);

	let drawerOpen = $state(false);
	let drawerEl = $state<HTMLElement | null>(null);
	let menuButton = $state<HTMLButtonElement | null>(null);

	// Asks the server only if someone has signed in from this browser; guests cause no request.
	onMount(() => session.loadIfKnown());
	const profileLabel = $derived(pickText(prefs.locale, 'Profile', 'प्रोफाइल'));
	const moderateLabel = $derived(pickText(prefs.locale, 'Moderate', 'मोडरेसन'));
	/** First user-perceived character, so a Devanagari letter keeps its vowel sign. */
	const initial = $derived.by(() => {
		const name = session.user?.displayName?.trim();
		if (!name) return 'अ';
		const [first] = new Intl.Segmenter(prefs.locale, { granularity: 'grapheme' }).segment(name);
		return first.segment;
	});

	const navItems = $derived([
		{ href: '/', label: t.nav.home },
		{ href: '/keyboard', label: t.nav.keyboard },
		{ href: '/transliteration', label: t.nav.transliteration },
		{ href: '/playground', label: t.nav.playground },
		{ href: '/voice', label: t.nav.voice, reload: true },
		{ href: '/community', label: t.nav.community }
	]);

	const supportLinks = $derived([
		{ href: '/about', label: SITE_COPY[prefs.locale].footer.about },
		{ href: '/changelog', label: SITE_COPY[prefs.locale].footer.releases },
		{ href: '/developers', label: SITE_COPY[prefs.locale].footer.developers },
		{ href: '/privacy', label: SITE_COPY[prefs.locale].footer.privacy },
		{ href: '/support', label: SITE_COPY[prefs.locale].footer.support }
	]);

	function isActive(href: string): boolean {
		const path = page.url.pathname;
		if (href === '/') return path === '/';
		return path === href || path.startsWith(href + '/');
	}

	async function openDrawer() {
		drawerOpen = true;
		await tick();
		drawerEl?.querySelector<HTMLElement>('a, button')?.focus();
	}

	function closeDrawer(returnFocus = true) {
		drawerOpen = false;
		if (returnFocus) menuButton?.focus();
	}

	function onDrawerKeydown(event: KeyboardEvent) {
		if (event.key === 'Escape') {
			event.preventDefault();
			closeDrawer();
			return;
		}
		if (event.key !== 'Tab' || !drawerEl) return;
		const focusables = Array.from(
			drawerEl.querySelectorAll<HTMLElement>('a[href], button:not([disabled])')
		);
		if (focusables.length === 0) return;
		const first = focusables[0];
		const last = focusables[focusables.length - 1];
		if (event.shiftKey && document.activeElement === first) {
			event.preventDefault();
			last.focus();
		} else if (!event.shiftKey && document.activeElement === last) {
			event.preventDefault();
			first.focus();
		}
	}

	// Close on route change.
	$effect(() => {
		void page.url.pathname;
		drawerOpen = false;
	});
</script>

<a class="skip-link" href="#main">{t.skip}</a>

<header class="site-header">
	<div class="bar">
		<a href="/" class="brand" aria-label="Akshar, home">
			<img src="/brand/akshar-logo.svg" alt="" width="32" height="32" />
			<span class="brand-text">
				<strong>Akshar</strong>
				<span lang="ne">अक्षर</span>
			</span>
		</a>

		<nav class="desktop-nav" aria-label={t.nav.primary}>
			{#each navItems as item (item.href)}
				<a
					href={item.href}
					class={['nav-link', isActive(item.href) && 'active']}
					aria-current={isActive(item.href) ? 'page' : undefined}
					data-sveltekit-reload={item.reload ? '' : undefined}>{item.label}</a
				>
			{/each}
		</nav>

		<div class="utils">
			<!-- M3 Expressive connected locale + theme utility cluster -->
			<div class="utility-cluster" role="group" aria-label={pickText(prefs.locale, 'Language and theme', 'भाषा र थिम')}>
				<button
					type="button"
					class="cluster-btn lang"
					onclick={() => prefs.toggleLocale()}
					aria-label={t.nav.langToggle}
				>
					<span lang="ne" class:current={prefs.locale === 'ne'}>ने</span>
					<span class="slash" aria-hidden="true">/</span>
					<span lang="en" class:current={prefs.locale === 'en'}>EN</span>
				</button>
				<button
					type="button"
					class="cluster-btn theme-btn"
					onclick={() => prefs.toggleTheme()}
					aria-label={prefs.theme === 'dark' ? t.nav.themeToLight : t.nav.themeToDark}
				>
					{#if prefs.theme === 'dark'}
						<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"
							><circle cx="12" cy="12" r="4.2" /><path
								d="M12 2.5v2.2M12 19.3v2.2M4.6 4.6l1.6 1.6M17.8 17.8l1.6 1.6M2.5 12h2.2M19.3 12h2.2M4.6 19.4l1.6-1.6M17.8 6.2l1.6-1.6"
							/></svg
						>
					{:else}
						<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"
							><path d="M20 14.6A8.2 8.2 0 0 1 9.4 4a8.2 8.2 0 1 0 10.6 10.6Z" /></svg
						>
					{/if}
				</button>
			</div>

			{#if session.user}
				{#if session.isModerator}
					<a
						href="/moderate"
						class={['nav-link moderate', isActive('/moderate') && 'active']}
						aria-current={isActive('/moderate') ? 'page' : undefined}>{moderateLabel}</a
					>
				{/if}
				<a
					href="/profile"
					class={['nav-link profile hide-md', isActive('/profile') && 'active']}
					aria-current={isActive('/profile') ? 'page' : undefined}
				>
					<span class="initial" aria-hidden="true">{initial}</span>{profileLabel}
				</a>
			{:else}
				<a href="/signin" class="nav-link signin hide-md">{t.nav.signIn}</a>
			{/if}

			<a href="/download" class="btn btn-tonal btn-sm get hide-sm">{t.nav.getAkshar}</a>

			<button
				type="button"
				class={['menu-btn', drawerOpen && 'open']}
				bind:this={menuButton}
				aria-expanded={drawerOpen}
				aria-controls="mobile-drawer"
				aria-label={drawerOpen ? t.nav.close : t.nav.menu}
				onclick={() => (drawerOpen ? closeDrawer() : openDrawer())}
			>
				<svg viewBox="0 0 24 24" width="21" height="21" aria-hidden="true">
					{#if drawerOpen}
						<path d="M6 6l12 12M18 6L6 18" />
					{:else}
						<path d="M4 7h16M4 12h16M4 17h16" />
					{/if}
				</svg>
			</button>
		</div>
	</div>
</header>

{#if drawerOpen}
	<!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
	<div
		id="mobile-drawer"
		class="drawer"
		role="dialog"
		aria-modal="true"
		aria-label={t.nav.primary}
		tabindex="-1"
		bind:this={drawerEl}
		onkeydown={onDrawerKeydown}
	>
		<nav class="drawer-nav" aria-label={t.nav.primary}>
			{#each navItems as item (item.href)}
				<a
					href={item.href}
					class={[isActive(item.href) && 'active']}
					aria-current={isActive(item.href) ? 'page' : undefined}
					data-sveltekit-reload={item.reload ? '' : undefined}
					onclick={() => closeDrawer(false)}>{item.label}</a
				>
			{/each}
		</nav>
		<div class="drawer-actions">
			<a href="/download" class="btn btn-primary" onclick={() => closeDrawer(false)}
				>{t.nav.getAkshar}</a
			>
			<a
				href={session.user ? '/profile' : '/signin'}
				class="btn btn-tonal"
				onclick={() => closeDrawer(false)}>{session.user ? profileLabel : t.nav.signIn}</a
			>
		</div>
		<ul class="drawer-support">
			{#if session.isModerator}
				<li><a href="/moderate" onclick={() => closeDrawer(false)}>{moderateLabel}</a></li>
			{/if}
			{#each supportLinks as link (link.href)}
				<li><a href={link.href} onclick={() => closeDrawer(false)}>{link.label}</a></li>
			{/each}
			<li><a href={githubRepoUrl} target="_blank" rel="noopener noreferrer">GitHub</a></li>
		</ul>
	</div>
{/if}

<style>
	.site-header {
		position: sticky;
		top: 0;
		z-index: 50;
		height: var(--nav-h);
		background: var(--surface-chrome);
		backdrop-filter: blur(20px) saturate(180%);
		-webkit-backdrop-filter: blur(20px) saturate(180%);
		border-bottom: 1px solid var(--surface-chrome-border);
	}

	@media (prefers-reduced-transparency: reduce) {
		.site-header {
			background: var(--surface-canvas);
			backdrop-filter: none;
			-webkit-backdrop-filter: none;
		}
	}

	.bar {
		height: 100%;
		max-width: var(--container-max);
		margin: 0 auto;
		padding: 0 var(--gutter);
		display: flex;
		align-items: center;
		gap: 0.75rem;
	}

	.brand {
		display: inline-flex;
		align-items: center;
		min-height: 48px;
		gap: 0.5rem;
		color: var(--ink-primary);
		text-decoration: none;
		flex-shrink: 0;
	}

	.brand:hover {
		text-decoration: none;
	}

	.brand-text {
		display: inline-flex;
		align-items: baseline;
		gap: 0.35rem;
		font-family: var(--font-display);
		line-height: 1;
	}

	.brand-text strong {
		font-size: 1.12rem;
		font-weight: 800;
	}

	.brand-text span {
		font-size: 0.98rem;
		font-weight: 500;
		color: var(--ink-muted);
	}

	.desktop-nav {
		display: none;
		align-items: center;
		gap: 0.2rem;
		margin-left: 0.45rem;
	}

	.nav-link {
		display: inline-flex;
		align-items: center;
		min-height: 40px;
		padding: 0.36rem 0.78rem;
		border-radius: var(--radius-pill);
		color: var(--ink-secondary);
		font-size: 0.88rem;
		font-weight: 500;
		line-height: 1.25;
		white-space: nowrap;
		text-decoration: none;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.nav-link:hover {
			background: var(--state-hover);
			color: var(--ink-primary);
			text-decoration: none;
		}
	}

	.nav-link:active {
		border-radius: var(--shape-morph-active);
	}

	/* M3 Expressive secondary-container active pill */
	.nav-link.active {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
		font-weight: 600;
	}

	.profile {
		gap: 0.4rem;
	}

	.initial {
		display: grid;
		place-items: center;
		width: 1.6rem;
		height: 1.6rem;
		border-radius: var(--radius-pill);
		background: var(--surface-container-high);
		color: var(--ink-primary);
		font-size: 0.78rem;
		font-weight: 700;
		line-height: 1.4;
	}

	.moderate {
		display: none;
	}

	.utils {
		margin-left: auto;
		display: flex;
		align-items: center;
		gap: 0.45rem;
	}

	/* Connected M3E utility cluster: ने / EN + Theme */
	.utility-cluster {
		display: inline-flex;
		align-items: stretch;
		gap: 2px;
	}

	.cluster-btn {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		min-width: 40px;
		height: 40px;
		padding: 0 0.65rem;
		border: 1px solid transparent;
		background: var(--surface-container);
		color: var(--ink-primary);
		cursor: pointer;
		white-space: nowrap;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			transform var(--motion-effects-fast);
	}

	.cluster-btn.lang {
		gap: 0.16rem;
		font-size: 0.82rem;
		font-weight: 500;
		color: var(--ink-muted);
		border-radius: var(--radius-pill) var(--shape-connected-inner) var(--shape-connected-inner)
			var(--radius-pill);
	}

	.cluster-btn.lang .current {
		color: var(--ink-primary);
		font-weight: 700;
	}

	.cluster-btn.theme-btn {
		border-radius: var(--shape-connected-inner) var(--radius-pill) var(--radius-pill)
			var(--shape-connected-inner);
	}

	@media (hover: hover) and (pointer: fine) {
		.cluster-btn:hover {
			background: var(--surface-container-high);
		}
	}

	.cluster-btn:active {
		border-radius: var(--shape-morph-active);
	}

	.cluster-btn svg,
	.menu-btn svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.85;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.slash {
		color: var(--ink-muted);
		opacity: 0.65;
	}

	.get {
		margin-left: 0.1rem;
	}

	.menu-btn {
		display: inline-grid;
		place-items: center;
		width: 48px;
		height: 48px;
		padding: 0;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--surface-container);
		color: var(--ink-primary);
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			color var(--motion-effects-fast);
	}

	.menu-btn.open {
		border-radius: var(--shape-morph-active);
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	.menu-btn:active {
		border-radius: var(--shape-morph-active);
	}

	.drawer {
		position: fixed;
		inset: var(--nav-h) 0 0 0;
		z-index: 49;
		height: calc(100dvh - var(--nav-h));
		overflow-y: auto;
		overscroll-behavior: contain;
		background: var(--surface-canvas);
		padding: 1.25rem var(--gutter) 2.5rem;
		display: flex;
		flex-direction: column;
		gap: 1.25rem;
		animation: drawer-fade var(--motion-effects-default);
	}

	@keyframes drawer-fade {
		from {
			opacity: 0;
			transform: translateY(-6px);
		}
		to {
			opacity: 1;
			transform: translateY(0);
		}
	}

	.drawer-nav {
		display: flex;
		flex-direction: column;
		gap: 0.3rem;
	}

	.drawer-nav a {
		display: flex;
		align-items: center;
		min-height: 52px;
		padding: 0 1.15rem;
		border-radius: var(--radius-pill);
		font-family: var(--font-display);
		font-size: 1.12rem;
		font-weight: 600;
		color: var(--ink-primary);
		text-decoration: none;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	.drawer-nav a:hover {
		background: var(--surface-container-low);
		text-decoration: none;
	}

	.drawer-nav a:active {
		border-radius: var(--shape-morph-active);
	}

	.drawer-nav a.active {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	.drawer-actions {
		display: grid;
		grid-template-columns: 1fr 1fr;
		gap: 0.65rem;
	}

	.drawer-support {
		list-style: none;
		margin: 0;
		padding: 0.75rem 1.1rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		display: flex;
		flex-wrap: wrap;
		gap: 0.15rem 1.25rem;
	}

	.drawer-support a {
		display: inline-flex;
		min-height: 48px;
		align-items: center;
		color: var(--ink-secondary);
		font-size: 0.94rem;
		font-weight: 500;
	}

	@media (pointer: coarse), (max-width: 47.99rem) {
		.cluster-btn {
			height: 48px;
			min-width: 48px;
		}
	}

	@media (max-width: 24rem) {
		.bar {
			padding: 0 0.75rem;
			gap: 0.4rem;
		}

		.brand img {
			width: 28px;
			height: 28px;
		}

		.brand-text strong {
			font-size: 0.98rem;
		}

		.brand-text span {
			font-size: 0.86rem;
		}

		.utils {
			gap: 0.35rem;
		}

		.cluster-btn.lang {
			padding: 0 0.45rem;
			min-width: 48px;
			font-size: 0.78rem;
		}

		.cluster-btn.theme-btn {
			padding: 0;
			min-width: 44px;
		}
	}

	@media (max-width: 39.99rem) {
		.hide-sm {
			display: none;
		}
	}

	@media (max-width: 71.99rem) {
		.hide-md {
			display: none;
		}
	}

	@media (min-width: 72rem) {
		.desktop-nav {
			display: flex;
		}
		.menu-btn {
			display: none;
		}
		.drawer {
			display: none;
		}
	}

	@media (min-width: 74rem) {
		.nav-link {
			padding: 0.38rem 0.88rem;
			font-size: 0.9rem;
		}
		.moderate {
			display: inline-flex;
		}
	}

	@media (prefers-contrast: more) {
		.site-header {
			border-bottom-color: var(--border-control);
		}
		.cluster-btn,
		.menu-btn,
		.drawer-support {
			border: 1px solid var(--border-control);
		}
	}
</style>
