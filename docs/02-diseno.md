# Diseño: T3 Code para Wear OS

Los datos del protocolo salen del código de T3 Code en el commit `f22ff0003be`. Las rutas citadas son relativas a ese repositorio. Lo marcado como **(inferido)** no se leyó en ese código y se valida en la fase 0 de [03-tareas.md](03-tareas.md).

## 1. Arquitectura

```
Reloj (app Wear OS, Kotlin)
  ├─ UI: Compose for Wear OS (Material 3 para Wear)
  ├─ Tile (ProtoLayout) y Complication (ComplicationDataSourceService)
  ├─ WorkManager: refresco periódico del Tile y la Complication
  └─ Cliente T3: HTTP (auth) + WebSocket (Effect RPC JSON)
          │ Wi-Fi, LTE o proxy Bluetooth del teléfono
          ▼
Servidor de T3 Code sin modificar (protocolo de orquestación 2)
```

No hay app de teléfono propia ni Data Layer. La única integración con el teléfono es abrir un enlace con `RemoteActivityHelper`.

### Módulos Gradle

| Módulo | Tipo | Contenido |
|---|---|---|
| `:core` | JVM puro | Emparejamiento, DPoP, cliente Effect RPC en JSON, conexión por entorno con reintentos y renovación, y el dominio: estado de la lista, derivación de estados, reglas de posponer, solicitudes, comandos, proyectos recientes y valores por defecto de una tarea nueva. Sin dependencias de Android. |
| `:app` | Android (Wear) | UI, Tile, Complication, WorkManager, almacenamiento, Keystore, red, voz, apertura remota. |

### Dependencias principales

Kotlin con corrutinas y Flow, `kotlinx.serialization` (JSON), OkHttp (HTTP y WebSocket), Compose for Wear OS Material 3, `androidx.wear.tiles` + `androidx.wear.protolayout`, `androidx.wear.watchface.complications.datasource`, `androidx.wear.remote.interactions`, `androidx.wear.input` (entrada remota de voz y teclado), DataStore, WorkManager. Sin inyección de dependencias de terceros: un contenedor manual basta para este tamaño.

### SDK

`minSdk 30` (Wear OS 3) y el `targetSdk` que exija Play en el momento de publicar. Formato de pantalla redonda y cuadrada.

## 2. Conexión y autenticación

### 2.1 Emparejar (F1)

1. Normalizar la entrada: URL directa `https://host/pair#token=…` (o `?token=`), URL de app.t3.codes con `?host=<servidor>` (el token se envía al `host`, nunca al origen de app.t3.codes), deep link `t3code[-canal]://pair?pairingUrl=…`, o host y código por separado. Sin esquema: `https://`, salvo IP literal que va con `http://` (`apps/mobile/src/features/connection/pairing.ts:33-48`, `packages/shared/src/remote.ts:148-234`).
2. `GET /.well-known/t3/environment`. Guardar `environmentId` y comprobar `orchestrationProtocolVersion == 2` (ausente significa 1). Si no coincide, parar sin gastar el código (`packages/client-runtime/src/connection/onboarding.ts:125-204`).
3. Si `capabilities.accessTokenRenewal == true`, crear la clave DPoP (2.2) y mandar la prueba en la cabecera `DPoP`.
4. `POST /oauth/token`, `application/x-www-form-urlencoded`:
   - `grant_type=urn:ietf:params:oauth:grant-type:token-exchange`
   - `subject_token=<código>`
   - `subject_token_type=urn:t3:params:oauth:token-type:environment-bootstrap`
   - `requested_token_type=urn:ietf:params:oauth:token-type:access_token`
   - `scope=orchestration:read orchestration:operate`
   - `client_label=Wear Code`, `client_device_type=unknown`, `client_os=Android`
5. Respuesta `{access_token, token_type: "Bearer"|"DPoP", expires_in, scope}`. Guardar token, tipo, expiración, `environmentId`, base URL y si se emparejó por HTTPS.

Errores a distinguir: 400 `invalid_grant` (código caducado, usado o erróneo), 400 `invalid_scope` (el enlace no da `orchestration:*`), red, TLS e identidad distinta de la esperada.

### 2.2 DPoP

- Clave P-256 en el Android Keystore (`KeyGenParameterSpec`, `PURPOSE_SIGN`, `SHA256`), no exportable, StrongBox si existe. Una clave por entorno.
- Cabecera JWS `{"typ":"dpop+jwt","alg":"ES256","jwk":{"kty":"EC","crv":"P-256","x","y"}}`, sin `d`.
- Payload `{htm, htu, jti: UUID, iat: segundos enteros, ath?}`. `htu` es la URL sin query ni fragmento. `ath` es base64url(SHA-256(token)).
- El Keystore firma en DER: convertir a `r‖s` de 64 bytes, rellenando cada entero a 32 bytes.
- `iat` dentro de ±300 s del reloj del servidor y `jti` de un solo uso: una prueba nueva por cada petición y por cada apertura de socket.
- Referencias: `packages/client-runtime/src/relay/dpopProof.ts:47-66`, `packages/shared/src/dpop.ts:38-206`.

### 2.3 Renovación

- Sesión DPoP: el token dura 1 h. Renovar 60 s antes de expirar, o al abrir la app si ya expiró, con `POST /oauth/token` y `subject_token=<token actual>`, `subject_token_type=urn:ietf:params:oauth:token-type:access_token`, sin `scope`, con prueba DPoP sin `ath`. Funciona hasta 30 días desde el último uso (`EnvironmentAuth.ts:95-96`, `SessionStore.ts:980-1007`).
- Sesión bearer: 30 días sin renovación. Al expirar, estado "Emparejar de nuevo".
- 401 en cualquier petición: un intento de renovación; si falla, estado "Sesión revocada o caducada".

### 2.4 Socket

1. `POST /api/auth/websocket-ticket/rpc` con `Authorization: <Bearer|DPoP> <token>` (y prueba `htm=POST`). Si responde 404, repetir con `/api/auth/websocket-ticket`. Respuesta `{ticket, expiresAt}`.
2. Abrir `ws[s]://host/ws?wsTicket=<ticket>&orchestrationProtocol=2&clientSurface=mobile&clientOs=Android&clientDeviceType=unknown`. Con DPoP, añadir `dpop=<prueba>` con `htm=GET`, `htu=http[s]://host/ws` y `ath` = hash del **ticket**.
3. No enviar `frameParts`: así el servidor manda cada mensaje en un solo frame y no hay que recomponer partes.
4. HTTP 426 al abrir: estado "versión incompatible".

### 2.5 Seguridad local

- Tokens cifrados con una clave AES-GCM del Keystore y guardados en DataStore. Nada de credenciales en logs.
- Comprobar el `environmentId` del descriptor antes de mandar credenciales a una dirección distinta de la emparejada. Nunca bajar de HTTPS a HTTP.
- Quitar un entorno borra su token y su clave DPoP. No se puede revocar la sesión desde el reloj (no tiene `access:write`); la pantalla de quitar lo dice y remite a Sharing & access.

## 3. Protocolo RPC

Effect RPC con serialización JSON: un objeto JSON por frame de texto (`apps/server/src/ws.ts:3903`, `packages/client-runtime/src/rpc/session.ts:267-295`). Formas de mensaje **(inferido; validar en fase 0)**:

| Dirección | Mensaje |
|---|---|
| Cliente → servidor | `{"_tag":"Request","id":"<id>","tag":"<método>","payload":{…},"headers":[]}` |
| Cliente → servidor | `{"_tag":"Ack","requestId":"<id>"}` después de cada `Chunk` |
| Cliente → servidor | `{"_tag":"Interrupt","requestId":"<id>","interruptors":[]}` para cerrar un stream |
| Cliente → servidor | `{"_tag":"Ping"}` |
| Servidor → cliente | `{"_tag":"Chunk","requestId":"<id>","values":[…]}` |
| Servidor → cliente | `{"_tag":"Exit","requestId":"<id>","exit":{"_tag":"Success","value":…}}` o `{"_tag":"Failure","cause":[…]}` |
| Servidor → cliente | `{"_tag":"Pong"}` cada 20 s, `{"_tag":"Defect",…}` |

Reglas del cliente:

1. **Acks obligatorios.** El servidor deja pasar hasta 8 chunks sin ack y luego espera (`apps/server/src/terminal/OutputProtocol.ts:16-139`).
2. **Socket muerto** si pasan 15 s sin ningún frame (`packages/client-runtime/src/rpc/protocol.ts:9-12`). Mandar `Ping` cada 5 s.
3. **Decodificación tolerante.** Ignorar campos desconocidos y saltar tipos de evento o de fila que no conocemos, pero avanzar el cursor igual.
4. **Un único dueño de reintentos** por entorno: backoff exponencial con jitter, tope de 30 s, que se reinicia solo cuando la conexión aguanta 30 s. Sin reintentos con la app en segundo plano.
5. **Las mutaciones no se reintentan solas al reconectar.** Cada comando lleva un `commandId` UUID; reenviar el mismo es seguro (el servidor devuelve el recibo guardado).

## 4. Datos

### 4.1 Configuración del servidor

`server.subscribeServerConfig` al conectar. El primer evento es `{type:"snapshot", config}`. Se usa `config.environment.environmentId`, `config.environment.capabilities` (`threadStop`, `shellThreadFamilies`, `shellOlderSettled`) y `config.settings` (modelo de respaldo, modo de ejecución por defecto, modo de espacio de trabajo por defecto, presets de posponer).

### 4.2 Lista (F2)

`orchestration.subscribeShell` con `{omitIdleSubagents: true, omitOlderSettled: true, requestCompletionMarker: true}` (cada flag solo si la capacidad correspondiente está anunciada). Al reconectar, `afterSequence` = la secuencia más alta aplicada y sin `httpSnapshotFallback`.

Eventos: `synchronized`, `snapshot-required`, `snapshot{…}`, `project.updated/removed`, `thread.updated{sequence, location, thread}`, `thread.removed` (`packages/contracts/src/orchestrationV2.ts:2598-2637`).

**Tamaño.** Con datos reales la lista ocupa unos 2 MB sin comprimir, el 44 % en `pullRequests` (ver resultados de la fase 0 en [05-decisiones.md](05-decisiones.md)). Mitigaciones, en orden: negociar `permessage-deflate` (el servidor ya lo ofrece); guardar en disco el cursor y la proyección mínima para reanudar con `afterSequence` al reabrir la app y en el worker, de modo que solo lleguen deltas; y decodificar el frame del snapshot en streaming, saltando `pullRequests` y los demás campos no usados, para no tener 2 MB de texto y su árbol JSON en memoria a la vez.

**Proyección local mínima.** Al decodificar cada fila se descarta todo salvo: `id`, `projectId`, `title`, `status`, `activityRunStatus`, `activeRunId`, `latestRunStopRequested`, `blockedOnThreadWait`, `lastErrorClass`, `pendingRuntimeRequest`, `pendingGuestMessageCount`, `latestVisibleMessage`, `archivedAt`, `snoozedUntil`, `snoozedAt`, `settledAt`, `updatedAt`, `deletedAt`, `lineage`. El servidor manda la fila entera; el ahorro es en memoria y en CPU, no en red.

**Visibilidad.** Ocultar filas cuya `lineage` no sea listable (subagentes, chats laterales, pasos de workflow), archivadas o borradas (`orchestrationV2.ts:203-206`). Las filas de subagentes con solicitud pendiente se asocian a su padre por `lineage` para mostrar su solicitud en él.

**Estado** (port de `apps/mobile/src/features/threads/threadListV2.ts:274-311` y `packages/client-runtime/src/state/models.ts:246-341`):

```
runtime = activityRunStatus ?? status
approval  si hay solicitud pendiente cuyo kind no es user_input ni auth_refresh (propia o de un subagente)
input     si la solicitud pendiente es user_input (propia o de un subagente)
request   si pendingGuestMessageCount > 0
waiting   si runtime == running y blockedOnThreadWait
working   si runtime ∈ {preparing, queued, starting, running, waiting}
waiting   si runtime == idle
limited   si runtime == failed y lastErrorClass == usage_limit
failed    si runtime == failed
ready     en otro caso
```

**Posponer** (port de `packages/client-runtime/src/state/threadSettled.ts:96-167`): oculto mientras `snoozedUntil` > ahora y el hilo no "levanta la mano" (aprobación, pregunta más nueva que `snoozedAt`, mensaje de invitado o fallo reciente).

**Orden.** Por prioridad de estado y dentro de cada grupo por `updatedAt` descendente.

### 4.3 Detalle (F3–F5)

- El estado y el último mensaje salen de la fila de la lista (`latestVisibleMessage`).
- Solo si hay solicitud pendiente, se abre `orchestration.subscribeThread` con `{threadId, acceptBoundedSnapshot: true, requestCompletionMarker: true}` y sin `acceptCompactIds`, `acceptDedupedBodies`, `acceptCompactTurnItems` ni `acceptDeferredWork`. Se cierra con `Interrupt` al salir de la pantalla.
- De la proyección: `runtimeRequests` con `status == "pending"` y su fila en `turnItems` por `requestId`:
  - `approval_request`: `requestKind`, `prompt?`, `reason?`, `options?[{decision, label, warning?}]`.
  - `user_input_request`: `questions[{id, header, question, options[{label, description, value?}], multiSelect?, allowCustomAnswer?, required?}]`.
- Riesgo: la ventana acotada trae unas 77 filas con su contenido. Se mide en la fase 0; si es demasiado para el proxy Bluetooth, se deja de abrir el detalle automáticamente y se carga solo al tocar la solicitud.

### 4.4 Comandos

Todos por `orchestration.dispatchCommand` (scope `orchestration:operate`) salvo la tarea nueva. Todos con `commandId` UUID nuevo.

| Función | Payload |
|---|---|
| F4 Aprobar o rechazar | `{type:"runtime-request.respond", commandId, threadId, requestId, decision}` con `decision` de las `options` de la fila |
| F5 Responder | `{type:"runtime-request.respond", commandId, threadId, requestId, answers:{<questionId>: string \| string[]}}` con `value ?? label` o el texto libre |
| F5 Descartar | `{type:"thread.user-input.dismiss", commandId, threadId, requestId}` |
| F6 Mensaje | `{type:"message.dispatch", commandId, threadId, messageId:<uuid>, text, attachments:[], createdBy:"user", creationSource:"mobile", deliveryIntent:"auto", dispatchMode:{type:"start_immediately"}}` |
| F7 Detener | `{type:"thread.stop", commandId, threadId}` si `capabilities.threadStop`; si no, `{type:"run.interrupt", commandId, threadId, runId:<activeRunId>, holdQueue:true}` |
| F8 Posponer / deshacer | `{type:"thread.snooze", commandId, threadId, snoozedUntil:<ISO>}` / `{type:"thread.unsnooze", commandId, threadId, reason:"user"}` |
| F9 Archivar / deshacer | `{type:"thread.archive", …}` / `{type:"thread.unarchive", …}` |
| F10 Nueva tarea | `orchestration.launchThread` (ver 4.5) |

Fuente: `packages/client-runtime/src/operations/commands.ts:828-1035`, `packages/contracts/src/orchestrationV2.ts:3316-3849, 4181-4201`.

Las solicitudes de un subagente se responden con el `threadId` del subagente, no del padre.

Tras enviar: estado "enviando" en el botón, éxito cuando vuelve `Exit Success` con `{sequence}`, error visible con "Reintentar" (mismo `commandId`). El estado real llega luego por la suscripción; no se aplica nada optimista salvo ocultar el botón pulsado.

### 4.5 Tarea nueva (F10)

```
{commandId, creationSource:"mobile", threadId:<uuid>, projectId,
 title:<primeras palabras del texto>, generateTitle:true,
 modelSelection, runtimeMode, interactionMode:"default",
 workspaceStrategy, initialMessage:{messageId:<uuid>, text, attachments:[]}}
```

- `modelSelection`: `project.defaultModelSelection`, si no `settings.fallbackModelSelection`.
- `runtimeMode`: `settings.defaultRuntimeMode`.
- `workspaceStrategy`: si `project.defaultThreadEnvMode` (o el ajuste global) es `worktree`, `{type:"worktree", baseRef:"HEAD", branch:"t3/<8 hex>"}`; si no, `{type:"root"}`.
- **Diferencias conocidas con el teléfono:** no se lee el `t3.json` del proyecto (necesitaría `filesystem:read`), no se recuerda el último modelo usado y no se cambia de modelo si el proveedor llegó a su límite de uso. Se aceptan para la v1 y se documentan en la pantalla de confirmación mostrando el modelo y el modo que se usarán.
- Proyectos recientes: del snapshot de la lista, ordenados por la actividad más reciente de sus hilos no archivados, luego `updatedAt` del proyecto y luego título (`apps/mobile/src/features/home/homeThreadList.ts:120-180`). Se excluyen los archivados.

### 4.6 Abrir en el teléfono (F11)

`RemoteActivityHelper.startRemoteActivity` con `Intent(ACTION_VIEW, "https://app.t3.codes/threads/<env>/<hilo>")` y categoría `BROWSABLE`. Cada id con `encodeURIComponent` más escape de `.!~*'()` (`packages/shared/src/threadLinks.ts:158-169`). Si la app oficial está instalada, Android la abre por su App Link verificado; si no, se abre la web.

## 5. Ciclo de vida, red y batería

- **Primer plano:** un socket por entorno, suscripciones a configuración y lista; detalle solo mientras se ve.
- **Al salir de la app:** `Interrupt` de los streams y cierre de sockets tras 10 s de gracia (para no reconectar al volver rápido).
- **Segundo plano:** un `PeriodicWorkRequest` de WorkManager cada 30 min con restricción de red. Abre el socket, recibe el snapshot de la lista, calcula los contadores, cierra y pide actualizar el Tile y la Complication. Tiempo máximo 30 s.
- **Red:** se usa la red que el sistema dé (normalmente el proxy Bluetooth del teléfono), que no alcanza direcciones de la LAN. Para probar una ruta privada se pide Wi-Fi con `ConnectivityManager.requestNetwork` (máximo 6 s) y se enlaza el proceso a ella mientras la app está en primer plano; el arranque no espera por la Wi-Fi.
- **Rutas soportadas:** la ruta recomendada es el hostname del túnel de T3 Connect del servidor con un código de emparejamiento normal (S7): funciona desde cualquier red, sin Clerk en el reloj, y la sesión es de emparejamiento normal (renovable 30 días con DPoP), no de T3 Connect (1 h sin renovación). También URL pública HTTPS propia y red local. IPs de NetBird o Tailscale a través de la VPN del teléfono solo si lo confirma la fase 0 (S3). El flujo de T3 Connect con Clerk no se implementa. Si el servidor se desvincula y se vuelve a vincular a T3 Connect, el hostname puede cambiar **(inferido)** y hay que emparejar de nuevo.
- **Varias rutas por servidor:** la sesión guarda la dirección emparejada y las que aprende conectada: el hostname del túnel de T3 Connect (`GET /api/connect/link-state`, con el scope `relay:read`, que el servidor descarta si el enlace no lo concede) y los `directEndpoints` de la configuración (LAN y tailnet). En cada conexión se prueban todas en paralelo con `/.well-known/t3/environment`; solo vale la que responde con el mismo `environmentId`. Gana la cercana (privada) si responde; si no, la primera remota tras 1,5 s de gracia. Una sesión emparejada por HTTPS nunca usa HTTP, y nunca se aprende loopback. El mismo token (DPoP incluido) sirve en todas porque el servidor respeta `X-Forwarded-Proto` del túnel. Las sesiones emparejadas antes de este cambio no tienen `relay:read` y hay que emparejarlas de nuevo una vez.

## 6. Tile y Complication

- **Tile:** layout ProtoLayout con dos contadores ("Esperan" y "Trabajando"), hasta dos filas de hilos urgentes y la antigüedad. Lee un resumen guardado en DataStore (`counts`, `top2`, `updatedAt`, `estado por entorno`). Se actualiza con `TileService.getUpdater(context).requestUpdate(...)` cuando cambia el resumen.
- **Complication:** tipos `SHORT_TEXT` y `MONOCHROMATIC_IMAGE`. Texto = número de hilos en `approval` o `input`, vacío si es 0. Se actualiza con `ComplicationDataSourceUpdateRequester`.
- El resumen se recalcula en cada cambio de la lista con la app abierta y en cada ejecución del worker.

## 7. Pantallas

1. **Bienvenida / sin entornos:** explicación de una línea y "Añadir servidor".
2. **Añadir servidor:** campo de dirección, campo de código, opción "Pegar URL de emparejamiento". Entrada por teclado, voz o "escribir en el teléfono" del sistema.
3. **Lista:** `TransformingLazyColumn` con encabezado por entorno (nombre y estado de conexión), filas con icono de estado, título y proyecto. Botón inferior "Nueva tarea".
4. **Detalle:** estado, último mensaje, tarjeta de solicitud pendiente, acciones (Responder, Detener, Posponer, Archivar, Abrir en el teléfono).
5. **Aprobación:** prompt/razón y una opción por botón, la principal destacada.
6. **Pregunta:** una pantalla por pregunta, opciones como chips, "Responder con voz" si admite texto libre.
7. **Mensaje:** respuestas rápidas y "Dictar" / "Escribir".
8. **Posponer:** presets.
9. **Nueva tarea:** entorno → proyecto → dictado → confirmación (texto, modelo y modo).
10. **Entornos:** lista con estado, "Emparejar de nuevo" y "Quitar".

Interacción de Wear: scroll con la corona en todas las listas, swipe para volver, `TimeText` arriba, botones de 48 dp como mínimo, sin animaciones continuas.

## 8. Traducciones

Recursos de Android (`strings.xml`) con inglés como base y los mismos idiomas que la app móvil: `es`, `zh`, `pt-BR`, `fr`, `de`, `ja`, `ko`, `ru`, `sv` (`apps/mobile/gt.config.json`). Plurales con `plurals`. Para la v1, inglés y español completos; los demás se traducen antes de publicar.

## 9. Cambios respecto al diseño inicial

Decididos durante la implementación (2026-11-27):

- **Dos módulos en vez de tres.** `:protocol` y `:domain` se unieron en `:core`; separarlos no aportaba nada a este tamaño.
- **El snapshot de enriquecimiento no reemplaza la lista.** Tras el snapshot completo, el servidor manda otro `snapshot` con `resolvedRepositoryIdentityRoots`, solo proyectos y `threads: []` (`apps/server/src/ws.ts`, `loadProjectMetadataSnapshot`). Se fusionan sus proyectos y se conservan los hilos, como hace `client-runtime/src/state/shell.ts`.
- **La caché de la lista lleva versión en el nombre del archivo** (`shell-v2-…`). Al reanudar con `afterSequence` el servidor no reenvía filas que la caché haya perdido, así que una caché mal escrita no se repararía sola.
- **Las solicitudes se responden dentro del detalle del hilo**, sin pantallas separadas de aprobación y pregunta: menos navegación en el reloj. Cada opción es un elemento propio de la lista para que se pueda desplazar con la corona.
- **Modo de ejecución de una tarea nueva:** el del hilo más reciente del proyecto (el servidor no expone el valor por defecto del teléfono, que es un ajuste local suyo), y si no hay, `full-access`. La pantalla de confirmación permite cambiarlo con un toque.
- **La Complication muestra 0** en vez de vaciarse, para conservar el acceso directo a la app.
- **La lista vuelve arriba cuando llegan los datos**, porque los hilos se insertan después de pintar la pantalla y lo urgente quedaba fuera de la vista.

## 9b. Secciones de la lista y detalle con conversación (2026-11-27)

- **Secciones**, con las reglas de `buildThreadListV2Items` en `apps/mobile/src/features/threads/threadListV2.ts`: Pospuestos (`effectiveSnoozed`), Asentados (`settledOverride == "settled"`), Fijados (`pinnedAt`), Trabajando/esperando (`isThreadWorking` de `client-runtime/state/threadInbox.ts`) y Listos (el resto). El reloj saca además "Te necesitan" (aprobación, pregunta o invitado) a la cabeza. Cada sección se pliega; el estado se guarda en el reloj y Pospuestos y Asentados empiezan plegadas, como los estantes de T3 Code. Las secciones largas muestran 15 filas y "Mostrar más". Los asentados antiguos que el servidor omite (`omitOlderSettled`) solo se cuentan.
- **Detalle**: se lee como un chat, de arriba abajo: título y estado arriba, la conversación en orden cronológico, las solicitudes pendientes y la fila Responder + Detener/Continuar al final. Abre abajo y se queda pegado abajo mientras llegan entradas; si el usuario sube, conserva su sitio y aparece una flecha para volver a lo último. El snapshot acotado de `subscribeThread` trae la ventana reciente (unas 10 vueltas del usuario) con `historyCursor`/`hasMoreHistory`; "Cargar anteriores" muestra primero lo que ya está en la ventana (de 12 en 12 bloques) y después pide páginas con `GET /api/orchestration/threads/:id/history?cursor=…` (cabecera `x-t3-orchestration-protocol: 2`, scope `orchestration:read`), saltando páginas sin nada visible. Las páginas antiguas se guardan aparte y se fusionan por id con la ventana, que se vuelve a leer cuando cambia la fila (como mucho cada 3 s).
- **Alineación y tamaños**: se centran títulos de pantalla y de página, botones de acción sueltos (Enviar, Reintentar, Cargar anteriores…), avisos y estados vacíos. Van a la izquierda las filas de lista con título y subtítulo (hilos y su estado, servidores, proyectos, modelos, ajustes con valor, opciones de menú, preguntas, snooze) y el texto de los mensajes. Los controles secundarios dentro de un hilo (Responder, Detener/Continuar, Cargar anteriores, Mostrar más) son píldoras compactas, no botones a todo lo ancho.
- **Resueltos antiguos**: la lista se pide con `omitOlderSettled`; al abrir la página Resueltos se leen con `orchestration.getOlderSettledThreads` (50 por página, cursor `settledAt` + id) y se suman a la estantería; "Mostrar más" pide la siguiente. Al reconectar con snapshot nuevo se vuelven a pedir.
- **Inicio**: páginas horizontales como las estanterías del escritorio, en su orden: Activos (fijados y luego el resto que no trabaja ni está guardado; lo que espera al usuario va primero y en ámbar), Trabajando, Pospuestos y Resueltos. Las páginas vacías no se muestran; la cabecera es el nombre de la página entre flechas (con el punto de conexión y Ajustes a los lados) y los puntos del paginador, abajo, dan la posición.
- **Mensajes**: Markdown propio (párrafos, títulos, listas anidadas, código, citas, tablas aplanadas, negrita/cursiva/código en línea) sin recortar; una respuesta larga es un elemento por bloque para que la corona desplace suave. El tamaño de texto es un ajuste de toda la app (Pequeño por defecto ×0,85, Mediano ×0,95, Grande ×1,08 sobre la escala de Wear), aplicado por el tema.
- **Widgets**: tiles "Agentes" (contadores), "Te necesitan" (hasta 3 hilos, cada uno abre el suyo) y "Acciones rápidas" (nuevo hilo y responder por voz al más urgente); complications "Agentes en espera", "Agentes trabajando" (texto corto o rango), "Hilo más urgente" (texto largo/corto, abre el hilo) y "Nuevo hilo". Todos leen el resumen guardado y abren la app por extras (`route`, `environmentId`, `threadId`).
- **Composer (respuesta y hilo nuevo)**: un chip muestra modelo, razonamiento y acceso; abre ajustes con proveedor/modelo, cada opción del modelo (`capabilities.optionDescriptors`: selects como el esfuerzo y switches como Fast) y el modo de acceso. Los proveedores salen de `config.providers` como en el móvil (instalados, sin sesión cerrada, habilitados para el proyecto, sin modelos legacy ni ocultos). Al cambiar una opción se envían todas con su valor actual; un modelo nuevo empieza con sus valores por defecto; `fastMode:false` se añade si el modelo lo tiene y nadie lo eligió. Al responder, antes del `message.dispatch` van `thread.model-selection.set` (misma instancia) o `provider.switch` (otra instancia, solo si `Handoff.supported`, el port de `threadSupportsProviderHandoff`) y `thread.runtime-mode.set` si cambió el acceso. Si el hilo no admite handoff ahora, la lista solo ofrece modelos de su proveedor.
- **Voz**: el reloj graba PCM 16 kHz mono (máx. 5 min) y el servidor transcribe: su modelo local si `/api/voice/status` está listo, si no OpenAI o xAI con la clave guardada en el servidor (`/api/voice/cloud/keys`). El cuerpo es `u32le(longitud) + opciones JSON + PCM Float32LE`. Después `/api/voice/post-process` limpia el texto con el modelo de texto del servidor (si falla, queda el texto crudo). El usuario revisa el texto antes de enviarlo o usarlo como tarea.
- **Detalle del hilo**: bajo el título, "Responder" a lo ancho y, a su derecha, Detener mientras trabaja o Continuar (▶) cuando la última ejecución se detuvo o chocó con el límite de uso (`deriveResumableRunId`; envía `message.dispatch` con `manualContinuationOfRunId`). Después, la conversación. Las llamadas a herramientas consecutivas se agrupan en una fila, como el modo "Hide all" de `toolCallVisibility` en T3 Code; Ajustes → Visualización permite mostrarlas todas.
- **Pulsación larga en la lista**: menú del hilo con Marcar como listo (sacarlo de Asentados o Pospuestos), Asentar, Posponer o Reactivar, Fijar, Renombrar y Regenerar título (`thread.metadata.update`), Abrir en el teléfono, Archivar y Borrar. Archivar y Borrar piden confirmación.
- **Nueva tarea**: "Sin proyecto" siempre arriba cuando el servidor tiene `scratchWorkspaceRoot`; al lanzar se pide el proyecto interno con `projects.ensureScratch`. La lista de proyectos se filtra por texto (sin distinguir mayúsculas ni acentos) y oculta ese proyecto interno.

## 10. App compañera en el teléfono

- Módulo `:mobile`, misma `applicationId` y firma que `:app` en cada variante; sin eso la Data Layer no conecta las apps.
- El reloj declara la capacidad `wearcode_pairing`; el teléfono la usa para saber qué relojes tienen la app.
- El teléfono escanea con CameraX y el modelo de QR de ML Kit incluido en la app (pide permiso de cámara la primera vez). El lector de Google Play services se descartó: depende de descargar un módulo y en un teléfono sin DNS fallaba sin abrir nada. Valida el enlace con `PairingInput` y lo manda por `MessageClient` a `/wearcode/pair`. El reloj (`PhonePairingService`) lo canjea con el mismo flujo que el emparejamiento manual y responde en `/wearcode/pair-result` (`core/sync/WearSync.kt`).
- El teléfono nunca canjea el código ni ve el token: la clave DPoP se crea en el Keystore del reloj.
- También acepta un enlace compartido desde otra app (`ACTION_SEND`) o pegado a mano.

## 11. Compatibilidad

- Solo protocolo de orquestación 2. Un 426 o un descriptor con otra versión muestra "versión incompatible" sin borrar el entorno.
- Las capacidades opcionales (`threadStop`, `shellThreadFamilies`, `shellOlderSettled`, `accessTokenRenewal`) se consultan siempre antes de usarlas.
- Los esquemas propios se generan a mano a partir de `packages/contracts`. Cada fixture de prueba indica el commit de T3 Code del que sale, para saber qué revisar cuando cambie el protocolo.
