import "server-only";
import type { AiConfig } from "@/lib/config";

async function get(config: AiConfig, path: string): Promise<unknown> {
  const response = await fetch(`${config.baseUrl}${path}`, {
    headers: { Authorization: `Bearer ${config.apiKey}` },
    redirect: "error",
    cache: "no-store",
    signal: AbortSignal.timeout(15_000),
  });
  if (!response.ok) throw new Error(`El proveedor respondió ${response.status}`);
  return response.json();
}

export async function listModels(config: AiConfig): Promise<string[]> {
  const body = (await get(config, "/models")) as { data?: { id?: unknown }[] };
  return (body.data ?? []).flatMap((m) => (typeof m.id === "string" ? [m.id] : []));
}

export type ModelPrices = { input: number; output: number; providers: string[] };

/**
 * Precio más caro (USD por millón) entre los proveedores que pueden atender el modelo, sin OpenRouter:
 * cubre el fallback. Si algún precio falta, devuelve null (no se puede reservar con seguridad).
 */
export async function modelPrices(config: AiConfig, id: string): Promise<ModelPrices | null> {
  const body = (await get(config, `/models/${encodeURIComponent(id)}`)) as {
    providers?: { name?: unknown; configured?: boolean; pricing?: { input_per_mtok?: unknown; output_per_mtok?: unknown } }[];
  };
  const usable = (body.providers ?? []).filter((p) => p.configured !== false && !/openrouter/i.test(String(p.name)));
  const prices = usable.map((p) => [Number(p.pricing?.input_per_mtok), Number(p.pricing?.output_per_mtok)]);
  if (prices.length === 0 || prices.some(([i, o]) => !(i > 0 && o > 0))) return null;
  return {
    input: Math.max(...prices.map(([i]) => i)),
    output: Math.max(...prices.map(([, o]) => o)),
    providers: usable.map((p) => String(p.name)),
  };
}
