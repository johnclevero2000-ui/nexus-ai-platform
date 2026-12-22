import { getProfile } from "@/lib/auth";
import { fail, readJson, sameOrigin } from "@/lib/http";
import { adminClient } from "@/lib/supabase/server";

const ACTIONS: Record<string, string> = {
  settings: "admin_save_settings",
  model: "admin_save_model",
  package: "admin_save_package",
  payment: "approve_yape_payment",
};
const ERRORS: Record<string, string> = {
  NOT_VERIFIED: "Marca la verificación antes de activar el modelo.",
  FREE_TOO_EXPENSIVE: "El precio supera el máximo permitido para modelos gratuitos.",
  DUPLICATE_PAYMENT: "Esa operación Yape ya fue acreditada.",
  AMOUNT_MISMATCH: "El importe no coincide con el precio del paquete.",
  PACKAGE_UNAVAILABLE: "Paquete no disponible.",
  NOT_FOUND: "No existe un usuario con ese correo.",
};

/** La base de datos valida los datos y vuelve a comprobar el rol. El actor sale de la sesión. */
export async function POST(request: Request) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const actor = await getProfile();
  if (!actor || actor.role !== "admin" || actor.is_blocked) return fail("No autorizado", 403);
  const body = await readJson(request, 8000);
  const kind = String(body?.kind);
  if (!Object.hasOwn(ACTIONS, kind) || !body?.data || typeof body.data !== "object") return fail("Datos inválidos", 400);
  const { error } = await adminClient().rpc(ACTIONS[kind], { p_actor: actor.id, p: body.data });
  return error ? fail(ERRORS[error.message] ?? "Datos inválidos o incompletos.", 400) : Response.json({ ok: true });
}
