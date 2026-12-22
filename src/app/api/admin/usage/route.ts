import { getProfile } from "@/lib/auth";
import { fail, isUuid, readJson, sameOrigin } from "@/lib/http";
import { adminClient } from "@/lib/supabase/server";

export async function PATCH(request: Request) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const actor = await getProfile();
  if (!actor || actor.role !== "admin" || actor.is_blocked) return fail("No autorizado", 403);
  const body = await readJson(request, 4000);
  const note = typeof body?.note === "string" ? body.note.trim() : "";
  if (!body || !isUuid(body.usageId) || !["refund", "charge", "waive"].includes(body.action as string) || !note || note.length > 500) {
    return fail("Datos inválidos: indica la acción y el motivo.", 400);
  }
  const { error } = await adminClient().rpc("resolve_usage", {
    p_actor: actor.id, p_id: body.usageId, p_action: body.action, p_note: note,
  });
  if (!error) return Response.json({ ok: true });
  return error.message === "NOT_PENDING" ? fail("La operación ya estaba resuelta.", 409) : fail("No se pudo resolver", 400);
}
