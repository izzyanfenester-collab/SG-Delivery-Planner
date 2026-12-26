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
