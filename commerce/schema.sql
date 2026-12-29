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
