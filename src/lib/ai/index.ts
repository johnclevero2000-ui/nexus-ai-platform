import "server-only";
import type { AiConfig } from "@/lib/config";
import { demoProvider } from "./demo";
import { openAiCompatible } from "./openai-compatible";
import type { ChatProvider } from "./types";

/** Punto único para añadir proveedores con protocolos distintos. */
export function getProvider(config: AiConfig): ChatProvider {
  return config.demo ? demoProvider : openAiCompatible(config.baseUrl, config.apiKey);
}
