---
paths:
  - "engine/**/*.kt"
  - "domain/**/*.kt"
---

# Reglas de los módulos de motor

- Kotlin puro. Cero dependencias de Android, cero de Room, cero de Compose.
- Cero asignaciones en bucles que corren por fotograma: `IntArray`/`LongArray`
  precalculados, no `List<Pair<…>>` ni `substring` por ítem.
- Toda función pública lleva test. Los invariantes van como test de propiedad
  con `kotest-property`, no como tres ejemplos.
- Los parámetros configurables van en una `data class` de configuración, nunca
  como constantes sueltas: tienen que poder guardarse en `SessionConfigSnapshot`.
- Nada de aleatoriedad sin semilla. Todo lo que sortea recibe un `Random(seed)`
  y la semilla se guarda.
