"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";

export function ModelCatalog() {
  const router = useRouter();
  const [id, setId] = useState("");
  const [result, setResult] = useState("");
  const [models, setModels] = useState<string[]>([]);

  async function query(model: string) {
    setResult("Consultando…");
    const response = await fetch(`/api/admin/models${model ? `?id=${encodeURIComponent(model)}` : ""}`);
    const data = await response.json().catch(() => ({}));
    if (!response.ok) return setResult(data.error ?? "Error");
    if (data.models) {
      setModels(data.models);
      return setResult(`${data.models.length} modelos. Elige uno para ver sus precios.`);
    }
    const p = data.prices;
    setResult(p
      ? `Precio máximo sin OpenRouter (US$/M): entrada ${p.input}, salida ${p.output}. Rutas: ${p.routes}. ${p.available ? "Disponible." : "NO disponible ahora."}`
      : "El proveedor no publica precios completos para este modelo: no se puede activar.");
  }

  async function refreshPrices() {
    setResult("Comprobando…");
    const response = await fetch("/api/admin/models", { method: "POST" });
    const data = await response.json().catch(() => ({}));
    if (!response.ok) return setResult(data.error ?? "Error");
    setResult(`${data.checked} comprobados, ${data.failed} sin respuesta, ${data.deactivated} desactivados.`);
    router.refresh();
  }

  return (
    <section className="card space-y-2 text-sm">
      <h2 className="font-semibold">Catálogo de OpenUncensored</h2>
      <div className="flex gap-2">
        <input className="input" list="provider-models" placeholder="Identificador del modelo" value={id} onChange={(e) => setId(e.target.value)} />
        <datalist id="provider-models">{models.map((m) => <option key={m} value={m} />)}</datalist>
        <button type="button" className="btn" onClick={() => query(id.trim())} disabled={!id.trim()}>Precios</button>
        <button type="button" className="btn" onClick={() => query("")}>Listar</button>
      </div>
      <button type="button" className="btn" onClick={refreshPrices}>Actualizar precios y disponibilidad (sin consumo)</button>
      <p role="status" className="break-words text-muted">{result}</p>
    </section>
  );
}
