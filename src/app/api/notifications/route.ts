import { getProfile } from "@/lib/auth";
import { fail, sameOrigin } from "@/lib/http";
import { adminClient } from "@/lib/supabase/server";

/** Marca como leídos los avisos del propio usuario. */
export async function POST(request: Request) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const profile = await getProfile();
  if (!profile) return fail("No autenticado", 401);
  const { error } = await adminClient().rpc("read_notifications", { p_user: profile.id });
  return error ? fail("No se pudo actualizar", 500) : Response.json({ ok: true });
}
