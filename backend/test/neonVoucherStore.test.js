const assert = require('node:assert/strict');
const { test } = require('node:test');
const { newDb } = require('pg-mem');

const database = newDb();
const pg = require('pg');
pg.Pool = database.adapters.createPg().Pool;
process.env.POSTGRES_DATABASE_URL = 'postgres://local/test';
const store = require('../src/analytics/neonVoucherStore');

test('voucher can be redeemed by one device, retried on same device and verified later', async () => {
  const voucher = await store.create({ id: 'VIP_30', duration_days: 30 });
  assert.equal(voucher.success, true);
  const redeemed = await store.redeem(voucher.code, 'device-a');
  assert.equal(redeemed.success, true);
  assert.ok(redeemed.expires_at > Date.now());
  assert.equal((await store.redeem(voucher.code, 'device-b')).success, false);
  assert.equal((await store.redeem(voucher.code, 'device-a')).expires_at, redeemed.expires_at);
  assert.equal((await store.status('device-a')).is_premium, true);
  assert.equal(await store.status('device-b'), null);
});

test('a revoked unused voucher cannot be redeemed', async () => {
  const voucher = await store.create({ id: 'VIP_90', duration_days: 90 });
  assert.equal((await store.revoke(voucher.code)).success, true);
  assert.equal((await store.redeem(voucher.code, 'device-c')).success, false);
});
