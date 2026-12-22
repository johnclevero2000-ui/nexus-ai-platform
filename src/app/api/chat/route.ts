import { getProvider } from "@/lib/ai";
import { refreshModels } from "@/lib/ai/catalog";
import { ProviderError, type ChatMessage } from "@/lib/ai/types";
import { getProfile } from "@/lib/auth";
import { estimateTokens, maxPromptTokens } from "@/lib/billing";
import { aiConfig, limits } from "@/lib/config";
import { clientHash, fail, isUuid, readJson, sameOrigin } from "@/lib/http";
import { adminClient, userClient } from "@/lib/supabase/server";

export const maxDuration = 120;

type Reservation = { r_usage_id: string; r_model: string; r_plan: string; r_max_output: number };

const RESERVE_ERRORS: Record<string, [string, number]> = {
  BLOCKED: ["Tu cuenta está bloqueada.", 403],
  RATE_LIMIT: ["Demasiadas solicitudes. Espera un minuto.", 429],
  DAILY_LIMIT: ["Alcanzaste tu límite diario.", 429],
  CONCURRENCY: ["Espera a que terminen tus respuestas en curso.", 429],
  NO_CREDITS: ["Créditos insuficientes para esta solicitud.", 402],
  BUDGET: ["El servicio de pago alcanzó su capacidad de este mes. Tus créditos se conservan.", 503],
  FREE_BUDGET: ["El cupo global de pruebas gratuitas está agotado este mes.", 402],
  CAPACITY: ["Hay mucha demanda en este momento. Inténtalo en unos segundos.", 503],
  NETWORK_LIMIT: ["Tu red alcanzó el límite diario de mensajes gratuitos.", 429],
  FREE_LIMIT: ["Usaste tus mensajes gratuitos de hoy. Se renuevan a medianoche (hora de Lima).", 429],
  TIER_FORBIDDEN: ["Tu plan no incluye este modelo.", 403],
  MODEL_UNAVAILABLE: ["Modelo no disponible.", 400],
  MODEL_PAUSED: ["Este modelo está temporalmente no disponible. Tus créditos y tu plan se conservan; prueba en un minuto o elige otro.", 503],
  DUPLICATE_REQUEST: ["Ese mensaje ya se envió.", 409],
  EMAIL_UNVERIFIED: ["Verifica tu correo para usar el plan gratuito.", 403],
};

export async function POST(request: Request) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const profile = await getProfile();
  if (!profile) return fail("No autenticado", 401);

  const body = await readJson(request);
  const config = aiConfig();
  if (config.unavailable) return fail("El servicio de IA no está disponible. No se ha cobrado nada.", 503);
  const limit = limits();
  const message = typeof body?.message === "string" ? body.message.trim() : "";
  const modelId = body?.model;
  const requestedId = body?.conversationId;
  if (!message || message.length > limit.maxInputChars) return fail(`El mensaje debe tener entre 1 y ${limit.maxInputChars} caracteres.`, 400);
  if (!isUuid(modelId)) return fail("Modelo no disponible", 400);
  if (body?.requestId != null && !isUuid(body.requestId)) return fail("Solicitud inválida", 400);
  if (requestedId != null && !isUuid(requestedId)) return fail("Conversación inválida", 400);

  // Historial leído con RLS: una conversación ajena simplemente no existe.
  const history: ChatMessage[] = [];
  if (requestedId) {
    const db = await userClient();
    const { data: conversation } = await db.from("conversations").select("id").eq("id", requestedId).maybeSingle();
    if (!conversation) return fail("Conversación no encontrada", 404);
    const { data: rows } = await db.from("messages").select("role, content").eq("conversation_id", requestedId)
      .order("id", { ascending: false }).limit(limit.maxHistoryMessages);
    let chars = message.length;
    for (const row of rows ?? []) {
      chars += row.content.length;
      if (chars > limit.maxHistoryChars) break;
      history.unshift({ role: row.role, content: row.content });
    }
  }
  const messages: ChatMessage[] = [...history, { role: "user", content: message }];

  // Renueva precios próximos a vencer. La base de datos rechaza los que no estén vigentes.
  await refreshModels(config, modelId);

  // La base de datos decide si el usuario puede usar el modelo; del navegador solo llega su id.
  const admin = adminClient();
  const { data: reservation, error: reserveError } = await admin.rpc("reserve_usage", {
    p_user: profile.id, p_model: modelId, p_demo: config.demo, p_provider: config.provider,
    p_input_tokens: maxPromptTokens(messages), p_max_output: limit.maxOutputTokens,
    p_monthly_limit: limit.monthlyUsd, p_per_minute: limit.perMinute, p_client: clientHash(request),
    p_request: body?.requestId ?? null,
  }).single<Reservation>();
  if (reserveError) {
    const known = RESERVE_ERRORS[reserveError.message];
    return known ? fail(...known) : fail("No se pudo registrar el consumo", 500);
  }
  const { r_usage_id: usageId, r_model: providerModel, r_max_output: maxTokens } = reservation;
  const release = async (reason: string) => {
    const { error } = await admin.rpc("release_usage", { p_id: usageId, p_reason: reason });
    if (error) console.error("release_usage falló:", error.code);
  };

  let conversationId = requestedId as string | undefined;
  try {
    if (!conversationId) {
      const { data, error } = await admin.from("conversations")
        .insert({ user_id: profile.id, title: message.slice(0, 60), model: modelId }).select("id").single();
      if (error) throw error;
      conversationId = data.id as string;
    }
    const { error } = await admin.from("messages")
      .insert({ conversation_id: conversationId, user_id: profile.id, role: "user", content: message });
    if (error) throw error;
  } catch {
    await release("No se guardó el mensaje; no se llamó al proveedor");
    return fail("No se pudo guardar el mensaje", 500);
  }

  const abort = new AbortController();
  const timeout = AbortSignal.timeout(90_000);
  const signal = AbortSignal.any([abort.signal, request.signal, timeout]);
  const encoder = new TextEncoder();

  const stream = new ReadableStream({
    start(controller) {
      const send = (event: object) => {
        try {
          controller.enqueue(encoder.encode(JSON.stringify(event) + "\n"));
        } catch {
          // El cliente ya se desconectó.
        }
      };

      void (async () => {
        send({ type: "meta", conversationId, demo: config.demo });
        let answer = "";
        let usage: { promptTokens: number; completionTokens: number; costUsd?: number; estimated?: boolean } | undefined;
        let rejection = ""; // Motivo si consta que el proveedor no procesó la petición.
        let failed = false;
        // Cancelación del usuario; el timeout de 90 s cuenta como fallo del proveedor.
        const userAborted = () => abort.signal.aborted || request.signal.aborted;
        try {
          for await (const event of getProvider(config).stream({ model: providerModel, messages, maxTokens, signal, economy: reservation.r_plan === "free" })) {
            if (event.type === "delta") {
              answer += event.text;
              send({ type: "delta", text: event.text });
            } else usage = event;
          }
        } catch (error) {
          if (error instanceof ProviderError && !error.billable) rejection = error.message;
          failed = !userAborted();
          if (failed) console.error("Fallo del proveedor:", error instanceof ProviderError ? error.message : "red");
        }
        // Estados de cierre:
        //   rechazo previo confirmado        -> se libera la reserva
        //   contenido completo               -> se liquida con el coste informado, calculado o estimado
        //   detenida, con coste ya informado -> se liquida con ese coste
        //   vacía, cortada, 5xx, timeout o detenida sin coste -> revisión; los créditos siguen retenidos
        // Un usage.cost = 0 nunca demuestra que no hubo cargo.
        const empty = !answer.trim();
        const stopped = userAborted();
        if (empty && !stopped) failed = true;
        let credits = 0;
        let pending = false;
        const review = async (reason: string, code: "empty" | "interrupted" | "stopped" | "timeout" | "unknown") => {
          pending = true;
          const { error } = await admin.rpc("mark_usage_review", {
            p_id: usageId, p_reason: reason, p_cost: usage?.costUsd ?? null,
            p_prompt: usage?.promptTokens || null, p_completion: usage?.completionTokens ?? null, p_code: code,
          });
          // Si también falla, la reserva caduca y pasa a revisión desde /admin.
          if (error) console.error("mark_usage_review falló:", error.code);
        };
        const settle = async (prompt: number | null, completion: number | null, estimated = false) => {
          const { data, error } = await admin.rpc("settle_usage", {
            p_id: usageId, p_reported: usage?.costUsd ?? null, p_prompt: prompt, p_completion: completion, p_estimated: estimated,
          });
          if (!error) credits = Number(data ?? 0);
          else {
            console.error("settle_usage falló:", error.code);
            await review("No se pudo determinar el coste de la respuesta", "unknown");
          }
        };

        if (rejection) await release(rejection);
        else if (config.demo) await (empty ? release("Demostración detenida") : settle(null, null));
        else if (empty) await (stopped ? review("Detenida por el usuario sin respuesta", "stopped")
          : timeout.aborted ? review("Tiempo máximo agotado sin respuesta", "timeout")
          : review("Respuesta vacía o fallo del proveedor", "empty"));
        else if (failed) await review("Respuesta interrumpida por el proveedor", timeout.aborted ? "timeout" : "interrupted");
        else if (stopped && !usage?.costUsd) await review("Detenida por el usuario; coste desconocido", "stopped");
        else if (usage?.promptTokens) await settle(usage.promptTokens, usage.completionTokens, usage.estimated ?? false);
        else if (usage?.costUsd) await settle(null, null);
        else await settle(estimateTokens(maxPromptTokens(messages)), Math.min(maxTokens, estimateTokens(Buffer.byteLength(answer))), true);

        if (failed) {
          const held = pending ? " La operación queda en conciliación: los créditos están retenidos, no perdidos. Verás el resultado en tu panel." : " No se ha cobrado.";
          send({ type: "error", message: `El modelo no devolvió una respuesta completa.${held}` });
        }

        if (answer.trim()) {
          const { error } = await admin.from("messages")
            .insert({ conversation_id: conversationId, user_id: profile.id, role: "assistant", content: answer, model: providerModel });
          if (error) console.error("No se guardó la respuesta:", error.code);
        }
        await admin.from("conversations").update({ updated_at: new Date().toISOString(), model: modelId }).eq("id", conversationId);
        send({ type: "done", credits, pending });
        try {
          controller.close();
        } catch {
          // Stream ya cancelado.
        }
      })();
    },
    cancel() {
      abort.abort();
    },
  });

  return new Response(stream, {
    headers: { "Content-Type": "application/x-ndjson; charset=utf-8", "Cache-Control": "no-store", "X-Accel-Buffering": "no" },
  });
}
