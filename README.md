# NEXUS AI

MVP de plataforma SaaS multimodelo: Next.js, TypeScript, Tailwind y Supabase (PostgreSQL con RLS).

## Puesta en marcha

1. Requisitos: Node 20.9+ y un proyecto de Supabase.
2. Ejecuta `supabase/migrations/0001_init.sql` y después `0002_reconciliation.sql` en el SQL Editor de Supabase (o `supabase db push`).
3. `cp .env.example .env.local` y completa las claves de Supabase.
4. En Supabase → Authentication → URL Configuration, añade `http://localhost:3000/auth/confirm` a las Redirect URLs.
5. `npm install && npm run dev` y abre http://localhost:3000.
6. Regístrate y convierte tu cuenta en administradora:

```sql
update public.profiles set role = 'admin' where email = 'tu@correo.com';
```

## Proveedores de IA

Sin configuración se usa el **modo demostración**. Para un proveedor real define `AI_PROVIDER`
(`openai-compatible`, `openrouter` u `openuncensored`), `AI_API_KEY`, `AI_MODEL` (o `AI_MODELS`),
`AI_BASE_URL` (opcional solo en OpenRouter), los precios por modelo y dos confirmaciones independientes:
`AI_PROVIDER_AUTHORIZED=true` (estás autorizado a usar la API) y `AI_COMMERCIAL_USE_AUTHORIZED=true`
(sus condiciones permiten la distribución comercial). Si falta algo, la app queda en modo demostración.

Para otro protocolo, implementa `ChatProvider` (`src/lib/ai/types.ts`) y regístralo en `src/lib/ai/index.ts`.

## Control de gasto

- 1 crédito = US$0,001. Cada cuenta nueva recibe 100 créditos.
- Antes de llamar al proveedor se reserva el peor caso; después se liquida el consumo real.
  Si el proveedor no informa el uso, se cobra la reserva. Si consta que no hubo cargo, se devuelve.
- `MONTHLY_SPEND_LIMIT_USD` (10 por defecto) es un tope global por mes natural UTC.
- Límites por minuto, por día y de solicitudes simultáneas por usuario.
- **Declara los precios reales** (`AI_INPUT_USD_PER_1M`, `AI_OUTPUT_USD_PER_1M` o `AI_MODELS`):
  son obligatorios y el tope se calcula con ellos. Configura además un límite de gasto en la cuenta del proveedor.
- El tope de la aplicación es una estimación previa: si el proveedor factura más que la reserva, se
  registra el coste real (puede rebasar el tope), al usuario no se le cobra por encima de lo reservado
  y el exceso queda en `usage_events.unbilled_credits`. **El límite duro debe estar en el proveedor.**
  Desviaciones: `select * from usage_events where cost_usd > reserved_cost_usd;`

## Reservas interrumpidas

Si no se sabe si el proveedor cobró (error 5xx, timeout, respuesta cortada o proceso caído), los créditos
quedan retenidos en estado `review` y cuentan en el presupuesto. No se devuelven solos.
Al abrir `/admin` pasan a revisión las reservas con más de 10 minutos; el administrador elige devolver,
cobrar o devolver manteniendo el gasto, con un motivo. Cada cambio de estado queda en `usage_audit`.

## Antes de producción

Activa la confirmación de correo y CAPTCHA en Supabase Auth: cada cuenta nueva recibe créditos.

## Comprobaciones

`npm run typecheck && npm run lint && npm run build`

`npm run test:db` verifica RLS, contabilidad, recuperación y concurrencia en un PostgreSQL desechable
(`DATABASE_URL` debe apuntar a una base vacía).
