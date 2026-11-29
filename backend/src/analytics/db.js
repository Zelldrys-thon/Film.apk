const { DatabaseSync } = require('node:sqlite');
const path = require('path');
const fs = require('fs');

const dataDir = path.resolve(__dirname, '../../data');
if (!fs.existsSync(dataDir)) {
  fs.mkdirSync(dataDir, { recursive: true });
}

const dbPath = path.join(dataDir, 'analytics.db');
const db = new DatabaseSync(dbPath);

// Optimasi WAL & synchronous mode
db.exec('PRAGMA journal_mode = WAL;');
db.exec('PRAGMA synchronous = NORMAL;');

// Inisialisasi Skema Tabel
db.exec(`
  CREATE TABLE IF NOT EXISTS analytics_events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    anonymous_id TEXT NOT NULL,
    event_type TEXT NOT NULL,
    app_version TEXT NOT NULL,
    app_version_code INTEGER,
    screen_name TEXT,
    session_id TEXT,
    duration_sec INTEGER DEFAULT 0,
    metadata TEXT,
    timestamp INTEGER NOT NULL,
    date_str TEXT NOT NULL,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP
  );

  CREATE TABLE IF NOT EXISTS analytics_users (
    anonymous_id TEXT PRIMARY KEY,
    first_seen_timestamp INTEGER NOT NULL,
    first_seen_date TEXT NOT NULL,
    last_seen_timestamp INTEGER NOT NULL,
    last_seen_date TEXT NOT NULL,
    first_version TEXT NOT NULL,
    current_version TEXT NOT NULL,
    total_sessions INTEGER DEFAULT 1,
    total_duration_sec INTEGER DEFAULT 0,
    last_activity TEXT DEFAULT 'Aktif',
    last_os_version TEXT DEFAULT 'Android',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP
  );

  CREATE TABLE IF NOT EXISTS analytics_sessions (
    session_id TEXT PRIMARY KEY,
    anonymous_id TEXT NOT NULL,
    start_timestamp INTEGER NOT NULL,
    end_timestamp INTEGER,
    duration_sec INTEGER DEFAULT 0,
    date_str TEXT NOT NULL,
    app_version TEXT NOT NULL,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP
  );

  CREATE TABLE IF NOT EXISTS analytics_crashes (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    anonymous_id TEXT NOT NULL,
    error_type TEXT NOT NULL,
    error_message TEXT,
    stack_trace TEXT,
    app_version TEXT NOT NULL,
    os_version TEXT,
    timestamp INTEGER NOT NULL,
    date_str TEXT NOT NULL,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP
  );

  -- TABEL LISENSI & VOUCHER PREMIUM SEUMUR HIDUP
  CREATE TABLE IF NOT EXISTS premium_licenses (
    code TEXT PRIMARY KEY,
    status TEXT DEFAULT 'ACTIVE',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    redeemed_by_device TEXT,
    redeemed_at DATETIME,
    notes TEXT
  );

  -- TABEL PERANGKAT TERVERIFIKASI PREMIUM
  CREATE TABLE IF NOT EXISTS premium_devices (
    device_id TEXT PRIMARY KEY,
    is_premium INTEGER DEFAULT 1,
    license_code TEXT,
    activated_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    expires_at INTEGER DEFAULT 0,
    status TEXT DEFAULT 'ACTIVE'
  );

  CREATE INDEX IF NOT EXISTS idx_events_date ON analytics_events(date_str, event_type);
  CREATE INDEX IF NOT EXISTS idx_events_anon ON analytics_events(anonymous_id, date_str);
  CREATE INDEX IF NOT EXISTS idx_events_time ON analytics_events(timestamp);
  CREATE INDEX IF NOT EXISTS idx_users_first ON analytics_users(first_seen_date);
  CREATE INDEX IF NOT EXISTS idx_users_last ON analytics_users(last_seen_date);
  CREATE INDEX IF NOT EXISTS idx_sessions_date ON analytics_sessions(date_str);
  CREATE INDEX IF NOT EXISTS idx_crashes_date ON analytics_crashes(date_str);
  CREATE INDEX IF NOT EXISTS idx_premium_licenses_status ON premium_licenses(status);
  CREATE INDEX IF NOT EXISTS idx_premium_devices_status ON premium_devices(status);
`);

// Migrasi kolom jika tabel sudah ada sebelumnya
try {
  db.exec("ALTER TABLE analytics_users ADD COLUMN last_activity TEXT DEFAULT 'Aktif';");
} catch (_) {}
try {
  db.exec("ALTER TABLE analytics_users ADD COLUMN last_os_version TEXT DEFAULT 'Android';");
} catch (_) {}

module.exports = { db };
