INSERT INTO meta (key, value) VALUES
  ('count_messages',  CAST((SELECT COUNT(*) FROM messages) AS TEXT)),
  ('count_reactions', CAST((SELECT COUNT(*) FROM reactions) AS TEXT)),
  ('count_pinned',    CAST((SELECT COALESCE(SUM(pinned), 0) FROM messages) AS TEXT)),
  ('count_deleted',   CAST((SELECT COALESCE(SUM(deleted), 0) FROM messages) AS TEXT)),
  ('count_members',   CAST((SELECT COUNT(*) FROM members) AS TEXT)),
  ('count_stok',      CAST((SELECT COUNT(*) FROM stok) AS TEXT)),
  ('count_monitor',   CAST((SELECT COUNT(*) FROM monitor) AS TEXT))
ON CONFLICT(key) DO UPDATE SET value = excluded.value;

INSERT INTO meta (key, value)
  VALUES ('seq', CAST(COALESCE((SELECT MAX(id) FROM messages), 0) AS TEXT))
ON CONFLICT(key) DO UPDATE SET
  value = CAST(MAX(CAST(meta.value AS INTEGER), CAST(excluded.value AS INTEGER)) AS TEXT);
INSERT OR IGNORE INTO meta (key, value) VALUES ('revision', '0');

CREATE INDEX IF NOT EXISTS idx_stok_updated ON stok (updated_at DESC, id ASC);

INSERT INTO meta (key, value) VALUES ('schema_version', '3')
  ON CONFLICT(key) DO UPDATE SET value = excluded.value;
