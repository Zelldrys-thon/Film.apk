const { Pool } = require('pg');
const crypto = require('crypto');

// Deliberately no local fallback: Vercel instances do not share local storage.
const url = process.env.POSTGRES_DATABASE_URL || process.env.POSTGRES_URL || process.env.DATABASE_URL;
const pool = url ? new Pool({ connectionString: url, max: 2 }) : null;
let initialized;

async function ready() {
  if (!pool) throw new Error('Database voucher belum dikonfigurasi.');
  if (!initialized) initialized = pool.query(`
    CREATE TABLE IF NOT EXISTS cinehub_vouchers (
      code TEXT PRIMARY KEY, plan_type TEXT NOT NULL, duration_days INTEGER NOT NULL,
      status TEXT NOT NULL DEFAULT 'ACTIVE', redeemed_by TEXT, redeemed_at BIGINT,
      expires_at BIGINT, created_at BIGINT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS cinehub_vip_devices (
      device_id TEXT PRIMARY KEY, code TEXT NOT NULL, plan_type TEXT NOT NULL,
      started_at BIGINT NOT NULL, expires_at BIGINT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS cinehub_vip_device_locks (device_id TEXT PRIMARY KEY);
  `).catch(e => { initialized = null; throw e; });
  await initialized;
}

async function create(plan) {
  await ready();
  const code = 'VIP-' + crypto.randomBytes(12).toString('hex').toUpperCase();
  await pool.query('INSERT INTO cinehub_vouchers (code, plan_type, duration_days, created_at) VALUES ($1,$2,$3,$4)',
    [code, plan.id, plan.duration_days, Date.now()]);
  return { success: true, code, plan_type: plan.id, duration_days: plan.duration_days };
}

async function list() {
  await ready();
  const { rows } = await pool.query('SELECT code, plan_type, duration_days, status, redeemed_by AS redeemed_by_device, redeemed_at, created_at FROM cinehub_vouchers ORDER BY created_at DESC LIMIT 200');
  return rows;
}

async function revoke(code) {
  await ready();
  const { rowCount } = await pool.query("UPDATE cinehub_vouchers SET status='REVOKED' WHERE code=$1 AND status='ACTIVE'", [String(code || '').trim().toUpperCase()]);
  return { success: rowCount === 1, message: rowCount ? 'Voucher dibatalkan.' : 'Voucher tidak ditemukan atau sudah digunakan.' };
}

async function redeem(code, deviceId) {
  await ready();
  const device = String(deviceId || '').trim();
  if (!device || device.length > 256) return { success: false, message: 'ID perangkat tidak valid.' };
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const found = await client.query('SELECT * FROM cinehub_vouchers WHERE code=$1 FOR UPDATE', [String(code || '').trim().toUpperCase()]);
    const voucher = found.rows[0];
    if (!voucher || voucher.status === 'REVOKED' || (voucher.redeemed_by && voucher.redeemed_by !== device)) {
      await client.query('ROLLBACK');
      return { success: false, message: 'Voucher tidak valid atau telah digunakan perangkat lain.' };
    }
    if (voucher.status === 'REDEEMED') {
      await client.query('COMMIT');
      return { success: true, plan_type: voucher.plan_type, expires_at: Number(voucher.expires_at), message: 'Voucher telah aktif di perangkat ini.' };
    }
    await client.query('INSERT INTO cinehub_vip_device_locks (device_id) VALUES ($1) ON CONFLICT DO NOTHING', [device]);
    await client.query('SELECT device_id FROM cinehub_vip_device_locks WHERE device_id=$1 FOR UPDATE', [device]);
    const previous = (await client.query('SELECT * FROM cinehub_vip_devices WHERE device_id=$1', [device])).rows[0];
    const now = Date.now();
    const oldExpiry = previous ? Number(previous.expires_at) : -1;
    const expiry = previous && oldExpiry === 0 ? 0 : (Number(voucher.duration_days) ? Math.max(now, oldExpiry) + Number(voucher.duration_days) * 86400000 : 0);
    await client.query("UPDATE cinehub_vouchers SET status='REDEEMED', redeemed_by=$2, redeemed_at=$3, expires_at=$4 WHERE code=$1", [voucher.code, device, now, expiry]);
    await client.query('INSERT INTO cinehub_vip_devices (device_id,code,plan_type,started_at,expires_at) VALUES ($1,$2,$3,$4,$5) ON CONFLICT(device_id) DO UPDATE SET code=$2,plan_type=$3,started_at=$4,expires_at=$5', [device, voucher.code, voucher.plan_type, now, expiry]);
    await client.query('COMMIT');
    return { success: true, is_premium: true, plan_type: voucher.plan_type, expires_at: expiry, message: 'Voucher berhasil diaktifkan.' };
  } catch (error) { await client.query('ROLLBACK'); throw error; } finally { client.release(); }
}

async function status(deviceId) {
  await ready();
  const { rows } = await pool.query('SELECT * FROM cinehub_vip_devices WHERE device_id=$1', [deviceId]);
  const v = rows[0], now = Date.now(), expires = Number(v?.expires_at || 0);
  if (!v) return null;
  if (expires && expires <= now) return { is_premium: false, expired: true, expires_at: expires, server_time: now };
  return { is_premium: true, license_code: v.code, plan_type: v.plan_type, vip_started_at: Number(v.started_at), expires_at: expires, server_time: now, status: 'ACTIVE' };
}

async function health() { await ready(); await pool.query('SELECT 1'); }

module.exports = { create, list, revoke, redeem, status, health };
