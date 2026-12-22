import Link from "next/link";
import { notFound } from "next/navigation";
import { AdminCommerce } from "@/components/admin-commerce";
import { PendingRow, type PendingUsage } from "@/components/pending-row";
import { UserRow } from "@/components/user-row";
import { requireProfile, type Profile } from "@/lib/auth";
import { aiConfig, limits } from "@/lib/config";
import { adminClient } from "@/lib/supabase/server";

export const dynamic = "force-dynamic";

export default async function Admin({ searchParams }: { searchParams: Promise<{ q?: string }> }) {
  const actor = await requireProfile();
  if (actor.role !== "admin" || actor.is_blocked) notFound();
  const { q = "" } = await searchParams;
  const db = adminClient();
  let query = db.from("profiles").select("*").order("created_at", { ascending: false }).limit(100);
  if (q) query = query.ilike("email", `%${q.slice(0, 100).replace(/[%_\\]/g, "\\$&")}%`);
  // Mueve a revisión las reservas abandonadas antes de listarlas (no toca créditos).
  const { error: sweepError } = await db.rpc("sweep_stale_usage");
  const [{ data: users }, { data: spend }, { data: pending, count }] = await Promise.all([
    query,
    db.rpc("month_spend"),
    db.from("usage_events").select("*", { count: "exact" }).eq("status", "review").order("created_at").limit(50),
  ]);
  const rows = (pending ?? []) as PendingUsage[];
  const { data: owners } = await db.from("profiles").select("id, email").in("id", rows.map((r) => r.user_id));
  const emails = new Map(owners?.map((o) => [o.id, o.email]));
  const config = aiConfig();
  return (
    <main className="mx-auto max-w-4xl space-y-6 p-4">
      <Link href="/" className="btn inline-block">← Volver al chat</Link>
      <h1 className="brand text-3xl">Administración</h1>
      <Link href="/admin/recargas" className="btn inline-block">Recargas por Yape</Link>
      <div className="card">
        <p className="text-sm text-muted">Gasto total de API este mes (incluye reservas)</p>
        <p className="text-2xl font-bold">US${Number(spend ?? 0).toFixed(4)} / US${limits().monthlyUsd.toFixed(2)}</p>
      </div>
      {config.unavailable && <p role="alert" className="card text-amber-300">Servicio de IA no disponible: {config.unavailable}</p>}
      <AdminCommerce monthlyLimit={limits().monthlyUsd} />
      <section className="space-y-3">
        <h2 className="font-semibold">Operaciones pendientes de revisión ({count ?? 0})</h2>
        <p className="text-sm text-muted">Comprueba en el panel del proveedor si cobró cada solicitud antes de resolverla.</p>
        {sweepError && <p role="alert" className="text-sm text-red-400">No se pudo ejecutar la recuperación.</p>}
        {rows.map((r) => <PendingRow key={r.id} usage={r} email={emails.get(r.user_id) ?? r.user_id} />)}
      </section>
      <form className="flex gap-2">
        <input className="input" name="q" defaultValue={q} placeholder="Buscar por correo" />
        <button className="btn">Buscar</button>
      </form>
      <div className="space-y-3">
        {(users as Profile[] | null)?.map((u) => <UserRow key={u.id} user={u} self={u.id === actor.id} />)}
      </div>
    </main>
  );
}
