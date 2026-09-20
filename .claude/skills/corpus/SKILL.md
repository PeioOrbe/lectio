---
description: Valida ítems del corpus de comprensión contra los tres filtros de calidad de docs/06 §2.3, o ayuda a redactar ítems nuevos.
arguments: [fichero]
---

Valida `$fichero` contra `docs/06`.

**Lo mecánico lo hace la herramienta, no tú.** Ejecútala antes de leer nada:

```bash
./gradlew validateCorpus -Pcorpus=$fichero
./gradlew validateCorpus -Pcorpus=$fichero -Popts="--evidencia"
```

Comprueba el esquema entero de `docs/06` §2.2, la codificación, los identificadores, la composición
del conjunto, los offsets y el paralelismo entre variantes, e imprime las medidas de cada ítem. El
catálogo de sus veinte reglas, con qué da error y qué avisa, está en `docs/06` §2.3. **No repitas
aquí el esquema ni los umbrales**: viven en el documento y en `Thresholds.kt`, y una tercera copia
se queda atrás.

**Tu parte es la que la máquina no puede hacer**, que son los tres filtros de `docs/06` §2.3:

1. ¿Se puede responder sin leer el texto, solo con cultura general? → descartar.
2. ¿Se puede acertar por la forma? Correcta más larga o más corta que las demás, distractores
   absurdos, "todas las anteriores", dobles negaciones.
3. ¿Los distractores son del mismo tipo semántico que la correcta?

El filtro 1 es el que de verdad importa y el que no se automatiza: la pregunta no es una propiedad
del ítem, sino de **este** lector, N = 1. Para hacerlo hay hoja de tapado, que baraja las opciones y
esconde el texto:

```bash
./gradlew validateCorpus -Pcorpus=$fichero -Popts="--hoja-tapado --semilla 7"
./gradlew validateCorpus -Pcorpus=$fichero -Popts="--hoja-tapado --semilla 7 --claves"
```

Mira también que el tipo declarado sea el que es, que la `RETENTION` pregunte por el primer tercio y
que la trampa diga algo que de verdad no está en el texto.

Da un informe por ítem: ✅ / ⚠️ con el motivo / ❌ con el motivo.
**No arregles los ítems tú: dime qué falla y decido yo.** La calidad A exige revisión humana; un ítem
que arregles tú sigue siendo calidad B (`docs/06` §2.4). Y no escribas `reviewedBy`, `reviewedAt` ni
`textSha256`: esa firma es la de la persona que revisó, y es lo único que sostiene la etiqueta.
