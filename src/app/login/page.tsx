"use client";

import Link from "next/link";
import { useActionState, useState } from "react";
import { Captcha } from "@/components/captcha";
import { authenticate, type AuthState } from "./actions";

export default function LoginPage() {
  const [state, action, pending] = useActionState<AuthState, FormData>(authenticate, {});
  const [mode, setMode] = useState<"signin" | "signup">("signin");
  return (
    <main className="flex min-h-dvh items-center justify-center p-4">
      <form action={action} className="card w-full max-w-sm space-y-4">
        <h1 className="brand text-3xl">NEXUS AI</h1>
        <p className="text-sm text-muted">{mode === "signin" ? "Inicia sesión" : "Crea tu cuenta"}</p>
        <input type="hidden" name="mode" value={mode} />
        <input className="input" name="email" type="email" placeholder="Correo" autoComplete="email" required />
        <input className="input" name="password" type="password" placeholder="Contraseña (mín. 8)" minLength={8}
          autoComplete={mode === "signin" ? "current-password" : "new-password"} required />
        {mode === "signup" && (
          <label className="flex items-start gap-2 text-sm text-muted">
            <input type="checkbox" name="terms" required className="mt-1" />
            <span>Tengo 18 años o más y acepto las <Link className="underline" href="/condiciones">condiciones</Link> y la <Link className="underline" href="/privacidad">privacidad</Link>.</span>
          </label>
        )}
        <Captcha resetKey={state} />
        {state.error && <p role="alert" className="text-sm text-red-400">{state.error}</p>}
        {state.notice && <p role="status" className="text-sm text-emerald-400">{state.notice}</p>}
        <button className="btn-primary w-full" disabled={pending}>
          {pending ? "Un momento…" : mode === "signin" ? "Entrar" : "Registrarme"}
        </button>
        <button type="button" className="w-full text-sm text-muted hover:text-white"
          onClick={() => setMode(mode === "signin" ? "signup" : "signin")}>
          {mode === "signin" ? "¿No tienes cuenta? Regístrate" : "Ya tengo cuenta"}
        </button>
      </form>
    </main>
  );
}
