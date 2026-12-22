import "server-only";
import { ProviderError, type ChatProvider } from "./types";

/** Fallos de conexión: la petición no llegó al proveedor. */
const NOT_SENT = /^(ECONNREFUSED|ENOTFOUND|EAI_AGAIN|ENETUNREACH|EHOSTUNREACH|UND_ERR_CONNECT_TIMEOUT|CERT_|DEPTH_ZERO|UNABLE_TO_VERIFY|ERR_TLS)/;

/** Rechazos previos al procesamiento. Cualquier otro error deja la duda y va a revisión. */
const REJECTED = new Set([400, 401, 402, 403, 404, 405, 413, 415, 422, 429]);

/** Valores de usage.cost: número o texto numérico no negativo. */
function cost(value: unknown): number | undefined {
  const n = typeof value === "string" && value.trim() ? Number(value) : value;
  return typeof n === "number" && Number.isFinite(n) && n >= 0 ? n : undefined;
}

export function openUncensored(baseUrl: string, apiKey: string): ChatProvider {
  return {
    async *stream({ model, messages, maxTokens, signal, economy }) {
      const response = await fetch(`${baseUrl}/chat/completions`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: `Bearer ${apiKey}` },
        body: JSON.stringify({
          model, messages, max_tokens: maxTokens, stream: true, stream_options: { include_usage: true },
          // Nunca OpenRouter. Sin fallback a OTRO modelo: su precio no estaría cubierto por la reserva
          // (los proveedores alternativos del mismo modelo siguen disponibles). "cost" elige el más barato.
          routing: { ignore: ["openrouter"], allow_fallbacks: false, ...(economy && { strategy: "cost" }) },
        }),
        redirect: "error",
        signal,
      }).catch((error) => {
        if (NOT_SENT.test(String(error?.cause?.code))) throw new ProviderError("Sin conexión con el proveedor", false);
        throw error;
      });
      if (!response.ok || !response.body) {
        await response.body?.cancel();
        // El cuerpo del error no se propaga: podría repetir el prompt o datos sensibles.
        throw new ProviderError(`El proveedor respondió ${response.status}`, !REJECTED.has(response.status));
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
            const u = json.usage;
            const counted = u?.prompt_tokens > 0 && u.completion_tokens >= 0;
            if (u && (counted || cost(u.cost) !== undefined)) {
              yield {
                type: "usage",
                promptTokens: counted ? Number(u.prompt_tokens) : 0,
                completionTokens: counted ? Number(u.completion_tokens) : 0,
                costUsd: cost(u.cost),
                // El router marca así los tokens que el proveedor interno no informó.
                estimated: Boolean(json.usage_estimated ?? u.usage_estimated),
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
