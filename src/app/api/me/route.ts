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
  const [{ data: conversations }, { data: models }, { data: settings }, { data: used }, { data: estimates }] = await Promise.all([
    db.from("conversations").select("id, title, model").order("updated_at", { ascending: false }).limit(50),
    admin.from("ai_models").select("id, label, tier, description").eq("active", true).eq("available", true).eq("is_demo", config.demo).order("label"),
    admin.from("settings").select("free_daily_messages").single(),
    admin.rpc("free_used", { p_user: profile.id }),
    admin.rpc("model_estimates"),
  ]);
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
      // "locked" es solo informativo: la autorización se decide al reservar.
      models: (models ?? []).map((m) => ({
        id: m.id, label: m.label, description: m.description,
        creditCost: tier === "free" || config.demo ? 0 : (credits.get(m.id) ?? 0),
        locked: RANK.indexOf(m.tier) > RANK.indexOf(tier),
      })).sort((a, b) => Number(a.locked) - Number(b.locked)),
      conversations: conversations ?? [],
    },
    { headers: { "Cache-Control": "no-store" } },
  );
}
