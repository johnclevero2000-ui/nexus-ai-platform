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

## Proveedor de IA

`AI_PROVIDER=demo` simula respuestas. El único proveedor real es OpenUncensored: `AI_PROVIDER=openuncensored`,
`AI_API_KEY`, `AI_PROVIDER_AUTHORIZED=true` (puedes usar la API) y `AI_COMMERCIAL_USE_AUTHORIZED=true`
(puedes revenderla). Si falta algo, el chat queda no disponible. Todas las peticiones excluyen OpenRouter.

En `/admin` consulta el catálogo del proveedor y crea los modelos: al activarlos se comprueba que existen y que
los precios cubren al proveedor alternativo más caro.

## Freemium y recargas

- **Gratuito:** modelos `free`, 5 mensajes al día (hora de Lima), 600 tokens, 1 solicitud a la vez. Los alias
  de un mismo correo comparten cuota.
- **De pago:** `trial` < `standard` < `advanced` < `premium`, con un coste fijo en créditos por mensaje.
- **Yape:** define número y titular en `/admin` y crea paquetes. El cliente solicita en `/panel/recargar`;
  apruebas o rechazas en `/admin/recargas` tras comprobar el pago.
- **En demo** no se descuentan créditos ni se admiten recargas.
- **Antiabuso:** activa *Confirm email* y *CAPTCHA* (Turnstile) en Supabase → Authentication y define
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
