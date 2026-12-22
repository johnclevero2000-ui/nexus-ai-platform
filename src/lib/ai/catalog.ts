import "server-only";
import type { AiConfig } from "@/lib/config";

/** null = el proveedor no conoce el recurso. Un fallo de red o del servicio lanza un error. */
async function get(config: AiConfig, path: string): Promise<unknown> {
  const response = await fetch(`${config.baseUrl}${path}`, {
    headers: { Authorization: `Bearer ${config.apiKey}` },
    redirect: "error",
    cache: "no-store",
    signal: AbortSignal.timeout(15_000),
  });
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`El proveedor respondió ${response.status}`);
  return response.json();
}

export async function listModels(config: AiConfig): Promise<string[]> {
  const body = (await get(config, "/models")) as { data?: { id?: unknown }[] } | null;
  return (body?.data ?? []).flatMap((m) => (typeof m.id === "string" ? [m.id] : []));
}

/** Precios en USD por millón de la ruta más cara. Es lo que recibe la base de datos como p_check. */
export type ModelCheck = { input: number; output: number; routes: string; available: boolean };

/**
 * Consulta de solo lectura: no genera consumo. Precio más caro entre los proveedores que pueden atender el
 * modelo, sin OpenRouter: cubre el fallback. Si algún precio falta o no es positivo devuelve null.
 * available exige que el proveedor lo declare y que haya al menos una ruta en línea: que exista el
 * identificador no basta.
 */
export async function checkModel(config: AiConfig, id: string): Promise<ModelCheck | null> {
  if (!id) return null;
  const body = (await get(config, `/models/${encodeURIComponent(id)}`)) as {
    available?: unknown;
    providers?: { name?: unknown; status?: unknown; configured?: boolean; pricing?: { input_per_mtok?: unknown; output_per_mtok?: unknown } }[];
  } | null;
  const usable = (body?.providers ?? []).filter((p) => p.configured !== false && !/openrouter/i.test(String(p.name)));
  const prices = usable.map((p) => [Number(p.pricing?.input_per_mtok), Number(p.pricing?.output_per_mtok)]);
  if (prices.length === 0 || prices.some(([i, o]) => !(i > 0 && o > 0 && Number.isFinite(i + o)))) return null;
  // La base guarda 6 decimales: se redondea hacia arriba para no quedar por debajo del precio real.
  const max = (values: number[]) => Math.ceil(Math.max(...values) * 1e6 - 1e-6) / 1e6;
  return {
    input: max(prices.map(([i]) => i)),
    output: max(prices.map(([, o]) => o)),
    routes: usable.map((p) => String(p.name)).join(", ").slice(0, 500),
    available: body?.available === true && usable.some((p) => p.status === "online"),
  };
}
