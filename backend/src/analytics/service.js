const { db } = require('./db');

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

    // 8. Current App Version
    const latestVersionRow = db.prepare(`SELECT current_version FROM analytics_users WHERE 1=1 ${versionClause} ORDER BY last_seen_timestamp DESC LIMIT 1`).get();
    const currentAppVersion = latestVersionRow ? latestVersionRow.current_version : '1.0.6';

    return {
      onlineUsers,
      onlineList,
      totalUsers,
      newUsers,
      dau,
      wau,
      mau,
      totalSessions,
      totalCrashes,
      crashRate: `${crashRate}%`,
      currentAppVersion,
      scope
    };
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
  // SISTEM LISENSI & VOUCHER PREMIUM SEUMUR HIDUP
  // ==========================================

  createLicense(customCode, notes) {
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

    db.prepare(`
      INSERT INTO premium_licenses (code, status, notes)
      VALUES (?, 'ACTIVE', ?)
    `).run(code, notes || 'Lisensi Seumur Hidup');

    return { success: true, code, notes: notes || 'Lisensi Seumur Hidup' };
  }

  listLicenses() {
    return db.prepare(`
      SELECT code, status, created_at, redeemed_by_device, redeemed_at, notes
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

    if (license.status === 'REDEEMED') {
      if (license.redeemed_by_device === cleanDeviceId) {
        return {
          success: true,
          message: 'Perangkat ini telah mengaktifkan kode lisensi ini sebelumnya.',
          is_premium: true,
          status: 'ACTIVE'
        };
      }
      return { success: false, message: 'Kode voucher ini sudah digunakan oleh perangkat lain.' };
    }

    if (license.status !== 'ACTIVE') {
      return { success: false, message: `Kode voucher tidak dapat digunakan (Status: ${license.status}).` };
    }

    // Tandai lisensi sebagai REDEEMED
    db.prepare(`
      UPDATE premium_licenses
      SET status = 'REDEEMED', redeemed_by_device = ?, redeemed_at = CURRENT_TIMESTAMP
      WHERE code = ?
    `).run(cleanDeviceId, cleanCode);

    // Aktifkan perangkat di premium_devices
    db.prepare(`
      INSERT INTO premium_devices (device_id, is_premium, license_code, expires_at, status)
      VALUES (?, 1, ?, 0, 'ACTIVE')
      ON CONFLICT(device_id) DO UPDATE SET
        is_premium = 1,
        license_code = excluded.license_code,
        status = 'ACTIVE',
        activated_at = CURRENT_TIMESTAMP
    `).run(cleanDeviceId, cleanCode);

    return {
      success: true,
      message: 'Selamat! Kode lisensi berhasil diaktivasi. Akun Anda kini Premium Seumur Hidup.',
      is_premium: true,
      license_code: cleanCode
    };
  }

  checkDevicePremium(deviceId) {
    const cleanDeviceId = (deviceId || '').trim();
    if (!cleanDeviceId) return { is_premium: false };

    const device = db.prepare(`
      SELECT * FROM premium_devices WHERE device_id = ? AND status = 'ACTIVE'
    `).get(cleanDeviceId);

    if (device && device.is_premium === 1) {
      return {
        is_premium: true,
        license_code: device.license_code,
        activated_at: device.activated_at,
        expires_at: device.expires_at, // 0 = seumur hidup
        status: device.status
      };
    }

    return { is_premium: false };
  }

  activateDeviceManually(deviceId, notes) {
    const cleanDeviceId = (deviceId || '').trim();
    if (!cleanDeviceId) return { success: false, message: 'Device ID tidak valid.' };

    db.prepare(`
      INSERT INTO premium_devices (device_id, is_premium, license_code, expires_at, status)
      VALUES (?, 1, 'MANUAL-ADMIN', 0, 'ACTIVE')
      ON CONFLICT(device_id) DO UPDATE SET
        is_premium = 1,
        status = 'ACTIVE',
        activated_at = CURRENT_TIMESTAMP
    `).run(cleanDeviceId);

    return { success: true, message: `Device ${cleanDeviceId} berhasil diaktifkan sebagai Premium Seumur Hidup.` };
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
      SELECT device_id, is_premium, license_code, activated_at, expires_at, status
      FROM premium_devices
      ORDER BY activated_at DESC
    `).all();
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
