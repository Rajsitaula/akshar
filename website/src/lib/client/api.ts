/**
 * The one browser module that talks to /api/v1.
 *
 * Privacy rule: ordinary typing stays in the browser. This module is used only for explicit
 * actions (sending a correction or Lab answer, signing in, account pages, Voice Lab,
 * moderation) and must never be imported by keyboard, transliteration or engine code.
 * importBoundary.test.ts enforces that. Typed text never goes into a URL.
 */

const BASE = '/api/v1';

export class ApiError extends Error {
	constructor(
		readonly status: number,
		readonly code: string,
		readonly errors: string[],
		readonly existingId: string | null = null,
		/** Seconds to wait, from Retry-After. */
		readonly retryAfter: number | null = null
	) {
		super(errors[0] ?? code);
		this.name = 'ApiError';
	}
}

export type TextMode =
	| 'transliteration'
	| 'reverse_transliteration'
	| 'translation'
	| 'word_correction'
	| 'best_suggestion'
	| 'sentence_improvement'
	| 'vocabulary_verify';

export type SubmissionStatus =
	| 'pending'
	| 'validated'
	| 'moderated'
	| 'accepted'
	| 'rejected'
	| 'appealed'
	| 'withdrawn';

export interface Features {
	accounts: boolean;
	signIn: { google: boolean; github: boolean; email: boolean };
	voice: { collection: boolean; guestCollection?: boolean };
	turnstileSiteKey: string | null;
}

export interface SessionUser {
	id: string;
	email: string | null;
	displayName: string | null;
	locale: 'en' | 'ne';
	status: string;
	leaderboardOptIn: boolean;
	leaderboardName: string | null;
	recentlySignedIn: boolean;
}

export interface Session {
	user: SessionUser | null;
	csrfToken: string | null;
	roles: string[];
	hasVoiceSession?: boolean;
}

export interface LabTask {
	id: string;
	mode: TextMode;
	payload: Record<string, unknown>;
	variety: string | null;
	engineVersion: string | null;
	datasetVersion: string | null;
}

export interface SubmissionInput {
	mode: TextMode;
	taskId?: string;
	payload: Record<string, unknown>;
	variety?: string;
	/** The person must have ticked the box; never preset it. */
	cc0Consent: boolean;
	consentTextVersion: string;
	engineVersion?: string;
	datasetVersion?: string;
	clientBuild?: string;
	turnstileToken?: string;
}

export interface ReviewItem {
	id: string;
	mode: TextMode;
	revision: number;
	variety: string | null;
	payload: Record<string, unknown>;
}

export interface VoiceConsentInput {
	versionId: string;
	locale: 'en' | 'ne';
	store: boolean;
	trainingEval: boolean;
	publicDataset: boolean;
	attribution: boolean;
	adultConfirmed: boolean;
}

export interface Page<T> {
	items: T[];
	nextCursor: string | null;
}

let csrfToken: string | null = null;

type Query = Record<string, string | number | undefined>;

function withQuery(path: string, query?: Query): string {
	const params = new URLSearchParams();
	for (const [name, value] of Object.entries(query ?? {})) {
		if (value !== undefined && value !== '') params.set(name, String(value));
	}
	const encoded = params.toString();
	return encoded ? `${path}?${encoded}` : path;
}

async function failureFrom(response: Response): Promise<ApiError> {
	let body: { code?: string; errors?: string[]; existingId?: string | null } = {};
	try {
		body = await response.json();
	} catch {
		// Not JSON: an edge or proxy error page.
	}
	const retry = Number(response.headers.get('retry-after'));
	return new ApiError(
		response.status,
		body.code ?? 'request_failed',
		body.errors ?? ['The request could not be completed.'],
		body.existingId ?? null,
		Number.isFinite(retry) && retry > 0 ? retry : null
	);
}

interface Send {
	method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
	query?: Query;
	json?: unknown;
	body?: Blob;
}

async function send(path: string, options: Send = {}): Promise<Response> {
	const method = options.method ?? 'GET';
	const write = method !== 'GET';
	const attempt = async () => {
		const headers: Record<string, string> = {};
		let body: BodyInit | undefined = options.body;
		if (options.body) {
			headers['content-type'] = 'audio/wav';
		} else if (write) {
			headers['content-type'] = 'application/json';
			body = JSON.stringify(options.json ?? {});
		}
		if (write && csrfToken) headers['x-csrf-token'] = csrfToken;
		try {
			return await fetch(BASE + withQuery(path, options.query), {
				method,
				headers,
				body,
				credentials: 'same-origin'
			});
		} catch {
			throw new ApiError(0, 'network_error', ['You appear to be offline.']);
		}
	};

	let response = await attempt();
	if (write && response.status === 403) {
		const failure = await failureFrom(response.clone());
		// The token is missing or out of date (first write, or signed in in another tab).
		if (failure.code === 'csrf_failed') {
			await getSession();
			if (csrfToken) response = await attempt();
		}
	}
	if (!response.ok) throw await failureFrom(response);
	return response;
}

async function call<T>(path: string, options: Send = {}): Promise<T> {
	return (await send(path, options)).json() as Promise<T>;
}

async function done(path: string, options: Send): Promise<void> {
	await send(path, options);
}

const id = encodeURIComponent;

// Features and sign-in.

export const getFeatures = () => call<Features>('/features');

export async function getSession(): Promise<Session> {
	const session = await call<Session>('/auth/session');
	csrfToken = session.csrfToken;
	return session;
}

/** A full-page navigation target, not a fetch. `link` adds a method to the signed-in account. */
export const signInUrl = (provider: 'google' | 'github', returnTo = '/', link = false) =>
	BASE + withQuery(`/auth/${provider}/start`, { returnTo, link: link ? '1' : undefined });

export const startEmailSignIn = (input: {
	email: string;
	locale?: 'en' | 'ne';
	returnTo?: string;
	turnstileToken?: string;
}) => done('/auth/email/start', { method: 'POST', json: input });

export async function verifyEmailSignIn(
	input: { token: string } | { email: string; code: string }
): Promise<{ returnTo: string }> {
	const result = await call<{ returnTo: string }>('/auth/email/verify', { method: 'POST', json: input });
	await getSession();
	return result;
}

export async function signOut(): Promise<void> {
	await done('/auth/logout', { method: 'POST' });
	csrfToken = null;
}

// The signed-in person's own data.

export const getMe = () => call<{ user: Record<string, unknown>; roles: string[] }>('/me');

export const updateMe = (patch: {
	displayName?: string;
	locale?: 'en' | 'ne';
	leaderboardOptIn?: boolean;
	leaderboardName?: string;
}) => call<{ user: Record<string, unknown> }>('/me', { method: 'PATCH', json: patch });

export const listIdentities = () => call<{ items: Record<string, unknown>[] }>('/me/identities');
export const unlinkIdentity = (identityId: string) =>
	done(`/me/identities/${id(identityId)}`, { method: 'DELETE' });
export const listSessions = () => call<{ items: Record<string, unknown>[] }>('/me/sessions');
export const revokeSession = (sessionId: string) =>
	done(`/me/sessions/${id(sessionId)}`, { method: 'DELETE' });

/** Everything held about the account, as a downloadable file. */
export const exportMyData = async () => (await send('/me/export')).blob();

export const requestDeletion = (deleteRecordingsNow: boolean) =>
	call<{ deletionDue: string }>('/me/deletion', { method: 'POST', json: { deleteRecordingsNow } });
export const cancelDeletion = () => done('/me/deletion', { method: 'DELETE' });

export const listMySubmissions = (cursor?: string) =>
	call<Page<Record<string, unknown>>>('/me/submissions', { query: { cursor } });
export const withdrawSubmission = (submissionId: string) =>
	done(`/me/submissions/${id(submissionId)}/withdraw`, { method: 'POST' });
export const appealSubmission = (submissionId: string, statement: string) =>
	done(`/me/submissions/${id(submissionId)}/appeal`, { method: 'POST', json: { statement } });

export interface Points {
	balances: { pending: number; verified: number };
	ledger: Record<string, unknown>[];
	nextCursor: string | null;
	badges: Record<string, unknown>[];
	streak: { current: number; longest: number };
}

export const getMyPoints = (cursor?: string) => call<Points>('/me/points', { query: { cursor } });
export const getLeaderboard = (period: 'all' | '30d' = 'all') =>
	call<Record<string, unknown>>('/leaderboard', { query: { period } });
export const getDailyChallenges = () => call<Record<string, unknown>>('/daily-challenges');

// Language Lab.

export const listTasks = (mode?: TextMode, variety?: string, limit?: number) =>
	call<{ tasks: LabTask[] }>('/lab/tasks', { query: { mode, variety, limit } });

export const submit = (input: SubmissionInput) =>
	call<{
		submission: { id: string; mode: TextMode; status: SubmissionStatus; revision: number };
		merged: boolean;
		pointsPending: number;
	}>('/lab/submissions', { method: 'POST', json: input });

export const getReviewQueue = (mode?: TextMode, limit?: number) =>
	call<{ items: ReviewItem[] }>('/lab/review-queue', { query: { mode, limit } });

export const reviewSubmission = (
	submissionId: string,
	input: { verdict: 'agree' | 'disagree' | 'unsure'; comment?: string; turnstileToken?: string }
) => done(`/lab/submissions/${id(submissionId)}/reviews`, { method: 'POST', json: input });

export const reportSubmission = (
	submissionId: string,
	input: {
		reason: 'spam' | 'pii' | 'abusive' | 'wrong_language' | 'copyright' | 'other';
		details?: string;
		turnstileToken?: string;
	}
) => done(`/lab/submissions/${id(submissionId)}/reports`, { method: 'POST', json: input });

// Voice Lab.

export const getVoiceConsent = (locale: 'en' | 'ne') =>
	call<{ consent: { versionId: string; locale: string; body: Record<string, string>; bodySha256: string } }>(
		'/voice/consent',
		{ query: { locale } }
	);

export const listVoicePrompts = (limit?: number) =>
	call<{ prompts: { id: string; payload: Record<string, unknown>; variety: string | null }[] }>(
		'/voice/prompts',
		{ query: { limit } }
	);

export const createRecording = (input: {
	taskId: string;
	variety?: string;
	consent: VoiceConsentInput;
	turnstileToken?: string;
}) =>
	call<{ recording: { id: string; uploadPath: string; expiresAt: string; maxBytes: number } }>(
		'/voice/recordings',
		{ method: 'POST', json: input }
	);

/** Uploads a WAV (PCM, 16 or 48 kHz, mono) the person has listened to and chosen to send. */
export const uploadRecording = (recordingId: string, wav: Blob) =>
	call<{ recording: { id: string; state: string; durationMs: number }; submissionId: string; pointsPending: number }>(
		`/voice/recordings/${id(recordingId)}/audio`,
		{ method: 'PUT', body: wav }
	);

export const listMyRecordings = (cursor?: string) =>
	call<Page<Record<string, unknown>>>('/me/recordings', { query: { cursor } });
export const getMyRecordingAudio = async (recordingId: string) =>
	(await send(`/me/recordings/${id(recordingId)}/audio`)).blob();
export const deleteRecording = (recordingId: string) =>
	done(`/me/recordings/${id(recordingId)}`, { method: 'DELETE' });
export const withdrawVoice = (
	kind: 'delete' | 'withdraw_training' | 'withdraw_public' | 'withdraw_attribution',
	recordingId?: string
) => done('/me/voice/withdrawals', { method: 'POST', json: { kind, recordingId } });

// Moderation and administration.

export const getModerationQueue = (query?: Query) =>
	call<Page<Record<string, unknown>>>('/mod/queue', { query });
export const getModerationItem = (submissionId: string) =>
	call<Record<string, unknown>>(`/mod/submissions/${id(submissionId)}`);
export const decideSubmission = (
	submissionId: string,
	input: { decision: 'accept' | 'reject' | 'reopen' | 'release'; revision: number; reason: string }
) =>
	call<{ submission: { id: string; status: SubmissionStatus; revision: number } }>(
		`/mod/submissions/${id(submissionId)}/decision`,
		{ method: 'POST', json: input }
	);
export const getModeratorAudio = async (recordingId: string) =>
	(await send(`/mod/recordings/${id(recordingId)}/audio`)).blob();

export const createTask = (input: {
	taskKey: string;
	mode: TextMode | 'voice_prompt';
	payload: Record<string, unknown>;
	sourceId: string;
	variety?: string;
	engineVersion?: string;
	datasetVersion?: string;
}) =>
	call<{ task: { id: string; taskKey: string; version: number; status: string } }>('/admin/tasks', {
		method: 'POST',
		json: input
	});
export const publishTask = (taskId: string) => done(`/admin/tasks/${id(taskId)}/publish`, { method: 'POST' });
export const retireTask = (taskId: string) => done(`/admin/tasks/${id(taskId)}/retire`, { method: 'POST' });

export const listSnapshots = (cursor?: string) =>
	call<Page<Record<string, unknown>>>('/admin/snapshots', { query: { cursor } });
export const createSnapshot = (input: {
	name: string;
	modes: (TextMode | 'voice_prompt')[];
	includeLegacy?: boolean;
	publicRelease?: boolean;
}) => call<{ snapshot: Record<string, unknown> }>('/admin/snapshots', { method: 'POST', json: input });
export const snapshotDownloadUrl = (snapshotId: string, part: 'data' | 'manifest' = 'data') =>
	BASE + withQuery(`/admin/snapshots/${id(snapshotId)}/download`, { part });

export const setUserRoles = (userId: string, roles: ('moderator' | 'admin')[]) =>
	done(`/admin/users/${id(userId)}/roles`, { method: 'PUT', json: { roles } });
