const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { db } = require('./db');

const os = require('os');
const PROOFS_DIR = process.env.VERCEL
  ? path.join(os.tmpdir(), 'cinemahub-proofs')
  : path.resolve(__dirname, '../../data/proofs');
if (!fs.existsSync(PROOFS_DIR)) {
  fs.mkdirSync(PROOFS_DIR, { recursive: true });
}

const CONTENT_OVERRIDE_KEY = 'dashboard_content_override';

const LEGACY_VIP_PLANS = {
  '1_MONTH': {
    id: '1_MONTH',
    name: 'VIP 1 Bulan',
    duration_label: '30 Hari',
    duration_days: 30,
    price: 5000,
    price_formatted: 'Rp 5.000',
    badge: 'Hemat',
    status: 'ACTIVE',
    benefits: [
      'Streaming kualitas hingga 1080p Full HD',
      'Unduh film MP4 untuk tonton offline',
      'Watchlist & Lanjut Menonton tanpa batas'
    ]
  },
  '12_MONTHS': {
    id: '12_MONTHS',
    name: 'VIP 12 Bulan',
    duration_label: '1 Tahun',
    duration_days: 365,
    price: 25000,
    price_formatted: 'Rp 25.000',
    badge: 'Populer',
    status: 'ACTIVE',
    benefits: [
      'Streaming kualitas hingga 1080p Full HD',
      'Unduh film MP4 untuk tonton offline',
      'Watchlist & Lanjut Menonton tanpa batas'
    ]
  },
  LIFETIME: {
    id: 'LIFETIME',
    name: 'VIP Selamanya',
    duration_label: 'Seumur Hidup',
    duration_days: 0,
    price: 49000,
    price_formatted: 'Rp 49.000',
    badge: 'Terbaik',
    status: 'ACTIVE',
    benefits: [
      'Streaming kualitas hingga 1080p Full HD',
      'Unduh film MP4 untuk tonton offline',
      'Watchlist & Lanjut Menonton tanpa batas'
    ]
  }
};

function formatRupiahServer(amount) {
  return 'Rp ' + Number(amount || 0).toLocaleString('id-ID');
}

function mapPackageRow(row) {
  let benefits = [];
  try {
    benefits = JSON.parse(row.benefits_json || '[]');
  } catch (_) {
    benefits = [];
  }
  return {
    id: row.id,
    name: row.name,
    duration_days: Number(row.duration_days),
    duration_label: row.duration_label,
    price: Number(row.price),
    price_formatted: formatRupiahServer(row.price),
    badge: row.badge || '',
    benefits,
    status: row.status || 'ACTIVE',
    sort_order: Number(row.sort_order || 0)
  };
}

function resolvePlanConfig(planType) {
  const key = String(planType || 'VIP_30').trim().toUpperCase();
  const row = db.prepare('SELECT * FROM vip_packages WHERE id = ?').get(key);
  if (row) return mapPackageRow(row);
  if (LEGACY_VIP_PLANS[key]) return LEGACY_VIP_PLANS[key];
  const firstActive = db.prepare("SELECT * FROM vip_packages WHERE status = 'ACTIVE' ORDER BY sort_order ASC LIMIT 1").get();
  return firstActive ? mapPackageRow(firstActive) : LEGACY_VIP_PLANS.LIFETIME;
}

function getDefaultContentOverride() {
  return {
    enabled: false,
    onlineUsers: 128,
    totalUsers: 10334,
    newUsers: 412,
    dau: 1840,
    wau: 5420,
    mau: 9280,
    totalWatchtimeHours: 14820,
    totalSessions: 48920,
    totalCrashes: 4,
    crashRate: '0.08%',
    currentAppVersion: '1.0.6',
    activeVipDevices: 185,
    totalRevenue: 4625000
  };
}

function formatDateStr(timestamp) {
  const d = new Date(timestamp);
  return d.toISOString().slice(0, 10);
}

function getTodayStr() {
  return new Date().toISOString().slice(0, 10);
}

function getStartDateStr(days) {
  const d = new Date();
  d.setDate(d.getDate() - (days - 1));
  return d.toISOString().slice(0, 10);
}

class AnalyticsService {
  /**
   * Rekam batch event telemetri anonim dari aplikasi Android
   */
  recordEventsBatch(events) {
    if (!Array.isArray(events) || events.length === 0) {
      return { count: 0 };
    }

    let insertedCount = 0;

    for (const evt of events) {
      try {
        const anonymousId = String(evt.anonymousId || '').trim();
        if (!anonymousId || anonymousId.length < 8 || anonymousId.length > 128) {
          continue;
        }

        const eventType = String(evt.eventType || 'unknown').trim().toLowerCase();
        const appVersion = String(evt.appVersion || '1.0.6').trim();
        const appVersionCode = Number(evt.appVersionCode) || 6;
        const screenName = evt.screenName ? String(evt.screenName).trim() : null;
        const sessionId = evt.sessionId ? String(evt.sessionId).trim() : null;
        const durationSec = Math.max(0, parseInt(evt.durationSec, 10) || 0);
        const timestamp = Number(evt.timestamp) || Date.now();
        const dateStr = formatDateStr(timestamp);
        const osVersion = evt.osVersion ? String(evt.osVersion).trim() : 'Android';

        // Tentukan deskripsi aktivitas pengguna saat ini
        let activityState = null;
        if (evt.metadata && evt.metadata.activity_state) {
          activityState = String(evt.metadata.activity_state).slice(0, 150);
        } else if (eventType === 'movie_play') {
          const title = evt.metadata?.movie_title || 'Film Bioskop';
          activityState = `Sedang Menonton: ${title}`;
        } else if (eventType === 'user_login') {
          const method = evt.metadata?.login_method || 'Akun';
          activityState = `Login via ${method}`;
        } else if (eventType === 'app_open') {
          activityState = 'Membuka Aplikasi';
        } else if (eventType === 'crash') {
          const errType = evt.errorDetails?.exceptionType || 'Exception';
          activityState = `Terjadi Crash: ${errType}`;
        } else if (screenName) {
          activityState = `Navigasi: ${screenName}`;
        }

        const metadataStr = evt.metadata ? JSON.stringify(evt.metadata) : null;

        // 1. Catat atau perbarui profil anonim user
        const existingUser = db.prepare('SELECT anonymous_id, total_sessions, total_duration_sec FROM analytics_users WHERE anonymous_id = ?').get(anonymousId);

        if (!existingUser) {
          db.prepare(`
            INSERT INTO analytics_users (
              anonymous_id, first_seen_timestamp, first_seen_date,
              last_seen_timestamp, last_seen_date, first_version,
              current_version, total_sessions, total_duration_sec,
              last_activity, last_os_version
            ) VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?)
          `).run(
            anonymousId, timestamp, dateStr,
            timestamp, dateStr, appVersion,
            appVersion, durationSec,
            activityState || 'Aktif di Aplikasi', osVersion
          );
        } else {
          const isNewSession = eventType === 'session_start';
          db.prepare(`
            UPDATE analytics_users SET
              last_seen_timestamp = MAX(last_seen_timestamp, ?),
              last_seen_date = ?,
              current_version = ?,
              total_sessions = total_sessions + ?,
              total_duration_sec = total_duration_sec + ?,
              last_activity = COALESCE(?, last_activity, 'Aktif di Aplikasi'),
              last_os_version = ?
            WHERE anonymous_id = ?
          `).run(
            timestamp, dateStr, appVersion,
            isNewSession ? 1 : 0, durationSec,
            activityState, osVersion,
            anonymousId
          );
        }

        // 2. Simpan ke tabel events
        db.prepare(`
          INSERT INTO analytics_events (
            anonymous_id, event_type, app_version, app_version_code,
            screen_name, session_id, duration_sec, metadata,
            timestamp, date_str
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        `).run(
          anonymousId, eventType, appVersion, appVersionCode,
          screenName, sessionId, durationSec, metadataStr,
          timestamp, dateStr
        );

        // 3. Tangani spesifik session_start / session_end
        if (sessionId) {
          if (eventType === 'session_start') {
            db.prepare(`
              INSERT OR IGNORE INTO analytics_sessions (
                session_id, anonymous_id, start_timestamp, date_str, app_version
              ) VALUES (?, ?, ?, ?, ?)
            `).run(sessionId, anonymousId, timestamp, dateStr, appVersion);
          } else if (eventType === 'session_end') {
            db.prepare(`
              UPDATE analytics_sessions SET
                end_timestamp = ?,
                duration_sec = ?
              WHERE session_id = ?
            `).run(timestamp, durationSec, sessionId);
          }
        }

        // 4. Tangani crash / error
        if (eventType === 'crash' || evt.errorDetails) {
          const err = evt.errorDetails || {};
          const errType = String(err.exceptionType || evt.errorType || 'UnknownException').slice(0, 100);
          const errMsg = String(err.message || evt.errorMessage || '').slice(0, 1000);
          const stackTrace = String(err.stackTrace || evt.stackTrace || '').slice(0, 8000);

          db.prepare(`
            INSERT INTO analytics_crashes (
              anonymous_id, error_type, error_message, stack_trace,
              app_version, os_version, timestamp, date_str
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
          `).run(
            anonymousId, errType, errMsg, stackTrace,
            appVersion, osVersion, timestamp, dateStr
          );
        }

        insertedCount++;
      } catch (err) {
        console.error('[Analytics] Gagal mencatat event:', err.message);
      }
    }

    return { count: insertedCount };
  }

  /**
   * Dapatkan Daftar & Jumlah Pengguna yang Sedang ONLINE (Realtime - 5 Menit Terakhir)
   */
  getOnlineUsers(scope = 'all') {
    const cutoffTimestamp = Date.now() - (5 * 60 * 1000); // 5 menit terakhir

    let sql = `
      SELECT anonymous_id, current_version, last_activity, last_os_version, last_seen_timestamp
      FROM analytics_users
      WHERE last_seen_timestamp >= ?
    `;
    const params = [cutoffTimestamp];

    if (scope === '1.0.6+') {
      sql += ` AND (current_version >= '1.0.6' OR current_version = '1.0.6')`;
    }

    sql += ` ORDER BY last_seen_timestamp DESC LIMIT 50`;

    const rows = db.prepare(sql).all(...params);
    const now = Date.now();

    return rows.map(r => ({
      anonymousId: r.anonymous_id,
      version: r.current_version,
      activity: r.last_activity || 'Aktif di Aplikasi',
      osVersion: r.last_os_version || 'Android',
      lastSeenSec: Math.max(0, Math.floor((now - r.last_seen_timestamp) / 1000)),
      lastSeenStr: formatSecondsAgo(Math.floor((now - r.last_seen_timestamp) / 1000))
    }));
  }

  /**
   * Dapatkan Ringkasan KPI Utama Dashboard Developer
   */
  getOverview(days = 30, scope = 'all') {
    const today = getTodayStr();
    const startDate = getStartDateStr(days);
    const now = Date.now();
    const sevenDaysAgo = now - (7 * 24 * 60 * 60 * 1000);
    const thirtyDaysAgo = now - (30 * 24 * 60 * 60 * 1000);

    const versionClause = (scope === '1.0.6+') ? " AND current_version >= '1.0.6'" : "";
    const eventVerClause = (scope === '1.0.6+') ? " AND app_version >= '1.0.6'" : "";

    // 0. Pengguna Online Realtime
    const onlineList = this.getOnlineUsers(scope);
    const onlineUsers = onlineList.length;

    // 1. Total Users
    const totalUsersRow = db.prepare(`SELECT COUNT(*) as val FROM analytics_users WHERE 1=1 ${versionClause}`).get();
    const totalUsers = totalUsersRow ? totalUsersRow.val : 0;

    // 2. New Users dalam rentang waktu yang dipilih
    const newUsersRow = db.prepare(`SELECT COUNT(*) as val FROM analytics_users WHERE first_seen_date >= ? ${versionClause}`).get(startDate);
    const newUsers = newUsersRow ? newUsersRow.val : 0;

    // 3. DAU (Unique users aktif hari ini)
    const dauRow = db.prepare(`SELECT COUNT(DISTINCT anonymous_id) as val FROM analytics_events WHERE date_str = ? ${eventVerClause}`).get(today);
    const dau = dauRow ? dauRow.val : 0;

    // 4. WAU (Unique users 7 hari terakhir)
    const wauRow = db.prepare(`SELECT COUNT(DISTINCT anonymous_id) as val FROM analytics_events WHERE timestamp >= ? ${eventVerClause}`).get(sevenDaysAgo);
    const wau = wauRow ? wauRow.val : 0;

    // 5. MAU (Unique users 30 hari terakhir)
    const mauRow = db.prepare(`SELECT COUNT(DISTINCT anonymous_id) as val FROM analytics_events WHERE timestamp >= ? ${eventVerClause}`).get(thirtyDaysAgo);
    const mau = mauRow ? mauRow.val : 0;

    // 6. Total Sessions
    const sessionsRow = db.prepare(`SELECT COUNT(*) as val FROM analytics_sessions WHERE 1=1 ${eventVerClause}`).get();
    const sessionsEventRow = db.prepare(`SELECT COUNT(*) as val FROM analytics_events WHERE event_type = 'session_start' ${eventVerClause}`).get();
    const totalSessions = Math.max(sessionsRow?.val || 0, sessionsEventRow?.val || 0);

    // 7. Crashes & Crash Rate
    const crashesRow = db.prepare(`SELECT COUNT(*) as val FROM analytics_crashes WHERE 1=1 ${eventVerClause}`).get();
    const totalCrashes = crashesRow ? crashesRow.val : 0;
    const crashRate = totalSessions > 0 ? ((totalCrashes / totalSessions) * 100).toFixed(2) : '0.00';

    // 8. Total Watchtime (detik & jam dari durasi sesi/pengguna)
    const watchtimeRow = db.prepare(`SELECT COALESCE(SUM(total_duration_sec), 0) as val FROM analytics_users WHERE 1=1 ${versionClause}`).get();
    const totalWatchtimeSec = watchtimeRow ? watchtimeRow.val : 0;
    const totalWatchtimeHours = Number((totalWatchtimeSec / 3600).toFixed(1));

    // 9. Current App Version
    const latestVersionRow = db.prepare(`SELECT current_version FROM analytics_users WHERE 1=1 ${versionClause} ORDER BY last_seen_timestamp DESC LIMIT 1`).get();
    const currentAppVersion = latestVersionRow ? latestVersionRow.current_version : '1.0.6';

    const liveOverview = {
      contentMode: false,
      onlineUsers,
      onlineList,
      totalUsers,
      newUsers,
      dau,
      wau,
      mau,
      totalWatchtimeSec,
      totalWatchtimeHours,
      totalSessions,
      totalCrashes,
      crashRate: `${crashRate}%`,
      currentAppVersion,
      scope
    };

    const override = this.getContentOverride();
    if (override && override.enabled) {
      return {
        ...liveOverview,
        contentMode: true,
        onlineUsers: Number(override.onlineUsers) || 0,
        totalUsers: Number(override.totalUsers) || 0,
        newUsers: Number(override.newUsers) || 0,
        dau: Number(override.dau) || 0,
        wau: Number(override.wau) || 0,
        mau: Number(override.mau) || 0,
        totalWatchtimeHours: Number(override.totalWatchtimeHours) || 0,
        totalWatchtimeSec: Math.round((Number(override.totalWatchtimeHours) || 0) * 3600),
        totalSessions: Number(override.totalSessions) || 0,
        totalCrashes: Number(override.totalCrashes) || 0,
        crashRate: String(override.crashRate || '0.08%'),
        currentAppVersion: String(override.currentAppVersion || currentAppVersion),
        activeVipDevices: Number(override.activeVipDevices) || 0,
        totalRevenue: Number(override.totalRevenue) || 0
      };
    }

    return liveOverview;
  }

  /**
   * Pengaturan Mode Konten (Edit Data Manual untuk kebutuhan konten/showcase tanpa merusak data asli)
   */
  getContentOverride() {
    const defaults = getDefaultContentOverride();
    try {
      const row = db.prepare('SELECT value FROM developer_settings WHERE key = ?').get(CONTENT_OVERRIDE_KEY);
      if (!row || !row.value) return defaults;
      const parsed = JSON.parse(row.value);
      return { ...defaults, ...parsed, enabled: Boolean(parsed.enabled) };
    } catch (_) {
      return defaults;
    }
  }

  saveContentOverride(input = {}) {
    const current = this.getContentOverride();
    const cleanNum = (v, fallback) => {
      const n = Number(v);
      return Number.isFinite(n) && n >= 0 ? n : fallback;
    };

    const next = {
      enabled: input.enabled !== undefined ? Boolean(input.enabled) : current.enabled,
      onlineUsers: Math.round(cleanNum(input.onlineUsers, current.onlineUsers)),
      totalUsers: Math.round(cleanNum(input.totalUsers, current.totalUsers)),
      newUsers: Math.round(cleanNum(input.newUsers, current.newUsers)),
      dau: Math.round(cleanNum(input.dau, current.dau)),
      wau: Math.round(cleanNum(input.wau, current.wau)),
      mau: Math.round(cleanNum(input.mau, current.mau)),
      totalWatchtimeHours: Number(cleanNum(input.totalWatchtimeHours, current.totalWatchtimeHours).toFixed(1)),
      totalSessions: Math.round(cleanNum(input.totalSessions, current.totalSessions)),
      totalCrashes: Math.round(cleanNum(input.totalCrashes, current.totalCrashes)),
      crashRate: String(input.crashRate !== undefined ? input.crashRate : current.crashRate).trim().slice(0, 16) || '0.00%',
      currentAppVersion: String(input.currentAppVersion !== undefined ? input.currentAppVersion : current.currentAppVersion).trim().slice(0, 24) || '1.0.6',
      activeVipDevices: Math.round(cleanNum(input.activeVipDevices, current.activeVipDevices)),
      totalRevenue: Math.round(cleanNum(input.totalRevenue, current.totalRevenue))
    };

    db.prepare(`
      INSERT INTO developer_settings (key, value, updated_at)
      VALUES (?, ?, CURRENT_TIMESTAMP)
      ON CONFLICT(key) DO UPDATE SET
        value = excluded.value,
        updated_at = CURRENT_TIMESTAMP
    `).run(CONTENT_OVERRIDE_KEY, JSON.stringify(next));

    return next;
  }

  resetContentOverride() {
    const defaults = getDefaultContentOverride();
    defaults.enabled = false;
    db.prepare(`
      INSERT INTO developer_settings (key, value, updated_at)
      VALUES (?, ?, CURRENT_TIMESTAMP)
      ON CONFLICT(key) DO UPDATE SET
        value = excluded.value,
        updated_at = CURRENT_TIMESTAMP
    `).run(CONTENT_OVERRIDE_KEY, JSON.stringify(defaults));
    return defaults;
  }

  /**
   * Serial Data Grafik Berdasarkan Filter Waktu (7, 30, 90, 365 hari)
   */
  getTimeSeries(days = 30, scope = 'all') {
    const dates = [];
    const now = new Date();

    for (let i = days - 1; i >= 0; i--) {
      const d = new Date(now);
      d.setDate(d.getDate() - i);
      dates.push(d.toISOString().slice(0, 10));
    }

    // Jika Mode Konten aktif, bentuk kurva grafik natural (pola akhir pekan, variasi organik, tanpa garis lurus kaku)
    const override = this.getContentOverride();
    if (override && override.enabled) {
      const n = Math.max(1, dates.length);
      const targetTotal = Math.max(10, Number(override.totalUsers) || 0);
      const targetNew = Math.max(0, Number(override.newUsers) || 0);
      const targetDau = Math.max(0, Number(override.dau) || 0);
      const targetWau = Math.max(targetDau, Number(override.wau) || 0);
      const targetMau = Math.max(targetWau, Number(override.mau) || 0);
      const targetSessions = Math.max(0, Number(override.totalSessions) || 0);
      const targetCrashes = Math.max(0, Number(override.totalCrashes) || 0);

      // Deterministic pseudo-random helper [0, 1) agar grafik stabil saat auto-refresh 5 detik
      const hashUnit = (seed) => {
        const x = Math.sin(seed * 12.9898 + 78.233) * 43758.5453;
        return x - Math.floor(x);
      };

      // Bobot musiman hari (Jumat-Minggu lebih ramai penonton film)
      const dayWeights = dates.map((dtStr, idx) => {
        const dow = new Date(`${dtStr}T12:00:00Z`).getUTCDay(); // 0=Min, 5=Jum, 6=Sab
        const weekendBoost = dow === 6 ? 1.24 : dow === 0 ? 1.20 : dow === 5 ? 1.12 : (dow === 2 || dow === 3 ? 0.90 : 0.96);
        const progress = n === 1 ? 1 : idx / (n - 1);
        const trend = 0.72 + 0.36 * Math.pow(progress, 0.85);
        const jitter = 0.84 + 0.32 * hashUnit(idx + 17);
        return weekendBoost * trend * jitter;
      });

      const weightSum = dayWeights.reduce((a, b) => a + b, 0) || 1;
      const newUsersData = dayWeights.map((w) => Math.round((w / weightSum) * targetNew));
      // Koreksi selisih pembulatan secara merata di beberapa hari terakhir agar tidak ada lonjakan di 1 titik
      let diffNew = targetNew - newUsersData.reduce((a, b) => a + b, 0);
      let cursor = n - 1;
      while (diffNew !== 0 && n > 0) {
        if (diffNew > 0) {
          newUsersData[cursor] += 1;
          diffNew -= 1;
        } else if (newUsersData[cursor] > 0) {
          newUsersData[cursor] -= 1;
          diffNew += 1;
        }
        cursor = cursor > 0 ? cursor - 1 : n - 1;
      }

      const baseStartUsers = Math.max(0, targetTotal - targetNew);
      const totalUsersGrowth = [];
      const dauData = [];
      const wauData = [];
      const mauData = [];
      const sessionsData = [];
      const crashesData = [];

      let runningTotal = baseStartUsers;
      const lastWeight = dayWeights[n - 1] || 1;
      const avgSessions = targetSessions / n;

      for (let idx = 0; idx < n; idx++) {
        const progress = n === 1 ? 1 : idx / (n - 1);
        runningTotal += newUsersData[idx];
        totalUsersGrowth.push(idx === n - 1 ? targetTotal : runningTotal);

        const dow = new Date(`${dates[idx]}T12:00:00Z`).getUTCDay();
        const dowFactor = dow === 6 ? 1.18 : dow === 0 ? 1.15 : dow === 5 ? 1.08 : (dow === 2 ? 0.91 : 0.97);
        const dauNoise = 0.90 + 0.20 * hashUnit(idx + 53);
        const dauTrend = 0.65 + 0.35 * Math.pow(progress, 0.9);
        const rawDau = idx === n - 1
          ? targetDau
          : Math.round(targetDau * dauTrend * (dowFactor / 1.05) * dauNoise);
        const dauVal = Math.max(0, rawDau);
        dauData.push(dauVal);

        // WAU & MAU punya kurva organik (bukan garis lurus penggaris) dan selalu >= DAU
        const wauWave = 0.95 + 0.10 * hashUnit(idx + 101) + (dow === 0 || dow === 6 ? 0.03 : 0);
        const wauBase = idx === n - 1
          ? targetWau
          : Math.round(targetWau * (0.72 + 0.28 * Math.pow(progress, 0.8)) * wauWave);
        const wauVal = Math.max(dauVal, wauBase);
        wauData.push(wauVal);

        const mauWave = 0.97 + 0.06 * hashUnit(idx + 211);
        const mauBase = idx === n - 1
          ? targetMau
          : Math.round(targetMau * (0.78 + 0.22 * Math.pow(progress, 0.75)) * mauWave);
        mauData.push(Math.max(wauVal, mauBase));

        const sessionFactor = (dayWeights[idx] / lastWeight) * (0.92 + 0.16 * hashUnit(idx + 307));
        sessionsData.push(Math.max(0, Math.round(avgSessions * sessionFactor)));

        crashesData.push(
          idx === n - 1 && targetCrashes > 0
            ? Math.min(targetCrashes, 1)
            : (targetCrashes > 0 && idx % Math.max(2, Math.floor(n / Math.max(1, targetCrashes))) === 0 ? 1 : 0)
        );
      }

      return {
        labels: dates,
        totalUsersGrowth,
        newUsersData,
        dauData,
        wauData,
        mauData,
        sessionsData,
        crashesData
      };
    }

    const labels = [];
    const dauData = [];
    const wauData = [];
    const mauData = [];
    const newUsersData = [];
    const totalUsersGrowth = [];
    const sessionsData = [];
    const crashesData = [];

    const versionClause = (scope === '1.0.6+') ? " WHERE current_version >= '1.0.6'" : "";
    const eventVerClause = (scope === '1.0.6+') ? " AND app_version >= '1.0.6'" : "";
    const eventWhereVer = (scope === '1.0.6+') ? " WHERE app_version >= '1.0.6'" : "";

    const newUsersByDate = new Map();
    db.prepare(`SELECT first_seen_date as d, COUNT(*) as c FROM analytics_users ${versionClause} GROUP BY first_seen_date`).all()
      .forEach(r => newUsersByDate.set(r.d, r.c));

    const dauByDate = new Map();
    db.prepare(`SELECT date_str as d, COUNT(DISTINCT anonymous_id) as c FROM analytics_events ${eventWhereVer} GROUP BY date_str`).all()
      .forEach(r => dauByDate.set(r.d, r.c));

    const sessionsByDate = new Map();
    db.prepare(`SELECT date_str as d, COUNT(*) as c FROM analytics_sessions ${eventWhereVer} GROUP BY date_str`).all()
      .forEach(r => sessionsByDate.set(r.d, r.c));

    if (sessionsByDate.size === 0) {
      db.prepare(`SELECT date_str as d, COUNT(*) as c FROM analytics_events WHERE event_type = 'session_start' ${eventVerClause} GROUP BY date_str`).all()
        .forEach(r => sessionsByDate.set(r.d, r.c));
    }

    const crashesByDate = new Map();
    db.prepare(`SELECT date_str as d, COUNT(*) as c FROM analytics_crashes ${eventWhereVer} GROUP BY date_str`).all()
      .forEach(r => crashesByDate.set(r.d, r.c));

    let cumulativeUsers = 0;
    const priorUsersRow = db.prepare(`SELECT COUNT(*) as val FROM analytics_users WHERE first_seen_date < ? ${scope === '1.0.6+' ? "AND current_version >= '1.0.6'" : ""}`).get(dates[0]);
    cumulativeUsers = priorUsersRow ? priorUsersRow.val : 0;

    for (const dt of dates) {
      labels.push(dt);

      const nu = newUsersByDate.get(dt) || 0;
      newUsersData.push(nu);
      cumulativeUsers += nu;
      totalUsersGrowth.push(cumulativeUsers);

      const dCount = dauByDate.get(dt) || 0;
      dauData.push(dCount);

      // Hitung WAU
      const dtDate = new Date(`${dt}T23:59:59Z`);
      const dtStart7 = new Date(dtDate.getTime() - (7 * 86400000)).toISOString().slice(0, 10);
      const wRow = db.prepare(`SELECT COUNT(DISTINCT anonymous_id) as val FROM analytics_events WHERE date_str BETWEEN ? AND ? ${eventVerClause}`).get(dtStart7, dt);
      wauData.push(wRow ? wRow.val : dCount);

      // Hitung MAU
      const dtStart30 = new Date(dtDate.getTime() - (30 * 86400000)).toISOString().slice(0, 10);
      const mRow = db.prepare(`SELECT COUNT(DISTINCT anonymous_id) as val FROM analytics_events WHERE date_str BETWEEN ? AND ? ${eventVerClause}`).get(dtStart30, dt);
      mauData.push(mRow ? mRow.val : (wRow ? wRow.val : dCount));

      sessionsData.push(sessionsByDate.get(dt) || 0);
      crashesData.push(crashesByDate.get(dt) || 0);
    }

    return {
      labels,
      totalUsersGrowth,
      newUsersData,
      dauData,
      wauData,
      mauData,
      sessionsData,
      crashesData
    };
  }

  /**
   * Distribusi Versi Aplikasi
   */
  getVersionDistribution() {
    const rows = db.prepare(`
      SELECT current_version as version, COUNT(*) as count
      FROM analytics_users
      GROUP BY current_version
      ORDER BY count DESC
    `).all();

    return rows.map(r => ({
      version: r.version,
      count: r.count
    }));
  }

  /**
   * Analisis Retensi User (Day 1, Day 7, Day 14, Day 30 Cohorts)
   */
  getRetentionMatrix(scope = 'all') {
    const versionClause = (scope === '1.0.6+') ? " WHERE current_version >= '1.0.6'" : "";

    const cohorts = db.prepare(`
      SELECT first_seen_date, COUNT(*) as cohort_size
      FROM analytics_users
      ${versionClause}
      GROUP BY first_seen_date
      ORDER BY first_seen_date DESC
      LIMIT 14
    `).all();

    return cohorts.map(cohort => {
      const baseDate = cohort.first_seen_date;
      const size = cohort.cohort_size;

      const getActiveAtOffset = (days) => {
        const target = new Date(`${baseDate}T00:00:00Z`);
        target.setDate(target.getDate() + days);
        const targetStr = target.toISOString().slice(0, 10);

        if (target > new Date()) return null;

        const activeRow = db.prepare(`
          SELECT COUNT(DISTINCT e.anonymous_id) as val
          FROM analytics_events e
          JOIN analytics_users u ON e.anonymous_id = u.anonymous_id
          WHERE u.first_seen_date = ? AND e.date_str = ?
        `).get(baseDate, targetStr);

        const count = activeRow ? activeRow.val : 0;
        return size > 0 ? Math.min(100, Math.round((count / size) * 100)) : 0;
      };

      return {
        date: baseDate,
        size,
        day0: 100,
        day1: getActiveAtOffset(1),
        day7: getActiveAtOffset(7),
        day14: getActiveAtOffset(14),
        day30: getActiveAtOffset(30)
      };
    });
  }

  /**
   * Daftar Crash Terbaru
   */
  getRecentCrashes(limit = 25) {
    return db.prepare(`
      SELECT id, error_type, error_message, stack_trace, app_version, os_version, timestamp, date_str
      FROM analytics_crashes
      ORDER BY timestamp DESC
      LIMIT ?
    `).all(limit);
  }

  // ==========================================
  // SISTEM LISENSI & VOUCHER PREMIUM (1 BULAN / 12 BULAN / SELAMANYA)
  // ==========================================

  getVipPlans(includeInactive = false) {
    const sql = includeInactive
      ? 'SELECT * FROM vip_packages ORDER BY sort_order ASC, duration_days ASC'
      : "SELECT * FROM vip_packages WHERE status = 'ACTIVE' ORDER BY sort_order ASC, duration_days ASC";
    return db.prepare(sql).all().map(mapPackageRow);
  }

  upsertVipPackage({ id, name, duration_days, duration_label, price, badge, benefits, status, sort_order }) {
    const cleanId = String(id || '').trim().toUpperCase().replace(/[^A-Z0-9_]/g, '_');
    const cleanName = String(name || '').trim();
    const days = Number(duration_days);
    const numPrice = Number(price);
    if (!cleanId || !cleanName || !Number.isFinite(days) || days < 0 || !Number.isFinite(numPrice) || numPrice <= 0) {
      return { success: false, message: 'Data paket VIP tidak valid.' };
    }
    const label = String(duration_label || (days > 0 ? `${days} Hari` : 'Seumur Hidup')).trim();
    const cleanStatus = status === 'INACTIVE' ? 'INACTIVE' : 'ACTIVE';
    const cleanBenefits = Array.isArray(benefits) && benefits.length > 0
      ? benefits.map(b => String(b).trim()).filter(Boolean)
      : [
          'Streaming kualitas hingga 1080p Full HD',
          'Unduh film MP4 untuk tonton offline',
          'Watchlist & Lanjut Menonton tanpa batas'
        ];

    db.prepare(`
      INSERT INTO vip_packages (id, name, duration_days, duration_label, price, badge, benefits_json, status, sort_order, updated_at)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
      ON CONFLICT(id) DO UPDATE SET
        name = excluded.name,
        duration_days = excluded.duration_days,
        duration_label = excluded.duration_label,
        price = excluded.price,
        badge = excluded.badge,
        benefits_json = excluded.benefits_json,
        status = excluded.status,
        sort_order = excluded.sort_order,
        updated_at = CURRENT_TIMESTAMP
    `).run(cleanId, cleanName, days, label, numPrice, String(badge || '').trim(), JSON.stringify(cleanBenefits), cleanStatus, Number(sort_order || 0));

    return { success: true, package: mapPackageRow(db.prepare('SELECT * FROM vip_packages WHERE id = ?').get(cleanId)) };
  }

  getPaymentConfig() {
    return {
      bank: 'BCA',
      account_number: process.env.BCA_ACCOUNT_NO || '0462086910',
      account_name: process.env.BCA_ACCOUNT_NAME || 'CinemaHub Official',
      admin_wa: process.env.ADMIN_WA_NO || '088216166515',
      admin_wa_link: `https://wa.me/62${String(process.env.ADMIN_WA_NO || '088216166515').replace(/^0/, '')}`,
      qris_mode: process.env.MIDTRANS_SERVER_KEY ? 'DYNAMIC_GATEWAY' : 'STATIC_MANUAL',
      qris_dynamic_enabled: Boolean(process.env.MIDTRANS_SERVER_KEY),
      plans: this.getVipPlans(false)
    };
  }

  createLicense(customCode, notes, planType = 'LIFETIME') {
    const plan = resolvePlanConfig(planType);
    let code = (customCode || '').trim().toUpperCase();
    if (!code) {
      const chars = '23456789ABCDEFGHJKLMNPQRSTUVWXYZ';
      const randPart = (len) => {
        let str = '';
        for (let i = 0; i < len; i++) {
          str += chars.charAt(Math.floor(Math.random() * chars.length));
        }
        return str;
      };
      code = `PREM-${randPart(4)}-${randPart(4)}`;
    }

    const finalNotes = notes || `${plan.name} (${plan.duration_label})`;
    db.prepare(`
      INSERT INTO premium_licenses (code, status, plan_type, duration_days, price, notes)
      VALUES (?, 'ACTIVE', ?, ?, ?, ?)
    `).run(code, plan.id, plan.duration_days, plan.price, finalNotes);

    return {
      success: true,
      code,
      plan_type: plan.id,
      plan_name: plan.name,
      duration_days: plan.duration_days,
      price: plan.price,
      notes: finalNotes
    };
  }

  listLicenses() {
    return db.prepare(`
      SELECT code, status, plan_type, duration_days, price, created_at, redeemed_by_device, redeemed_at, notes
      FROM premium_licenses
      ORDER BY created_at DESC
    `).all();
  }

  revokeLicense(code) {
    db.prepare(`
      UPDATE premium_licenses SET status = 'REVOKED' WHERE code = ?
    `).run(code);
    return { success: true };
  }

  redeemLicense(code, deviceId) {
    const cleanCode = (code || '').trim().toUpperCase();
    const cleanDeviceId = (deviceId || '').trim();

    if (!cleanCode || !cleanDeviceId) {
      return { success: false, message: 'Kode lisensi dan Device ID wajib diisi.' };
    }

    const license = db.prepare(`
      SELECT * FROM premium_licenses WHERE code = ?
    `).get(cleanCode);

    if (!license) {
      return { success: false, message: 'Kode voucher tidak valid atau tidak ditemukan.' };
    }

    const plan = resolvePlanConfig(license.plan_type || 'LIFETIME');

    if (license.status === 'REDEEMED') {
      if (license.redeemed_by_device === cleanDeviceId) {
        const existingDev = db.prepare('SELECT expires_at, plan_type FROM premium_devices WHERE device_id = ?').get(cleanDeviceId);
        return {
          success: true,
          message: 'Perangkat ini telah mengaktifkan kode lisensi ini sebelumnya.',
          is_premium: true,
          status: 'ACTIVE',
          plan_type: existingDev?.plan_type || plan.id,
          expires_at: existingDev?.expires_at || 0
        };
      }
      return { success: false, message: 'Kode voucher ini sudah digunakan oleh perangkat lain.' };
    }

    if (license.status !== 'ACTIVE') {
      return { success: false, message: `Kode voucher tidak dapat digunakan (Status: ${license.status}).` };
    }

    const durationDays = Number(license.duration_days) || plan.duration_days || 0;
    const expiresAt = durationDays > 0 ? Date.now() + (durationDays * 24 * 60 * 60 * 1000) : 0;

    // Tandai lisensi sebagai REDEEMED
    db.prepare(`
      UPDATE premium_licenses
      SET status = 'REDEEMED', redeemed_by_device = ?, redeemed_at = CURRENT_TIMESTAMP
      WHERE code = ?
    `).run(cleanDeviceId, cleanCode);

    // Aktifkan perangkat di premium_devices
    db.prepare(`
      INSERT INTO premium_devices (device_id, is_premium, license_code, plan_type, expires_at, status)
      VALUES (?, 1, ?, ?, ?, 'ACTIVE')
      ON CONFLICT(device_id) DO UPDATE SET
        is_premium = 1,
        license_code = excluded.license_code,
        plan_type = excluded.plan_type,
        expires_at = excluded.expires_at,
        status = 'ACTIVE',
        activated_at = CURRENT_TIMESTAMP
    `).run(cleanDeviceId, cleanCode, plan.id, expiresAt);

    return {
      success: true,
      message: `Selamat! Kode lisensi berhasil diaktivasi (${plan.name} • ${plan.duration_label}).`,
      is_premium: true,
      license_code: cleanCode,
      plan_type: plan.id,
      expires_at: expiresAt
    };
  }

  activateVipForDevice(deviceId, plan, licenseCode) {
    const cleanDeviceId = String(deviceId || '').trim();
    const now = Date.now();
    const durationDays = Number(plan.duration_days || 0);
    const durationMs = durationDays * 24 * 60 * 60 * 1000;

    const existing = db.prepare('SELECT * FROM premium_devices WHERE device_id = ?').get(cleanDeviceId);
    const existingExpires = Number(existing?.expires_at || 0);
    const isCurrentlyActive = existing && existing.status === 'ACTIVE' && existing.is_premium === 1 && (existingExpires === 0 || existingExpires > now);

    let vipStartedAt = now;
    let vipExpiresAt = 0;

    if (durationDays === 0) {
      vipStartedAt = isCurrentlyActive && Number(existing.vip_started_at) > 0 ? Number(existing.vip_started_at) : now;
      vipExpiresAt = 0;
    } else if (isCurrentlyActive && existingExpires > now) {
      // Perpanjangan saat VIP masih aktif: tambahkan durasi dari tanggal kedaluwarsa sebelumnya
      vipStartedAt = Number(existing.vip_started_at) > 0 ? Number(existing.vip_started_at) : now;
      vipExpiresAt = existingExpires + durationMs;
    } else {
      // Aktivasi baru atau sudah kedaluwarsa: mulai dari waktu verifikasi sekarang
      vipStartedAt = now;
      vipExpiresAt = now + durationMs;
    }

    db.prepare(`
      INSERT INTO premium_devices (device_id, is_premium, license_code, plan_type, vip_started_at, expires_at, status, activated_at)
      VALUES (?, 1, ?, ?, ?, ?, 'ACTIVE', CURRENT_TIMESTAMP)
      ON CONFLICT(device_id) DO UPDATE SET
        is_premium = 1,
        license_code = excluded.license_code,
        plan_type = excluded.plan_type,
        vip_started_at = excluded.vip_started_at,
        expires_at = excluded.expires_at,
        status = 'ACTIVE',
        activated_at = CURRENT_TIMESTAMP
    `).run(cleanDeviceId, licenseCode, plan.id, vipStartedAt, vipExpiresAt);

    return { vip_started_at: vipStartedAt, expires_at: vipExpiresAt };
  }

  checkDevicePremium(deviceId) {
    const cleanDeviceId = (deviceId || '').trim();
    const serverTime = Date.now();
    if (!cleanDeviceId) return { is_premium: false, server_time: serverTime };

    const device = db.prepare(`
      SELECT * FROM premium_devices WHERE device_id = ? AND status = 'ACTIVE'
    `).get(cleanDeviceId);

    if (device && device.is_premium === 1) {
      const expiresAt = Number(device.expires_at) || 0;
      if (expiresAt > 0 && serverTime > expiresAt) {
        db.prepare(`
          UPDATE premium_devices SET status = 'EXPIRED', is_premium = 0 WHERE device_id = ?
        `).run(cleanDeviceId);
        return { is_premium: false, expired: true, server_time: serverTime };
      }

      return {
        is_premium: true,
        license_code: device.license_code,
        plan_type: device.plan_type || 'VIP_30',
        activated_at: device.activated_at,
        vip_started_at: Number(device.vip_started_at) || 0,
        expires_at: expiresAt,
        server_time: serverTime,
        status: device.status
      };
    }

    return { is_premium: false, server_time: serverTime };
  }

  activateDeviceManually(deviceId, notes, planType = 'LIFETIME') {
    const cleanDeviceId = (deviceId || '').trim();
    if (!cleanDeviceId) return { success: false, message: 'Device ID tidak valid.' };

    const plan = resolvePlanConfig(planType);
    const expiresAt = plan.duration_days > 0 ? Date.now() + (plan.duration_days * 24 * 60 * 60 * 1000) : 0;

    db.prepare(`
      INSERT INTO premium_devices (device_id, is_premium, license_code, plan_type, expires_at, status)
      VALUES (?, 1, 'MANUAL-ADMIN', ?, ?, 'ACTIVE')
      ON CONFLICT(device_id) DO UPDATE SET
        is_premium = 1,
        plan_type = excluded.plan_type,
        expires_at = excluded.expires_at,
        status = 'ACTIVE',
        activated_at = CURRENT_TIMESTAMP
    `).run(cleanDeviceId, plan.id, expiresAt);

    return {
      success: true,
      plan_type: plan.id,
      expires_at: expiresAt,
      message: `Device ${cleanDeviceId} berhasil diaktifkan (${plan.name}).`
    };
  }

  revokeDevice(deviceId) {
    const cleanDeviceId = (deviceId || '').trim();
    db.prepare(`
      UPDATE premium_devices SET status = 'REVOKED', is_premium = 0 WHERE device_id = ?
    `).run(cleanDeviceId);
    return { success: true };
  }

  listPremiumDevices() {
    return db.prepare(`
      SELECT device_id, is_premium, license_code, plan_type, activated_at, expires_at, status
      FROM premium_devices
      ORDER BY activated_at DESC
    `).all();
  }

  // ==========================================
  // TRANSAKSI PEMBAYARAN VIP (BCA TRANSFER / QRIS)
  // ==========================================

  logPaymentStatus(orderId, fromStatus, toStatus, actor, note = '') {
    db.prepare(`
      INSERT INTO payment_status_logs (order_id, from_status, to_status, actor, note)
      VALUES (?, ?, ?, ?, ?)
    `).run(orderId, fromStatus, toStatus, actor, note);
  }

  createPaymentOrder({ deviceId, planType, method = 'BCA_TRANSFER' }) {
    const cleanDeviceId = (deviceId || '').trim();
    if (!cleanDeviceId) {
      return { success: false, message: 'User / Device ID wajib disertakan.' };
    }

    const planKey = String(planType || '').trim().toUpperCase();
    const pkgRow = db.prepare("SELECT * FROM vip_packages WHERE id = ? AND status = 'ACTIVE'").get(planKey);
    const plan = pkgRow ? mapPackageRow(pkgRow) : (LEGACY_VIP_PLANS[planKey] || null);
    if (!plan || Number(plan.price) <= 0) {
      return { success: false, message: 'Paket VIP tidak ditemukan atau sedang tidak aktif.' };
    }

    const rawMethod = String(method || 'BCA_TRANSFER').trim().toUpperCase();
    const hasGateway = Boolean(process.env.MIDTRANS_SERVER_KEY);
    let cleanMethod = 'BCA_TRANSFER';
    if (rawMethod === 'QRIS' || rawMethod === 'QRIS_STATIC' || rawMethod === 'QRIS_GATEWAY') {
      cleanMethod = hasGateway ? 'QRIS_GATEWAY' : 'QRIS_STATIC';
    } else if (rawMethod === 'BCA' || rawMethod === 'BCA_TRANSFER' || rawMethod === 'BCA_VA') {
      cleanMethod = 'BCA_TRANSFER';
    } else {
      return { success: false, message: 'Metode pembayaran tidak didukung. Gunakan BCA Transfer atau QRIS.' };
    }

    const randHex = crypto.randomBytes(4).toString('hex').toUpperCase();
    const orderId = `TXN-${Date.now().toString(36).toUpperCase()}-${randHex}`;
    const expiresAt = Date.now() + 30 * 60 * 1000; // 30 menit
    const bcaNo = process.env.BCA_ACCOUNT_NO || '0462086910';
    const bcaName = process.env.BCA_ACCOUNT_NAME || 'CinemaHub Official';

    db.prepare(`
      INSERT INTO payment_orders (order_id, device_id, plan_type, method, amount, va_number, qris_payload, status, expires_at)
      VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?)
    `).run(orderId, cleanDeviceId, plan.id, cleanMethod, plan.price, cleanMethod === 'BCA_TRANSFER' ? bcaNo : null, null, expiresAt);

    this.logPaymentStatus(orderId, null, 'PENDING', `USER:${cleanDeviceId}`, `Buat transaksi ${plan.name} (${cleanMethod})`);

    return {
      success: true,
      order_id: orderId,
      user_id: cleanDeviceId,
      device_id: cleanDeviceId,
      plan_type: plan.id,
      plan_name: plan.name,
      duration_days: plan.duration_days,
      duration_label: plan.duration_label,
      method: cleanMethod,
      amount: plan.price,
      account_number: cleanMethod === 'BCA_TRANSFER' ? bcaNo : null,
      account_name: cleanMethod === 'BCA_TRANSFER' ? bcaName : null,
      va_number: cleanMethod === 'BCA_TRANSFER' ? bcaNo : null,
      qris_mode: cleanMethod === 'QRIS_GATEWAY' ? 'DYNAMIC_GATEWAY' : 'STATIC_MANUAL',
      qris_payload: null,
      status: 'PENDING',
      expires_at: expiresAt,
      server_time: Date.now()
    };
  }

  getPaymentOrderStatus(orderId, requesterDeviceId = null) {
    const cleanId = (orderId || '').trim();
    if (!cleanId) return { success: false, message: 'Transaction ID tidak valid.' };

    const order = db.prepare(`SELECT * FROM payment_orders WHERE order_id = ?`).get(cleanId);
    if (!order) return { success: false, message: 'Transaksi tidak ditemukan.' };

    if (requesterDeviceId && order.device_id !== requesterDeviceId) {
      return { success: false, statusCode: 403, message: 'Akses ditolak untuk transaksi milik pengguna lain.' };
    }

    if (order.status === 'PENDING' && Date.now() > Number(order.expires_at)) {
      db.prepare(`UPDATE payment_orders SET status = 'EXPIRED' WHERE order_id = ?`).run(cleanId);
      this.logPaymentStatus(cleanId, 'PENDING', 'EXPIRED', 'SYSTEM', 'Invoice kedaluwarsa otomatis');
      order.status = 'EXPIRED';
    }

    const plan = resolvePlanConfig(order.plan_type);
    const vipStatus = order.status === 'PAID'
      ? this.checkDevicePremium(order.device_id)
      : { is_premium: false };

    return {
      success: true,
      order_id: order.order_id,
      user_id: order.device_id,
      plan_type: order.plan_type,
      plan_name: plan.name,
      duration_label: plan.duration_label,
      method: order.method,
      amount: Number(order.amount),
      account_number: order.method === 'BCA_TRANSFER' ? (order.va_number || process.env.BCA_ACCOUNT_NO || '0462086910') : null,
      account_name: order.method === 'BCA_TRANSFER' ? (process.env.BCA_ACCOUNT_NAME || 'CinemaHub Official') : null,
      va_number: order.va_number,
      qris_mode: order.method === 'QRIS_GATEWAY' ? 'DYNAMIC_GATEWAY' : 'STATIC_MANUAL',
      qris_payload: order.qris_payload,
      status: order.status,
      rejection_reason: order.rejection_reason || null,
      expires_at: Number(order.expires_at),
      server_time: Date.now(),
      is_premium: !!vipStatus.is_premium,
      vip_started_at: vipStatus.vip_started_at || 0,
      vip_expires_at: vipStatus.expires_at || 0
    };
  }

  submitPaymentProof({ orderId, deviceId, claimedAmount, senderName, referenceNote, fileBase64, mimeType }) {
    const cleanId = String(orderId || '').trim();
    const cleanDeviceId = String(deviceId || '').trim();
    const cleanSender = String(senderName || '').trim();
    const cleanRef = String(referenceNote || '').trim();
    const numClaimed = Number(claimedAmount);

    if (!cleanId || !cleanDeviceId) {
      return { success: false, statusCode: 400, message: 'Transaction ID dan User ID wajib disertakan.' };
    }
    if (!cleanSender || cleanSender.length < 2 || cleanSender.length > 80) {
      return { success: false, statusCode: 400, message: 'Nama pengirim wajib diisi (2–80 karakter).' };
    }

    const order = db.prepare('SELECT * FROM payment_orders WHERE order_id = ?').get(cleanId);
    if (!order) {
      return { success: false, statusCode: 404, message: 'Transaksi tidak ditemukan.' };
    }
    if (order.device_id !== cleanDeviceId) {
      return { success: false, statusCode: 403, message: 'Transaksi ini bukan milik akun Anda.' };
    }
    if (order.status === 'PAID') {
      return { success: false, statusCode: 400, message: 'Transaksi ini sudah dibayar dan diverifikasi.' };
    }
    if (order.status === 'REJECTED' || order.status === 'REFUNDED') {
      return { success: false, statusCode: 400, message: `Transaksi berstatus ${order.status}, silakan buat transaksi baru.` };
    }
    if (order.status === 'EXPIRED' || Date.now() > Number(order.expires_at)) {
      if (order.status === 'PENDING') {
        db.prepare("UPDATE payment_orders SET status = 'EXPIRED' WHERE order_id = ?").run(cleanId);
        this.logPaymentStatus(cleanId, 'PENDING', 'EXPIRED', 'SYSTEM', 'Invoice kedaluwarsa saat kirim bukti');
      }
      return { success: false, statusCode: 400, message: 'Invoice sudah kedaluwarsa. Silakan buat transaksi baru.' };
    }

    // Rate-limit: maksimal 3 percobaan per transaksi dan 5 per user per jam
    if (Number(order.proof_attempts || 0) >= 3) {
      return { success: false, statusCode: 429, message: 'Batas pengiriman bukti untuk transaksi ini (3 kali) telah tercapai.' };
    }
    const recentProofs = db.prepare(`
      SELECT COUNT(*) AS cnt FROM payment_proofs
      WHERE device_id = ? AND created_at >= datetime('now', '-1 hour')
    `).get(cleanDeviceId).cnt;
    if (recentProofs >= 5) {
      return { success: false, statusCode: 429, message: 'Terlalu banyak pengiriman bukti. Coba lagi dalam 1 jam.' };
    }

    // Validasi nominal yang dimasukkan pengguna harus sesuai dengan nominal tagihan backend
    if (!Number.isFinite(numClaimed) || numClaimed !== Number(order.amount)) {
      return {
        success: false,
        statusCode: 400,
        message: `Nominal transfer harus sesuai tagihan (${formatRupiahServer(order.amount)}).`
      };
    }

    let savedFilePath = null;
    let savedMime = null;
    if (fileBase64 && typeof fileBase64 === 'string') {
      const allowedMimes = {
        'image/jpeg': 'jpg',
        'image/jpg': 'jpg',
        'image/png': 'png',
        'image/webp': 'webp'
      };
      const cleanMime = String(mimeType || 'image/jpeg').toLowerCase().trim();
      const ext = allowedMimes[cleanMime];
      if (!ext) {
        return { success: false, statusCode: 400, message: 'Format bukti harus berupa gambar JPG, PNG, atau WEBP.' };
      }
      const pureBase64 = fileBase64.replace(/^data:image\/\w+;base64,/, '');
      const buf = Buffer.from(pureBase64, 'base64');
      if (buf.length === 0 || buf.length > 2 * 1024 * 1024) {
        return { success: false, statusCode: 400, message: 'Ukuran bukti pembayaran maksimal 2 MB.' };
      }
      const fileName = `proof_${cleanId}_${Date.now()}.${ext}`;
      savedFilePath = path.join(PROOFS_DIR, fileName);
      fs.writeFileSync(savedFilePath, buf);
      savedMime = cleanMime;
    }

    db.prepare(`
      INSERT INTO payment_proofs (order_id, device_id, claimed_amount, sender_name, reference_note, file_path, mime_type)
      VALUES (?, ?, ?, ?, ?, ?, ?)
    `).run(cleanId, cleanDeviceId, numClaimed, cleanSender, cleanRef || null, savedFilePath, savedMime);

    const prevStatus = order.status;
    db.prepare(`
      UPDATE payment_orders
      SET status = 'WAITING_VERIFICATION', proof_attempts = COALESCE(proof_attempts, 0) + 1
      WHERE order_id = ?
    `).run(cleanId);

    this.logPaymentStatus(cleanId, prevStatus, 'WAITING_VERIFICATION', `USER:${cleanDeviceId}`, `Bukti dikirim oleh ${cleanSender}`);

    return {
      success: true,
      order_id: cleanId,
      status: 'WAITING_VERIFICATION',
      message: 'Bukti pembayaran diterima. Menunggu verifikasi admin sebelum VIP diaktifkan.'
    };
  }

  confirmPaymentOrder(orderId, actor = 'ADMIN', gatewayTxId = null) {
    const cleanId = (orderId || '').trim();
    const order = db.prepare(`SELECT * FROM payment_orders WHERE order_id = ?`).get(cleanId);
    if (!order) return { success: false, message: 'Transaksi tidak ditemukan.' };
    if (order.status === 'PAID') {
      return { success: true, already_paid: true, message: 'Transaksi sudah diverifikasi sebelumnya.', ...this.getPaymentOrderStatus(cleanId) };
    }
    if (order.status === 'REFUNDED' || order.status === 'REJECTED') {
      return { success: false, message: `Transaksi berstatus ${order.status} tidak dapat disetujui.` };
    }

    const plan = resolvePlanConfig(order.plan_type);
    const prevStatus = order.status;
    db.prepare(`
      UPDATE payment_orders
      SET status = 'PAID', paid_at = CURRENT_TIMESTAMP, verified_by = ?, gateway_transaction_id = COALESCE(?, gateway_transaction_id)
      WHERE order_id = ?
    `).run(actor, gatewayTxId, cleanId);

    this.logPaymentStatus(cleanId, prevStatus, 'PAID', actor, `VIP ${plan.name} diaktifkan`);
    this.activateVipForDevice(order.device_id, plan, cleanId);

    return {
      success: true,
      message: `Pembayaran ${cleanId} terverifikasi. VIP ${plan.name} aktif.`,
      ...this.getPaymentOrderStatus(cleanId)
    };
  }

  rejectPaymentOrder(orderId, reason, actor = 'ADMIN') {
    const cleanId = String(orderId || '').trim();
    const order = db.prepare('SELECT * FROM payment_orders WHERE order_id = ?').get(cleanId);
    if (!order) return { success: false, message: 'Transaksi tidak ditemukan.' };
    if (order.status === 'PAID') {
      return { success: false, message: 'Transaksi yang sudah PAID tidak bisa ditolak; gunakan Refund jika perlu.' };
    }
    const cleanReason = String(reason || 'Bukti transfer atau nominal tidak sesuai.').trim();
    const prevStatus = order.status;
    db.prepare(`
      UPDATE payment_orders SET status = 'REJECTED', rejection_reason = ?, verified_by = ? WHERE order_id = ?
    `).run(cleanReason, actor, cleanId);
    this.logPaymentStatus(cleanId, prevStatus, 'REJECTED', actor, cleanReason);
    return { success: true, order_id: cleanId, status: 'REJECTED', message: 'Transaksi ditolak.' };
  }

  refundPaymentOrder(orderId, reason, actor = 'ADMIN') {
    const cleanId = String(orderId || '').trim();
    const order = db.prepare('SELECT * FROM payment_orders WHERE order_id = ?').get(cleanId);
    if (!order) return { success: false, message: 'Transaksi tidak ditemukan.' };
    if (order.status !== 'PAID') {
      return { success: false, message: 'Hanya transaksi PAID yang dapat di-refund.' };
    }
    const cleanReason = String(reason || 'Dana dikembalikan oleh admin.').trim();
    db.prepare(`
      UPDATE payment_orders SET status = 'REFUNDED', rejection_reason = ?, verified_by = ? WHERE order_id = ?
    `).run(cleanReason, actor, cleanId);
    db.prepare(`
      UPDATE premium_devices SET status = 'REVOKED', is_premium = 0 WHERE device_id = ? AND license_code = ?
    `).run(order.device_id, cleanId);
    this.logPaymentStatus(cleanId, 'PAID', 'REFUNDED', actor, cleanReason);
    return { success: true, order_id: cleanId, status: 'REFUNDED', message: 'Transaksi direfund dan VIP dicabut.' };
  }

  processGatewayWebhook({ orderId, transactionStatus, statusCode, grossAmount, signatureKey, transactionId }) {
    const serverKey = process.env.MIDTRANS_SERVER_KEY || '';
    if (!serverKey) {
      return { success: false, statusCode: 503, message: 'Payment gateway webhook belum dikonfigurasi pada server.' };
    }
    if (!orderId || !signatureKey) {
      return { success: false, statusCode: 400, message: 'order_id dan signature_key wajib ada.' };
    }

    const raw = `${orderId}${statusCode || ''}${grossAmount || ''}${serverKey}`;
    const expectedHex = crypto.createHash('sha512').update(raw).digest('hex');
    const sigBuf = Buffer.from(String(signatureKey).toLowerCase(), 'utf8');
    const expBuf = Buffer.from(expectedHex.toLowerCase(), 'utf8');
    if (sigBuf.length !== expBuf.length || !crypto.timingSafeEqual(sigBuf, expBuf)) {
      return { success: false, statusCode: 403, message: 'Invalid webhook signature.' };
    }

    const order = db.prepare('SELECT * FROM payment_orders WHERE order_id = ?').get(orderId);
    if (!order) {
      return { success: false, statusCode: 404, message: 'Transaksi tidak ditemukan.' };
    }

    const numGross = Number(grossAmount);
    if (!Number.isFinite(numGross) || Math.round(numGross) !== Number(order.amount)) {
      return { success: false, statusCode: 400, message: 'Nominal webhook tidak sesuai dengan tagihan transaksi.' };
    }

    const eventKey = `${orderId}:${transactionStatus}:${transactionId || ''}`;
    const alreadyProcessed = db.prepare('SELECT 1 FROM gateway_webhook_events WHERE event_key = ?').get(eventKey);
    if (alreadyProcessed) {
      return { success: true, idempotent: true, status: order.status };
    }

    db.prepare(`
      INSERT INTO gateway_webhook_events (event_key, order_id, gateway_status) VALUES (?, ?, ?)
    `).run(eventKey, orderId, String(transactionStatus || ''));

    if (['settlement', 'capture', 'PAID'].includes(transactionStatus)) {
      return this.confirmPaymentOrder(orderId, 'GATEWAY_WEBHOOK', transactionId || null);
    }
    if (transactionStatus === 'expire') {
      db.prepare("UPDATE payment_orders SET status = 'EXPIRED' WHERE order_id = ? AND status != 'PAID'").run(orderId);
      this.logPaymentStatus(orderId, order.status, 'EXPIRED', 'GATEWAY_WEBHOOK', 'Kedaluwarsa dari gateway');
      return { success: true, status: 'EXPIRED' };
    }
    if (['deny', 'cancel'].includes(transactionStatus)) {
      db.prepare("UPDATE payment_orders SET status = 'REJECTED' WHERE order_id = ? AND status != 'PAID'").run(orderId);
      this.logPaymentStatus(orderId, order.status, 'REJECTED', 'GATEWAY_WEBHOOK', `Status gateway: ${transactionStatus}`);
      return { success: true, status: 'REJECTED' };
    }

    return { success: true, status: order.status };
  }

  getPaymentProofFile(proofId) {
    const row = db.prepare('SELECT * FROM payment_proofs WHERE id = ?').get(Number(proofId));
    if (!row || !row.file_path || !fs.existsSync(row.file_path)) return null;
    return row;
  }

  listPaymentOrders(limit = 50) {
    const orders = db.prepare(`
      SELECT order_id, device_id, plan_type, method, amount, va_number, status, expires_at, paid_at, verified_by, rejection_reason, proof_attempts, created_at
      FROM payment_orders
      ORDER BY created_at DESC
      LIMIT ?
    `).all(limit);

    const getProofs = db.prepare(`
      SELECT id, claimed_amount, sender_name, reference_note, file_path, mime_type, created_at
      FROM payment_proofs WHERE order_id = ? ORDER BY created_at DESC
    `);

    return orders.map(o => ({
      ...o,
      proofs: getProofs.all(o.order_id).map(p => ({
        id: p.id,
        claimed_amount: p.claimed_amount,
        sender_name: p.sender_name,
        reference_note: p.reference_note,
        has_file: Boolean(p.file_path),
        created_at: p.created_at
      }))
    }));
  }

  listUserTransactions(deviceId, limit = 20) {
    const cleanDeviceId = String(deviceId || '').trim();
    if (!cleanDeviceId) return [];
    return db.prepare(`
      SELECT order_id, plan_type, method, amount, status, rejection_reason, expires_at, paid_at, created_at
      FROM payment_orders
      WHERE device_id = ?
      ORDER BY created_at DESC
      LIMIT ?
    `).all(cleanDeviceId, limit);
  }
}

function formatSecondsAgo(sec) {
  if (sec < 10) return 'Baru saja';
  if (sec < 60) return `${sec} detik lalu`;
  const min = Math.floor(sec / 60);
  if (min < 60) return `${min} menit lalu`;
  const hr = Math.floor(min / 60);
  return `${hr} jam lalu`;
}

module.exports = new AnalyticsService();
