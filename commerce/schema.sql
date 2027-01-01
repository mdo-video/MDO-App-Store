CREATE TABLE IF NOT EXISTS purchases (
  id TEXT PRIMARY KEY,
  session_hash TEXT NOT NULL,
  sku TEXT NOT NULL,
  mode TEXT NOT NULL CHECK(mode IN ('sandbox','live')),
  cents INTEGER NOT NULL CHECK(cents BETWEEN 1 AND 1000000),
  paypal_order TEXT UNIQUE,
  approval_url TEXT,
  capture_id TEXT UNIQUE,
  state TEXT NOT NULL DEFAULT 'pending' CHECK(state IN ('pending','completed')),
  created_at INTEGER NOT NULL,
  completed_at INTEGER,
  UNIQUE(session_hash,sku,mode)
);
CREATE INDEX IF NOT EXISTS purchase_session ON purchases(session_hash,mode);

-- Additive: does not modify previous orders or entitlements.
CREATE TABLE IF NOT EXISTS purchase_contracts (
  purchase_id TEXT PRIMARY KEY REFERENCES purchases(id),
  policy_version TEXT NOT NULL,
  policy_digest TEXT NOT NULL CHECK(length(policy_digest)=64),
  accepted_at INTEGER NOT NULL,
  immediate_delivery INTEGER NOT NULL CHECK(immediate_delivery=1),
  snapshot_json TEXT NOT NULL
);
-- Additive, applied only after 0002. Never send for an unverified payment.
CREATE TABLE IF NOT EXISTS receipt_outbox (
  purchase_id TEXT PRIMARY KEY REFERENCES purchases(id),
  recipient TEXT NOT NULL,
  sender TEXT NOT NULL,
  state TEXT NOT NULL DEFAULT 'awaiting_payment'
    CHECK(state IN ('awaiting_payment','queued','accepted','needs_review')),
  created_at INTEGER NOT NULL,
  next_attempt_at INTEGER NOT NULL,
  first_attempt_at INTEGER,
  attempts INTEGER NOT NULL DEFAULT 0,
  lease_until INTEGER NOT NULL DEFAULT 0,
  lease_token TEXT,
  provider_id TEXT,
  accepted_at INTEGER,
  last_error TEXT
);
CREATE INDEX IF NOT EXISTS receipt_due ON receipt_outbox(state,next_attempt_at,lease_until);
CREATE TRIGGER IF NOT EXISTS receipt_after_verified_payment
AFTER UPDATE OF state ON purchases
WHEN OLD.state='pending' AND NEW.state='completed' AND NEW.mode='live'
BEGIN
  UPDATE receipt_outbox SET state='queued',next_attempt_at=NEW.completed_at
  WHERE purchase_id=NEW.id AND state='awaiting_payment';
END;
