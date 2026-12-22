# SG Delivery TESTING 911

## Compatibility

Keep the #910 app and backup intact. Its debug certificate is 77a12d6c948307cc18400a8335474e2be99f5500dd1dafc24885b7a098f57ca3. Only the corresponding private signing key allows a direct upgrade. The APK itself cannot supply that key. If unavailable, test on a spare device first. Export and verify the app backup including proof files, history and settings before any migration. Do not remove the old install until restore has been validated. A fresh install needs activation. Official remains separate.

## Signing once

On a trusted admin computer with JDK and GitHub CLI authenticated, use the original TESTING key if available, imported into PKCS12 with alias sgtesting. Otherwise run setup-testing.sh with a new filename to initialise a new signing lineage. Keep two secure offline backups of the keystore and password. Never commit them. Keep the certificate fingerprint as the comparison value for future releases. Do not overwrite an established signing identity. Reuse the pinned signing step and package com.izzyan.sgdeliveryplanner.testing.b909 for subsequent builds, increment versionCode and update the branch filter. Internal emulator APKs must never be distributed.

## Registry

Use a dedicated persistent Upstash Redis database with eviction disabled. Set UPSTASH_REDIS_REST_URL and UPSTASH_REDIS_REST_TOKEN privately on Render and on the trusted admin machine. Keep LTA_ACCOUNT_KEY and TRAFFIC_ALLOWED_KEYS unchanged. Test on a staging instance first. The existing service uses the traffic909 root and node server.mjs. Promote the tested backend files only to the existing endpoint after configuration. Do not switch back to a backend that ignores revocations.

From the branch root with Node 24 and the private variables loaded, run

    node traffic909/registry.mjs issue
    node traffic909/registry.mjs status DEVICE_FINGERPRINT
    node traffic909/registry.mjs revoke DEVICE_FINGERPRINT

Deliver the 32-character code privately to one runner. It expires in 15 minutes. Open Traffic, enter the code and tap Activate. Use Copy for the full fingerprint. Status returns the registration time in Unix milliseconds, revoked, or null for no database record. Legacy IDs remain in the Render allowlist. Revocation takes precedence over the allowlist. The next signed request is denied. A storage outage fails closed, so monitor the database quota. Never enter a Redis token or LTA credential into the app.

## Release checks

Run the B911 workflow after setting secrets. Check the signer digest against the previous distributed package. The emulator checks 121 to 122 on a clean test device. Verify the actual signed update on a registered handset and confirm LTA feeds, revoked access, backup and restoration before distribution.
