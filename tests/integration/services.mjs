// Dobles locales: Supabase Auth (con PostgREST real detrás) y un proveedor con el formato documentado de OpenUncensored.
import crypto from "node:crypto";
import http from "node:http";

const SECRET = "solo-pruebas-locales-0123456789abcdef";
const b64 = (o) => Buffer.from(JSON.stringify(o)).toString("base64url");
const sign = (text) => crypto.createHmac("sha256", SECRET).update(text).digest("base64url");
export const jwt = (claims) => {
  const head = `${b64({ alg: "HS256", typ: "JWT" })}.${b64({ exp: Math.floor(Date.now() / 1000) + 7200, ...claims })}`;
  return `${head}.${sign(head)}`;
};
if (process.argv[2] === "env") {
  console.log(`export PGRST_JWT_SECRET=${SECRET}\nexport NEXT_PUBLIC_SUPABASE_URL=http://127.0.0.1:54321`);
  console.log(`export NEXT_PUBLIC_SUPABASE_ANON_KEY=${jwt({ role: "anon" })}\nexport SUPABASE_SERVICE_ROLE_KEY=${jwt({ role: "service_role" })}`);
  process.exit();
}

export function start() {
  const seen = { routing: [], catalogDown: false };
  const read = async (req) => {
    const chunks = [];
    for await (const c of req) chunks.push(c);
    return Buffer.concat(chunks);
  };
  const supabase = http.createServer(async (req, res) => {
    const body = await read(req);
    const send = (status, o) => res.writeHead(status, { "content-type": "application/json" }).end(JSON.stringify(o));
    if (req.url.startsWith("/rest/v1")) {
      const proxied = http.request({ port: 3100, path: req.url.slice(8), method: req.method, headers: req.headers }, (r) => {
        res.writeHead(r.statusCode, r.headers);
        r.pipe(res);
      });
      return proxied.end(body);
    }
    const [h, p, sig] = (req.headers.authorization ?? "").replace("Bearer ", "").split(".");
    const claims = sig === sign(`${h}.${p}`) ? JSON.parse(Buffer.from(p, "base64url")) : {};
    if (!req.url.startsWith("/auth/v1/user") || !claims.sub) return send(401, { msg: "no" });
    send(200, { id: claims.sub, email: claims.email, aud: "authenticated", role: "authenticated", app_metadata: {}, user_metadata: {}, created_at: "2026-01-01T00:00:00Z" });
  }).listen(54321);

  // Catálogo: "caro" tiene una ruta que supera lo configurado; "caido" existe pero no está disponible.
  const route = (name, input, output, status = "online") => ({ name, status, configured: true, pricing: { input_per_mtok: input, output_per_mtok: output } });
  const catalog = {
    modelo: { available: true, providers: [route("a", 0.5, 1), route("b", 1, 2), route("openrouter", 50, 90)] },
    premium: { available: true, providers: [route("a", 1, 2)] },
    gratis: { available: true, providers: [route("a", 1, 2)] },
    caido: { available: false, providers: [route("a", 1, 2, "offline")] },
    sinprecio: { available: true, providers: [route("a", 1, 2), route("b", null, null)] },
    cero: { available: true, providers: [route("a", 0, 0)] },
  };
  const provider = http.createServer(async (req, res) => {
    const body = await read(req);
    const json = (status, o) => res.writeHead(status, { "content-type": "application/json" }).end(JSON.stringify(o));
    if (req.headers.authorization !== "Bearer sk-prueba") return json(401, {});
    if (req.method === "GET") {
      const id = req.url.split("/models/")[1];
      if (seen.catalogDown) return json(503, {});
      if (!id) return json(200, { data: Object.keys(catalog).map((k) => ({ id: k })) });
      return catalog[id] ? json(200, { id, ...catalog[id] }) : json(404, {});
    }
    const request = JSON.parse(body);
    const text = request.messages.at(-1).content;
    seen.routing.push(request.routing);
    if (/^e\d+$/.test(text)) return json(Number(text.slice(1)), {});
    if (text === "timeout") return; // nunca responde
    res.writeHead(200, { "content-type": "text/event-stream" });
    const event = (o) => res.write(`data: ${JSON.stringify(o)}\n\n`);
    const end = (usage) => {
      event({ choices: [{ delta: {}, finish_reason: "stop" }] });
      if (usage) event({ choices: [], usage });
      res.end("data: [DONE]\n\n");
    };
    const tokens = { prompt_tokens: 100, completion_tokens: 50 }; // 0,0002 USD a 1/2 USD por millón
    if (text === "vacio") return end({ ...tokens, cost: 0.0003 });
    if (text === "vacio0") return end({ prompt_tokens: 100, completion_tokens: 0, cost: 0 });
    event({ choices: [{ delta: { content: "Hola desde el proveedor simulado" } }] });
    if (text === "cortado") return res.end();
    if (text === "lento") return; // sigue abierto hasta que el cliente pulse Detener
    if (text === "coste0") return end({ ...tokens, cost: 0 });
    if (text === "sincoste") return end(tokens);
    if (text === "sinusage") return end();
    if (text === "excede") return end({ ...tokens, cost: 5 });
    end({ ...tokens, cost: 0.00012 });
  }).listen(54400);
  return { seen, stop: () => [supabase, provider].forEach((s) => (s.closeAllConnections(), s.close())) };
}
