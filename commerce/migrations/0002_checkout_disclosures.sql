-- Additive: does not modify previous orders or entitlements.
CREATE TABLE IF NOT EXISTS purchase_contracts (
  purchase_id TEXT PRIMARY KEY REFERENCES purchases(id),
  policy_version TEXT NOT NULL,
  policy_digest TEXT NOT NULL CHECK(length(policy_digest)=64),
  accepted_at INTEGER NOT NULL,
  immediate_delivery INTEGER NOT NULL CHECK(immediate_delivery=1),
  snapshot_json TEXT NOT NULL
);
