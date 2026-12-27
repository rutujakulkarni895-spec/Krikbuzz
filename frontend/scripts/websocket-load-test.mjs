import WebSocket from "ws";

const baseUrl = process.env.APP_URL || "http://localhost:8080";
const wsUrl = process.env.WS_URL || "ws://localhost:8080/ws";
const clientCount = Number(process.env.CLIENTS || 50);
const durationMs = Number(process.env.DURATION_MS || 20000);
const maxLatencyMs = Number(process.env.MAX_LATENCY_MS || 1000);
const chatText = `websocket load check ${Date.now()}`;

const response = await fetch(`${baseUrl}/api/matches`);
if (!response.ok) throw new Error(`Scoreboard returned HTTP ${response.status}`);
const match = (await response.json()).find((item) => item.id === "demo");
if (!match) throw new Error("Demo match is missing");

const clients = Array.from({ length: clientCount }, (_, id) => ({
  id,
  lastSeq: match.latestSeq,
  received: new Map(),
  reconnects: 0,
  reconnectOnNextBall: id % 2 === 0,
  socket: null,
  intentionalClose: false,
}));

let failure;
let stopping = false;

function connect(client) {
  if (stopping) return;
  const socket = new WebSocket(`${wsUrl}?matchId=demo&since=${client.lastSeq}`);
  client.socket = socket;

  socket.on("message", (payload) => {
    try {
      const event = JSON.parse(payload.toString());
      if (event.type === "chat") {
        if (event.text === chatText) client.receivedChat = true;
        return;
      }
      if (event.type === "commentary" || event.type === "leaderboard") return;
      const ball = event;
      if (ball.type !== "ball" || !Number.isSafeInteger(ball.seq)) throw new Error("Invalid ball event");
      if (client.received.has(ball.seq)) throw new Error(`Client ${client.id} received sequence ${ball.seq} twice`);
      if (ball.seq <= client.lastSeq) return;
      if (ball.seq !== client.lastSeq + 1) {
        throw new Error(`Client ${client.id} missed sequence ${client.lastSeq + 1}; got ${ball.seq}`);
      }
      const latency = Date.now() - Date.parse(ball.createdAt);
      if (!Number.isFinite(latency) || latency < 0 || latency > maxLatencyMs) {
        throw new Error(`Client ${client.id} received sequence ${ball.seq} in ${latency}ms`);
      }
      client.lastSeq = ball.seq;
      client.received.set(ball.seq, latency);
      if (client.reconnectOnNextBall) {
        client.reconnectOnNextBall = false;
        client.intentionalClose = true;
        socket.close(1000, "Load-test reconnect");
      }
    } catch (error) {
      failure ??= error;
      stopping = true;
      for (const item of clients) item.socket?.terminate();
    }
  });

  socket.on("open", () => {});
  socket.on("error", (error) => {
    if (!stopping) {
      failure ??= error;
      stopping = true;
      for (const item of clients) item.socket?.terminate();
    }
  });
  socket.on("close", () => {
    if (stopping) return;
    if (client.intentionalClose) {
      client.intentionalClose = false;
      client.reconnects += 1;
      setTimeout(() => connect(client), 50);
    } else {
      failure ??= new Error(`Client ${client.id} disconnected unexpectedly`);
      stopping = true;
      for (const item of clients) item.socket?.terminate();
    }
  });
}

await Promise.all(clients.map((client) => new Promise((resolve, reject) => {
  connect(client);
  client.socket.once("open", resolve);
  client.socket.once("error", reject);
})));

await new Promise((resolve) => setTimeout(resolve, 5000));
const user = {
  email: `ws-load-${Date.now()}@example.test`,
  password: "Test@12345",
  name: "WebSocket Load",
};
const signupResponse = await fetch(`${baseUrl}/api/auth/signup`, {
  method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify(user),
});
if (!signupResponse.ok) throw new Error(`Load-test signup returned HTTP ${signupResponse.status}`);
const { token } = await signupResponse.json();
const chatResponse = await fetch(`${baseUrl}/api/matches/demo/chat`, {
  method: "POST",
  headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
  body: JSON.stringify({ text: chatText }),
});
if (!chatResponse.ok) throw new Error(`Load-test chat returned HTTP ${chatResponse.status}`);
await new Promise((resolve) => setTimeout(resolve, Math.max(0, durationMs - 5000)));
stopping = true;
for (const client of clients) client.socket?.close(1000, "Load test complete");
await new Promise((resolve) => setTimeout(resolve, 200));

if (failure) throw failure;
const receivedSequences = [...clients[0].received.keys()];
if (receivedSequences.length < 2) throw new Error(`Only received ${receivedSequences.length} balls; wait longer`);
if (clients.filter((client) => client.reconnects > 0).length < Math.ceil(clientCount / 2)) {
  throw new Error("Not all forced reconnects completed");
}
if (clients.filter((client) => client.receivedChat).length !== clientCount) {
  throw new Error(`Chat event reached ${clients.filter((client) => client.receivedChat).length}/${clientCount} clients`);
}
for (const client of clients) {
  if (client.received.size !== receivedSequences.length) {
    throw new Error(`Client ${client.id} received ${client.received.size}/${receivedSequences.length} shared balls`);
  }
  for (const seq of receivedSequences) {
    if (!client.received.has(seq)) throw new Error(`Client ${client.id} is missing sequence ${seq}`);
  }
}

const latencies = clients.flatMap((client) => [...client.received.values()]).sort((a, b) => a - b);
console.log(`PASS: ${clientCount} clients received ${receivedSequences.length} consecutive balls and chat; ${latencies.length ? latencies[latencies.length - 1] : 0}ms maximum latency; ${clients.filter((client) => client.reconnects).length} clients reconnected.`);
