---
description: Valida ítems del corpus de comprensión contra los tres filtros de calidad de docs/06 §2.3, o ayuda a redactar ítems nuevos.
arguments: [fichero]
---

Valida `$fichero` contra `docs/06`:

**Estructura** — esquema JSON del §2.2, `sourceCharStart`/`End` apuntando a
texto real, `answerableWithoutText` presente en todos.

**Los tres filtros del §2.3**
1. ¿Se puede responder sin leer el texto, solo con cultura general? → descartar.
2. ¿Se puede acertar por la forma? Correcta más larga que las demás,
   distractores absurdos, "todas las anteriores", dobles negaciones.
3. ¿Los distractores son del mismo tipo semántico que la correcta?

**Además:** distribución de tipos según el §6, una pregunta trampa por conjunto,
y variantes A/B/C de dificultad equiparable, con el reparto de §7 (A inmediata,
C partida entre las pruebas diferidas, B reservada para volver a medir).

Da un informe por ítem: ✅ / ⚠️ con el motivo / ❌ con el motivo.
**No arregles los ítems tú: dime qué falla y decido yo.** La calidad A exige
revisión humana; un ítem que arregles tú sigue siendo calidad B.
