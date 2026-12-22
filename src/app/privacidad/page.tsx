import type { Metadata } from "next";
import Link from "next/link";
import { supabaseConfigured } from "@/lib/supabase/env";
import { adminClient } from "@/lib/supabase/server";

export const dynamic = "force-dynamic";
export const metadata: Metadata = { title: "Privacidad y condiciones · NEXUS AI" };

export default async function Privacidad() {
  const { data } = supabaseConfigured ? await adminClient().from("settings").select("support_contact").single() : { data: null };
  const contact = data?.support_contact || "el administrador de la plataforma";
  const sections: [string, React.ReactNode][] = [
    ["Datos que guardamos", "Tu correo, tus conversaciones, tu consumo (modelo, tokens, créditos y fecha), tus solicitudes de recarga con su número de operación Yape y, para evitar abusos del plan gratuito, una huella cifrada de tu red en lugar de tu dirección IP. La contraseña la gestiona el servicio de autenticación y nunca la vemos."],
    ["Uso de tus conversaciones", "Se guardan para mostrarte el historial y dar contexto a tus siguientes mensajes. No aparecen en el panel de administración ni en los registros técnicos. No envíes contraseñas, datos bancarios ni información de terceros."],
    ["Proveedor externo", <>Para responder, tu mensaje y el contexto de la conversación se envían a OpenUncensored y a los proveedores que este utilice, que se rigen por sus propias <a className="underline" href="https://openuncensored.com/terms" rel="noreferrer">condiciones</a> y <a className="underline" href="https://openuncensored.com/privacy" rel="noreferrer">política de privacidad</a>. No les enviamos tu correo.</>],
    ["Conservación", "Las conversaciones se conservan hasta que las elimines o se elimine tu cuenta. Los registros de consumo, pagos y auditoría se conservan mientras sean necesarios para la contabilidad y las obligaciones legales, también después de eliminar la cuenta y sin tu correo."],
    ["Eliminar tu cuenta", <>Puedes borrar cada conversación desde el chat. Para eliminar la cuenta, escribe desde tu correo registrado a {contact}. Se borrarán tu perfil, tus conversaciones y el saldo que quede.</>],
    ["Edad y uso permitido", "Debes tener 18 años o más. No se permite usar el servicio para actividades ilegales, dañar a otras personas o vulnerar derechos ajenos, ni para nada que prohíban las condiciones del proveedor. Eres responsable del uso que hagas de las respuestas, que pueden ser incorrectas."],
    ["Créditos", "Cada mensaje descuenta créditos según el coste real del modelo. Si no se puede confirmar qué cobró el proveedor, los créditos quedan retenidos hasta que un administrador lo revise."],
  ];
  return (
    <main className="mx-auto max-w-2xl space-y-4 p-4">
      <Link href="/" className="btn inline-block">← Volver</Link>
      <h1 className="brand text-3xl">Privacidad y condiciones</h1>
      {sections.map(([title, text]) => (
        <section key={title} className="card space-y-1 text-sm">
          <h2 className="font-semibold">{title}</h2>
          <p className="text-muted">{text}</p>
        </section>
      ))}
    </main>
  );
}
