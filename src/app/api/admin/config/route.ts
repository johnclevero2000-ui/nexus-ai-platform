import { checkModel, type ModelCheck } from "@/lib/ai/catalog";
import { getProfile } from "@/lib/auth";
import { aiConfig, catalogReady } from "@/lib/config";
import { fail, readJson, sameOrigin } from "@/lib/http";
import { adminClient } from "@/lib/supabase/server";

const ACTIONS: Record<string, string> = {
  settings: "admin_save_settings",
  model: "admin_save_model",
  package: "admin_save_package",
};
const ERRORS: Record<string, string> = {
  NOT_VERIFIED: "Marca la verificación antes de activar el modelo.",
  FREE_TOO_EXPENSIVE: "El precio supera el máximo permitido para modelos gratuitos.",
  NOT_AVAILABLE: "El proveedor no confirma que ese modelo esté disponible.",
  PRICE_TOO_LOW: "Los precios deben cubrir la ruta más cara del proveedor. Consúltalos en el catálogo.",
  ECONOMICS_REQUIRED: "Configura multiplicador, tipo de cambio y margen mínimo antes de activar paquetes.",
  NO_MODELS: "No hay ningún modelo disponible, con precio vigente, del nivel de este paquete.",
  LOW_MARGIN: "El paquete no alcanza el margen bruto mínimo configurado.",
};

/** La base de datos valida los datos y vuelve a comprobar el rol. El actor sale de la sesión. */
export async function POST(request: Request) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const actor = await getProfile();
  if (!actor || actor.role !== "admin" || actor.is_blocked) return fail("No autorizado", 403);
  const body = await readJson(request, 8000);
  const kind = String(body?.kind);
  if (!Object.hasOwn(ACTIONS, kind) || !body?.data || typeof body.data !== "object") return fail("Datos inválidos", 400);
  const data = body.data as Record<string, unknown>;
  const args: { p_actor: string; p: object; p_check?: ModelCheck } = { p_actor: actor.id, p: data };
  if (kind === "model" && data.active === true) {
    const config = aiConfig();
    if (!catalogReady(config)) return fail("Configura OpenUncensored antes de activar modelos reales.", 400);
    // Los precios comprobados salen siempre del proveedor, nunca del formulario.
    const check = await checkModel(config, String(data.provider_model ?? "").trim()).catch(() => null);
    if (!check) return fail("El proveedor no confirma ese modelo o no publica todos sus precios.", 400);
    args.p_check = check;
  }
  const { error } = await adminClient().rpc(ACTIONS[kind], args);
  return error ? fail(ERRORS[error.message] ?? "Datos inválidos o incompletos.", 400) : Response.json({ ok: true });
}
