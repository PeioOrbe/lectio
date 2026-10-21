---
paths:
  - "feature/**/*.kt"
  - "core/ui/**/*.kt"
  - "core/designsystem/**/*.kt"
---

# Reglas de UI

- `Screen` sin estado (recibe `UiState` y `(Intent) -> Unit`), `Route` conecta
  el ViewModel. El `Screen` debe poder previsualizarse sin DI.
- Estado en `StateFlow<UiState>`; `mutableIntStateOf` donde sea un entero.
- Cadenas siempre en `strings.xml`, nunca literales. ES y EN a la vez.
- **Dentro del lector de entrenamiento** (RSVP, modos 1 y 5, ejercicios): sin
  animaciones, sin recomposición por fotograma, el texto se dibuja sobre un
  `TextLayoutResult` cacheado.
- **El lector cómodo** (`:feature:bookreader`) sí puede animar el paso de
  página (G613); se apaga en «Aa» y la sesión congela el ajuste
  (`pageTurnAnimated`, G588). Una animación de Compose no temporiza la
  presentación: la regla 4 no la toca. Lo demás sigue igual: nada de
  `delay()` —la guarda de la regla 4 vigila también este módulo—, sin
  recomposición por fotograma (la animación se lee al dibujar, no al
  componer) y el texto se dibuja sobre el `TextLayoutResult` con que se
  paginó (G602).
- Toda cadena visible pasa por la lista de `docs/00` §4 antes de escribirse.
