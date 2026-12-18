# Release Notes — Rp-app v0.15.0

## Qué es esta versión

`v0.15.0` trae la integración profunda con **Gentle Shell v0.1.37** (`/gentle-ui:event`, diagramas Canvas, HTML sandboxed, sesiones hibernadas y Private Bots, `GentleControlSheet` ampliado, `ModelPickerSheet` y bandeja editable de cola), telemetría tipada de **`piquota v0.17`**, visor de archivos con zoom persistente e imágenes `file://`, grupos colapsables por proyecto y optimización de rendimiento en galería 2×2.

## Novedades

### Integración Gentle Shell v0.1.37
- **`/gentle-ui:event`, Review por hunk, Diagramas Canvas y HTML sandboxed**: `GentleUiCard` envía eventos estructurados `/gentle-ui:event` (desbloqueando revisiones `wait: true`, checklists `Run`/`Stop`, kanban `dispatch` y formularios), renderiza `diagram`/`sequence`/`erd`/`state` en Compose `Canvas` y muestra `html` en un Android `WebView` con CSP estricto (sin JS ni red, con pinch-to-zoom en vista expandida).
- **Sesiones hibernadas y Private Bots (`GentleServerSheet`)**: despierta, hiberna o cierra sesiones de `gentle-shell-server` con acceso directo `"Abrir chat"`, y gestiona bots privados, asignaciones, respuestas y agendas diarias.
- **Control Gentle ampliado (`GentleControlSheet`)**: incorpora Jobs en segundo plano (logs scrolleables + cancelación), Cambios de sesión con diffs `+`/`-`/`@@` coloreados, hilo de subagentes, política 2-step de background subagents y estado de actualización (controlado por `desktopRpcAvailable` y autenticación biométrica fail-closed).
- **Bandeja editable de mensajes en cola**: edita mensajes encolados sin frenar el turno actual o usa **"Enviar ahora"** para abortar y despachar al instante.
- **Selector de modelos (`ModelPickerSheet`) y `"Continuar última sesión"`**: cambia de modelo desde `ChatTopBar` (incluso en el turno 0) o Herramientas con búsqueda, agrupación por proveedor, badges de razonamiento y precios por 1M; y retoma sesiones con el switch `continueLast` (`--continue`) en Nuevo agente.

### Productividad, Cuotas `piquota v0.17` y Rendimiento
- **Grupos colapsables por proyecto**: alterna y persiste agrupación por proyecto (`agents_group_by_project`) en la lista de agentes con badges agregados de estado y soporte para worktrees `.rp-worktrees/`.
- **Visor de archivos y multimedia `file://`**: zoom persistente `A-`/`A+` (`fileViewerFontScale`) en `FileViewerSheet` / `FileBrowserSheet` y previsualización fullscreen de imágenes raster enlazadas por `file://`.
- **Telemetría tipada `piquota v0.17`**: sparklines, velocidad de consumo (`burnPctPerHour`), ritmo/pace, gasto, `resetCredits` y recomendación de lanzador en Nuevo agente.
- **Fluidez en Galería 2×2**: difiere la lectura del reloj de animación de `AgentGalleryTile` a fase de dibujo (`onDrawWithContent`) eliminando recomposiciones por tick.
- **Prompts persistentes**: conserva los `PromptCard` abiertos al reproducir historial.

## Compatibilidad

- Recomendado junto con **`Rp-relay v0.14.0`** y **`Rp-plugin v0.11.0`** (ninguno se publica en npm; ambos disponibles en GitHub Releases / GHCR).
- **Android**: APK firmado `rp-v0.15.0-direct.apk` (`minSdk = 29`, `targetSdk = 36`).

## Verificación

- Suite KMP + Android (`:protocol:test`, `:data-core:jvmTest`, `:relay-client:compileCommonMainKotlinMetadata`, `:relay-client:jvmTest`, `:shared-ui:ktlintCheck`, `:shared-ui:jvmTest`, `:app:testDirectDebugUnitTest`, `:app:lintDirectDebug`) + auditoría independiente de seguridad y contratos (`PASS`).
