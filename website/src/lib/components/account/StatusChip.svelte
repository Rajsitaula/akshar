<script lang="ts">
	import type { SubmissionStatus } from '$lib/client/api';
	import { say, STATUS_LABELS } from '$lib/client/account';
	import { usePreferences } from '$lib/preferences.svelte';

	let { status }: { status: SubmissionStatus } = $props();
	const prefs = usePreferences();
	const tone: Partial<Record<SubmissionStatus, string>> = {
		accepted: 'badge-forest',
		rejected: 'badge-crimson',
		appealed: 'badge-amber'
	};
</script>

<span class="badge {tone[status] ?? ''}">{say(prefs.locale, STATUS_LABELS[status])}</span>
