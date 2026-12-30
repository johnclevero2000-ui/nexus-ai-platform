# NEXUS OS

Asistente personal para Android 14 o superior, sin root ni computadora. Entiende órdenes en español, maneja aplicaciones con tu permiso y
usa OpenUncensored como único proveedor de IA. Su radar descubre proyectos recién publicados y te avisa, sin gastar tokens.

- **Instalarlo desde el teléfono:** [docs/MANUAL_INSTALACION.md](docs/MANUAL_INSTALACION.md)
- **Configurar el radar:** [docs/MANUAL_RADAR.md](docs/MANUAL_RADAR.md)
- **Pruebas y consumo del radar:** [docs/INFORME_RADAR.md](docs/INFORME_RADAR.md)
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
- `[device-all]`: en Android 14, 15 y 16
- `[release]`, junto a uno de los anteriores: publica la APK si todo pasa
