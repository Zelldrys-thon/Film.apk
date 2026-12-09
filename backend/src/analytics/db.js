const { DatabaseSync } = require('node:sqlite');
const os = require('os');
const path = require('path');
const fs = require('fs');

const dataDir = process.env.VERCEL
  ? path.join(os.tmpdir(), 'cinemahub-data')
  : path.resolve(__dirname, '../../data');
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

  -- TABEL LISENSI & VOUCHER PREMIUM (1 BULAN, 12 BULAN, SELAMANYA)
  CREATE TABLE IF NOT EXISTS premium_licenses (
    code TEXT PRIMARY KEY,
    status TEXT DEFAULT 'ACTIVE',
    plan_type TEXT DEFAULT 'LIFETIME',
    duration_days INTEGER DEFAULT 0,
    price INTEGER DEFAULT 49000,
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
    plan_type TEXT DEFAULT 'LIFETIME',
    activated_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    vip_started_at INTEGER DEFAULT 0,
    expires_at INTEGER DEFAULT 0,
    status TEXT DEFAULT 'ACTIVE'
  );

  -- TABEL PAKET VIP DINAMIS (DIKELOLA BACKEND)
  CREATE TABLE IF NOT EXISTS vip_packages (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    duration_days INTEGER NOT NULL,
    duration_label TEXT NOT NULL,
    price INTEGER NOT NULL,
    badge TEXT DEFAULT '',
    benefits_json TEXT NOT NULL,
    status TEXT DEFAULT 'ACTIVE',
    sort_order INTEGER DEFAULT 0,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP
  );

  -- TABEL TRANSAKSI PEMBAYARAN VIP
  CREATE TABLE IF NOT EXISTS payment_orders (
    order_id TEXT PRIMARY KEY,
    device_id TEXT NOT NULL,
    plan_type TEXT NOT NULL,
    method TEXT NOT NULL,
    amount INTEGER NOT NULL,
    va_number TEXT,
    qris_payload TEXT,
    status TEXT DEFAULT 'PENDING',
    expires_at INTEGER NOT NULL,
    paid_at DATETIME,
    verified_by TEXT,
    rejection_reason TEXT,
    gateway_transaction_id TEXT,
    proof_attempts INTEGER DEFAULT 0,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP
  );
  CREATE INDEX IF NOT EXISTS idx_payment_orders_device ON payment_orders(device_id);
  CREATE INDEX IF NOT EXISTS idx_payment_orders_status ON payment_orders(status);

  -- TABEL BUKTI PEMBAYARAN MANUAL (BCA TRANSFER / QRIS STATIS)
  CREATE TABLE IF NOT EXISTS payment_proofs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    order_id TEXT NOT NULL,
    device_id TEXT NOT NULL,
    claimed_amount INTEGER NOT NULL,
    sender_name TEXT NOT NULL,
    reference_note TEXT,
    file_path TEXT,
    mime_type TEXT,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP
  );
  CREATE INDEX IF NOT EXISTS idx_payment_proofs_order ON payment_proofs(order_id);

  -- TABEL LOG PERUBAHAN STATUS TRANSAKSI
  CREATE TABLE IF NOT EXISTS payment_status_logs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    order_id TEXT NOT NULL,
    from_status TEXT,
    to_status TEXT NOT NULL,
    actor TEXT NOT NULL,
    note TEXT,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP
  );
  CREATE INDEX IF NOT EXISTS idx_payment_logs_order ON payment_status_logs(order_id);

  -- TABEL IDEMPOTENCY WEBHOOK GATEWAY
  CREATE TABLE IF NOT EXISTS gateway_webhook_events (
    event_key TEXT PRIMARY KEY,
    order_id TEXT NOT NULL,
    gateway_status TEXT NOT NULL,
    processed_at DATETIME DEFAULT CURRENT_TIMESTAMP
  );

  -- TABEL PENGATURAN DEVELOPER (MODE KONTEN MANUAL & PASSWORD KUSTOM)
  CREATE TABLE IF NOT EXISTS developer_settings (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP
  );

  -- TABEL ROOM WATCH PARTY
  CREATE TABLE IF NOT EXISTS watch_party_rooms (
    room_code TEXT PRIMARY KEY,
    host_client_id TEXT NOT NULL,
    movie_title TEXT NOT NULL,
    subject_id TEXT,
    detail_path TEXT,
    season INTEGER DEFAULT 0,
    episode INTEGER DEFAULT 0,
    stream_url TEXT,
    is_playing INTEGER DEFAULT 0,
    position_ms INTEGER DEFAULT 0,
    server_timestamp INTEGER DEFAULT 0,
    status TEXT DEFAULT 'ACTIVE',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP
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
try {
  db.exec("ALTER TABLE premium_licenses ADD COLUMN plan_type TEXT DEFAULT 'LIFETIME';");
} catch (_) {}
try {
  db.exec("ALTER TABLE premium_licenses ADD COLUMN duration_days INTEGER DEFAULT 0;");
} catch (_) {}
try {
  db.exec("ALTER TABLE premium_licenses ADD COLUMN price INTEGER DEFAULT 49000;");
} catch (_) {}
try {
  db.exec("ALTER TABLE premium_devices ADD COLUMN plan_type TEXT DEFAULT 'LIFETIME';");
} catch (_) {}
try {
  db.exec("ALTER TABLE premium_devices ADD COLUMN vip_started_at INTEGER DEFAULT 0;");
} catch (_) {}
try {
  db.exec("ALTER TABLE payment_orders ADD COLUMN verified_by TEXT;");
} catch (_) {}
try {
  db.exec("ALTER TABLE payment_orders ADD COLUMN rejection_reason TEXT;");
} catch (_) {}
try {
  db.exec("ALTER TABLE payment_orders ADD COLUMN gateway_transaction_id TEXT;");
} catch (_) {}
try {
  db.exec("ALTER TABLE payment_orders ADD COLUMN proof_attempts INTEGER DEFAULT 0;");
} catch (_) {}

// Seed paket VIP default jika tabel vip_packages masih kosong
const pkgCount = db.prepare('SELECT COUNT(*) AS cnt FROM vip_packages').get().cnt;
if (pkgCount === 0) {
  const defaultBenefits = JSON.stringify([
    'Streaming kualitas hingga 1080p Full HD',
    'Unduh film MP4 untuk tonton offline',
    'Watchlist & Lanjut Menonton tanpa batas'
  ]);
  const insertPkg = db.prepare(`
    INSERT INTO vip_packages (id, name, duration_days, duration_label, price, badge, benefits_json, status, sort_order)
    VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?)
  `);
  insertPkg.run('VIP_30', 'VIP 30 Hari', 30, '30 Hari', 5000, 'Hemat', defaultBenefits, 1);
  insertPkg.run('VIP_90', 'VIP 90 Hari', 90, '90 Hari', 12000, 'Populer', defaultBenefits, 2);
  insertPkg.run('VIP_180', 'VIP 180 Hari', 180, '180 Hari', 20000, 'Favorit', defaultBenefits, 3);
  insertPkg.run('VIP_365', 'VIP 365 Hari', 365, '365 Hari', 35000, 'Terbaik', defaultBenefits, 4);
}

module.exports = { db };
