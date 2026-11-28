# Decisiones y supuestos: T3 Code para Wear OS

## Decisiones tomadas

| ID | Decisión | Por qué |
|---|---|---|
| A1 | App independiente que habla directamente con el servidor. | No se puede tocar la app móvil, y la Wearable Data Layer solo comunica apps con el mismo `applicationId` y la misma firma, así que tampoco serviría con la app oficial. |
| A2 | Kotlin y Compose for Wear OS. | Tile, Complication, Keystore y WorkManager son nativos de todas formas; Compose for Wear OS es el camino oficial y no carga un motor extra en el reloj. |
| A3 | Notificaciones solo del teléfono. | Decisión del usuario. El reloj no pide permiso de notificaciones. |
| A4 | Aprobaciones sin confirmación extra. | Decisión del usuario: igual que el teléfono. |
| A5 | Scopes `orchestration:read` y `orchestration:operate` únicamente. | Es lo mínimo para leer y actuar. No da acceso a archivos, terminal, ajustes ni accesos. |
| A6 | DPoP cuando el servidor anuncia `accessTokenRenewal`; bearer si no. | DPoP permite sesiones de 30 días renovables y ligadas a una clave del reloj; bearer es el respaldo que usa también la app móvil. |
| A7 | Sin T3 Connect. | Necesita inicio de sesión con Clerk y un `client_id` reservado a las apps oficiales. |
| A8 | Socket solo en primer plano; refresco en segundo plano cada 30 min. | Batería. Las alertas inmediatas ya las da el teléfono. |
| A9 | No leer `t3.json` en tareas nuevas. | Pediría `filesystem:read`. La pantalla de confirmación muestra modelo y modo para que la diferencia sea visible. |
| A10 | Sin `frameParts` y sin IDs compactos ni cuerpos deduplicados. | Menos lógica que portar; el coste en red se mide en la fase 0. |
| A11 | Usar `creationSource: "mobile"` y `clientSurface=mobile`. | El servidor solo admite valores cerrados; sirven para analítica y no cambian permisos. La sesión se distingue por la etiqueta "Wear Code". |

## Supuestos a validar en la fase 0

| ID | Supuesto | Si resulta falso |
|---|---|---|
| S1 | Las formas de mensaje Effect RPC de la sección 3 del diseño coinciden con las de la versión de Effect fijada en T3 Code. | Se corrige el codec con los fixtures reales; no cambia el resto. |
| S2 | El reloj alcanza el servidor por el proxy Bluetooth del teléfono, al menos por URL pública HTTPS. | Pedir Wi-Fi con `requestNetwork` mientras la app está abierta. |
| S3 | Por el proxy Bluetooth, el tráfico del reloj sale por la VPN del teléfono (NetBird o Tailscale) y alcanza las IPs privadas de esa red. Wear OS no trae servicio VPN, NetBird no tiene cliente oficial para el reloj y no hay documentación de este comportamiento. Aunque funcione, solo vale mientras el reloj está conectado al teléfono por Bluetooth. | Usar S7 o una URL pública propia (proxy inverso en un nodo de la VPN o Cloudflare Tunnel con dominio propio). |
| S7 | El hostname del túnel de T3 Connect del servidor acepta un código de emparejamiento normal, sin Clerk. **Verificado en código:** el túnel expone todo el origen del servidor y los clientes oficiales le hablan directamente por HTTP y WebSocket (`docs/internals/06_t3-connect.md`); `POST /oauth/token` no comprueba el host (`apps/server/src/auth/http.ts`, `EnvironmentAuth.ts:1143-1207`); la aprobación de dispositivos de T3 Connect solo afecta a credenciales de T3 Connect, no a enlaces de emparejamiento; y Ajustes ya muestra `https://<túnel>/mcp` para clientes MCP externos (`apps/web/src/cloud/t3ConnectState.ts:39-58`). **Probado el 2026-11-27 contra un túnel real** (ver resultados de la fase 0). | Descartar esa ruta y usar una URL pública propia. |
| S4 | El snapshot de la lista y la ventana acotada de un hilo se descargan en menos de 3 s por Bluetooth. | Abrir el detalle solo al tocar la solicitud; si la lista tampoco cabe, mostrar progreso y depender más de la caché. |
| S5 | Las firmas del Keystore convertidas a `r‖s` son aceptadas (incluidas las de S alto). | Normalizar a S bajo antes de enviar. |
| S6 | Un proxy TLS delante del servidor conserva `Host` y manda `X-Forwarded-Proto`. | Para esos servidores, usar bearer en vez de DPoP. |

| A13 | **App compañera en el teléfono (2026-11-27).** Emparejar escribiendo en el reloj era incómodo. "Wear Code" para teléfono escanea el QR de Sharing & access y pasa el enlace al reloj por la Wearable Data Layer; el reloj canjea el código. Es una app propia (la oficial no se toca), con el mismo `applicationId` y firma que la del reloj, que es lo que exige la Data Layer. Sustituye en este punto a A1, que descartaba una app de teléfono. Ambas apps pasan a llamarse "Wear Code" ("Wear Code Dev" en desarrollo). | Verificado: el teléfono encontró el reloj, le envió el enlace, el reloj se emparejó y respondió "Emparejado con home-server". |
| A14 | **Red local en Android 17 (2026-11-27).** Emparejar con un QR de "Red local" fallaba con timeout aunque el reloj estaba en el mismo Wi-Fi: Android 17 descarta las conexiones a la LAN de apps sin el permiso de ejecución `ACCESS_LOCAL_NETWORK` (grupo "Dispositivos cercanos"). La app lo pide al abrirse; si llega un enlace de red local por el teléfono sin el permiso, el teléfono lo explica. Además, para servidores en direcciones privadas la app pide el Wi-Fi a Wear OS (el proxy Bluetooth no llega a la LAN). | Causa confirmada con el error real (`failed to connect to /192.168.1.50 (port 3773) from /192.168.1.89`) y el estado del permiso en el reloj; falta probar el emparejamiento con el permiso concedido. |
| A12 | Snapshot de enriquecimiento fusionado, caché versionada, solicitudes dentro del detalle, modo de tarea nueva del hilo más reciente y Complication con 0. | Ver la sección 9 de [02-diseno.md](02-diseno.md). |

## Decisiones pendientes del usuario

Ninguna bloquea las fases 0 a 7. Se usa el valor por defecto indicado hasta que el usuario decida.

| ID | Pregunta | Valor por defecto |
|---|---|---|
| D1 | **Decidido (2026-11-27):** se llama "T3 Code" tal cual. Dos apps instalables a la vez: `dev.leynier.wearcode` ("T3 Code", build de release, uso diario) y `dev.leynier.wearcode.dev` ("T3 Code Dev", build de debug, desarrollo). "T3 Code" es marca de T3 Tools (`TRADEMARK.md`); para uso personal no es un problema, para publicar habría que revisarlo. | — |
| D2 | **Decidido:** los mismos iconos de Android de T3 Code (`apps/mobile/assets`): fondo negro en "T3 Code" y el fondo azul de desarrollo en "T3 Code Dev". | — |
| D3 | **Decidido:** no se publica en Play por ahora; uso personal instalando por ADB. La release se firma con la clave de debug de esta máquina. | — |
| D4 | ¿Dónde vive el código? | Este directorio (`~/Projects/personal/t3code-wear`) como repositorio independiente. |
| D5 | Idiomas para la primera versión. | Inglés y español completos; el resto antes de publicar. |
| D6 | ¿Pedir `filesystem:read` para leer `t3.json` y crear tareas exactamente como el teléfono? | No. |

## Riesgos

1. **Cambios de protocolo.** Un servidor con protocolo de orquestación 3 deja fuera al reloj hasta actualizarlo. Mitigación: aviso claro de "versión incompatible" y fixtures por commit para portar rápido.
2. **Esquemas copiados a mano.** No hay generador de Kotlin para los contratos de Effect Schema. Mitigación: proyección mínima, decodificación tolerante y pruebas de integración contra el servidor real.
3. **Emparejar en un reloj es incómodo.** Códigos de 12 caracteres que caducan en 5 minutos. Mitigación: aceptar la URL completa pegada desde el teléfono con la entrada remota del sistema.
4. **Datos del detalle pesados por Bluetooth.** Ver S4.
5. **Batería.** Mitigación: socket solo en primer plano y worker con límite de tiempo; medición en P-R.

## Resultados de la fase 0

### 2026-11-27: ruta por el túnel de T3 Connect (S7), desde un PC con Node 22

Servidor `0.1.14-nightly.20261127.5345`, protocolo de orquestación 2, capacidades `accessTokenRenewal`, `threadStop` y `threadSnooze` anunciadas.

1. `GET /.well-known/t3/environment` por el túnel responde sin autenticación.
2. `POST /oauth/token` con un código de emparejamiento normal y `scope=orchestration:read orchestration:operate` devuelve un token bearer de 30 días con exactamente esos dos scopes (299 ms).
3. `POST /api/auth/websocket-ticket/rpc` devuelve el ticket (392 ms).
4. `wss://<túnel>/ws?wsTicket=…&orchestrationProtocol=2` abre el socket (587 ms).
5. Un `Request` a `orchestration.subscribeShell` con el formato JSON de la sección 3 del diseño recibe `Chunk`s y el servidor manda `Pong`: el formato de mensaje inferido es correcto para requests, chunks, acks y pong (parte de S1).
6. **Tamaño:** el snapshot de la lista con `omitIdleSubagents` y `omitOlderSettled` pesó unos **2 MB** en 6 chunks y tardó unos 4 s por una conexión doméstica. Por Bluetooth sería mucho más lento: S4 queda en riesgo alto y T0.4 debe medir qué campos ocupan ese tamaño.
7. Los eventos no traen el discriminador en `type`; T0.1 debe capturar el nombre real del campo.

### 2026-11-27: qué ocupa la lista (T0.4, primera parte)

Medido sobre el JSON ya descomprimido; el tamaño real en la red no se midió.

- Total: 1975 KB. Snapshot principal 1862 KB, un segundo snapshot de enriquecimiento con `resolvedRepositoryIdentityRoots` de 108 KB, el marcador de sincronización y un delta de un hilo de 5,5 KB.
- `threads`: 1758 KB en **390 filas** (300 `completed`, 73 `idle`, 9 `interrupted`, 4 `failed`, 4 `running`). Con `omitOlderSettled` siguen viniendo todos los hilos no asentados. Mediana 2,6 KB por hilo, p90 3,4 KB y un máximo de 371 KB.
- **`pullRequests` es el 44 % de los hilos (779 KB en 712 objetos)**, sobre todo `pullRequests[].snapshot` (424 KB) y `pullRequests[].endedWatch` (213 KB). Un solo hilo con muchos PR enlazados pesa 371 KB.
- El resto se reparte en muchos campos pequeños (ids, `lineage`, `modelSelection`, `forkedFrom`, marcas de tiempo), ninguno por encima del 5 %.
- `projects`: 103 KB en 77 filas; lo más pesado es `trackedFolders` (38 KB) y `repositoryIdentity` (25 KB).
- Si solo llegaran los campos que usa el reloj (sección 4.2 del diseño), la lista ocuparía **310 KB**. El servidor no permite elegir campos, así que ese ahorro solo se nota en memoria, no en la red.
- El servidor tiene activada la compresión `permessage-deflate` en el WebSocket (`apps/server/src/server.ts:409-413`) y comprime las respuestas HTTP (`apps/server/src/http.ts:294`), incluida `GET /api/orchestration/shell`. Falta medir los bytes reales comprimidos por el túnel y comprobar que OkHttp negocia esa compresión.
- Reanudar con `afterSequence` evita el snapshot si han pasado como mucho 1000 eventos y menos de 8 MB de datos desde el cursor (`apps/server/src/orchestration-v2/ShellStream.ts:44-79`). Falta medir cuántos eventos genera el servidor por hora.

No probado aún: DPoP por el túnel (las apps oficiales lo usan, así que se espera que funcione), un reloj real y el contenido de los chunks.

## Resultados de la implementación

### 2026-11-27: primera iteración completa

**Pruebas automáticas** (`./gradlew :core:test :app:testDebugUnitTest`): 36 pruebas, 0 fallos. Otras 3 (integración, diagnóstico de la lista y limpieza para demos) solo corren con un servidor de desarrollo y variables de entorno.

**Integración contra un servidor de desarrollo real** de T3 Code (`IntegrationTest`, proveedor Replay, sin modelos de pago), en 2,9 s: emparejar con DPoP, renovar el token, abrir el socket, sincronizar la lista, crear hilos (`orchestration.launchThread`), leer una aprobación desde el snapshot acotado del hilo y aprobarla, responder una pregunta con su opción, mandar un mensaje, posponer y deshacer, y archivar y deshacer.

**En el emulador de Wear OS 37 (redondo grande)**, con la app real contra ese servidor: emparejar escribiendo dirección y código, lista en vivo, responder una pregunta, crear una tarea por voz/teclado con modo "Preguntar antes" y aprobar su comando, detener un hilo que trabaja, responder con un mensaje rápido, posponer y deshacer, Tile con contadores y apertura del hilo desde el Tile. La build de release minificada (4,9 MB) arranca y sincroniza.

**En el Pixel Watch 5 real:** emparejar con DPoP en el Keystore, lista en vivo y "Abrir en el teléfono", que puso en primer plano la app oficial de T3 Code en el Pixel 11. La automatización de toques en el reloj real es poco fiable porque el reloj entra en modo de bajo consumo cuando no está en la muñeca; el primer toque solo lo despierta.

**Fallos encontrados y corregidos al probar:** el snapshot de enriquecimiento vaciaba la lista; una caché guardada con ese fallo impedía recuperarla al reanudar; la lista quedaba desplazada al final; la pregunta era un único elemento no desplazable con la corona.

**Sin verificar:** la Complication en una esfera (el emulador solo tiene esferas declarativas y la herramienta de depuración no las admite); DPoP a través del túnel de T3 Connect; la ruta por NetBird/Bluetooth (S3); el tamaño comprimido de la lista (S4); batería y rendimiento (P-R); TalkBack y texto grande.
