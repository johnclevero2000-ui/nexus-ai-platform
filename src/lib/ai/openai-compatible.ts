import "server-only";
import { ProviderError, type ChatProvider } from "./types";

export function openAiCompatible(baseUrl: string, apiKey: string): ChatProvider {
  return {
    async *stream({ model, messages, maxTokens, signal }) {
      const response = await fetch(`${baseUrl}/chat/completions`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: `Bearer ${apiKey}` },
        body: JSON.stringify({ model, messages, max_tokens: maxTokens, stream: true, stream_options: { include_usage: true } }),
        redirect: "error",
        signal,
      });
      if (!response.ok || !response.body) {
        await response.body?.cancel();
        // El cuerpo del error no se propaga: podría repetir el prompt o datos sensibles.
        throw new ProviderError(`El proveedor respondió ${response.status}`, response.status >= 500);
      }

      const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
      let buffer = "";
      try {
        for (;;) {
          const { done, value } = await reader.read();
          if (done) return;
          buffer += value;
          const lines = buffer.split("\n");
          buffer = lines.pop() ?? "";
          for (const line of lines) {
            if (!line.startsWith("data:")) continue;
            const data = line.slice(5).trim();
            if (data === "[DONE]") return;
            let json;
            try {
              json = JSON.parse(data);
            } catch {
              continue;
            }
            if (json.error) throw new ProviderError("El proveedor devolvió un error", true);
            const text = json.choices?.[0]?.delta?.content;
            if (typeof text === "string" && text) yield { type: "delta", text };
            if (json.usage) {
              yield {
                type: "usage",
                promptTokens: Number(json.usage.prompt_tokens) || 0,
                completionTokens: Number(json.usage.completion_tokens) || 0,
                costUsd: typeof json.usage.cost === "number" ? json.usage.cost : undefined,
              };
            }
          }
        }
      } finally {
        await reader.cancel().catch(() => {});
      }
    },
  };
}
