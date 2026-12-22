# NEXUS AI

MVP de plataforma SaaS multimodelo: Next.js, TypeScript, Tailwind y Supabase (PostgreSQL con RLS).

## Puesta en marcha

1. Requisitos: Node 20.9+ y un proyecto de Supabase.
2. Ejecuta `0001_init.sql`, `0002_reconciliation.sql`, `0003_freemium.sql`, `0004_economics.sql` y
   `0005_closing.sql` (carpeta
   `supabase/migrations`), en ese orden, en el SQL Editor de Supabase (o `supabase db push`).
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

En `/admin` consulta el catálogo del proveedor (no genera consumo; basta con la clave) y crea los modelos. Al activarlos
el servidor comprueba que están disponibles y que tus precios cubren la ruta más cara. Un precio vale 24 horas como máximo:
el servidor lo renueva solo a media vigencia, cuando alguien usa el chat o las recargas, y sin consumo. Si no puede
verificarlo, el modelo queda en pausa para todos los planes y se recupera en la siguiente comprobación correcta. Las
peticiones no admiten que el router cambie de modelo.

## Economía de créditos

- Créditos cobrados = ⌈coste US$ × créditos por US$ × multiplicador⌉. La equivalencia inicial es 1000 créditos por US$
  (1 crédito = US$0,001). **Multiplicador, tipo de cambio y margen mínimo los defines tú en `/admin`**; hasta entonces no
  se activan paquetes ni se cobran mensajes.
- Se reserva el peor caso y se cobra el coste real: el informado por el proveedor o, si informa 0 o nada, tokens × tarifa.
  Sin tokens se estima por longitud y queda marcado. Nunca se cobra más que lo reservado.
- Margen bruto de un paquete = 1 − coste / ingreso, con coste = créditos ÷ (créditos por US$ × multiplicador) e ingreso =
  soles ÷ tipo de cambio. No incluye impuestos ni otros gastos. Un paquete por debajo del mínimo no puede estar activo.
- Cada cambio de parámetros crea una versión de la política. **Los créditos vendidos conservan las condiciones del momento
  en que se solicitó la compra**; las nuevas solo se aplican a compras posteriores.
- Un paquete solo se ofrece si cumple el margen y hay un modelo utilizable de su mismo nivel. Una avería posterior al
  pago no afecta al saldo ni al nivel.
- Cada compra crea un lote de su nivel. Un modelo solo consume lotes de su nivel o superiores, empezando por el más bajo
  y, dentro de él, por el más antiguo.
  Todo movimiento queda en `credit_ledger`, que no se puede modificar.

## Freemium y recargas

- **Gratuito:** modelos `free`, 5 mensajes al día (hora de Lima), 600 tokens, 1 solicitud a la vez. Los alias
  de un mismo correo comparten cuota.
- **De pago:** `trial` < `standard` < `advanced` < `premium`. Sin saldo se vuelve al plan gratuito.
- **Yape:** define número y titular en `/admin` y crea paquetes. El cliente solicita en `/panel/recargar`;
  apruebas o rechazas en `/admin/recargas` tras comprobar el pago. Un número de operación no se puede repetir nunca, ni
  tras un rechazo; si hubo un error, usa *Corregir* en la solicitud existente (con motivo, queda auditado).
- **En demo** no se descuentan créditos ni se admiten recargas.
- **Antiabuso:** activa *Confirm email* y *CAPTCHA* (Turnstile) en Supabase → Authentication y define
  `NEXT_PUBLIC_TURNSTILE_SITE_KEY`. Además hay un tope gratuito por red (20 al día); requiere que tu alojamiento
  fije `X-Forwarded-For`.

## Control de gasto

- `MONTHLY_SPEND_LIMIT_USD` (10) es el tope total por mes natural UTC. Dentro de él, `/admin` fija presupuestos
  independientes: gratuito (2) y comercial (8). No se prestan entre sí.
- 24 solicitudes simultáneas en toda la plataforma (configurable), con concesiones en PostgreSQL que vencen a los 180 s.
- Antes de llamar al proveedor se reserva el peor caso en USD; después se registra el coste real.
- El tope de la aplicación es una estimación previa. **Configura el límite duro en el proveedor.**

## Reservas interrumpidas

Si no se sabe si el proveedor cobró (respuesta vacía, error 5xx, timeout, corte, *Detener* o proceso caído), los créditos
quedan retenidos en estado `review` y cuentan en el presupuesto. No se devuelven solos.
Al abrir `/admin` pasan a revisión las reservas con más de 10 minutos; el administrador elige devolver,
cobrar (con el coste que muestre el proveedor) o devolver manteniendo el gasto, con un motivo. El cliente ve en su panel los créditos retenidos, el motivo general y el resultado. Cada cambio de estado queda en `usage_audit`.

## Comprobaciones

`npm run typecheck && npm run lint && npm run build`

`npm run test:db` verifica RLS, contabilidad, recuperación y concurrencia en un PostgreSQL desechable
(`DATABASE_URL` debe apuntar a una base vacía).

`npm run test:integration` recorre las rutas API con PostgREST y un proveedor **simulado** (`DATABASE_URL` vacía y
`POSTGREST` con la ruta del binario). No llama a servicios reales.
