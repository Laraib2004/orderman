// Tells every installed Ordrino app that a new version is available: phones compare
// config/app_update.version_code with their own and offer to download apk_url.
//
// Env: FIREBASE_SERVICE_ACCOUNT (JSON), VERSION_CODE, APK_URL, APK_SHA256,
//      SILENT ("false" when the update should ask the staff, i.e. the commit message has [ask])
const admin = require('firebase-admin');

const { FIREBASE_SERVICE_ACCOUNT, VERSION_CODE, APK_URL, APK_SHA256, SILENT } = process.env;
if (!FIREBASE_SERVICE_ACCOUNT || !VERSION_CODE || !APK_URL || !APK_SHA256) {
	console.error('Missing FIREBASE_SERVICE_ACCOUNT, VERSION_CODE, APK_URL or APK_SHA256');
	process.exit(1);
}

admin.initializeApp({ credential: admin.credential.cert(JSON.parse(FIREBASE_SERVICE_ACCOUNT)) });
const ref = admin.firestore().doc('config/app_update');

(async () => {
	const current = (await ref.get()).data() || {};
	const versionCode = Number(VERSION_CODE);
	// Never announce an older build (e.g. a re-run of an old workflow)
	if (Number(current.version_code) >= versionCode) {
		console.log(`config/app_update already at ${current.version_code}, not lowering it to ${versionCode}`);
		return;
	}
	const silent = SILENT !== 'false';
	await ref.set({ version_code: versionCode, apk_url: APK_URL, apk_sha256: APK_SHA256, silent }, { merge: true });
	console.log(`Phones will now be offered version ${versionCode} (${silent ? 'silent' : 'ask'}): ${APK_URL}`);
})().then(() => process.exit(0), e => { console.error(e); process.exit(1); });
