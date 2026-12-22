import { getProfile } from "@/lib/auth";
import { fail, isUuid, sameOrigin } from "@/lib/http";
import { userClient } from "@/lib/supabase/server";

type Context = { params: Promise<{ id: string }> };

export async function GET(_request: Request, { params }: Context) {
  const { id } = await params;
  if (!isUuid(id)) return fail("Id inválido", 400);
  if (!(await getProfile())) return fail("No autenticado", 401);
  const db = await userClient();
  const { data, error } = await db.from("messages").select("role, content").eq("conversation_id", id).order("id").limit(500);
  if (error) return fail("Error al leer", 500);
  return Response.json({ messages: data }, { headers: { "Cache-Control": "no-store" } });
}

export async function DELETE(request: Request, { params }: Context) {
  if (!sameOrigin(request)) return fail("Origen no permitido", 403);
  const { id } = await params;
  if (!isUuid(id)) return fail("Id inválido", 400);
  if (!(await getProfile())) return fail("No autenticado", 401);
  const db = await userClient();
  const { error } = await db.from("conversations").delete().eq("id", id);
  return error ? fail("No se pudo eliminar", 500) : Response.json({ ok: true });
}
