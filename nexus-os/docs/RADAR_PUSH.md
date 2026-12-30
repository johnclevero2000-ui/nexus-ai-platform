# Avisos push (opcional, sin activar)

Hoy el radar pregunta cada 15, 30 o 60 minutos. Un servidor propio podría avisar antes y gastar menos batería. **No está activado ni hay nada contratado**: este
documento dice cómo se haría y qué falta. La aplicación no incluye Firebase ni ninguna pieza sin usar.

## Qué se ganaría

| | Hoy | Con push |
|---|---|---|
| Proyecto nuevo de cualquiera | 15–60 min | 2–5 min: el servidor también depende de la búsqueda de GitHub |
| Versión de un repositorio tuyo | 15–60 min | Segundos, con webhook |
| Versión de un repositorio ajeno | 15–60 min | 1–5 min: no se puede poner un webhook en lo que no es tuyo |

## Piezas

1. **Servidor**: una función programada cada minuto que hace las mismas búsquedas que `Planner` y recibe webhooks de tus repositorios, comprobando su firma
   `X-Hub-Signature-256`. Tiene que ser una cuenta aparte: **no usar el Supabase de NEXUS AI**.
2. **Firebase Cloud Messaging**, gratuito, en un proyecto tuyo.
3. **Teléfono**: añadir `firebase-messaging`, un servicio que reciba el mensaje y un interruptor en Configuración.

## Contrato del mensaje

```json
{ "v": 1, "source": "GITHUB", "names": ["dueño/repositorio"] }
```

El mensaje es solo una pista. El teléfono valida cada nombre con `Canonical.github`, acepta 20 como mucho y pide los datos a GitHub con `RadarEngine.fetch`. Así, un
servidor comprometido no podría inventar proyectos, enlaces ni textos, ni gastar tokens. El token de FCM es lo único que el servidor sabría del teléfono.

## Qué falta para activarlo

- Tu autorización y un proyecto de Firebase a tu nombre (`google-services.json`; no es secreto, pero es tuyo).
- Elegir dónde corre el servidor. Con un plan gratuito debería bastar para una persona, sin comprobar.
- Un permiso de GitHub de solo lectura para el servidor, distinto del tuyo.
