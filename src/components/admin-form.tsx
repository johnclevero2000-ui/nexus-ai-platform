"use client";

import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";

export type Field = {
  name: string;
  label: string;
  type?: "text" | "number" | "checkbox" | "hidden";
  options?: [string, string][];
  value?: string | number | boolean;
  optional?: boolean;
};

export function AdminForm({ kind, fields, submit }: { kind: string; fields: Field[]; submit: string }) {
  const router = useRouter();
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);

  async function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const values = new FormData(form);
    const data = Object.fromEntries(fields.map((f) => [f.name, f.type === "checkbox" ? values.has(f.name) : String(values.get(f.name) ?? "")]));
    setBusy(true);
    setStatus("");
    const response = await fetch("/api/admin/config", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ kind, data }),
    });
    setBusy(false);
    if (!response.ok) return setStatus((await response.json().catch(() => ({}))).error ?? "Error");
    setStatus("Guardado");
    if (kind === "payment") form.reset();
    router.refresh();
  }

  return (
    <form onSubmit={send} className="grid gap-2 text-sm sm:grid-cols-2">
      {fields.map((f) =>
        f.type === "hidden" ? <input key={f.name} type="hidden" name={f.name} value={String(f.value ?? "")} /> : (
          <label key={f.name} className={f.type === "checkbox" ? "flex items-center gap-2" : "space-y-1"}>
            {f.type === "checkbox" && <input type="checkbox" name={f.name} defaultChecked={Boolean(f.value)} />}
            <span className="text-muted">{f.label}</span>
            {f.options ? (
              <select className="input" name={f.name} defaultValue={String(f.value ?? f.options[0]?.[0] ?? "")}>
                {f.options.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
              </select>
            ) : f.type !== "checkbox" && (
              <input className="input" name={f.name} type={f.type ?? "text"} step="any" defaultValue={String(f.value ?? "")} required={!f.optional} />
            )}
          </label>
        ),
      )}
      <button className="btn sm:col-span-2" disabled={busy}>{submit}</button>
      <p role="status" className="text-muted sm:col-span-2">{status}</p>
    </form>
  );
}
