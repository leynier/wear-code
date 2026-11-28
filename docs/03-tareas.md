# Tareas: T3 Code para Wear OS

## Estado (2026-11-27)

Implementado y probado en esta primera iteración: fases 1 a 6 completas en funcionalidad, más partes de la 0 y la 7. Detalle en [05-decisiones.md](05-decisiones.md#resultados-de-la-implementación).

| Fase | Estado |
|---|---|
| 0 | T0.1 parcial (formato de mensajes confirmado con tráfico real); T0.2 hecho; T0.3 parcial (túnel y localhost probados; NetBird y Bluetooth sin probar); T0.4 parcial (tamaño sin comprimir medido); T0.5 hecho (DPoP aceptado y renovado contra un servidor real, con clave JCA; con Keystore funciona en el reloj real). |
| 1 | Hecho. |
| 2 | Hecho. |
| 3 | Hecho. Falta revisión visual con texto grande y pantalla pequeña. |
| 4 | Hecho. |
| 5 | Tile y worker hechos; Complication compilada pero sin verificar en una esfera. |
| 6 | Hecho. |
| 7 | Traducciones a los 10 idiomas de T3 Code (en, es, zh, pt-BR, fr, de, ja, ko, ru, sv) en reloj y teléfono; accesibilidad y medidas de batería pendientes. |
| 8 | Pendiente de decisiones D1–D3. |

Estimación total original: **7–9 semanas para una persona**. Cada tarea termina cuando cumple su criterio de terminado y pasan las pruebas que cita de [04-pruebas.md](04-pruebas.md). Las fases 1 a 4 se pueden solapar una vez cerrada la fase 0.

## Fase 0: validar los supuestos (3–4 días)

Bloquea el resto. Si un resultado contradice [02-diseno.md](02-diseno.md), se corrige el diseño antes de seguir.

| ID | Tarea | Terminado cuando |
|---|---|---|
| T0.1 | Levantar un servidor de desarrollo de T3 Code aislado (worktree propio, base de datos copiada, proveedor `Replay (dev)`) y capturar el tráfico real del socket de la app web: emparejar, `subscribeServerConfig`, `subscribeShell`, `subscribeThread`, `dispatchCommand`, `launchThread`, ping, ack e interrupt. | Hay fixtures JSON reales en `protocol/src/test/resources/fixtures/<commit>/` y las formas de mensaje de la sección 3 del diseño están confirmadas o corregidas. |
| T0.2 | Prototipo mínimo en el emulador de Wear: emparejar con bearer, abrir el socket y recibir el snapshot de la lista. | El emulador muestra el número de hilos activos. |
| T0.3 | Red desde un reloj real: llegar al servidor por URL pública HTTPS, por IP de red local, por IP de NetBird con NetBird activo en el teléfono (S3) y por el hostname del túnel de T3 Connect con un código normal (S7), con el reloj solo por Bluetooth y luego con Wi-Fi. | Tabla de resultados en `05-decisiones.md` y el diseño de red (sección 5) ajustado. |
| T0.4 | Tamaño de la lista sin comprimir ya medido (2 MB, 44 % `pullRequests`). Falta: bytes reales con `permessage-deflate` por el túnel y con OkHttp, eventos por hora para saber si reanudar con `afterSequence` evita el snapshot, tamaño de la ventana acotada de un hilo y tiempo de descarga por Bluetooth. | Cifras anotadas; decidido si el detalle se abre automáticamente o al tocar. |
| T0.5 | Firma DPoP con el Keystore del reloj (DER a `r‖s`) aceptada por el servidor en `/oauth/token`, en el ticket y en el socket. | Una sesión DPoP se crea, abre el socket y se renueva. |

## Fase 1: protocolo y autenticación (1,5–2 semanas)

| ID | Tarea | Terminado cuando |
|---|---|---|
| T1.1 | Proyecto Gradle con `:protocol`, `:domain` y `:app`, versión de Kotlin y AGP fijadas, ktlint o detekt, y CI local (`./gradlew check`). | `./gradlew check` pasa en limpio. |
| T1.2 | Parser de entradas de emparejamiento (URL directa, URL de app.t3.codes, deep link, host y código). | Pruebas P-U1 en verde. |
| T1.3 | Cliente del descriptor y comprobación de protocolo. | Pruebas P-U2. |
| T1.4 | DPoP: construcción de la prueba, conversión DER a `r‖s`, `ath`, interfaz de firmante con implementación JCA (pruebas) y Keystore (app). | Pruebas P-U3; el servidor de desarrollo acepta las pruebas (P-I1). |
| T1.5 | Intercambio de token, renovación y estados de sesión (válida, renovando, caducada, revocada). | Pruebas P-U4 y P-I1. |
| T1.6 | Ticket de socket con respaldo a la ruta antigua y URL del socket con sus parámetros. | Pruebas P-U5. |
| T1.7 | Codec Effect RPC: requests, chunks, acks, exits, fallos, interrupts, ping y pong, con decodificación tolerante. | Pruebas P-U6 con los fixtures de T0.1. |
| T1.8 | Sesión RPC: correlación por id, streams con ack, timeout de 15 s, ping cada 5 s, cierre limpio. | Pruebas P-U7 con un socket falso. |
| T1.9 | Supervisor de conexión por entorno: backoff con jitter, reinicio tras 30 s estable, sin reintentos en segundo plano, reacción a 401 y 426. | Pruebas P-U8. |
| T1.10 | Almacenamiento cifrado de entornos y tokens (DataStore + AES-GCM del Keystore) y borrado al quitar un entorno. | Pruebas P-A1. |

## Fase 2: datos y dominio (1 semana)

| ID | Tarea | Terminado cuando |
|---|---|---|
| T2.1 | Esquemas mínimos de configuración del servidor, eventos de la lista y fila de hilo (con la proyección local de la sección 4.2). | Decodifican todos los fixtures de T0.1. |
| T2.2 | Estado de la lista: snapshot, deltas, cursor de secuencia, `snapshot-required`, reconexión con `afterSequence`. | Pruebas P-U9. |
| T2.3 | Visibilidad por `lineage`, asociación de solicitudes de subagentes al padre. | Pruebas P-U10. |
| T2.4 | Derivación de estado y orden de la lista. | Pruebas P-U11 con las mismas tablas de casos que `threadListV2` en T3 Code. |
| T2.5 | Reglas de posponer ("levantar la mano") y cuándo se permite posponer. | Pruebas P-U12 con los casos de `threadSettled.test.ts` de T3 Code. |
| T2.6 | Detalle: suscripción acotada, extracción de solicitudes pendientes y último mensaje, cierre al salir. | Pruebas P-U13. |
| T2.7 | Proyectos recientes y valores por defecto de una tarea nueva. | Pruebas P-U14. |
| T2.8 | Resumen para Tile y Complication (contadores, dos más urgentes, antigüedad, estado por entorno). | Pruebas P-U15. |

## Fase 3: interfaz (1–1,5 semanas)

| ID | Tarea | Terminado cuando |
|---|---|---|
| T3.1 | Tema, tipografía, iconos de estado y componentes base (fila de hilo, encabezado de entorno, banner de conexión). | Capturas en pantalla redonda pequeña y grande revisadas. |
| T3.2 | Bienvenida y añadir servidor (F1) con teclado, voz y escritura desde el teléfono. | P-C1 y P-E1. |
| T3.3 | Lista (F2, F14). | P-C2 y P-E2. |
| T3.4 | Detalle (F3) con último mensaje sin markdown. | P-C3. |
| T3.5 | Pantalla de entornos: estado, emparejar de nuevo y quitar. | P-C4. |
| T3.6 | Navegación con swipe para volver, scroll con la corona y `TimeText` en todas las pantallas. | P-E3. |

## Fase 4: acciones (1 semana)

| ID | Tarea | Terminado cuando |
|---|---|---|
| T4.1 | Ejecutor de comandos con `commandId`, estados enviando/éxito/error y reintento con el mismo id. | Pruebas P-U16. |
| T4.2 | Aprobaciones (F4) con las opciones del servidor y "Ya resuelta". | P-I2 y P-E4. |
| T4.3 | Preguntas (F5), varias preguntas en secuencia, texto libre y descartar. | P-I3 y P-E5. |
| T4.4 | Mensaje de seguimiento (F6) con respuestas rápidas, voz y teclado. | P-I4. |
| T4.5 | Detener (F7) con `thread.stop` o `run.interrupt` según capacidad. | P-I5. |
| T4.6 | Posponer (F8) y archivar (F9) con "Deshacer" de 5 s. | P-I6 y P-E6. |
| T4.7 | Abrir en el teléfono (F11). | P-E7 en reloj real. |

## Fase 5: Tile y Complication (4–5 días)

| ID | Tarea | Terminado cuando |
|---|---|---|
| T5.1 | Tile (F12) con ProtoLayout, acciones a la lista y al detalle. | P-E8. |
| T5.2 | Complication (F13). | P-E9. |
| T5.3 | Worker periódico de 30 min con límite de 30 s y actualización de ambos. | P-A2 y P-E10. |

## Fase 6: tarea nueva por voz (3–4 días)

| ID | Tarea | Terminado cuando |
|---|---|---|
| T6.1 | Flujo entorno → proyecto → dictado → confirmación (F10). | P-C5. |
| T6.2 | `launchThread` con valores por defecto y apertura del detalle del hilo nuevo. | P-I7 y P-E11. |

## Fase 7: acabado (1 semana)

| ID | Tarea | Terminado cuando |
|---|---|---|
| T7.1 | Traducciones: inglés y español completos; resto de idiomas con traducción automática revisada. | Sin cadenas sin traducir en `es` y `en`; lint de recursos limpio. |
| T7.2 | Accesibilidad: descripciones de contenido, tamaños de toque, texto grande del sistema. | P-E12. |
| T7.3 | Rendimiento y batería: arranque, memoria, sockets cerrados al salir, duración del worker. | P-R1 a P-R5 dentro de sus límites. |
| T7.4 | Recorrido completo de aceptación en emulador y reloj real. | Checklist de [04-pruebas.md](04-pruebas.md#checklist-de-aceptación) completo. |

## Fase 8: preparar publicación (2–3 días, depende de decisiones del usuario)

| ID | Tarea | Terminado cuando |
|---|---|---|
| T8.1 | `applicationId`, nombre y icono definitivos. | Decisiones D1 y D2 de [05-decisiones.md](05-decisiones.md) cerradas. |
| T8.2 | Firma de release y AAB. | AAB firmado instalable en el reloj. |
| T8.3 | Ficha de Play para Wear OS (capturas, descripción, política de privacidad). | Decisión D3 cerrada. |

## Orden recomendado

1. Fase 0 completa.
2. Fases 1 y 2 en paralelo con fixtures (el dominio no necesita red).
3. Fase 3 sobre el dominio con datos falsos.
4. Fases 4, 5 y 6.
5. Fases 7 y 8.
