const { Pool } = require('pg');
const crypto = require('crypto');

const url = process.env.POSTGRES_DATABASE_URL || process.env.POSTGRES_URL || process.env.DATABASE_URL;
const pool = url ? new Pool({ connectionString: url, max: 2 }) : null;
let initialized;

// In-memory fallback for local tests / non-Neon environments
const memReviews = [];
const memLikes = new Set(); // `${reviewId}:${deviceId}`
const memRequests = [];
const rateLimits = new Map(); // `${action}:${deviceId}` -> lastTs

const PROFANITY_REGEX = /\b(anjing|bangsat|kontol|memek|ngentot|jancok|bajingan|tolol|goblok|fuck|bitch|asshole|slot\s*gacor|judi\s*online)\b/gi;

function sanitizeComment(raw) {
  const trimmed = String(raw || '').trim().slice(0, 500);
  return trimmed.replace(PROFANITY_REGEX, '***');
}

function checkRateLimit(action, deviceId, cooldownMs) {
  const key = `${action}:${deviceId}`;
  const now = Date.now();
  const last = rateLimits.get(key) || 0;
  if (now - last < cooldownMs) {
    return false;
  }
  rateLimits.set(key, now);
  return true;
}

async function ready() {
  if (!pool) return false;
  if (!initialized) {
    initialized = pool.query(`
      CREATE TABLE IF NOT EXISTS cinehub_community_reviews (
        id TEXT PRIMARY KEY,
        movie_id TEXT NOT NULL,
        movie_title TEXT NOT NULL,
        user_id TEXT NOT NULL,
        user_name TEXT NOT NULL,
        rating INTEGER NOT NULL,
        comment TEXT NOT NULL,
        is_spoiler BOOLEAN NOT NULL DEFAULT FALSE,
        likes_count INTEGER NOT NULL DEFAULT 0,
        created_at BIGINT NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_reviews_movie_created ON cinehub_community_reviews(movie_id, created_at DESC);
      CREATE TABLE IF NOT EXISTS cinehub_review_likes (
        review_id TEXT NOT NULL,
        device_id TEXT NOT NULL,
        PRIMARY KEY (review_id, device_id)
      );
      CREATE TABLE IF NOT EXISTS cinehub_movie_requests (
        id TEXT PRIMARY KEY,
        type TEXT NOT NULL,
        movie_id TEXT,
        movie_title TEXT NOT NULL,
        note TEXT,
        user_name TEXT,
        device_id TEXT NOT NULL,
        status TEXT NOT NULL DEFAULT 'OPEN',
        created_at BIGINT NOT NULL
      );
    `).catch((e) => {
      initialized = null;
      throw e;
    });
  }
  await initialized;
  return true;
}

async function listMovieReviews(movieId, limit = 30) {
  const mid = String(movieId || '').trim();
  if (!mid) return { reviews: [], average_rating: 0, total: 0 };
  const safeLimit = Math.min(Math.max(Number(limit) || 30, 1), 100);

  if (await ready()) {
    const { rows } = await pool.query(
      `SELECT id, movie_id, movie_title, user_id, user_name, rating, comment, is_spoiler, likes_count, created_at
       FROM cinehub_community_reviews
       WHERE movie_id = $1
       ORDER BY created_at DESC
       LIMIT $2`,
      [mid, safeLimit]
    );
    const avgRow = (await pool.query(
      'SELECT COUNT(*)::int AS total, COALESCE(AVG(rating), 0)::float AS avg_rating FROM cinehub_community_reviews WHERE movie_id = $1',
      [mid]
    )).rows[0];
    return {
      reviews: rows.map((r) => ({ ...r, created_at: Number(r.created_at) })),
      average_rating: Number(Number(avgRow?.avg_rating || 0).toFixed(1)),
      total: Number(avgRow?.total || 0)
    };
  }

  const filtered = memReviews.filter((r) => r.movie_id === mid).sort((a, b) => b.created_at - a.created_at);
  const avg = filtered.length ? filtered.reduce((s, r) => s + r.rating, 0) / filtered.length : 0;
  return {
    reviews: filtered.slice(0, safeLimit),
    average_rating: Number(avg.toFixed(1)),
    total: filtered.length
  };
}

async function listRecentFeed(limit = 15) {
  const safeLimit = Math.min(Math.max(Number(limit) || 15, 1), 50);
  if (await ready()) {
    const { rows } = await pool.query(
      `SELECT id, movie_id, movie_title, user_id, user_name, rating, comment, is_spoiler, likes_count, created_at
       FROM cinehub_community_reviews
       ORDER BY created_at DESC
       LIMIT $1`,
      [safeLimit]
    );
    return rows.map((r) => ({ ...r, created_at: Number(r.created_at) }));
  }
  return [...memReviews].sort((a, b) => b.created_at - a.created_at).slice(0, safeLimit);
}

async function createReview(payload) {
  const movieId = String(payload.movie_id || '').trim().slice(0, 120);
  const movieTitle = String(payload.movie_title || 'Film').trim().slice(0, 160);
  const userId = String(payload.user_id || payload.device_id || '').trim().slice(0, 160);
  const userName = String(payload.user_name || 'Penonton').trim().slice(0, 60) || 'Penonton';
  const rating = Math.min(Math.max(parseInt(payload.rating, 10) || 5, 1), 5);
  const comment = sanitizeComment(payload.comment);
  const isSpoiler = Boolean(payload.is_spoiler);

  if (!movieId || !userId) {
    return { success: false, statusCode: 400, message: 'ID film dan perangkat wajib diisi.' };
  }
  if (comment.length < 2) {
    return { success: false, statusCode: 400, message: 'Komentar terlalu singkat.' };
  }
  if (!checkRateLimit('review', userId, 15_000)) {
    return { success: false, statusCode: 429, message: 'Tunggu sebentar sebelum mengirim ulasan lagi.' };
  }

  const item = {
    id: `REV-${crypto.randomBytes(8).toString('hex').toUpperCase()}`,
    movie_id: movieId,
    movie_title: movieTitle,
    user_id: userId,
    user_name: userName,
    rating,
    comment,
    is_spoiler: isSpoiler,
    likes_count: 0,
    created_at: Date.now()
  };

  if (await ready()) {
    await pool.query(
      `INSERT INTO cinehub_community_reviews
       (id, movie_id, movie_title, user_id, user_name, rating, comment, is_spoiler, likes_count, created_at)
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,0,$9)`,
      [item.id, item.movie_id, item.movie_title, item.user_id, item.user_name, item.rating, item.comment, item.is_spoiler, item.created_at]
    );
  } else {
    memReviews.unshift(item);
  }
  return { success: true, review: item };
}

async function toggleReviewLike(reviewId, deviceId) {
  const rid = String(reviewId || '').trim();
  const dev = String(deviceId || '').trim();
  if (!rid || !dev) return { success: false, message: 'ID ulasan & perangkat wajib diisi.' };

  if (await ready()) {
    const client = await pool.connect();
    try {
      await client.query('BEGIN');
      const existing = await client.query(
        'SELECT 1 FROM cinehub_review_likes WHERE review_id=$1 AND device_id=$2',
        [rid, dev]
      );
      let liked;
      if (existing.rowCount > 0) {
        await client.query('DELETE FROM cinehub_review_likes WHERE review_id=$1 AND device_id=$2', [rid, dev]);
        await client.query('UPDATE cinehub_community_reviews SET likes_count = GREATEST(likes_count - 1, 0) WHERE id=$1', [rid]);
        liked = false;
      } else {
        await client.query('INSERT INTO cinehub_review_likes (review_id, device_id) VALUES ($1,$2) ON CONFLICT DO NOTHING', [rid, dev]);
        await client.query('UPDATE cinehub_community_reviews SET likes_count = likes_count + 1 WHERE id=$1', [rid]);
        liked = true;
      }
      const row = (await client.query('SELECT likes_count FROM cinehub_community_reviews WHERE id=$1', [rid])).rows[0];
      await client.query('COMMIT');
      return { success: true, liked, likes_count: Number(row?.likes_count || 0) };
    } catch (e) {
      await client.query('ROLLBACK');
      throw e;
    } finally {
      client.release();
    }
  }

  const review = memReviews.find((r) => r.id === rid);
  if (!review) return { success: false, message: 'Ulasan tidak ditemukan.' };
  const k = `${rid}:${dev}`;
  let liked;
  if (memLikes.has(k)) {
    memLikes.delete(k);
    review.likes_count = Math.max(0, review.likes_count - 1);
    liked = false;
  } else {
    memLikes.add(k);
    review.likes_count += 1;
    liked = true;
  }
  return { success: true, liked, likes_count: review.likes_count };
}

async function createMovieRequest(payload) {
  const rawType = String(payload.type || 'REQUEST').toUpperCase();
  const type = rawType === 'BROKEN_LINK' ? 'BROKEN_LINK' : 'REQUEST';
  const movieId = String(payload.movie_id || '').trim().slice(0, 120);
  const movieTitle = String(payload.movie_title || '').trim().slice(0, 160);
  const note = sanitizeComment(payload.note || '');
  const userName = String(payload.user_name || 'Pengguna').trim().slice(0, 60) || 'Pengguna';
  const deviceId = String(payload.device_id || payload.user_id || '').trim().slice(0, 160);

  if (!movieTitle || !deviceId) {
    return { success: false, statusCode: 400, message: 'Judul film dan ID perangkat wajib diisi.' };
  }
  if (!checkRateLimit('request', deviceId, 20_000)) {
    return { success: false, statusCode: 429, message: 'Tunggu sebentar sebelum mengirim laporan/request baru.' };
  }

  const item = {
    id: `REQ-${crypto.randomBytes(8).toString('hex').toUpperCase()}`,
    type,
    movie_id: movieId,
    movie_title: movieTitle,
    note,
    user_name: userName,
    device_id: deviceId,
    status: 'OPEN',
    created_at: Date.now()
  };

  if (await ready()) {
    await pool.query(
      `INSERT INTO cinehub_movie_requests (id, type, movie_id, movie_title, note, user_name, device_id, status, created_at)
       VALUES ($1,$2,$3,$4,$5,$6,$7,'OPEN',$8)`,
      [item.id, item.type, item.movie_id, item.movie_title, item.note, item.user_name, item.device_id, item.created_at]
    );
  } else {
    memRequests.unshift(item);
  }
  return { success: true, request: item };
}

async function listRequests(limit = 60) {
  const safeLimit = Math.min(Math.max(Number(limit) || 60, 1), 150);
  if (await ready()) {
    const { rows } = await pool.query(
      `SELECT id, type, movie_id, movie_title, note, user_name, device_id, status, created_at
       FROM cinehub_movie_requests
       ORDER BY created_at DESC
       LIMIT $1`,
      [safeLimit]
    );
    return rows.map((r) => ({ ...r, created_at: Number(r.created_at) }));
  }
  return [...memRequests].sort((a, b) => b.created_at - a.created_at).slice(0, safeLimit);
}

async function resolveRequest(requestId, status = 'RESOLVED') {
  const id = String(requestId || '').trim();
  const nextStatus = status === 'REJECTED' ? 'REJECTED' : 'RESOLVED';
  if (!id) return { success: false, message: 'ID tidak valid.' };

  if (await ready()) {
    const res = await pool.query('UPDATE cinehub_movie_requests SET status=$2 WHERE id=$1 RETURNING id', [id, nextStatus]);
    return res.rowCount ? { success: true, status: nextStatus } : { success: false, message: 'Laporan tidak ditemukan.' };
  }
  const found = memRequests.find((r) => r.id === id);
  if (!found) return { success: false, message: 'Laporan tidak ditemukan.' };
  found.status = nextStatus;
  return { success: true, status: nextStatus };
}

function __resetMemoryForTests() {
  memReviews.length = 0;
  memLikes.clear();
  memRequests.length = 0;
  rateLimits.clear();
}

module.exports = {
  listMovieReviews,
  listRecentFeed,
  createReview,
  toggleReviewLike,
  createMovieRequest,
  listRequests,
  resolveRequest,
  sanitizeComment,
  __resetMemoryForTests
};
