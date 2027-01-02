# NEXUS OS

Asistente personal para Android 14 o superior, sin root ni computadora. Entiende órdenes en español, maneja aplicaciones con tu permiso y
usa OpenUncensored como único proveedor de IA. Su radar descubre proyectos recién publicados y te avisa, sin gastar tokens. NEXUS CODE crea, edita,
prueba y publica programas desde el teléfono.

- **Instalarlo desde el teléfono:** [docs/MANUAL_INSTALACION.md](docs/MANUAL_INSTALACION.md)
- **Configurar el radar:** [docs/MANUAL_RADAR.md](docs/MANUAL_RADAR.md)
- **Pruebas y consumo del radar:** [docs/INFORME_RADAR.md](docs/INFORME_RADAR.md)
- **Evaluación de MM-Freefall y Stark Vision:** [docs/EVALUACION_PROYECTOS.md](docs/EVALUACION_PROYECTOS.md)
- **Auditoría:** [fallos encontrados, arreglos y qué no cubre](docs/AUDITORIA.md)
- **Diseño rojo y negro:** [rutas antes y después, pruebas y pendientes](docs/DISENO_ROJO.md)
- **NEXUS AGENTS:** [manual, seguridad, pruebas y pendientes](docs/NEXUS_AGENTS.md)
- **NEXUS Studio:** [páginas y bots desde el teléfono](docs/NEXUS_STUDIO.md)
- **NEXUS CODE:** [manual](docs/MANUAL_NEXUS_CODE.md), [seguridad](docs/SEGURIDAD_CODE.md), [consumo](docs/CONSUMO_CODE.md), [pruebas](docs/PRUEBAS_CODE.md), [arquitectura](docs/ARQUITECTURA_CODE.md) y [estado](docs/ROADMAP_CODE.md)
- **NEXUS AGENT CORE:** [el motor Hermes Agent: instalar, usar, seguridad, consumo y límites](docs/NEXUS_AGENT_CORE.md)
- **Cómo está hecho:** [docs/ARQUITECTURA.md](docs/ARQUITECTURA.md)
- **Qué funciona y qué falta:** [ROADMAP.md](ROADMAP.md) y [docs/ERRORES_Y_PENDIENTES.md](docs/ERRORES_Y_PENDIENTES.md)

## Compilar

GitHub Actions compila, prueba y firma la APK en cada cambio dentro de `nexus-os/`. Las versiones publicadas están en **Releases**.

En una computadora con JDK 17 y el SDK de Android:

```
./gradlew :core:test :app:assembleDebug
```

El mensaje del commit decide lo que tarda más:

- `[device]`: pruebas en Android 14 emulado
- `[device-all]`: en Android 14, 15, 16 y 17
- `[device-17]`: solo Android 17
- `[manos]`, junto a `[device]` o `[device-17]`: solo aprender por demostración y tocar una página; nunca publica
- `[nucleo]`, junto a `[device]` o `[device-17]`: solo NEXUS AGENT CORE, con Hermes de verdad en Termux; nunca publica
- `[radar]`, junto a `[device]`: solo las pruebas del radar, para iterar; nunca publica
- `[final]`, junto a `[release]` en `nexus-agents` o `nexus-rojo`: publica como versión normal en vez de «de prueba»
- `[agents]`, junto a `[device]`: solo las pruebas de NEXUS AGENTS; nunca publica
- `[rojo]`, junto a `[device]`: solo las pruebas de la auditoría y del diseño; nunca publica
- `[humo]`, junto a `[device]` y una de las anteriores: añade el recorrido por la APK optimizada; nunca publica
- `[code]`, junto a `[device]`: solo las pruebas de NEXUS CODE; nunca publica
- `[release]`, junto a `[device]` o `[device-all]`: publica la APK si todo pasa
