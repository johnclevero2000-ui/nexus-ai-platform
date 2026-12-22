"use server";

import { headers } from "next/headers";
import { redirect } from "next/navigation";
import { supabaseConfigured } from "@/lib/supabase/env";
import { userClient } from "@/lib/supabase/server";

export type AuthState = { error?: string; notice?: string };

export async function authenticate(_state: AuthState, form: FormData): Promise<AuthState> {
  if (!supabaseConfigured) return { error: "Supabase no está configurado." };
  const email = String(form.get("email") ?? "").trim();
  const password = String(form.get("password") ?? "");
  if (!email || password.length < 8) return { error: "Introduce tu correo y una contraseña de 8 caracteres o más." };
  const captchaToken = String(form.get("captchaToken") ?? "") || undefined;
  const supabase = await userClient();

  if (form.get("mode") === "signup") {
    if (!form.has("terms")) return { error: "Debes tener 18 años o más y aceptar las condiciones." };
    const origin = (await headers()).get("origin") ?? "";
    const { data, error } = await supabase.auth.signUp({ email, password, options: { emailRedirectTo: `${origin}/auth/confirm`, captchaToken, data: { terms_accepted_at: new Date().toISOString() } } });
    if (error) return { error: "No se pudo crear la cuenta. Revisa los datos o inténtalo más tarde." };
    if (!data.session) return { notice: "Revisa tu correo para confirmar la cuenta." };
  } else {
    const { error } = await supabase.auth.signInWithPassword({ email, password, options: { captchaToken } });
    if (error) return { error: "Credenciales incorrectas o cuenta sin confirmar." };
  }
  redirect("/");
}

export async function signOut() {
  await (await userClient()).auth.signOut();
  redirect("/login");
}
