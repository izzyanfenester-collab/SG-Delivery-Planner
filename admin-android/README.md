# SG Delivery Private Admin V1.2 Official

## Updating an authorised phone

Open the signed Private Admin V1.2 Official APK and choose **Update**. Keep the existing
installation and app data. Unlock the panel with the phone screen lock. Runner Build #912
is a separate application and requires no update. Distribute the Admin APK privately.
Never attach it to the runner release feed.

V1.2 Official (version code 5) keeps the installed Android application ID
`com.izzyan.sgdeliveryadmin.testing`, the original persistent SG911 signing certificate
and the Android Keystore alias. The historical suffix preserves the existing installation.
The signing key is also used by runner TESTING. It is separate from the runner Official key
and cannot authorise an admin API request. Keep the signer pinned for subsequent updates.
Use a different application ID for future side-by-side test builds.

## Access control

No LTA key, Redis token, web OAuth credentials or shared admin credential in APK.
The phone generates an ECDSA key in Android Keystore, requiring secure screen lock.
Every HTTPS admin operation is signed, time-bound and includes an atomic Redis replay guard.
The API denies all requests until ADMIN_ANDROID_KEYS has at least one authorised
64-character lowercase SHA-256 public-key fingerprint. This is distinct from TRAFFIC_ALLOWED_KEYS.
Keep ADMIN_PANEL_ENABLED=false. The former browser portal stays disabled.

## First use (owner only)
1. Install the verified Official APK. Enable Android secure screen lock.
2. Open admin app and copy the public admin fingerprint. Do not send any password or private key.
3. Owner verifies the fingerprint displayed on the physical phone and enters it into the existing
   production Render service environment variable ADMIN_ANDROID_KEYS. Multiple admin fingerprints
   may be comma separated. Do not change LTA/Upstash settings or runner allowlist.
4. Deploy only the verified backend commit. Unlock app using Android device credential,
   check status, then create a test runner code and confirm redemption.
5. If phone is lost, remove its fingerprint from ADMIN_ANDROID_KEYS and redeploy. Do not remove
   runner registrations. Uninstall or clearing app data may require one-time admin pairing again.

Codes expire after 900 seconds. Share privately with the intended runner.
The status display reports API and registry connectivity and cumulative refresh statistics.
Check individual traffic feeds separately for freshness.

## Runner access in V1.1
In Manage devices, use **Unrevoke access** on a revoked card and confirm. The backend restores
the saved date, or the original legacy allowlist entry when there was no date. If that information
is missing for a nonlegacy device, it stays blocked. A new registration requires a new code.

Long-press a runner card and choose **Delete runner** only after checking the masked ID. Cancel
leaves it unchanged. Delete applies to that device only, erasing its registration, name, timestamps
and revision. For a legacy device the server keeps only a denial marker to prevent automatic return
via TRAFFIC_ALLOWED_KEYS. A valid unused code can enrol a removed phone again. Existing delivery,
history and payment data on runner phones is untouched. A new request checks the current state.
An open #912 app checks registration about every two minutes while connected and traffic is enabled.

## Manage Sellers in V1.2
Unlock as before. Open **Manage Sellers**, connect once with your dedicated seller admin login.
Every seller has their own account using their own real email. Add Seller generates an initial
secure password for private delivery; save it before pressing Done. The cloud registry contains
no password or customer delivery data. A confirmed password reset sends a link to the selected
seller’s email. Revoke/Restore changes only that seller’s cloud access, not device registration,
local order history, or customer data. The original runner controls are unchanged.
