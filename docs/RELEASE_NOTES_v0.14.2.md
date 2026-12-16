# Release Notes — Rp-app v0.14.2

## Qué es esta versión

`v0.14.2` pule las micro-interacciones de voz y estado en **Dark Precision**: animación reactiva real al dictar por voz, feedback claro ante errores de micrófono, barra de manos libres y pulso de `"Trabajando…"` alineados al sistema visual, y resplandor esmeralda respirando en cards terminadas.

## Novedades

- **Waveform reactivo real al dictar por voz**: `AndroidVoiceInputHost` conecta `SpeechRecognizer.onRmsChanged(rmsdB)` a `VoiceInputHost.amplitude` (`0f..1f`) para animar 7 barras de espectro en vivo dentro del composer (`VoiceRecordingStrip`), iluminar el borde con tu voz y sumar un halo pulsante en el botón de detener.
- **Errores de voz visibles**: permisos de micrófono denegados, falta de conexión, micrófono ocupado o ausencia de recognizer ahora muestran un aviso claro en snackbar en lugar de apagar la grabación en silencio.
- **Manos libres, `Hablando…` y `"Trabajando…"` en Dark Precision**: `HandsFreeControlBar` adopta superficie obsidian y chips pill Dark Precision con una mini-onda animada (`SpeakingWaveBars`) tanto en la barra como en `ChatTopBar` mientras el asistente habla; el indicador `"Pensando…"` / `"Ejecutando…"` del chat reemplaza el spinner genérico por una cápsula con pulso de 3 barras en `JetBrains Mono`.
- **Cards `DONE` con respiración esmeralda (5 horas)**: las cards recién terminadas reemplazan la órbita giratoria por un resplandor esmeralda sereno que respira suavemente durante 5 horas antes de quedar en borde estático, reservando el giro 360° exclusivamente para agentes activos.

## Compatibilidad

- Recomendado junto con **`Rp-plugin v0.10.1`** y **`Rp-relay v0.13.0`**.
- **Android**: APK firmado `rp-v0.14.2-direct.apk`.

## Verificación

- Suite completa KMP + Android (`:protocol:test`, `:data-core:jvmTest`, `:relay-client:jvmTest`, `:shared-ui:ktlintCheck`, `:shared-ui:jvmTest`, `:shared-ui:compileCommonMainKotlinMetadata`, `:app:lintDirectDebug`, `:app:testDirectDebugUnitTest`).
