# NEXUS OS

Asistente personal para Android 14 o superior, sin root ni computadora. Entiende órdenes en español, maneja aplicaciones con tu permiso y
usa OpenUncensored como único proveedor de IA.

- **Instalarlo desde el teléfono:** [docs/MANUAL_INSTALACION.md](docs/MANUAL_INSTALACION.md)
- **Cómo está hecho:** [docs/ARQUITECTURA.md](docs/ARQUITECTURA.md)
- **Qué funciona y qué falta:** [ROADMAP.md](ROADMAP.md) y [docs/ERRORES_Y_PENDIENTES.md](docs/ERRORES_Y_PENDIENTES.md)

## Compilar

GitHub Actions compila, prueba y firma la APK en cada cambio dentro de `nexus-os/`. Se descarga del artefacto **NEXUS-OS-APK**.

En una computadora con JDK 17 y el SDK de Android:

```
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
```

Las pruebas en un Android emulado son lentas y solo corren si el mensaje del commit contiene `[device]`, en un pull request, o a mano desde
la pestaña Actions cuando el flujo esté en la rama principal.
