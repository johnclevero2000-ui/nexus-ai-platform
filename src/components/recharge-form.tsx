"use client";

import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";

export type Package = { id: string; name: string; tier: string; credits: number; price_pen: number };

export function RechargeForm({ packages }: { packages: Package[] }) {
  const router = useRouter();
  const [packageId, setPackageId] = useState(packages[0]?.id ?? "");
  const [operation, setOperation] = useState("");
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);
  const selected = packages.find((p) => p.id === packageId);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!selected) return;
    setBusy(true);
    setStatus("");
    const response = await fetch("/api/payments", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ packageId, amount: selected.price_pen, operation }),
    });
    setBusy(false);
    if (!response.ok) return setStatus((await response.json().catch(() => ({}))).error ?? "Error");
    setOperation("");
    setStatus("Solicitud enviada. Los créditos se acreditan cuando un administrador verifique el pago.");
    router.refresh();
  }

  return (
    <form onSubmit={submit} className="card space-y-3">
      <label className="block text-sm text-muted">
        Paquete
        <select className="input" value={packageId} onChange={(e) => setPackageId(e.target.value)}>
          {packages.map((p) => <option key={p.id} value={p.id}>{p.name} · {p.credits} créditos · {p.tier}</option>)}
        </select>
      </label>
      <p>Importe a yapear: <strong className="text-2xl">S/ {Number(selected?.price_pen ?? 0).toFixed(2)}</strong></p>
      <label className="block text-sm text-muted">
        Número de operación Yape
        <input className="input" value={operation} onChange={(e) => setOperation(e.target.value)} inputMode="numeric" maxLength={40} required />
      </label>
      <button className="btn-primary" disabled={busy || !selected}>Enviar solicitud</button>
      <p role="status" className="text-sm text-muted">{status}</p>
    </form>
  );
}
