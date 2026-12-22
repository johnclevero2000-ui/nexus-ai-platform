import "server-only";
import { ProviderError, type ChatProvider } from "./types";

/** Fallos de conexión: la petición no llegó al proveedor. */
const NOT_SENT = /^(ECONNREFUSED|ENOTFOUND|EAI_AGAIN|ENETUNREACH|EHOSTUNREACH|UND_ERR_CONNECT_TIMEOUT|CERT_|DEPTH_ZERO|UNABLE_TO_VERIFY|ERR_TLS)/;

export function openAiCompatible(baseUrl: string, apiKey: string): ChatProvider {
  return {
    async *stream({ model, messages, maxTokens, signal }) {
      const response = await fetch(`${baseUrl}/chat/completions`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: `Bearer ${apiKey}` },
        body: JSON.stringify({ model, messages, max_tokens: maxTokens, stream: true, stream_options: { include_usage: true } }),
        redirect: "error",
        signal,
      }).catch((error) => {
        if (NOT_SENT.test(String(error?.cause?.code))) throw new ProviderError("Sin conexión con el proveedor", false);
        throw error;
      });
      if (!response.ok || !response.body) {
        await response.body?.cancel();
        // El cuerpo del error no se propaga: podría repetir el prompt o datos sensibles.
        throw new ProviderError(`El proveedor respondió ${response.status}`, response.status >= 500);
      }

      const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
      let buffer = "";
      let finished = false;
      const truncated = () => new ProviderError("Respuesta incompleta del proveedor", true);
      try {
        for (;;) {
          const { done, value } = await reader.read();
          if (done) {
            if (!finished) throw truncated();
            return;
          }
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
            if (json.choices?.[0]?.finish_reason) finished = true;
            const text = json.choices?.[0]?.delta?.content;
            if (typeof text === "string" && text) yield { type: "delta", text };
            // Un uso vacío o parcial no sirve para facturar: se cobrará la reserva.
            if (json.usage?.prompt_tokens > 0 && json.usage.completion_tokens >= 0) {
              yield {
                type: "usage",
                promptTokens: Number(json.usage.prompt_tokens),
                completionTokens: Number(json.usage.completion_tokens),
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
