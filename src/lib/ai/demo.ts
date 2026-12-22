import type { ChatProvider } from "./types";

export const demoProvider: ChatProvider = {
  async *stream({ model, signal }) {
    const text =
      `Modo demostración (${model}). No se ha llamado a ninguna API externa y no hay gasto real. ` +
      "Configura AI_PROVIDER, AI_BASE_URL, AI_API_KEY y AI_MODEL para obtener respuestas de un modelo real.";
    for (const word of text.split(/(?<= )/)) {
      if (signal.aborted) return;
      await new Promise((resolve) => setTimeout(resolve, 25));
      yield { type: "delta", text: word };
    }
  },
};
