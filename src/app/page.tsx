import { Chat } from "@/components/chat";
import { requireProfile } from "@/lib/auth";
import { supabaseConfigured } from "@/lib/supabase/env";

export const dynamic = "force-dynamic";

export default async function Home() {
  if (!supabaseConfigured) {
    return (
      <main className="mx-auto max-w-lg p-8">
        <h1 className="brand text-3xl">NEXUS AI</h1>
        <p className="mt-4 text-muted">
          Falta configurar Supabase. Copia <code>.env.example</code> a <code>.env.local</code> y sigue los pasos del README.
        </p>
      </main>
    );
  }
  await requireProfile();
  return <Chat />;
}
