import type { Metadata } from "next";
import Link from "next/link";
import { supabaseConfigured } from "@/lib/supabase/env";
import { adminClient } from "@/lib/supabase/server";

export const dynamic = "force-dynamic";
export const metadata: Metadata = { title: "Condiciones de servicio · NEXUS AI" };

export default async function Condiciones() {
  const { data } = supabaseConfigured ? await adminClient().from("settings").select("support_contact").single() : { data: null };
  const contact = data?.support_contact || "el administrador de la plataforma";
  const sections: [string, React.ReactNode][] = [
    ["El servicio", "NEXUS AI da acceso a modelos de inteligencia artificial de un proveedor externo. Los modelos disponibles pueden cambiar. Las respuestas pueden ser incorrectas: compruébalas antes de usarlas, sobre todo en asuntos médicos, legales o financieros."],
    ["Edad y uso permitido", <>Debes tener 18 años o más. No se permite usar el servicio para actividades ilegales, dañar a otras personas o vulnerar derechos ajenos, ni para nada que prohíban las <a className="underline" href="https://openuncensored.com/terms" rel="noreferrer">condiciones del proveedor</a>. Eres responsable del uso que hagas de las respuestas. Las cuentas que abusen del servicio pueden bloquearse.</>],
    ["Plan gratuito", "Tiene un número limitado de mensajes al día y un presupuesto mensual común. Puede agotarse o cambiar. No incluye créditos."],
    ["Recargas y créditos", "Pagas por Yape y registras el número de operación; los créditos se acreditan cuando un administrador comprueba el pago. Cada operación solo puede registrarse una vez. Los créditos valen para los modelos del nivel que compraste y los inferiores, y conservan las condiciones del momento de la compra aunque después cambien los precios."],
    ["Cómo se descuentan", "Cada mensaje descuenta créditos según el coste real del modelo. Si una respuesta falla y no se puede confirmar qué cobró el proveedor, los créditos quedan retenidos hasta que se revise y verás el resultado en tu panel."],
    ["Interrupciones", "Si el servicio o tus modelos dejan de estar disponibles, conservas tu saldo y tu nivel, y podrás usarlos cuando se recuperen."],
    ["Contacto", <>Para dudas, reclamaciones o para eliminar tu cuenta, escribe a {contact}.</>],
  ];
  return (
    <main className="mx-auto max-w-2xl space-y-4 p-4">
      <Link href="/" className="btn inline-block">← Volver</Link>
      <h1 className="brand text-3xl">Condiciones de servicio</h1>
      <Link href="/privacidad" className="text-sm underline">Privacidad</Link>
      {sections.map(([title, text]) => (
        <section key={title} className="card space-y-1 text-sm">
          <h2 className="font-semibold">{title}</h2>
          <p className="text-muted">{text}</p>
        </section>
      ))}
    </main>
  );
}
