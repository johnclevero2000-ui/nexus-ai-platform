import { getProfile } from "@/lib/auth";
import { aiConfig } from "@/lib/config";
import { fail, isUuid, readJson, sameOrigin } from "@/lib/http";
import { PAYMENT_ERRORS } from "@/lib/payments";
import { adminClient } from "@/lib/supabase/server";

export async function PATCH(request: Request) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const actor = await getProfile();
  if (!actor || actor.role !== "admin" || actor.is_blocked) return fail("No autorizado", 403);
  const body = await readJson(request, 4000);
  if (!body || !isUuid(body.id) || typeof body.approve !== "boolean") return fail("Datos inválidos", 400);
  const config = aiConfig();
  const demo = config.demo || Boolean(config.unavailable);
  if (body.approve && demo) return fail(config.demo ? PAYMENT_ERRORS.DEMO_MODE : PAYMENT_ERRORS.UNAVAILABLE, 409);
  const { error } = await adminClient().rpc("resolve_payment_request", {
    p_actor: actor.id, p_demo: demo,
    p: { id: body.id, approve: body.approve, reason: String(body.reason ?? ""), amount_pen: String(body.amount ?? "") || null },
  });
  return error ? fail(PAYMENT_ERRORS[error.message] ?? "No se pudo resolver.", error.message === "NOT_PENDING" ? 409 : 400) : Response.json({ ok: true });
}
