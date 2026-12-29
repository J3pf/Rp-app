# Release Notes — Rp-app v0.16.0

## Qué es esta versión

`v0.16.0` es una actualización mayor para **Android e iOS (KMP)** que incorpora soporte completo para **Antigravity (`agy` v1.6.4+)**, **Gentle Shell v0.1.39+** y **Perfiles v2**, **Home Triage** con resiliencia offline **Room v5**, historial pre-compactación, un ciclo completo de endurecimiento **4R** y rediseño de notificaciones para **Android 16/17 (One UI 8/9)**.

## Novedades

### Antigravity (`agy` v1.6.4+)
- **Controles, lanzamiento y artefactos Brain**: nuevos `AgyControlSheet` (effort, thinking, modo, renombrar, compactación y visor `.md`/imágenes de artefactos Brain) y `AgySpawnOptionsCard` (backend `acp` opt-in, reanudar conversación, `--add-dir`), aprobación editable de `bash`/`run_command`, insignias `swarmRole`/`workflowPhase` y notas de error persistidas.

### Gentle Shell v0.1.39+ y Perfiles v2
- **Sesiones y perfiles**: `GentleServerSheet` suma `"Deshacer cierre"` (`undo`), vista previa sin despertar (`details` + `hold`), auto-cierre de dormidas (`close_asleep`) y `restart_if_idle`; `ProfileQuickSwitchSheet` y `GentleProfileEditorPanel` permiten cambiar y editar Perfiles v2 por Job con borradores aparcados y rebase ante conflictos `stale`.
- **HTML aislado en iOS y Android**: `SandboxedHtmlPreview` corre ahora también en `WKWebView` en iOS con bloqueo de JS/red/navegación.

### Home Triage, Resiliencia Room v5 e Historial Pre-compactación
- **Home Triage y `HomeQuickSendBar`**: bandeja superior "Te necesitan" (con escudo `FreshInteractionGuard`, `PromptContext` cifrado E2E y biometría) + tira "Con error", indicador persistido `DoneUnseen` con borde esmeralda respirante, mini-chips de subagentes en 2 columnas y barra rápida de envío.
- **Resiliencia y continuidad**: Room v5 persiste borradores, cola KMP, `HeldDraft` con reconciliación al reconectar y **Safe Stop**; `agent.history.earlier` pagina turnos previos a `/compact` sin saltos de scroll; `piquota` soporta ventanas `unlimited` y el pensamiento en vivo se pliega automáticamente al terminar.

### Notificaciones Android 16/17 (One UI 8/9)
- **Tarjetas activas y multi-agente**: `ProgressStyle` con hitos de tareas solo cuando existe progreso real (eliminando barras congeladas en 0%), cronómetro vivo espaciado en API 35+, avatar circular de proyecto en agente único y contador con punto verde en vivo + lista con proyectos en negrita cuando hay varios agentes activos.
- **Terminadas y Android Auto**: monogramas `MessagingStyle` sin solapamiento con el badge, títulos compactos, resumen apilado `InboxStyle` y limpieza de Markdown inline y enlaces truncados en `NotificationFactory` y `SpeechTextFormatter`.

### Seguridad y Resiliencia (Auditoría 4R)
- Paridad con 254 fixtures del relay, pines TOFU obligatorios y lecturas fail-closed de claves, endurecimiento iOS/NSE `enc1`, reclamo atómico y biometría en envíos en cola y acciones de notificación, límites OkHttp, y verificación SHA-256 en scripts/CI.

## Compatibilidad

- Recomendado junto con **`Rp-relay v0.15.0`** y **`Rp-plugin v0.12.0`** (ninguno se publica en npm; ambos disponibles en GitHub Releases / GHCR).
- **Android**: APK firmado `rp-v0.16.0-direct.apk` (`minSdk = 29`, `targetSdk = 36`).

## Verificación

- Suite completa KMP + Android (`:protocol:test`, `:data-core:jvmTest`, `:relay-client:compileCommonMainKotlinMetadata`, `:relay-client:jvmTest`, `:shared-ui:ktlintCheck`, `:shared-ui:jvmTest`, `:app:testDirectDebugUnitTest`, `:app:lintDirectDebug`) y validación en dispositivo real (**Samsung S25 Ultra / One UI 9**).
