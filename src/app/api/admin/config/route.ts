import { modelPrices } from "@/lib/ai/catalog";
import { getProfile } from "@/lib/auth";
import { aiConfig } from "@/lib/config";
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
};

/** Un modelo real solo se activa si el proveedor lo ofrece y los precios cubren el fallback. */
async function checkModel(data: Record<string, unknown>): Promise<string | null> {
  const config = aiConfig();
  if (config.demo || config.unavailable) return "Configura OpenUncensored antes de activar modelos reales.";
  const prices = await modelPrices(config, String(data.provider_model ?? "").trim()).catch(() => null);
  if (!prices) return "El proveedor no confirma ese modelo o no publica todos sus precios.";
  if (!(Number(data.input_usd_per_1m) >= prices.input && Number(data.output_usd_per_1m) >= prices.output))
    return `Los precios deben ser al menos ${prices.input} (entrada) y ${prices.output} (salida), por los proveedores alternativos.`;
  return null;
}

/** La base de datos valida los datos y vuelve a comprobar el rol. El actor sale de la sesión. */
export async function POST(request: Request) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const actor = await getProfile();
  if (!actor || actor.role !== "admin" || actor.is_blocked) return fail("No autorizado", 403);
  const body = await readJson(request, 8000);
  const kind = String(body?.kind);
  if (!Object.hasOwn(ACTIONS, kind) || !body?.data || typeof body.data !== "object") return fail("Datos inválidos", 400);
  const data = body.data as Record<string, unknown>;
  if (kind === "model" && data.active === true) {
    const problem = await checkModel(data);
    if (problem) return fail(problem, 400);
  }
  const { error } = await adminClient().rpc(ACTIONS[kind], { p_actor: actor.id, p: data });
  return error ? fail(ERRORS[error.message] ?? "Datos inválidos o incompletos.", 400) : Response.json({ ok: true });
}
