import { getProfile } from "@/lib/auth";
import { fail, isUuid, readJson, sameOrigin } from "@/lib/http";
import { adminClient } from "@/lib/supabase/server";

const optionalInt = (v: unknown, min: number, max: number) =>
  v === undefined || (Number.isInteger(v) && (v as number) >= min && (v as number) <= max);

export async function PATCH(request: Request) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const actor = await getProfile();
  if (!actor || actor.role !== "admin" || actor.is_blocked) return fail("No autorizado", 403);
  const body = await readJson(request, 2000);
  if (!body || !isUuid(body.userId) || !optionalInt(body.delta, -1_000_000, 1_000_000) ||
      !optionalInt(body.dailyLimit, 0, 10_000) || !["boolean", "undefined"].includes(typeof body.blocked)) {
    return fail("Datos inválidos", 400);
  }
  // La función SQL vuelve a comprobar el rol del actor y deja registro en el libro.
  const { error } = await adminClient().rpc("admin_update_user", {
    p_actor: actor.id, p_user: body.userId, p_delta: body.delta ?? 0, p_tier: typeof body.tier === "string" ? body.tier : null,
    p_blocked: body.blocked ?? null, p_daily: body.dailyLimit ?? null,
  });
  const known: Record<string, string> = { SELF_BLOCK: "No puedes bloquearte", ECONOMICS_REQUIRED: "Configura primero la economía de créditos" };
  return error ? fail(known[error.message] ?? "No se pudo actualizar", 400) : Response.json({ ok: true });
}
