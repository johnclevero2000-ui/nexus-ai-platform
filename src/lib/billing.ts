import "server-only";
import type { ChatMessage } from "./ai/types";

export const costUsd = (inputPer1M: number, outputPer1M: number, promptTokens: number, completionTokens: number) =>
  (promptTokens * inputPer1M + completionTokens * outputPer1M) / 1_000_000;

/** Cota superior: un token ocupa al menos un byte, más el formato de cada mensaje. */
export const maxPromptTokens = (messages: ChatMessage[]) =>
  messages.reduce((sum, m) => sum + Buffer.byteLength(typeof m.content === "string" ? m.content : JSON.stringify(m.content)) + 8, 16);
