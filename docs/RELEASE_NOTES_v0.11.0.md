# Release Notes — v0.11.0

## Summary

Rp-app **v0.11.0** trae el **modo directo**: la app se empareja con la PC **sin montar un relay**, leyendo un QR v2 que fija la huella de la máquina y sellando de extremo a extremo el contenido de la conversación. El modo relay sigue funcionando exactamente igual, y un QR v1 se sigue leyendo como relay.

## Component minimums

| Component | Minimum | Where it is published |
| --- | --- | --- |
| Rp-relay | **v0.10.0** (tag `v0.10.0`, asset `j3pf-rp-relay-0.10.0.tgz`) | GitHub release + ghcr `:0.10.0` (amd64, arm64) |
| Rp-plugin (Pi) | **0.4.0** and the release that ships `/rp serve` with the v2 QR (**⚠️ PENDIENTE: versión exacta**) | GitHub release |

Ninguno de los dos paquetes existe en npm: `@j3pf/rp-relay` y `@j3pf/pi-rp` devuelven 404. Los mínimos son **versiones de GitHub Release**, nunca versiones de registro, y se fijan por **etiqueta**, nunca por `main` ni por un sha: el relay publica commits de documentación después del release que mueven `main`.

La única línea que queda marcada **PENDIENTE** es la del plugin, y se fija en el mismo commit que la etiqueta, cuando publique su versión. Publicar con un PENDIENTE en este archivo es un error de release, no un detalle.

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

## Install / upgrade

- Descarga `rp-v0.11.0-direct.apk` de este release e instálalo encima del build instalado; se actualiza en sitio (`versionCode` se deriva del número de commits, así que siempre crece).
- Actualizar no toca tu emparejamiento: el token de máquina, la URL del relay y las claves de sesión cifradas se quedan donde están. Un emparejamiento por relay existente sigue funcionando sin volver a emparejar.
