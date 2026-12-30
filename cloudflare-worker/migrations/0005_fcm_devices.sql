CREATE TABLE IF NOT EXISTS fcm_devices (
  token TEXT PRIMARY KEY,
  member_name TEXT NOT NULL,
  platform TEXT NOT NULL DEFAULT 'android',
  updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_fcm_devices_member ON fcm_devices(member_name);
