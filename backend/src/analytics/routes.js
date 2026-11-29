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
// 4. CLIENT PREMIUM APIS (Publik untuk App)
// ==========================================

// Info Pembayaran BCA & Paket Seumur Hidup
router.get('/api/premium/info', (req, res) => {
  res.json({
    bank: 'BCA',
    account_number: '0462086910',
    account_name: 'Sri Busono Wati',
    price: 10000,
    price_formatted: 'Rp 10.000',
    admin_wa: '088216166515',
    admin_wa_link: 'https://wa.me/6288216166515',
    package_name: 'CinemaHub VIP Seumur Hidup',
    package_type: 'LIFETIME'
  });
});

// Cek status keaktifan Premium perangkat
router.post('/api/premium/verify', (req, res) => {
  const { device_id } = req.body || {};
  if (!device_id) {
    return res.status(400).json({ is_premium: false, message: 'device_id wajib disertakan.' });
  }
  const result = analyticsService.checkDevicePremium(device_id);
  res.json(result);
});

// Redeem / Klaim kode voucher lisensi
router.post('/api/premium/redeem', (req, res) => {
  const { code, device_id } = req.body || {};
  if (!code || !device_id) {
    return res.status(400).json({ success: false, message: 'Kode voucher dan Device ID wajib diisi.' });
  }
  const result = analyticsService.redeemLicense(code, device_id);
  if (!result.success) {
    return res.status(400).json(result);
  }
  res.json(result);
});

// ==========================================
// 5. DEVELOPER PREMIUM MANAGEMENT (Terproteksi)
// ==========================================

router.get('/api/developer/premium/licenses', requireDeveloperAuth, (req, res) => {
  const list = analyticsService.listLicenses();
  res.json(list);
});

router.post('/api/developer/premium/licenses/generate', requireDeveloperAuth, (req, res) => {
  const { custom_code, notes } = req.body || {};
  try {
    const result = analyticsService.createLicense(custom_code, notes);
    res.json(result);
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

router.post('/api/developer/premium/licenses/revoke', requireDeveloperAuth, (req, res) => {
  const { code } = req.body || {};
  if (!code) return res.status(400).json({ success: false, message: 'Kode lisensi diperlukan.' });
  const result = analyticsService.revokeLicense(code);
  res.json(result);
});

router.get('/api/developer/premium/devices', requireDeveloperAuth, (req, res) => {
  const list = analyticsService.listPremiumDevices();
  res.json(list);
});

router.post('/api/developer/premium/devices/activate', requireDeveloperAuth, (req, res) => {
  const { device_id, notes } = req.body || {};
  if (!device_id) return res.status(400).json({ success: false, message: 'Device ID diperlukan.' });
  const result = analyticsService.activateDeviceManually(device_id, notes);
  res.json(result);
});

router.post('/api/developer/premium/devices/revoke', requireDeveloperAuth, (req, res) => {
  const { device_id } = req.body || {};
  if (!device_id) return res.status(400).json({ success: false, message: 'Device ID diperlukan.' });
  const result = analyticsService.revokeDevice(device_id);
  res.json(result);
});

// ==========================================
// 6. WEB PAGES DEVELOPER DASHBOARD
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
