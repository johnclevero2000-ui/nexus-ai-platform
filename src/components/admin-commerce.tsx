import { AdminForm, type Field } from "@/components/admin-form";
import { ModelCatalog } from "@/components/model-catalog";
import { adminClient } from "@/lib/supabase/server";

type Row = Record<string, string | number | boolean | null>;
const TIERS = ["free", "trial", "standard", "advanced", "premium"].map((t): [string, string] => [t, t]);

const modelFields = (m?: Row): Field[] => [
  { name: "id", label: "", type: "hidden", value: String(m?.id ?? "") },
  { name: "label", label: "Nombre", value: m?.label as string },
  { name: "provider_model", label: "Identificador en el proveedor", value: m?.provider_model as string },
  { name: "tier", label: "Grupo de acceso", options: TIERS, value: m?.tier as string },
  { name: "input_usd_per_1m", label: "USD por millón (entrada)", type: "number", value: m?.input_usd_per_1m as number },
  { name: "output_usd_per_1m", label: "USD por millón (salida)", type: "number", value: m?.output_usd_per_1m as number },
  { name: "max_output_tokens", label: "Límite de salida (tokens)", type: "number", value: (m?.max_output_tokens as number) ?? 600 },
  { name: "description", label: "Descripción", value: m?.description as string, optional: true },
  { name: "capabilities", label: "Capacidades", value: m?.capabilities as string, optional: true },
  { name: "verified", label: "Verifiqué identificador, precios y condiciones de uso", type: "checkbox", value: Boolean(m?.verified_at) },
  { name: "active", label: "Activo", type: "checkbox", value: m?.active as boolean },
];

const packageFields = (p?: Row): Field[] => [
  { name: "id", label: "", type: "hidden", value: String(p?.id ?? "") },
  { name: "name", label: "Nombre del paquete", value: p?.name as string },
  { name: "tier", label: "Nivel de modelos", options: TIERS.slice(1), value: p?.tier as string },
  { name: "credits", label: "Créditos", type: "number", value: p?.credits as number },
  { name: "price_pen", label: "Precio (S/)", type: "number", value: p?.price_pen as number },
  { name: "active", label: "Activo", type: "checkbox", value: (p?.active as boolean) ?? false },
];

function PackageMargin({ row }: { row?: Row }) {
  if (row?.margin_percent == null) return <p className="pb-2 text-sm text-amber-300">Configura la economía para calcular el margen.</p>;
  return (
    <p className={`pb-2 text-sm ${row.ok ? "text-muted" : "text-red-400"}`}>
      Ingreso {usd(row.revenue_usd)} · coste máximo del proveedor {usd(row.cost_usd)} · margen bruto {row.margin_percent} %
      {` · vendidos ${row.sold} (S/ ${Number(row.sold_pen).toFixed(2)})`}{row.has_models ? "" : " · sin modelos de su nivel: no se ofrece"}
      {row.ok ? "" : Number(row.margin_percent) < 0 ? " — DEFICITARIO" : " — por debajo del mínimo"}
    </p>
  );
}

const CHECK: Record<string, string> = {
  ok: "Disponible", unavailable: "En pausa: caído en el proveedor", no_price: "En pausa: sin precios fiables",
  price_above: "En pausa: el proveedor subió el precio por encima del configurado", failed: "El proveedor no respondió",
};

const usd = (n: unknown, digits = 4) => `US$${Number(n ?? 0).toFixed(digits)}`;
const isStale = (m: Row, hours: number) => !m.price_checked_at || Date.now() - Date.parse(String(m.price_checked_at)) > hours * 3_600_000;

export async function AdminCommerce({ monthlyLimit }: { monthlyLimit: number }) {
  const db = adminClient();
  const [{ data: settings }, { data: models }, { data: packages }, { data: stats }, { data: report }, { data: estimates }, { data: spendFree }, { data: spendPaid }, { data: finance }, { data: checks }] =
    await Promise.all([
      db.from("settings").select("*").single(),
      db.from("ai_models").select("*").eq("is_demo", false).order("tier").order("label"),
      db.from("packages").select("*").order("price_pen"),
      db.rpc("usage_stats"),
      db.rpc("package_report"),
      db.rpc("model_estimates"),
      db.rpc("month_spend", { p_plan: "free" }),
      db.rpc("month_spend", { p_plan: "paid" }),
      db.rpc("finance_report").single<Row>(),
      db.from("model_checks").select("id, model_id, status, created_at").neq("status", "ok").order("id", { ascending: false }).limit(5),
    ]);
  const find = (rows: unknown, key: string, value: unknown) => (rows as Row[] | null)?.find((r) => r[key] === value);
  const freeBudget = Math.min(Number(settings?.free_monthly_budget_usd ?? 0), monthlyLimit);
  const paidBudget = Math.min(Number(settings?.paid_monthly_budget_usd ?? 0), Math.max(0, monthlyLimit - Number(settings?.free_monthly_budget_usd ?? 0)));
  const plans = [["free", "Gratuito", Number(spendFree ?? 0), freeBudget], ["paid", "Comercial", Number(spendPaid ?? 0), paidBudget]] as const;
  const hours = Number(settings?.price_max_age_hours ?? 24);
  const lowMargin = ((report ?? []) as Row[]).filter((r) => r.margin_percent !== null && !r.ok);
  const noModels = ((packages ?? []) as Row[]).filter((p) => p.active && !find(report, "id", p.id)?.has_models);
  const stale = ((models ?? []) as Row[]).filter((m) => m.active && isStale(m, hours));
  const alerts = [
    ...plans.filter(([, , spent, budget]) => spent >= budget * 0.8).map(([, title, spent, budget]) =>
      `Presupuesto ${title.toLowerCase()} al ${budget > 0 ? Math.floor((100 * spent) / budget) : 100} %: al agotarse se detienen sus solicitudes nuevas.`),
    ...(settings && (!settings.billing_multiplier || !settings.usd_to_pen || settings.minimum_gross_margin_percent === null)
      ? ["Faltan multiplicador, tipo de cambio o margen mínimo: no se pueden activar paquetes."] : []),
    ...(stale.length ? [`Precios sin comprobar en las últimas ${hours} h: ${stale.map((m) => m.label).join(", ")}. No se pueden usar hasta actualizarlos.`] : []),
    ...(lowMargin.length ? [`Paquetes por debajo del margen mínimo: ${lowMargin.map((r) => find(packages, "id", r.id)?.name).join(", ")}.`] : []),
    ...(noModels.length ? [`Paquetes activos que no se ofrecen porque su nivel no tiene modelos utilizables: ${noModels.map((p) => p.name).join(", ")}.`] : []),
    ...(process.env.NEXT_PUBLIC_TURNSTILE_SITE_KEY ? [] : ["El CAPTCHA no está configurado."]),
    ...(settings?.support_contact ? [] : ["Falta el contacto de soporte que aparece en la página de privacidad."]),
  ];

  return (
    <>
      {alerts.length > 0 && (
        <ul role="alert" className="card list-inside list-disc text-sm text-amber-300">{alerts.map((a) => <li key={a}>{a}</li>)}</ul>
      )}
      <div className="grid gap-3 sm:grid-cols-2">
        {plans.map(([plan, title, spent, budget]) => {
          const s = find(stats, "plan", plan);
          return (
            <div key={plan} className="card text-sm text-muted">
              <p>{title} este mes</p>
              <p className="text-2xl font-bold text-white">{usd(spent)} / {usd(budget, 2)}</p>
              <p>{s?.requests ?? 0} solicitudes · {s?.credits ?? 0} créditos cobrados</p>
              <p>Liquidado {usd(s?.settled_usd)} · estimado {usd(s?.estimated_usd)}</p>
              <p>Reservado {usd(s?.reserved_usd)} · en revisión {usd(s?.review_usd)}</p>
              <p>No facturado {usd(s?.unbilled_usd)} · {s?.discrepancies ?? 0} diferencias de coste</p>
            </div>
          );
        })}
      </div>

      {finance && (
        <section className="card space-y-1 text-sm">
          <h2 className="font-semibold">Resultado del mes (UTC)</h2>
          <p>Ventas: {finance.sales} recargas · S/ {Number(finance.sales_pen).toFixed(2)} ({usd(finance.sales_usd, 2)}) · {finance.credits_sold} créditos</p>
          <p>Consumo: {finance.credits_consumed} créditos, que ingresaron {usd(finance.consumed_usd)}</p>
          <p>Coste de IA: comercial {usd(finance.paid_cost_usd)} · gratuito {usd(finance.free_cost_usd)}</p>
          <p className={Number(finance.margin_usd) < 0 ? "text-red-400" : ""}>
            Margen bruto estimado sobre lo consumido: {usd(finance.margin_usd)}{finance.margin_percent === null ? "" : ` (${finance.margin_percent} %)`}
          </p>
          <p className="text-muted">
            Pendiente de consumir: {finance.credits_pending} créditos (coste máximo {usd(finance.pending_cost_usd)}) · retenidos: {finance.credits_held}.
            El margen no incluye el gasto gratuito, impuestos ni otros costes.
          </p>
        </section>
      )}

      <section className="card space-y-3">
        <h2 className="font-semibold">Economía, límites y datos de Yape</h2>
        <p className="text-sm text-muted">
          Créditos cobrados = coste en US$ × créditos por US$ × multiplicador, redondeado hacia arriba. Un cambio crea una versión nueva
          {settings?.policy_version ? ` (vigente: ${settings.policy_version})` : ""} para compras futuras: los créditos ya vendidos conservan sus condiciones. Al guardar, los paquetes que
          no alcancen el margen mínimo se desactivan.
        </p>
        {settings && (
          <AdminForm kind="settings" submit="Guardar configuración" fields={[
            { name: "credits_per_usd", label: "Créditos por US$ (1000 = 0,001 US$ por crédito)", type: "number", value: settings.credits_per_usd },
            { name: "billing_multiplier", label: "Multiplicador comercial", type: "number", value: settings.billing_multiplier ?? "", optional: true },
            { name: "usd_to_pen", label: "Tipo de cambio (S/ por US$)", type: "number", value: settings.usd_to_pen ?? "", optional: true },
            { name: "minimum_gross_margin_percent", label: "Margen bruto mínimo (%)", type: "number", value: settings.minimum_gross_margin_percent ?? "", optional: true },
            { name: "paid_monthly_budget_usd", label: "Presupuesto mensual comercial (US$)", type: "number", value: settings.paid_monthly_budget_usd },
            { name: "global_concurrency", label: "Solicitudes simultáneas en total", type: "number", value: settings.global_concurrency },
            { name: "price_max_age_hours", label: "Antigüedad máxima de precios (horas, hasta 24)", type: "number", value: settings.price_max_age_hours },
            { name: "free_daily_per_network", label: "Mensajes gratuitos por día y red", type: "number", value: settings.free_daily_per_network },
            { name: "free_daily_messages", label: "Mensajes por día", type: "number", value: settings.free_daily_messages },
            { name: "free_max_output_tokens", label: "Tokens de respuesta", type: "number", value: settings.free_max_output_tokens },
            { name: "free_monthly_budget_usd", label: "Presupuesto mensual de pruebas (US$)", type: "number", value: settings.free_monthly_budget_usd },
            { name: "free_max_input_price", label: "Precio máximo de entrada (US$/M)", type: "number", value: settings.free_max_input_price },
            { name: "free_max_output_price", label: "Precio máximo de salida (US$/M)", type: "number", value: settings.free_max_output_price },
            { name: "yape_number", label: "Número Yape", value: settings.yape_number, optional: true },
            { name: "yape_holder", label: "Titular de Yape", value: settings.yape_holder, optional: true },
            { name: "support_contact", label: "Contacto de soporte (público)", value: settings.support_contact, optional: true },
          ]} />
        )}
      </section>

      <ModelCatalog />
      {!!checks?.length && (
        <section className="card space-y-1 text-sm text-muted">
          <h2 className="font-semibold text-white">Últimas incidencias de modelos</h2>
          {checks.map((c) => (
            <p key={c.id}>{c.created_at.slice(0, 16).replace("T", " ")} UTC · {find(models, "id", c.model_id)?.label ?? c.model_id} · {CHECK[c.status] ?? c.status}</p>
          ))}
        </section>
      )}

      {[["Modelos gratuitos", true], ["Modelos de pago", false]].map(([title, free]) => (
        <section key={String(title)} className="card space-y-2">
          <h2 className="font-semibold">{title}</h2>
          {((models ?? []) as Row[]).filter((m) => (m.tier === "free") === free).map((m) => (
            <details key={String(m.id)}>
              <summary className="cursor-pointer py-1 text-sm">{m.label} · {m.tier} · {m.active ? "activo" : "inactivo"}</summary>
              <p className={`pb-2 text-sm ${isStale(m, hours) || !m.available ? "text-amber-300" : "text-muted"}`}>
                {CHECK[String(m.check_status)] ?? "Sin comprobar"} · rutas: {m.routes || "—"} · precio comprobado{" "}
                {m.price_checked_at ? `${String(m.price_checked_at).slice(0, 16).replace("T", " ")} UTC (máx. ${m.checked_input_usd ?? "—"} / ${m.checked_output_usd ?? "—"})` : "nunca"} ·
                mensaje de ejemplo ~{usd(find(estimates, "id", m.id)?.cost_usd, 6)} = {find(estimates, "id", m.id)?.credits ?? "—"} créditos
              </p>
              <AdminForm kind="model" submit="Guardar modelo" fields={modelFields(m)} />
            </details>
          ))}
        </section>
      ))}
      <details className="card">
        <summary className="cursor-pointer font-semibold">Añadir modelo</summary>
        <AdminForm kind="model" submit="Crear modelo" fields={modelFields()} />
      </details>

      <section className="card space-y-2">
        <h2 className="font-semibold">Paquetes</h2>
        {((packages ?? []) as Row[]).map((p) => (
          <details key={String(p.id)}>
            <summary className="cursor-pointer py-1 text-sm">{p.name} · {p.tier} · {p.credits} créditos · S/{p.price_pen}{p.active ? "" : " · inactivo"}</summary>
            <PackageMargin row={find(report, "id", p.id)} />
            <AdminForm kind="package" submit="Guardar paquete" fields={packageFields(p)} />
          </details>
        ))}
        <details>
          <summary className="cursor-pointer py-1 text-sm">+ Nuevo paquete</summary>
          <AdminForm kind="package" submit="Crear paquete" fields={packageFields()} />
        </details>
      </section>

    </>
  );
}
