import Link from "next/link";
import { ReadNotifications } from "@/components/read-notifications";
import { requireProfile } from "@/lib/auth";
import { userClient } from "@/lib/supabase/server";

export const dynamic = "force-dynamic";

const STATUS: Record<string, string> = {
  reserved: "En proceso", settled: "Completada", review: "En conciliación",
  refunded: "Créditos devueltos", charged: "Cobrada tras revisión", waived: "Créditos devueltos",
};
// Motivos generales: los detalles internos no se muestran.
const REASON: Record<string, string> = {
  empty: "el modelo no devolvió contenido", interrupted: "la respuesta se cortó", stopped: "detuviste la respuesta",
  timeout: "el modelo tardó demasiado", unknown: "no se pudo confirmar el resultado",
};
type Notice = { id: number; kind: string; reason: string | null; held_credits: number; charged_credits: number; created_at: string; read_at: string | null };
const notice = (n: Notice) => {
  const why = REASON[n.reason ?? "unknown"];
  if (n.kind === "review") return `Operación pendiente de conciliación: ${why}. ${n.held_credits} créditos retenidos mientras se confirma el coste.`;
  if (n.kind === "returned") return `Operación resuelta: se devolvieron los ${n.held_credits} créditos retenidos.`;
  return `Operación resuelta: se cobraron ${n.charged_credits} créditos y se devolvieron ${n.held_credits - n.charged_credits}.`;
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
  const [{ data: held }, { data: notices }] = await Promise.all([
    db.from("usage_events").select("reserved_credits").in("status", ["reserved", "review"]),
    db.from("notifications").select("id, kind, reason, held_credits, charged_credits, created_at, read_at").order("id", { ascending: false }).limit(20),
  ]);
  const { data } = await db.from("usage_events")
    .select("id, model, status, review_reason, reserved_credits, charged_credits, prompt_tokens, completion_tokens, created_at")
    .gte("created_at", since.toISOString()).order("created_at", { ascending: false }).limit(1000);
  const rows = data ?? [];
  const sum = (f: (r: (typeof rows)[number]) => number) => rows.reduce((a, r) => a + f(r), 0);
  const stats = [
    ["Saldo (créditos)", profile.credits],
    ["Créditos retenidos", (held ?? []).reduce((a, h) => a + Number(h.reserved_credits), 0)],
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
      {!!notices?.length && (
        <section className="card space-y-2 text-sm">
          <h2 className="font-semibold">Avisos</h2>
          {(notices as Notice[]).map((n) => (
            <p key={n.id} className={`border-t border-line pt-2 ${n.read_at ? "text-muted" : ""}`}>
              {n.read_at ? "" : "● "}{n.created_at.slice(0, 16).replace("T", " ")} UTC — {notice(n)}
            </p>
          ))}
          {notices.some((n) => !n.read_at) && <ReadNotifications />}
        </section>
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
                  <td className="pr-3">{STATUS[r.status] ?? r.status}{r.status === "review" ? `: ${REASON[r.review_reason ?? "unknown"]}` : ""}</td>
                  <td>{r.status === "review" || r.status === "reserved" ? `${r.reserved_credits} retenidos` : r.charged_credits}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </main>
  );
}
