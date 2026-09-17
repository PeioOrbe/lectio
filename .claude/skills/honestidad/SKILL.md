---
description: Revisa todas las cadenas de la app contra la lista de afirmaciones prohibidas de docs/00 §4. Úsala antes de cerrar cada fase.
allowed-tools: Bash(./gradlew *) Bash(grep *)
---

## Cadenas actuales

!`find . -name "strings*.xml" -not -path "*/build/*" | head -20`

## Instrucciones

1. Lee `docs/00` §4 (la lista de frases prohibidas).
2. Revisa todas las cadenas ES y EN y busca:
   - afirmaciones de que el entrenamiento amplía el campo visual
   - cifras de WPM presentadas como alcanzables
   - "científicamente demostrado", "garantiza", "comprobado"
   - afirmaciones de Campayo sin su etiqueta
   - "lectura fotográfica" sin explicación
   - promesas de que RSVP u ORP mejoran la lectura
3. Comprueba que `ForbiddenClaimsTest` las cubre todas, y que cada clave de su
   lista `allowed` tiene motivo escrito y `tools:ignore="ForbiddenClaim"` en el XML.
4. Informe: cadena, fichero, por qué incumple, alternativa propuesta.

Ojo con lo contrario: los avisos que **niegan** una afirmación prohibida son
obligatorios (`docs/07` §4, «No amplían tu campo visual»). No los quites.

Este proyecto se define por no prometer lo que no puede demostrar. Sé estricto.
