/**
 * The one shared account state of the browser tab. Nothing is fetched on import or by reading it:
 * a page or the header calls load(), and a visitor who has never signed in triggers no account
 * request at all outside the account pages.
 */
import type { Features, SessionUser } from './api';
import { signOut as endSession } from './api';
import { isCode, loadAccount, type Availability } from './account';

/** Not a credential, only a note that a session may exist, so guests cost no request. */
const HINT_KEY = 'akshar_account';

function setHint(on: boolean): void {
	try {
		if (on) localStorage.setItem(HINT_KEY, '1');
		else localStorage.removeItem(HINT_KEY);
	} catch {
		// Storage is blocked: the header then shows "Sign in" until an account page is opened.
	}
}

class AccountSession {
	/** null until the first load has finished. */
	availability = $state<Availability | null>(null);
	features = $state.raw<Features | null>(null);
	user = $state.raw<SessionUser | null>(null);
	roles = $state.raw<string[]>([]);
	error = $state.raw<unknown>(null);
	#pending: Promise<void> | null = null;

	get ready(): boolean {
		return this.availability !== null;
	}
	get accountsAvailable(): boolean {
		return this.availability === 'available';
	}
	get isAdmin(): boolean {
		return this.user !== null && this.roles.includes('admin');
	}
	get isModerator(): boolean {
		return this.isAdmin || (this.user !== null && this.roles.includes('moderator'));
	}

	/** Loads once per tab; later calls reuse the answer. */
	load(): Promise<void> {
		return this.ready && this.availability !== 'failed' ? Promise.resolve() : this.refresh();
	}

	/** For account pages. A site without the accounts API is not asked, it is known to have none. */
	start(apiConfigured: boolean): Promise<void> {
		if (apiConfigured) return this.refresh();
		this.clear();
		this.availability = 'unavailable';
		return Promise.resolve();
	}

	refresh(): Promise<void> {
		// Module state is shared between requests on the server, so it is only ever filled here.
		if (typeof window === 'undefined') return Promise.resolve();
		this.#pending ??= loadAccount()
			.then((next) => {
				this.error = next.error;
				// A dropped connection is no reason to take the page away from someone signed in.
				if (next.availability === 'failed' && this.user) return;
				this.features = next.features;
				this.user = next.user;
				this.roles = next.roles;
				this.availability = next.availability;
				if (next.availability !== 'failed') setHint(next.user !== null);
			})
			.finally(() => (this.#pending = null));
		return this.#pending;
	}

	/** For the header: asks the server only when someone has signed in from this browser. */
	loadIfKnown(): void {
		try {
			if (localStorage.getItem(HINT_KEY) === null) return;
		} catch {
			return;
		}
		void this.load();
	}

	/** Call before leaving for a provider, so the header checks for a session on return. */
	expectSignIn(): void {
		setHint(true);
	}

	/** The server has already ended the session. */
	clear(): void {
		this.user = null;
		this.roles = [];
		setHint(false);
	}

	/** Panels report failures here, so an ended session or a changed account shows at once. */
	noteFailure(error: unknown): void {
		if (isCode(error, 'unauthorized')) this.clear();
		else if (isCode(error, 'deletion_pending') || isCode(error, 'recent_sign_in_required')) void this.refresh();
	}

	async signOut(): Promise<void> {
		await endSession();
		this.clear();
	}
}

export const session = new AccountSession();
