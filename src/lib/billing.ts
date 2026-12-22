import "server-only";
import { CREDITS_PER_USD, type ModelInfo } from "./config";
import type { ChatMessage } from "./ai/types";

export const costUsd = (model: ModelInfo, promptTokens: number, completionTokens: number) =>
  (promptTokens * model.inputPer1M + completionTokens * model.outputPer1M) / 1_000_000;

export const creditsFor = (cost: number) => Math.max(1, Math.ceil(cost * CREDITS_PER_USD - 1e-9));

/** Cota superior: un token ocupa al menos un byte, más el formato de cada mensaje. */
export const maxPromptTokens = (messages: ChatMessage[]) =>
  messages.reduce((sum, m) => sum + Buffer.byteLength(typeof m.content === "string" ? m.content : JSON.stringify(m.content)) + 8, 16);
