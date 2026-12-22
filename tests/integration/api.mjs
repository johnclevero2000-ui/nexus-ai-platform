// Recorre las rutas API reales con usuarios reales de prueba. Lo lanza run.sh; el proveedor es simulado.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { jwt, start } from "./services.mjs";

const APP = "http://localhost:3200";
const mode = process.argv[2];
const sql = (q) => execFileSync("psql", ["-qtA", "-v", "ON_ERROR_STOP=1", process.env.DATABASE_URL, "-c", q]).toString().trim();
const services = start();

function login(email, admin = false) {
  let id = sql(`select id from auth.users where email='${email}'`);
  if (!id) {
    id = randomUUID();
    sql(`insert into auth.users (id,email) values ('${id}','${email}')`);
    if (admin) sql(`update public.profiles set role='admin' where id='${id}'`);
  }
  const session = { access_token: jwt({ sub: id, email, role: "authenticated" }), token_type: "bearer", expires_in: 7200,
    expires_at: Math.floor(Date.now() / 1000) + 7200, refresh_token: "r", user: { id, email } };
  const cookie = `sb-127-auth-token=base64-${Buffer.from(JSON.stringify(session)).toString("base64url")}`;
  const call = async (method, path, body, extra = {}) => {
    const { signal, ...headers } = extra;
    const r = await fetch(APP + path, { method, signal, redirect: "manual", headers: { cookie, origin: APP, "content-type": "application/json", ...headers }, body: body && JSON.stringify(body) });
    return { status: r.status, text: await r.text() };
  };
  const last = () => {
    const [status, credits, cost, source] = sql(`select status,charged_credits,cost_usd::float,coalesce(cost_source,'') from public.usage_events where user_id='${id}' order by created_at desc limit 1`).split("|");
    return { status, credits: Number(credits), cost: Number(cost), source };
  };
  return { id, call, last, credits: () => Number(sql(`select credits from public.profiles where id='${id}'`)),
    chat: async (model, message, extra) => ({ ...(await call("POST", "/api/chat", { model, message }, extra)), ...last() }),
    give: (n, tier) => sql(`select public.admin_update_user((select id from public.profiles where role='admin' limit 1),'${id}',${n},'${tier}',null,null)`) };
}
const model = (id) => sql(`select id from public.ai_models where provider_model='${id}'`);
const expect = (actual, wanted, label) => assert.deepEqual(Object.fromEntries(Object.keys(wanted).map((k) => [k, actual[k]])), wanted, label);
const admin = login("admin@prueba.dev", true);
const client = login("cliente@prueba.dev");
const save = (kind, data) => admin.call("POST", "/api/admin/config", { kind, data });
const pay = (user, packageId, operation, amount = 4) => user.call("POST", "/api/payments", { packageId, operation, amount });
const resolve = (user, id, approve, more = {}) => user.call("PATCH", "/api/admin/payments", { id, approve, amount: 4, ...more });

async function live() {
  // El tiempo máximo es de 90 s: corre en paralelo con el resto.
  const base = { free_daily_messages: 5, free_max_output_tokens: 600, free_monthly_budget_usd: 2, free_max_input_price: 1, free_max_output_price: 2,
    free_daily_per_network: 1000, paid_monthly_budget_usd: 8, global_concurrency: 24, price_max_age_hours: 24, credits_per_usd: 1000,
    billing_multiplier: 10, usd_to_pen: 4, minimum_gross_margin_percent: 50, yape_number: "999 888 777", yape_holder: "Titular", support_contact: "" };
  assert.equal((await save("settings", base)).status, 200);
  assert.equal((await client.call("POST", "/api/admin/config", { kind: "settings", data: base })).status, 403, "un cliente no configura");

  // Catálogo.
  const m = { label: "M", provider_model: "modelo", tier: "standard", input_usd_per_1m: "1", output_usd_per_1m: "2", max_output_tokens: "600", verified: true, active: true };
  for (const [change, why] of [[{ output_usd_per_1m: "1" }, "no cubre la ruta cara"], [{ provider_model: "inventado" }, "inexistente"], [{ provider_model: "caido" }, "no disponible"],
    [{ provider_model: "sinprecio" }, "precio incompleto"], [{ provider_model: "cero" }, "precio cero"], [{ verified: false }, "sin verificar"]])
    assert.equal((await save("model", { ...m, ...change })).status, 400, why);
  assert.equal((await save("model", { ...m, output_usd_per_1m: "1", p_check: { input: 0.1, output: 0.1, available: true } })).status, 400, "el navegador no aporta la comprobación");
  for (const change of [{}, { label: "P", provider_model: "premium", tier: "premium" }, { label: "G", provider_model: "gratis", tier: "free" }])
    assert.equal((await save("model", { ...m, ...change })).status, 200);
  assert.deepEqual(JSON.parse((await admin.call("POST", "/api/admin/models")).text), { ok: 3, failed: 0, paused: 0 });
  const [std, premium, free] = [model("modelo"), model("premium"), model("gratis")];
  const slow = login("espera@prueba.dev");
  slow.give(100, "standard");
  const timeout = slow.chat(std, "timeout");

  // Paquetes y Yape. 1000 créditos = 0,1 USD; S/ 4 = 1 USD: margen 90 %.
  const pack = { name: "Std", tier: "standard", credits: "1000", price_pen: "4", active: true };
  assert.equal((await save("package", { ...pack, name: "Malo", price_pen: "0.5" })).status, 400, "deficitario");
  assert.equal((await save("package", { ...pack, name: "SinModelo", tier: "advanced" })).status, 400, "nivel sin modelos");
  assert.equal((await save("package", pack)).status, 200);
  const pk = sql("select id from public.packages where name='Std'");
  expect(await client.chat(std, "hola"), { status: "" }, "sin compra no hay modelo de pago");
  assert.equal((await pay(client, pk, "OP1111", 1)).status, 400, "importe manipulado");
  assert.equal((await pay(client, pk, "OP1111")).status, 200);
  assert.equal((await pay(slow, pk, "op-1111")).status, 400, "operación duplicada");
  const req = sql("select id from public.payment_requests");
  assert.equal((await resolve(client, req, true)).status, 403);
  assert.equal((await resolve(admin, req, true, { amount: 3 })).status, 400, "importe recibido distinto");
  sql(`update public.profiles set is_blocked=true where id='${admin.id}'`);
  assert.equal((await resolve(admin, req, true)).status, 403, "administrador bloqueado");
  sql(`update public.profiles set is_blocked=false where id='${admin.id}'`);
  const twice = await Promise.all([resolve(admin, req, true), resolve(admin, req, true)]);
  assert.deepEqual(twice.map((r) => r.status).sort(), [200, 409], "doble aprobación");
  assert.equal(client.credits(), 1000);
  assert.equal((await pay(client, pk, "OP2222")).status, 200);
  const rejected = sql("select id from public.payment_requests where status='pending'");
  assert.equal((await resolve(admin, rejected, false)).status, 400, "rechazo sin motivo");
  assert.equal((await resolve(admin, rejected, false, { reason: "no llegó" })).status, 200);
  assert.equal(client.credits(), 1000);
  assert.equal((await pay(client, pk, "OP-02222")).status, 400, "número rechazado y reutilizado");
  const fix = (user, more) => user.call("PATCH", "/api/admin/payments", { id: rejected, correct: true, ...more });
  assert.equal((await fix(client, { reason: "x", reopen: true })).status, 403);
  assert.equal((await fix(admin, { reopen: true })).status, 400, "corrección sin motivo");
  assert.equal((await fix(admin, { reason: "número mal escrito", operation: "3333", reopen: true })).status, 200);
  assert.equal(sql(`select status||yape_operation from public.payment_requests where id='${rejected}'`), "pending3333");
  assert.equal((await resolve(admin, rejected, false, { reason: "tampoco llegó" })).status, 200);
  assert.equal(client.credits(), 1000);

  // Facturación. Créditos = ceil(coste x 1000 x 10).
  assert.equal((await client.call("POST", "/api/chat", { model: premium, message: "hola" })).status, 403, "Standard no usa Premium");
  const cases = [
    ["hola", { status: "settled", credits: 2, cost: 0.00012, source: "reported" }],
    ["coste0", { status: "settled", credits: 2, cost: 0.0002, source: "calculated" }],
    ["sincoste", { status: "settled", credits: 2, cost: 0.0002, source: "calculated" }],
    ["sinusage", { status: "settled", source: "estimated" }],
    ["vacio", { status: "review", credits: 0, cost: 0.0003 }],
    ["vacio0", { status: "review", credits: 0 }],
    ["e400", { status: "refunded", credits: 0, cost: 0 }],
    ["e401", { status: "refunded", credits: 0, cost: 0 }],
    ["e429", { status: "refunded", credits: 0, cost: 0 }],
    ["e500", { status: "review", credits: 0 }],
    ["cortado", { status: "review", credits: 0 }],
    ["excede", { status: "settled", cost: 5, source: "reported" }],
  ];
  let balance = 1000;
  for (const [message, wanted] of cases) {
    const r = await client.chat(std, message);
    expect(r, wanted, message);
    const failed = !["settled"].includes(wanted.status);
    assert.equal(r.text.includes('"type":"error"'), failed, `${message}: aviso de error`);
    const held = Number(sql(`select reserved_credits from public.usage_events where user_id='${client.id}' order by created_at desc limit 1`));
    balance -= r.status === "review" ? held : r.credits;
    assert.ok(r.credits <= held && held > 0, `${message}: nunca más que la reserva`);
    assert.equal(client.credits(), balance, `${message}: saldo`);
    sql(`update public.usage_events set created_at=created_at - interval '2 minutes' where user_id='${client.id}'`);
    sql("update public.usage_events set cost_usd=0.001 where cost_usd=5");
  }
  // Botón Detener.
  const abort = new AbortController();
  setTimeout(() => abort.abort(), 1500);
  await client.call("POST", "/api/chat", { model: std, message: "lento" }, { signal: abort.signal }).catch(() => {});
  for (let i = 0; i < 20 && client.last().status === "reserved"; i++) await new Promise((r) => setTimeout(r, 250));
  expect(client.last(), { status: "review" }, "Detener sin coste conocido");
  // Resolución: el cobro usa el coste indicado, una sola vez.
  const event = sql(`select id from public.usage_events where user_id='${client.id}' order by created_at desc limit 1`);
  const settle = (cost) => admin.call("PATCH", "/api/admin/usage", { usageId: event, action: "charge", note: "panel del proveedor", cost });
  assert.equal((await settle("")).status, 400, "cobrar exige un coste");
  assert.equal((await settle(-1)).status, 400);
  assert.equal((await settle(0.0001)).status, 200);
  assert.equal((await settle(0.0001)).status, 409, "resolución repetida");
  expect(client.last(), { status: "charged", credits: 1, cost: 0.0001, source: "admin" });

  // Avisos persistentes: el cliente ve el resultado, no los detalles internos.
  const info = JSON.parse((await client.call("GET", "/api/me")).text);
  assert.ok(info.inReview === 4 && info.held > 0 && info.unread >= 6, "avisos en /api/me");
  const panel = (await client.call("GET", "/panel")).text;
  for (const text of ["detuviste la respuesta", "Operación resuelta", "retenidos"]) assert.ok(panel.includes(text), text);
  assert.ok(!/panel del proveedor|5xx|coste desconocido/.test(panel), "detalle interno visible");
  assert.equal((await client.call("POST", "/api/notifications")).status, 200);
  assert.equal(JSON.parse((await client.call("GET", "/api/me")).text).unread, 0);

  // Envío repetido con el mismo identificador.
  const requestId = randomUUID();
  const repeated = await Promise.all([1, 2].map(() => client.call("POST", "/api/chat", { model: std, message: "hola", requestId })));
  assert.deepEqual(repeated.map((x) => x.status).sort(), [200, 409], "envío duplicado");

  // Precio vencido: con el proveedor caído se bloquean uso y ventas; al volver se recupera solo.
  const expire = () => sql("update public.ai_models set price_checked_at=now()-interval '25 hours', check_claimed_at=null where not is_demo");
  expire();
  services.seen.catalogDown = true;
  const kept = client.credits();
  assert.equal((await client.call("POST", "/api/chat", { model: std, message: "hola" })).status, 503, "precio vencido");
  assert.equal((await login("gratis2@prueba.dev").call("POST", "/api/chat", { model: free, message: "hola" })).status, 503, "precio vencido en el plan gratuito");
  assert.equal((await pay(client, pk, "OP4441")).status, 400, "paquete sin modelos utilizables");
  assert.ok((await client.call("GET", "/panel/recargar")).text.includes("Las recargas están en pausa"));
  assert.equal(client.credits(), kept);
  services.seen.catalogDown = false;
  expire();
  expect(await client.chat(std, "hola"), { status: "settled" }, "recuperación automática");
  await admin.call("POST", "/api/admin/models");

  // Cambio de multiplicador: lo ya vendido se cobra igual.
  await save("settings", { ...base, billing_multiplier: 40 });
  sql(`update public.usage_events set created_at=created_at - interval '2 minutes' where user_id='${client.id}'`);
  expect(await client.chat(std, "hola"), { status: "settled", credits: 2 }, "condiciones de la compra");
  await save("settings", base);

  // Gratuito: cinco mensajes, sexto bloqueado; rechazo no consume; presupuesto agotado.
  const guest = login("gratis@prueba.dev");
  expect(await guest.chat(free, "e400"), { status: "refunded" });
  for (let i = 0; i < 4; i++) expect(await guest.chat(free, "hola"), { status: "settled", credits: 0 });
  const race = await Promise.all([1, 2].map(() => guest.call("POST", "/api/chat", { model: free, message: "hola" })));
  assert.deepEqual(race.map((r) => r.status).sort(), [200, 429], "dos solicitudes por el último mensaje");
  assert.equal((await guest.call("POST", "/api/chat", { model: free, message: "hola" })).status, 429, "sexto mensaje");
  await save("settings", { ...base, free_monthly_budget_usd: 0 });
  const other = login("otro@prueba.dev");
  assert.equal((await other.call("POST", "/api/chat", { model: free, message: "hola" })).status, 402, "presupuesto gratuito agotado");
  expect(await client.chat(std, "hola"), { status: "settled" }, "el cliente de pago no se ve afectado");
  await save("settings", { ...base, global_concurrency: 1 });
  assert.equal((await other.call("POST", "/api/chat", { model: free, message: "hola" })).status, 503, "límite global con otra solicitud en curso");
  await save("settings", base);

  // Aislamiento y manipulación.
  const conversation = sql(`select id from public.conversations where user_id='${client.id}' limit 1`);
  assert.deepEqual(JSON.parse((await other.call("GET", `/api/conversations/${conversation}`)).text), { messages: [] }, "conversación ajena");
  assert.ok(JSON.parse((await client.call("GET", `/api/conversations/${conversation}`)).text).messages.length > 0);
  assert.equal((await other.call("POST", "/api/chat", { model: free, message: "x", conversationId: conversation })).status, 404);
  assert.equal((await client.call("POST", "/api/chat", { model: std, message: "x" }, { origin: "https://malo.example" })).status, 403, "otro origen");
  assert.equal((await other.call("GET", "/admin")).status, 404);
  assert.equal((await client.call("PATCH", "/api/admin/users", { userId: client.id, delta: 999, tier: "premium" })).status, 403);
  const rest = async (method, path, body) => (await fetch(`http://127.0.0.1:54321/rest/v1/${path}`, { method, headers: { apikey: "x", "content-type": "application/json",
    authorization: `Bearer ${jwt({ sub: client.id, role: "authenticated" })}` }, body: body && JSON.stringify(body) })).status;
  assert.equal(await rest("PATCH", `profiles?id=eq.${client.id}`, { role: "admin", credits: 99999 }), 403, "cambio de rol");
  assert.equal(await rest("PATCH", `credit_lots?user_id=eq.${client.id}`, { remaining: 1 }), 403, "lotes");
  assert.equal(await rest("GET", "usage_events?select=cost_usd"), 403, "costes internos");
  assert.equal(await rest("GET", "credit_lots?select=billing_multiplier"), 403, "condiciones internas");
  assert.equal(await rest("PATCH", "payment_requests?status=eq.rejected", { status: "approved" }), 403, "aprobar pagos");
  assert.equal(await rest("PATCH", "packages?active=eq.true", { price_pen: 0.01 }), 403, "precios");
  assert.equal(await rest("POST", "rpc/admin_update_user", { p_actor: admin.id, p_user: client.id, p_delta: 9, p_tier: "premium", p_blocked: null, p_daily: null }), 403);
  const me = await client.call("GET", "/api/me");
  assert.ok(!/sk-prueba|54400|service_role|cost_usd/.test(me.text), "datos internos en /api/me");
  for (const [user, path] of [[client, "/panel"], [client, "/panel/recargar"], [admin, "/admin"], [admin, "/admin/recargas"], [client, "/privacidad"], [client, "/condiciones"]])
    assert.equal((await user.call("GET", path)).status, 200, path);

  assert.ok(services.seen.routing.length > 15 && services.seen.routing.every((r) => r.ignore.includes("openrouter") && r.allow_fallbacks === false), "exclusión de OpenRouter");
  const late = await timeout;
  expect(late, { status: "review", credits: 0 }, "timeout");
  assert.equal(sql("select count(*) from public.profiles p where credits <> (select coalesce(sum(remaining),0) from public.credit_lots l where l.user_id=p.id)"), "0", "saldo = lotes");
}

async function broken() {
  const before = [client.credits(), sql("select count(*) from public.usage_events")];
  assert.equal((await client.call("POST", "/api/chat", { model: model("modelo"), message: "hola" })).status, 503);
  assert.equal((await pay(client, sql("select id from public.packages where name='Std'"), "OP5551")).status, 409, "sin servicio no se vende");
  assert.deepEqual([client.credits(), sql("select count(*) from public.usage_events")], before);
  assert.equal((await admin.call("GET", "/api/admin/models?id=modelo")).status, 200, "el catálogo se consulta antes de autorizar la venta");
}

async function demo() {
  const before = client.credits();
  expect(await client.chat(model("demo-pro"), "hola"), { status: "settled", credits: 0, cost: 0 });
  assert.equal((await pay(client, sql("select id from public.packages where name='Std'"), "OP5552")).status, 409);
  assert.equal(client.credits(), before, "la demostración no descuenta");
}

try {
  await { live, broken, demo }[mode]();
  console.log(`OK: integración (${mode})`);
} catch (error) {
  console.error(error);
  process.exitCode = 1;
} finally {
  services.stop();
}
