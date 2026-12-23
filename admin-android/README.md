# SG Delivery Private Admin V1 TESTING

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

Codes expire after 900 seconds; share privately with intended runner. Revocation is explicit
and irreversible from this app; verify the device fingerprint before confirming.
The status display reflects API and registry connectivity and cumulative refresh statistics,
not a promise that a particular road feed is fresh. No polling or paid services.
TESTING uses the existing persistent SG911 testing signer (separate package from runner).
For a future admin Official release, configure a dedicated persistent admin signer and migration plan.
Do not distribute this app as a runner update or merge it into runner Official.
