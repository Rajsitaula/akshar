/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * Container entrypoint for ghcr.io/rajsitaula/akshar-web.
 *
 * - Two-container Compose mode (`AKSHAR_API_ORIGIN` is set, e.g. `http://api:8080`):
 *   Starts SvelteKit (`build/index.js`) alone and forwards `/api/v1/*` to the sibling `api` container.
 * - Single-container compatibility mode (`AKSHAR_API_ORIGIN` is unset, `DATABASE_URL` is set,
 *   and `/app/bin/akshar-api` is present — e.g. Rajlab before updating compose.yml):
 *   Starts `/app/bin/akshar-api serve` on internal loopback `127.0.0.1:8080`, derives deterministic
 *   domain-separated auth and voice-encryption keys from `ADMIN_SESSION_SECRET` when dedicated
 *   env vars are not yet provided, sets `AKSHAR_API_ORIGIN=http://127.0.0.1:8080`, and runs
 *   SvelteKit in the same container with clean signal forwarding.
 */

import { spawn } from 'node:child_process';
import crypto from 'node:crypto';
import { existsSync } from 'node:fs';

const API_BINARY = process.env.AKSHAR_API_BIN || '/app/bin/akshar-api';
const EMBEDDED_PORT = process.env.AKSHAR_EMBEDDED_API_PORT || '8080';
const EMBEDDED_ADDR = `127.0.0.1:${EMBEDDED_PORT}`;
const EMBEDDED_ORIGIN = `http://${EMBEDDED_ADDR}`;

function deriveKey(secret, info, byteLength) {
	return Buffer.from(crypto.hkdfSync('sha256', Buffer.from(secret, 'utf8'), Buffer.alloc(0), Buffer.from(info, 'utf8'), byteLength));
}

function buildEmbeddedApiEnv() {
	const env = { ...process.env };
	env.AKSHAR_API_ADDR = EMBEDDED_ADDR;
	if (!env.AKSHAR_PUBLIC_ORIGIN?.trim()) {
		env.AKSHAR_PUBLIC_ORIGIN = env.ORIGIN?.trim() || 'http://127.0.0.1:3000';
	}
	const fallbackSecret = env.ADMIN_SESSION_SECRET?.trim() || '';
	if (!env.AKSHAR_AUTH_SECRET?.trim() && fallbackSecret.length >= 16) {
		env.AKSHAR_AUTH_SECRET = deriveKey(fallbackSecret, 'akshar-auth-secret-v1', 32).toString('hex');
	}
	if (!env.AKSHAR_VOICE_MASTER_KEY?.trim() && fallbackSecret.length >= 16) {
		env.AKSHAR_VOICE_MASTER_KEY = deriveKey(fallbackSecret, 'akshar-voice-master-v1', 32).toString('base64');
	}
	if (env.AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED === undefined) {
		env.AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED = 'true';
	}
	return env;
}

async function waitForApiReady(timeoutMs = 5000) {
	const deadline = Date.now() + timeoutMs;
	while (Date.now() < deadline) {
		try {
			const res = await fetch(`${EMBEDDED_ORIGIN}/healthz`, { signal: AbortSignal.timeout(500) });
			if (res.ok) return true;
		} catch {
			// API still binding loopback socket
		}
		await new Promise((resolve) => setTimeout(resolve, 100));
	}
	return false;
}

let shuttingDown = false;
let apiChild = null;
let restartTimer = null;
let restartDelayMs = 500;

function startEmbeddedApi() {
	if (shuttingDown) return;
	const child = spawn(API_BINARY, ['serve'], {
		env: buildEmbeddedApiEnv(),
		stdio: 'inherit'
	});
	apiChild = child;
	child.on('exit', (code, signal) => {
		if (apiChild === child) apiChild = null;
		if (shuttingDown) return;
		console.error(`akshar-api sidecar exited (code=${code}, signal=${signal}); restarting in ${restartDelayMs}ms`);
		restartTimer = setTimeout(() => {
			restartTimer = null;
			startEmbeddedApi();
		}, restartDelayMs);
		restartDelayMs = Math.min(restartDelayMs * 2, 15_000);
	});
}

function shutdown(signal) {
	if (shuttingDown) return;
	shuttingDown = true;
	if (restartTimer) clearTimeout(restartTimer);
	if (apiChild) {
		try {
			apiChild.kill(signal);
		} catch {
			// already exited
		}
	}
}

async function main() {
	const hasExplicitOrigin = Boolean(process.env.AKSHAR_API_ORIGIN?.trim());
	const canEmbed = !hasExplicitOrigin && Boolean(process.env.DATABASE_URL?.trim()) && existsSync(API_BINARY);

	if (canEmbed) {
		process.env.AKSHAR_API_ORIGIN = EMBEDDED_ORIGIN;
		startEmbeddedApi();
		await waitForApiReady(5000);
		restartDelayMs = 500;
	}

	const webChild = spawn(process.execPath, ['build/index.js'], {
		env: process.env,
		stdio: 'inherit'
	});

	for (const sig of ['SIGTERM', 'SIGINT']) {
		process.on(sig, () => {
			shutdown(sig);
			try {
				webChild.kill(sig);
			} catch {
				// already exited
			}
		});
	}

	webChild.on('exit', (code, signal) => {
		shutdown('SIGTERM');
		if (signal) process.exit(128);
		process.exit(code ?? 0);
	});
}

main().catch((err) => {
	console.error('container startup failed:', err);
	shutdown('SIGTERM');
	process.exit(1);
});
