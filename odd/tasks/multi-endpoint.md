# Feature: Multi-endpoint — la app como router de conexiones

La app deja de "estar emparejada con un relay" y pasa a mantener **N enlaces** (relays y PCs directas a la vez), enrutando el tráfico por agente y aplicando una capa de política por enlace. El plugin y el relay ven lo mismo que hoy.

Documento de diseño. No se implementa hasta cerrar `odd/tasks/modo-directo.md`: comparte la capa de identidad
(llave pública de la máquina) y esa capa es la que hace posible el enrutado.

## Specs

S1: "lo de multi pc siento que también se puede lograr, adaptando la app para multiconexion"
S2: "es mas mezclando conexiones con relays o con pcs, y deberia ser capaz de direccionar todo"
S3: "copiarnos de como funciona un mòdem en la vida real, con su router y capa de seguridad y demás"
S4: "transparente para los plugins, la magia la tendría la app"

## La metáfora, traducida

| Pieza de un router | Equivalente en RP | Dónde vive |
|---|---|---|
| Interfaces físicas | Cada `Session` (relay A, relay B, PC directa) | App |
| Direcciones IP | `keyId` de la máquina (identidad E2E) | Contrato v2 §1 |
| Servicios/puertos | `agentId` dentro de una máquina | Protocolo v1 |
| Tabla de rutas + métrica | `agentId → machineKey → [enlaces ordenados]` | App |
| Conntrack | Cada petición se fija al enlace por el que salió | App |
| NAT / overlay | La UI nunca muestra enlaces; muestra máquinas y agentes | App |
| Zonas de confianza y firewall | Política por enlace (qué permite cada uno) | App |
| Health check y failover | `ConnState` por enlace, latencia, reintento por otro enlace | App |
| Panel de estado | Pantalla de diagnóstico con enlaces, salud y última actividad | App |

## Por qué funciona sin tocar el protocolo

- `Session` ya es **por enlace**: `relayId`, `relayUrl`, `deviceToken` (`relay-client/.../Session.kt:3-5`).
- Toda la base local ya está particionada por `relayId`: `machines(relayId, machineId)`,
  `agents(relayId, agentId)`, `prompts(relayId, promptId)` (`data-core/.../db/Entities.kt:7,24,75`).
- `RelayConnection` ya se distingue por `(relayUrl, deviceToken)` y `ChatSessionRegistry` ya multiplexa sesiones.
- La idempotencia ya existe: `clientMsgId` y el outbox de `ChatDeliveryPolicy` son exactamente lo que hace
  seguro reintentar por otro enlace (el "conntrack" ya está medio escrito).

## Reglas de enrutado

1. **Identidad primero**: una máquina es su `keyId`, no su URL. Dos enlaces a la misma PC son **una** máquina.
2. **Métrica por enlace**: directo con huella fijada > relay propio > relay compartido. Desempate por latencia.
3. **Afinidad por flujo**: un `user.message`, un `prompt.answer` o una descarga se quedan en el enlace donde
   empezaron hasta terminar. Una pregunta abierta en un enlace no se responde por otro.
4. **Failover sólo de flujos nuevos**, salvo que el enlace muera: entonces se reintenta por el siguiente
   candidato usando el mismo `clientMsgId`, que el receptor deduplica.
5. **Una notificación por evento**: si dos enlaces entregan el mismo `promptId`, se pinta una sola.
6. **Sin proxy**: la app enruta, no retransmite. Un enlace caído no se convierte en túnel de otro.

## Zonas de confianza (la "capa de seguridad")

Política declarativa por enlace, editable en ajustes:

| Zona | Ejemplos permitidos | Ejemplos bloqueados |
|---|---|---|
| `fijado` (huella verificada por QR) | todo, incluido `agent.spawn`, `host.git_discard` | — |
| `propio` (relay propio, TOFU) | chat, prompts, adjuntos | operaciones destructivas sin biometría |
| `compartido` (relay de terceros) | chat y prompts | spawn, purga, descarte de cambios, ficheros |

Es la parte que más valor tiene a largo plazo: hoy cualquier enlace puede hacer cualquier cosa.

## Bloqueadores reales

1. **Identidad de almacenamiento (riesgo alto: migración).** Las claves primarias son `(relayId, agentId)`.
   Con dos enlaces a la misma PC, el mismo agente aparece dos veces. Hay que introducir `machineKeyId` como
   eje de fusión y migrar filas existentes. Requiere migración de Room, no un parche.
2. **Efectos duplicados.** Push entregado por dos relays (dos notificaciones), prompt abierto en dos enlaces a
   la vez, orden de mensajes entre enlaces. Se resuelve con dedupe por `promptId`/`clientMsgId` y un orden
   canónico por `(seq, ts)` local, pero es trabajo fino y con tests propios.
3. **Frontera de transparencia.** Reléase bien S4: es cierto para **una PC en un relay + su enlace directo**
   (mismo proceso, dos caminos; cero cambios en el plugin). Para que **una PC esté en dos relays a la vez** el
   plugin tiene que mantener N conexiones: `HostConnection`/`Connection` se instancian por `relayUrl`, así que
   es contenido, pero es cambio de plugin. No se puede prometer "transparente" en ese caso.

## Tasks (no iniciadas)

- T1: Contrato de identidad: `machineKeyId` como eje, sin romper `relayId` [S1, S2] -> pendiente de modo-directo
- T2: Rp-app: tabla de enlaces, métricas, health y failover de flujos nuevos [S2, S3]
- T3: Rp-app: migración de Room a `machineKeyId` con fusión de agentes duplicados [S1] -> riesgo alto
- T4: Rp-app: pantalla de enlaces y zonas de confianza [S3]
- T5: Rp-app: dedupe de notificaciones y de prompts entre enlaces [S2]
- T6: Rp-plugin: N conexiones simultáneas (sólo si se quiere una PC en dos relays) [S4]

## Log

- L1: "otra cosa, lo de multi pc siento que también se puede lograr, adaptando la app para multiconexion y es mas mezclando conexiones con relays o con pcs, y deberia ser capaz de direccionar todo, copiarnos de como funciona un mòdem en la vida real, con su router y capa de seguridad y demás, transparente para los plugins, la magia la tendría la app..."
