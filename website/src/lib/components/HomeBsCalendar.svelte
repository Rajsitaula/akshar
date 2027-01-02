<script lang="ts">
	import { onMount } from 'svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import {
		getCoreToolsClient,
		type AksharCoreToolsClient,
		type BsCalendarDate,
		type BsMonthDay,
		type BsMonthGrid,
		type CalendarDate
	} from '$lib/keyboard/engineBridge';

	interface Props {
		onInsertDate: (formatted: string) => void;
		onOpenPatro: () => void;
	}

	let { onInsertDate, onOpenPatro }: Props = $props();

	const prefs = usePreferences();

	const WEEKDAYS_NE = ['आइत', 'सोम', 'मंगल', 'बुध', 'बिही', 'शुक्र', 'शनि'];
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
	const AD_MONTHS_FULL = [
		'January',
		'February',
		'March',
		'April',
		'May',
		'June',
		'July',
		'August',
		'September',
		'October',
		'November',
		'December'
	];
	const BS_YEARS = Array.from({ length: 131 }, (_, i) => 1970 + i);
	const DEVA_DIGITS = ['०', '१', '२', '३', '४', '५', '६', '७', '८', '९'];

	function toNepaliDigits(value: number | string): string {
		return String(value).replace(/[0-9]/g, (d) => DEVA_DIGITS[Number(d)] ?? d);
	}

	function pad2(n: number): string {
		return String(n).padStart(2, '0');
	}

	function formatAdShort(ad: CalendarDate): string {
		return `${ad.day} ${AD_MONTHS_SHORT[(ad.month - 1) % 12] ?? ''} ${ad.year}`;
	}

	function formatAdIso(ad: CalendarDate): string {
		return `${ad.year}-${pad2(ad.month)}-${pad2(ad.day)}`;
	}

	function formatBsIso(bs: { year: number; month: number; day: number }): string {
		return `${bs.year}-${pad2(bs.month)}-${pad2(bs.day)}`;
	}

	function epochDayUtc(y: number, m: number, d: number): number {
		return Math.floor(Date.UTC(y, m - 1, d) / 86_400_000);
	}

	let tools: AksharCoreToolsClient | null = null;
	let ready = $state(false);
	let loadError = $state<string | null>(null);

	// Today's real local date (automatically refreshed at local midnight / visibility change)
	let todayAd = $state<CalendarDate | null>(null);
	let todayBs = $state<BsCalendarDate | null>(null);

	// Active viewed BS month
	let viewYear = $state(2083);
	let viewMonth = $state(9);
	let monthGrid = $state<BsMonthGrid | null>(null);

	// Selected day (defaults to today; updates all 6 formats live)
	let selectedBs = $state<BsCalendarDate | null>(null);
	let selectedAd = $state<CalendarDate | null>(null);

	// ConnectedButtonGroup filter for date formats (defaults to 'all' preserving exact 6-row equal-height symmetry)
	type FormatGroupFilter = 'all' | 'nepali' | 'latin';
	let formatGroup = $state<FormatGroupFilter>('all');

	// Copy & insert micro-feedback states
	let copiedFormatKey = $state<string | null>(null);
	let copyTimer: ReturnType<typeof setTimeout> | null = null;

	async function syncWithLocalClock(followExisting: boolean) {
		if (!tools) return;
		const now = new Date();
		const adYear = now.getFullYear();
		const adMonth = now.getMonth() + 1;
		const adDay = now.getDate();

		if (
			followExisting &&
			todayAd &&
			todayAd.year === adYear &&
			todayAd.month === adMonth &&
			todayAd.day === adDay
		) {
			return;
		}

		const prevTodayBs = todayBs;
		const prevTodayAd = todayAd;
		const bs = await tools.bsCalendarToday(adYear, adMonth, adDay);
		if (!bs) return;

		const nextTodayAd: CalendarDate = {
			year: adYear,
			month: adMonth,
			day: adDay,
			weekday: bs.weekday
		};

		const wasViewingTodayMonth =
			!followExisting ||
			(prevTodayBs !== null && viewYear === prevTodayBs.year && viewMonth === prevTodayBs.month);
		const wasSelectingToday =
			!followExisting ||
			(prevTodayAd !== null &&
				selectedAd !== null &&
				selectedAd.year === prevTodayAd.year &&
				selectedAd.month === prevTodayAd.month &&
				selectedAd.day === prevTodayAd.day);

		todayAd = nextTodayAd;
		todayBs = bs;

		if (wasViewingTodayMonth) {
			viewYear = bs.year;
			viewMonth = bs.month;
			const grid = await tools.bsMonthGrid(bs.year, bs.month);
			if (grid) monthGrid = grid;
		}

		if (wasSelectingToday) {
			selectedBs = bs;
			selectedAd = nextTodayAd;
		}
	}

	onMount(() => {
		let cancelled = false;
		let midnightTimer: ReturnType<typeof setTimeout> | null = null;

		function scheduleNextMidnight() {
			if (midnightTimer) clearTimeout(midnightTimer);
			const now = new Date();
			const nextMidnight = new Date(
				now.getFullYear(),
				now.getMonth(),
				now.getDate() + 1,
				0,
				0,
				1,
				0
			);
			const delayMs = Math.max(1000, Math.min(nextMidnight.getTime() - now.getTime(), 86_405_000));
			midnightTimer = setTimeout(() => {
				if (cancelled) return;
				void syncWithLocalClock(true).finally(() => {
					if (!cancelled) scheduleNextMidnight();
				});
			}, delayMs);
		}

		const onVisibilityChange = () => {
			if (!cancelled && document.visibilityState === 'visible') {
				void syncWithLocalClock(true);
			}
		};

		const init = async () => {
			try {
				tools = getCoreToolsClient();
				await syncWithLocalClock(false);
				if (!cancelled) {
					ready = true;
					scheduleNextMidnight();
				}
			} catch (err) {
				if (!cancelled) {
					loadError = err instanceof Error ? err.message : 'Could not load Bikram Sambat calendar';
				}
			}
		};

		void init();
		document.addEventListener('visibilitychange', onVisibilityChange);

		return () => {
			cancelled = true;
			if (midnightTimer) clearTimeout(midnightTimer);
			if (copyTimer) clearTimeout(copyTimer);
			document.removeEventListener('visibilitychange', onVisibilityChange);
		};
	});

	// Reload BS month grid whenever the visitor changes year or month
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

	const nepaliYearStr = $derived(toNepaliDigits(viewYear));
	const leadingBlanks = $derived(monthGrid ? Array.from({ length: monthGrid.firstWeekday }) : []);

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
		return `${monthGrid.monthEnglish} ${monthGrid.year}, ${adSpan}`;
	});

	const isViewingDifferentMonth = $derived(
		todayBs !== null && (viewYear !== todayBs.year || viewMonth !== todayBs.month)
	);

	const selectedDayOffset = $derived.by(() => {
		if (!todayAd || !selectedAd) return 0;
		return (
			epochDayUtc(selectedAd.year, selectedAd.month, selectedAd.day) -
			epochDayUtc(todayAd.year, todayAd.month, todayAd.day)
		);
	});

	const offsetBadgeLabel = $derived.by(() => {
		const d = selectedDayOffset;
		if (d === 0) return pickText(prefs.locale, 'आज (Today)', 'आज');
		if (d === 1) return pickText(prefs.locale, 'भोलि (Tomorrow)', 'भोलि');
		if (d === -1) return pickText(prefs.locale, 'हिजो (Yesterday)', 'हिजो');
		if (d > 1) {
			return pickText(prefs.locale, `+${d} days`, `+${toNepaliDigits(d)} दिन`);
		}
		return pickText(prefs.locale, `${d} days`, `-${toNepaliDigits(Math.abs(d))} दिन`);
	});

	interface FormatEntry {
		key: string;
		label: string;
		value: string;
		isNepali: boolean;
		isMono: boolean;
	}

	// Exact 6 BsDateInsertFormat versions from BsMonthCalendarModel.kt
	const sixFormats = $derived.by((): FormatEntry[] => {
		if (!selectedBs || !selectedAd) return [];
		return [
			{
				key: 'nepali',
				label: 'नेपाली मिति',
				value: selectedBs.formattedNepali,
				isNepali: true,
				isMono: false
			},
			{
				key: 'nepali_weekday',
				label: 'बार सहित',
				value: `${selectedBs.weekdayNepali}, ${selectedBs.formattedNepali}`,
				isNepali: true,
				isMono: false
			},
			{
				key: 'nepali_numeric',
				label: 'अङ्क (वि.सं.)',
				value: selectedBs.formattedNepaliNumeric,
				isNepali: true,
				isMono: false
			},
			{
				key: 'bs_english',
				label: 'BS (English)',
				value: selectedBs.formattedEnglish,
				isNepali: false,
				isMono: false
			},
			{
				key: 'bs_iso',
				label: 'BS (ISO)',
				value: formatBsIso(selectedBs),
				isNepali: false,
				isMono: true
			},
			{
				key: 'ad_iso',
				label: 'AD (ISO)',
				value: formatAdIso(selectedAd),
				isNepali: false,
				isMono: true
			}
		];
	});

	const formatFilterItems = $derived<ConnectedButtonItem[]>([
		{
			id: 'all',
			label: pickText(prefs.locale, 'All', 'सबै'),
			badge: prefs.locale === 'ne' ? '६' : '6',
			lang: prefs.locale === 'ne' ? 'ne' : 'en'
		},
		{
			id: 'nepali',
			label: 'नेपाली',
			badge: prefs.locale === 'ne' ? '३' : '3',
			lang: 'ne'
		},
		{
			id: 'latin',
			label: pickText(prefs.locale, 'EN / ISO', 'EN / ISO'),
			badge: prefs.locale === 'ne' ? '३' : '3',
			lang: 'en'
		}
	]);

	const visibleFormats = $derived.by(() => {
		if (formatGroup === 'nepali') return sixFormats.filter((f) => f.isNepali);
		if (formatGroup === 'latin') return sixFormats.filter((f) => !f.isNepali);
		return sixFormats;
	});

	// Exact Android Home-Screen Widget fields from BsDateWidgetContent.kt
	const widgetContent = $derived.by(() => {
		if (!todayBs || !todayAd) return null;
		const isWeekend = todayBs.weekday === 0 || todayBs.weekday === 6;
		const adLong = `${todayBs.weekdayEnglish}, ${todayAd.day} ${AD_MONTHS_FULL[(todayAd.month - 1) % 12] ?? ''} ${todayAd.year}`;
		return {
			dayNumber: toNepaliDigits(todayBs.day),
			monthYear: `${todayBs.monthNepali} ${toNepaliDigits(todayBs.year)}`,
			weekday: todayBs.weekdayNepali,
			adDate: formatAdShort(todayAd),
			isWeekend,
			contentDescription: `${todayBs.weekdayNepali}, ${todayBs.formattedNepali}, ${adLong}`
		};
	});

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

	function jumpToToday() {
		if (!todayBs || !todayAd) return;
		viewYear = todayBs.year;
		viewMonth = todayBs.month;
		selectedBs = todayBs;
		selectedAd = todayAd;
	}

	function formatDayAdLabel(day: BsMonthDay): string {
		if (day.day === 1 || day.ad.day === 1) {
			const mon = AD_MONTHS_SHORT[(day.ad.month - 1) % 12] ?? '';
			return `${mon} ${day.ad.day}`;
		}
		return String(day.ad.day);
	}

	function isTodayCell(day: BsMonthDay): boolean {
		return (
			todayBs !== null &&
			todayBs.year === viewYear &&
			todayBs.month === viewMonth &&
			todayBs.day === day.day
		);
	}

	function isSelectedCell(day: BsMonthDay): boolean {
		return (
			selectedBs !== null &&
			selectedBs.year === viewYear &&
			selectedBs.month === viewMonth &&
			selectedBs.day === day.day
		);
	}

	async function selectDay(day: BsMonthDay) {
		if (!tools) return;
		const bs = await tools.adToBs(day.ad.year, day.ad.month, day.ad.day);
		if (bs) {
			selectedBs = bs;
			selectedAd = day.ad;
		}
	}

	interface HolidayExample {
		month: number;
		day: number;
		dateNe: string;
		nameNe: string;
		nameEn: string;
	}

	// Representative nationwide Nepal holiday examples (preview only; live holiday data will arrive in a future update).
	const HOLIDAY_PREVIEW_EXAMPLES: HolidayExample[] = [
		{ month: 1, day: 1, dateNe: 'वैशाख १', nameNe: 'नव वर्ष', nameEn: 'Nepali New Year' },
		{
			month: 1,
			day: 18,
			dateNe: 'वैशाख १८',
			nameNe: 'बुद्ध जयन्ती / उभौली पर्व',
			nameEn: 'Buddha Jayanti / Ubhauli'
		},
		{ month: 2, day: 15, dateNe: 'जेठ १५', nameNe: 'गणतन्त्र दिवस', nameEn: 'Republic Day' },
		{
			month: 5,
			day: 12,
			dateNe: 'भदौ १२',
			nameNe: 'रक्षाबन्धन (जनै पूर्णिमा)',
			nameEn: 'Janai Purnima'
		},
		{
			month: 5,
			day: 19,
			dateNe: 'भदौ १९',
			nameNe: 'श्रीकृष्ण जन्माष्टमी',
			nameEn: 'Krishna Janmashtami'
		},
		{ month: 6, day: 3, dateNe: 'असोज ३', nameNe: 'संविधान दिवस', nameEn: 'Constitution Day' },
		{
			month: 6,
			day: 25,
			dateNe: 'असोज २५',
			nameNe: 'घटस्थापना (दशैं)',
			nameEn: 'Ghatasthapana (Dashain)'
		},
		{
			month: 7,
			day: 22,
			dateNe: 'कात्तिक २२',
			nameNe: 'तिहार (लक्ष्मीपूजा / भाइटीका)',
			nameEn: 'Tihar Festival'
		},
		{ month: 7, day: 29, dateNe: 'कात्तिक २९', nameNe: 'छठ पर्व', nameEn: 'Chhath Parva' },
		{
			month: 9,
			day: 9,
			dateNe: 'पुस ९',
			nameNe: 'उधौली पर्व / योमरी पुन्हि',
			nameEn: 'Udhauli / Yomari Punhi'
		},
		{ month: 9, day: 10, dateNe: 'पुस १०', nameNe: 'क्रिसमस डे', nameEn: 'Christmas Day' },
		{ month: 9, day: 15, dateNe: 'पुस १५', nameNe: 'तमू ल्होसार', nameEn: 'Tamu Lhosar' },
		{
			month: 9,
			day: 27,
			dateNe: 'पुस २७',
			nameNe: 'पृथ्वी जयन्ती (राष्ट्रिय एकता दिवस)',
			nameEn: 'Prithvi Jayanti'
		},
		{
			month: 10,
			day: 1,
			dateNe: 'माघ १',
			nameNe: 'माघे सङ्क्रान्ति / माघी पर्व',
			nameEn: 'Maghe Sankranti / Maghi'
		},
		{ month: 10, day: 16, dateNe: 'माघ १६', nameNe: 'सहिद दिवस', nameEn: "Martyrs' Day" },
		{ month: 10, day: 24, dateNe: 'माघ २४', nameNe: 'सोनम ल्होसार', nameEn: 'Sonam Lhosar' },
		{
			month: 11,
			day: 7,
			dateNe: 'फागुन ७',
			nameNe: 'राष्ट्रिय प्रजातन्त्र दिवस',
			nameEn: 'Democracy Day'
		},
		{ month: 11, day: 22, dateNe: 'फागुन २२', nameNe: 'महाशिवरात्री', nameEn: 'Maha Shivaratri' },
		{ month: 12, day: 7, dateNe: 'चैत ७', nameNe: 'फागु पूर्णिमा (होली)', nameEn: 'Fagu Purnima (Holi)' }
	];

	const visibleHolidayExamples = $derived.by((): HolidayExample[] => {
		const inMonth = HOLIDAY_PREVIEW_EXAMPLES.filter((h) => h.month === viewMonth);
		if (inMonth.length >= 3) return inMonth.slice(0, 3);
		const upcoming = HOLIDAY_PREVIEW_EXAMPLES.filter((h) => h.month > viewMonth);
		const wrap = HOLIDAY_PREVIEW_EXAMPLES.filter((h) => h.month < viewMonth);
		return [...inMonth, ...upcoming, ...wrap].slice(0, 3);
	});

	async function jumpToHolidayDay(holiday: HolidayExample) {
		if (!monthGrid || holiday.month !== viewMonth) return;
		const match = monthGrid.days.find((d) => d.day === holiday.day);
		if (match) await selectDay(match);
	}

	async function copyDateFormat(entry: FormatEntry) {
		try {
			await navigator.clipboard?.writeText(entry.value);
		} catch {
			// Ignore clipboard permission failure in headless/restricted contexts
		}
		copiedFormatKey = entry.key;
		if (copyTimer) clearTimeout(copyTimer);
		copyTimer = setTimeout(() => {
			if (copiedFormatKey === entry.key) copiedFormatKey = null;
		}, 2500);
	}
</script>

<section class="home-section alt patro-showcase" aria-labelledby="home-patro-heading">
	<div class="container">
		<div class="section-head split">
			<div>
				<h2 id="home-patro-heading">
					{pickText(
						prefs.locale,
						'Live Bikram Sambat Calendar (नेपाली पात्रो)',
						'प्रत्यक्ष विक्रम संवत् पात्रो (नेपाली पात्रो)'
					)}
				</h2>
				<p>
					{pickText(
						prefs.locale,
						'Powered by Akshar’s offline calendar engine for 1970 to 2100 BS. Pick any date to copy or insert all six Akshar date formats.',
						'१९७० देखि २१०० वि.सं. सम्म चल्ने अक्षरको अफलाइन पात्रो इन्जिन। कुनै पनि मिति छानेर छ वटै अक्षर मिति ढाँचामा कपी वा टाइप गर्नुहोस्।'
					)}
				</p>
			</div>
			<button type="button" class="btn btn-tonal btn-sm" onclick={onOpenPatro}>
				{pickText(prefs.locale, 'Open Patro in keyboard', 'किबोर्डमै पात्रो खोल्नुहोस्')}
			</button>
		</div>

		{#if loadError}
			<div class="status-box" role="status">{loadError}</div>
		{:else if !ready || !monthGrid}
			<div class="patro-skeleton" aria-busy="true">
				<ExpressiveLoadingIndicator
					size="md"
					contained
					label={pickText(prefs.locale, 'Loading Bikram Sambat calendar', 'नेपाली पात्रो लोड हुँदैछ')}
				/>
				<span>{pickText(prefs.locale, 'Loading Bikram Sambat calendar…', 'नेपाली पात्रो लोड हुँदैछ…')}</span>
			</div>
		{:else}
			<div class="patro-grid">
				<!-- Left Column: Full BS Month Calendar Grid + Holidays Preview -->
				<div class="patro-main">
					<div class="calendar-surface">
						<div class="cal-header">
							<button
								type="button"
								class="cal-nav-btn"
								onclick={prevMonth}
								disabled={viewYear <= 1970 && viewMonth <= 1}
								aria-label={pickText(prefs.locale, 'Previous BS month', 'अघिल्लो महिना')}
							>
								<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
									<path d="M15 6l-6 6 6 6" />
								</svg>
							</button>

							<div class="cal-heading-group">
								<div class="cal-heading-row">
									<h3 class="cal-month-title" lang="ne">{monthGrid.monthNepali} {nepaliYearStr}</h3>
									<select
										class="year-picker"
										aria-label={pickText(
											prefs.locale,
											'Select Bikram Sambat year',
											'विक्रम संवत् वर्ष छान्नुहोस्'
										)}
										bind:value={viewYear}
									>
										{#each BS_YEARS as y (y)}
											<option value={y}>{y} BS</option>
										{/each}
									</select>
								</div>
								<div class="cal-ad-subtitle">{adRangeSubtitle}</div>
							</div>

							<button
								type="button"
								class="cal-nav-btn"
								onclick={nextMonth}
								disabled={viewYear >= 2100 && viewMonth >= 12}
								aria-label={pickText(prefs.locale, 'Next BS month', 'अर्को महिना')}
							>
								<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
									<path d="M9 6l6 6-6 6" />
								</svg>
							</button>
						</div>

						{#if isViewingDifferentMonth}
							<div class="today-jump-bar">
								<button type="button" class="today-jump-btn" onclick={jumpToToday}>
									{pickText(prefs.locale, 'Jump to today (आज)', 'आजको मितिमा जानुहोस्')}
								</button>
							</div>
						{/if}

						<div class="weekday-header" aria-hidden="true">
							{#each WEEKDAYS_NE as wd, idx (wd)}
								<div class="weekday-cell" class:weekend={idx === 0 || idx === 6} lang="ne">
									{wd}
								</div>
							{/each}
						</div>

						<div
							class="days-matrix"
							role="grid"
							aria-label={`${monthGrid.monthEnglish} ${monthGrid.year}`}
						>
							{#each leadingBlanks as _, i (`blank-${i}`)}
								<div class="day-blank" aria-hidden="true"></div>
							{/each}
							{#each monthGrid.days as day, idx (day.day)}
								{@const col = (monthGrid.firstWeekday + idx) % 7}
								{@const weekend = col === 0 || col === 6}
								{@const isToday = isTodayCell(day)}
								{@const isSelected = isSelectedCell(day)}
								<button
									type="button"
									class="day-cell"
									class:weekend
									class:today={isToday}
									class:selected={isSelected && !isToday}
									aria-pressed={isSelected}
									aria-current={isToday ? 'date' : undefined}
									aria-label={`${monthGrid.monthEnglish} ${day.day}, ${monthGrid.year} BS (${formatAdShort(day.ad)})`}
									onclick={() => void selectDay(day)}
								>
									<span class="day-bs" lang="ne">{day.dayNepali}</span>
									<span class="day-ad">{formatDayAdLabel(day)}</span>
								</button>
							{/each}
						</div>
					</div>

					<div class="holidays-preview-panel" aria-labelledby="patro-holidays-heading">
						<div class="holidays-head">
							<div class="holidays-title-wrap">
								<h3 id="patro-holidays-heading">
									{pickText(
										prefs.locale,
										'Nepal holidays preview',
										'नेपालका सार्वजनिक बिदा (पूर्वावलोकन)'
									)}
								</h3>
								<span class="holidays-scope">
									{pickText(prefs.locale, 'Example format', 'नमुना ढाँचा')}
								</span>
							</div>
							<span class="coming-soon-pill">
								{pickText(prefs.locale, 'Coming soon', 'चाँडै आउँदै')}
							</span>
						</div>

						<div class="holidays-list" role="list">
							{#each visibleHolidayExamples as item (`${item.month}-${item.day}-${item.nameEn}`)}
								{@const clickable = item.month === viewMonth}
								<div class="holiday-row" role="listitem">
									{#if clickable}
										<button
											type="button"
											class="holiday-date-chip interactive"
											lang="ne"
											onclick={() => void jumpToHolidayDay(item)}
											aria-label={`${item.dateNe}: ${item.nameEn}`}
										>
											{item.dateNe}
										</button>
									{:else}
										<span class="holiday-date-chip" lang="ne">{item.dateNe}</span>
									{/if}
									<div class="holiday-names">
										<span class="holiday-ne" lang="ne">{item.nameNe}</span>
										<span class="holiday-en">{item.nameEn}</span>
									</div>
								</div>
							{/each}
						</div>

						<p class="holidays-footnote">
							{pickText(
								prefs.locale,
								'Holiday data is not live in the calendar yet. Official Nepal public holiday markers will be added in a future update.',
								'सार्वजनिक बिदा विवरण अहिले पात्रोमा प्रत्यक्ष छैन। आगामी अद्यावधिकमा नेपालका आधिकारिक बिदा चिह्न थपिनेछन्।'
							)}
						</p>
					</div>
				</div>

				<!-- Right Column: Android Home-Screen Widget Preview + All 6 Exact Insert Formats -->
				<div class="patro-side">
					{#if widgetContent}
						<div class="widget-panel">
							<div class="widget-meta-row">
								<span class="widget-caption">
									{pickText(
										prefs.locale,
										'Android home-screen widget preview',
										'एन्ड्रोइड होम-स्क्रिन विजेट पूर्वावलोकन'
									)}
								</span>
								<span class="today-pill" aria-live="polite">
									{pickText(prefs.locale, 'Live today', 'आजको प्रत्यक्ष मिति')}
								</span>
							</div>

							<div class="android-widget" aria-label={widgetContent.contentDescription}>
								<div class="widget-day-num" lang="ne">{widgetContent.dayNumber}</div>
								<div class="widget-details">
									<div class="widget-month-year" lang="ne">{widgetContent.monthYear}</div>
									<div
										class="widget-weekday"
										class:weekend={widgetContent.isWeekend}
										lang="ne"
									>
										{widgetContent.weekday}
									</div>
									<div class="widget-ad-date">{widgetContent.adDate}</div>
								</div>
							</div>
						</div>
					{/if}

					<div class="formats-panel">
						<div class="formats-header">
							<div class="formats-title-group">
								<h3>
									{pickText(
										prefs.locale,
										'All six Akshar date formats',
										'अक्षरका सबै छ मिति ढाँचा'
									)}
								</h3>
								{#if selectedAd}
									<span class="selected-ad-ref">{formatAdShort(selectedAd)}</span>
								{/if}
							</div>
							<span class="offset-badge" class:is-today={selectedDayOffset === 0} lang="ne">
								{offsetBadgeLabel}
							</span>
						</div>

						<div class="formats-filter">
							<ConnectedButtonGroup
								items={formatFilterItems}
								value={formatGroup}
								onchange={(id) => (formatGroup = id as FormatGroupFilter)}
								ariaLabel={pickText(prefs.locale, 'Filter date formats', 'मिति ढाँचा छान्नुहोस्')}
								size="sm"
								variant="tonal"
							/>
						</div>

						<div class="formats-list" role="list">
							{#each visibleFormats as entry (entry.key)}
								{@const copied = copiedFormatKey === entry.key}
								<div class="format-row" role="listitem">
									<div class="format-text">
										<span class="format-name" lang={entry.isNepali ? 'ne' : 'en'}>
											{entry.label}
										</span>
										<span
											class="format-value"
											class:mono={entry.isMono}
											lang={entry.isNepali ? 'ne' : 'en'}
										>
											{entry.value}
										</span>
									</div>
									<div class="format-actions">
										<button
											type="button"
											class="fmt-btn copy-btn"
											class:copied
											onclick={() => void copyDateFormat(entry)}
											aria-label={`${pickText(prefs.locale, 'Copy', 'कपी गर्नुहोस्')} ${entry.value}`}
										>
											{#if copied}
												{pickText(prefs.locale, 'Copied', 'कपी भयो')}
											{:else}
												{pickText(prefs.locale, 'Copy', 'कपी')}
											{/if}
										</button>
										<button
											type="button"
											class="fmt-btn insert-btn"
											onclick={() => onInsertDate(entry.value)}
											aria-label={`${pickText(prefs.locale, 'Insert into keyboard', 'किबोर्डमा राख्नुहोस्')}: ${entry.value}`}
										>
											{pickText(prefs.locale, 'Insert', 'राख्नुहोस्')}
										</button>
									</div>
								</div>
							{/each}
						</div>
					</div>
				</div>
			</div>
		{/if}
	</div>
</section>

<style>
	.patro-showcase {
		padding: clamp(2.5rem, 4.8vw, 4rem) 0;
		background: var(--surface-container-low);
	}

	.section-head {
		margin-bottom: 1.5rem;
	}

	.section-head h2 {
		margin-bottom: 0.35rem;
		font-size: var(--type-headline-emphasized);
	}

	.section-head p {
		margin: 0;
		color: var(--ink-secondary);
		max-width: 60ch;
	}

	.section-head.split {
		display: flex;
		align-items: flex-end;
		justify-content: space-between;
		gap: 1rem;
		flex-wrap: wrap;
	}

	.status-box,
	.patro-skeleton {
		min-height: 360px;
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: 0.85rem;
		border-radius: var(--radius-2xl);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		color: var(--ink-muted);
		font-size: 0.94rem;
	}

	.patro-grid {
		display: grid;
		grid-template-columns: minmax(0, 1.08fr) minmax(0, 0.92fr);
		gap: 1.25rem;
		align-items: stretch;
	}

	@media (max-width: 960px) {
		.patro-grid {
			grid-template-columns: 1fr;
		}
	}

	/* Left Column: Full BS Month Calendar + Holidays Preview */
	.patro-main {
		display: flex;
		flex-direction: column;
		gap: 1rem;
		height: 100%;
		min-width: 0;
	}

	.calendar-surface {
		background: var(--surface-container-lowest);
		border: 1px solid transparent;
		border-radius: var(--radius-2xl);
		padding: 1.25rem 1.3rem 1.3rem;
		min-width: 0;
	}

	.cal-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.65rem;
		margin-bottom: 0.9rem;
	}

	.cal-nav-btn {
		width: 44px;
		height: 44px;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--surface-container-low);
		color: var(--ink-primary);
		display: inline-grid;
		place-items: center;
		cursor: pointer;
		flex-shrink: 0;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.cal-nav-btn:hover:not(:disabled) {
			background: var(--surface-container-high);
		}
	}

	.cal-nav-btn:active:not(:disabled) {
		transform: scale(0.95);
		border-radius: var(--shape-morph-active);
	}

	.cal-nav-btn:disabled {
		opacity: 0.4;
		cursor: not-allowed;
	}

	.cal-nav-btn svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.cal-heading-group {
		display: flex;
		flex-direction: column;
		align-items: center;
		text-align: center;
		gap: 0.18rem;
		min-width: 0;
	}

	.cal-heading-row {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: 0.5rem;
		flex-wrap: wrap;
	}

	.cal-month-title {
		margin: 0;
		font-family: var(--font-display);
		font-size: clamp(1.22rem, 1.9vw, 1.5rem);
		font-weight: 700;
		line-height: 1.2;
		color: var(--ink-primary);
	}

	.year-picker {
		width: auto;
		min-height: 34px;
		padding: 0.22rem 0.6rem;
		font-size: 0.84rem;
		font-weight: 600;
		font-variant-numeric: tabular-nums;
		border-radius: var(--radius-pill);
		border: 1px solid var(--outline-hairline);
		background: var(--surface-container-low);
		color: var(--ink-primary);
		cursor: pointer;
	}

	.cal-ad-subtitle {
		font-size: 0.84rem;
		color: var(--ink-muted);
		font-variant-numeric: tabular-nums;
	}

	.today-jump-bar {
		display: flex;
		justify-content: center;
		margin-bottom: 0.75rem;
	}

	.today-jump-btn {
		padding: 0.34rem 0.92rem;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--primary-container);
		color: var(--on-primary-container);
		font-size: 0.82rem;
		font-weight: 600;
		cursor: pointer;
		white-space: nowrap;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.today-jump-btn:hover {
			background: var(--accent-primary);
			color: var(--ink-on-accent);
		}
	}

	.today-jump-btn:active {
		transform: scale(0.97);
	}

	.weekday-header,
	.days-matrix {
		display: grid;
		grid-template-columns: repeat(7, minmax(0, 1fr));
		gap: 0.3rem;
	}

	.weekday-header {
		margin-bottom: 0.38rem;
		padding-bottom: 0.42rem;
		border-bottom: 1px solid var(--outline-hairline);
	}

	.weekday-cell {
		text-align: center;
		font-size: 0.84rem;
		font-weight: 600;
		color: var(--ink-muted);
		line-height: 1.4;
	}

	.weekday-cell.weekend {
		color: var(--accent-primary-text);
	}

	.day-blank {
		min-height: 52px;
	}

	.day-cell {
		min-height: 54px;
		padding: 0.32rem 0.15rem;
		border-radius: var(--radius-md);
		border: 1px solid transparent;
		background: transparent;
		color: var(--ink-primary);
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: 0.1rem;
		cursor: pointer;
		touch-action: manipulation;
		user-select: none;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.day-cell:hover:not(.today):not(.selected) {
			background: var(--surface-container-low);
		}
	}

	.day-cell:active {
		transform: scale(0.96);
	}

	.day-bs {
		font-family: var(--font-display);
		font-size: 1.08rem;
		font-weight: 700;
		line-height: 1.25;
	}

	.day-ad {
		font-size: 0.68rem;
		line-height: 1.15;
		color: var(--ink-muted);
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
	}

	.day-cell.weekend .day-bs {
		color: var(--accent-primary-text);
	}

	.day-cell.selected {
		border-radius: var(--radius-pill);
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	.day-cell.selected .day-ad {
		color: var(--on-secondary-container);
		opacity: 0.82;
	}

	.day-cell.today {
		border-radius: var(--radius-pill);
		background: var(--accent-primary);
		color: var(--ink-on-accent);
	}

	.day-cell.today .day-bs,
	.day-cell.today .day-ad {
		color: var(--ink-on-accent);
	}

	.day-cell.today .day-ad {
		opacity: 0.9;
	}

	@media (max-width: 440px) {
		.calendar-surface {
			padding: 0.9rem 0.65rem 1rem;
		}
		.weekday-header,
		.days-matrix {
			gap: 0.18rem;
		}
		.day-cell {
			min-height: 48px;
			padding: 0.25rem 0.08rem;
		}
		.day-bs {
			font-size: 0.98rem;
		}
		.day-ad {
			font-size: 0.62rem;
		}
	}

	/* Right Column: Sibling Tonal Panels */
	.patro-side {
		display: flex;
		flex-direction: column;
		gap: 1rem;
		height: 100%;
		min-width: 0;
	}

	.widget-panel {
		background: var(--surface-container-lowest);
		border: 1px solid transparent;
		border-radius: var(--radius-2xl);
		padding: 1.1rem 1.25rem 1.2rem;
	}

	.widget-meta-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
		flex-wrap: wrap;
		margin-bottom: 0.72rem;
	}

	.widget-caption {
		font-size: 0.84rem;
		font-weight: 600;
		color: var(--ink-secondary);
	}

	.today-pill {
		font-size: 0.76rem;
		font-weight: 600;
		padding: 0.18rem 0.6rem;
		border-radius: var(--radius-pill);
		background: var(--primary-container);
		color: var(--on-primary-container);
		white-space: nowrap;
	}

	.android-widget {
		display: flex;
		align-items: center;
		gap: 1.1rem;
		padding: 0.9rem 1.05rem;
		border-radius: var(--radius-lg);
		background: var(--surface-container-low);
	}

	.widget-day-num {
		font-family: var(--font-display);
		font-size: clamp(2.4rem, 4vw, 3.1rem);
		font-weight: 800;
		line-height: 1.08;
		color: var(--ink-primary);
		min-width: 2.6rem;
		text-align: center;
	}

	.widget-details {
		display: flex;
		flex-direction: column;
		gap: 0.1rem;
		min-width: 0;
		border-left: 1px solid var(--outline-hairline);
		padding-left: 1rem;
	}

	.widget-month-year {
		font-family: var(--font-display);
		font-size: 1.12rem;
		font-weight: 700;
		color: var(--ink-primary);
		line-height: 1.3;
	}

	.widget-weekday {
		font-size: 0.94rem;
		font-weight: 600;
		color: var(--ink-secondary);
		line-height: 1.35;
	}

	.widget-weekday.weekend {
		color: var(--accent-primary-text);
	}

	.widget-ad-date {
		font-size: 0.82rem;
		color: var(--ink-muted);
		font-variant-numeric: tabular-nums;
	}

	/* 6 Date Formats Panel */
	.formats-panel {
		background: var(--surface-container-lowest);
		border: 1px solid transparent;
		border-radius: var(--radius-2xl);
		padding: 1.1rem 1.25rem;
		display: flex;
		flex-direction: column;
		flex: 1;
		min-width: 0;
	}

	.formats-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.65rem;
		flex-wrap: wrap;
		margin-bottom: 0.65rem;
	}

	.formats-title-group {
		display: flex;
		align-items: baseline;
		gap: 0.55rem;
		flex-wrap: wrap;
		min-width: 0;
	}

	.formats-title-group h3 {
		margin: 0;
		font-size: 1.05rem;
		font-weight: 700;
	}

	.selected-ad-ref {
		font-size: 0.8rem;
		color: var(--ink-muted);
		font-variant-numeric: tabular-nums;
	}

	.offset-badge {
		font-size: 0.78rem;
		font-weight: 600;
		padding: 0.2rem 0.65rem;
		border-radius: var(--radius-pill);
		background: var(--surface-container-low);
		color: var(--ink-secondary);
		white-space: nowrap;
	}

	.offset-badge.is-today {
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	.formats-filter {
		margin-bottom: 0.7rem;
	}

	.formats-list {
		display: flex;
		flex-direction: column;
		flex: 1;
		justify-content: space-between;
	}

	.format-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.65rem;
		padding: 0.52rem 0;
		border-top: 1px solid var(--outline-hairline);
	}

	.format-text {
		display: flex;
		flex-direction: column;
		min-width: 0;
		flex: 1;
	}

	.format-name {
		font-size: 0.76rem;
		color: var(--ink-muted);
		line-height: 1.3;
	}

	.format-value {
		font-size: 0.96rem;
		font-weight: 600;
		color: var(--ink-primary);
		line-height: 1.4;
		font-variant-numeric: tabular-nums;
		overflow-wrap: anywhere;
	}

	.format-value.mono {
		font-family: var(--font-mono);
		font-size: 0.88rem;
	}

	.format-actions {
		display: inline-flex;
		align-items: center;
		gap: 0.35rem;
		flex-shrink: 0;
	}

	.fmt-btn {
		min-height: 32px;
		padding: 0.26rem 0.72rem;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--surface-container-low);
		color: var(--ink-primary);
		font-size: 0.78rem;
		font-weight: 600;
		white-space: nowrap;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.fmt-btn:hover {
			background: var(--surface-container-high);
		}
	}

	.fmt-btn:active {
		transform: scale(0.96);
		border-radius: var(--shape-morph-active);
	}

	/* Reserved width so Copy -> Copied never shifts layout */
	.copy-btn {
		min-width: 4.6rem;
		text-align: center;
	}

	.copy-btn.copied {
		background: var(--status-success-bg);
		color: var(--status-success);
	}

	.insert-btn {
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	@media (hover: hover) and (pointer: fine) {
		.insert-btn:hover {
			background: var(--accent-primary);
			color: var(--ink-on-accent);
		}
	}

	/* Holidays Preview Panel (Left Column below 30-day grid) */
	.holidays-preview-panel {
		background: var(--surface-container-lowest);
		border: 1px solid transparent;
		border-radius: var(--radius-2xl);
		padding: 1.1rem 1.25rem;
		display: flex;
		flex-direction: column;
		flex: 1;
		gap: 0.65rem;
		min-width: 0;
	}

	.holidays-head {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.65rem;
		flex-wrap: wrap;
	}

	.holidays-title-wrap {
		display: flex;
		align-items: baseline;
		gap: 0.5rem;
		flex-wrap: wrap;
		min-width: 0;
	}

	.holidays-title-wrap h3 {
		margin: 0;
		font-size: 1.02rem;
		font-weight: 700;
		color: var(--ink-primary);
	}

	.holidays-scope {
		font-size: 0.78rem;
		color: var(--ink-muted);
	}

	.coming-soon-pill {
		font-size: 0.76rem;
		font-weight: 600;
		padding: 0.2rem 0.65rem;
		border-radius: var(--radius-pill);
		background: var(--tertiary-container);
		color: var(--on-tertiary-container);
		white-space: nowrap;
	}

	.holidays-list {
		display: flex;
		flex-direction: column;
	}

	.holiday-row {
		display: flex;
		align-items: center;
		gap: 0.75rem;
		padding: 0.48rem 0;
		border-top: 1px solid var(--outline-hairline);
	}

	.holiday-date-chip {
		min-width: 4.5rem;
		text-align: center;
		padding: 0.24rem 0.6rem;
		border-radius: var(--radius-pill);
		background: var(--primary-container);
		color: var(--on-primary-container);
		border: 1px solid transparent;
		font-size: 0.8rem;
		font-weight: 700;
		line-height: 1.3;
		white-space: nowrap;
		flex-shrink: 0;
	}

	.holiday-date-chip.interactive {
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.holiday-date-chip.interactive:hover {
			background: var(--accent-primary);
			color: var(--ink-on-accent);
		}
	}

	.holiday-date-chip.interactive:active {
		transform: scale(0.96);
	}

	.holiday-names {
		display: flex;
		flex-direction: column;
		min-width: 0;
		flex: 1;
	}

	.holiday-ne {
		font-size: 0.9rem;
		font-weight: 600;
		color: var(--ink-primary);
		line-height: 1.35;
	}

	.holiday-en {
		font-size: 0.78rem;
		color: var(--ink-muted);
		line-height: 1.3;
	}

	.holidays-footnote {
		margin: auto 0 0;
		padding-top: 0.55rem;
		border-top: 1px solid var(--outline-hairline);
		font-size: 0.8rem;
		line-height: 1.48;
		color: var(--ink-muted);
	}

	@media (pointer: coarse), (max-width: 47.99rem) {
		.cal-nav-btn {
			width: 48px;
			height: 48px;
		}
		.year-picker,
		.today-jump-btn,
		.fmt-btn,
		.holiday-date-chip.interactive {
			min-height: 48px;
		}
	}

	@media (prefers-contrast: more) {
		.status-box,
		.patro-skeleton,
		.calendar-surface,
		.widget-panel,
		.formats-panel,
		.holidays-preview-panel {
			border-color: var(--border-control);
		}
	}
</style>
