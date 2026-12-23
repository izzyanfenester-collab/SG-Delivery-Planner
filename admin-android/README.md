# SG Delivery Private Admin V1.1 TESTING

Separate, non-debuggable Android app, package com.izzyan.sgdeliveryadmin.testing.
No LTA key, Redis token, web OAuth credentials or shared admin credential in APK.
The phone generates an ECDSA key in Android Keystore, requiring secure screen lock.
Every HTTPS admin operation is signed, time-bound and includes an atomic Redis replay guard.
The API denies all requests until ADMIN_ANDROID_KEYS has at least one authorised
64-character lowercase SHA-256 public-key fingerprint. This is distinct from TRAFFIC_ALLOWED_KEYS.
Keep ADMIN_PANEL_ENABLED=false; the former browser portal stays disabled.

## First use (owner only)
1. Install verified TESTING APK. Enable Android secure screen lock.
2. Open admin app and copy the public admin fingerprint. Do not send any password or private key.
3. Owner verifies the fingerprint displayed on the physical phone and enters it into the existing
   production Render service environment variable ADMIN_ANDROID_KEYS. Multiple admin fingerprints
   may be comma separated. Do not change LTA/Upstash settings or runner allowlist.
4. Deploy only the verified backend commit. Unlock app using Android device credential,
   check status, then create a test runner code and confirm redemption.
5. If phone is lost, remove its fingerprint from ADMIN_ANDROID_KEYS and redeploy; do not remove
   runner registrations. Uninstall or clearing app data may require one-time admin pairing again.

Codes expire after 900 seconds. Share privately with the intended runner.
The status display reflects API and registry connectivity and cumulative refresh statistics,
not a promise that a particular road feed is fresh. No polling or paid services.
TESTING uses the existing persistent SG911 testing signer (separate package from runner).
For a future admin Official release, configure a dedicated persistent admin signer and migration plan.
Do not distribute this app as a runner update or merge it into runner Official.

## Runner access in V1.1
Install over V1.0 TESTING using Android Update. Keep the package, signer and Android Keystore alias.
In Manage devices, use **Unrevoke access** on a revoked card and confirm. The backend restores
the saved date, or the original legacy allowlist entry when there was no date. If that information
is missing for a nonlegacy device, it stays blocked. A new registration requires a new code.

Long-press a runner card and choose **Delete runner** only after checking the masked ID. Cancel
leaves it unchanged. Delete applies to that device only, erasing its registration, name, timestamps
and revision. For a legacy device the server keeps only a denial marker to prevent automatic return
via TRAFFIC_ALLOWED_KEYS. A valid unused code can enrol a removed phone again. Existing delivery,
history and payment data on runner phones is untouched. A new request checks the current state.
An open #912 app checks registration about every two minutes while connected and traffic is enabled.
