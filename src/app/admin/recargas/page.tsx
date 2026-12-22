import Link from "next/link";
import { notFound } from "next/navigation";
import { PaymentFix, PaymentRow, type PaymentRequest } from "@/components/payment-row";
import { requireProfile } from "@/lib/auth";
import { aiConfig } from "@/lib/config";
import { PAYMENT_ERRORS, PAYMENT_STATUS } from "@/lib/payments";
import { adminClient } from "@/lib/supabase/server";

export const dynamic = "force-dynamic";

export default async function Recargas() {
  const actor = await requireProfile();
  if (actor.role !== "admin" || actor.is_blocked) notFound();
  const config = aiConfig();
  const canApprove = !config.demo && !config.unavailable;
  const db = adminClient();
  const [{ data: pending }, { data: resolved }] = await Promise.all([
    db.from("payment_requests").select("*").eq("status", "pending").order("created_at").limit(100),
    db.from("payment_requests").select("*").neq("status", "pending").order("resolved_at", { ascending: false }).limit(30),
  ]);
  const ids = [...(pending ?? []), ...(resolved ?? [])].map((r) => r.user_id);
  const { data: owners } = await db.from("profiles").select("id, email").in("id", ids);
  const emails = new Map(owners?.map((o) => [o.id, o.email]));

  return (
    <main className="mx-auto max-w-2xl space-y-4 p-4">
      <Link href="/admin" className="btn inline-block">← Administración</Link>
      <h1 className="brand text-3xl">Recargas</h1>
      <p className="text-sm text-muted">Comprueba en tu Yape la operación y el importe antes de aprobar. El número de operación que escribe el cliente no prueba el pago.</p>
      {!canApprove && <p role="alert" className="card text-amber-300">{config.demo ? PAYMENT_ERRORS.DEMO_MODE : PAYMENT_ERRORS.UNAVAILABLE}</p>}
      {!pending?.length && <p className="text-muted">No hay solicitudes pendientes.</p>}
      {(pending as PaymentRequest[] | null)?.map((r) => (
        <PaymentRow key={r.id} request={r} email={emails.get(r.user_id) ?? r.user_id} canApprove={canApprove} />
      ))}
      <section className="card space-y-2 text-sm">
        <h2 className="font-semibold">Resueltas</h2>
        {resolved?.map((r) => (
          <div key={r.id} className="break-all border-t border-line pt-2">
            {emails.get(r.user_id) ?? r.user_id} · S/ {Number(r.amount_pen).toFixed(2)} · op. {r.yape_operation} ·{" "}
            <strong>{PAYMENT_STATUS[r.status]}</strong>{r.reason ? ` — ${r.reason}` : ""}
            {r.status === "rejected" && <PaymentFix id={r.id} operation={r.yape_operation} rejected />}
          </div>
        ))}
      </section>
    </main>
  );
}
