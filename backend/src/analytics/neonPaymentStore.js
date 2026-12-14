const { Pool } = require('pg');
const crypto = require('crypto');
const url = process.env.POSTGRES_DATABASE_URL || process.env.POSTGRES_URL || process.env.DATABASE_URL;
const pool = url ? new Pool({ connectionString: url, max: 2 }) : null;
let initialized;

async function ready() {
  if (!pool) throw new Error('Database pembayaran belum dikonfigurasi');
  if (!initialized) initialized = pool.query(`
    CREATE TABLE IF NOT EXISTS cinehub_payments (
      order_id TEXT PRIMARY KEY, device_id TEXT NOT NULL, plan_type TEXT NOT NULL,
      plan_name TEXT NOT NULL, duration_days INTEGER NOT NULL, method TEXT NOT NULL,
      amount INTEGER NOT NULL, status TEXT NOT NULL, created_at BIGINT NOT NULL,
      expires_at BIGINT NOT NULL, sender_name TEXT, reference_note TEXT,
      proof_mime TEXT, proof_data BYTEA, rejection_reason TEXT, reviewed_at BIGINT
    );
    CREATE TABLE IF NOT EXISTS cinehub_vip_devices (
      device_id TEXT PRIMARY KEY, code TEXT NOT NULL, plan_type TEXT NOT NULL,
      started_at BIGINT NOT NULL, expires_at BIGINT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS cinehub_vip_device_locks (device_id TEXT PRIMARY KEY);
  `).catch(e => { initialized = null; throw e; });
  await initialized;
}

async function create(deviceId, plan, method) {
  await ready();
  const device = String(deviceId || '').trim();
  if (!device || device.length > 256) return { success: false, message: 'ID perangkat tidak valid.' };
  const raw = String(method || '').toUpperCase();
  if (!['BCA_TRANSFER', 'QRIS', 'QRIS_STATIC'].includes(raw)) return { success: false, message: 'Metode pembayaran tidak didukung.' };
  const payMethod = raw === 'BCA_TRANSFER' ? raw : 'QRIS_STATIC';
  const now = Date.now(), expiry = now + 30 * 60000;
  const orderId = `TXN-${crypto.randomBytes(16).toString('hex').toUpperCase()}`;
  await pool.query('INSERT INTO cinehub_payments (order_id,device_id,plan_type,plan_name,duration_days,method,amount,status,created_at,expires_at) VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10)',
    [orderId, device, plan.id, plan.name, plan.duration_days, payMethod, plan.price, 'PENDING', now, expiry]);
  return { success: true, order_id: orderId, user_id: device, device_id: device, plan_type: plan.id, plan_name: plan.name,
    duration_days: plan.duration_days, duration_label: plan.duration_label, method: payMethod, amount: plan.price,
    account_number: process.env.BCA_ACCOUNT_NUMBER || process.env.BCA_ACCOUNT_NO || '0462086910',
    account_name: process.env.BCA_ACCOUNT_NAME || 'CinemaHub Official', qris_mode: 'STATIC_MANUAL', status: 'PENDING', expires_at: expiry, server_time: now };
}

async function submitProof(orderId, body) {
  await ready();
  const device = String(body.device_id || body.user_id || '').trim();
  const sender = String(body.sender_name || '').trim();
  const mime = String(body.mime_type || '').toLowerCase();
  const encoded = String(body.file_base64 || '').replace(/^data:image\/[\w+.-]+;base64,/, '');
  const bytes = Buffer.from(encoded, 'base64');
  if (!device || sender.length < 2 || sender.length > 80) return { success: false, message: 'ID perangkat dan nama pengirim wajib diisi.' };
  if (!['image/jpeg','image/jpg','image/png','image/webp'].includes(mime) || !bytes.length || bytes.length > 2 * 1024 * 1024) return { success: false, message: 'Bukti gambar JPG, PNG, atau WEBP maksimal 2 MB wajib diunggah.' };
  const result = await pool.query(`UPDATE cinehub_payments SET status='WAITING_VERIFICATION',sender_name=$3,reference_note=$4,proof_mime=$5,proof_data=$6
    WHERE order_id=$1 AND device_id=$2 AND status='PENDING' AND expires_at>$7 AND amount=$8 RETURNING order_id`,
    [orderId, device, sender, String(body.reference_note || '').slice(0, 300), mime, bytes, Date.now(), Number(body.claimed_amount)]);
  return result.rowCount ? { success: true, status: 'WAITING_VERIFICATION', message: 'Bukti diterima dan menunggu verifikasi admin.' } : { success: false, message: 'Transaksi tidak ditemukan, kedaluwarsa, atau nominal tidak sesuai.' };
}

async function getStatus(orderId, deviceId) {
  await ready();
  if (!deviceId) return { success: false, message: 'ID perangkat wajib diisi.' };
  const { rows } = await pool.query('SELECT * FROM cinehub_payments WHERE order_id=$1 AND device_id=$2', [orderId, deviceId]);
  const o = rows[0];
  if (!o) return { success: false, message: 'Transaksi tidak ditemukan.' };
  const vip = o.status === 'PAID' ? (await pool.query('SELECT * FROM cinehub_vip_devices WHERE device_id=$1', [deviceId])).rows[0] : null;
  const now = Date.now();
  return { success: true, order_id: o.order_id, user_id: o.device_id, plan_type: o.plan_type, plan_name: o.plan_name, method: o.method,
    amount: o.amount, status: o.status, rejection_reason: o.rejection_reason, expires_at: Number(o.expires_at), server_time: now,
    is_premium: !!vip && (!Number(vip.expires_at) || Number(vip.expires_at) > now), vip_started_at: Number(vip?.started_at || 0), vip_expires_at: Number(vip?.expires_at || 0) };
}

async function review(orderId, approve, reason) {
  await ready();
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const { rows } = await client.query('SELECT * FROM cinehub_payments WHERE order_id=$1 FOR UPDATE', [orderId]);
    const o = rows[0];
    if (!o || !['PENDING', 'WAITING_VERIFICATION'].includes(o.status)) { await client.query('ROLLBACK'); return { success: false, message: 'Transaksi tidak sedang menunggu keputusan admin.' }; }
    const now = Date.now();
    if (approve) {
      await client.query('INSERT INTO cinehub_vip_device_locks (device_id) VALUES ($1) ON CONFLICT DO NOTHING', [o.device_id]);
      await client.query('SELECT device_id FROM cinehub_vip_device_locks WHERE device_id=$1 FOR UPDATE', [o.device_id]);
      const previous = (await client.query('SELECT * FROM cinehub_vip_devices WHERE device_id=$1 FOR UPDATE', [o.device_id])).rows[0];
      const previousExpiry = previous ? Number(previous.expires_at) : -1;
      const expiry = previous && previousExpiry === 0 ? 0 : (Number(o.duration_days) === 0 ? 0 : Math.max(now, previousExpiry) + Number(o.duration_days) * 86400000);
      await client.query('INSERT INTO cinehub_vip_devices (device_id,code,plan_type,started_at,expires_at) VALUES ($1,$2,$3,$4,$5) ON CONFLICT(device_id) DO UPDATE SET code=$2,plan_type=$3,started_at=$4,expires_at=$5', [o.device_id,o.order_id,o.plan_type,now,expiry]);
    }
    await client.query('UPDATE cinehub_payments SET status=$2,rejection_reason=$3,reviewed_at=$4 WHERE order_id=$1', [orderId, approve ? 'PAID' : 'REJECTED', approve ? null : String(reason || 'Bukti belum sesuai').slice(0, 300), now]);
    await client.query('COMMIT');
    return { success: true, message: approve ? 'Pembayaran disetujui dan VIP aktif.' : 'Pembayaran ditolak.' };
  } catch (e) { await client.query('ROLLBACK'); throw e; } finally { client.release(); }
}

async function list(deviceId = null) {
  await ready();
  const { rows } = deviceId
    ? await pool.query('SELECT order_id,device_id,plan_type,plan_name,duration_days,method,amount,status,created_at,expires_at,rejection_reason FROM cinehub_payments WHERE device_id=$1 ORDER BY created_at DESC LIMIT 50', [deviceId])
    : await pool.query("SELECT order_id,device_id,plan_type,plan_name,duration_days,method,amount,status,created_at,expires_at,rejection_reason,sender_name,reference_note,(proof_data IS NOT NULL) AS has_proof FROM cinehub_payments ORDER BY created_at DESC LIMIT 50");
  return rows;
}

async function proof(orderId) {
  await ready();
  const { rows } = await pool.query('SELECT proof_mime,proof_data FROM cinehub_payments WHERE order_id=$1', [orderId]);
  return rows[0] || null;
}

async function health() { await ready(); await pool.query('SELECT 1'); }

module.exports = { create, submitProof, getStatus, review, list, proof, health };
