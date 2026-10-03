const crypto = require('crypto');

// Password developer aman (dapat di-override via env DEVELOPER_PASSWORD)
const DEVELOPER_PASSWORD = process.env.DEVELOPER_PASSWORD || 'cinemahub-dev-2026';

// Simpan active sessions di memory (token -> expiry)
const activeSessions = new Map();
const failedAttempts = new Map(); // IP -> { count, lockedUntil }

function getClientIp(req) {
  return req.headers['x-forwarded-for'] || req.socket.remoteAddress || '127.0.0.1';
}

function verifyPassword(inputPassword) {
  if (!inputPassword || typeof inputPassword !== 'string') return false;
  // Gunakan timingSafeEqual untuk mencegah timing attack
  const hashExpected = crypto.createHash('sha256').update(DEVELOPER_PASSWORD).digest();
  const hashInput = crypto.createHash('sha256').update(inputPassword).digest();
  return crypto.timingSafeEqual(hashExpected, hashInput);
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

  // Buat secure session token (24 jam)
  const token = crypto.randomBytes(32).toString('hex');
  activeSessions.set(token, {
    createdAt: now,
    expiresAt: now + (24 * 60 * 60 * 1000)
  });

  return { success: true, token };
}

function isValidToken(token) {
  if (!token || typeof token !== 'string') return false;
  const session = activeSessions.get(token);
  if (!session) return false;

  if (Date.now() > session.expiresAt) {
    activeSessions.delete(token);
    return false;
  }
  return true;
}

function requireDeveloperAuth(req, res, next) {
  // Ambil token dari Authorization header, query parameter, atau cookie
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
  isValidToken
};
