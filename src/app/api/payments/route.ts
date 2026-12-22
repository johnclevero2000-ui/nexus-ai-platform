import { getProfile } from "@/lib/auth";
import { refreshModels } from "@/lib/ai/catalog";
import { aiConfig } from "@/lib/config";
import { fail, isUuid, readJson, sameOrigin } from "@/lib/http";
import { PAYMENT_ERRORS } from "@/lib/payments";
import { adminClient } from "@/lib/supabase/server";

/** Solicitud de recarga del propio usuario. No acredita nada. */
export async function POST(request: Request) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const profile = await getProfile();
  if (!profile) return fail("No autenticado", 401);
  const config = aiConfig();
  if (config.demo || config.unavailable) return fail(config.demo ? PAYMENT_ERRORS.DEMO_MODE : PAYMENT_ERRORS.UNAVAILABLE, 409);
  const body = await readJson(request, 2000);
  if (!body || !isUuid(body.packageId) || typeof body.operation !== "string" || !Number.isFinite(Number(body.amount))) {
    return fail("Datos inválidos", 400);
  }
  await refreshModels(config);
  const { error } = await adminClient().rpc("create_payment_request", {
    p_user: profile.id, p_demo: config.demo,
    p: { package_id: body.packageId, amount_pen: String(body.amount), yape_operation: body.operation },
  });
  return error ? fail(PAYMENT_ERRORS[error.message] ?? "No se pudo registrar la solicitud.", 400) : Response.json({ ok: true });
}
