const assert = require('assert');
const { io } = require('socket.io-client');
const { db } = require('../src/analytics/db');

const SERVER_URL = 'http://localhost:3000';

function emitAck(socket, event, payload) {
  return new Promise((resolve) => {
    socket.emit(event, payload, resolve);
  });
}

function waitForEvent(socket, event, timeoutMs = 5000) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(`Timeout waiting for ${event}`)), timeoutMs);
    socket.once(event, (data) => {
      clearTimeout(timer);
      resolve(data);
    });
  });
}

async function runTests() {
  console.log('--- STARTING WATCH PARTY SOCKET.IO MULTI-CLIENT TESTS ---');

  // 1. Verify /watch-party page & existing REST endpoints
  const wpPage = await fetch(`${SERVER_URL}/watch-party`);
  assert.strictEqual(wpPage.status, 200, '/watch-party harus mengembalikan 200');
  const healthRes = await fetch(`${SERVER_URL}/health`);
  assert.strictEqual(healthRes.status, 200, '/health REST API harus tetap berjalan');
  console.log('✓ TEST 1 PASSED: /watch-party & existing REST APIs healthy');

  // 2. Connect two distinct user sessions (Host + Member)
  const hostSocket = io(SERVER_URL, {
    auth: { clientId: 'test-host-001', displayName: 'HostZell' },
    transports: ['websocket']
  });
  const memberSocket = io(SERVER_URL, {
    auth: { clientId: 'test-member-002', displayName: 'TemanBudi' },
    transports: ['websocket']
  });

  await Promise.all([
    waitForEvent(hostSocket, 'connect'),
    waitForEvent(memberSocket, 'connect')
  ]);
  console.log('✓ TEST 2 PASSED: Two independent Socket.IO sessions connected');

  // 3. Host creates room
  const hostInitialMembersPromise = waitForEvent(hostSocket, 'room:members');
  const createRes = await emitAck(hostSocket, 'room:create', {
    displayName: 'HostZell',
    movieTitle: 'Avengers',
    streamUrl: 'https://example.com/demo.mp4'
  });
  await hostInitialMembersPromise;
  assert(createRes.ok === true, 'room:create harus sukses');
  assert(createRes.roomCode && createRes.roomCode.length === 6, 'Kode room harus 6 karakter');
  assert.strictEqual(createRes.role, 'HOST');
  const roomCode = createRes.roomCode;

  const dbRow = db.prepare('SELECT * FROM watch_party_rooms WHERE room_code = ?').get(roomCode);
  assert(dbRow && dbRow.status === 'ACTIVE', 'Room harus tersimpan di SQLite');
  console.log('✓ TEST 3 PASSED: room:create & SQLite persistence:', roomCode);

  // 4. Member joins room & both receive room:members
  const membersPromise = waitForEvent(hostSocket, 'room:members');
  const joinRes = await emitAck(memberSocket, 'room:join', {
    roomCode,
    displayName: 'TemanBudi'
  });
  const membersEvent = await membersPromise;
  assert(joinRes.ok === true && joinRes.role === 'MEMBER', 'Member harus bergabung sebagai MEMBER');
  assert.strictEqual(joinRes.members.length, 2, 'Join response harus berisi 2 anggota');
  assert.strictEqual(membersEvent.members.length, 2, 'Daftar anggota broadcast harus 2 orang');
  assert(membersEvent.members.some((m) => m.role === 'HOST'), 'Harus ada 1 HOST');
  console.log('✓ TEST 4 PASSED: room:join & room:members broadcast');

  // 5. Host plays & seeks -> Member receives sync:state with serverTimestamp
  const syncPromise = waitForEvent(memberSocket, 'sync:state');
  const hostSyncAck = await emitAck(hostSocket, 'sync:state', {
    roomCode,
    action: 'play',
    isPlaying: true,
    positionMs: 42500
  });
  assert(hostSyncAck.ok === true && hostSyncAck.serverTimestamp > 0, 'Host sync ack harus sukses');
  const synced = await syncPromise;
  assert.strictEqual(synced.action, 'play');
  assert.strictEqual(synced.isPlaying, true);
  assert.strictEqual(synced.positionMs, 42500);
  assert(synced.serverTimestamp > 0, 'Sync harus membawa serverTimestamp');
  console.log('✓ TEST 5 PASSED: Host Play/Seek synced to Member with serverTimestamp');

  // 6. Member tries unauthorized sync:state -> rejected
  const unauthSync = await emitAck(memberSocket, 'sync:state', {
    roomCode,
    action: 'pause',
    isPlaying: false,
    positionMs: 1000
  });
  assert.strictEqual(unauthSync.ok, false, 'Member tidak boleh mengontrol playback');
  console.log('✓ TEST 6 PASSED: Non-host playback control rejected');

  // 7. Real-time chat + rate limiting (max 5 msgs / 5s)
  const chatPromise = waitForEvent(memberSocket, 'chat:message');
  const chatAck1 = await emitAck(hostSocket, 'chat:send', { roomCode, message: 'Halo semua!' });
  assert.strictEqual(chatAck1.ok, true);
  const receivedChat = await chatPromise;
  assert.strictEqual(receivedChat.message, 'Halo semua!');
  assert.strictEqual(receivedChat.role, 'HOST');

  // Send 5 rapid messages from member -> 6th should be rate limited
  let blocked = false;
  for (let i = 0; i < 6; i++) {
    const res = await emitAck(memberSocket, 'chat:send', { roomCode, message: `Spam ${i}` });
    if (!res.ok) blocked = true;
  }
  assert.strictEqual(blocked, true, 'Chat rate limiting harus memblokir spam > 5 pesan/5 detik');
  console.log('✓ TEST 7 PASSED: Real-time chat & rate limiting');

  // 8. Host leaves -> Member promoted to HOST; then Member leaves -> Room CLOSED in SQLite
  const hostChangedPromise = waitForEvent(memberSocket, 'room:host_changed');
  await emitAck(hostSocket, 'room:leave', { roomCode });
  const hostChanged = await hostChangedPromise;
  assert.strictEqual(hostChanged.newHostClientId, 'test-member-002', 'Member harus dipromosikan jadi Host');

  await emitAck(memberSocket, 'room:leave', { roomCode });
  const closedRow = db.prepare('SELECT status FROM watch_party_rooms WHERE room_code = ?').get(roomCode);
  assert.strictEqual(closedRow.status, 'CLOSED', 'Room kosong harus berstatus CLOSED');
  console.log('✓ TEST 8 PASSED: Host handoff & empty room cleanup');

  hostSocket.disconnect();
  memberSocket.disconnect();
  db.prepare('DELETE FROM watch_party_rooms WHERE room_code = ?').run(roomCode);

  console.log('====================================================');
  console.log('🎉 ALL WATCH PARTY SOCKET.IO TESTS PASSED! 🎉');
  console.log('====================================================');
  setTimeout(() => process.exit(0), 100);
}

runTests().catch((err) => {
  console.error('❌ WATCH PARTY TEST FAILED:', err);
  process.exit(1);
});
