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

// Bersihkan data tes
db.prepare("DELETE FROM premium_licenses WHERE code = ?").run(l1.code);
db.prepare("DELETE FROM premium_devices WHERE device_id IN ('test_device_vip_001', 'other_device_999', 'admin_manual_device_777')").run();

console.log('=========================================');
console.log('🎉 ALL PREMIUM TESTS PASSED! 🎉');
console.log('=========================================');
