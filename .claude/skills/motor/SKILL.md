---
description: Crea un módulo de motor nuevo en engine/ con su configuración, su implementación y sus tests de propiedad. Úsala al implementar cualquier algoritmo de docs/04.
arguments: [nombre]
---

Crea el módulo `engine/$nombre` siguiendo `docs/02` §3 y el algoritmo
correspondiente de `docs/04`.

Obligatorio:
- `build.gradle.kts` con el convention plugin `lectio.jvm.engine`
  (**sin dependencias de Android**).
- Una `data class` de configuración con todos los parámetros ajustables y
  valores por defecto tomados de `docs/04`. Nada de constantes sueltas.
- La implementación, con los nombres exactos de `docs/04`.
- `src/test/kotlin/…Properties.kt` con los invariantes del algoritmo como
  tests de propiedad de kotest, no como ejemplos sueltos.
- Si `docs/04` da casos concretos (las sílabas del español, el ajuste
  psicométrico), cada uno va como caso de test con su valor esperado.

Al terminar: ejecuta `./gradlew :engine:$nombre:test` y enséñame el resultado.
