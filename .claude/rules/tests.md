---
paths:
  - "**/*Test.kt"
  - "**/*Properties.kt"
---

# Reglas de tests

- Los invariantes van como tests de propiedad con `kotest-property`
  (`checkAll`, `forAll`), no como tres ejemplos. Los de partida están en
  `docs/08` §6.2.
- Los casos concretos de la especificación (sílabas del español, ajuste
  psicométrico, presupuesto de timing) van como filas con su valor esperado.
- Generadores (`Arb`) realistas: español con tildes, ñ, `¿`, `¡`, comillas
  latinas, raya de diálogo, números con coma decimal y palabras de 1 a 25 caracteres.
- Todo test de `engine/` y `domain/` corre en JVM y en menos de un segundo.
  Si necesita emulador, está en el módulo equivocado.
- Nada de aleatoriedad sin semilla fija: un test que falla una vez de cada
  cien no se puede depurar.
- Un test que se ajusta al código en lugar de a `docs/` no prueba nada. Si el
  código y la especificación discrepan, se dice; no se cambia el valor esperado.
