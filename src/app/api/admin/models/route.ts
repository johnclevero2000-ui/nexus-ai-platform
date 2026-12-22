import { listModels, modelPrices } from "@/lib/ai/catalog";
import { getProfile } from "@/lib/auth";
import { aiConfig } from "@/lib/config";
import { fail } from "@/lib/http";

/** Consulta de solo lectura del catálogo del proveedor. */
export async function GET(request: Request) {
  const actor = await getProfile();
  if (!actor || actor.role !== "admin" || actor.is_blocked) return fail("No autorizado", 403);
  const config = aiConfig();
  if (config.demo || config.unavailable) return fail("Configura OpenUncensored para consultar su catálogo.", 409);
  const id = new URL(request.url).searchParams.get("id")?.trim();
  if (id && id.length > 200) return fail("Identificador inválido", 400);
  try {
    if (!id) return Response.json({ models: await listModels(config) });
    return Response.json({ prices: await modelPrices(config, id) });
  } catch {
    return fail("No se pudo consultar el catálogo del proveedor.", 502);
  }
}
