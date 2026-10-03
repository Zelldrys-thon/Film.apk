const express = require('express');
const path = require('path');
const analyticsService = require('./service');
const { authenticateDeveloper, requireDeveloperAuth } = require('./auth');

const router = express.Router();

// ==========================================
// 1. INGESTION TELEMETRY (Client -> Server)
// ==========================================
// Endpoint ini publik untuk aplikasi merekam event anonim tanpa kredensial rahasia.
router.post('/api/analytics/events', (req, res) => {
  try {
    const body = req.body;
    const events = Array.isArray(body) ? body : (body.events || [body]);

    console.log(`[Analytics Telemetry] Menerima ${events?.length || 0} event dari client: ${req.ip}`);

    if (!events || events.length === 0) {
      return res.status(400).json({ success: false, message: 'Tidak ada event yang dikirim.' });
    }

    // Validasi & rekam batch
    const result = analyticsService.recordEventsBatch(events);
    return res.json({ success: true, recordedCount: result.count });
  } catch (err) {
    console.error('[Analytics Ingest Error]', err);
    return res.status(500).json({ success: false, message: 'Gagal memproses analitik.' });
  }
});

// ==========================================
// 2. DEVELOPER AUTHENTICATION
// ==========================================
router.post('/api/developer/login', (req, res) => {
  const { password } = req.body || {};
  const authResult = authenticateDeveloper(req, password);

  if (!authResult.success) {
    return res.status(401).json({ success: false, error: authResult.error });
  }

  return res.json({ success: true, token: authResult.token });
});

// ==========================================
// 3. DEVELOPER DASHBOARD METRICS (TERPROTEKSI)
// ==========================================
router.get('/api/developer/overview', requireDeveloperAuth, (req, res) => {
  const range = parseInt(req.query.range, 10) || 30;
  const scope = req.query.scope || '1.0.6+';
  const overview = analyticsService.getOverview(range, scope);
  res.json(overview);
});

router.get('/api/developer/charts', requireDeveloperAuth, (req, res) => {
  const range = parseInt(req.query.range, 10) || 30;
  const scope = req.query.scope || '1.0.6+';
  const data = analyticsService.getTimeSeries(range, scope);
  res.json(data);
});

router.get('/api/developer/versions', requireDeveloperAuth, (req, res) => {
  const versions = analyticsService.getVersionDistribution();
  res.json(versions);
});

router.get('/api/developer/retention', requireDeveloperAuth, (req, res) => {
  const scope = req.query.scope || '1.0.6+';
  const retention = analyticsService.getRetentionMatrix(scope);
  res.json(retention);
});

router.get('/api/developer/crashes', requireDeveloperAuth, (req, res) => {
  const crashes = analyticsService.getRecentCrashes(50);
  res.json(crashes);
});

// ==========================================
// 4. WEB PAGES DEVELOPER DASHBOARD
// ==========================================
router.get('/developer/login', (req, res) => {
  res.sendFile(path.join(__dirname, 'public/login.html'));
});

router.get('/developer', requireDeveloperAuth, (req, res) => {
  res.sendFile(path.join(__dirname, 'public/dashboard.html'));
});

router.get('/developer/dashboard', requireDeveloperAuth, (req, res) => {
  res.redirect('/developer');
});

module.exports = router;
