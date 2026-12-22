"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import type { Profile } from "@/lib/auth";

export function UserRow({ user, self }: { user: Profile; self: boolean }) {
  const router = useRouter();
  const [delta, setDelta] = useState("");
  const [tier, setTier] = useState("standard");
  const [daily, setDaily] = useState(String(user.daily_request_limit));
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);

  async function update(change: { delta?: number; tier?: string; dailyLimit?: number; blocked?: boolean }) {
    setBusy(true);
    setStatus("");
    const response = await fetch("/api/admin/users", {
      method: "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ userId: user.id, ...change }),
    });
    setBusy(false);
    if (!response.ok) return setStatus((await response.json().catch(() => ({}))).error ?? "Error");
    setDelta("");
    setStatus("Guardado");
    router.refresh();
  }

  return (
    <div className="card space-y-3">
      <p className="break-all text-sm font-semibold">
        {user.email} <span className="text-muted">· {user.role} · {user.tier} · {user.credits} créditos{user.is_blocked ? " · BLOQUEADO" : ""}</span>
      </p>
      <div className="flex flex-wrap items-center gap-2 text-sm">
        <input aria-label="Créditos a sumar o restar" className="input !w-32" type="number" placeholder="+/- créditos" value={delta} onChange={(e) => setDelta(e.target.value)} />
        <select aria-label="Nivel de los créditos" className="input !w-32" value={tier} onChange={(e) => setTier(e.target.value)}>
          {["trial", "standard", "advanced", "premium"].map((t) => <option key={t}>{t}</option>)}
        </select>
        <button className="btn" disabled={busy || !Number.isInteger(Number(delta)) || !Number(delta)} onClick={() => update({ delta: Number(delta), tier })}>Ajustar</button>
        <label className="ml-2 text-muted" htmlFor={user.id}>Límite diario</label>
        <input id={user.id} className="input !w-24" type="number" min={0} value={daily} onChange={(e) => setDaily(e.target.value)} />
        <button className="btn" disabled={busy || daily === ""} onClick={() => update({ dailyLimit: Number(daily) })}>Guardar</button>
        {!self && <button className="btn" disabled={busy} onClick={() => update({ blocked: !user.is_blocked })}>{user.is_blocked ? "Desbloquear" : "Bloquear"}</button>}
        <span role="status" className="text-muted">{status}</span>
      </div>
    </div>
  );
}
