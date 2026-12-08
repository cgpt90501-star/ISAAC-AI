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
function encodeBase64Utf8(value) {
  const bytes = encoder.encode(value);
  let binary = "";
  for (let i = 0; i < bytes.length; i += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  }
  return btoa(binary);
}
function decodeBase64Utf8(value) {
  const binary = atob(value.replace(/\s/g, ""));
  const bytes = Uint8Array.from(binary, c => c.charCodeAt(0));
  return new TextDecoder().decode(bytes);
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
async function githubAppendReport(env, report) {
  if (!env.GITHUB_TOKEN || !env.GITHUB_REPOSITORY || !env.GITHUB_BRANCH) {
    throw new Error("GitHub report storage is not configured. Set GITHUB_TOKEN, GITHUB_REPOSITORY and GITHUB_BRANCH Worker secrets/variables.");
  }
  const path = "reports/ISAAC_TEST_FINDINGS.md";
  const api = "https://api.github.com/repos/" + env.GITHUB_REPOSITORY + "/contents/" + path;
  const headers = {
    "Authorization": "Bearer " + env.GITHUB_TOKEN,
    "Accept": "application/vnd.github+json",
    "X-GitHub-Api-Version": "2022-11-28",
    "User-Agent": "ISAAC-Self-Test-Reporter"
  };
  let sha = null;
  let existing = "";
  const current = await fetch(api + "?ref=" + encodeURIComponent(env.GITHUB_BRANCH), { headers });
  if (current.ok) {
    const data = await current.json();
    sha = data.sha;
    existing = decodeBase64Utf8(data.content || "");
  } else if (current.status !== 404) {
    throw new Error("GitHub read failed (" + current.status + ").");
  }
  const next = (existing ? existing.trimEnd() + "\n\n" : "# ISAAC Actual-Phone Self-Test Findings\n\n") +
    report.trim() + "\n";
  const payload = {
    message: "Append ISAAC actual-phone self-test report",
    content: encodeBase64Utf8(next),
    branch: env.GITHUB_BRANCH
  };
  if (sha) payload.sha = sha;
  const saved = await fetch(api, {
    method: "PUT",
    headers: { ...headers, "Content-Type": "application/json" },
    body: JSON.stringify(payload)
  });
  const responseText = await saved.text();
  if (!saved.ok) throw new Error("GitHub write failed (" + saved.status + "): " + responseText.slice(0, 260));
  const data = JSON.parse(responseText);
  return { path, branch: env.GITHUB_BRANCH, commit: data.commit?.sha || null, url: data.content?.html_url || null };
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

  if (url.pathname === "/v1/diagnose" || url.pathname === "/v1/report") {
    if (!env.ISAAC_TOKEN_SECRET) return json({ error: "Bridge token signing is not configured" }, 503);
    const auth = request.headers.get("Authorization") || "";
    const claims = await verifyToken(auth.replace(/^Bearer\s+/i, ""), env.ISAAC_TOKEN_SECRET);
    if (!claims) return json({ error: "Session expired or invalid. Reconnect ISAAC." }, 401);
    let body;
    try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400); }

    if (url.pathname === "/v1/report") {
      const report = String(body.report || "").slice(0, MAX_REPORT_CHARS);
      if (!report.trim()) return json({ error: "Report is empty" }, 400);
      try {
        const saved = await githubAppendReport(env, report);
        return json({ saved: true, ...saved });
      } catch (error) {
        return json({ error: "GitHub report storage failed", detail: String(error).slice(0, 350) }, 502);
      }
    }

    if (!env.OPENAI_API_KEY) return json({ error: "OpenAI API key is not configured" }, 503);
    const report = String(body.diagnostic_report || "").slice(0, MAX_REPORT_CHARS);
    if (!report.trim()) return json({ error: "Diagnostic report is empty" }, 400);
    const model = env.OPENAI_MODEL || "gpt-4.1-mini";
    const upstream = await fetch("https://api.openai.com/v1/responses", {
      method: "POST",
      headers: { "Authorization": "Bearer " + env.OPENAI_API_KEY, "Content-Type": "application/json" },
      body: JSON.stringify({
        model,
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
    return json({ advice, model, session_expires_at: claims.exp * 1000 });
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
