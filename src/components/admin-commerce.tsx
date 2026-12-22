import { AdminForm, type Field } from "@/components/admin-form";
import { adminClient } from "@/lib/supabase/server";

type Row = Record<string, string | number | boolean | null>;
const TIERS = ["free", "trial", "standard", "advanced", "premium"].map((t): [string, string] => [t, t]);

const modelFields = (m?: Row): Field[] => [
  { name: "id", label: "", type: "hidden", value: String(m?.id ?? "") },
  { name: "label", label: "Nombre", value: m?.label as string },
  { name: "provider_model", label: "Identificador en el proveedor", value: m?.provider_model as string },
  { name: "tier", label: "Grupo de acceso", options: TIERS, value: m?.tier as string },
  { name: "credit_cost", label: "Créditos por mensaje", type: "number", value: m?.credit_cost as number },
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
  { name: "active", label: "Activo", type: "checkbox", value: (p?.active as boolean) ?? true },
];

export async function AdminCommerce() {
  const db = adminClient();
  const [{ data: settings }, { data: models }, { data: packages }, { data: stats }] = await Promise.all([
    db.from("settings").select("*").single(),
    db.from("ai_models").select("*").eq("is_demo", false).order("tier").order("label"),
    db.from("packages").select("*").order("price_pen"),
    db.rpc("usage_stats"),
  ]);
  const active = ((packages ?? []) as Row[]).filter((p) => p.active);
  const usage = (plan: string) => (stats as Row[] | null)?.find((s) => s.plan === plan);

  return (
    <>
      <div className="grid grid-cols-2 gap-3">
        {[["free", "Gratuito"], ["paid", "Comercial"]].map(([plan, title]) => (
          <div key={plan} className="card">
            <p className="text-sm text-muted">{title} este mes</p>
            <p className="text-2xl font-bold">US${Number(usage(plan)?.cost_usd ?? 0).toFixed(4)}</p>
            <p className="text-sm text-muted">{usage(plan)?.requests ?? 0} solicitudes · {usage(plan)?.credits ?? 0} créditos</p>
          </div>
        ))}
      </div>

      <section className="card space-y-3">
        <h2 className="font-semibold">Límites del nivel gratuito</h2>
        {settings && (
          <AdminForm kind="settings" submit="Guardar límites" fields={[
            { name: "free_daily_messages", label: "Mensajes por día", type: "number", value: settings.free_daily_messages },
            { name: "free_max_output_tokens", label: "Tokens de respuesta", type: "number", value: settings.free_max_output_tokens },
            { name: "free_monthly_budget_usd", label: "Presupuesto mensual de pruebas (US$)", type: "number", value: settings.free_monthly_budget_usd },
            { name: "free_max_input_price", label: "Precio máximo de entrada (US$/M)", type: "number", value: settings.free_max_input_price },
            { name: "free_max_output_price", label: "Precio máximo de salida (US$/M)", type: "number", value: settings.free_max_output_price },
          ]} />
        )}
      </section>

      {[["Modelos gratuitos", true], ["Modelos de pago", false]].map(([title, free]) => (
        <section key={String(title)} className="card space-y-2">
          <h2 className="font-semibold">{title}</h2>
          {((models ?? []) as Row[]).filter((m) => (m.tier === "free") === free).map((m) => (
            <details key={String(m.id)}>
              <summary className="cursor-pointer py-1 text-sm">{m.label} · {m.tier} · {m.active ? "activo" : "inactivo"}</summary>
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
            <AdminForm kind="package" submit="Guardar paquete" fields={packageFields(p)} />
          </details>
        ))}
        <details>
          <summary className="cursor-pointer py-1 text-sm">+ Nuevo paquete</summary>
          <AdminForm kind="package" submit="Crear paquete" fields={packageFields()} />
        </details>
      </section>

      <section className="card space-y-3">
        <h2 className="font-semibold">Aprobar pago por Yape</h2>
        <p className="text-sm text-muted">Comprueba en tu Yape que el dinero llegó antes de aprobar.</p>
        {active.length === 0 ? <p className="text-sm text-muted">Crea primero un paquete activo.</p> : (
          <AdminForm kind="payment" submit="Aprobar y acreditar" fields={[
            { name: "email", label: "Correo del cliente" },
            { name: "package_id", label: "Paquete", options: active.map((p): [string, string] => [String(p.id), `${p.name} · S/${p.price_pen}`]) },
            { name: "amount_pen", label: "Importe recibido (S/)", type: "number" },
            { name: "yape_operation", label: "Número de operación Yape" },
          ]} />
        )}
      </section>
    </>
  );
}
