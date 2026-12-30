ALTER TABLE members ADD COLUMN payload TEXT NOT NULL DEFAULT '{}';
ALTER TABLE stok ADD COLUMN payload TEXT NOT NULL DEFAULT '{}';
ALTER TABLE messages ADD COLUMN updated_at TEXT;
UPDATE messages SET updated_at = created_at WHERE updated_at IS NULL;

INSERT OR IGNORE INTO meta (key, value)
  VALUES ('seq', (SELECT CAST(COALESCE(MAX(id), 0) AS TEXT) FROM messages));
INSERT OR IGNORE INTO meta (key, value) VALUES ('revision', '0');

INSERT INTO meta (key, value) VALUES ('schema_version', '2')
  ON CONFLICT(key) DO UPDATE SET value = excluded.value;
