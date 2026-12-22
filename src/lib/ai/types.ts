export type ContentPart = { type: "text"; text: string } | { type: "image_url"; image_url: { url: string } };
export type ChatMessage = { role: "system" | "user" | "assistant"; content: string | ContentPart[] };
export type ChatRequest = { model: string; messages: ChatMessage[]; maxTokens: number; signal: AbortSignal; economy?: boolean };
export type ProviderEvent =
  | { type: "delta"; text: string }
  | { type: "usage"; promptTokens: number; completionTokens: number; costUsd?: number; estimated?: boolean };

export interface ChatProvider {
  stream(request: ChatRequest): AsyncGenerator<ProviderEvent>;
}

/** billable=false garantiza que el proveedor no cobró la petición. */
export class ProviderError extends Error {
  constructor(message: string, readonly billable: boolean) {
    super(message);
  }
}
