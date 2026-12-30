# Estado de NEXUS CODE

## Implementado

Proyectos y diez plantillas; explorador; editor con 18 lenguajes; diferencias con aprobación por partes; puntos de restauración; memoria y documentos de continuidad; índice y contexto mínimo; agente con diez modos, pausa, cancelación y recuperación; equipo de arquitecto, programador y revisor; Termux; GitHub por su API; compilación en GitHub Actions; vista previa y JavaScript aislados; perfiles de modelo; límites de gasto; integración con el Radar; Self Development; órdenes por voz y texto; diagnóstico.

## Limitaciones

- El editor no pliega código ni tiene varios cursores. En su lugar hay un esquema del archivo para saltar.
- El análisis local detecta errores de escritura, no de tipos. Kotlin, Java, Go, Rust y otros se comprueban de verdad al compilar.
- Las APK no se compilan en el teléfono: hace falta GitHub.
- Termux necesita instalarse y configurarse aparte. Una orden cada vez, sin tuberías.
- El JavaScript del teléfono no es Node: sin paquetes ni acceso a archivos.
- Archivos de más de 2 MB no se abren en el editor.
- Sin fusión automática de conflictos: eliges una de las dos versiones por archivo.
- El catálogo del proveedor no dice qué modelos programan bien. El perfil automático decide por nombre y precio.
- La copia de seguridad de Ajustes no incluye los proyectos. Expórtalos en ZIP o publícalos.
- Desinstalar NEXUS borra los proyectos que no estén en GitHub ni exportados.

## Pendiente

- Lo que figura como pendiente en `PRUEBAS_CODE.md`.
- Pruebas con modelos reales y una medida de calidad.
- Incluir los proyectos en la copia de seguridad.
- Comparar línea a línea al resolver conflictos.
