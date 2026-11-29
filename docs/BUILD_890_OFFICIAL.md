# Build 890 Official — reviewed fixes

The user explicitly requested fixing the reviewed issues and creating an Official APK.

- Baseline: B889 Official, commit `76b2a9d7e665600e28a382f6ae93c680b7618456`.
- Reviewed corrections: `40fb4a5ace4820ba30da53781ae1164bac7303f3` (22 exact source/test files).
- New version: `1.4.79-b890`, versionCode `99`, Official package `com.izzyan.sgdeliveryplanner`.
- Signing certificate: the existing protected Official signing certificate.

Includes cache identity correction, failed-restore rollback, combined tax-override limits, bounded HTTP/ZIP metadata, stamp fallback for large fonts, background PNG decoding and deterministic UI-date fixtures.

The release workflow validates all 748 tests, all 18 existing approved UI render references, zero lint errors, all 439 original application assets, release packaging and the signed upgrade identity before publishing. It restores the exact B889 APK assets and refuses to overwrite an existing B890 release or replace a newer stable release.

Database schema version 1 and existing storage namespaces are retained. Restore compensates ordinary failures; durable cross-store recovery after process death remains a separate design task. Physical-phone upgrade, driving and frame-time measurements are not claimed.
