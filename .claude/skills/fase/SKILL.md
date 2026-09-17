---
description: Arranca una fase del plan de implementación de docs/08 §8. Lee el alcance, crea la rama y prepara la lista de tareas.
arguments: [numero]
allowed-tools: Bash(git checkout *) Bash(git branch *) Bash(git status *)
disable-model-invocation: true
---

## Estado actual

!`git branch --show-current`
!`git log --oneline -5`

## Instrucciones

1. Lee la fase $numero en `docs/08` §8 y sus criterios de aceptación.
2. Lee los documentos que esa fase implementa (la tabla de `docs/00` §5 dice cuáles).
3. Comprueba en `docs/10` si alguna decisión que esa fase necesita sigue sin
   responder. Si es 🔴 o 🟠, o su recomendación es compuesta o no existe,
   **pregúntamela antes de escribir código**. Si no, aplica la recomendación
   `→` y dímelo en la lista de tareas (`docs/10` §180c).
4. Crea la rama `fase-$numero-<nombre-corto>`.
5. Propón la lista de tareas y **espera mi visto bueno antes de empezar**.
6. Actualiza el apartado "Estado" de `CLAUDE.md`.
