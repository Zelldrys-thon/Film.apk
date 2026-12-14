const assert = require('node:assert/strict');
const { test } = require('node:test');
const { newDb } = require('pg-mem');
const pg = require('pg');
pg.Pool = newDb().adapters.createPg().Pool;
process.env.POSTGRES_DATABASE_URL = 'postgres://local/test';
const store = require('../src/analytics/neonPaymentStore');
const plan = { id: 'VIP_30', name: 'VIP 30 Hari', duration_days: 30, duration_label: '30 Hari', price: 5000 };

test('payment proof and approval activate VIP only for the purchasing device', async () => {
  const order = await store.create('device-a', plan, 'BCA_TRANSFER');
  assert.equal(order.status, 'PENDING');
  const proof = { device_id: 'device-a', sender_name: 'Pembeli', mime_type: 'image/png', file_base64: Buffer.from('example').toString('base64'), claimed_amount: 5000 };
  assert.equal((await store.submitProof(order.order_id, { ...proof, device_id: 'device-b' })).success, false);
  assert.equal((await store.submitProof(order.order_id, proof)).success, true);
  assert.equal((await store.list())[0].status, 'WAITING_VERIFICATION');
  assert.equal((await store.review(order.order_id, true)).success, true);
  assert.equal((await store.getStatus(order.order_id, 'device-a')).is_premium, true);
  assert.equal((await store.getStatus(order.order_id, 'device-b')).success, false);
  assert.equal((await store.review(order.order_id, true)).success, false);
});

test('admin may approve a pending request without a payment proof', async () => {
  const order = await store.create('device-no-proof', plan, 'BCA_TRANSFER');
  assert.equal((await store.list()).some(row => row.order_id === order.order_id && row.status === 'PENDING'), true);
  assert.equal((await store.review(order.order_id, true)).success, true);
  assert.equal((await store.getStatus(order.order_id, 'device-no-proof')).is_premium, true);
});

test('rejected payment does not activate VIP', async () => {
  const order = await store.create('device-c', plan, 'QRIS_STATIC');
  const proof = { device_id: 'device-c', sender_name: 'Pembeli', mime_type: 'image/png', file_base64: Buffer.from('example').toString('base64'), claimed_amount: 5000 };
  assert.equal((await store.submitProof(order.order_id, proof)).success, true);
  assert.equal((await store.review(order.order_id, false, 'Nominal salah')).success, true);
  const status = await store.getStatus(order.order_id, 'device-c');
  assert.equal(status.status, 'REJECTED');
  assert.equal(status.is_premium, false);
});
