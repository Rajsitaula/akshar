/**
 * In-memory sliding-window rate limiter keyed by client network + route bucket.
 */

import { clientNetwork } from './clientNetwork';

export interface RateLimitRule {
	maxRequests: number;
	windowMs: number;
}

export interface RateLimitResult {
	allowed: boolean;
	remaining: number;
	resetAt: number;
	retryAfterSeconds: number;
}

export const DEFAULT_RATE_LIMITS: Record<string, RateLimitRule> = {
	submit: { maxRequests: 12, windowMs: 10 * 60 * 1000 },
	vote: { maxRequests: 45, windowMs: 10 * 60 * 1000 },
	report: { maxRequests: 10, windowMs: 10 * 60 * 1000 },
	admin_login: { maxRequests: 8, windowMs: 15 * 60 * 1000 }
};

export class SlidingWindowRateLimiter {
	private readonly buckets = new Map<string, number[]>();
	private readonly nowFn: () => number;
	private readonly maxBuckets: number;

	constructor(options: { now?: () => number; maxBuckets?: number } = {}) {
		this.nowFn = options.now ?? (() => Date.now());
		this.maxBuckets = options.maxBuckets ?? 10_000;
	}

	check(ip: string, bucket: string, rule?: RateLimitRule): RateLimitResult {
		const effectiveRule = rule ?? DEFAULT_RATE_LIMITS[bucket] ?? { maxRequests: 30, windowMs: 60_000 };
		const now = this.nowFn();
		const cutoff = now - effectiveRule.windowMs;
		const key = `${bucket}:${clientNetwork(ip) || 'unknown'}`;

		const existing = this.buckets.get(key) ?? [];
		const active = existing.filter((ts) => ts > cutoff);

		if (active.length >= effectiveRule.maxRequests) {
			const oldest = active[0] ?? now;
			const resetAt = oldest + effectiveRule.windowMs;
			const retryAfterSeconds = Math.max(1, Math.ceil((resetAt - now) / 1000));
			this.buckets.set(key, active);
			return {
				allowed: false,
				remaining: 0,
				resetAt,
				retryAfterSeconds
			};
		}

		active.push(now);
		this.buckets.set(key, active);

		if (this.buckets.size > this.maxBuckets) {
			this.prune(cutoff);
		}

		const resetAt = (active[0] ?? now) + effectiveRule.windowMs;
		return {
			allowed: true,
			remaining: Math.max(0, effectiveRule.maxRequests - active.length),
			resetAt,
			retryAfterSeconds: 0
		};
	}

	private prune(cutoff: number): void {
		for (const [key, timestamps] of this.buckets.entries()) {
			const kept = timestamps.filter((ts) => ts > cutoff);
			if (kept.length === 0) {
				this.buckets.delete(key);
			} else {
				this.buckets.set(key, kept);
			}
		}
	}

	reset(): void {
		this.buckets.clear();
	}
}

export const rateLimiter = new SlidingWindowRateLimiter();
