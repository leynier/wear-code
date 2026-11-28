# Pruebas: T3 Code para Wear OS

## Niveles

| Nivel | Prefijo | Dónde corre | Qué cubre |
|---|---|---|---|
| Unitarias JVM | P-U | `./gradlew :protocol:test :domain:test` | Codec, DPoP, sesión RPC, estado de la lista, reglas de dominio. Sin Android ni red. |
| Android | P-A | Robolectric o instrumentadas en emulador | Almacenamiento cifrado, Keystore, WorkManager. |
| Compose | P-C | `createComposeRule` en emulador Wear | Pantallas con datos falsos: contenido, estados y acciones. |
| Integración | P-I | `:protocol` y `:domain` contra un servidor de desarrollo real | Protocolo y comandos de punta a punta. |
| Extremo a extremo | P-E | Emulador Wear y reloj real, manual o guiado | Flujos de usuario, Tile, Complication, teléfono. |
| Rendimiento | P-R | Reloj real | Arranque, memoria, red y batería. |

## Entorno de pruebas

- **Servidor:** un worktree de T3 Code propio, con `vp run dev` y una copia (no un enlace) de `statev2.sqlite`. Nunca contra `~/.t3/userdata`. Proveedor `Replay (dev)` para que los agentes pidan aprobaciones y hagan preguntas de forma reproducible sin coste. Códigos de emparejamiento nuevos con `node apps/server/src/bin.ts pair`.
- **Emulador Wear:** imagen de Wear OS redonda pequeña y redonda grande, una cuadrada; el host se alcanza en `10.0.2.2`.
- **Reloj real:** Pixel Watch 5 (Android 17, API 37, pantalla redonda de 480×480 a 320 dpi), emparejado con un Pixel 11 (Android 17, API 37) que tiene la app oficial de T3 Code (`com.t3tools.t3code`), la app de Pixel Watch y NetBird. El teléfono se alcanza por ADB a través de su IP de NetBird. Conectado a esta computadora por depuración inalámbrica de ADB; para las pruebas solo por Bluetooth se instala por Wi-Fi, se apaga el Wi-Fi del reloj, se ejecuta la prueba y se leen los resultados al volver a conectar.
- **Fixtures:** JSON capturados en T0.1, guardados por commit de T3 Code. Las pruebas unitarias nunca abren red.

## Unitarias (P-U)

| ID | Prueba | Casos |
|---|---|---|
| P-U1 | Parser de emparejamiento | URL directa con `#token=` y `?token=`; URL de app.t3.codes con `host` (el destino es `host`, no app.t3.codes); deep link `t3code://pair?pairingUrl=`; host sin esquema (`https://`); IP literal (`http://`); puerto; espacios; código en minúsculas; entradas inválidas. |
| P-U2 | Descriptor | Protocolo 2 acepta; ausente o 1 rechaza sin intercambiar el código; capacidades opcionales ausentes = falso. |
| P-U3 | DPoP | Cabecera y claims exactos; sin `d` en el `jwk`; `htu` sin query ni fragmento; `ath` correcto; `jti` distinto en cada prueba; `iat` en segundos; DER a `r‖s` con enteros de 31, 32 y 33 bytes; la firma verifica con la clave pública. |
| P-U4 | Sesión | Intercambio bearer y DPoP; renovación 60 s antes; renovación de un token ya caducado; 401 → un intento de renovar → estado revocado; `invalid_grant` e `invalid_scope` distinguidos. |
| P-U5 | Socket | Ticket `/rpc` con respaldo a la ruta antigua en 404; parámetros de la URL; `dpop` con `ath` del ticket; sin `frameParts`. |
| P-U6 | Codec RPC | Todos los fixtures decodifican; `Exit` éxito y fallo; `Defect`; campos y tipos desconocidos ignorados; ids numéricos y de texto. |
| P-U7 | Sesión RPC | Correlación de respuestas; ack tras cada chunk; el stream sigue tras 8 chunks; `Interrupt` cierra; 15 s sin frames marca socket muerto; `Ping` cada 5 s. |
| P-U8 | Supervisor | Backoff con jitter y tope; reinicio tras 30 s estable; sin reintentos en segundo plano; 426 → incompatible sin reintentos; 401 → flujo de sesión. |
| P-U9 | Estado de la lista | Snapshot inicial; delta de hilo; `thread.removed`; `snapshot-required`; reconexión con `afterSequence`; un delta viejo no pisa uno nuevo. |
| P-U10 | Visibilidad | Subagentes, chats laterales y pasos de workflow ocultos; archivados y borrados ocultos; solicitud de subagente visible en el padre. |
| P-U11 | Estado derivado | Cada rama de la tabla de la sección 4.2 del diseño, incluido `activityRunStatus` sobre `status`, `usage_limit` y prioridad entre varias condiciones. Mismos casos que las pruebas de `threadListV2` en T3 Code. |
| P-U12 | Posponer | Oculto mientras `snoozedUntil` es futuro; reaparece al vencer; reaparece por aprobación, pregunta más nueva que `snoozedAt`, mensaje de invitado o fallo reciente; no reaparece por una pregunta anterior al posponer; posponer bloqueado con aprobación, invitado o turno en cola. Mismos casos que `threadSettled.test.ts`. |
| P-U13 | Detalle | Solicitud de aprobación con opciones; preguntas múltiples; solicitud fuera de la ventana acotada pero presente; último mensaje del agente; cierre del stream al salir. |
| P-U14 | Tarea nueva | Orden de proyectos recientes; modelo del proyecto o de respaldo; modo `root` o `worktree` con rama `t3/<8 hex>`; título a partir del texto; ids nuevos en cada envío. |
| P-U15 | Resumen | Contadores por estado; dos más urgentes por prioridad; antigüedad; entorno caído no suma datos frescos. |
| P-U16 | Comandos | Un `commandId` nuevo por acción; reintento con el mismo id; mapeo de `EnvironmentAuthorizationError` y errores de validación a mensajes de usuario. |

## Android (P-A)

| ID | Prueba |
|---|---|
| P-A1 | Los tokens se guardan cifrados, se leen tras reiniciar la app y se borran con la clave DPoP al quitar el entorno. |
| P-A2 | El worker periódico abre, actualiza el resumen, cierra el socket y termina en menos de 30 s; sin red no se ejecuta. |

## Compose (P-C)

| ID | Pantalla | Comprobaciones |
|---|---|---|
| P-C1 | Añadir servidor | Validación de dirección y código; errores de código caducado, de protocolo y de red con su texto. |
| P-C2 | Lista | Orden y etiquetas por estado; encabezado por entorno con su estado de conexión; antigüedad cuando no está en vivo; vacío. |
| P-C3 | Detalle | Último mensaje truncado con "Ver en el teléfono"; acciones según estado (Detener solo trabajando, Posponer solo si se permite). |
| P-C4 | Entornos | Emparejar de nuevo en sesión caducada; texto de quitar que remite a Sharing & access. |
| P-C5 | Tarea nueva | Paso a paso; confirmación muestra texto, modelo y modo. |

## Integración contra el servidor (P-I)

| ID | Flujo | Resultado esperado |
|---|---|---|
| P-I1 | Emparejar con DPoP, abrir socket, renovar el token y seguir con el socket abierto. | La sesión aparece como "Wear Code" en Sharing & access y el socket no se corta al renovar. |
| P-I2 | Hilo con `Replay (dev)` que pide aprobación → aprobar desde el cliente; repetir con rechazar; responder una aprobación ya resuelta desde la web. | El agente avanza o se detiene; la tercera devuelve error tratado como "Ya resuelta". |
| P-I3 | Hilo que hace una o varias preguntas → responder con opción y con texto libre; descartar. | La respuesta llega al agente; descartar cierra la solicitud. |
| P-I4 | Mensaje de seguimiento a un hilo parado y a uno trabajando. | El mensaje aparece en el hilo; el agente lo procesa. |
| P-I5 | Detener un hilo trabajando con y sin `threadStop`. | El turno termina como interrumpido. |
| P-I6 | Posponer, deshacer, archivar, deshacer. | La lista y la web reflejan cada cambio. |
| P-I7 | `launchThread` en un proyecto en modo `root` y en uno `worktree`. | El hilo existe, el agente empieza y el título se genera. |
| P-I8 | Revocar la sesión desde Sharing & access con el socket abierto. | El cliente pasa a "Sesión revocada" sin bucle de reintentos. |
| P-I9 | Reiniciar el servidor con el socket abierto. | Reconecta, reanuda con `afterSequence` y no duplica filas. |

## Extremo a extremo (P-E)

| ID | Flujo | Dispositivo |
|---|---|---|
| P-E1 | Emparejar escribiendo host y código, y pegando una URL desde el teléfono. | Emulador y real |
| P-E2 | Lista en vivo: un hilo cambia de estado en la web y el reloj lo refleja en menos de 3 s. | Real |
| P-E3 | Scroll con la corona, swipe para volver y `TimeText` en todas las pantallas; pantalla redonda pequeña sin texto cortado. | Emulador y real |
| P-E4 | Aprobar desde el reloj y comprobar en el teléfono que la tarjeta desaparece. | Real |
| P-E5 | Responder una pregunta por voz. | Real |
| P-E6 | Posponer y deshacer dentro de los 5 s; archivar y deshacer. | Emulador |
| P-E7 | Abrir en el teléfono con la app oficial instalada y sin ella. | Real |
| P-E8 | Tile: contadores, tocar un hilo abre su detalle, antigüedad visible. | Emulador y real |
| P-E9 | Complication en una esfera: número correcto, vacía con 0. | Emulador y real |
| P-E10 | Con la app cerrada, cambiar estados en el servidor y comprobar que Tile y Complication se actualizan en el siguiente ciclo. | Real |
| P-E11 | Crear una tarea por voz y verla en la web. | Real |
| P-E12 | TalkBack y tamaño de fuente máximo en lista, detalle y aprobación. | Emulador |

## Rendimiento y batería (P-R)

| ID | Medida | Límite |
|---|---|---|
| P-R1 | Arranque en frío hasta la lista con datos en caché. | < 1,5 s |
| P-R2 | Arranque hasta la lista en vivo con un entorno en la misma red. | < 3 s |
| P-R3 | Memoria con 3 entornos y 100 hilos activos. | < 80 MB PSS |
| P-R4 | Sockets abiertos 15 s después de salir de la app. | 0 |
| P-R5 | Duración media del worker periódico. | < 10 s |

## Checklist de aceptación

- [ ] F1–F14 cumplen sus criterios de [01-spec.md](01-spec.md).
- [ ] P-U, P-A y P-C en verde en `./gradlew check`.
- [ ] P-I en verde contra el servidor de desarrollo del commit de T3 Code anotado.
- [ ] P-E completos en emulador y en reloj real, con capturas.
- [ ] P-R dentro de sus límites en reloj real.
- [ ] Ningún token ni código en logs (`adb logcat` revisado durante P-E1 a P-E11).
