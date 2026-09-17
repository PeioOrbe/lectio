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
- **Dentro del lector**: sin animaciones, sin recomposición por fotograma,
  el texto se dibuja sobre un `TextLayoutResult` cacheado.
- Toda cadena visible pasa por la lista de `docs/00` §4 antes de escribirse.
