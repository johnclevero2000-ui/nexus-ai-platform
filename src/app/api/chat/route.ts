import { getProvider } from "@/lib/ai";
import { ProviderError, type ChatMessage } from "@/lib/ai/types";
import { getProfile } from "@/lib/auth";
import { costUsd, maxPromptTokens } from "@/lib/billing";
import { aiConfig, limits } from "@/lib/config";
import { fail, isUuid, readJson, sameOrigin } from "@/lib/http";
import { adminClient, userClient } from "@/lib/supabase/server";

export const maxDuration = 120;

type Reservation = {
  r_usage_id: string; r_model: string; r_plan: string; r_credits: number; r_max_output: number;
  r_cost: number; r_input_price: number; r_output_price: number;
};

const RESERVE_ERRORS: Record<string, [string, number]> = {
  BLOCKED: ["Tu cuenta está bloqueada.", 403],
  RATE_LIMIT: ["Demasiadas solicitudes. Espera un minuto.", 429],
  DAILY_LIMIT: ["Alcanzaste tu límite diario.", 429],
  CONCURRENCY: ["Espera a que terminen tus respuestas en curso.", 429],
  NO_CREDITS: ["Créditos insuficientes para esta solicitud.", 402],
  BUDGET: ["Se alcanzó el presupuesto mensual de la plataforma.", 402],
  FREE_BUDGET: ["El cupo global de pruebas gratuitas está agotado este mes.", 402],
  FREE_LIMIT: ["Usaste tus mensajes gratuitos de hoy. Se renuevan a medianoche (hora de Lima).", 429],
  TIER_FORBIDDEN: ["Tu plan no incluye este modelo.", 403],
  MODEL_UNAVAILABLE: ["Modelo no disponible.", 400],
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

  // La base de datos decide si el usuario puede usar el modelo; del navegador solo llega su id.
  const admin = adminClient();
  const { data: reservation, error: reserveError } = await admin.rpc("reserve_usage", {
    p_user: profile.id, p_model: modelId, p_demo: config.demo, p_provider: config.provider,
    p_input_tokens: maxPromptTokens(messages), p_max_output: limit.maxOutputTokens,
    p_monthly_limit: limit.monthlyUsd, p_per_minute: limit.perMinute,
  }).single<Reservation>();
  if (reserveError) {
    const known = RESERVE_ERRORS[reserveError.message];
    return known ? fail(...known) : fail("No se pudo registrar el consumo", 500);
  }
  const { r_usage_id: usageId, r_model: providerModel, r_max_output: maxTokens } = reservation;
  const reservedCredits = Number(reservation.r_credits);
  const maxCost = Number(reservation.r_cost);
  const price = (prompt: number, completion: number) =>
    costUsd(Number(reservation.r_input_price), Number(reservation.r_output_price), prompt, completion);

  const settle = async (credits: number, cost: number, prompt: number | null, completion: number | null) => {
    const { data, error } = await admin.rpc("settle_usage", {
      p_id: usageId, p_credits: credits, p_cost: cost, p_prompt: prompt, p_completion: completion,
    });
    if (error) console.error("settle_usage falló:", error.code);
    return data as number | null;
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
    await settle(0, 0, 0, 0);
    return fail("No se pudo guardar el mensaje", 500);
  }

  const abort = new AbortController();
  const signal = AbortSignal.any([abort.signal, request.signal, AbortSignal.timeout(90_000)]);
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
        let usage: { promptTokens: number; completionTokens: number; costUsd?: number } | undefined;
        let billable = true;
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
          billable = !(error instanceof ProviderError) || error.billable;
          failed = !userAborted();
          if (failed) console.error("Fallo del proveedor:", error instanceof ProviderError ? error.message : "red");
        }
        // Sin contenido nunca es un éxito, aunque haya usage.
        const empty = !answer.trim();
        if (empty && !userAborted()) failed = true;
        const tokenCost = usage && price(usage.promptTokens, usage.completionTokens);
        const reported = usage?.costUsd;
        // Seguro que no hubo cargo: simulación, rechazo previo del proveedor o coste 0 sin contenido.
        const notCharged = config.demo || !billable || (empty && reported === 0);
        const unsuccessful = failed || empty;
        const pending = unsuccessful && !notCharged;
        if (failed) {
          const held = pending ? " La operación queda en revisión." : " No se ha cobrado.";
          send({ type: "error", message: `El modelo no devolvió una respuesta completa.${held}` });
        }

        let credits = 0;
        let balance: number | null = null;
        if (pending) {
          // No se sabe qué cobró el proveedor o no entregó respuesta: los créditos quedan retenidos.
          const { error } = await admin.rpc("mark_usage_review", {
            p_id: usageId, p_reason: empty ? "Respuesta vacía o interrumpida" : "Fallo o interrupción del proveedor",
            p_cost: reported ?? tokenCost ?? 0,
            p_prompt: usage?.promptTokens || null, p_completion: usage?.completionTokens ?? null,
          });
          if (error) console.error("mark_usage_review falló:", error.code);
        } else if (unsuccessful) {
          balance = await settle(0, 0, null, null);
        } else {
          let cost = 0;
          if (!config.demo) {
            // usage.cost es el importe facturado; sin él se estima por tokens y, en último caso, la reserva.
            const estimate = usage?.promptTokens ? tokenCost! : maxCost;
            cost = reported || (signal.aborted ? Math.max(maxCost, estimate) : estimate);
            credits = reservedCredits; // Precio fijo por mensaje; 0 en el plan gratuito.
          }
          // La base de datos nunca cobra por encima de la reserva y conserva el coste real.
          if (cost > maxCost) console.warn("El coste real superó la reserva");
          balance = await settle(credits, cost, usage?.promptTokens || null, usage?.completionTokens ?? null);
        }

        if (answer.trim()) {
          const { error } = await admin.from("messages")
            .insert({ conversation_id: conversationId, user_id: profile.id, role: "assistant", content: answer, model: providerModel });
          if (error) console.error("No se guardó la respuesta:", error.code);
        }
        await admin.from("conversations").update({ updated_at: new Date().toISOString(), model: modelId }).eq("id", conversationId);
        send({ type: "done", credits, balance, pending });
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
