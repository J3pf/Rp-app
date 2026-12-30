# Release Notes — Rp-app v0.16.1

## Qué es esta versión

`v0.16.1` es una actualización de pulido de interfaz para la vista de chat (Android e iOS): evita que nombres largos de rama expandan la barra superior en varias líneas y compacta la barra de tareas (`TodoBanner`) con mejor contraste visual.

## Novedades y correcciones

- **Chip de rama en 1 sola línea (`ChatTopBar`)**: limita el chip de rama y los badges del encabezado a una única línea con ellipsis y evita duplicar el texto de la tarea activa cuando ya hay rama o lista de tareas visible, recuperando espacio vertical en el chat.
- **Barra de tareas compacta y con borde semántico (`TodoBanner`)**: reemplaza el botón de altura completa por una tira clicable de una línea con borde de `1.dp` (azul en curso / esmeralda al completar todas las tareas) e ícono chevron `18.dp` para desplegar o plegar la lista.
- **Estabilidad de tests**: elimina la condición de carrera de auto-subscribe en `ChatRepositoryTest` durante la verificación de timers de resync.

## Compatibilidad

- Recomendado junto con **`Rp-relay v0.15.0`** y **`Rp-plugin v0.12.0`** (ninguno se publica en npm; ambos disponibles en GitHub Releases / GHCR).
- **Android**: APK firmado `rp-v0.16.1-direct.apk` (`minSdk = 29`, `targetSdk = 36`).

## Verificación

- Suite KMP + Android (`:protocol:test`, `:data-core:jvmTest`, `:relay-client:compileCommonMainKotlinMetadata`, `:relay-client:jvmTest`, `:shared-ui:ktlintCheck`, `:shared-ui:jvmTest`, `:app:testDirectDebugUnitTest`, `:app:lintDirectDebug`) y validación en dispositivo real (**Samsung S25 Ultra / One UI 9**).
