# Feature: Modo Directo — conectar la app con tus agentes sin montar un relay, cifrado extremo a extremo

Segundo método de conexión, adicional al relay actual: el plugin publica su propio endpoint alcanzable desde internet mediante un túnel automático, y el contenido viaja cifrado de extremo a extremo entre la app y la PC. El relay sigue funcionando exactamente igual.

Documento canónico de la funcionalidad, aunque el trabajo se reparte en tres repositorios y cada unidad se commitea en el suyo:
- `/Users/drift/Projects/J3pf/Rp-relay` (servidor embebible + contrato v2)
- `/Users/drift/Projects/J3pf/Rp-plugin` (`/rp serve`, túnel, cifrado del lado PC)
- `/Users/drift/Projects/J3pf/Rp-app` (emparejamiento directo, pinning, cifrado del lado móvil)

## Specs

S1: "mantener ambas" — el modo relay no cambia. Un emparejamiento existente sigue funcionando sin re-emparejar, y el protocolo v1 sigue siendo aceptado por el relay (compatibilidad hacia atrás obligatoria).

S2: "la app y tenga la opcion de poner su url de relay o (escaneando un qr o algo asi facil) se pueda conectar sin necesidad del relay" — el onboarding ofrece URL manual y QR en el mismo flujo, y el QR es suficiente por sí solo para conectar.

S3: "si el user no tiene donde montar el relay (o si le dal flojera) pueda conectarse facil" — el modo directo no exige servidor dedicado, dominio propio, DNS, apertura de puertos, Docker ni systemd. Se habilita con un comando dentro de Pi.

S4: "el valor es como esta ahorita con el relay, desde cualquier lugar del planeta, poder gestionar mis agentes" — el modo directo es alcanzable desde cualquier red, no sólo LAN. El caso LAN no es un objetivo de valor.

S5: "CIBERSEGURA" — el operador del túnel y el relay no pueden leer contenido: prompts, mensajes, títulos, adjuntos y cuerpos de push van cifrados de extremo a extremo. El relay sólo conoce claves públicas y datos opacos.

S6: "A y si todo de una vez" — el túnel y el cifrado de extremo a extremo llegan en la misma fase. No se publica un modo directo sin cifrado.

S7: "no me gusta que perdamos tanta funcionalidad..." — el cifrado no puede recortar producto. Notificaciones con título, agente y opciones; previews en la lista; historial; mesh y adjuntos con vista previa se conservan. Sólo se pierde lo que depende de que el relay lea: el histórico en un dispositivo nuevo con la PC apagada, la deduplicación por hash de contenido y el análisis del lado del relay.

## Restricciones de implementación descubiertas

- `Rp-plugin` **no** depende de `@j3pf/rp-protocol`: mantiene `src/shared/protocol.ts` sin dependencias a propósito (`// Kept dependency-free...`). Por tanto el plugin replica la cripto E2E en su propio módulo y se valida contra los mismos fixtures, igual que hace la app en Kotlin. El relay es el único que importa el paquete.
- Frontera de entrega: T1 (154 líneas) y T2 (~397 líneas) son unidades separadas, cada una en su commit, sobre `feat/modo-directo`.

## Tasks

- T1: Rp-relay — contrato v2: documento de protocolo (identidades P-256, directorio de claves, sobre sellado, capacidades, QR v2, pinning, modelo de amenazas) [S5] -> route: orchestrator -> commit: cba855c (Rp-relay) -> status: done
- T2: Rp-relay — tipos v2 en `packages/protocol` (contenido sellado, capacidades, claves públicas) con fixtures y contract test [S1, S5] -> route: inline -> commit: 6d5c2d7 (Rp-relay) -> status: done
- T3: Rp-relay — perfil `single-host` embebible (`startEmbedded`, config opcional, sin admin/backup/renewal) [S3] -> route: worker -> commit: 56910ae (Rp-relay) -> status: done
- T4: Rp-relay — par v2, directorio de claves (incluido `agent.welcome.devices`), trato opaco del contenido sellado en historial, summaries, mesh y push [S1, S5, S7] -> route: inline -> commit: 79e564b + 09dbf3a (Rp-relay) -> status: done
- T5: Rp-plugin — modo `serve` en `rp-host` con supervisor de túnel (Funnel y Cloudflared) [S3, S4] -> route: inline -> commit: 9a8d9af + 9ea8835 (Rp-plugin) -> status: done
- T6: Rp-plugin — `/rp serve` con QR en la TUI, persistencia de `publicUrl` y re-emparejamiento cuando cambia la URL [S2, S3] -> route: inline -> status: pending
- T7: Rp-plugin — cifrado de contenido: par de claves de máquina, sellar/abrir con HKDF-SHA256 y AES-256-GCM, y fan-out del cuerpo de push y de los previews sellado por dispositivo [S5, S7] -> route: inline -> status: pending
- T7b: Rp-relay — carrier de push sellado por dispositivo (`prompt.open.push`, entrega opaca `{pushId, enc}`) [S5, S7] -> route: inline -> commit: 9fa80b0 (Rp-relay) -> status: done
- T8: Rp-app — QR v2, `Session.endpointKind`/`fingerprint`, pinning de identidad del endpoint [S2, S5] -> route: worker -> status: pending
- T9: Rp-app — cifrado de contenido: par de claves de dispositivo, ECDH P-256, AEAD en chat, prompts y metadatos de adjuntos [S5] -> route: worker -> status: pending
- T10: Verificación cruzada de los tres repos, documentación de usuario y release notes [S1, S2, S3, S4, S5, S6] -> route: orchestrator -> status: pending

## Log

- L1: "Necesito que analices si hay forma CIBERSEGURA y user friendly de algun segundo metodo de conexión, ya que el relay pues es excelente pero depende de si el user tiene una maquina donde montarlo y la idea es que sea lo mas user/dev friendly posible"
- L2: "Yo me imagino algo como que el user/dev instale el plugin, la app y tenga la opcion de poner su url de relay o (escaneando un qr o algo asi facil) se pueda conectar sin necesidad del relay, osea mantener ambas pero si el user no tiene donde montar el relay (o si le dal flojera) pueda conectarse facil, entiendes?"
- L3: "lo de lan ni lo miremos, no tiene mucho valor, el valor es como esta ahorita con el relay, desde cualquier lugar del planeta, poder gestionar mis agentes"
- L4: "A y si todo de una vez" — autoriza el modo A (relay embebido en el plugin + túnel) junto con el cifrado E2E en la misma fase, sobre los tres repositorios nombrados.
- L5: Reconocimiento acotado en línea (el explorador configurado falló por cuota). Seams verificados: `Rp-relay/src/relay.ts:38-60` (`RelayOptions`/clase `Relay` con `stop()` en 263), `src/config.ts:40-63` (claves de config), `src/http/routes/pair.ts:17,26`, `packages/protocol/src/envelope.ts` (sobre `v/t/id/re/ts/d`), `constants.ts:2` (`PROTOCOL_VERSION = 1`), `Rp-plugin/src/host/main.ts:172-186` (arranque y señales del host), `Rp-plugin/src/extension/commands.ts:87-120` (`pairMachine`/`cmdPair`), `Rp-app/app/src/main/java/dev/j3pf/rp/data/repo/SessionRepository.kt:113-136` (parseo `rp://pair?u=&c=`), `Rp-app/data-core/.../crypto/Aes256Gcm.kt:10` (AEAD propio), `Rp-app/data-core/.../ports/PushEnvelopeCrypto.kt` (patrón de puerto criptográfico).
- L6: T1 completado en Rp-relay (commit cba855c): `docs/PROTOCOLO-V2.md` con identidades P-256, HKDF-SHA256, sobre sellado y AAD, cifrado de adjuntos por bloques con `file_key`, capacidades `enc1`, directorio de claves con pinning por huella en el QR, push sin contenido, modelo de amenazas y compatibilidad v1. Rama `feat/modo-directo` creada en los tres repos.
- L7: T2 completado en Rp-relay (commit 6d5c2d7): `packages/protocol/src/e2e.ts` con identidades P-256, `keyId`, HKDF-SHA256, sellado/ apertura AEAD con AAD atada a emisor+tipo+id, helpers JSON, helpers base64url sin dependencias; `pubkey`/`caps` opcionales en `MachineSummary`, `AgentSummary`, `AppWelcome` y `AgentWelcome`; `PROTOCOL_VERSION` a 2 con mínimo 1. Evidencia: `npx tsc -b` sin errores, `npx vitest run` → 32 ficheros, 409 tests, 0 fallos (incluye 143 del contrato más los 9 nuevos de `test/e2e.test.ts`).
- L8: "no me gusta que perdamos tanta funcionalidad..." — corrección de alcance: se retira la regla de "push sin contenido" del contrato. El push lo sella la máquina por dispositivo (fan-out sobre las claves públicas del directorio) y el relay sólo reenvía cuerpos opacos; se conservan título, agente, máquina y opciones en la notificación. Previews, mesh y adjuntos tampoco pierden función. Se añade S7 y la tabla §13 de funcionalidad preservada/perdida al contrato.
- L9: T3 completado en Rp-relay (commit 56910ae, test-first con RED observado: `Cannot find module ../src/embedded.js`): `src/embedded.ts` con `startEmbedded()`, perfil `single-host` en `ConfigSchema`, admin y `admin.token` omitidos en ese perfil, temporizadores de backup/watchdog/renovación no armados, `parseConfig` con entorno vacío para que `RP_*` no contamine la instancia embebida. Evidencia: `npx tsc -b` sin salida, `test/embedded.test.ts` 8/8, suite completa 33 ficheros y 417 tests en verde. Nota para T5: el `publicUrl` del handle es una instantánea; cuando el túnel cambie de URL hará falta rotarlo.
- L10: Frontera de entrega alcanzada (817 líneas en 4 commits). A partir de aquí cada unidad se entrega por separado; T5 decide empaquetado (proceso hijo vs dependencia `better-sqlite3` en el plugin) antes de escribir código.
- L11: T4 completado en Rp-relay en dos commits. `79e564b`: migración 0006 con `pubkey` nulable en `machines` y `devices`, `pubkey` opcional validado con `PubKey` en ambas rutas de emparejamiento (forma inválida → 400), `MachineSummary.pubkey`/`caps:["enc1"]`, y `agent.welcome.devices` con claves públicas exclusivamente. `09dbf3a`: `SealedText` en `user.message.text`, `prompt.open` (title/message/labels de opciones), respuestas y cuerpo de push; el relay almacena y reenvía esos valores sin interpretarlos y el dispatcher sólo trunca texto en claro. Evidencia: `npx tsc -b` limpio; rojo comprobado revirtiendo la implementación (3 tests fallan sin ella); suite completa 35 ficheros / 428 tests en verde.
- L12: Decisión de escalonado sobre push (no es pérdida de función). Mientras la máquina no envíe cuerpos de push sellados por dispositivo (fase B del contrato §10), el relay reenvía el título sellado tal cual y el dispositivo lo descifra. Para un solo móvil funciona hoy; el fan-out por dispositivo llega con T7. El relay nunca degrada a notificación sin contenido.
- L13: T7b completado en Rp-relay (commit 9fa80b0): `prompt.open` acepta `push: [{deviceId, body: Sealed}]` y el dispatcher entrega `{pushId, enc}` sin construir ni truncar nada legible; sin entrada sellada ese dispositivo recibe el cuerpo v1 en claro, y el cuerpo de un dispositivo nunca se filtra a otro. Rojo comprobado con `git stash` (1 test falla sin la implementación). Suite completa: 36 ficheros, 431 tests, 0 fallos.
- L14: T5 completado en Rp-plugin en dos cortes (`9a8d9af`, `9ea8835`). `src/host/serve/supervisor.ts` (log por línea con prefijo, `waitForLine` para la URL del túnel, backoff exponencial con tope de intentos, fatal inmediato si el binario no existe, SIGTERM→SIGKILL) y `src/host/serve/tunnel.ts` (cloudflared quick tunnel, Tailscale Funnel por DNS del nodo, y `none`). `src/host/serve/relay.ts` elige puerto libre, escribe `<data-dir>/relay.json` con perfil `single-host` y `backup.enabled: false` en 600, arranca el relay como hijo y espera `/healthz`; `src/host/serve/index.ts` ordena túnel→config→relay y desmonta todo si el relay no sana. `rp-host serve` imprime una línea JSON (`publicUrl`, `port`, `dataDir`, `tunnel`) para el QR de T6. Rojo observado en los cuatro ficheros de test antes de implementar. Evidencia: `npm run build` limpio, `npm test` → 24 ficheros pasados / 3 saltados, 437 tests en verde, 19 saltados (e2e preexistentes). Verificación real contra `@j3pf/rp-relay` 0.6.1: perfil single-host aceptado, `/healthz` → `{"ok":true,"version":"0.6.1"}`, `relay.json` en 600 y apagado sin procesos huérfanos. Nota de entrega: `dist/` se versiona (la instalación por git no compila), así que cada corte duplica el tamaño del diff; el corte revisable es src+tests.
