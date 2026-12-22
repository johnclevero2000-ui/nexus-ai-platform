import { createHmac } from "node:crypto";
import { isIPv6 } from "node:net";

export const fail = (error: string, status: number) => Response.json({ error }, { status });

/** Rechaza mutaciones desde otro origen (CSRF). */
export function sameOrigin(request: Request): boolean {
  const origin = request.headers.get("origin");
  const host = request.headers.get("x-forwarded-host") ?? request.headers.get("host");
  if (!origin || !host) return false;
  try {
    return new URL(origin).host === host;
  } catch {
    return false;
  }
}

export const isUuid = (v: unknown): v is string =>
  typeof v === "string" && /^[0-9a-f]{8}-([0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(v);

/** Lee JSON con un tope de tamaño; null si es inválido o excede el límite. */
export async function readJson(request: Request, maxBytes = 64_000): Promise<Record<string, unknown> | null> {
  if (!request.body) return null;
  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let size = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.byteLength;
    if (size > maxBytes) {
      await reader.cancel();
      return null;
    }
    chunks.push(value);
  }
  try {
    const json: unknown = JSON.parse(Buffer.concat(chunks).toString("utf8"));
    return json && typeof json === "object" ? (json as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

/**
 * Huella de la red del cliente (IPv4, o /64 en IPv6) para limitar altas masivas. No se guarda la IP.
 * Usa la última dirección de X-Forwarded-For: la que añade el proxy de confianza.
 */
export function clientHash(request: Request): string | null {
  let ip = request.headers.get("x-forwarded-for")?.split(",").at(-1)?.trim().replace(/^::ffff:/i, "") ?? "";
  const secret = process.env.SUPABASE_SERVICE_ROLE_KEY;
  if (!ip || !secret) return null;
  if (isIPv6(ip)) {
    const [head, tail] = ip.toLowerCase().split("::");
    const left = head ? head.split(":") : [];
    const right = tail ? tail.split(":") : [];
    const full = tail === undefined ? left : [...left, ...Array(Math.max(0, 8 - left.length - right.length)).fill("0"), ...right];
    ip = full.slice(0, 4).map((h) => h.replace(/^0+(?=.)/, "")).join(":");
  }
  return createHmac("sha256", secret).update(ip).digest("hex");
}
