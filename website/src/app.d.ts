// See https://svelte.dev/docs/kit/types#app.d.ts
declare global {
	namespace App {
		// interface Error {}
		interface Locals {
			isAdmin: boolean;
		}
		// interface PageData {}
		// interface PageState {}
		// interface Platform {}
	}

	interface Window {
		turnstile?: {
			render: (
				el: HTMLElement,
				options: {
					sitekey: string;
					callback: (token: string) => void;
					'expired-callback': () => void;
					'error-callback': (code?: string) => void;
				}
			) => string;
			reset: (id: string) => void;
			remove: (id: string) => void;
		};
	}
}

export {};
