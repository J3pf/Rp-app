# Release Notes — Rp-app v0.14.1

## Qué es esta versión

`v0.14.1` corrige un bug de foco del teclado (IME) en Android al tocar el composer adaptativo del chat introducido en `v0.14.0`.

## Correcciones

- **Teclado y foco estables en `ChatComposer`**: se reemplazó el reparenting con `movableContentOf` entre el modo compacto de 1 fila y el expandido de 2 filas por `AdaptiveComposerLayout` con slots fijos. Ahora `BasicTextField` nunca cambia de contenedor padre al enfocarse, evitando que Android cierre el teclado (`HIDE_SOFT_INPUT_BY_INSETS_API`) al tocar el campo para escribir.
- **Pruebas de geometría del composer**: añadidos tests unitarios de `computeAdaptiveComposerGeometry` en `:shared-ui:jvmTest` cubriendo disposición de 1 fila, 2 filas y anchos estrechos sin restricciones negativas.

## Compatibilidad

- Recomendado junto con **`Rp-plugin v0.10.1`** y **`Rp-relay v0.13.0`**.
- **Android**: APK firmado `rp-v0.14.1-direct.apk`.

## Verificación

- `:shared-ui:ktlintCheck`, `:shared-ui:jvmTest`, `:shared-ui:compileCommonMainKotlinMetadata`, `:app:testDirectDebugUnitTest` y prueba directa en dispositivo físico Android (S25 Ultra).
