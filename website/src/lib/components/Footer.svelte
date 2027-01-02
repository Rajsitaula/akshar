<script lang="ts">
	import { SITE_COPY } from '$lib/i18n';
	import { DONATE_URL } from '$lib/donate';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		githubRepoUrl: string;
	}

	let { githubRepoUrl }: Props = $props();
	const prefs = usePreferences();
	const s = $derived(SITE_COPY[prefs.locale]);

	const columns = $derived([
		{
			title: s.footer.product,
			links: [
				{ href: '/keyboard', label: s.nav.keyboard },
				{ href: '/transliteration', label: s.nav.transliteration },
				{ href: '/playground', label: s.nav.playground },
				{ href: '/download', label: s.footer.download },
				{ href: '/changelog', label: s.footer.releases }
			]
		},
		{
			title: s.footer.community,
			links: [
				{ href: '/community', label: s.nav.community },
				{ href: '/voice', label: s.nav.voice, reload: true },
				{ href: '/lab', label: s.footer.lab },
				{ href: '/contributors', label: s.footer.contributors },
				{ href: '/corpus', label: s.footer.corpus }
			]
		},
		{
			title: s.footer.project,
			links: [
				{ href: '/about', label: s.footer.about },
				{ href: '/roadmap', label: s.footer.roadmap },
				{ href: '/developers', label: s.footer.developers },
				{ href: '/docs', label: s.footer.docs },
				{ href: '/benchmark', label: s.footer.benchmark }
			]
		},
		{
			title: s.footer.legal,
			links: [
				{ href: '/privacy', label: s.footer.privacy },
				{ href: '/security', label: s.footer.security },
				{ href: '/licenses', label: s.footer.licenses }
			]
		}
	]);
</script>

<footer class="site-footer">
	<div class="inner">
		<div class="brand-col">
			<a href="/" class="brand" aria-label="Akshar, home">
				<img src="/brand/akshar-logo.svg" alt="" width="34" height="34" loading="lazy" />
				<span><strong>Akshar</strong> <span lang="ne">अक्षर</span></span>
			</a>
			<p class="tagline">{s.footer.tagline}</p>
			<a href="/support" class="btn btn-tonal btn-sm support">
				<svg viewBox="0 0 24 24" width="15" height="15" aria-hidden="true"
					><path
						d="M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10Z"
					/></svg
				>
				{s.footer.support}
			</a>
			<p class="support-body">{s.footer.supportBody}</p>
		</div>

		{#each columns as column (column.title)}
			<div class="col">
				<h2>{column.title}</h2>
				<ul>
					{#each column.links as link (link.href)}
						<li>
							<a href={link.href} data-sveltekit-reload={link.reload ? '' : undefined}
								>{link.label}</a
							>
						</li>
					{/each}
				</ul>
			</div>
		{/each}
	</div>

	<div class="bottom">
		<p class="upstream">{s.footer.upstream}</p>
		<div class="meta">
			<span>{s.footer.copyright}</span>
			<span>{s.footer.release}</span>
			<a href={githubRepoUrl} target="_blank" rel="noopener noreferrer">GitHub</a>
			<a href={DONATE_URL} target="_blank" rel="noopener noreferrer">{s.footer.donate}</a>
			<a href="https://github.com/florisboard/florisboard" target="_blank" rel="noopener noreferrer"
				>FlorisBoard (Apache-2.0)</a
			>
		</div>
	</div>
</footer>

<style>
	.site-footer {
		border-top: 1px solid transparent;
		background: var(--surface-container-low);
		padding: clamp(2.75rem, 5vw, 3.75rem) 0 2.25rem;
	}

	.inner,
	.bottom {
		max-width: var(--container-max);
		margin: 0 auto;
		padding: 0 var(--gutter);
	}

	.inner {
		display: grid;
		grid-template-columns: minmax(0, 1.55fr) repeat(4, minmax(0, 1fr));
		gap: 2.25rem 2rem;
	}

	.brand {
		display: inline-flex;
		align-items: center;
		min-height: 48px;
		gap: 0.55rem;
		font-family: var(--font-display);
		font-size: 1.15rem;
		color: var(--ink-primary);
		text-decoration: none;
	}

	.brand:hover {
		text-decoration: none;
	}

	.brand span span {
		color: var(--ink-muted);
		font-weight: 500;
	}

	.tagline {
		margin: 0.45rem 0 1.05rem;
		font-size: 0.92rem;
		line-height: 1.55;
		color: var(--ink-secondary);
		max-width: 34ch;
	}

	.support svg {
		fill: none;
		stroke: var(--accent-primary);
		stroke-width: 1.85;
		stroke-linejoin: round;
	}

	.support-body {
		margin: 0.65rem 0 0;
		font-size: var(--type-meta);
		color: var(--ink-muted);
		max-width: 34ch;
		line-height: 1.55;
	}

	.col h2 {
		font-family: var(--font-ui);
		font-size: 0.86rem;
		font-weight: 700;
		letter-spacing: 0;
		color: var(--ink-primary);
		margin-bottom: 0.55rem;
	}

	.col ul {
		list-style: none;
		margin: 0;
		padding: 0;
		display: flex;
		flex-direction: column;
		gap: 0.05rem;
	}

	.col a {
		display: inline-flex;
		min-height: 36px;
		align-items: center;
		color: var(--ink-secondary);
		font-size: 0.9rem;
		border-radius: var(--radius-sm);
		transition: color var(--motion-effects-fast);
	}

	.col a:hover {
		color: var(--ink-primary);
	}

	.bottom {
		margin-top: 2.25rem;
		padding-top: 1.35rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.upstream {
		font-size: var(--type-meta);
		color: var(--ink-muted);
		max-width: 90ch;
		margin-bottom: 0.65rem;
		line-height: 1.6;
	}

	.meta {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.35rem 1.35rem;
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	.meta a {
		display: inline-flex;
		align-items: center;
		min-height: 36px;
		color: var(--ink-secondary);
	}

	@media (pointer: coarse), (max-width: 47.99rem) {
		.col a,
		.meta a {
			min-height: 48px;
		}
	}

	@media (max-width: 63.99rem) {
		.inner {
			grid-template-columns: repeat(2, minmax(0, 1fr));
		}
		.brand-col {
			grid-column: 1 / -1;
		}
	}

	@media (prefers-contrast: more) {
		.site-footer {
			border-top-color: var(--border-control);
		}
	}
</style>
