# SG Delivery Excel V6.1 testing

Daily seller workflow: paste orders, ensure READY, select Batch Input under Map Optimization, click **Generate & Copy Link**, share the link privately to the intended runner. No workbook upload or manually entered API token. The first registered runner to claim an AUTO link owns that batch; further runners cannot retrieve its details.

## One-time seller registration

An authorized testing administrator creates an invitation with POST /v2/sellers/invite (administrator authentication only). It returns a single-use activation code, expiry (15 minutes), and seller ID. No administrator credential is embedded in the spreadsheet or exposed to the seller. The seller enters that one-time activation code when first clicking the Excel button. Excel exchanges it directly over TLS and stores the returned random credential under the current Windows user's Credential Manager target SGDeliveryExcelTesting. It never writes it into a spreadsheet or URL. Subsequent ordinary clicks use that credential automatically. Revocation invalidates credentials on the server. Windows desktop Excel VBA is required. Test without customer data.

## Testing deployment

Apply the additive seller_invites and seller_credentials schema to the dedicated TESTING D1 database before deploying this revision. Do not change Official registry, LTA backend or existing device records. Keep Worker Free and existing encryption, publisher and runner allowlist secrets. Set APP_LINK_SHA256 to the verified signing certificate of the testing APK artifact; test HTTPS Android App Links. The original /v1/batches still requires administrator publishing authorization. /v2/batches accepts a registered seller credential, or testing administrator credential. Only the test admin can invite/revoke sellers. A seller credential cannot invite/revoke or bypass the runner authentication. All six local backend tests must pass.
