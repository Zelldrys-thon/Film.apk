const assert = require('assert');
const analyticsService = require('../src/analytics/service');
const { db } = require('../src/analytics/db');

console.log('--- STARTING PREMIUM LICENSING TESTS ---');

// 1. Generate License
const l1 = analyticsService.createLicense(null, 'Test Pembeli WA 088216166515');
assert(l1.success === true, 'Harus sukses generate lisensi');
assert(l1.code.startsWith('PREM-'), 'Kode harus diawali PREM-');
console.log('✓ TEST 1 PASSED: Generate Voucher Code:', l1.code);

// 2. Check Device before redeem
const preCheck = analyticsService.checkDevicePremium('test_device_vip_001');
assert(preCheck.is_premium === false, 'Perangkat belum boleh VIP');
console.log('✓ TEST 2 PASSED: Initial Device Status is Free');

// 3. Redeem License
const redeemRes = analyticsService.redeemLicense(l1.code, 'test_device_vip_001');
assert(redeemRes.success === true, 'Redeem harus sukses');
assert(redeemRes.is_premium === true, 'Device harus jadi premium');
console.log('✓ TEST 3 PASSED: Redeem Voucher by Device ID');

// 4. Check Device after redeem
const postCheck = analyticsService.checkDevicePremium('test_device_vip_001');
assert(postCheck.is_premium === true, 'Perangkat harus sudah VIP');
assert(postCheck.license_code === l1.code, 'Kode lisensi harus sesuai');
assert(postCheck.expires_at === 0, 'Masa aktif harus seumur hidup (0)');
console.log('✓ TEST 4 PASSED: Device Confirmed Lifetime VIP');

// 5. Duplicate redeem with same device should succeed gracefully
const reRedeem = analyticsService.redeemLicense(l1.code, 'test_device_vip_001');
assert(reRedeem.success === true, 'Redeem ulang perangkat yang sama harus sukses idempoten');
console.log('✓ TEST 5 PASSED: Idempotent Redeem on Same Device');

// 6. Redeem with different device should fail (anti-sharing)
const stealRedeem = analyticsService.redeemLicense(l1.code, 'other_device_999');
assert(stealRedeem.success === false, 'Redeem di perangkat lain harus ditolak');
console.log('✓ TEST 6 PASSED: Anti-sharing Voucher Protection');

// 7. Manual Direct Activation by Admin
const manualAct = analyticsService.activateDeviceManually('admin_manual_device_777');
assert(manualAct.success === true, 'Aktivasi manual admin harus sukses');
const manualCheck = analyticsService.checkDevicePremium('admin_manual_device_777');
assert(manualCheck.is_premium === true, 'Device manual harus VIP');
console.log('✓ TEST 7 PASSED: Direct Device Activation via Dashboard');

// 8. Multi-plan voucher (1 Bulan & 12 Bulan) sets finite expires_at
const l1m = analyticsService.createLicense(null, 'Test 1 Bulan', '1_MONTH');
assert(l1m.plan_type === '1_MONTH' && l1m.duration_days === 30 && l1m.price === 5000, 'Paket 1 Bulan harus 30 hari Rp 5.000');
const r1m = analyticsService.redeemLicense(l1m.code, 'test_device_vip_1m');
assert(r1m.success === true && r1m.expires_at > Date.now(), 'Redeem 1 Bulan harus punya expires_at di masa depan');
const check1m = analyticsService.checkDevicePremium('test_device_vip_1m');
assert(check1m.is_premium === true && check1m.plan_type === '1_MONTH', 'Device 1 Bulan harus terverifikasi');
console.log('✓ TEST 8 PASSED: Multi-Plan 1 Bulan Voucher & Expiry');

// 9. Content Mode Override (Watchtime, Active Users, Charts) & Reset
const savedOverride = analyticsService.saveContentOverride({
  enabled: true,
  onlineUsers: 145,
  totalUsers: 12500,
  dau: 2100,
  wau: 6400,
  mau: 10900,
  totalWatchtimeHours: 19450
});
assert(savedOverride.enabled === true, 'Mode Konten harus aktif');
const ov = analyticsService.getOverview(30, 'all');
assert(ov.contentMode === true && ov.totalWatchtimeHours === 19450 && ov.dau === 2100, 'Overview harus memakai angka Mode Konten');
const ts = analyticsService.getTimeSeries(7, 'all');
assert(ts.labels.length === 7 && ts.dauData[6] === 2100, 'TimeSeries harus mengikuti angka Mode Konten');
analyticsService.resetContentOverride();
const ovLive = analyticsService.getOverview(30, 'all');
assert(ovLive.contentMode === false, 'Reset harus mengembalikan ke data live');
console.log('✓ TEST 9 PASSED: Dashboard Content Mode Override & Reset');

// 10. Dynamic VIP Packages (VIP_30, VIP_90, VIP_180, VIP_365)
const pkgList = analyticsService.getVipPlans(false);
assert(pkgList.length >= 4, 'Harus memiliki minimal 4 paket VIP aktif');
assert(pkgList.some(p => p.id === 'VIP_30' && p.duration_days === 30), 'Harus ada paket VIP_30');
assert(pkgList.some(p => p.id === 'VIP_365' && p.duration_days === 365), 'Harus ada paket VIP_365');
console.log('✓ TEST 10 PASSED: Dynamic VIP Packages from SQLite');

// 11. Checkout BCA_TRANSFER & QRIS_STATIC + Proof Submission (WAITING_VERIFICATION, NOT PAID)
const txBca = analyticsService.createPaymentOrder({
  deviceId: 'test_pay_user_001',
  planType: 'VIP_30',
  method: 'BCA_TRANSFER'
});
assert(txBca.success === true && txBca.status === 'PENDING' && txBca.amount === 5000, 'Order BCA harus PENDING nominal Rp 5.000');

const wrongOwnerProof = analyticsService.submitPaymentProof({
  orderId: txBca.order_id,
  deviceId: 'other_attacker_user',
  claimedAmount: 5000,
  senderName: 'Attacker'
});
assert(wrongOwnerProof.success === false && wrongOwnerProof.statusCode === 403, 'User lain tidak boleh kirim bukti untuk transaksi ini');

const wrongAmountProof = analyticsService.submitPaymentProof({
  orderId: txBca.order_id,
  deviceId: 'test_pay_user_001',
  claimedAmount: 100,
  senderName: 'Budi'
});
assert(wrongAmountProof.success === false && wrongAmountProof.statusCode === 400, 'Nominal tidak sesuai harus ditolak');

const validProof = analyticsService.submitPaymentProof({
  orderId: txBca.order_id,
  deviceId: 'test_pay_user_001',
  claimedAmount: 5000,
  senderName: 'Budi Santoso',
  referenceNote: 'TRF-12345'
});
assert(validProof.success === true && validProof.status === 'WAITING_VERIFICATION', 'Status setelah kirim bukti harus WAITING_VERIFICATION');
assert(analyticsService.checkDevicePremium('test_pay_user_001').is_premium === false, 'VIP tidak boleh aktif sebelum admin menyetujui');
console.log('✓ TEST 11 PASSED: BCA Proof Submission -> WAITING_VERIFICATION & Ownership/Amount Guard');

// 12. Admin Approval -> PAID + Extension Stacking
const approved = analyticsService.confirmPaymentOrder(txBca.order_id, 'ADMIN_TEST');
assert(approved.success === true && approved.status === 'PAID' && approved.is_premium === true, 'Admin approve harus mengaktifkan VIP');
const firstExpiry = approved.vip_expires_at;

// Beli perpanjangan 90 hari saat VIP masih aktif -> durasi harus ditambahkan dari firstExpiry
const txExt = analyticsService.createPaymentOrder({
  deviceId: 'test_pay_user_001',
  planType: 'VIP_90',
  method: 'QRIS_STATIC'
});
assert(txExt.success === true && txExt.method === 'QRIS_STATIC', 'Order QRIS statis harus terbuat');
const approvedExt = analyticsService.confirmPaymentOrder(txExt.order_id, 'ADMIN_TEST');
const diffDays = Math.round((approvedExt.vip_expires_at - firstExpiry) / (24 * 60 * 60 * 1000));
assert(diffDays === 90, `Perpanjangan saat aktif harus menambah 90 hari dari expiry sebelumnya (dapat ${diffDays})`);
console.log('✓ TEST 12 PASSED: Admin Approval & VIP Extension Stacking');

// 13. Webhook Signature Verification & Idempotency
const crypto = require('crypto');
process.env.MIDTRANS_SERVER_KEY = 'test-secret-key-123';
const txGw = analyticsService.createPaymentOrder({
  deviceId: 'test_pay_user_002',
  planType: 'VIP_30',
  method: 'QRIS'
});
const badSig = analyticsService.processGatewayWebhook({
  orderId: txGw.order_id,
  transactionStatus: 'settlement',
  statusCode: '200',
  grossAmount: String(txGw.amount),
  signatureKey: 'invalid_sig',
  transactionId: 'gw-tx-1'
});
assert(badSig.success === false && badSig.statusCode === 403, 'Signature webhook palsu harus ditolak');

const goodSig = crypto.createHash('sha512')
  .update(`${txGw.order_id}200${txGw.amount}test-secret-key-123`)
  .digest('hex');
const okGw = analyticsService.processGatewayWebhook({
  orderId: txGw.order_id,
  transactionStatus: 'settlement',
  statusCode: '200',
  grossAmount: String(txGw.amount),
  signatureKey: goodSig,
  transactionId: 'gw-tx-1'
});
assert(okGw.success === true && okGw.status === 'PAID' && okGw.is_premium === true, 'Webhook valid harus mengaktifkan VIP');

const dupGw = analyticsService.processGatewayWebhook({
  orderId: txGw.order_id,
  transactionStatus: 'settlement',
  statusCode: '200',
  grossAmount: String(txGw.amount),
  signatureKey: goodSig,
  transactionId: 'gw-tx-1'
});
assert(dupGw.success === true && dupGw.idempotent === true, 'Webhook duplikat harus idempotent');
delete process.env.MIDTRANS_SERVER_KEY;
console.log('✓ TEST 13 PASSED: Webhook Signature Verification & Idempotency');

// Bersihkan data tes
db.prepare("DELETE FROM premium_licenses WHERE code IN (?, ?)").run(l1.code, l1m.code);
db.prepare("DELETE FROM premium_devices WHERE device_id IN ('test_device_vip_001', 'other_device_999', 'admin_manual_device_777', 'test_device_vip_1m', 'test_pay_user_001', 'test_pay_user_002')").run();
db.prepare("DELETE FROM payment_orders WHERE order_id IN (?, ?, ?)").run(txBca.order_id, txExt.order_id, txGw.order_id);
db.prepare("DELETE FROM payment_proofs WHERE order_id IN (?, ?, ?)").run(txBca.order_id, txExt.order_id, txGw.order_id);
db.prepare("DELETE FROM payment_status_logs WHERE order_id IN (?, ?, ?)").run(txBca.order_id, txExt.order_id, txGw.order_id);
db.prepare("DELETE FROM gateway_webhook_events WHERE order_id = ?").run(txGw.order_id);

console.log('=========================================');
console.log('🎉 ALL PREMIUM TESTS PASSED! 🎉');
console.log('=========================================');
