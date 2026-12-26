CREATE TABLE IF NOT EXISTS batches (
 id_hash TEXT PRIMARY KEY, runner_fp TEXT NOT NULL, expires INTEGER NOT NULL,
 iv TEXT NOT NULL, ciphertext TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS batches_expiry ON batches(expires);
CREATE TABLE IF NOT EXISTS awb_reservations (
 awb TEXT PRIMARY KEY, batch_hash TEXT NOT NULL, expires INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS awb_expiry ON awb_reservations(expires);
CREATE TABLE IF NOT EXISTS nonces (
 key TEXT PRIMARY KEY, expires INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS nonce_expiry ON nonces(expires);

CREATE TABLE IF NOT EXISTS seller_invites (
 code_hash TEXT PRIMARY KEY, seller_id TEXT NOT NULL, label TEXT NOT NULL,
 expires INTEGER NOT NULL, redeemed INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS seller_invite_expiry ON seller_invites(expires);
CREATE TABLE IF NOT EXISTS seller_credentials (
 token_hash TEXT PRIMARY KEY, seller_id TEXT NOT NULL UNIQUE,
 label TEXT NOT NULL, created INTEGER NOT NULL, revoked INTEGER NOT NULL DEFAULT 0
);
