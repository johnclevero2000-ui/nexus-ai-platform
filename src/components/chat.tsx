"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { signOut } from "@/app/login/actions";

type Message = { role: "user" | "assistant"; content: string };
type Me = {
  email: string;
  credits: number;
  tier: string;
  freeUsed: number;
  freeLimit: number;
  isAdmin: boolean;
  demo: boolean;
  unavailable: boolean;
  held: number;
  inReview: number;
  unread: number;
  models: { id: string; label: string; description: string; creditCost: number; locked: boolean; paused: boolean }[];
  conversations: { id: string; title: string; model: string }[];
};

export function Chat() {
  const router = useRouter();
  const [me, setMe] = useState<Me | null>(null);
  const [model, setModel] = useState("");
  const [current, setCurrent] = useState<string | null>(null);
  const [messages, setMessages] = useState<Message[]>([]);
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [menu, setMenu] = useState(false);
  const abort = useRef<AbortController | null>(null);
  const end = useRef<HTMLDivElement>(null);

  const refresh = useCallback(async () => {
    const response = await fetch("/api/me");
    if (response.status === 401) return router.replace("/login");
    if (!response.ok) return setError("No se pudieron cargar tus datos.");
    const data: Me = await response.json();
    setMe(data);
    setModel((m) => (data.models.some((x) => x.id === m) ? m : (data.models[0]?.id ?? "")));
  }, [router]);

  useEffect(() => {
    // Carga inicial desde la API.
    // eslint-disable-next-line react-hooks/set-state-in-effect
    void refresh();
  }, [refresh]);
  useEffect(() => {
    end.current?.scrollIntoView({ block: "end" });
  }, [messages]);

  async function open(id: string | null) {
    if (busy) return;
    setMenu(false);
    setError("");
    setCurrent(id);
    setMessages([]);
    if (!id) return;
    const response = await fetch(`/api/conversations/${id}`);
    if (!response.ok) return setError("No se pudo abrir la conversación.");
    setMessages((await response.json()).messages);
    const saved = me?.conversations.find((c) => c.id === id)?.model;
    if (saved && me?.models.some((m) => m.id === saved)) setModel(saved);
  }

  async function remove(id: string) {
    if (busy || !window.confirm("¿Eliminar esta conversación?")) return;
    const response = await fetch(`/api/conversations/${id}`, { method: "DELETE" });
    if (!response.ok) return setError("No se pudo eliminar.");
    if (id === current) {
      setCurrent(null);
      setMessages([]);
    }
    await refresh();
  }

  async function send() {
    const message = text.trim();
    if (!message || busy || !model) return;
    setBusy(true);
    setError("");
    setText("");
    setMessages((m) => [...m, { role: "user", content: message }, { role: "assistant", content: "" }]);
    const controller = new AbortController();
    abort.current = controller;
    try {
      const response = await fetch("/api/chat", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ message, model, conversationId: current, requestId: crypto.randomUUID() }),
        signal: controller.signal,
      });
      if (!response.ok || !response.body) {
        const data = await response.json().catch(() => ({}));
        setMessages((m) => m.slice(0, -2));
        setText(message);
        throw new Error(data.error ?? "No se pudo enviar.");
      }
      const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
      let buffer = "";
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += value;
        const lines = buffer.split("\n");
        buffer = lines.pop() ?? "";
        for (const line of lines.filter(Boolean)) {
          const event = JSON.parse(line);
          if (event.type === "meta") setCurrent(event.conversationId);
          if (event.type === "delta")
            setMessages((m) => [...m.slice(0, -1), { role: "assistant", content: m[m.length - 1].content + event.text }]);
          if (event.type === "error") setError(event.message);
        }
      }
    } catch (e) {
      if (!controller.signal.aborted) setError(e instanceof Error ? e.message : "Error de red.");
    } finally {
      setBusy(false);
      // Quita la burbuja vacía si no llegó respuesta.
      setMessages((m) => (m.at(-1)?.role === "assistant" && !m.at(-1)?.content ? m.slice(0, -1) : m));
      await refresh();
    }
  }

  return (
    <div className="flex h-dvh overflow-hidden">
      {menu && <button aria-label="Cerrar menú" className="fixed inset-0 z-10 bg-black/60 md:hidden" onClick={() => setMenu(false)} />}
      <aside className={`fixed inset-y-0 left-0 z-20 flex w-72 flex-col border-r border-line bg-panel p-3 transition-transform md:static md:translate-x-0 ${menu ? "" : "invisible -translate-x-full md:visible"}`}>
        <p className="brand px-2 py-2 text-xl">NEXUS AI</p>
        <button className="btn-primary my-2" onClick={() => open(null)} disabled={busy}>+ Nueva conversación</button>
        <nav className="min-h-0 flex-1 space-y-1 overflow-y-auto">
          {me?.conversations.map((c) => (
            <div key={c.id} className={`flex items-center rounded-lg ${c.id === current ? "bg-white/10" : "hover:bg-white/5"}`}>
              <button className="flex-1 truncate px-3 py-2.5 text-left text-sm" onClick={() => open(c.id)}>{c.title}</button>
              <button aria-label={`Eliminar ${c.title}`} className="px-3 py-2 text-muted hover:text-red-400" onClick={() => remove(c.id)}>×</button>
            </div>
          ))}
        </nav>
        <div className="space-y-2 border-t border-line pt-3 text-sm">
          <div className="rounded-xl border border-line p-3">
            <span className="text-muted">Créditos · plan {me?.tier ?? "—"}</span>
            <strong className="block text-2xl">{me?.credits.toLocaleString("es") ?? "—"}</strong>
          </div>
          <Link className="btn block" href="/panel">Mi panel y consumo{me?.unread ? ` (${me.unread} avisos)` : ""}</Link>
          <Link className="btn block" href="/panel/recargar">Recargar créditos</Link>
          {me?.isAdmin && <Link className="btn block" href="/admin">Administración</Link>}
          <form action={signOut}>
            <button className="btn w-full truncate">Cerrar sesión · {me?.email}</button>
          </form>
        </div>
      </aside>

      <main className="flex min-w-0 flex-1 flex-col">
        <header className="flex items-center gap-2 border-b border-line p-3">
          <button className="btn md:hidden" aria-label="Abrir menú" onClick={() => setMenu(true)}>☰</button>
          <select aria-label="Modelo" className="input max-w-64 !py-2 !text-sm" value={model} onChange={(e) => setModel(e.target.value)} disabled={busy}>
            {me?.models.map((m) => (
              <option key={m.id} value={m.id} disabled={m.locked} title={m.description}>
                {m.locked ? "🔒 " : ""}{m.label}{m.paused ? " · en pausa" : ""}{m.creditCost ? ` · ~${m.creditCost} cr` : ""}
              </option>
            ))}
          </select>
          <span className="ml-auto whitespace-nowrap rounded-full border border-line px-3 py-1 text-xs text-muted">
            {me?.tier === "free" ? `Gratis hoy ${me.freeUsed}/${me.freeLimit}` : `◆ ${me?.credits ?? "—"}`}
          </span>
        </header>
        {me?.unavailable && (
          <p role="alert" className="border-b border-red-500/30 bg-red-500/10 px-4 py-2 text-xs text-red-300">
            SERVICIO NO DISPONIBLE — El asistente está en pausa. No se cobra ningún mensaje y tus créditos se conservan.
          </p>
        )}
        {!!me && !me.unavailable && !me.demo && me.tier !== "free" && !me.models.some((m) => !m.locked && !m.paused) && (
          <p role="alert" className="border-b border-amber-500/30 bg-amber-500/10 px-4 py-2 text-xs text-amber-300">
            Los modelos de tu plan están temporalmente no disponibles. Tu saldo y tu nivel se conservan.
          </p>
        )}
        {!!me?.inReview && (
          <Link href="/panel" className="border-b border-line px-4 py-2 text-xs text-muted hover:text-white">
            {me.inReview} {me.inReview === 1 ? "operación" : "operaciones"} en conciliación · {me.held} créditos retenidos, no perdidos. Ver detalle →
          </Link>
        )}
        {me?.demo && (
          <p className="border-b border-amber-500/30 bg-amber-500/10 px-4 py-2 text-xs text-amber-300">
            MODO DEMOSTRACIÓN — Las respuestas son simuladas. No se descuentan créditos ni se admiten recargas.
          </p>
        )}

        <div className="flex-1 overflow-y-auto px-4 py-6">
          <div className="mx-auto max-w-3xl space-y-5">
            {messages.length === 0 && (
              <div className="pt-16 text-center">
                <h1 className="brand text-3xl">¿En qué puedo ayudarte?</h1>
                <p className="mt-2 text-muted">Elige un modelo y empieza a conversar.</p>
              </div>
            )}
            {messages.map((m, i) => (
              <div key={i} className={m.role === "user" ? "flex justify-end" : ""}>
                <div className={`whitespace-pre-wrap break-words leading-relaxed ${m.role === "user" ? "max-w-[85%] rounded-2xl bg-accent/20 px-4 py-2.5" : ""}`}>
                  {m.content || <span className="animate-pulse text-muted">Pensando…</span>}
                </div>
              </div>
            ))}
            <div ref={end} />
          </div>
        </div>

        <div className="px-3 pb-[max(0.75rem,env(safe-area-inset-bottom))]">
          <div className="mx-auto max-w-3xl">
            {error && <p role="alert" className="mb-2 text-sm text-red-400">{error}</p>}
            <div className="flex items-end gap-2 rounded-2xl border border-line bg-panel p-2 focus-within:border-accent">
              <button className="btn" aria-label="Adjuntar archivo" title="Próximamente"
                onClick={() => setError("Los archivos adjuntos estarán disponibles próximamente.")}>📎</button>
              <textarea aria-label="Mensaje" rows={1} maxLength={8000} value={text} placeholder="Escribe un mensaje…"
                className="max-h-40 min-h-10 flex-1 resize-none bg-transparent py-2 outline-none [field-sizing:content]"
                onChange={(e) => setText(e.target.value)}
                onKeyDown={(e) => {
                  // En táctil, Enter inserta salto de línea.
                  if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing && !matchMedia("(pointer: coarse)").matches) {
                    e.preventDefault();
                    void send();
                  }
                }} />
              {busy
                ? <button className="btn" onClick={() => abort.current?.abort()}>Detener</button>
                : <button className="btn-primary" onClick={send} disabled={!text.trim() || !model}>Enviar</button>}
            </div>
            <p className="mt-1.5 text-center text-xs text-muted">La IA puede equivocarse. Detener una respuesta también puede consumir créditos. <Link className="underline" href="/condiciones">Condiciones</Link> · <Link className="underline" href="/privacidad">Privacidad</Link></p>
          </div>
        </div>
      </main>
    </div>
  );
}
