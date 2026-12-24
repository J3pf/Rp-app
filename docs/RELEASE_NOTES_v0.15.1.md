# Release Notes — Rp-app v0.15.1

## Qué es esta versión

`v0.15.1` es una actualización de estabilidad y experiencia de conexión: mejora el feedback visual cuando la app está conectando o reconectando al relay y elimina el descarte de notificaciones por límite de tasa de Android (`NotificationManager: Shedding notify`) durante ráfagas de reconexión.

## Novedades y correcciones

### Conexión y reconexión al relay
- **Banner con progreso y reintento directo**: `ConnectionBanner` muestra ahora una barra de progreso indeterminada de `2dp` durante `conectando` / `reconectando` y permite tocar **"Reintentar"** directamente.
- **Feedback en lista de agentes y chat**: `AgentsContent` muestra un skeleton Dark Precision al conectar en frío (o un indicador sutil de sincronización sobre la caché), el chat muestra `ConnectionComposerHint` sobre el compositor al perder conexión y un estado vacío explícito cuando el historial aún no está disponible sin conexión.

### Notificaciones y estabilidad en segundo plano
- **Coalescing de notificaciones fuera del hilo UI (`DirectPushService`)**: los observadores de bandeja (`350 ms`) y agentes trabajando (`250 ms`) corren en `Dispatchers.Default` con `debounce`, colapsando tormentas de reconexión en una sola actualización de `notify(4200)` por debajo del techo de `5.0/s` de Android y manteniendo `lastTrayState` actualizado al instante.
- **Guard de teardown en `NotificationFactory`**: `postForegroundIdleIfNeeded` verifica `foregroundSlotId != notifId` bajo `workingLock` para impedir que una corrutina en vuelo vuelva a publicar una notificación `ongoing=true` después de `DirectPushService.onDestroy()`.

## Compatibilidad

- Recomendado junto con **`Rp-relay v0.14.0`** y **`Rp-plugin v0.11.1`** (ninguno se publica en npm; ambos disponibles en GitHub Releases / GHCR).
- **Android**: APK firmado `rp-v0.15.1-direct.apk` (`minSdk = 29`, `targetSdk = 36`).

## Verificación

- Suite KMP + Android (`:protocol:test`, `:data-core:jvmTest`, `:relay-client:compileCommonMainKotlinMetadata`, `:relay-client:jvmTest`, `:shared-ui:ktlintCheck`, `:shared-ui:jvmTest`, `:app:testDirectDebugUnitTest`, `:app:lintDirectDebug`) + verificación independiente de concurrencia (`PASS`) y validación en dispositivo Android real sin warnings en `logcat`.
