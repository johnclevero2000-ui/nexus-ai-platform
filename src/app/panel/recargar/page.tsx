import Link from "next/link";
import { RechargeForm, type Package } from "@/components/recharge-form";
import { refreshModels } from "@/lib/ai/catalog";
import { requireProfile } from "@/lib/auth";
import { aiConfig } from "@/lib/config";
import { PAYMENT_ERRORS, PAYMENT_STATUS } from "@/lib/payments";
import { adminClient, userClient } from "@/lib/supabase/server";

export const dynamic = "force-dynamic";

export default async function Recargar() {
  await requireProfile();
  const config = aiConfig();
  const admin = adminClient();
  const db = await userClient();
  await refreshModels(config);
  const [{ data: settings }, { data: active }, { data: report }, { data: requests }] = await Promise.all([
    admin.from("settings").select("yape_number, yape_holder").single(),
    admin.from("packages").select("id, name, tier, credits, price_pen").eq("active", true).order("price_pen"),
    admin.rpc("package_report"),
    // Con RLS: solo las propias.
    db.from("payment_requests").select("id, package_name, amount_pen, yape_operation, status, reason, created_at")
      .order("created_at", { ascending: false }).limit(20),
  ]);
  // Solo se ofrecen paquetes con margen y con algún modelo utilizable de su nivel.
  const sellable = new Set((report as { id: string; sellable: boolean }[] | null)?.filter((r) => r.sellable).map((r) => r.id));
  const packages = active?.filter((p) => sellable.has(p.id));
  const blocked = config.demo ? PAYMENT_ERRORS.DEMO_MODE
    : config.unavailable ? PAYMENT_ERRORS.UNAVAILABLE
    : !settings?.yape_number || !settings.yape_holder || !packages?.length
      ? active?.length && !packages?.length ? "Las recargas están en pausa: no hay modelos disponibles en este momento. Tu saldo se conserva." : "Las recargas aún no están disponibles."
      : null;

  return (
    <main className="mx-auto max-w-lg space-y-4 p-4">
      <Link href="/panel" className="btn inline-block">← Volver al panel</Link>
      <h1 className="brand text-3xl">Recargar créditos</h1>
      {blocked ? <p role="status" className="card text-amber-300">{blocked}</p> : (
        <>
          <div className="card">
            <p className="text-sm text-muted">Yapea al número</p>
            <p className="text-2xl font-bold">{settings!.yape_number}</p>
            <p className="text-sm">Titular: {settings!.yape_holder}</p>
          </div>
          <RechargeForm packages={packages as Package[]} />
        </>
      )}
      <section className="card space-y-2 text-sm">
        <h2 className="font-semibold">Mis solicitudes</h2>
        {!requests?.length && <p className="text-muted">Todavía no tienes solicitudes.</p>}
        {requests?.map((r) => (
          <p key={r.id} className="border-t border-line pt-2">
            {r.created_at.slice(0, 10)} · {r.package_name} · S/ {Number(r.amount_pen).toFixed(2)} · op. {r.yape_operation} ·{" "}
            <strong>{PAYMENT_STATUS[r.status]}</strong>{r.reason ? ` — ${r.reason}` : ""}
          </p>
        ))}
      </section>
    </main>
  );
}
