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
