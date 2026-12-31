const ID_RE = /^[a-z0-9_-]{1,64}$/;

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (url.pathname === "/m/stats") return stats(request, env);
    if (!url.pathname.startsWith("/m/")) return new Response("Not found", { status: 404 });

    const id = decodeURIComponent(url.pathname.slice(3));
    if (!ID_RE.test(id)) return new Response("Not found", { status: 404 });

    let data;
    try {
      const res = await fetch(env.MESSAGE_URL, { cf: { cacheTtl: 300, cacheEverything: true } });
      if (!res.ok) throw new Error(String(res.status));
      data = await res.json();
    } catch {
      return new Response("Message service unavailable", { status: 503, headers: { "Cache-Control": "no-store" } });
    }

    const entry = data?.targets?.[id];
    const lang = (url.searchParams.get("lang") ?? "").trim().toLowerCase();
    const target = typeof entry === "string"
      ? entry
      : entry && typeof entry === "object"
        ? (typeof entry[lang] === "string" ? entry[lang] : entry.default)
        : null;
    if (typeof target !== "string") return new Response("Not found", { status: 404 });

    let dest;
    try {
      dest = new URL(target);
    } catch {
      return new Response("Not found", { status: 404 });
    }
    if (dest.protocol !== "https:" || dest.username || dest.password) {
      return new Response("Not found", { status: 404 });
    }

    const day = new Date().toISOString().slice(0, 10);
    ctx.waitUntil(
      env.DB.prepare(
        "INSERT INTO clicks (id, day, count) VALUES (?1, ?2, 1) ON CONFLICT(id, day) DO UPDATE SET count = count + 1",
      ).bind(id, day).run().catch(() => {}),
    );

    return new Response(null, {
      status: 302,
      headers: { Location: dest.toString(), "Cache-Control": "no-store" },
    });
  },
};

async function stats(request, env) {
  const auth = request.headers.get("Authorization") ?? "";
  if (!env.STATS_TOKEN || auth !== `Bearer ${env.STATS_TOKEN}`) {
    return new Response("Unauthorized", { status: 401 });
  }
  const { results } = await env.DB.prepare("SELECT id, day, count FROM clicks ORDER BY day DESC, id ASC").all();
  return Response.json({ clicks: results }, { headers: { "Cache-Control": "no-store" } });
}
