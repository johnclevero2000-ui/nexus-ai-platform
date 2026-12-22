import "server-only";
import type { ChatMessage } from "./ai/types";

/** Cota superior: un token ocupa al menos un byte, más el formato de cada mensaje. */
export const maxPromptTokens = (messages: ChatMessage[]) =>
  messages.reduce((sum, m) => sum + Buffer.byteLength(typeof m.content === "string" ? m.content : JSON.stringify(m.content)) + 8, 16);

/** Estimación cuando el proveedor no informa tokens: 1 token cada 3 bytes (algo por encima de lo habitual). */
export const estimateTokens = (bytes: number) => Math.ceil(bytes / 3);
