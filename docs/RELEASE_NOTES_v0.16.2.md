# Release Notes — Rp-app v0.16.2

## Qué es esta versión

`v0.16.2` mejora la visibilidad del historial en el chat (Android e iOS): muestra chips de documentos adjuntos en las burbujas del usuario (tanto en envíos en vivo como al reabrir historial) e incorpora hora/fecha en preguntas del usuario y respuestas del asistente.

## Novedades

- **Chips de documentos adjuntos en el chat**: `ChatReducer` reconstruye los archivos no-imagen adjuntados desde el móvil (`PDF`, `CSV`, `MD`, etc., limpiando el prefijo de fecha del inbox) incluso al recargar el historial, y `UserBubble` los muestra con ícono de documento, nombre y tipo/tamaño junto con las miniaturas de imagen en mensajes mixtos.
- **Hora y fecha en cada turno**: muestra la hora local (solo hora si es de hoy, o fecha + hora si es de otro día) justo debajo de tus mensajes y al lado de los íconos de **Copiar / Seleccionar** en cada respuesta del agente.

## Compatibilidad

- Recomendado junto con **`Rp-relay v0.15.0`** y **`Rp-plugin v0.12.0`** (ninguno se publica en npm; ambos disponibles en GitHub Releases / GHCR).
- **Android**: APK firmado `rp-v0.16.2-direct.apk` (`minSdk = 29`, `targetSdk = 36`).

## Verificación

- Suite KMP + Android (`:protocol:test`, `:data-core:jvmTest`, `:relay-client:compileCommonMainKotlinMetadata`, `:relay-client:jvmTest`, `:shared-ui:ktlintCheck`, `:shared-ui:jvmTest`, `:app:lintDirectDebug`, `ComposeUiTest` y `ChatUiDetailedCharacterizationTest`) y validación en dispositivo real (**Samsung S25 Ultra / One UI 9**).
