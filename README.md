# NEXUS AI

MVP de plataforma SaaS multimodelo: Next.js, TypeScript, Tailwind y Supabase (PostgreSQL con RLS).

## Puesta en marcha

1. Requisitos: Node 20.9+ y un proyecto de Supabase.
2. Ejecuta `supabase/migrations/0001_init.sql` , `0002_reconciliation.sql` y `0003_freemium.sql` en el SQL Editor de Supabase (o `supabase db push`).
3. `cp .env.example .env.local` y completa las claves de Supabase.
4. En Supabase → Authentication → URL Configuration, añade `http://localhost:3000/auth/confirm` a las Redirect URLs.
5. `npm install && npm run dev` y abre http://localhost:3000.
6. Regístrate y convierte tu cuenta en administradora:

```sql
update public.profiles set role = 'admin' where email = 'tu@correo.com';
```

## Proveedores de IA

Sin configuración se usa el **modo demostración**. Para un proveedor real define `AI_PROVIDER`
(`openuncensored` u `openai-compatible`), `AI_BASE_URL`, `AI_API_KEY`, `AI_PROVIDER_AUTHORIZED=true`
(puedes usar la API) y `AI_COMMERCIAL_USE_AUTHORIZED=true` (puedes distribuirla comercialmente).
Después carga los modelos en `/admin`; no se incluye ninguno real.

Para otro protocolo, implementa `ChatProvider` (`src/lib/ai/types.ts`) y regístralo en `src/lib/ai/index.ts`.

## Freemium, paquetes y Yape

- **Gratuito:** modelos del grupo `free`, 5 mensajes al día (hora de Lima), 600 tokens, 1 solicitud a la vez.
- **De pago:** `trial` < `standard` < `advanced` < `premium`; cada nivel incluye los anteriores.
  Cada modelo cuesta un número fijo de créditos por mensaje. Sin créditos suficientes se vuelve al gratuito.
- **Yape:** en `/admin` crea paquetes; comprueba el pago en tu Yape y apruébalo con su número de operación.
- **Antiabuso:** en Supabase → Authentication activa *Confirm email* y *CAPTCHA* (Turnstile), y define
  `NEXT_PUBLIC_TURNSTILE_SITE_KEY`.

## Control de gasto

- `MONTHLY_SPEND_LIMIT_USD` (10) es el tope total por mes natural UTC. De él se aparta el presupuesto
  gratuito (2 por defecto); el resto es para clientes de pago. No se prestan entre sí.
- Antes de llamar al proveedor se reserva el peor caso en USD; después se registra el coste real.
- Fija los créditos de cada modelo de modo que cubran su coste máximo.
- El tope de la aplicación es una estimación previa. **Configura el límite duro en el proveedor.**

## Reservas interrumpidas

Si no se sabe si el proveedor cobró (error 5xx, timeout, respuesta cortada o proceso caído), los créditos
quedan retenidos en estado `review` y cuentan en el presupuesto. No se devuelven solos.
Al abrir `/admin` pasan a revisión las reservas con más de 10 minutos; el administrador elige devolver,
cobrar o devolver manteniendo el gasto, con un motivo. Cada cambio de estado queda en `usage_audit`.

## Comprobaciones

`npm run typecheck && npm run lint && npm run build`

`npm run test:db` verifica RLS, contabilidad, recuperación y concurrencia en un PostgreSQL desechable
(`DATABASE_URL` debe apuntar a una base vacía).
