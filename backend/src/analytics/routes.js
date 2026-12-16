const crypto = require('crypto');
const express = require('express');
const path = require('path');
const analyticsService = require('./service');
const neonVouchers = require('./neonVoucherStore');
const neonPayments = require('./neonPaymentStore');
const neonCommunity = require('./neonCommunityStore');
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

router.get('/api/developer/visitors-downloads', requireDeveloperAuth, (req, res) => {
  const scope = req.query.scope || '1.0.6+';
  res.json(analyticsService.getVisitorsAndDownloads(scope));
});

// ==========================================
// 4. CLIENT PREMIUM APIS (Publik untuk App)
// ==========================================

// Info Pembayaran BCA, QRIS & Paket VIP Dinamis dari Backend
router.get('/api/premium/info', (req, res) => {
  res.json({ ...analyticsService.getPaymentConfig(), qris_mode: 'STATIC_MANUAL', qris_dynamic_enabled: false });
});

router.get('/api/premium/packages', (req, res) => {
  res.json({
    success: true,
    packages: analyticsService.getVipPlans(false)
  });
});

// Readiness verifies that the shared storage is reachable; no customer data is returned.
router.get('/api/premium/storage-health', async (req, res) => {
  try { await neonVouchers.health(); await neonPayments.health(); res.json({ success: true }); }
  catch (_) { res.status(503).json({ success: false }); }
});

// Cek status keaktifan Premium perangkat
router.post('/api/premium/verify', async (req, res) => {
  const { device_id } = req.body || {};
  if (!device_id) {
    return res.status(400).json({ is_premium: false, message: 'device_id wajib disertakan.' });
  }
  try {
    const vip = await neonVouchers.status(device_id);
    if (vip) return res.json(vip);
    const legacy = analyticsService.checkDevicePremium(device_id);
    if (legacy.is_premium || legacy.expired) return res.json(legacy);
    // The old server used ephemeral storage; absence cannot prove an existing VIP is invalid.
    res.status(503).json({ message: 'Status VIP belum tersedia; coba kembali nanti.' });
  } catch (_) { res.status(503).json({ message: 'Server VIP tidak tersedia.' }); }
});

// Buat transaksi pembayaran VIP (nominal dihitung backend dari tabel vip_packages)
router.post('/api/premium/checkout', async (req, res) => {
  const { device_id, user_id, plan_type, method } = req.body || {};
  const plan = analyticsService.getVipPlans(false).find(p => p.id === String(plan_type || 'VIP_30').toUpperCase());
  if (!plan) return res.status(400).json({ success: false, message: 'Paket VIP tidak tersedia.' });
  try { const result = await neonPayments.create(user_id || device_id, plan, method || 'BCA_TRANSFER'); res.status(result.success ? 200 : 400).json(result); }
  catch (_) { res.status(503).json({ success: false, message: 'Server pembayaran belum tersedia.' }); }
});

// Daftar riwayat transaksi milik pengguna
router.get('/api/premium/orders', async (req, res) => {
  const deviceId = req.query.device_id || req.query.user_id || '';
  if (!deviceId) {
    return res.status(400).json({ success: false, message: 'device_id wajib disertakan.' });
  }
  try { res.json({ success: true, orders: await neonPayments.list(deviceId) }); }
  catch (_) { res.status(503).json({ success: false, message: 'Server pembayaran belum tersedia.' }); }
});

// Polling status pembayaran order (cek kepemilikan jika device_id dikirim)
router.get('/api/premium/orders/:orderId/status', async (req, res) => {
  const requesterId = req.query.device_id || req.query.user_id || null;
  try { const result = await neonPayments.getStatus(req.params.orderId, requesterId); res.status(result.success ? 200 : 404).json(result); }
  catch (_) { res.status(503).json({ success: false, message: 'Server pembayaran belum tersedia.' }); }
});

// Kirim bukti pembayaran manual (BCA Transfer / QRIS Statis) -> status WAITING_VERIFICATION
router.post('/api/premium/orders/:orderId/proof', async (req, res) => {
  try { const result = await neonPayments.submitProof(req.params.orderId, req.body || {}); res.status(result.success ? 200 : 400).json(result); }
  catch (_) { res.status(503).json({ success: false, message: 'Server pembayaran belum tersedia.' }); }
});

// Webhook notifikasi otomatis dari Payment Gateway (Midtrans) dengan validasi signature + nominal + idempotency
router.post('/api/premium/webhook', (req, res) => {
  res.status(409).json({ success: false, message: 'Pembayaran saat ini diverifikasi manual oleh admin.' });
});

// Redeem / Klaim kode voucher lisensi
router.post('/api/premium/redeem', async (req, res) => {
  const { code, device_id } = req.body || {};
  if (!code || !device_id) {
    return res.status(400).json({ success: false, message: 'Kode voucher dan Device ID wajib diisi.' });
  }
  try {
    const result = await neonVouchers.redeem(code, device_id);
    res.status(result.success ? 200 : 400).json(result);
  } catch (_) { res.status(503).json({ success: false, message: 'Server voucher belum tersedia.' }); }
});

// ==========================================
// 5. DEVELOPER PREMIUM MANAGEMENT (Terproteksi)
// ==========================================

router.get('/api/developer/premium/licenses', requireDeveloperAuth, async (req, res) => {
  try { res.json(await neonVouchers.list()); }
  catch (_) { res.status(503).json({ success: false, message: 'Server voucher belum tersedia.' }); }
});

router.post('/api/developer/premium/licenses/generate', requireDeveloperAuth, async (req, res) => {
  const { custom_code, notes, plan_type } = req.body || {};
  try {
    const plan = analyticsService.getVipPlans(true).find(p => p.id === String(plan_type || 'LIFETIME').toUpperCase() && p.status === 'ACTIVE');
    if (!plan) return res.status(400).json({ success: false, message: 'Paket tidak tersedia.' });
    const result = await neonVouchers.create(plan);
    res.json(result);
  } catch (err) {
    res.status(503).json({ success: false, message: 'Server voucher belum tersedia.' });
  }
});

router.post('/api/developer/premium/licenses/revoke', requireDeveloperAuth, async (req, res) => {
  const { code } = req.body || {};
  if (!code) return res.status(400).json({ success: false, message: 'Kode lisensi diperlukan.' });
  try { const result = await neonVouchers.revoke(code); res.status(result.success ? 200 : 400).json(result); }
  catch (_) { res.status(503).json({ success: false, message: 'Server voucher belum tersedia.' }); }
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

router.get('/api/developer/premium/orders', requireDeveloperAuth, async (req, res) => {
  try { res.json(await neonPayments.list()); }
  catch (_) { res.status(503).json({ success: false, message: 'Server pembayaran belum tersedia.' }); }
});

router.post('/api/developer/premium/orders/:orderId/confirm', requireDeveloperAuth, async (req, res) => {
  try { const result = await neonPayments.review(req.params.orderId, true); res.status(result.success ? 200 : 400).json(result); }
  catch (_) { res.status(503).json({ success: false, message: 'Server pembayaran belum tersedia.' }); }
});

router.post('/api/developer/premium/orders/:orderId/reject', requireDeveloperAuth, async (req, res) => {
  const { reason } = req.body || {};
  try { const result = await neonPayments.review(req.params.orderId, false, reason); res.status(result.success ? 200 : 400).json(result); }
  catch (_) { res.status(503).json({ success: false, message: 'Server pembayaran belum tersedia.' }); }
});

router.get('/api/developer/premium/orders/:orderId/proof', requireDeveloperAuth, async (req, res) => {
  try {
    const proof = await neonPayments.proof(req.params.orderId);
    if (!proof || !proof.proof_data) return res.status(404).json({ success: false, message: 'Bukti tidak ditemukan.' });
    res.set('X-Content-Type-Options', 'nosniff').type(proof.proof_mime).send(proof.proof_data);
  } catch (_) { res.status(503).json({ success: false, message: 'Server pembayaran belum tersedia.' }); }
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
// 5B. KOMUNITAS: KOMENTAR, FEED & REQUEST FILM
// ==========================================
router.get('/api/community/reviews', async (req, res) => {
  try {
    const data = await neonCommunity.listMovieReviews(req.query.movie_id, req.query.limit);
    res.json({ success: true, ...data });
  } catch (e) {
    res.status(503).json({ success: false, message: 'Layanan ulasan belum tersedia.' });
  }
});

router.post('/api/community/reviews', async (req, res) => {
  try {
    const result = await neonCommunity.createReview(req.body || {});
    res.status(result.success ? 200 : (result.statusCode || 400)).json(result);
  } catch (e) {
    res.status(503).json({ success: false, message: 'Gagal menyimpan ulasan.' });
  }
});

router.post('/api/community/reviews/:reviewId/like', async (req, res) => {
  try {
    const result = await neonCommunity.toggleReviewLike(req.params.reviewId, req.body?.device_id);
    res.status(result.success ? 200 : 400).json(result);
  } catch (e) {
    res.status(503).json({ success: false, message: 'Gagal memperbarui like.' });
  }
});

router.get('/api/community/feed', async (req, res) => {
  try {
    const reviews = await neonCommunity.listRecentFeed(req.query.limit || 15);
    res.json({ success: true, reviews });
  } catch (e) {
    res.status(503).json({ success: false, message: 'Feed komunitas belum tersedia.' });
  }
});

router.post('/api/community/requests', async (req, res) => {
  try {
    const result = await neonCommunity.createMovieRequest(req.body || {});
    res.status(result.success ? 200 : (result.statusCode || 400)).json(result);
  } catch (e) {
    res.status(503).json({ success: false, message: 'Gagal mengirim request.' });
  }
});

router.get('/api/developer/community/requests', requireDeveloperAuth, async (req, res) => {
  try {
    const requests = await neonCommunity.listRequests(req.query.limit || 60);
    res.json({ success: true, requests });
  } catch (e) {
    res.status(503).json({ success: false, message: 'Daftar request belum tersedia.' });
  }
});

router.post('/api/developer/community/requests/:requestId/resolve', requireDeveloperAuth, async (req, res) => {
  try {
    const result = await neonCommunity.resolveRequest(req.params.requestId, req.body?.status || 'RESOLVED');
    res.status(result.success ? 200 : 400).json(result);
  } catch (e) {
    res.status(503).json({ success: false, message: 'Gagal memperbarui status request.' });
  }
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
