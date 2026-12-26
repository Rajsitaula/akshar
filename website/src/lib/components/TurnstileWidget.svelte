<script lang="ts">
	import { onMount } from 'svelte';

	interface Props {
		siteKey: string;
		onToken: (token: string) => void;
		resetKey?: number;
	}

	let { siteKey, onToken, resetKey = 0 }: Props = $props();
	let containerEl = $state<HTMLDivElement | null>(null);
	let widgetId = $state<string | null>(null);
	let errorCode = $state<string | null>(null);

	function describeError(code: string): string {
		if (code === '110100' || code === '110110') {
			return `Cloudflare Turnstile rejected the configured site key (code ${code}). Verify PUBLIC_TURNSTILE_SITE_KEY in the server environment.`;
		}
		if (code === '110200') {
			return `This domain is not authorized for the configured Turnstile site key (code ${code}). Add this hostname in the Cloudflare Turnstile dashboard.`;
		}
		if (code === 'script-load-error') {
			return 'Could not load the Cloudflare Turnstile verification script. Check your connection or content blocker and retry.';
		}
		return `Human verification could not complete (Cloudflare code ${code}). Please retry.`;
	}

	function renderWidget() {
		if (!siteKey || !containerEl || !window.turnstile) return;
		errorCode = null;
		if (widgetId) {
			window.turnstile.remove(widgetId);
			widgetId = null;
		}
		widgetId = window.turnstile.render(containerEl, {
			sitekey: siteKey,
			callback: (token: string) => {
				errorCode = null;
				onToken(token);
			},
			'expired-callback': () => onToken(''),
			'error-callback': (code?: string) => {
				errorCode = code ? String(code) : 'unknown';
				onToken('');
			}
		});
	}

	onMount(() => {
		if (!siteKey) return;

		if (window.turnstile) {
			renderWidget();
			return;
		}

		const existing = document.querySelector<HTMLScriptElement>(
			'script[src*="challenges.cloudflare.com/turnstile"]'
		);
		if (existing) {
			existing.addEventListener('load', renderWidget, { once: true });
			existing.addEventListener(
				'error',
				() => {
					errorCode = 'script-load-error';
					onToken('');
				},
				{ once: true }
			);
			return;
		}

		const script = document.createElement('script');
		script.src = 'https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit';
		script.async = true;
		script.defer = true;
		script.addEventListener('load', renderWidget, { once: true });
		script.addEventListener(
			'error',
			() => {
				errorCode = 'script-load-error';
				onToken('');
			},
			{ once: true }
		);
		document.head.appendChild(script);

		return () => {
			if (widgetId && window.turnstile) {
				window.turnstile.remove(widgetId);
			}
		};
	});

	$effect(() => {
		if (resetKey > 0 && widgetId && window.turnstile) {
			errorCode = null;
			window.turnstile.reset(widgetId);
			onToken('');
		}
	});
</script>

{#if siteKey}
	<div class="turnstile-wrap">
		<div class="turnstile-box">
			<div bind:this={containerEl}></div>
		</div>
		{#if errorCode}
			<div class="callout callout-crimson turnstile-error" role="alert">
				<p>{describeError(errorCode)}</p>
				<button type="button" class="btn btn-outline btn-sm" onclick={renderWidget}>
					Retry check
				</button>
			</div>
		{/if}
	</div>
{:else}
	<div class="callout" role="status">
		<strong>Anti-Spam Check (Local / Dev Mode):</strong> Cloudflare Turnstile is not configured
		(<code>PUBLIC_TURNSTILE_SITE_KEY</code> unset). Submissions remain protected by rate limiting,
		duplicate hashing, and strict PII filtering.
	</div>
{/if}

<style>
	.turnstile-wrap {
		display: flex;
		flex-direction: column;
		gap: 0.6rem;
	}

	.turnstile-box {
		min-height: 66px;
		display: flex;
		align-items: center;
	}

	.turnstile-error {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem;
		flex-wrap: wrap;
		font-size: 0.86rem;
	}

	.turnstile-error p {
		margin: 0;
		color: var(--ink-primary);
		flex: 1;
		min-width: 200px;
	}
</style>
