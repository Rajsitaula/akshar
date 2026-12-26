import type { Page } from './api';

/** A list that loads page by page. T is the shape the endpoint documents. */
export class PagedList<T extends { id: string }> {
	items = $state.raw<T[]>([]);
	cursor = $state<string | null>(null);
	loaded = $state(false);
	loading = $state(false);
	error = $state.raw<unknown>(null);
	#fetch: (cursor?: string) => Promise<Page<Record<string, unknown>>>;
	#run = 0;

	constructor(fetchPage: (cursor?: string) => Promise<Page<Record<string, unknown>>>) {
		this.#fetch = fetchPage;
	}

	async #load(cursor: string | undefined): Promise<void> {
		// A reload while a page is on its way makes that page's answer stale.
		const run = ++this.#run;
		this.loading = true;
		this.error = null;
		try {
			const page = await this.#fetch(cursor);
			if (run !== this.#run) return;
			const next = page.items as unknown as T[];
			// Offsets move when entries are added, so a row can come twice.
			const seen = new Set(cursor ? this.items.map((item) => item.id) : []);
			this.items = cursor ? [...this.items, ...next.filter((item) => !seen.has(item.id))] : next;
			this.cursor = page.nextCursor;
			this.loaded = true;
		} catch (error) {
			if (run === this.#run) this.error = error;
		} finally {
			if (run === this.#run) this.loading = false;
		}
	}

	reload(): Promise<void> {
		return this.#load(undefined);
	}

	async more(): Promise<void> {
		if (this.cursor && !this.loading) await this.#load(this.cursor);
	}

	/** Loads further pages, at most `pages` in all. */
	async fill(pages: number): Promise<void> {
		await this.reload();
		for (let page = 1; page < pages && this.cursor && !this.error; page++) await this.more();
	}

	replace(id: string, patch: Partial<T>): void {
		this.items = this.items.map((item) => (item.id === id ? { ...item, ...patch } : item));
	}

	remove(id: string): void {
		this.items = this.items.filter((item) => item.id !== id);
	}
}
