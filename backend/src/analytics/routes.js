const crypto = require('crypto');
const express = require('express');
const path = require('path');
const analyticsService = require('./service');
const { authenticateDeveloper, requireDeveloperAuth, changeDeveloperPassword } = require('./auth');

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

router.post('/api/developer/change-password', requireDeveloperAuth, (req, res) => {
  const { current_password, new_password } = req.body || {};
  const result = changeDeveloperPassword(current_password, new_password);
  if (!result.success) {
    return res.status(400).json(result);
  }
  return res.json(result);
});

// Mode Konten (Edit Data Manual untuk kebutuhan konten/demo tanpa mengubah data asli)
router.get('/api/developer/content-mode', requireDeveloperAuth, (req, res) => {
  res.json({ success: true, config: analyticsService.getContentOverride() });
});

router.post('/api/developer/content-mode', requireDeveloperAuth, (req, res) => {
  const updated = analyticsService.saveContentOverride(req.body || {});
  res.json({ success: true, config: updated, message: 'Pengaturan Mode Konten berhasil disimpan.' });
});

router.post('/api/developer/content-mode/reset', requireDeveloperAuth, (req, res) => {
  const reset = analyticsService.resetContentOverride();
  res.json({ success: true, config: reset, message: 'Dashboard dikembalikan ke data asli.' });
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

// Info Pembayaran BCA, QRIS & Paket VIP Dinamis dari Backend
router.get('/api/premium/info', (req, res) => {
  res.json(analyticsService.getPaymentConfig());
});

router.get('/api/premium/packages', (req, res) => {
  res.json({
    success: true,
    packages: analyticsService.getVipPlans(false)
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

// Buat transaksi pembayaran VIP (nominal dihitung backend dari tabel vip_packages)
router.post('/api/premium/checkout', (req, res) => {
  const { device_id, user_id, plan_type, method } = req.body || {};
  const result = analyticsService.createPaymentOrder({
    deviceId: user_id || device_id,
    planType: plan_type || 'VIP_30',
    method: method || 'BCA_TRANSFER'
  });
  if (!result.success) {
    return res.status(400).json(result);
  }
  res.json(result);
});

// Daftar riwayat transaksi milik pengguna
router.get('/api/premium/orders', (req, res) => {
  const deviceId = req.query.device_id || req.query.user_id || '';
  if (!deviceId) {
    return res.status(400).json({ success: false, message: 'device_id wajib disertakan.' });
  }
  res.json({ success: true, orders: analyticsService.listUserTransactions(deviceId) });
});

// Polling status pembayaran order (cek kepemilikan jika device_id dikirim)
router.get('/api/premium/orders/:orderId/status', (req, res) => {
  const requesterId = req.query.device_id || req.query.user_id || null;
  const result = analyticsService.getPaymentOrderStatus(req.params.orderId, requesterId);
  if (!result.success) {
    return res.status(result.statusCode || 404).json(result);
  }
  res.json(result);
});

// Kirim bukti pembayaran manual (BCA Transfer / QRIS Statis) -> status WAITING_VERIFICATION
router.post('/api/premium/orders/:orderId/proof', (req, res) => {
  const { device_id, user_id, claimed_amount, sender_name, reference_note, file_base64, mime_type } = req.body || {};
  const result = analyticsService.submitPaymentProof({
    orderId: req.params.orderId,
    deviceId: user_id || device_id,
    claimedAmount: claimed_amount,
    senderName: sender_name,
    referenceNote: reference_note,
    fileBase64: file_base64,
    mimeType: mime_type
  });
  if (!result.success) {
    return res.status(result.statusCode || 400).json(result);
  }
  res.json(result);
});

// Webhook notifikasi otomatis dari Payment Gateway (Midtrans) dengan validasi signature + nominal + idempotency
router.post('/api/premium/webhook', (req, res) => {
  const { order_id, transaction_status, status_code, gross_amount, signature_key, transaction_id } = req.body || {};
  const result = analyticsService.processGatewayWebhook({
    orderId: order_id,
    transactionStatus: transaction_status,
    statusCode: status_code,
    grossAmount: gross_amount,
    signatureKey: signature_key,
    transactionId: transaction_id
  });
  if (!result.success) {
    return res.status(result.statusCode || 400).json(result);
  }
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
  const { custom_code, notes, plan_type } = req.body || {};
  try {
    const result = analyticsService.createLicense(custom_code, notes, plan_type || 'LIFETIME');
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
  const { device_id, notes, plan_type } = req.body || {};
  if (!device_id) return res.status(400).json({ success: false, message: 'Device ID diperlukan.' });
  const result = analyticsService.activateDeviceManually(device_id, notes, plan_type || 'LIFETIME');
  res.json(result);
});

router.post('/api/developer/premium/devices/revoke', requireDeveloperAuth, (req, res) => {
  const { device_id } = req.body || {};
  if (!device_id) return res.status(400).json({ success: false, message: 'Device ID diperlukan.' });
  const result = analyticsService.revokeDevice(device_id);
  res.json(result);
});

router.get('/api/developer/premium/packages', requireDeveloperAuth, (req, res) => {
  res.json({ success: true, packages: analyticsService.getVipPlans(true) });
});

router.post('/api/developer/premium/packages', requireDeveloperAuth, (req, res) => {
  const result = analyticsService.upsertVipPackage(req.body || {});
  if (!result.success) return res.status(400).json(result);
  res.json(result);
});

router.get('/api/developer/premium/orders', requireDeveloperAuth, (req, res) => {
  res.json(analyticsService.listPaymentOrders());
});

router.post('/api/developer/premium/orders/:orderId/confirm', requireDeveloperAuth, (req, res) => {
  const result = analyticsService.confirmPaymentOrder(req.params.orderId, 'ADMIN_DASHBOARD');
  if (!result.success) return res.status(400).json(result);
  res.json(result);
});

router.post('/api/developer/premium/orders/:orderId/reject', requireDeveloperAuth, (req, res) => {
  const { reason } = req.body || {};
  const result = analyticsService.rejectPaymentOrder(req.params.orderId, reason, 'ADMIN_DASHBOARD');
  if (!result.success) return res.status(400).json(result);
  res.json(result);
});

router.post('/api/developer/premium/orders/:orderId/refund', requireDeveloperAuth, (req, res) => {
  const { reason } = req.body || {};
  const result = analyticsService.refundPaymentOrder(req.params.orderId, reason, 'ADMIN_DASHBOARD');
  if (!result.success) return res.status(400).json(result);
  res.json(result);
});

router.get('/api/developer/premium/proofs/:proofId', requireDeveloperAuth, (req, res) => {
  const proof = analyticsService.getPaymentProofFile(req.params.proofId);
  if (!proof) return res.status(404).json({ success: false, message: 'Bukti pembayaran tidak ditemukan.' });
  res.sendFile(proof.file_path);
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
