// Minimaler Relay: leitet Nachrichten an alle anderen Clients im selben Raum weiter.
// Die Nachrichten sind Ende-zu-Ende (AES-GCM) verschluesselt, der Relay sieht nur eine Raum-ID (Hash).
const { WebSocketServer } = require('ws');

const PORT = process.env.PORT || 8787;
const MAX_PER_ROOM = 32;
const wss = new WebSocketServer({ port: PORT, maxPayload: 8192 });
const rooms = new Map();

wss.on('connection', (ws) => {
  ws.room = null;
  ws.alive = true;
  ws.hits = [];
  ws.on('pong', () => { ws.alive = true; });

  ws.on('message', (data) => {
    const text = data.toString();
    if (!ws.room) {
      try {
        const m = JSON.parse(text);
        if (m.t === 'join' && /^[0-9a-f]{64}$/.test(m.room)) {
          const set = rooms.get(m.room) || new Set();
          if (set.size >= MAX_PER_ROOM) return ws.close();
          set.add(ws);
          rooms.set(m.room, set);
          ws.room = m.room;
        }
      } catch (_) { /* ignorieren */ }
      return;
    }
    const now = Date.now();
    ws.hits = ws.hits.filter((t) => now - t < 5000);
    if (ws.hits.length >= 20) return; // Rate-Limit
    ws.hits.push(now);
    for (const peer of rooms.get(ws.room)) {
      if (peer !== ws && peer.readyState === 1) peer.send(text);
    }
  });

  ws.on('close', () => {
    if (!ws.room) return;
    const set = rooms.get(ws.room);
    if (set) { set.delete(ws); if (set.size === 0) rooms.delete(ws.room); }
  });
});

setInterval(() => {
  for (const ws of wss.clients) {
    if (!ws.alive) { ws.terminate(); continue; }
    ws.alive = false;
    ws.ping();
  }
}, 30000);

console.log(`CS-Ping-Relay laeuft auf Port ${PORT}`);
