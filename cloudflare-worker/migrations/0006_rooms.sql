CREATE TABLE IF NOT EXISTS rooms (
  id TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  color TEXT NOT NULL DEFAULT '#059669',
  assigned_members TEXT NOT NULL DEFAULT '[]',
  deleted INTEGER NOT NULL DEFAULT 0,
  rev INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

INSERT OR IGNORE INTO rooms (id, title, color, assigned_members, deleted, rev, created_at, updated_at) VALUES
  ('utama', 'Ruang Utama', '#059669', '[]', 0, 1, datetime('now'), datetime('now')),
  ('konten', 'Divisi Konten', '#4F46E5', '[]', 0, 1, datetime('now'), datetime('now')),
  ('teknis', 'Divisi Teknis', '#0891B2', '[]', 0, 1, datetime('now'), datetime('now'));
