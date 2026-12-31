<script lang="ts">
	import { replaceSample } from '$lib/sampleText';
	import { onMount } from 'svelte';
	import { ExpressiveLoadingIndicator } from '$lib/components/m3e';
	import {
		getCoreToolsClient,
		type AksharCoreToolsClient,
		type BsCalendarDate,
		type BsMonthDay,
		type BsMonthGrid,
		type Snippet
	} from './engineBridge';

	interface Props {
		composerText: string;
		onInsert: (text: string) => void;
		onReplaceComposer?: (text: string) => void;
		onClose: () => void;
	}

	let { composerText, onInsert, onReplaceComposer, onClose }: Props = $props();

	type ToolTab = 'date' | 'snippets' | 'numerals' | 'preeti';
	type DateInsertFormat = 'nepali' | 'bs_en' | 'ad' | 'full';

	const WEEKDAYS = ['आइत', 'सोम', 'मंगल', 'बुध', 'बिही', 'शुक्र', 'शनि'];
	const AD_MONTHS_SHORT = [
		'Jan',
		'Feb',
		'Mar',
		'Apr',
		'May',
		'Jun',
		'Jul',
		'Aug',
		'Sep',
		'Oct',
		'Nov',
		'Dec'
	];
	const BS_YEARS = Array.from({ length: 131 }, (_, i) => 1970 + i);
	const DEVA_DIGITS = ['०', '१', '२', '३', '४', '५', '६', '७', '८', '९'];

	function toNepaliDigitsFast(num: number): string {
		return String(num).replace(/[0-9]/g, (d) => DEVA_DIGITS[Number(d)] ?? d);
	}

	let activeTab = $state<ToolTab>('date');
	let tools: AksharCoreToolsClient | null = null;
	let ready = $state(false);
	let loadError = $state<string | null>(null);

	// Calendar state
	let todayBs = $state<BsCalendarDate | null>(null);
	let viewYear = $state(2083);
	let viewMonth = $state(9);
	let monthGrid = $state<BsMonthGrid | null>(null);
	let dateFormat = $state<DateInsertFormat>('nepali');
	let lastInsertedToast = $state<string | null>(null);

	// Snippets state
	let allSnippets = $state<Snippet[]>([]);
	let filteredSnippets = $state<Snippet[]>([]);
	let snippetQuery = $state('');
	let activeSnippetCategory = $state<string>('all');

	// Numerals state
	let numeralInput = $state('2083');
	let numeralIsSample = true;
	let numeralToNepali = $state(true);
	let convertedNumeral = $state('२०८३');
	let formattedNepaliNum = $state<string | null>(null);

	// Preeti state
	let preetiInput = $state('g]kfnL efiff');
	let preetiIsSample = true;
	let preetiDirection = $state<'toUnicode' | 'toPreeti'>('toUnicode');
	let convertedPreeti = $state('');

	onMount(async () => {
		try {
			tools = getCoreToolsClient();
			const now = new Date();
			const [bs, snippets] = await Promise.all([
				tools.bsCalendarToday(now.getFullYear(), now.getMonth() + 1, now.getDate()),
				tools.getSnippets()
			]);
			if (bs) {
				todayBs = bs;
				viewYear = bs.year;
				viewMonth = bs.month;
			}
			allSnippets = snippets;
			filteredSnippets = snippets;
			monthGrid = await tools.bsMonthGrid(viewYear, viewMonth);
			ready = true;
		} catch (err) {
			loadError = err instanceof Error ? err.message : 'Failed to load Nepali tools';
		}
	});

	// Refresh BS month grid whenever viewYear or viewMonth changes
	$effect(() => {
		const y = viewYear;
		const m = viewMonth;
		if (!ready || !tools) return;
		let cancelled = false;
		void tools.bsMonthGrid(y, m).then((grid) => {
			if (!cancelled && grid) monthGrid = grid;
		});
		return () => {
			cancelled = true;
		};
	});

	// Refresh filtered snippets in worker
	$effect(() => {
		const q = snippetQuery.trim();
		const cat = activeSnippetCategory;
		if (!ready || !tools) return;
		let cancelled = false;
		const run = async () => {
			const list = q ? await tools!.searchSnippets(q) : allSnippets;
			if (!cancelled) {
				filteredSnippets = cat === 'all' ? list : list.filter((s) => s.category === cat);
			}
		};
		void run();
		return () => {
			cancelled = true;
		};
	});

	// Refresh numeral conversion in worker
	$effect(() => {
		const input = numeralInput;
		const toNe = numeralToNepali;
		if (!ready || !tools) return;
		let cancelled = false;
		void Promise.all([
			tools.convertNumerals(input, toNe),
			input.trim() ? tools.formatNepaliNumber(input.trim()) : Promise.resolve(null)
		]).then(([conv, fmt]) => {
			if (!cancelled) {
				convertedNumeral = conv;
				formattedNepaliNum = fmt;
			}
		});
		return () => {
			cancelled = true;
		};
	});

	// Refresh Preeti conversion in worker
	$effect(() => {
		const input = preetiInput;
		const dir = preetiDirection;
		if (!ready || !tools) return;
		let cancelled = false;
		const promise =
			dir === 'toUnicode' ? tools.preetiToUnicode(input) : tools.unicodeToPreeti(input);
		void promise.then((out) => {
			if (!cancelled) convertedPreeti = out;
		});
		return () => {
			cancelled = true;
		};
	});

	const nepaliYearStr = $derived(toNepaliDigitsFast(viewYear));

	const adRangeSubtitle = $derived.by(() => {
		if (!monthGrid || monthGrid.days.length === 0) return '';
		const first = monthGrid.days[0].ad;
		const last = monthGrid.days[monthGrid.days.length - 1].ad;
		const m1 = AD_MONTHS_SHORT[(first.month - 1) % 12] ?? '';
		const m2 = AD_MONTHS_SHORT[(last.month - 1) % 12] ?? '';
		const adSpan =
			first.year === last.year
				? first.month === last.month
					? `${m1} ${first.year}`
					: `${m1} - ${m2} ${last.year}`
				: `${m1} ${first.year} - ${m2} ${last.year}`;
		return `${monthGrid.monthEnglish} ${monthGrid.year} · ${adSpan}`;
	});

	const leadingBlanks = $derived(monthGrid ? Array.from({ length: monthGrid.firstWeekday }) : []);

	const snippetCategories = $derived.by(() => {
		const cats = new Set<string>();
		for (const s of allSnippets) cats.add(s.category);
		return ['all', ...cats];
	});

	const dateFormatLabels: Record<DateInsertFormat, string> = {
		nepali: 'नेपाली मिति',
		bs_en: 'BS English',
		ad: 'AD',
		full: 'Full'
	};

	function prevMonth() {
		if (viewMonth > 1) {
			viewMonth -= 1;
		} else if (viewYear > 1970) {
			viewYear -= 1;
			viewMonth = 12;
		}
	}

	function nextMonth() {
		if (viewMonth < 12) {
			viewMonth += 1;
		} else if (viewYear < 2100) {
			viewYear += 1;
			viewMonth = 1;
		}
	}

	function formatDayAdLabel(day: BsMonthDay, index: number): string {
		if (index === 0 || day.ad.day === 1) {
			const mon = AD_MONTHS_SHORT[(day.ad.month - 1) % 12] ?? '';
			return `${mon} ${day.ad.day}`;
		}
		return String(day.ad.day);
	}

	function isToday(day: BsMonthDay): boolean {
		return (
			todayBs !== null &&
			todayBs.year === viewYear &&
			todayBs.month === viewMonth &&
			todayBs.day === day.day
		);
	}

	async function insertCalendarDay(day: BsMonthDay) {
		if (!tools || !monthGrid) return;
		const bsFull = await tools.adToBs(day.ad.year, day.ad.month, day.ad.day);
		const adMon = AD_MONTHS_SHORT[(day.ad.month - 1) % 12] ?? '';
		let out = '';
		if (dateFormat === 'nepali') {
			out = bsFull?.formattedNepali ?? `${monthGrid.monthNepali} ${day.dayNepali}, ${nepaliYearStr}`;
		} else if (dateFormat === 'bs_en') {
			out = bsFull?.formattedEnglish ?? `${monthGrid.monthEnglish} ${day.day}, ${monthGrid.year} BS`;
		} else if (dateFormat === 'ad') {
			out = `${adMon} ${day.ad.day}, ${day.ad.year}`;
		} else {
			const ne = bsFull?.formattedNepali ?? `${monthGrid.monthNepali} ${day.dayNepali}, ${nepaliYearStr}`;
			out = `${ne} (${adMon} ${day.ad.day}, ${day.ad.year})`;
		}
		onInsert(out);
		lastInsertedToast = out;
		setTimeout(() => {
			if (lastInsertedToast === out) lastInsertedToast = null;
		}, 1800);
	}

	async function convertComposerNumerals() {
		if (!tools || !onReplaceComposer || !composerText.trim()) return;
		const out = await tools.convertNumerals(composerText, numeralToNepali);
		onReplaceComposer(out);
	}

	function keepFocus(e: PointerEvent) {
		const target = e.target as HTMLElement | null;
		if (target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.tagName === 'SELECT')) {
			return;
		}
		e.preventDefault();
	}
</script>

<div class="patro-panel" role="region" aria-label="Nepali Patro and Tools">
	<!-- Exact Screenshot 4 Top Bar -->
	<div class="patro-topbar">
		<button
			type="button"
			class="back-circle"
			onpointerdown={keepFocus}
			onclick={onClose}
			aria-label="Back to keyboard"
		>
			<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
				<path d="M19 12H5M11 6l-6 6 6 6" />
			</svg>
		</button>

		<div class="tab-strip" role="tablist" aria-label="Nepali tools">
			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'date'}
				class="tool-tab"
				class:active={activeTab === 'date'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'date')}
			>
				<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
					<rect x="3" y="4.5" width="18" height="16" rx="2.5" />
					<path d="M8 2.5v3M16 2.5v3M3 9.5h18" />
				</svg>
				<span lang="ne">मिति / Date</span>
			</button>

			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'snippets'}
				class="tool-tab"
				class:active={activeTab === 'snippets'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'snippets')}
			>
				<span class="tab-glyph" aria-hidden="true">”</span>
				<span lang="ne">वाक्यांश</span>
			</button>

			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'numerals'}
				class="tool-tab"
				class:active={activeTab === 'numerals'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'numerals')}
			>
				<span class="tab-glyph" aria-hidden="true">#</span>
				<span>१२३ ↔ 123</span>
			</button>

			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'preeti'}
				class="tool-tab"
				class:active={activeTab === 'preeti'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'preeti')}
			>
				<span class="tab-glyph" aria-hidden="true">⇄</span>
				<span>Preeti ↔ युनिकोड</span>
			</button>
		</div>
	</div>

	<div class="patro-body">
		{#if loadError}
			<div class="status-msg">{loadError}</div>
		{:else if !ready}
			<div class="status-msg loading">
				<ExpressiveLoadingIndicator size="sm" contained label="Loading Akshar Nepali tools" />
				<span>Loading Akshar Nepali tools…</span>
			</div>
		{:else if activeTab === 'date' && monthGrid}
			<div class="date-layout">
				<div class="calendar-card">
					<div class="cal-header">
						<button
							type="button"
							class="cal-nav-btn"
							onpointerdown={keepFocus}
							onclick={prevMonth}
							aria-label="Previous BS month"
						>
							<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
								<path d="M15 6l-6 6 6 6" />
							</svg>
						</button>

						<div class="cal-title-block">
							<div class="cal-title-row">
								<strong class="cal-month-ne" lang="ne">{monthGrid.monthNepali} {nepaliYearStr}</strong>
								<select
									class="year-select"
									aria-label="Bikram Sambat year"
									bind:value={viewYear}
								>
									{#each BS_YEARS as y (y)}
										<option value={y}>{y} BS</option>
									{/each}
								</select>
							</div>
							<div class="cal-subtitle">{adRangeSubtitle}</div>
						</div>

						<button
							type="button"
							class="cal-nav-btn"
							onpointerdown={keepFocus}
							onclick={nextMonth}
							aria-label="Next BS month"
						>
							<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
								<path d="M9 6l6 6-6 6" />
							</svg>
						</button>
					</div>

					<div class="weekday-row" aria-hidden="true">
						{#each WEEKDAYS as wd, i (wd)}
							<div class="wd" class:weekend={i === 0 || i === 6} lang="ne">{wd}</div>
						{/each}
					</div>

					<div class="days-grid" role="grid" aria-label={`${monthGrid.monthEnglish} ${monthGrid.year}`}>
						{#each leadingBlanks as _, i (`blank-${i}`)}
							<div class="day-blank" aria-hidden="true"></div>
						{/each}
						{#each monthGrid.days as day, idx (day.day)}
							{@const col = (monthGrid.firstWeekday + idx) % 7}
							{@const weekend = col === 0 || col === 6}
							{@const current = isToday(day)}
							<button
								type="button"
								class="day-cell"
								class:weekend
								class:today={current}
								onpointerdown={keepFocus}
								onclick={() => void insertCalendarDay(day)}
								aria-label={`${monthGrid.monthEnglish} ${day.day}, ${monthGrid.year} BS`}
							>
								<span class="day-bs" lang="ne">{day.dayNepali}</span>
								<span class="day-ad">{formatDayAdLabel(day, idx)}</span>
							</button>
						{/each}
					</div>
				</div>

				<div class="date-footer">
					<div class="date-hint">
						{#if lastInsertedToast}
							<span class="inserted-toast">Inserted: <strong>{lastInsertedToast}</strong></span>
						{:else}
							<span>Tap a day to insert it as <strong lang="ne">{dateFormatLabels[dateFormat]}</strong></span>
						{/if}
					</div>
					<div class="format-row">
						<span class="format-label">Insert as</span>
						<div class="format-pills">
							{#each Object.entries(dateFormatLabels) as [key, label] (key)}
								<button
									type="button"
									class="format-pill"
									class:active={dateFormat === key}
									onpointerdown={keepFocus}
									onclick={() => (dateFormat = key as DateInsertFormat)}
								>
									{label}
								</button>
							{/each}
						</div>
					</div>
				</div>
			</div>
		{:else if activeTab === 'snippets'}
			<div class="snippets-layout">
				<div class="snippets-controls">
					<input
						type="search"
						class="tool-input"
						bind:value={snippetQuery}
						placeholder="Search 67 Nepali phrases (e.g. namaste, dhanyabad, bhetau)…"
						aria-label="Search Nepali snippets"
					/>
					<div class="cat-pills">
						{#each snippetCategories as cat (cat)}
							<button
								type="button"
								class="format-pill"
								class:active={activeSnippetCategory === cat}
								onpointerdown={keepFocus}
								onclick={() => (activeSnippetCategory = cat)}
							>
								{cat === 'all' ? `All (${allSnippets.length})` : cat}
							</button>
						{/each}
					</div>
				</div>

				<div class="snippets-grid">
					{#each filteredSnippets as item (item.text)}
						<button
							type="button"
							class="snippet-chip"
							onpointerdown={keepFocus}
							onclick={() => onInsert(item.text)}
						>
							<span class="snippet-ne" lang="ne">{item.text}</span>
							<span class="snippet-hint">{item.hint}</span>
						</button>
					{/each}
					{#if filteredSnippets.length === 0}
						<p class="empty-note">No matching phrases found.</p>
					{/if}
				</div>
			</div>
		{:else if activeTab === 'numerals'}
			<div class="converter-layout">
				<div class="conv-bar">
					<button
						type="button"
						class="format-pill"
						class:active={numeralToNepali}
						onpointerdown={keepFocus}
						onclick={() => (numeralToNepali = true)}
					>
						123 → १२३
					</button>
					<button
						type="button"
						class="format-pill"
						class:active={!numeralToNepali}
						onpointerdown={keepFocus}
						onclick={() => (numeralToNepali = false)}
					>
						१२३ → 123
					</button>
					{#if composerText.trim() && onReplaceComposer}
						<button
							type="button"
							class="format-pill"
							onpointerdown={keepFocus}
							onclick={() => void convertComposerNumerals()}
						>
							Convert composer text
						</button>
					{/if}
				</div>

				<div class="conv-grid">
					<label class="conv-box">
						<span class="conv-label">Input</span>
						<input
							type="text"
							class="tool-input"
							bind:value={numeralInput}
							use:replaceSample={() => numeralIsSample}
							oninput={() => (numeralIsSample = false)}
							placeholder="Type digits like 2083 or 150000"
						/>
					</label>
					<div class="conv-box result">
						<span class="conv-label">Converted</span>
						<div class="conv-output" lang="ne">{convertedNumeral || '—'}</div>
						{#if formattedNepaliNum && numeralToNepali}
							<div class="conv-sub">Nepali grouping: <strong lang="ne">{formattedNepaliNum}</strong></div>
						{/if}
					</div>
				</div>

				<div class="conv-actions">
					<button
						type="button"
						class="action-primary"
						onpointerdown={keepFocus}
						onclick={() => convertedNumeral && onInsert(convertedNumeral)}
					>
						Insert {convertedNumeral}
					</button>
					{#if formattedNepaliNum && numeralToNepali}
						<button
							type="button"
							class="format-pill"
							onpointerdown={keepFocus}
							onclick={() => formattedNepaliNum && onInsert(formattedNepaliNum)}
						>
							Insert {formattedNepaliNum}
						</button>
					{/if}
				</div>
			</div>
		{:else if activeTab === 'preeti'}
			<div class="converter-layout">
				<div class="conv-bar">
					<button
						type="button"
						class="format-pill"
						class:active={preetiDirection === 'toUnicode'}
						onpointerdown={keepFocus}
						onclick={() => (preetiDirection = 'toUnicode')}
					>
						Preeti → युनिकोड
					</button>
					<button
						type="button"
						class="format-pill"
						class:active={preetiDirection === 'toPreeti'}
						onpointerdown={keepFocus}
						onclick={() => (preetiDirection = 'toPreeti')}
					>
						युनिकोड → Preeti
					</button>
					<button
						type="button"
						class="format-pill"
						onpointerdown={keepFocus}
						onclick={() => {
							preetiDirection = 'toUnicode';
							preetiInput = 'g]kfnL efiff /f]df~rs 5 .';
							preetiIsSample = true;
						}}
					>
						Sample Preeti
					</button>
				</div>

				<div class="conv-grid">
					<label class="conv-box">
						<span class="conv-label">{preetiDirection === 'toUnicode' ? 'Preeti text' : 'Unicode text'}</span>
						<textarea
							class="tool-textarea"
							rows="2"
							bind:value={preetiInput}
							use:replaceSample={() => preetiIsSample}
							oninput={() => (preetiIsSample = false)}
							placeholder={preetiDirection === 'toUnicode' ? 'Paste Preeti text…' : 'Paste Nepali Unicode…'}
						></textarea>
					</label>
					<div class="conv-box result">
						<span class="conv-label">{preetiDirection === 'toUnicode' ? 'Unicode output' : 'Preeti output'}</span>
						<div class="conv-output" lang={preetiDirection === 'toUnicode' ? 'ne' : 'en'}>
							{convertedPreeti || '—'}
						</div>
					</div>
				</div>

				<div class="conv-actions">
					<button
						type="button"
						class="action-primary"
						onpointerdown={keepFocus}
						onclick={() => convertedPreeti && onInsert(convertedPreeti)}
					>
						Insert into composer
					</button>
				</div>
			</div>
		{/if}
	</div>
</div>

<style>
	.patro-panel {
		display: flex;
		flex-direction: column;
		height: 100%;
		color: var(--kb-on-bg);
		overflow: hidden;
	}

	.patro-topbar {
		display: flex;
		align-items: center;
		gap: 8px;
		height: 48px;
		padding: 4px 10px;
		flex-shrink: 0;
		border-bottom: 1px solid var(--kb-key-border);
	}

	.back-circle {
		width: 36px;
		height: 36px;
		border-radius: 50%;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		box-shadow: var(--kb-key-shadow);
		display: inline-grid;
		place-items: center;
		cursor: pointer;
		flex-shrink: 0;
	}

	.back-circle svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.tab-strip {
		display: flex;
		align-items: center;
		gap: 6px;
		overflow-x: auto;
		scrollbar-width: none;
		flex: 1;
		padding: 2px 0;
	}

	.tab-strip::-webkit-scrollbar {
		display: none;
	}

	.tool-tab {
		display: inline-flex;
		align-items: center;
		gap: 6px;
		padding: 6px 13px;
		border-radius: var(--shape-morph-active);
		border: 1px solid transparent;
		background: transparent;
		color: var(--kb-on-bg);
		font-size: 0.86rem;
		font-weight: 600;
		white-space: nowrap;
		cursor: pointer;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	.tool-tab:hover:not(.active) {
		background: var(--kb-surface-pressed);
	}

	.tool-tab:active {
		transform: scale(0.97);
	}

	.tool-tab.active {
		border-radius: var(--radius-pill);
		background: var(--kb-primary);
		color: var(--kb-on-primary);
	}

	.tool-tab svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.85;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.tab-glyph {
		font-weight: 700;
		opacity: 0.85;
	}

	.patro-body {
		flex: 1;
		overflow-y: auto;
		padding: 8px 12px 10px;
	}

	.status-msg {
		padding: 2rem;
		text-align: center;
		color: var(--kb-on-surface-variant);
		font-size: 0.92rem;
	}

	.status-msg.loading {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: 0.65rem;
	}

	/* Calendar Card matching Screenshot 4 */
	.date-layout {
		max-width: 760px;
		margin: 0 auto;
		display: flex;
		flex-direction: column;
		gap: 6px;
	}

	.calendar-card {
		background: var(--kb-surface-solid);
		border: 1px solid var(--kb-key-border);
		border-radius: 16px;
		padding: 8px 12px 6px;
		box-shadow: 0 1px 3px rgba(27, 42, 74, 0.06);
	}

	.cal-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 8px;
		margin-bottom: 4px;
	}

	.cal-nav-btn {
		width: 30px;
		height: 30px;
		border-radius: 50%;
		border: 0;
		background: var(--kb-auto-commit-bg);
		color: var(--kb-on-surface);
		display: inline-grid;
		place-items: center;
		cursor: pointer;
	}

	.cal-nav-btn svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.cal-title-block {
		text-align: center;
		display: flex;
		flex-direction: column;
		align-items: center;
		line-height: 1.2;
	}

	.cal-title-row {
		display: inline-flex;
		align-items: center;
		gap: 6px;
	}

	.cal-month-ne {
		font-family: var(--font-display);
		font-size: 1.02rem;
		font-weight: 700;
		color: var(--kb-on-surface);
	}

	.year-select {
		width: auto;
		padding: 1px 6px;
		font-size: 0.72rem;
		border-radius: 6px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-bg);
		color: var(--kb-on-surface);
	}

	.cal-subtitle {
		font-size: 0.74rem;
		color: var(--kb-on-surface-variant);
	}

	.weekday-row {
		display: grid;
		grid-template-columns: repeat(7, 1fr);
		text-align: center;
		margin-bottom: 2px;
	}

	.wd {
		font-size: 0.76rem;
		font-weight: 600;
		color: var(--kb-on-surface);
		padding: 1px 0;
	}

	.wd.weekend {
		color: var(--kb-primary);
	}

	.days-grid {
		display: grid;
		grid-template-columns: repeat(7, 1fr);
		gap: 2px;
	}

	.day-cell {
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		padding: 2px 1px;
		min-height: 31px;
		border-radius: 8px;
		border: 0;
		background: transparent;
		color: var(--kb-on-surface);
		cursor: pointer;
		line-height: 1.08;
		transition: background-color 100ms ease;
	}

	.day-cell:hover {
		background: var(--kb-surface-pressed);
	}

	.day-cell.weekend .day-bs {
		color: var(--kb-primary);
	}

	.day-cell.weekend .day-ad {
		color: var(--kb-primary);
		opacity: 0.8;
	}

	.day-cell.today {
		background: var(--kb-primary);
		color: var(--kb-on-primary);
	}

	.day-cell.today .day-bs,
	.day-cell.today .day-ad {
		color: var(--kb-on-primary);
		opacity: 1;
	}

	.day-bs {
		font-size: 0.86rem;
		font-weight: 700;
	}

	.day-ad {
		font-size: 0.64rem;
		color: var(--kb-on-surface-variant);
		font-variant-numeric: tabular-nums;
	}

	.date-footer {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 6px 12px;
		padding: 0 2px;
	}

	.date-hint {
		font-size: 0.8rem;
		color: var(--kb-on-surface-variant);
	}

	.inserted-toast {
		color: var(--kb-primary);
	}

	.format-row {
		display: flex;
		align-items: center;
		gap: 8px;
		flex-wrap: wrap;
	}

	.format-label {
		font-size: 0.78rem;
		color: var(--kb-on-surface-variant);
	}

	.format-pills,
	.cat-pills {
		display: flex;
		flex-wrap: wrap;
		gap: 5px;
	}

	.format-pill {
		padding: 4px 10px;
		border-radius: var(--radius-sm);
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font-size: 0.76rem;
		font-weight: 600;
		cursor: pointer;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	.format-pill:active {
		transform: scale(0.96);
	}

	.format-pill.active {
		border-radius: var(--radius-pill);
		background: var(--kb-primary);
		color: var(--kb-on-primary);
		border-color: var(--kb-primary);
	}

	/* Snippets */
	.snippets-layout {
		max-width: 960px;
		margin: 0 auto;
		display: flex;
		flex-direction: column;
		gap: 8px;
	}

	.snippets-controls {
		display: flex;
		flex-direction: column;
		gap: 6px;
	}

	.tool-input,
	.tool-textarea {
		width: 100%;
		padding: 6px 10px;
		border-radius: 8px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font-size: 0.88rem;
	}

	.snippets-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(175px, 1fr));
		gap: 6px;
	}

	.snippet-chip {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 2px;
		padding: 7px 10px;
		border-radius: 9px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		text-align: left;
		cursor: pointer;
	}

	.snippet-chip:hover {
		background: var(--kb-surface-pressed);
	}

	.snippet-ne {
		font-size: 0.9rem;
		font-weight: 600;
	}

	.snippet-hint {
		font-size: 0.72rem;
		color: var(--kb-on-surface-variant);
	}

	.empty-note {
		font-size: 0.84rem;
		color: var(--kb-on-surface-variant);
		margin: 0.5rem 0;
	}

	/* Numerals & Preeti converters */
	.converter-layout {
		max-width: 820px;
		margin: 0 auto;
		display: flex;
		flex-direction: column;
		gap: 8px;
	}

	.conv-bar {
		display: flex;
		flex-wrap: wrap;
		gap: 6px;
	}

	.conv-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
		gap: 8px;
	}

	.conv-box {
		display: flex;
		flex-direction: column;
		gap: 4px;
	}

	.conv-box.result {
		padding: 8px 10px;
		border-radius: 10px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
	}

	.conv-label {
		font-size: 0.74rem;
		font-weight: 600;
		color: var(--kb-on-surface-variant);
	}

	.conv-output {
		font-size: 1.08rem;
		font-weight: 600;
		color: var(--kb-on-surface);
		word-break: break-word;
	}

	.conv-sub {
		font-size: 0.76rem;
		color: var(--kb-on-surface-variant);
	}

	.conv-actions {
		display: flex;
		flex-wrap: wrap;
		gap: 8px;
		align-items: center;
	}

	.action-primary {
		padding: 6px 14px;
		border-radius: 999px;
		border: 0;
		background: var(--kb-primary);
		color: var(--kb-on-primary);
		font-size: 0.82rem;
		font-weight: 600;
		cursor: pointer;
	}
</style>
