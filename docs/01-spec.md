# Spec: T3 Code para Wear OS

## Problema

Los agentes de T3 Code se quedan parados cuando piden una aprobación o hacen una pregunta, y el usuario no siempre tiene el teléfono o la computadora a mano. Las notificaciones del teléfono ya llegan al reloj, pero desde el reloj solo se pueden leer: para responder hay que sacar el teléfono.

## Objetivo

Una app para Wear OS que permita **enterarse y desbloquear agentes desde la muñeca**: ver qué hilos necesitan atención, aprobar o rechazar, responder preguntas, mandar instrucciones cortas, detener, posponer y archivar hilos, y crear una tarea nueva por voz. Todo lo que pida leer código o tomar decisiones con contexto se queda en el teléfono o la computadora.

## Restricciones

1. **No se modifica nada fuera de la app de Wear OS.** Ni la app móvil, ni el servidor, ni los contratos, ni el relay. El usuario no controla esas piezas.
2. **El reloj se conecta directamente al servidor de T3 Code**, usando el mismo protocolo público que usan los clientes oficiales (HTTP para la autenticación y WebSocket con Effect RPC en JSON). No hay puente con la app móvil: la Wearable Data Layer solo comunica apps con el mismo `applicationId` y el mismo certificado de firma, y la app oficial no es nuestra.
3. **Kotlin y Compose for Wear OS.** Sin Flutter ni React Native.
4. **Las notificaciones siguen siendo del teléfono.** La app del reloj no publica notificaciones propias.
5. **Las aprobaciones funcionan igual que en el teléfono.** Sin confirmación extra para comandos de shell ni para ninguna otra decisión.
6. **Rendimiento y batería.** El reloj solo mantiene un socket abierto mientras la app está en primer plano y pide al servidor el mínimo de datos posible.

## Usuario

Una persona que ya usa T3 Code con un servidor propio (escritorio o `t3` en una máquina remota) y tiene un reloj con Wear OS. Sabe crear un enlace de emparejamiento desde Ajustes → Sharing & access.

## Alcance

### Funciones

| ID | Función | Qué hace |
|---|---|---|
| F1 | Emparejar entorno | Añadir un servidor de T3 Code con su dirección y un código de emparejamiento. Admite varios entornos. |
| F2 | Hilos que necesitan atención | Lista agrupada por entorno con los hilos activos y su estado: aprobación, pregunta, solicitud de invitado, trabajando, esperando, error, límite de uso, listo. |
| F3 | Detalle mínimo de hilo | Título, proyecto, estado, último mensaje del agente en texto plano truncado y la solicitud pendiente si existe. |
| F4 | Aprobaciones | Aprobar, rechazar y el resto de opciones que el proveedor ofrezca para esa solicitud, igual que el teléfono. |
| F5 | Responder preguntas | Elegir opciones de una pregunta del agente o escribir/dictar texto libre. |
| F6 | Mensaje de seguimiento | Mandar una instrucción a un hilo por voz, teclado o respuestas rápidas ("Continúa", "Sí", "Detente"). |
| F7 | Detener | Detener el turno en curso de un hilo. |
| F8 | Posponer | Posponer un hilo con presets y deshacerlo. |
| F9 | Archivar | Archivar un hilo y deshacerlo. |
| F10 | Nueva tarea por voz | Elegir un proyecto reciente, dictar la tarea, confirmar y lanzarla con los valores por defecto del proyecto. |
| F11 | Abrir en el teléfono | Abrir cualquier hilo en el teléfono (app oficial si está instalada, si no app.t3.codes). |
| F12 | Tile | Resumen: cuántos hilos esperan respuesta y cuántos trabajan, con los dos más urgentes. |
| F13 | Complication | Número de hilos que esperan una respuesta del usuario (aprobaciones más preguntas). |
| F14 | Estado de conexión | Mostrar siempre si los datos son en vivo, de hace cuánto, o por qué no hay conexión. |

### Fuera de alcance

Diffs, terminal, archivos, previews y navegador, revisión de PRs, issues, elegir modelo o proveedor, adjuntos, ajustes del servidor, gestionar accesos, límites de uso, notificaciones propias, T3 Connect (necesita inicio de sesión con Clerk y un `client_id` que solo admite las apps oficiales), workflows, tareas programadas y subagentes como hilos propios (sus solicitudes sí se muestran en el hilo padre).

## Comportamiento y criterios de aceptación

### F1 Emparejar entorno

1. El usuario introduce la dirección del servidor (`host`, `host:puerto` o URL completa) y el código de 12 caracteres. También puede pegar o dictar la URL de emparejamiento completa (`https://host/pair#token=…`, la URL de app.t3.codes con `?host=` o `t3code://pair?pairingUrl=…`).
2. Antes de gastar el código, la app consulta `/.well-known/t3/environment` y rechaza el servidor si el protocolo de orquestación no es 2.
3. Si el servidor anuncia renovación de tokens, la sesión queda ligada a una clave DPoP guardada en el Keystore del reloj y se renueva sola hasta 30 días de inactividad. Si no, se usa un token bearer de 30 días y al expirar se pide emparejar de nuevo.
4. La sesión pide solo `orchestration:read` y `orchestration:operate` y aparece en Sharing & access como "Wear Code".
5. Un token emparejado por HTTPS nunca se envía a una dirección HTTP.

Aceptación: con un código válido el entorno aparece en la lista en menos de 10 s; con un código caducado, usado o mal escrito se muestra un error que dice cuál de los tres casos es; con un servidor de otro protocolo se muestra "El servidor necesita otra versión de la app" sin consumir el código.

### F2 Lista

1. Se muestran los hilos activos visibles de cada entorno (sin subagentes, chats laterales ni pasos de workflow), ordenados por prioridad de estado y luego por actividad reciente.
2. Prioridad de estado, igual que la app móvil: aprobación > pregunta > solicitud de invitado > esperando otro hilo > trabajando > esperando al usuario > límite de uso / error > listo.
3. Los hilos pospuestos se ocultan mientras el posponer siga vigente, salvo que "levanten la mano" (aprobación, pregunta nueva, mensaje de invitado o fallo reciente), igual que en el teléfono.
4. La lista se actualiza en vivo mientras la app está abierta.

Aceptación: un hilo que pasa a pedir aprobación en el servidor aparece arriba con la etiqueta de aprobación en menos de 3 s con la app abierta.

### F3 Detalle

Título, proyecto, estado, último mensaje del agente sin markdown (máximo ~600 caracteres con "Ver en el teléfono" si se corta), la solicitud pendiente con su contenido y las acciones disponibles según el estado.

### F4 Aprobaciones

1. Se muestran el prompt o la razón de la solicitud y las opciones que el servidor lista para esa solicitud (por ejemplo aceptar, aceptar en esta sesión, rechazar).
2. Una pulsación envía la decisión. Sin confirmación adicional.
3. Si la solicitud ya se resolvió en otro dispositivo, se muestra "Ya resuelta" y desaparece.
4. Las solicitudes de un subagente se muestran y se responden desde el hilo padre.

Aceptación: aprobar desde el reloj hace avanzar al agente; en el teléfono la tarjeta de aprobación desaparece.

### F5 Preguntas

Para cada pregunta se muestran sus opciones; si admite respuesta libre, también voz o teclado. Si hay varias preguntas se responden en secuencia y se envían juntas. Se puede descartar la pregunta.

### F6 Mensaje de seguimiento

Voz, teclado o respuestas rápidas. Si el agente está trabajando, el mensaje se entrega con la intención automática del servidor, igual que en el teléfono.

### F7 Detener

Un botón "Detener" visible solo mientras el hilo trabaja.

### F8 y F9 Posponer y archivar

1. Presets de posponer: los de los ajustes del servidor (por defecto 1 hora, 3 horas, hoy a las 18:00, mañana a las 9:00 y el lunes a las 9:00), calculados con la hora local del reloj. No se ofrece cuando el servidor no lo permite (aprobación, mensaje de invitado o turno en cola pendientes).
2. Tras posponer o archivar se muestra "Deshacer" durante 5 s.
3. Fuera de esa ventana se deshace desde el teléfono o la computadora; el reloj no lista hilos archivados ni pospuestos.

### F10 Nueva tarea por voz

1. El usuario elige entorno (si hay más de uno) y un proyecto de la lista de recientes.
2. Dicta o escribe la tarea y ve el texto antes de enviarlo.
3. La tarea se crea con el modelo por defecto del proyecto (o el de ajustes), el modo de ejecución por defecto y el modo de espacio de trabajo por defecto del proyecto.
4. Al crearla, la app abre el detalle del hilo nuevo.

Aceptación: el hilo aparece en el teléfono y en la web con el título generado por el servidor y el agente empieza a trabajar.

### F11 Abrir en el teléfono

Abre `https://app.t3.codes/threads/<entorno>/<hilo>` en el teléfono emparejado. Muestra "Abierto en el teléfono" o un error si el teléfono no está conectado.

### F12 Tile y F13 Complication

1. El Tile muestra los contadores, hasta dos hilos urgentes y la antigüedad de los datos. Tocar un hilo abre su detalle; tocar el resto abre la lista.
2. La Complication muestra el número de hilos que esperan al usuario y un icono; vacía si es 0.
3. Ambos se actualizan al instante con la app abierta y en segundo plano cada 30 minutos como mínimo.

### F14 Estado de conexión

Cada entorno muestra uno de: en vivo, conectando, sin red, servidor inaccesible, sesión revocada o caducada (con acción "Emparejar de nuevo"), versión incompatible. Fuera de "en vivo" se muestra la antigüedad de los datos.

## Criterios de éxito

1. Todas las funciones F1–F14 pasan sus pruebas de aceptación en un emulador de Wear OS y en un reloj real.
2. Desde abrir la app hasta ver la lista en vivo: menos de 3 s con un entorno en la misma red.
3. Con la app cerrada no queda ningún socket abierto.
4. Ninguna pantalla depende de datos que no pueda refrescar: siempre se ve si son viejos.
5. La sesión del reloj se puede revocar desde Sharing & access y el reloj lo refleja al siguiente intento.

## No objetivos

Paridad con la app móvil, funcionar sin teléfono ni Wi-Fi con datos móviles como requisito, soportar servidores con un protocolo distinto del 2, y publicar en Play como requisito de esta fase.
