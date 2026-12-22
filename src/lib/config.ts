import "server-only";

export type ModelInfo = { id: string; label: string; inputPer1M: number; outputPer1M: number };
export type AiConfig = {
  provider: string;
  demo: boolean;
  demoReason?: string;
  baseUrl: string;
  apiKey: string;
  models: ModelInfo[];
};

export const CREDITS_PER_USD = 1000;

/** Número no negativo de una variable de entorno; vacío = fallback, inválido = invalid. */
function num(raw: string | undefined, fallback: number, invalid = fallback): number {
  if (raw === undefined || raw.trim() === "") return fallback;
  const n = Number(raw);
  return Number.isFinite(n) && n >= 0 ? n : invalid;
}

export const limits = () => ({
  // Un valor inválido bloquea el gasto (0) en lugar de ampliarlo.
  monthlyUsd: num(process.env.MONTHLY_SPEND_LIMIT_USD, 10, 0),
  perMinute: Math.floor(num(process.env.RATE_LIMIT_PER_MINUTE, 10)),
  maxOutputTokens: Math.min(4096, Math.max(64, Math.floor(num(process.env.MAX_OUTPUT_TOKENS, 1024)))),
  maxInputChars: 8000,
  maxHistoryChars: 24000,
  maxHistoryMessages: 20,
});

const DEMO_MODELS: ModelInfo[] = [
  { id: "demo-fast", label: "Nexus Demo · Rápido", inputPer1M: 0, outputPer1M: 0 },
  { id: "demo-pro", label: "Nexus Demo · Pro", inputPer1M: 0, outputPer1M: 0 },
];

const BASE_URLS: Record<string, string> = {
  openrouter: "https://openrouter.ai/api/v1",
  "openai-compatible": "",
  openuncensored: "", // requiere AI_BASE_URL explícita
};

/** Sin precio explícito y mayor que cero no hay modelo: un precio supuesto o nulo anularía el presupuesto. */
function priced(id: unknown, label: unknown, input: unknown, output: unknown): ModelInfo[] {
  const ok = (v: unknown): v is number => typeof v === "number" && Number.isFinite(v) && v > 0;
  return typeof id === "string" && id && ok(input) && ok(output)
    ? [{ id, label: typeof label === "string" && label ? label : id, inputPer1M: input, outputPer1M: output }]
    : [];
}

function parseModels(): ModelInfo[] {
  if (process.env.AI_MODELS) {
    try {
      const list: unknown = JSON.parse(process.env.AI_MODELS);
      return Array.isArray(list) ? list.flatMap((m) => priced(m?.id, m?.label, m?.inputPer1M, m?.outputPer1M)) : [];
    } catch {
      return [];
    }
  }
  const id = process.env.AI_MODEL?.trim();
  return priced(id, id, num(process.env.AI_INPUT_USD_PER_1M, 0), num(process.env.AI_OUTPUT_USD_PER_1M, 0));
}

function validBaseUrl(value: string): boolean {
  try {
    const url = new URL(value);
    return url.protocol === "https:" || (url.protocol === "http:" && ["localhost", "127.0.0.1"].includes(url.hostname));
  } catch {
    return false;
  }
}

export function aiConfig(): AiConfig {
  const provider = (process.env.AI_PROVIDER || "demo").trim().toLowerCase();
  const baseUrl = (process.env.AI_BASE_URL || BASE_URLS[provider] || "").replace(/\/+$/, "");
  const apiKey = process.env.AI_API_KEY || "";
  const models = parseModels();
  const demo = (demoReason: string): AiConfig => ({
    provider: "demo", demo: true, demoReason, baseUrl: "", apiKey: "", models: DEMO_MODELS,
  });

  if (provider === "demo") return demo("No hay un proveedor de IA configurado.");
  if (!(provider in BASE_URLS)) return demo("AI_PROVIDER no reconocido.");
  if (!apiKey || !validBaseUrl(baseUrl) || models.length === 0) return demo("Configuración de API o precios de modelo incompletos.");
  if (process.env.AI_PROVIDER_AUTHORIZED !== "true") return demo("Proveedor pendiente de autorización.");
  // Requisito aparte: poder usar la API no implica permiso para distribuirla comercialmente.
  if (process.env.AI_COMMERCIAL_USE_AUTHORIZED !== "true") return demo("Falta la autorización de uso comercial del proveedor.");
  return { provider, demo: false, baseUrl, apiKey, models };
}
