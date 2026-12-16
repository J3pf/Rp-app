# Release Notes — Rp-app v0.14.0

## Qué es esta versión

`v0.14.0` pule la experiencia diaria de chat y cuotas en **Dark Precision** (composer adaptativo de 1 a 2 filas, límites visibles por defecto en la pantalla principal y sheet de detalle rediseñado) e incorpora la solución de raíz de negociación E2E (`enc1`) y soporte completo de Modo Directo sin huella cuando el host corre con `e2e: false`.

## Novedades

### Chat y diseño Dark Precision
- **Composer adaptativo 1 fila → 2 filas**: en reposo se muestra como una cápsula limpia y centrada verticalmente (`+`, campo de texto y acción derecha); al enfocar, escribir, dictar o abrir atajos se expande suavemente manteniendo el foco del teclado (`movableContentOf`) con el texto arriba y la barra contextual abajo (`+`, `Plantillas`, `/`, `>_`, micrófono y enviar/detener).
- **Header, adjuntos y acciones del chat más limpios**: se eliminó la mini-barra duplicada de contexto en `ChatTopBar` (queda solo la línea viva de `1.5dp` + `%`), búsqueda y terminal rápida en cápsulas Dark Precision, tarjetas cuadradas de miniatura con `×` superpuesta para imágenes adjuntas, acciones `Copiar`/`Seleccionar` discretas por icono con háptico y *Seleccionar texto* en `RpModalBottomSheet`.
- **Límites visibles por defecto y nuevo `QuotaDetailSheet`**: la tira de cuotas (`HostQuotasInlineStrip`) arranca expandida en la tarjeta del host con nombres compactos (`Agy`, `Claude`, `Codex`, `Copilot`), métricas en `JetBrains Mono`, indicador de ritmo acelerado (`⚡` con `piQuota v0.16`) y un sheet de detalle desplazable con formato de reseteo en días/horas y badges accionables de ritmo, caché e incidentes.

### Seguridad y E2E (`enc1`)
- **Negociación por `AgentSummary.caps` vivas**: `E2eContent` respeta las capacidades reales del agente conectado (limpiando estado obsoleto en `app.welcome`, `agents.update.remove` y máquinas online sin `enc1`), evitando romper envíos en máquinas ya emparejadas actualizadas a `Rp-plugin v0.9.1+` / `v0.10.0` mientras mantiene bloqueo estricto `fail-closed` en sesiones con huella fijada.
- **Modo Directo sin `f=` (`e2e: false`)**: `PairingQrParser`, `SessionPolicy.pair()` y todos los flujos de envío/push admiten emparejamiento directo sin huella cuando el host tiene E2E desactivado, rechazando igual huellas vacías o malformadas.
- **Diagnóstico visible de `e2e_unseal_failed`**: `ChatViewModel` y `SharedAppController` muestran un mensaje claro cuando el agente no puede descifrar un mensaje.

## Compatibilidad

- Recomendado junto con **`Rp-plugin v0.10.0`** y **`Rp-relay v0.13.0`**.
- **Android**: APK firmado `rp-v0.14.0-direct.apk`.

## Verificación

- Suite KMP + Android (`:protocol:test`, `:data-core:jvmTest`, `:relay-client:jvmTest`, `:shared-ui:jvmTest`, `:app:testDirectDebugUnitTest`, `:app:lintDirectDebug`, `:app:assembleDirectDebug`) y verificación dual *Judgment Day* (`APPROVED`).
