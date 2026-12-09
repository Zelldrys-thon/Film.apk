const { Server } = require('socket.io');
const crypto = require('crypto');
const { db } = require('../analytics/db');

const INVITE_CHARS = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const HOST_RECONNECT_GRACE_MS = 12_000;
const CHAT_RATE_WINDOW_MS = 5_000;
const CHAT_RATE_MAX_MSGS = 5;
const MAX_CHAT_LENGTH = 280;

// Active in-memory room state backed by SQLite watch_party_rooms
const activeRooms = new Map(); // roomCode -> { roomCode, hostClientId, members: Map<socketId, member>, hostGraceTimer }
const chatBuckets = new Map(); // clientId -> number[] timestamps

function sanitizeText(raw, maxLen) {
  return String(raw || '')
    .replace(/[\u0000-\u001F\u007F]/g, '')
    .trim()
    .slice(0, maxLen);
}

function generateRoomCode() {
  for (let attempt = 0; attempt < 10; attempt++) {
    let code = '';
    for (let i = 0; i < 6; i++) {
      code += INVITE_CHARS.charAt(crypto.randomInt(0, INVITE_CHARS.length));
    }
    const existing = db.prepare('SELECT room_code FROM watch_party_rooms WHERE room_code = ?').get(code);
    if (!existing && !activeRooms.has(code)) {
      return code;
    }
  }
  return `WP${crypto.randomBytes(2).toString('hex').toUpperCase()}`;
}

function isChatRateLimited(clientId) {
  const now = Date.now();
  const prev = chatBuckets.get(clientId) || [];
  const recent = prev.filter((ts) => (now - ts) < CHAT_RATE_WINDOW_MS);
  if (recent.length >= CHAT_RATE_MAX_MSGS) {
    chatBuckets.set(clientId, recent);
    return true;
  }
  recent.push(now);
  chatBuckets.set(clientId, recent);
  return false;
}

function serializeMembers(roomState) {
  const list = [];
  for (const m of roomState.members.values()) {
    list.push({
      clientId: m.clientId,
      displayName: m.displayName,
      role: m.clientId === roomState.hostClientId ? 'HOST' : 'MEMBER',
      joinedAt: m.joinedAt
    });
  }
  return list.sort((a, b) => {
    if (a.role === 'HOST' && b.role !== 'HOST') return -1;
    if (b.role === 'HOST' && a.role !== 'HOST') return 1;
    return a.joinedAt - b.joinedAt;
  });
}

function getDbRoom(roomCode) {
  return db.prepare(`
    SELECT room_code, host_client_id, movie_title, subject_id, detail_path,
           season, episode, stream_url, is_playing, position_ms, server_timestamp, status
    FROM watch_party_rooms
    WHERE room_code = ?
  `).get(roomCode);
}

function ensureRoomMemory(dbRoom) {
  let state = activeRooms.get(dbRoom.room_code);
  if (!state) {
    state = {
      roomCode: dbRoom.room_code,
      hostClientId: dbRoom.host_client_id,
      members: new Map(),
      hostGraceTimer: null
    };
    activeRooms.set(dbRoom.room_code, state);
  }
  return state;
}

function broadcastMembers(io, roomState) {
  io.to(roomState.roomCode).emit('room:members', {
    roomCode: roomState.roomCode,
    hostClientId: roomState.hostClientId,
    members: serializeMembers(roomState),
    serverTimestamp: Date.now()
  });
}

function handleMemberDeparture(io, socket, roomCode, immediateHostTransfer) {
  const roomState = activeRooms.get(roomCode);
  if (!roomState) return;

  const departing = roomState.members.get(socket.id);
  if (!departing) return;

  roomState.members.delete(socket.id);
  socket.leave(roomCode);

  if (socket.data.currentRoom === roomCode) {
    socket.data.currentRoom = null;
  }

  // Cek apakah masih ada koneksi lain dengan clientId yang sama (multi-tab / reconnect)
  const stillConnectedSameClient = Array.from(roomState.members.values())
    .some((m) => m.clientId === departing.clientId);

  if (roomState.members.size === 0) {
    if (roomState.hostGraceTimer) {
      clearTimeout(roomState.hostGraceTimer);
      roomState.hostGraceTimer = null;
    }
    // Jika room kosong karena disconnect, beri jeda sebentar sebelum menutup agar host bisa reconnect
    if (immediateHostTransfer) {
      db.prepare("UPDATE watch_party_rooms SET status = 'CLOSED', is_playing = 0, updated_at = CURRENT_TIMESTAMP WHERE room_code = ?")
        .run(roomCode);
      activeRooms.delete(roomCode);
    } else {
      roomState.hostGraceTimer = setTimeout(() => {
        const latest = activeRooms.get(roomCode);
        if (latest && latest.members.size === 0) {
          db.prepare("UPDATE watch_party_rooms SET status = 'CLOSED', is_playing = 0, updated_at = CURRENT_TIMESTAMP WHERE room_code = ?")
            .run(roomCode);
          activeRooms.delete(roomCode);
        }
      }, HOST_RECONNECT_GRACE_MS);
    }
    return;
  }

  // Jika host pergi dan tidak ada tab lain miliknya
  if (departing.clientId === roomState.hostClientId && !stillConnectedSameClient) {
    const promoteNextHost = () => {
      const latest = activeRooms.get(roomCode);
      if (!latest || latest.members.size === 0) return;
      const nextMember = Array.from(latest.members.values())[0];
      latest.hostClientId = nextMember.clientId;
      latest.hostGraceTimer = null;
      db.prepare('UPDATE watch_party_rooms SET host_client_id = ?, updated_at = CURRENT_TIMESTAMP WHERE room_code = ?')
        .run(nextMember.clientId, roomCode);

      io.to(roomCode).emit('room:host_changed', {
        roomCode,
        newHostClientId: nextMember.clientId,
        newHostName: nextMember.displayName,
        serverTimestamp: Date.now()
      });
      broadcastMembers(io, latest);
    };

    if (immediateHostTransfer) {
      promoteNextHost();
    } else {
      if (roomState.hostGraceTimer) clearTimeout(roomState.hostGraceTimer);
      roomState.hostGraceTimer = setTimeout(promoteNextHost, HOST_RECONNECT_GRACE_MS);
    }
  }

  broadcastMembers(io, roomState);
}

function attachWatchPartySocket(httpServer) {
  const io = new Server(httpServer, {
    cors: {
      origin: '*',
      methods: ['GET', 'POST']
    },
    pingInterval: 10000,
    pingTimeout: 8000
  });

  // Handshake auth validation (opaque clientId + displayName, no sensitive fields)
  io.use((socket, next) => {
    const auth = socket.handshake.auth || {};
    const rawId = sanitizeText(auth.clientId, 64);
    const clientId = rawId.length >= 6 ? rawId : `wp_${crypto.randomBytes(6).toString('hex')}`;
    const displayName = sanitizeText(auth.displayName, 24) || `Penonton-${clientId.slice(-4).toUpperCase()}`;

    socket.data.clientId = clientId;
    socket.data.displayName = displayName;
    socket.data.currentRoom = null;
    next();
  });

  io.on('connection', (socket) => {
    // 1. room:create
    socket.on('room:create', (payload = {}, ack) => {
      try {
        const movieTitle = sanitizeText(payload.movieTitle || 'Film Bioskop', 120);
        const subjectId = sanitizeText(payload.subjectId, 64);
        const detailPath = sanitizeText(payload.detailPath, 140);
        const season = Math.max(0, parseInt(payload.season, 10) || 0);
        const episode = Math.max(0, parseInt(payload.episode, 10) || 0);
        const streamUrl = sanitizeText(payload.streamUrl, 1000);
        const displayName = sanitizeText(payload.displayName, 24) || socket.data.displayName;
        socket.data.displayName = displayName;

        if (socket.data.currentRoom) {
          handleMemberDeparture(io, socket, socket.data.currentRoom, true);
        }

        const roomCode = generateRoomCode();
        const now = Date.now();

        db.prepare(`
          INSERT INTO watch_party_rooms (
            room_code, host_client_id, movie_title, subject_id, detail_path,
            season, episode, stream_url, is_playing, position_ms, server_timestamp, status
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 0, ?, 'ACTIVE')
        `).run(roomCode, socket.data.clientId, movieTitle, subjectId, detailPath, season, episode, streamUrl, now);

        const roomState = {
          roomCode,
          hostClientId: socket.data.clientId,
          members: new Map(),
          hostGraceTimer: null
        };
        roomState.members.set(socket.id, {
          clientId: socket.data.clientId,
          displayName,
          joinedAt: now
        });
        activeRooms.set(roomCode, roomState);

        socket.join(roomCode);
        socket.data.currentRoom = roomCode;

        const response = {
          ok: true,
          roomCode,
          role: 'HOST',
          clientId: socket.data.clientId,
          serverTimestamp: now,
          room: {
            roomCode,
            hostClientId: socket.data.clientId,
            movieTitle,
            subjectId,
            detailPath,
            season,
            episode,
            streamUrl,
            isPlaying: false,
            positionMs: 0,
            serverTimestamp: now
          },
          members: serializeMembers(roomState)
        };

        if (typeof ack === 'function') ack(response);
        broadcastMembers(io, roomState);
      } catch (err) {
        if (typeof ack === 'function') ack({ ok: false, error: 'Gagal membuat room Watch Party.' });
      }
    });

    // 2. room:join
    socket.on('room:join', (payload = {}, ack) => {
      const roomCode = sanitizeText(payload.roomCode, 12).toUpperCase();
      const displayName = sanitizeText(payload.displayName, 24) || socket.data.displayName;
      socket.data.displayName = displayName;

      if (!roomCode) {
        if (typeof ack === 'function') ack({ ok: false, error: 'Kode undangan wajib diisi.' });
        return;
      }

      const dbRoom = getDbRoom(roomCode);
      if (!dbRoom || dbRoom.status !== 'ACTIVE') {
        if (typeof ack === 'function') ack({ ok: false, error: 'Room tidak ditemukan atau sudah berakhir.' });
        return;
      }

      if (socket.data.currentRoom && socket.data.currentRoom !== roomCode) {
        handleMemberDeparture(io, socket, socket.data.currentRoom, true);
      }

      const roomState = ensureRoomMemory(dbRoom);
      if (roomState.hostGraceTimer && socket.data.clientId === roomState.hostClientId) {
        clearTimeout(roomState.hostGraceTimer);
        roomState.hostGraceTimer = null;
      }

      const now = Date.now();
      roomState.members.set(socket.id, {
        clientId: socket.data.clientId,
        displayName,
        joinedAt: now
      });

      socket.join(roomCode);
      socket.data.currentRoom = roomCode;

      const isPlaying = Boolean(dbRoom.is_playing);
      const elapsedMs = isPlaying && dbRoom.server_timestamp > 0
        ? Math.max(0, now - Number(dbRoom.server_timestamp))
        : 0;
      const estimatedPositionMs = Math.max(0, Number(dbRoom.position_ms || 0) + elapsedMs);
      const role = socket.data.clientId === roomState.hostClientId ? 'HOST' : 'MEMBER';

      const response = {
        ok: true,
        roomCode,
        role,
        clientId: socket.data.clientId,
        serverTimestamp: now,
        room: {
          roomCode,
          hostClientId: roomState.hostClientId,
          movieTitle: dbRoom.movie_title,
          subjectId: dbRoom.subject_id || '',
          detailPath: dbRoom.detail_path || '',
          season: dbRoom.season || 0,
          episode: dbRoom.episode || 0,
          streamUrl: dbRoom.stream_url || '',
          isPlaying,
          positionMs: estimatedPositionMs,
          serverTimestamp: now
        },
        members: serializeMembers(roomState)
      };

      if (typeof ack === 'function') ack(response);
      broadcastMembers(io, roomState);
    });

    // 3. room:leave
    socket.on('room:leave', (payload = {}, ack) => {
      const targetRoom = sanitizeText(payload.roomCode, 12).toUpperCase() || socket.data.currentRoom;
      if (targetRoom) {
        handleMemberDeparture(io, socket, targetRoom, true);
      }
      if (typeof ack === 'function') ack({ ok: true });
    });

    // 4. sync:state (Host-only playback control)
    socket.on('sync:state', (payload = {}, ack) => {
      const roomCode = sanitizeText(payload.roomCode, 12).toUpperCase() || socket.data.currentRoom;
      const roomState = roomCode ? activeRooms.get(roomCode) : null;

      if (!roomState || !roomState.members.has(socket.id)) {
        if (typeof ack === 'function') ack({ ok: false, error: 'Anda tidak berada dalam room aktif.' });
        return;
      }

      if (socket.data.clientId !== roomState.hostClientId) {
        if (typeof ack === 'function') ack({ ok: false, error: 'Akses ditolak: hanya Host yang dapat mengontrol pemutaran.' });
        return;
      }

      const action = sanitizeText(payload.action || 'sync', 16).toLowerCase();
      const allowedActions = ['play', 'pause', 'seek', 'heartbeat', 'sync'];
      if (!allowedActions.includes(action)) {
        if (typeof ack === 'function') ack({ ok: false, error: 'Aksi sinkronisasi tidak valid.' });
        return;
      }

      const positionMs = Math.max(0, Math.round(Number(payload.positionMs) || 0));
      const isPlaying = action === 'play' ? true : action === 'pause' ? false : Boolean(payload.isPlaying);
      const serverTimestamp = Date.now();

      db.prepare(`
        UPDATE watch_party_rooms
        SET is_playing = ?, position_ms = ?, server_timestamp = ?, updated_at = CURRENT_TIMESTAMP
        WHERE room_code = ?
      `).run(isPlaying ? 1 : 0, positionMs, serverTimestamp, roomCode);

      const syncPayload = {
        roomCode,
        action,
        isPlaying,
        positionMs,
        serverTimestamp,
        hostClientId: roomState.hostClientId
      };

      socket.to(roomCode).emit('sync:state', syncPayload);
      if (typeof ack === 'function') ack({ ok: true, serverTimestamp });
    });

    // 5. chat:send (Membership check + sliding-window rate limiting)
    socket.on('chat:send', (payload = {}, ack) => {
      const roomCode = sanitizeText(payload.roomCode, 12).toUpperCase() || socket.data.currentRoom;
      const roomState = roomCode ? activeRooms.get(roomCode) : null;

      if (!roomState || !roomState.members.has(socket.id)) {
        if (typeof ack === 'function') ack({ ok: false, error: 'Bergabung ke room terlebih dahulu untuk mengirim chat.' });
        return;
      }

      const message = sanitizeText(payload.message, MAX_CHAT_LENGTH);
      if (!message) {
        if (typeof ack === 'function') ack({ ok: false, error: 'Pesan tidak boleh kosong.' });
        return;
      }

      if (isChatRateLimited(socket.data.clientId)) {
        if (typeof ack === 'function') ack({ ok: false, error: 'Terlalu cepat mengirim pesan. Tunggu beberapa detik.' });
        return;
      }

      const chatMsg = {
        id: crypto.randomUUID(),
        roomCode,
        senderId: socket.data.clientId,
        senderName: socket.data.displayName,
        role: socket.data.clientId === roomState.hostClientId ? 'HOST' : 'MEMBER',
        message,
        serverTimestamp: Date.now()
      };

      io.to(roomCode).emit('chat:message', chatMsg);
      if (typeof ack === 'function') ack({ ok: true, message: chatMsg });
    });

    // 6. disconnect (graceful handling for reconnect & empty rooms)
    socket.on('disconnect', () => {
      if (socket.data.currentRoom) {
        handleMemberDeparture(io, socket, socket.data.currentRoom, false);
      }
    });
  });

  return io;
}

module.exports = { attachWatchPartySocket };
