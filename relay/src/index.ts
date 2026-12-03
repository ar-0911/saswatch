/**
 * saswatch relay (Cloudflare Worker + D1).
 *
 *   POST /ingest           watch → relay   (Authorization: Bearer WATCH_TOKEN)  body: batch
 *   GET  /since?cursor=N   iPhone ← relay  (Authorization: Bearer PHONE_TOKEN)  → {batches:[{id,body}], cursor}
 *   POST /ack?upto=N       iPhone → relay  (PHONE_TOKEN)  deletes batches with id <= N
 *
 * Two tokens so a leaked watch token can only add data, never read it.
 * Batches the iPhone never acks are deleted after 30 days by the cron trigger.
 */
export interface Env {
  DB: D1Database;
  WATCH_TOKEN: string;
  PHONE_TOKEN: string;
}

const MAX_BODY = 2 * 1024 * 1024; // 2 MB per upload
const PAGE = 200;
const RETENTION_MS = 30 * 24 * 3600 * 1000;

function authed(req: Request, token: string): boolean {
  const h = req.headers.get("Authorization") ?? "";
  if (!token || !h.startsWith("Bearer ")) return false;
  const given = new TextEncoder().encode(h.slice(7));
  const want = new TextEncoder().encode(token);
  if (given.length !== want.length) return false;
  let diff = 0; // constant-time compare
  for (let i = 0; i < want.length; i++) diff |= given[i] ^ want[i];
  return diff === 0;
}

const json = (o: unknown, status = 200) =>
  new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url);

    if (req.method === "POST" && url.pathname === "/ingest") {
      if (!authed(req, env.WATCH_TOKEN)) return json({ error: "unauthorized" }, 401);
      const body = await req.text();
      if (!body.trim()) return json({ error: "empty" }, 400);
      if (body.length > MAX_BODY) return json({ error: "too large" }, 413);
      const r = await env.DB.prepare("INSERT INTO batches (received_at, body) VALUES (?, ?)")
        .bind(Date.now(), body).run();
      return json({ ok: true, id: r.meta.last_row_id });
    }

    if (req.method === "GET" && url.pathname === "/since") {
      if (!authed(req, env.PHONE_TOKEN)) return json({ error: "unauthorized" }, 401);
      const cursor = Number(url.searchParams.get("cursor") ?? "0") || 0;
      const { results } = await env.DB.prepare(
        "SELECT id, received_at, body FROM batches WHERE id > ? ORDER BY id LIMIT ?",
      ).bind(cursor, PAGE).all<{ id: number; received_at: number; body: string }>();
      const next = results.length ? results[results.length - 1].id : cursor;
      return json({ batches: results, cursor: next, more: results.length === PAGE });
    }

    if (req.method === "POST" && url.pathname === "/ack") {
      if (!authed(req, env.PHONE_TOKEN)) return json({ error: "unauthorized" }, 401);
      const upto = Number(url.searchParams.get("upto") ?? "0") || 0;
      const r = await env.DB.prepare("DELETE FROM batches WHERE id <= ?").bind(upto).run();
      return json({ ok: true, deleted: r.meta.changes });
    }

    if (url.pathname === "/health") return json({ ok: true });
    return json({ error: "not found" }, 404);
  },

  async scheduled(_e: ScheduledEvent, env: Env): Promise<void> {
    await env.DB.prepare("DELETE FROM batches WHERE received_at < ?").bind(Date.now() - RETENTION_MS).run();
  },
};
