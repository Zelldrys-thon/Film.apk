const assert = require('assert');
const analyticsService = require('../src/analytics/service');
const { db } = require('../src/analytics/db');
const { authenticateDeveloper, isValidToken } = require('../src/analytics/auth');

function runTests() {
  console.log('--- STARTING ANALYTICS & DASHBOARD TESTS ---');

  // Bersihkan database untuk pengujian
  db.exec('DELETE FROM analytics_events; DELETE FROM analytics_users; DELETE FROM analytics_sessions; DELETE FROM analytics_crashes;');

  // TEST 1: Initial Empty Overview
  const emptyOverview = analyticsService.getOverview(30, 'all');
  assert.strictEqual(emptyOverview.totalUsers, 0, 'Total users should initially be 0');
  assert.strictEqual(emptyOverview.onlineUsers, 0, 'Online users should initially be 0');
  assert.strictEqual(emptyOverview.newUsers, 0, 'New users should initially be 0');
  assert.strictEqual(emptyOverview.dau, 0, 'DAU should initially be 0');
  assert.strictEqual(emptyOverview.totalSessions, 0, 'Total sessions should initially be 0');
  assert.strictEqual(emptyOverview.totalCrashes, 0, 'Total crashes should initially be 0');
  assert.strictEqual(emptyOverview.crashRate, '0.00%', 'Crash rate should be 0.00%');
  console.log('✓ TEST 1 PASSED: Initial Empty Overview');

  // TEST 2: Ingest Multi-User Telemetry with v1.0.6 and real-time active states
  const now = Date.now();
  const oneDayMs = 24 * 60 * 60 * 1000;

  const mockEvents = [
    // User 1: Online now watching film (v1.0.6)
    {
      anonymousId: 'anon-user-001',
      eventType: 'movie_play',
      sessionId: 'sess-1-1',
      appVersion: '1.0.6',
      appVersionCode: 6,
      timestamp: now - 3000,
      metadata: { movie_title: 'Dune: Part Two', activity_state: 'Sedang Menonton: Dune: Part Two' }
    },
    // User 2: Online now logged in (v1.0.6)
    {
      anonymousId: 'anon-user-002',
      eventType: 'user_login',
      sessionId: 'sess-2-1',
      appVersion: '1.0.6',
      appVersionCode: 6,
      timestamp: now - 10000,
      metadata: { login_method: 'Google Sign-In', activity_state: 'Login via Google Sign-In' }
    },
    // User 3: Active 3 days ago (v1.0.5)
    {
      anonymousId: 'anon-user-003',
      eventType: 'session_start',
      sessionId: 'sess-3-1',
      appVersion: '1.0.5',
      appVersionCode: 5,
      timestamp: now - (3 * oneDayMs),
      metadata: { activity_state: 'Membuka Aplikasi' }
    },
    // User 1: 1 crash event
    {
      anonymousId: 'anon-user-001',
      eventType: 'crash',
      appVersion: '1.0.6',
      appVersionCode: 6,
      timestamp: now - 1000,
      errorDetails: {
        exceptionType: 'NullPointerException',
        message: 'Test crash',
        stackTrace: 'at com.cinemahub.test'
      }
    }
  ];

  const ingestRes = analyticsService.recordEventsBatch(mockEvents);
  assert.strictEqual(ingestRes.count, mockEvents.length, 'All mock events should be recorded');
  console.log(`✓ TEST 2 PASSED: Telemetry Ingested (${ingestRes.count} events)`);

  // TEST 3: Real-Time Online Users Detection
  const onlineUsers = analyticsService.getOnlineUsers('1.0.6+');
  assert.strictEqual(onlineUsers.length, 2, 'Should detect 2 users online (User 1 and User 2)');
  assert.ok(onlineUsers.some(u => u.activity.includes('Crash') || u.activity.includes('Dune')), 'Should show user activity');
  assert.ok(onlineUsers.some(u => u.activity.includes('Google')), 'Should show login activity');
  console.log('✓ TEST 3 PASSED: Real-time Online Users Detection & Activity Tracking');

  // TEST 4: Overview with Scope 1.0.6+
  const overview106 = analyticsService.getOverview(30, '1.0.6+');
  assert.strictEqual(overview106.totalUsers, 2, 'Total users in scope 1.0.6+ should be 2');
  assert.strictEqual(overview106.onlineUsers, 2, 'Online users should be 2');
  assert.strictEqual(overview106.dau, 2, 'DAU today should be 2');

  // Overview with Scope all
  const overviewAll = analyticsService.getOverview(30, 'all');
  assert.strictEqual(overviewAll.totalUsers, 3, 'Total users in scope all should be 3');
  console.log('✓ TEST 4 PASSED: Overview with Scope Filtering (1.0.6+ vs All)');

  // TEST 5: Time Series Charts Data
  for (const days of [7, 30, 90, 365]) {
    const series = analyticsService.getTimeSeries(days, '1.0.6+');
    assert.strictEqual(series.labels.length, days, `Labels length should equal ${days}`);
    assert.strictEqual(series.dauData.length, days, `DAU series length should equal ${days}`);
  }
  console.log('✓ TEST 5 PASSED: Time Series Chart Data for 7, 30, 90, 365 Days');

  // TEST 6: Developer Authentication & Security
  const mockReq = { headers: {}, socket: { remoteAddress: '127.0.0.1' } };
  const failAuth = authenticateDeveloper(mockReq, 'wrong-password-123');
  assert.strictEqual(failAuth.success, false);
  const passAuth = authenticateDeveloper(mockReq, 'cinemahub-dev-2026');
  assert.strictEqual(passAuth.success, true);
  assert.strictEqual(isValidToken(passAuth.token), true);
  console.log('✓ TEST 6 PASSED: Developer Authentication & Token Verification');

  // Reset database untuk penggunaan aktual
  db.exec('DELETE FROM analytics_events; DELETE FROM analytics_users; DELETE FROM analytics_sessions; DELETE FROM analytics_crashes;');
  console.log('✓ Database reset to clean state');

  console.log('\n=========================================');
  console.log('🎉 ALL TESTS PASSED SUCCESSFULLY! 🎉');
  console.log('=========================================\n');
}

runTests();
