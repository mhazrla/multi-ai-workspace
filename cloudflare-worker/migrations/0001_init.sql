CREATE TABLE IF NOT EXISTS members (
  name        TEXT PRIMARY KEY,
  role        TEXT NOT NULL DEFAULT '',
  divisi      TEXT NOT NULL DEFAULT '',
  avatar      TEXT NOT NULL DEFAULT '',
  status_kind TEXT NOT NULL DEFAULT '',
  status_text TEXT NOT NULL DEFAULT '',
  status_at   TEXT,
  last_seen   TEXT,
  created_at  TEXT NOT NULL,
  updated_at  TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS messages (
  id         INTEGER PRIMARY KEY AUTOINCREMENT,
  cid        TEXT UNIQUE,
  room       TEXT NOT NULL DEFAULT 'utama',
  sender     TEXT NOT NULL,
  recipient  TEXT NOT NULL DEFAULT 'semua',
  kind       TEXT NOT NULL DEFAULT 'text',
  text       TEXT NOT NULL DEFAULT '',
  img        TEXT NOT NULL DEFAULT '',
  reply_to   INTEGER,
  mentions   TEXT NOT NULL DEFAULT '[]',
  payload    TEXT NOT NULL DEFAULT '{}',
  pinned     INTEGER NOT NULL DEFAULT 0,
  deleted    INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_messages_room_id ON messages (room, id);
CREATE INDEX IF NOT EXISTS idx_messages_recipient ON messages (recipient, id);

CREATE TABLE IF NOT EXISTS reactions (
  message_id INTEGER NOT NULL REFERENCES messages (id),
  member     TEXT NOT NULL,
  emoji      TEXT NOT NULL,
  created_at TEXT NOT NULL,
  PRIMARY KEY (message_id, member, emoji)
);

CREATE TABLE IF NOT EXISTS stok (
  id         TEXT PRIMARY KEY,
  title      TEXT NOT NULL DEFAULT '',
  status     TEXT NOT NULL DEFAULT '',
  owner      TEXT NOT NULL DEFAULT '',
  note       TEXT NOT NULL DEFAULT '',
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS monitor (
  member     TEXT PRIMARY KEY,
  report     TEXT NOT NULL DEFAULT '{}',
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS meta (
  key   TEXT PRIMARY KEY,
  value TEXT NOT NULL
);

INSERT OR IGNORE INTO meta (key, value) VALUES ('schema_version', '1');
