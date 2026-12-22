import "server-only";

export type AiConfig = { provider: string; demo: boolean; demoReason?: string; baseUrl: string; apiKey: string };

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

const BASE_URLS: Record<string, string> = {
  "openai-compatible": "",
  openuncensored: "", // requiere AI_BASE_URL explícita
};

function validBaseUrl(value: string): boolean {
  try {
    const url = new URL(value);
    return url.protocol === "https:" || (url.protocol === "http:" && ["localhost", "127.0.0.1"].includes(url.hostname));
  } catch {
    return false;
  }
}

/** Los modelos, precios y límites de salida de cada modelo viven en la tabla ai_models. */
export function aiConfig(): AiConfig {
  const provider = (process.env.AI_PROVIDER || "demo").trim().toLowerCase();
  const baseUrl = (process.env.AI_BASE_URL || BASE_URLS[provider] || "").replace(/\/+$/, "");
  const apiKey = process.env.AI_API_KEY || "";
  const demo = (demoReason: string): AiConfig => ({ provider: "demo", demo: true, demoReason, baseUrl: "", apiKey: "" });

  if (provider === "demo") return demo("No hay un proveedor de IA configurado.");
  if (!(provider in BASE_URLS)) return demo("AI_PROVIDER no reconocido.");
  if (!apiKey || !validBaseUrl(baseUrl)) return demo("Configuración de API incompleta.");
  if (process.env.AI_PROVIDER_AUTHORIZED !== "true") return demo("Proveedor pendiente de autorización.");
  // Requisito aparte: poder usar la API no implica permiso para distribuirla comercialmente.
  if (process.env.AI_COMMERCIAL_USE_AUTHORIZED !== "true") return demo("Falta la autorización de uso comercial del proveedor.");
  return { provider, demo: false, baseUrl, apiKey };
}
