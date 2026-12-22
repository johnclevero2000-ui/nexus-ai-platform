"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";

export type PaymentRequest = {
  id: string; user_id: string; package_name: string; tier: string; credits: number;
  amount_pen: number; yape_operation: string; created_at: string;
};

export function PaymentRow({ request, email, canApprove }: { request: PaymentRequest; email: string; canApprove: boolean }) {
  const router = useRouter();
  const [amount, setAmount] = useState("");
  const [reason, setReason] = useState("");
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);

  async function resolve(approve: boolean) {
    setBusy(true);
    setStatus("");
    const response = await fetch("/api/admin/payments", {
      method: "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ id: request.id, approve, reason, amount }),
    });
    setBusy(false);
    if (!response.ok) setStatus((await response.json().catch(() => ({}))).error ?? "Error");
    router.refresh();
  }

  return (
    <div className="card space-y-2 text-sm">
      <p className="break-all font-semibold">{email}</p>
      <p className="text-muted">
        {request.created_at.slice(0, 16).replace("T", " ")} UTC · {request.package_name} ({request.tier}, {request.credits} créditos)
      </p>
      <p>S/ {Number(request.amount_pen).toFixed(2)} · operación <strong>{request.yape_operation}</strong></p>
      <input className="input" type="number" step="0.01" aria-label="Importe recibido" placeholder="Importe recibido en Yape (S/)" value={amount} onChange={(e) => setAmount(e.target.value)} />
      <input className="input" maxLength={500} aria-label="Motivo" placeholder="Motivo (obligatorio para rechazar)" value={reason} onChange={(e) => setReason(e.target.value)} />
      <div className="flex gap-2">
        <button className="btn-primary" disabled={busy || !canApprove || !amount} onClick={() => resolve(true)}>Aprobar</button>
        <button className="btn" disabled={busy || !reason.trim()} onClick={() => resolve(false)}>Rechazar</button>
      </div>
      <p role="status" className="text-red-400">{status}</p>
    </div>
  );
}
