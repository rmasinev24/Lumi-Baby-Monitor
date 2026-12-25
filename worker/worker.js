export class Room {
  constructor(state) {
    this.state = state;
    this.sessions = new Map();
    this.pending = new Map();
  }
  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname !== "/") return new Response("Not found", {status:404});
    if (request.headers.get("Upgrade") !== "websocket") return new Response("WebSocket required", {status:426});
    const room = (url.searchParams.get("room") || "").toUpperCase();
    const role = url.searchParams.get("role");
    if (!/^[A-Z0-9]{12}$/.test(room) || !["camera","parent"].includes(role)) return new Response("Invalid room or role", {status:400});
    const pair = new WebSocketPair();
    const client = pair[0], server = pair[1];
    server.accept();
    if (!this.sessions.has(role)) this.sessions.set(role, new Set());
    this.sessions.get(role).add(server);
    server.addEventListener("message", event => {
      let data;
      try { data = JSON.parse(event.data); } catch { return; }
      if (!data || !["offer","answer","ice","ready"].includes(data.type)) return;
      const target = role === "camera" ? "parent" : "camera";
      const peers = this.sessions.get(target);
      if (peers?.size) {
        for (const peer of peers) { try { peer.send(JSON.stringify(data)); } catch {} }
      } else {
        this.pending.set(target, data);
      }
    });
    const queued = this.pending.get(role);
    if (queued) { try { server.send(JSON.stringify(queued)); } catch {} this.pending.delete(role); }
    server.addEventListener("close", () => this.remove(role, server));
    server.addEventListener("error", () => this.remove(role, server));
    return new Response(null, {status:101, webSocket:client});
  }
  remove(role, socket) {
    const set = this.sessions.get(role);
    set?.delete(socket);
    if (set && !set.size) this.sessions.delete(role);
  }
}
export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname !== "/signal") return new Response("Lumi Baby signaling service", {headers:{"content-type":"text/plain"}});
    const room = (url.searchParams.get("room") || "").toUpperCase();
    if (!/^[A-Z0-9]{6}$/.test(room)) return new Response("Invalid room", {status:400});
    const id = env.ROOM.idFromName(room);
    return env.ROOM.get(id).fetch(new Request("https://room/", request));
  }
};
