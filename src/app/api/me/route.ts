import { getProfile } from "@/lib/auth";
import { aiConfig } from "@/lib/config";
import { fail } from "@/lib/http";
import { adminClient, userClient } from "@/lib/supabase/server";

const RANK = ["free", "trial", "standard", "advanced", "premium"];

/** Datos de la pantalla de chat. Nunca incluye claves, URL ni identificadores del proveedor. */
export async function GET() {
  const profile = await getProfile();
  if (!profile) return fail("No autenticado", 401);
  const config = aiConfig();
  const db = await userClient();
  const admin = adminClient();
  const [{ data: conversations }, { data: models }, { data: settings }, { data: used }, { data: estimates }, { data: open }, { count: unread }] = await Promise.all([
    db.from("conversations").select("id, title, model").order("updated_at", { ascending: false }).limit(50),
    admin.from("ai_models").select("id, label, tier, description, available").eq("active", true).eq("is_demo", config.demo).order("label"),
    admin.from("settings").select("free_daily_messages").single(),
    admin.rpc("free_used", { p_user: profile.id }),
    admin.rpc("model_estimates", { p_user: profile.id }),
    db.from("usage_events").select("status, reserved_credits, created_at").in("status", ["reserved", "review"]).limit(100),
    db.from("notifications").select("id", { count: "exact", head: true }).is("read_at", null),
  ]);
  // Una reserva huérfana (servidor caído) pasa a revisión para que el cliente la vea.
  if (open?.some((o) => o.status === "reserved" && Date.now() - Date.parse(o.created_at) > 600_000)) await admin.rpc("sweep_stale_usage");
  // El nivel ya es 'free' cuando no queda saldo en ningún lote.
  const tier = profile.tier;
  const credits = new Map((estimates as { id: string; credits: number | null }[] | null)?.map((e) => [e.id, Number(e.credits ?? 0)]));
  return Response.json(
    {
      email: profile.email,
      credits: profile.credits,
      tier,
      freeUsed: Number(used ?? 0),
      freeLimit: settings?.free_daily_messages ?? 0,
      isAdmin: profile.role === "admin",
      demo: config.demo,
      unavailable: Boolean(config.unavailable),
      held: (open ?? []).reduce((sum, o) => sum + Number(o.reserved_credits), 0),
      inReview: (open ?? []).filter((o) => o.status === "review").length,
      unread: unread ?? 0,
      // "locked" es solo informativo: la autorización se decide al reservar.
      models: (models ?? []).map((m) => ({
        id: m.id, label: m.label, description: m.description,
        creditCost: tier === "free" || config.demo ? 0 : (credits.get(m.id) ?? 0),
        paused: !m.available,
        locked: RANK.indexOf(m.tier) > RANK.indexOf(tier),
      })).sort((a, b) => Number(a.locked) - Number(b.locked) || Number(a.paused) - Number(b.paused)),
      conversations: conversations ?? [],
    },
    { headers: { "Cache-Control": "no-store" } },
  );
}
