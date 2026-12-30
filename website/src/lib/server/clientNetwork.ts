import { isIPv6 } from 'node:net';

/**
 * The part of a client address that one visitor cannot change at will. An IPv4 address is kept
 * whole. An IPv6 address is cut to its /64 network, because a single connection is normally given
 * the whole /64 and can use any address in it.
 */
export function clientNetwork(ip: string): string {
	const address = ip.trim().toLowerCase().split('%')[0];
	const mapped = /^::ffff:(\d+\.\d+\.\d+\.\d+)$/.exec(address);
	if (mapped) return mapped[1];
	if (!isIPv6(address)) return address;
	const [head, tail] = address.split('::');
	const groups = head ? head.split(':') : [];
	if (tail !== undefined) {
		const after = tail ? tail.split(':') : [];
		// A dotted IPv4 ending stands for two groups.
		const afterCount = after.length + (tail.includes('.') ? 1 : 0);
		while (groups.length + afterCount < 8) groups.push('0');
		groups.push(...after);
	}
	return `${groups.slice(0, 4).map((group) => parseInt(group, 16).toString(16)).join(':')}::/64`;
}
