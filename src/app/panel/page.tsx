import Link from "next/link";
import { requireProfile } from "@/lib/auth";
import { userClient } from "@/lib/supabase/server";

export const dynamic = "force-dynamic";

const STATUS: Record<string, string> = {
  reserved: "Reservado", settled: "Liquidado", review: "En revisión (créditos retenidos)",
  refunded: "Devuelto", charged: "Cobrado", waived: "Devuelto",
};

export default async function Panel() {
  const profile = await requireProfile();
  const db = await userClient();
  const since = new Date();
  since.setUTCDate(1);
  since.setUTCHours(0, 0, 0, 0);
  const { data: lots } = await db.from("credit_lots").select("tier, remaining").gt("remaining", 0);
  const byTier = new Map<string, number>();
  lots?.forEach((l) => byTier.set(l.tier, (byTier.get(l.tier) ?? 0) + Number(l.remaining)));
  const { data } = await db.from("usage_events")
    .select("id, model, status, charged_credits, prompt_tokens, completion_tokens, created_at")
    .gte("created_at", since.toISOString()).order("created_at", { ascending: false }).limit(1000);
  const rows = data ?? [];
  const sum = (f: (r: (typeof rows)[number]) => number) => rows.reduce((a, r) => a + f(r), 0);
  const stats = [
    ["Saldo (créditos)", profile.credits],
    ["Solicitudes este mes", rows.length],
    ["Créditos usados este mes", sum((r) => r.charged_credits)],
    ["Tokens informados", sum((r) => (r.prompt_tokens ?? 0) + (r.completion_tokens ?? 0))],
    ["Límite diario", profile.daily_request_limit],
  ] as const;
  return (
    <main className="mx-auto max-w-4xl space-y-6 p-4">
      <Link href="/" className="btn inline-block">← Volver al chat</Link>
      <h1 className="brand text-3xl">Mi panel</h1>
      <Link href="/panel/recargar" className="btn-primary inline-block">Recargar créditos</Link>
      <div className="grid grid-cols-2 gap-3 md:grid-cols-3">
        {stats.map(([label, value]) => (
          <div key={label} className="card">
            <p className="text-sm text-muted">{label}</p>
            <p className="text-2xl font-bold">{value.toLocaleString("es")}</p>
          </div>
        ))}
      </div>
      {byTier.size > 0 && (
        <p className="card text-sm text-muted">
          Saldo por nivel: {["trial", "standard", "advanced", "premium"].filter((t) => byTier.has(t)).map((t) => `${t} ${byTier.get(t)}`).join(" · ")}.
          Los créditos de cada nivel sirven para sus modelos y los de niveles inferiores.
        </p>
      )}
      <div className="card overflow-x-auto">
        <h2 className="mb-3 font-semibold">Actividad reciente</h2>
        {rows.length === 0 ? <p className="text-muted">Sin actividad este mes.</p> : (
          <table className="w-full text-left text-sm">
            <thead className="text-muted"><tr><th className="py-2">Fecha (UTC)</th><th>Modelo</th><th>Estado</th><th>Créditos</th></tr></thead>
            <tbody>
              {rows.slice(0, 25).map((r) => (
                <tr key={r.id} className="border-t border-line">
                  <td className="whitespace-nowrap py-2 pr-3">{r.created_at.slice(0, 16).replace("T", " ")}</td>
                  <td className="pr-3">{r.model}</td>
                  <td className="pr-3">{STATUS[r.status] ?? r.status}</td>
                  <td>{r.charged_credits}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </main>
  );
}
