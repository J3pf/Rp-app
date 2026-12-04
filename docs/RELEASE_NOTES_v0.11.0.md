# Release Notes — v0.11.0

## Summary

Rp-app **v0.11.0** trae el **modo directo**: la app se empareja con la PC **sin montar un relay**, leyendo un QR v2 que fija la huella de la máquina y sellando de extremo a extremo el contenido de la conversación. El modo relay sigue funcionando exactamente igual, y un QR v1 se sigue leyendo como relay.

## Component minimums

| Component | Minimum | Where it is published |
| --- | --- | --- |
| Rp-relay | **v0.11.0** (tag `v0.11.0`, commit `6f13746`) | GitHub release |
| Rp-plugin (Pi) | **v0.7.0** (tag `v0.7.0`) | GitHub release |

Ninguno de los dos paquetes existe en npm: `@j3pf/rp-relay` y `@j3pf/pi-rp` devuelven 404. Los mínimos son **versiones de GitHub Release**, nunca versiones de registro, y se fijan por **etiqueta**, nunca por `main` ni por un sha: el relay publica commits de documentación después del release que mueven `main`.

Ambas versiones están publicadas y fijadas por etiqueta. Este archivo no lleva ninguna marca PENDIENTE: publicar con una sería un error de release, no un detalle.

## What's new since v0.10.1

- **Modo directo: emparejar sin montar un relay**:
  - `/rp serve` en Pi levanta un relay embebido detrás de un túnel automático y pinta un QR. Se escanea y la app queda conectada desde cualquier red, sin DNS, sin abrir puertos, sin Docker y sin systemd.
  - El QR es `rp://pair?u=…&c=…&k=direct&f=<huella>`. Un `k=direct` **exige** `f` (22 caracteres base64url sobre SHA-256 de la clave pública de la máquina): un QR sin huella, o con una huella que no coincide, se **rechaza** en vez de degradar a claro.
- **Sellado de extremo a extremo del contenido**:
  - Títulos de prompt, mensajes, etiquetas de opción, texto en streaming y cuerpos de push viajan sellados (ECDH P-256 + HKDF-SHA256 + AES-256-GCM) entre la PC y el teléfono. Ni el relay ni el operador del túnel pueden leerlos; ids, tipos, horas y tamaños siguen legibles para el enrutado.
  - El sellado de salida sólo ocurre si la huella fijada por el QR coincide con la clave que anuncia la máquina: una clave sustituida no lee ni escribe.
- **Compatibilidad**: una sesión escrita antes de este release se lee como relay sin huella, y el modo relay no cambia en nada.

## Known limits (plain language)

- **iOS y notificaciones de modo directo**: en el iPhone, el contenido sellado **dentro de una notificación push** todavía no se descifra; la notificación llega y se descarta el cuerpo protegido. El chat **dentro de la app** sí lee el contenido sellado en iOS. Es el único hueco de modo directo en iOS y está anotado como el siguiente paso de esa plataforma.
- **Historial en un dispositivo nuevo**: con la PC apagada no hay historial que el relay pueda servir, porque el relay no lo guarda en claro. Es una consecuencia del sellado, no un defecto.
- **Deduplicación por hash de contenido y análisis del lado del relay** dejan de ser posibles en modo directo.
- **Lo que el relay sí sigue viendo, dicho sin adornos**: la versión del sobre en el cable sigue siendo **1**; `enc1` se negocia en `app.hello.caps` y el contenido sellado se enruta por dispositivo con `prompt.open.sealedFor`; un par sin `enc1` recibe la variante sin contenido en directo, FCM y APNs. Los **previews y los payloads de evento siguen derivándose y almacenándose en el servidor**, así que el relay no es ciego a todo: es ciego al contenido de la conversación, no a su actividad.

## Limits of this release, stated plainly

- **`enc1` is not a complete promise.** Sealing now cannot be omitted by accident — the delivery policy refuses to compile without an explicit sealing lambda, and the iOS composition no longer ships a clear-text stub — but `E2eContent.sealForAgent` still conflates "the peer never advertised `enc1`" with "it advertised it and the key is missing or the pinned fingerprint changed". In that second state the text can still leave in clear. This is the open G4 unit and it is recorded as a blocker for the next tag.
- **iOS builds, installs and launches; the flow itself has not been walked on a device.** `ios.yml` passed in full against the tagged sha `187cea4` (43 m 47 s: compile, install, launch, screenshot uploaded), so the gate *was* exercised. What remains unproven is the part a CI job cannot prove: the onboarding flow has not been walked by hand on an iPhone, and sealing on a real device has not been verified in runtime. A green CI run is not that, and this release does not claim it.
- **The Android test suite has a known, unexplained flake.** `OnboardingParityTest.OB-5` fails roughly one run in three with a 60 s block inside DataStore, and the rate depends on execution order. This release was gated with two full app-suite runs (556 tests, 0 failures each) plus two module runs; it was not gated by a single lucky green.

## Install / upgrade

- Descarga `rp-v0.11.0-direct.apk` de este release e instálalo encima del build instalado; se actualiza en sitio (`versionCode` se deriva del número de commits, así que siempre crece).
- Actualizar no toca tu emparejamiento: el token de máquina, la URL del relay y las claves de sesión cifradas se quedan donde están. Un emparejamiento por relay existente sigue funcionando sin volver a emparejar.
