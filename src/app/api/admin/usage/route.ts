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
  const cost = body.cost === undefined || body.cost === "" ? null : Number(body.cost);
  if (cost !== null && !(cost > 0 && cost <= 1000)) return fail("Coste inválido.", 400);
  const { error } = await adminClient().rpc("resolve_usage", {
    p_actor: actor.id, p_id: body.usageId, p_action: body.action, p_note: note, p_cost: cost,
  });
  if (!error) return Response.json({ ok: true });
  if (error.message === "COST_REQUIRED") return fail("Indica el coste que cobró el proveedor.", 400);
  return error.message === "NOT_PENDING" ? fail("La operación ya estaba resuelta.", 409) : fail("No se pudo resolver", 400);
}
