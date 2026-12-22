import { checkModel, listModels } from "@/lib/ai/catalog";
import { getProfile } from "@/lib/auth";
import { aiConfig, catalogReady } from "@/lib/config";
import { fail, sameOrigin } from "@/lib/http";
import { adminClient } from "@/lib/supabase/server";

const NOT_READY = "Configura AI_API_KEY de OpenUncensored para consultar su catálogo.";

/** Consulta de solo lectura del catálogo del proveedor: no genera consumo. */
export async function GET(request: Request) {
  const actor = await getProfile();
  if (!actor || actor.role !== "admin" || actor.is_blocked) return fail("No autorizado", 403);
  const config = aiConfig();
  if (!catalogReady(config)) return fail(NOT_READY, 409);
  const id = new URL(request.url).searchParams.get("id")?.trim();
  if (id && id.length > 200) return fail("Identificador inválido", 400);
  try {
    if (!id) return Response.json({ models: await listModels(config) });
    return Response.json({ prices: await checkModel(config, id) });
  } catch {
    return fail("No se pudo consultar el catálogo del proveedor.", 502);
  }
}

/** Vuelve a comprobar precios y disponibilidad de los modelos cargados. Tampoco genera consumo. */
export async function POST(request: Request) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const actor = await getProfile();
  if (!actor || actor.role !== "admin" || actor.is_blocked) return fail("No autorizado", 403);
  const config = aiConfig();
  if (!catalogReady(config)) return fail(NOT_READY, 409);
  const db = adminClient();
  const { data: models, error } = await db.from("ai_models").select("id, provider_model, active").eq("is_demo", false);
  if (error) return fail("No se pudieron leer los modelos.", 500);
  const result = { checked: 0, failed: 0, deactivated: 0 };
  for (const model of models) {
    try {
      const check = await checkModel(config, model.provider_model);
      const { data: active, error: saveError } = await db.rpc("admin_check_model", { p_actor: actor.id, p_model: model.id, p_check: check });
      if (saveError) throw saveError;
      result.checked++;
      if (model.active && !active) result.deactivated++;
    } catch {
      // Un fallo de red no cambia el modelo: sus precios quedan como desactualizados.
      result.failed++;
    }
  }
  return Response.json(result);
}
