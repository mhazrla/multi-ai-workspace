-- v1.1 PRD Improvements:
-- 1. Monotonic `rev` column across entities for delta sync (`GET /changes?since_rev=`).
-- 2. Dedicated `votes` table so concurrent poll votes never overwrite each other.
-- 3. `tokens` table for per-member/agent role authentication (`admin`, `member`, `agent`).

ALTER TABLE messages ADD COLUMN rev INTEGER NOT NULL DEFAULT 0;
ALTER TABLE members ADD COLUMN rev INTEGER NOT NULL DEFAULT 0;
ALTER TABLE stok ADD COLUMN rev INTEGER NOT NULL DEFAULT 0;
ALTER TABLE monitor ADD COLUMN rev INTEGER NOT NULL DEFAULT 0;
ALTER TABLE reactions ADD COLUMN rev INTEGER NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_messages_rev ON messages (rev);
CREATE INDEX IF NOT EXISTS idx_members_rev ON members (rev);
CREATE INDEX IF NOT EXISTS idx_stok_rev ON stok (rev);
CREATE INDEX IF NOT EXISTS idx_monitor_rev ON monitor (rev);
CREATE INDEX IF NOT EXISTS idx_reactions_rev ON reactions (rev);

CREATE TABLE IF NOT EXISTS votes (
  message_id   INTEGER NOT NULL REFERENCES messages (id),
  member       TEXT NOT NULL,
  option_index INTEGER NOT NULL,
  rev          INTEGER NOT NULL DEFAULT 0,
  updated_at   TEXT NOT NULL,
  PRIMARY KEY (message_id, member)
);

CREATE INDEX IF NOT EXISTS idx_votes_rev ON votes (rev);

CREATE TABLE IF NOT EXISTS tokens (
  token_hash   TEXT PRIMARY KEY,
  member_name  TEXT NOT NULL,
  role         TEXT NOT NULL DEFAULT 'member', -- 'admin' | 'member' | 'agent'
  created_at   TEXT NOT NULL
);

INSERT OR IGNORE INTO meta (key, value) VALUES ('rev_seq', '0');
INSERT INTO meta (key, value) VALUES ('schema_version', '4')
  ON CONFLICT(key) DO UPDATE SET value = excluded.value;
