import "server-only";

export type AiConfig = { provider: string; demo: boolean; unavailable?: string; baseUrl: string; apiKey: string };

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

export const OPENUNCENSORED_URL = "https://api.openuncensored.com/v1";

/** Solo en desarrollo se admite un servidor local de pruebas. */
function allowedBaseUrl(value: string): boolean {
  if (value === OPENUNCENSORED_URL) return true;
  try {
    const url = new URL(value);
    return process.env.NODE_ENV !== "production" && url.protocol === "http:" && ["localhost", "127.0.0.1"].includes(url.hostname);
  } catch {
    return false;
  }
}

/**
 * demo: solo si no se ha pedido un proveedor real. Un proveedor real mal configurado
 * deja el servicio no disponible; nunca pasa a responder con simulaciones.
 */
export function aiConfig(): AiConfig {
  const provider = (process.env.AI_PROVIDER ?? "").trim().toLowerCase();
  const apiKey = process.env.AI_API_KEY || "";
  const baseUrl = (process.env.AI_BASE_URL || OPENUNCENSORED_URL).replace(/\/+$/, "");
  // Sin credenciales válidas no se conservan; con ellas, el administrador puede consultar el catálogo (sin consumo).
  const unavailable = (reason: string, ready = false): AiConfig =>
    ({ provider: "none", demo: false, unavailable: reason, baseUrl: ready ? baseUrl : "", apiKey: ready ? apiKey : "" });

  if (provider === "demo" || (!provider && !apiKey)) {
    return { provider: "demo", demo: true, baseUrl: "", apiKey: "" };
  }
  if (provider !== "openuncensored") return unavailable("AI_PROVIDER debe ser openuncensored o demo.");
  if (!apiKey) return unavailable("Falta AI_API_KEY.");
  if (!allowedBaseUrl(baseUrl)) return unavailable("AI_BASE_URL no permitida.");
  if (process.env.AI_PROVIDER_AUTHORIZED !== "true") return unavailable("Proveedor pendiente de autorización.", true);
  // Requisito aparte: poder usar la API no implica permiso para distribuirla comercialmente.
  if (process.env.AI_COMMERCIAL_USE_AUTHORIZED !== "true") return unavailable("Falta la autorización de uso comercial del proveedor.", true);
  return { provider, demo: false, baseUrl, apiKey };
}

/** Consultar modelos y precios no genera consumo: basta con tener credenciales. */
export const catalogReady = (config: AiConfig) => !config.demo && Boolean(config.apiKey);
