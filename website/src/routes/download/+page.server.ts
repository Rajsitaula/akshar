import type { PageServerLoad } from './$types';
import { FDROID_DISTRIBUTION, getFdroidQrPayload } from '$lib/releases';
import { encodeQrCode, renderQrSvgPath } from '$lib/qr';

export const load: PageServerLoad = () => {
	const fdroidQrPayload = getFdroidQrPayload(FDROID_DISTRIBUTION);
	const fdroidQrSvg = renderQrSvgPath(encodeQrCode(fdroidQrPayload), 4);

	return {
		fdroidQrPayload,
		fdroidQrSvg
	};
};
