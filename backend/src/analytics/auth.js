const crypto = require('crypto');
const { db } = require('./db');

// Password developer default (dapat di-override via env DEVELOPER_PASSWORD atau diubah dari dashboard)
const DEFAULT_DEVELOPER_PASSWORD = process.env.DEVELOPER_PASSWORD || 'cinemahub-dev-2026';
const SETTINGS_PASSWORD_KEY = 'developer_password_hash';

// Simpan active sessions di memory (token -> expiry)
const activeSessions = new Map();
const failedAttempts = new Map(); // IP -> { count, lockedUntil }

function getClientIp(req) {
  return req.headers['x-forwarded-for'] || req.socket.remoteAddress || '127.0.0.1';
}

function hashPasswordScrypt(password) {
  const salt = crypto.randomBytes(16).toString('hex');
  const derived = crypto.scryptSync(password, salt, 64).toString('hex');
  return `scrypt:${salt}:${derived}`;
}

function verifyScryptHash(password, stored) {
  const parts = String(stored || '').split(':');
  if (parts.length !== 3 || parts[0] !== 'scrypt') return false;
  const [, salt, hexHash] = parts;
  const expected = Buffer.from(hexHash, 'hex');
  const actual = crypto.scryptSync(password, salt, 64);
  if (expected.length !== actual.length) return false;
  return crypto.timingSafeEqual(expected, actual);
}

function getStoredPasswordHash() {
  try {
    const row = db.prepare('SELECT value FROM developer_settings WHERE key = ?').get(SETTINGS_PASSWORD_KEY);
    return row ? row.value : null;
  } catch (_) {
    return null;
  }
}

function verifyPassword(inputPassword) {
  if (!inputPassword || typeof inputPassword !== 'string') return false;

  const customHash = getStoredPasswordHash();
  if (customHash) {
    return verifyScryptHash(inputPassword, customHash);
  }

  // Fallback ke env DEVELOPER_PASSWORD atau default
  const hashExpected = crypto.createHash('sha256').update(DEFAULT_DEVELOPER_PASSWORD).digest();
  const hashInput = crypto.createHash('sha256').update(inputPassword).digest();
  return crypto.timingSafeEqual(hashExpected, hashInput);
}

function changeDeveloperPassword(currentPassword, newPassword) {
  if (!verifyPassword(currentPassword)) {
    return { success: false, error: 'Password saat ini salah.' };
  }
  const cleanNew = String(newPassword || '').trim();
  if (cleanNew.length < 6 || cleanNew.length > 128) {
    return { success: false, error: 'Password baru harus 6–128 karakter.' };
  }

  const newHash = hashPasswordScrypt(cleanNew);
  db.prepare(`
    INSERT INTO developer_settings (key, value, updated_at)
    VALUES (?, ?, CURRENT_TIMESTAMP)
    ON CONFLICT(key) DO UPDATE SET
      value = excluded.value,
      updated_at = CURRENT_TIMESTAMP
  `).run(SETTINGS_PASSWORD_KEY, newHash);

  failedAttempts.clear();
  return { success: true, message: 'Password developer berhasil diperbarui.' };
}

// Kunci HMAC deterministik untuk token stateless agar valid di semua instance serverless (Vercel)
function getTokenSigningKey() {
  const seed = process.env.SESSION_SECRET || process.env.DEVELOPER_PASSWORD || DEFAULT_DEVELOPER_PASSWORD;
  return crypto.createHash('sha256').update(`cinemahub-session:${seed}`).digest();
}

function createSignedToken(expiresAtMs) {
  const nonce = crypto.randomBytes(16).toString('hex');
  const payload = `${expiresAtMs}.${nonce}`;
  const sig = crypto.createHmac('sha256', getTokenSigningKey()).update(payload).digest('hex');
  return `${payload}.${sig}`;
}

function verifySignedToken(token) {
  const parts = String(token || '').split('.');
  if (parts.length !== 3) return false;
  const [expStr, nonce, sigHex] = parts;
  const expMs = Number(expStr);
  if (!Number.isFinite(expMs) || Date.now() > expMs || !nonce || !sigHex) return false;
  const expectedHex = crypto.createHmac('sha256', getTokenSigningKey()).update(`${expStr}.${nonce}`).digest('hex');
  const bufA = Buffer.from(sigHex, 'hex');
  const bufB = Buffer.from(expectedHex, 'hex');
  if (bufA.length !== bufB.length || bufA.length === 0) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

function authenticateDeveloper(req, password) {
  const ip = getClientIp(req);
  const now = Date.now();

  const attempt = failedAttempts.get(ip) || { count: 0, lockedUntil: 0 };
  if (attempt.lockedUntil > now) {
    const waitSec = Math.ceil((attempt.lockedUntil - now) / 1000);
    return { success: false, error: `Terlalu banyak percobaan gagal. Silakan coba lagi dalam ${waitSec} detik.` };
  }

  if (!verifyPassword(password)) {
    attempt.count += 1;
    if (attempt.count >= 5) {
      attempt.lockedUntil = now + (15 * 60 * 1000); // Kunci 15 menit
    }
    failedAttempts.set(ip, attempt);
    return { success: false, error: 'Password developer salah.' };
  }

  // Login berhasil, reset failed attempts
  failedAttempts.delete(ip);

  // Buat stateless signed session token (24 jam) + simpan di memory cache
  const expiresAt = now + (24 * 60 * 60 * 1000);
  const token = createSignedToken(expiresAt);
  activeSessions.set(token, {
    createdAt: now,
    expiresAt
  });

  return { success: true, token };
}

function isValidToken(token) {
  if (!token || typeof token !== 'string') return false;
  if (verifySignedToken(token)) return true;

  const session = activeSessions.get(token);
  if (!session) return false;

  if (Date.now() > session.expiresAt) {
    activeSessions.delete(token);
    return false;
  }
  return true;
}

function requireDeveloperAuth(req, res, next) {
  const adminApiKey = process.env.ADMIN_API_KEY;
  const headerAdminKey = String(req.headers['x-admin-key'] || '').trim();
  if (adminApiKey && headerAdminKey) {
    const bufA = Buffer.from(headerAdminKey);
    const bufB = Buffer.from(adminApiKey);
    if (bufA.length === bufB.length && crypto.timingSafeEqual(bufA, bufB)) {
      return next();
    }
    return res.status(401).json({
      success: false,
      message: 'Akses ditolak: ADMIN_API_KEY tidak valid.'
    });
  }

  let token = null;

  const authHeader = req.headers['authorization'];
  if (authHeader && authHeader.startsWith('Bearer ')) {
    token = authHeader.slice(7).trim();
  } else if (req.query.token) {
    token = String(req.query.token).trim();
  } else if (req.headers.cookie) {
    const match = req.headers.cookie.match(/dev_token=([^;]+)/);
    if (match) token = match[1];
  }

  if (!token || !isValidToken(token)) {
    if (req.accepts('html') && !req.path.startsWith('/api/')) {
      return res.redirect('/developer/login');
    }
    return res.status(401).json({
      success: false,
      message: 'Akses ditolak: Autentikasi developer diperlukan.'
    });
  }

  next();
}

module.exports = {
  authenticateDeveloper,
  requireDeveloperAuth,
  isValidToken,
  changeDeveloperPassword
};
