import "server-only";
import type { AiConfig } from "@/lib/config";
import { demoProvider } from "./demo";
import { openUncensored } from "./openuncensored";
import type { ChatProvider } from "./types";

/** Punto único para añadir proveedores con protocolos distintos. */
export function getProvider(config: AiConfig): ChatProvider {
  return config.demo ? demoProvider : openUncensored(config.baseUrl, config.apiKey);
}
