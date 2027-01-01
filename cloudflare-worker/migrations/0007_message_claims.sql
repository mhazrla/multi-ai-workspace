CREATE TABLE IF NOT EXISTS message_claims (
  agent_name  TEXT NOT NULL,
  message_id  INTEGER NOT NULL,
  worker_id   TEXT NOT NULL DEFAULT '',
  status      TEXT NOT NULL DEFAULT 'claimed', -- 'claimed' | 'acked'
  claim_token TEXT NOT NULL DEFAULT '',
  claimed_at  TEXT NOT NULL,
  expires_at  TEXT NOT NULL,
  acked_at    TEXT,
  PRIMARY KEY (agent_name, message_id)
);

CREATE INDEX IF NOT EXISTS idx_message_claims_expires
  ON message_claims (agent_name, status, expires_at);
