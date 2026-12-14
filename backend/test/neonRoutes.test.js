const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { newDb } = require('pg-mem');
const db = newDb({ noAstCoverageCheck: true });
require('pg').Pool = db.adapters.createPg().Pool;
process.env.POSTGRES_DATABASE_URL = 'postgres://local/test';
process.env.ADMIN_API_KEY = 'test-admin-key';
process.env.VERCEL = '1';
process.env.TEMP = fs.mkdtempSync(path.join(os.tmpdir(), 'cinehub-routes-'));
const express = require('express');
const app = express();
app.use(express.json({ limit: '4mb' }));
app.use(require('../src/analytics/routes'));

test('admin can issue single-device voucher and approve a payment with proof', async () => {
  const server = await new Promise(resolve => { const s = app.listen(0, '127.0.0.1', () => resolve(s)); });
  const base = `http://127.0.0.1:${server.address().port}`;
  async function request(endpoint, body, admin = false) {
    const response = await fetch(base + endpoint, { method: body ? 'POST' : 'GET', headers: { 'content-type': 'application/json', ...(admin ? { 'x-admin-key': 'test-admin-key' } : {}) }, body: body ? JSON.stringify(body) : undefined });
    return { status: response.status, data: await response.json() };
  }
  try {
    assert.equal((await request('/api/developer/premium/licenses/generate', { plan_type: 'VIP_30' })).status, 401);
    const issued = await request('/api/developer/premium/licenses/generate', { plan_type: 'VIP_30' }, true);
    assert.equal(issued.status, 200);
    assert.equal((await request('/api/premium/redeem', { code: issued.data.code, device_id: 'test-a' })).data.success, true);
    assert.equal((await request('/api/premium/redeem', { code: issued.data.code, device_id: 'test-b' })).data.success, false);
    assert.equal((await request('/api/premium/verify', { device_id: 'test-a' })).data.is_premium, true);
    const order = await request('/api/premium/checkout', { device_id: 'test-c', plan_type: 'VIP_30', method: 'BCA_TRANSFER' });
    assert.equal(order.status, 200);
    const proof = await request(`/api/premium/orders/${order.data.order_id}/proof`, { device_id: 'test-c', sender_name: 'Penguji', claimed_amount: order.data.amount, mime_type: 'image/png', file_base64: Buffer.from('test-image').toString('base64') });
    assert.equal(proof.status, 200);
    const adminOrders = await request('/api/developer/premium/orders', null, true);
    assert.ok(adminOrders.data.some(row => row.order_id === order.data.order_id && row.has_proof));
    assert.equal((await request(`/api/developer/premium/orders/${order.data.order_id}/confirm`, {}, true)).data.success, true);
    assert.equal((await request('/api/premium/verify', { device_id: 'test-c' })).data.is_premium, true);
  } finally { await new Promise(resolve => server.close(resolve)); }
});
