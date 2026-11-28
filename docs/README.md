# Wear Code: notas de diseño

Wear Code es un cliente no oficial para Wear OS, en Kotlin con Compose for Wear OS, que se conecta directamente a un servidor de T3 Code sin modificar para ver qué agentes necesitan atención y desbloquearlos desde el reloj.

## Documentos

1. [01-spec.md](01-spec.md): problema, alcance (F1–F14), comportamiento y criterios de aceptación.
2. [02-diseno.md](02-diseno.md): arquitectura, autenticación, protocolo, datos, comandos, ciclo de vida, Tile, Complication y pantallas.
3. [03-tareas.md](03-tareas.md): fases y tareas con su criterio de terminado. Estimación: 7–9 semanas para una persona.
4. [04-pruebas.md](04-pruebas.md): pruebas por nivel y checklist de aceptación.
5. [05-decisiones.md](05-decisiones.md): decisiones tomadas, supuestos a validar, decisiones pendientes y riesgos.

## Lo esencial

- No se toca nada fuera de la app del reloj: ni la app móvil, ni el servidor, ni los contratos.
- El reloj se empareja con un código de Sharing & access y usa el mismo protocolo público que los clientes oficiales.
- Las notificaciones siguen llegando desde el teléfono; el reloj añade lista, aprobaciones, respuestas, detener, posponer, archivar, tarea nueva por voz, abrir en el teléfono, Tile y Complication.
- Ruta recomendada: el hostname del túnel de T3 Connect del servidor con un código de emparejamiento normal, sin Clerk en el reloj (probado contra un túnel real el 2026-11-27: emparejar, ticket, socket y suscripción funcionan). También URL pública propia y red local; la VPN del teléfono (NetBird o Tailscale) según la fase 0.
- Los datos del protocolo salen de T3 Code en el commit `f22ff0003be`.

## Estado

Primera iteración implementada (2026-11-27): todas las funciones F1–F14, 36 pruebas unitarias más 3 que solo corren contra un servidor de desarrollo, integración contra un servidor real de desarrollo, y pruebas en el emulador y en un Pixel Watch 5. Detalle en [05-decisiones.md](05-decisiones.md#resultados-de-la-implementación).

## Siguiente paso

Emparejar el reloj con el servidor real por el túnel de T3 Connect y usarlo a diario; después, lo pendiente de [03-tareas.md](03-tareas.md#estado-2026-11-27): Complication en una esfera, ruta por NetBird/Bluetooth, tamaño comprimido, batería, accesibilidad y resto de idiomas.
