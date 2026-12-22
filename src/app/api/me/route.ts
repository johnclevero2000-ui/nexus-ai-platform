import { getProfile } from "@/lib/auth";
import { aiConfig } from "@/lib/config";
import { fail } from "@/lib/http";
import { userClient } from "@/lib/supabase/server";

/** Datos de la pantalla de chat. Nunca incluye claves ni URL del proveedor. */
export async function GET() {
  const profile = await getProfile();
  if (!profile) return fail("No autenticado", 401);
  const config = aiConfig();
  const db = await userClient();
  const { data } = await db.from("conversations").select("id, title, model").order("updated_at", { ascending: false }).limit(50);
  return Response.json(
    {
      email: profile.email,
      credits: profile.credits,
      isAdmin: profile.role === "admin",
      demo: config.demo,
      demoReason: config.demoReason,
      models: config.models.map(({ id, label }) => ({ id, label })),
      conversations: data ?? [],
    },
    { headers: { "Cache-Control": "no-store" } },
  );
}
