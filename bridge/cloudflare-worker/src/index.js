const encoder = new TextEncoder();
const MAX_REPORT_CHARS = 12000;
const SESSION_SECONDS = 300;

function json(data, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" } });
}
function cors(response, origin) {
  const headers = new Headers(response.headers);
  headers.set("access-control-allow-origin", origin || "*");
  headers.set("access-control-allow-methods", "POST, OPTIONS");
  headers.set("access-control-allow-headers", "Content-Type, Authorization, X-ISAAC-Pairing");
  headers.set("vary", "Origin");
  return new Response(response.body, { status: response.status, headers });
}
function b64url(bytes) {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
async function sign(payload, secret) {
  const key = await crypto.subtle.importKey("raw", encoder.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return b64url(new Uint8Array(await crypto.subtle.sign("HMAC", key, encoder.encode(payload))));
}
async function verifyToken(token, secret) {
  const [payload, signature] = token.split(".");
  if (!payload || !signature || signature !== await sign(payload, secret)) return null;
  try {
    const normalized = payload.replace(/-/g, "+").replace(/_/g, "/");
    const decoded = JSON.parse(atob(normalized));
    return decoded.exp >= Math.floor(Date.now() / 1000) ? decoded : null;
  } catch { return null; }
}
async function handle(request, env) {
  const url = new URL(request.url);
  if (request.method === "OPTIONS") return new Response(null, { status: 204 });
  if (request.method !== "POST") return json({ error: "Method not allowed" }, 405);

  if (url.pathname === "/v1/session/start") {
    if (!env.ISAAC_PAIRING_CODE || request.headers.get("X-ISAAC-Pairing") !== env.ISAAC_PAIRING_CODE) return json({ error: "Invalid pairing code" }, 401);
    if (!env.OPENAI_API_KEY || !env.ISAAC_TOKEN_SECRET) return json({ error: "Bridge server is not configured" }, 503);
    const now = Math.floor(Date.now() / 1000);
    const payload = b64url(encoder.encode(JSON.stringify({ sub: "isaac-android", iat: now, exp: now + SESSION_SECONDS, nonce: crypto.randomUUID() })));
    const token = payload + "." + await sign(payload, env.ISAAC_TOKEN_SECRET);
    return json({ session_token: token, expires_at: (now + SESSION_SECONDS) * 1000, expires_in: SESSION_SECONDS });
  }

  if (url.pathname === "/v1/diagnose") {
    if (!env.OPENAI_API_KEY || !env.ISAAC_TOKEN_SECRET) return json({ error: "Bridge server is not configured" }, 503);
    const auth = request.headers.get("Authorization") || "";
    const claims = await verifyToken(auth.replace(/^Bearer\s+/i, ""), env.ISAAC_TOKEN_SECRET);
    if (!claims) return json({ error: "Session expired or invalid. Reconnect ISAAC." }, 401);
    let body;
    try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400); }
    const report = String(body.diagnostic_report || "").slice(0, MAX_REPORT_CHARS);
    if (!report.trim()) return json({ error: "Diagnostic report is empty" }, 400);
    const upstream = await fetch("https://api.openai.com/v1/responses", {
      method: "POST",
      headers: { "Authorization": "Bearer " + env.OPENAI_API_KEY, "Content-Type": "application/json" },
      body: JSON.stringify({
        model: env.OPENAI_MODEL || "gpt-6.2-astra",
        instructions: "You are the diagnostic intelligence for MUTEBI ISAAC AI. Analyse only the report provided. Separate observed facts from unknowns and give the next safe test. You cannot see the phone screen unless an image is explicitly supplied; none is supplied here. Never request passwords, private messages, API keys or payment details. Never claim to have operated the phone. Do not instruct sensitive actions.",
        input: report,
        store: false
      })
    });
    const raw = await upstream.text();
    if (!upstream.ok) return json({ error: "AI provider request failed", status: upstream.status, detail: raw.slice(0, 500) }, 502);
    let data;
    try { data = JSON.parse(raw); } catch { return json({ error: "AI provider returned invalid JSON" }, 502); }
    const advice = (data.output || []).flatMap(item => item.content || []).filter(item => item.type === "output_text").map(item => item.text).join("\n").trim();
    if (!advice) return json({ error: "AI returned no diagnostic text" }, 502);
    return json({ advice, model: env.OPENAI_MODEL || "gpt-6.2-astra", session_expires_at: claims.exp * 1000 });
  }

  if (url.pathname === "/v1/session/end") return json({ ended: true, note: "Client token discarded; server token expires within five minutes." });
  return json({ error: "Not found" }, 404);
}
export default {
  async fetch(request, env) {
    const origin = request.headers.get("Origin") || "*";
    try { return cors(await handle(request, env), origin); }
    catch (error) { return cors(json({ error: "Bridge internal error", detail: String(error).slice(0, 200) }, 500), origin); }
  }
};
