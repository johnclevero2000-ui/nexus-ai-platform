"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";

export type PendingUsage = {
  id: string;
  user_id: string;
  model: string;
  provider: string;
  reserved_credits: number;
  reserved_cost_usd: number;
  note: string | null;
  created_at: string;
};

const ACTIONS = [
  ["refund", "Proveedor no cobró: devolver"],
  ["charge", "Proveedor cobró: cobrar"],
  ["waive", "Devolver sin descontar del gasto"],
] as const;

export function PendingRow({ usage, email }: { usage: PendingUsage; email: string }) {
  const router = useRouter();
  const [note, setNote] = useState("");
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);

  async function resolve(action: string) {
    setBusy(true);
    setStatus("");
    const response = await fetch("/api/admin/usage", {
      method: "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ usageId: usage.id, action, note }),
    });
    setBusy(false);
    if (!response.ok) setStatus((await response.json().catch(() => ({}))).error ?? "Error");
    router.refresh();
  }

  return (
    <div className="card space-y-2 text-sm">
      <p className="break-all font-semibold">{email}</p>
      <p className="break-all text-muted">
        {usage.created_at.slice(0, 16).replace("T", " ")} UTC · {usage.provider} / {usage.model} · {usage.reserved_credits} créditos ·
        US${Number(usage.reserved_cost_usd).toFixed(4)}
      </p>
      <p className="text-muted">Causa: {usage.note}</p>
      <input aria-label="Motivo de la resolución" className="input" maxLength={500} placeholder="Motivo (obligatorio)" value={note} onChange={(e) => setNote(e.target.value)} />
      <div className="flex flex-wrap gap-2">
        {ACTIONS.map(([action, label]) => (
          <button key={action} className="btn" disabled={busy || !note.trim()} onClick={() => resolve(action)}>{label}</button>
        ))}
      </div>
      <p role="status" className="text-red-400">{status}</p>
    </div>
  );
}
