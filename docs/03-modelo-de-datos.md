# 03 — Modelo de datos y almacenamiento local

> Principio rector: **el esquema tiene que permitir responder, dos años después, a "¿cómo estaba configurada exactamente aquella sesión?"**. Por eso cada sesión guarda una copia congelada de su configuración, no una referencia a los ajustes actuales.

---

## 1. Mapa de entidades

```
UserProfile 1─────* Session *─────1 TextSegment *─────1 Text
                      │
                      ├──* SessionStep                           (un paso del plan, con su texto y su trozo, v7)
                      ├──* SessionBlock ──* BlockSegment         (un fragmento de un paso; un segmento por velocidad, G1)
                      │        │
                      │        ├──* InteractionEvent             (pausas, retrocesos, cambios de WPM)
                      │        └──* PresentationSample           (muestreo de timing, en timing.db)
                      │
                      ├──1 FatigueReport
                      ├──* Answer *───1 Question *───1 QuestionSet ───1 TextSegment
                      ├──* RetentionProbe
                      ├──0..1 ExperimentSlot *───1 ExperimentRun (la plaza que cumple la sesión, v10; §2.9)
                      └──* TransferTest                          (una prueba de transferencia de un paso, v10)

AdaptiveState   (una fila por bucket: perfil × familia de modo × familia de género, G96)
AdaptiveUpdate  (un ajuste del controlador por sesión y bucket: la serie de la sostenible)
DrillResult ──* DrillTrial   (ejercicios independientes del texto, v7: de un paso o de la práctica libre)
LevelProgress   (una fila por nivel)
TextSummary     (una unidad de un texto —trozo, capítulo o libro— en la cola del modelo del PC, y lo que dejó; v11, §2.11)
BookQuiz ──* BookQuizItem   (el cuestionario del libro, o de un capítulo desde la v12: por texto y fuera de toda sesión; §2.11)
Bookmark  *───1 Text        (un marcador del lector cómodo, v12; §2.1)
Highlight *───1 Text        (un subrayado, con su color y su nota, v12; §2.1)
GazeSample      (fase 10, opcional, tabla aparte y volumen alto)
```

El esquema v1 (fase 1) tiene dos bases. `lectio.db` guarda `text`, `session`, `session_block`, `block_segment` e `interaction_event`; `timing.db`, solo `presentation_sample` (§2.4, §5.1). Las demás tablas llegan con su fase. Hasta la fase 5 no hay `user_profile`: `profileId` vale `"local"` (G7, fase 1).

El esquema **v2** (fase 2) añade a `lectio.db` la columna `text.removedAt`, que es el borrado lógico de la biblioteca, y la tabla `text_segment`, con los capítulos y los trozos de entrenamiento de cada texto. El salto va con `MIGRATION_1_2` (§4). `timing.db` sigue en la v1.

El esquema **v3** (fase 2, tras la auditoría del modelo de datos del 20-09-2026) añade a `text` la **procedencia de la importación** —qué limpiadores se apagaron, cuántas uniones se aplicaron, se confirmaron y se rechazaron, si pasó por el editor, con qué versión de la cadena, qué páginas se eligieron, con qué fórmulas se midieron la calidad y la dificultad, y qué género propuso la heurística—, a `text_segment` la columna `charCount`, y un índice a `session.segmentId`. El salto va con `MIGRATION_2_3` (§4). El motivo es que el fichero original no se copia (doc. 10 §28a): sin estas columnas, dos años después no se podría decir por qué un texto quedó como quedó, y el principio rector de este documento se cumpliría para la sesión pero no para el texto que leyó.

El esquema **v4** (fase 3) añade a `lectio.db` las tres tablas de la comprensión —`question_set`, `question` y `answer` (§2.5)— y tres columnas a `session`: `difficultyFormulaId` (§2.3) y las dos del snapshot que hacen recalculable la corrección por azar, `cfg_questionsPerBlock` y `cfg_optionCount`. El salto va con `MIGRATION_3_4`. El esquema **v5** (fase 3) añade `text.reservedFor` (§2.1, doc. 06 §2.2), con `MIGRATION_4_5`, para que una sesión de entrenamiento no gaste las preguntas de un texto que la línea base necesita virgen. `retention_probe` (§2.5) espera a la fase 7.

El esquema **v6** (fase 5) añade a `lectio.db` el adaptativo: `session.role` (§2.3) y cinco tablas —`fatigue_report` (§2.6), `adaptive_state` y `adaptive_update` (§2.7), `level_progress` y `user_profile` (§2.8)—, con `migration5To6(clock)`. Es la primera migración que escribe **filas**: los nueve niveles y el perfil `"local"` con sus totales calculados de las sesiones que ya había, y por eso recibe un reloj. `timing.db` sigue en la v1.

El esquema **v7** (fase 6) hace que **toda sesión tenga pasos**: la tabla `session_step`, un paso del plan con su texto, su trozo, su configuración congelada y su resultado (§2.4); `session.planKind`, qué clase de sesión es (§2.3); `session_block.stepIndex`, que hace de cada bloque un **fragmento** de su paso; `answer.stepIndex` y `answer.answeredAt` (§2.5); y los ejercicios, `drill_result` y `drill_trial` (§2.8). El salto va con `MIGRATION_6_7`, que escribe el paso 0 de cada sesión copiándolo de ella (§4).

Así queda `lectio.db` en la v7, con las tablas que ya existen:

| Tabla | Filas por | Novedades |
|---|---|---|
| `text` | un texto de la biblioteca | `removedAt` (v2) y las once columnas de procedencia (v3) |
| `text_segment` | un capítulo o un trozo de un texto | tabla nueva (v2); `charCount` (v3) |
| `session` | una sesión: una lectura, una completa, una corta, la línea base | `segmentId` se rellena; índice sobre él (v3); `planKind` (v7) |
| `session_step` | un paso del plan de una sesión | tabla nueva (v7): nace con el paso 0 de cada sesión |
| `session_block` | un fragmento de un paso: lo leído entre dos puntos de guardado | `stepIndex` (v7) |
| `block_segment` | un tramo de un fragmento a WPM constante | — |
| `interaction_event` | una pausa, un retroceso, un cambio de WPM | — |
| `question_set` | un conjunto de preguntas sobre un trozo | tabla nueva (v4, fase 3) |
| `question` | una pregunta de un conjunto | tabla nueva (v4) |
| `answer` | una respuesta de una sesión | tabla nueva (v4); `stepIndex` y `answeredAt` (v7) |
| `fatigue_report` | lo que el lector dijo al terminar una sesión | tabla nueva (v6, fase 5) |
| `adaptive_state` | el estado del controlador en un bucket | tabla nueva (v6) |
| `adaptive_update` | un ajuste del controlador, por sesión y bucket | tabla nueva (v6) |
| `level_progress` | un nivel de los nueve | tabla nueva (v6), nace con sus nueve filas |
| `user_profile` | el perfil | tabla nueva (v6), nace con la fila `local` |
| `drill_result` | una pasada de un ejercicio | tabla nueva (v7, fase 6) |
| `drill_trial` | un ensayo de una pasada | tabla nueva (v7) |

`timing.db` sigue en la v1: ni la ingesta, ni la comprensión, ni el adaptativo, ni los ejercicios la tocan.

Los esquemas **v8** y **v9** (fase 7) estrenan `retention_probe` (§2.5) y `device_discontinuity`, la marca de cambio de dispositivo (§5.1); la **v10** (fase 8), las tres tablas de los experimentos (§2.9). Las cinco nacen vacías y ninguna de las tres migraciones toca una tabla anterior (§4).

El esquema **v11** (fase 9) es el de **leer un libro de corrido y responder sus preguntas**, y es **una sola migración para las tres áreas de la fase** (`MIGRATION_10_11`, §4): una base, una versión. Tres columnas en tablas que ya había —`text.pageMap`, el mapa de páginas de un PDF (§2.1), y `continuedToEnd` y `sittingId`, la continuación que termina su trozo y la tanda de lectura de corrido, en `session` y en su espejo `session_step` (§2.3, §2.4)— y tres tablas que nacen vacías: `text_summary`, la cola del modelo del PC y su resultado, y `book_quiz` y `book_quiz_item`, el cuestionario del libro (§2.11).

Lo que añaden a `lectio.db` de la v8 a la v11, sobre la tabla de la v7:

| Tabla | Filas por | Novedades |
|---|---|---|
| `text` | un texto de la biblioteca | `pageMap` (v11, fase 9) |
| `session` | una sesión | `continuedToEnd` y `sittingId` (v11) |
| `session_step` | un paso del plan de una sesión | `continuedToEnd` y `sittingId` (v11); en el paso 0 de una sesión de un texto, espejo de la sesión |
| `retention_probe` | una sonda de retención diferida (24 h o 7 días) | tabla nueva (v8, fase 7) |
| `device_discontinuity` | un cambio de dispositivo registrado al restaurar | tabla nueva (v9, fase 7) |
| `experiment_run` | un experimento preregistrado | tabla nueva (v10, fase 8) |
| `experiment_slot` | una plaza del reparto de un experimento | tabla nueva (v10) |
| `transfer_test` | una prueba de transferencia de lectura | tabla nueva (v10) |
| `text_summary` | una unidad de un texto —trozo, capítulo o libro— en la cola del modelo del PC | tabla nueva (v11, fase 9) |
| `book_quiz` | un cuestionario del libro | tabla nueva (v11) |
| `book_quiz_item` | una pregunta de un cuestionario del libro, tal como se enseñó, con su respuesta | tabla nueva (v11) |

`timing.db` sigue en la v1 también en la v11.

El esquema **v12** (fase 11) es el del **lector cómodo**: leer un libro propio en páginas, a gusto y fuera de la medida (§2.3), con sus marcas. Otra vez **una sola migración para toda la fase** (`MIGRATION_11_12`, §4). Columnas nuevas en tablas que ya había —la serie de un libro, `text.series` y `text.seriesIndex` (§2.1); el alcance del cuestionario, `book_quiz.scope` y `book_quiz.chapterSegmentId`, que puede ser de un capítulo (§2.11); y cuatro campos más de la configuración congelada, el interlineado, el justificado, los guiones y la animación del paso de página, en `session` y en `session_step` (§2.3)— y dos tablas que nacen vacías: `bookmark` y `highlight`, los marcadores y los subrayados (§2.1). Los **estilos** de un texto y su **portada** no van a la base: son ficheros junto al cuerpo (§2.1).

Lo que añade la v12 a `lectio.db`:

| Tabla | Filas por | Novedades |
|---|---|---|
| `text` | un texto de la biblioteca | `series` y `seriesIndex` (v12, fase 11) |
| `session` | una sesión | `cfg_lineHeightEm`, `cfg_justified`, `cfg_hyphenated` y `cfg_pageTurnAnimated` (v12); el modo `COMFORT`, por su nombre y sin columna nueva |
| `session_step` | un paso del plan de una sesión | los mismos cuatro `cfg_*` (v12) |
| `book_quiz` | un cuestionario del libro o de un capítulo | `scope` y `chapterSegmentId` (v12) |
| `bookmark` | un marcador de un texto | tabla nueva (v12, fase 11) |
| `highlight` | un subrayado de un texto, con su color y su nota | tabla nueva (v12) |

`timing.db` sigue en la v1 también en la v12: el lector cómodo no guarda muestras de timing.

El esquema **v13** añade un solo campo a la configuración congelada (§2.3): si el lector cómodo **desplazó el texto** en vez de pasar página, `cfg_continuousScroll`, en `session` y en `session_step`, con `MIGRATION_12_13` (§4). Llega nulo a las filas de antes, «no se registró». Ninguna tabla nueva, y `timing.db` sigue en la v1.

---

## 2. Entidades

### 2.1 Texto y biblioteca

```kotlin
@Entity(
    tableName = "text",
    indices = [Index("contentHash", unique = true), Index("genre"), Index("difficultyScore")],
)
data class TextEntity(
    @PrimaryKey val id: String,             // UUID
    val title: String,
    val author: String?,
    val source: TextSource,                 // PASTED, TXT, MARKDOWN, PDF, EPUB, CURATED
    val originalUri: String?,               // solo referencia; el archivo no se copia salvo petición
    val contentPath: String,                // ruta relativa a filesDir del texto ya limpio: "texts/{id}.txt"
    val contentHash: String,                // SHA-256 del texto limpio → deduplicación y caché de preguntas
    val language: String,                   // "es", "en"
    val genre: TextGenre,                   // ver §2.2
    val genreAssignedBy: AssignedBy,        // USER, HEURISTIC, CURATED
    val wordCount: Int,
    val charCount: Int,
    val syllableCount: Int,
    val sentenceCount: Int,
    val paragraphCount: Int,
    val inflesz: Double?,                   // índice Szigriszt-Pazos, sin contar las cifras (G14, fase 1)
    val fernandezHuerta: Double?,
    val meanWordLength: Double,
    val meanSentenceLength: Double,
    val rareWordRatio: Double?,             // proporción fuera de las 5.000 más frecuentes; null sin léxico
    val lexiconId: String,                  // con qué lista se midió: "FREQUENCYWORDS_ES_2018@5000" o "NONE"
    val difficultyScore: Double,            // 0..1 compuesto — ver doc. 04 §5
    val ocrUsed: Boolean,                   // texto obtenido por OCR: calidad reducida — doc. 05 §2.1
    val extractionQuality: Double,          // 0..1, ver doc. 05 §7; 1 en un texto pegado
    val importedAt: Instant,
    val lastOpenedAt: Instant?,
    val isCurated: Boolean,                 // texto del corpus incluido: no se borra
    val removedAt: Instant?,                // null = está en la biblioteca; cuándo salió (fase 2)

    // --- procedencia de la importación (v3); centinelas para las filas de la v2 (§4) ---
    val cleanersDisabled: String,           // ids de CleanerIds separados por coma; "" = ninguno
    val hyphenJoinsApplied: Int,            // uniones de guion que quedaron en el texto (doc. 05 §3.4)
    val hyphenJoinsConfirmed: Int,          // de esas, las que el usuario confirmó a mano
    val hyphenJoinsRejected: Int,           // las que rechazó
    val manuallyEdited: Boolean,            // pasó por el editor de texto plano (doc. 05 §4)
    val pipelineVersion: String,            // "INGEST_1", "PASTED_1"; "UNKNOWN" en la v2
    val sourcePages: String?,               // páginas elegidas, PageRanges.format; null = el documento entero
    val sourcePageCount: Int?,              // páginas del original; null = no vino de un fichero
    val qualityFormulaId: String,           // "QUALITY_1" (doc. 05 §7)
    val difficultyFormulaId: String,        // "DIFFICULTY_1" (doc. 04 §5.3)
    val genreSuggested: TextGenre?,         // lo que propuso la heurística; null = no hubo propuesta

    // --- páginas (v11, fase 9) ---
    val pageMap: String?,                   // "pm1:página,palabra;…" en un PDF importado desde la v11;
                                            // "UNKNOWN" en un PDF anterior; null = sin páginas. Ver abajo

    // --- serie (v12, fase 11) ---
    val series: String?,                    // la serie que declara el EPUB; null = sin serie conocida (G592)
    val seriesIndex: Double?,               // el número dentro de la serie (1, 2, 2,5…); null sin serie o si no lo dice
)
```

**Por qué el texto va a un fichero y no a la base de datos.** Un capítulo de 60.000 palabras son ~350 KB. Meterlo en SQLite hace que cada consulta a la biblioteca arrastre BLOBs y que el `.db` crezca hasta hacer lentas las migraciones. Room guarda metadatos; `filesDir/texts/{id}.txt` guarda el contenido.

**Los ficheros de un texto (fase 2; fase 11).** Un texto son hasta cinco ficheros junto a su fila:

| Fichero | Qué lleva |
|---|---|
| `filesDir/texts/{id}.txt` | el cuerpo limpio y compuesto, que es lo que se lee (doc. 05 §1.4) |
| `filesDir/texts/{id}.notes.txt` | las notas al pie que la ingesta apartó (doc. 10 §63b), una por línea |
| `filesDir/texts/{id}.bibliography.txt` | la bibliografía apartada (doc. 10 §64b), una entrada por línea |
| `filesDir/texts/{id}.styles` | los estilos del cuerpo (fase 11, G591): la cursiva, la negrita, las citas, los cambios de escena y los títulos de todos los niveles, con offsets del cuerpo entero (abajo) |
| `filesDir/covers/{contentHash}.jpg` | la portada de un EPUB (fase 11, G593), reducida; **fuera de `texts/`**, porque viaja en el respaldo y el cuerpo no (§5.1) |

Los dos apartados van en UTF-8, una por línea, y solo existen si hay algo que guardar: cada entrada es un párrafo de lo que apartó la cadena, y si alguna trajera un salto se une con un espacio; las vacías no se guardan. Se guardan **todo o nada** con la fila: primero los ficheros, después la fila y sus segmentos en una transacción que no se puede cancelar; si la fila no entra, los ficheros se borran, y si ya existían ficheros con ese id no se escribe nada, para que un id repetido no pise el texto de otro. Al borrar es al revés: primero la fila, y los ficheros solo si la consulta borró algo. `contentHash` es el SHA-256 en hexadecimal del cuerpo compuesto entero, y el de cada segmento, el de su propio rango recortado.

La bibliografía se guarda desde la auditoría del 20-09-2026. Antes se apartaba del cuerpo y se perdía, que era lo único que la ingesta tiraba sin dejar rastro, y un texto importado no se puede volver a extraer del original porque el fichero no se copia. La ficha la enseña en su hoja, como las notas (doc. 05 §6).

**Los estilos y la portada (fase 11, G591 y G593) no siguen esa regla: se escriben después de la fila**, porque los dos se niegan a escribir sin ella (`FileTextAssetRepository`), y cada uno por su cuenta. Si uno falla, el texto ya está en la biblioteca: la importación lo dice («no se pudo guardar todo lo que lo acompaña», `ImportOutcome.assetsFailed`) y volver a importar el mismo fichero lo reintenta. Se escriben **para quedarse**: a un temporal de `noBackupFilesDir/text-asset-writes`, volcado al disco, y después un cambio de nombre atómico; los temporales de más de una hora se borran en la escritura siguiente. Al borrar el texto se borran los dos, como las notas, y solo si la consulta borró la fila. No viven en la base a propósito: una novela trae miles de tramos de cursiva, que en `lectio.db` se comerían el tope de 25 MB del respaldo (§5.1), y unos estilos sin su cuerpo no apuntan a nada, así que se van y vuelven con él.

- **Los estilos** son texto plano (`TextStylesCodec`, `:core:model`): `styles1` en la primera línea y un elemento por línea, primero los tramos —`I`, `B`, `S` o `Q`, con su inicio y su fin— y después los títulos, con su nivel, su offset y su texto. Un cambio de escena es un tramo **vacío** al principio del párrafo que sigue al hueco; una cita cubre **párrafos enteros**. Los escribe toda importación de un documento, también la de un PDF, un TXT o un Markdown, cuyos estilos son hoy, como mucho, sus títulos (doc. 05 §1.4), y un fichero sin tramos ni títulos se escribe igual: así «se buscaron y no hay» no es lo mismo que «no hay fichero». El texto pegado y el curado no tienen fichero. Un texto sin fichero —todos los importados antes de la v12— se pinta en redonda y sin títulos, y un fichero que no se entiende, igual.
- **La portada** solo la trae un EPUB (doc. 05 §2.2). Se guarda reducida: cabe en 240 × 360 px con su proporción, nunca se agranda, va sobre fondo blanco y en JPEG de calidad 80, que baja de 10 en 10 hasta 40 si no cabe en 40 KB; si ni así cabe, o la imagen no se deja leer, no hay portada y la importación sigue (`CoverThumbnails`, cifras 🟦). Va por `contentHash` y no por el identificador del texto porque el reenlace de la restauración cambia el identificador y no el contenido (§5). Una portada vacía o cortada —que no empieza y acaba como un JPEG entero— cuenta como que no está.
- **Reimportar el mismo documento** repone los estilos y la portada que falten o estén rotos, aunque el cuerpo ya estuviera, y no pisa los que se leen bien (`TextImports.reimported`).

**La serie (v12, fase 11).** `series` y `seriesIndex` solo los rellena hoy un EPUB, desde su OPF (doc. 05 §2.2): un PDF, un TXT, un Markdown o un texto pegado los dejan nulos, porque no tienen dónde decirla. Nulo es **«sin serie conocida»**, y en las filas anteriores a la v12 es el hecho y no un centinela: hasta entonces ninguna importación leía series (G592). Un número de serie sin serie se descarta al importar, y uno que no es finito (`NaN`, infinito) se guarda nulo: lo impiden la importación y los traductores de la fila, que son también los del volcado.

**Qué procedencia lleva un EPUB** (fase 11). La de cualquier documento importado, con lo que el formato da: `source = EPUB`; `pipelineVersion = "INGEST_1"`, la misma cadena de nueve limpiadores, en la que los que se guían por coordenadas devuelven el documento tal cual (doc. 05 §1.1); `sourcePages` nulo y `sourcePageCount = 1`, porque un EPUB llega en una sola página (doc. 05 §2.2); `pageMap` nulo, porque no tiene páginas, como un TXT; `ocrUsed` falso; `qualityFormulaId = "QUALITY_1"`; y el `genreSuggested` de la heurística. La serie sale del OPF. El idioma, como en todo lo importado, es el del perfil de lengua de la app y no el `dc:language` del libro.

**La procedencia de la importación (v3).** El fichero original no se copia (doc. 10 §28a), así que lo que decidió cómo quedó un texto no se puede reconstruir después: hay que guardarlo al importar. Cada número que sale de una fórmula va con **el identificador de la fórmula** que lo produjo, igual que `rareWordRatio` va con `lexiconId`, porque las dos fórmulas de la ingesta son 🟦 conjeturas de la app (doc. 01 §2.11) y van a recalibrarse; sin identificador, el histórico mezclaría en una misma columna números de fórmulas distintas y no habría manera de separarlos. Los identificadores viven en `ImportProvenance` (`:core:model`) y cada uno sube cuando cambia lo que produce el código que nombra:

| Columna | Qué guarda | Centinela de la v2 |
|---|---|---|
| `cleanersDisabled` | los limpiadores que el usuario apagó en la revisión, por sus ids de `CleanerIds` separados por coma | `"UNKNOWN"`; `""` es «ninguno apagado», que es otra cosa |
| `hyphenJoinsApplied` | las uniones de palabra cortada que quedaron en el texto: las que el limpiador aplicó solo y las que el usuario confirmó (doc. 05 §3.4) | `-1`; `0` es «la cadena no unió nada» |
| `hyphenJoinsConfirmed` | de esas, las dudosas que el usuario confirmó a mano (doc. 10 §62b) | `-1` |
| `hyphenJoinsRejected` | las que el usuario rechazó | `-1` |
| `manuallyEdited` | si pasó por el editor de texto plano (doc. 05 §4) | no tiene: es un booleano y queda en falso |
| `pipelineVersion` | `"INGEST_1"` la cadena entera, `"PASTED_1"` solo la normalización de caracteres | `"UNKNOWN"` |
| `sourcePages` | las páginas elegidas, en la forma de `PageRanges.format` («1-3,7»); null = el documento entero o un formato sin páginas | no tiene: el null es legítimo |
| `sourcePageCount` | las páginas que declara el original; un TXT o un MD declaran 1; null = no vino de un fichero | no tiene: el null es legítimo |
| `qualityFormulaId` | `"QUALITY_1"` (doc. 05 §7) | `"UNKNOWN"` |
| `difficultyFormulaId` | `"DIFFICULTY_1"` (doc. 04 §5.3) | `"UNKNOWN"` |
| `genreSuggested` | lo que propuso la heurística de género (doc. 10 §71b); null = no hubo propuesta | no tiene: el null es legítimo |

En las cuatro columnas sin centinela propio, quien dice que la fila es de la v2 es `pipelineVersion` en `"UNKNOWN"`: es la que hay que mirar antes de leer cualquiera de las otras. `"UNKNOWN"` y `NONE` no significan lo mismo: el primero es «se importó sin registrar esto», el segundo «no se aplicó ninguna fórmula», como en `lexiconId`.

`hyphenJoinsApplied` es la cifra que dice cuánto tocó la cadena —en un libro de 300 páginas son cientos— y `hyphenJoinsConfirmed`, de cuántas decisiones se hizo cargo el usuario, que suelen ser unas pocas: las uniones de confianza ≥ 0,7 se aplican solas, no generan decisión y cuentan solo en la primera. Con el limpiador de guiones apagado, las tres valen 0, que es lo que se sabe, y de que está apagado informa `cleanersDisabled`, que va con los ids ordenados para que dos importaciones iguales den la misma cadena. De las decisiones del usuario cuentan solo las que caen sobre un corte que el limpiador resolvió en esa última pasada: apagar o encender otro limpiador cambia el documento que le llega y puede dejar una decisión sin cambio al que corresponder, y esa no se aplicó a nada.

**El género propuesto.** `genre` es el que vale y `genreAssignedBy` dice quién lo puso; `genreSuggested` guarda además **lo que propuso la heurística**, se acepte o no. Sirve para dos cosas: la ficha puede decir que el género es adivinado mientras nadie lo confirme, y se puede medir cuánto acierta la heurística contra los géneros que el usuario corrigió, que es la única manera de saber si la conjetura de doc. 05 §6 se sostiene. En un texto pegado y en uno curado no hay propuesta y la columna es nula.

**El mapa de páginas (v11, fase 9).** Leer un libro de corrido pide decir por dónde se va —el capítulo, el porcentaje y, en un PDF, la página del original—, y el lector, la ficha y el inicio lo dicen sin cargar el cuerpo del texto. Para la página hace falta `pageMap`: dónde empieza cada página del original, por **índice de palabra global** —las palabras del tokenizador (`Token.isWord`) sobre el cuerpo entero, contadas desde 0— y no por offset de carácter, porque con el índice de palabra basta con los segmentos para situar una palabra. Lo escribe y lo lee `PageMap` (`:engine:ingest`), con la forma `pm1:página,palabra;…`; la página es la del PDF original, contada desde 0, y **no la numeración impresa** del libro. La columna tiene tres estados, y ninguno es un valor por defecto:

| Valor | Qué dice |
|---|---|
| null | el texto **no tiene páginas**: pegado, TXT, Markdown o curado. Es un hecho, no un «no se sabe» |
| `"UNKNOWN"` | un PDF importado **antes de la v11**: tenía páginas y el mapa no se calculó, y ya no se puede, porque el original no se guarda (doc. 10 §28a). Es el centinela de `MIGRATION_10_11` (§4), escrito **solo en los PDF**: marcar también los pegados diría que tuvieron páginas y se perdieron |
| `"pm1:…"` | el mapa de un PDF importado desde la v11. `"pm1:"` sin entradas es un PDF en el que no se localizó ninguna página, que tampoco es lo mismo que no saberlo |

Lo calcula `ImportDocument` al importar un PDF, y solo entonces: alinea las páginas del documento limpio de la revisión, que conservan su índice, con el cuerpo final, editado o no (`PageAligner`). Solo entran las páginas que el alineador localiza, y una palabra cae en la última página que empieza en ella o antes, así que en las zonas editadas en la revisión la página puede errar en **±1**: una página cuyo comienzo se borró queda dentro de la anterior, y una cuya ancla sobrevive por casualidad a una edición puede correr a la siguiente. Los umbrales del alineador son conjeturas 🟦 (doc. 01 §2.16). **Reimportar no rellena el mapa** de un PDF anterior a la v11: el texto ya existe y no se toca (`TextImports.reimported`). Y el índice de palabra depende del tokenizador: si cambiara cómo cuenta, las páginas de los PDF ya importados se moverían, y el prefijo `pm1` es lo que deja reconocer esos mapas y rehacerlos.

**Palabras raras y léxico (P7, fase 1).** `rareWordRatio` es la proporción de palabras que quedan fuera de las 5.000 formas más frecuentes de la lista en uso, calculada sobre las palabras sin cifras (G20). La lista es FrequencyWords 2018 (subtítulos de OpenSubtitles, CC BY-SA 4.0), recortada a 5.000 formas: `lexiconId = "FREQUENCYWORDS_ES_2018@5000"`. El umbral va en el id porque cambia qué palabras son raras tanto como la lista. Es lengua hablada: entre las 5.000 hay nombres propios del cine y faltan palabras corrientes por escrito. Sin lista, `lexiconId = "NONE"` y `rareWordRatio` es nulo: no se sabe, que no es lo mismo que 0. Entonces `difficultyScore` omite ese término y renormaliza los otros pesos (doc. 04 §5.3). Los textos anteriores a P7 guardan `"NONE"`. Como la dificultad depende del léxico, la sesión congela la del texto al empezar (§2.3).

**Texto pegado (G6, fase 1).** Es la única entrada de la fase 1. Se normaliza lo mínimo (NFC, ligaduras, espacios sin ruptura, caracteres de control y saltos de línea, doc. 05 §3.1), se mide con `:engine:difficulty` y se guarda con `source = PASTED`, `genreAssignedBy = USER` y el género que el usuario elige al pegar. `extractionQuality` vale 1 (no se extrajo de ningún formato), `ocrUsed` es falso y `originalUri` nulo. Sin título, se toman los 60 primeros caracteres de la primera línea. Pegar dos veces el mismo contenido no duplica el texto: se reconoce por `contentHash`.

Desde la **fase 2** el texto pegado se normaliza línea a línea con el mismo normalizador de caracteres de la ingesta (doc. 05 §3.1), partiendo por los mismos separadores, que incluyen el NEL (U+0085) y los de línea y párrafo de Unicode (U+2028, U+2029). Su procedencia dice lo que le pasó y lo que no: `pipelineVersion = "PASTED_1"`, ningún limpiador apagado (`""`) porque no hay cadena que apagar, las tres cuentas de uniones a 0, sin editor, sin páginas, `qualityFormulaId = "NONE"` —no se extrajo de ningún formato y no hay calidad que medir— y `genreSuggested` nulo, porque el género lo elige el usuario al pegar. La dificultad sí se mide, y lleva su `difficultyFormulaId`. Se guarda **troceado**, sin títulos, con el tamaño de trozo de los ajustes, y es también la vía del texto que llega compartido desde otra app (doc. 10 §67b). *Aviso:* un texto pegado en la fase 1 que llevara tabuladores o esos separadores da otro `contentHash` con esta normalización, así que al volver a pegarlo se guardaría como texto nuevo. La v1 no se publicó y se acepta.

**Borrado de textos (fase 2).** Borrado lógico, que es la recomendación que estaba escrita aquí. `TextDao.markRemoved(id, at)` pone `removedAt` y la fila, sus segmentos y sus ficheros se quedan; `restore(id)` lo devuelve a null; `delete(id)` borra la fila, y con ella sus segmentos por `CASCADE`, y quien llama borra los dos ficheros solo si la consulta devolvió 1. Las consultas se protegen solas, y no se fían de quien llama: `markRemoved` y `delete` no tocan un texto curado (`isCurated`), y `delete` no borra un texto con alguna sesión, acabada o no. Así, un texto con sesiones **se quita** y uno sin sesiones **se borra**, que es lo que hace falta porque `session.textId` no es clave ajena y borrar la fila dejaría sesiones apuntando a un texto que ya no existe. Desde la v7 cuenta también un **paso** que nombre el texto (`session_step.textId`) si empezó —tiene `startedAt` o algún fragmento— o si su sesión sigue abierta: una sesión con plan lee varios textos, y borrar el de un paso pendiente rompería el retomar. El de un paso que no empezó de una sesión ya cerrada no cuenta: ese paso no se leerá nunca, y como un plan se escribe entero al crear la sesión, contarlo dejaría sin poder borrarse, para siempre, un texto del que no se leyó una palabra (revisión de la tarea B de la fase 6).

La biblioteca (`observeAll`) no enseña los quitados; es la única consulta que filtra `removedAt`. `get` y `findByHash` sí los ven, a propósito: una sesión antigua tiene que poder decir qué leyó, y reimportar el mismo contenido no debe crear un duplicado. Encontrar un texto quitado por su hash no lo devuelve solo a la biblioteca: quien importa llama a `restore`, y el texto vuelve con sus sesiones y sus segmentos. Un género puesto a mano pasa `genreAssignedBy` a `USER`, también en un texto curado (doc. 05 §6: el género es siempre corregible).

```kotlin
@Entity(
    tableName = "text_segment",
    foreignKeys = [ForeignKey(TextEntity::class, ["id"], ["textId"], onDelete = CASCADE)],
    indices = [Index("textId"), Index("textId", "kind", "orderIndex", unique = true)]
)
data class TextSegmentEntity(
    @PrimaryKey val id: String,
    val textId: String,
    val kind: SegmentKind,                  // CHAPTER | CHUNK, guardado por su nombre (fase 2)
    val label: String,                      // "Capítulo 3"; en un trozo, el título de su capítulo
    val orderIndex: Int,                    // orden dentro de su tipo, desde 0
    val charStart: Int,                     // offsets dentro del fichero de texto, [charStart, charEnd)
    val charEnd: Int,
    val contentHash: String,                // SHA-256 del texto del segmento → caché de preguntas (doc. 06 §1)
    val wordCount: Int,                     // palabras del cuerpo, sin el título (doc. 10 §65b)
    val syllableCount: Int,
    val charCount: Int,                     // letras y cifras, como en el texto (v3); -1 en las filas de la v2
    val difficultyScore: Double,            // recalculado por segmento: un libro no es homogéneo
    val genreOverride: TextGenre?,          // un libro puede cambiar de registro entre capítulos
    val hasQuestionSet: Boolean,
)
```

**Capítulos y trozos (fase 2).** Un libro tiene a la vez **capítulos**, que salen de los títulos (doc. 10 §65b), y **trozos de entrenamiento** de 400–600 palabras (§68d). Se solapan, y cada tipo se numera por separado: de ahí el índice único por `(textId, kind, orderIndex)`. Cómo se calculan unos y otros está en doc. 05 §5.2; cada segmento lleva sus propias palabras, sílabas, caracteres y dificultad, medidos sobre sus tokens con el léxico en uso, y su `contentHash` es el del texto que el lector presenta de verdad, es decir el de su rango recortado. `charCount` se añadió en la v3: el trozo es la unidad comparable entre sesiones y le faltaba el denominador de los caracteres por minuto (doc. 04 §7.3), que el texto sí tenía.

La etiqueta es **el título del capítulo tal como venía en el documento** («CAPÍTULO 3»), y en un trozo la de su capítulo; dos títulos seguidos sin palabras entre ellos dan uno solo con las dos etiquetas unidas por « · ». Está vacía en un texto sin títulos y en el capítulo anterior al primero. Este documento decía además «Páginas 12–18» y «Selección», y eso se corrigió el 20-09-2026: los offsets apuntan al cuerpo compuesto, que ya no sabe de qué página salió cada párrafo, y la selección libre llega por el editor sin marca ninguna. Qué se importó del original lo dice `text.sourcePages`, no la etiqueta del segmento.

Una sesión lee un trozo y guarda su id en `segmentId`, que **no es clave ajena**. Por eso los segmentos de un texto no se vuelven a calcular en cuanto una sesión, acabada o no, apunta a uno de ellos: `TextDao.replaceSegments(textId, segments)` los cambia todos, capítulos y trozos, en una transacción, y devuelve false sin tocar nada si alguno se leyó. La comprobación no se fía de quien llama: también la consulta de borrado se niega sola, con una subconsulta sobre `session.segmentId` —y desde la v7 otra sobre `session_step.segmentId`: un trozo que nombra un paso de un plan cuenta como leído si el paso empezó o su sesión sigue abierta, con la misma regla que el borrado del texto—, así que ninguna sesión puede empezar entre la comprobación y el borrado. Si se borraran, esas sesiones quedarían apuntando a nada: sin los offsets de lo que leyeron, sin sus palabras ni su dificultad, y con el progreso del libro a cero sin avisar.

La consecuencia práctica es que un libro con un solo trozo leído conserva el tamaño de trozo con que se troceó (doc. 05 §5.2); un tamaño nuevo vale para lo que se trocea después. Los textos de la fase 1, guardados sin trocear, se trocean al abrirlos, que es cuando todavía no hay ningún trozo leído.

Esa guarda descansa en un invariante que la base no puede imponer, porque ni `textId` ni `segmentId` son claves ajenas: **el trozo que una sesión lee es un trozo de su texto**. Si no lo fuera, la sesión quedaría fuera del alcance de la comprobación —que busca las sesiones que leyeron un trozo *de ese texto*— y volver a trocear el texto del que sí era el trozo la dejaría apuntando a nada. Por eso lo comprueba el dominio al montar el material de lectura, y falla en el sitio donde se construye en lugar de dejar el daño para después.

**Consultas de la biblioteca y del progreso (doc. 10 §70d).** Para la lista entera, dos consultas de conjunto, cada una en un flujo: `TextDao.observeSegmentCounts(kind)` da los segmentos de un tipo que tiene cada texto —el que no aparece tiene cero— y `SessionDao.observeReadingSummaries`, por cada texto con sesiones, la última lectura (`MAX(startedAt)`, acabada o no), cuántos trozos distintos tiene completados y si alguna sesión completada leyó el texto **entero sin trozo**, que es el caso de los textos de la fase 1. Para una ficha: `observeOfText`, `latestOfText`, `latestCompletedOfText`, `completedSegmentIds` y `hasSessions`, que es la que decide entre quitar y borrar. La regla de *seguir o repetir* no está en el DAO: la calcula el dominio con los trozos, los completados y la última sesión, y está escrita en doc. 05 §5.3.

**Desde la v7 el progreso se lee de los pasos** (`session_step`, §2.4), porque una sesión con plan lee varios textos y varios trozos y su fila no los nombra. `observeReadingSummaries` agrupa por texto los pasos **empezados** que lo nombran: la última lectura es el mayor `startedAt` de esos pasos, y un texto que solo está en el plan de una sesión, sin empezar, no se ha leído y no sale. `completedSegmentIds` y `latestCompletedOfText` son de pasos completados, y el segundo devuelve el paso, cuyo trozo es el de verdad. `hasSessions` mira sesiones y pasos con la misma regla que `delete`. En una sesión de un texto el paso 0 es espejo de la sesión, así que para ellas —las de antes de la v7, migradas, y las de hoy— las consultas dan lo mismo que cuando leían `session`. `observeOfText` y `latestOfText` siguen leyendo `session`. Un paso lleva texto solo si lo lee: el calentamiento, un ejercicio o unas preguntas lo dejan nulo.

Esa última bandera, «se leyó entero antes de tener trozos», **no cuenta como terminado**: ningún trozo está leído, no se inventan, y releer el libro por trozos sigue pendiente. Lo que hace es que el filtro «sin terminar» de la biblioteca tenga con qué distinguir ese texto de uno que nadie ha abierto (doc. 05 §6).

**Desde la v11 un trozo está leído si su paso lo completó o si una continuación lo terminó** (`completed = 1 OR continuedToEnd = 1`, §2.3). `completedSegmentIds`, `observeCompletedSegmentIds`, `latestCompletedOfText` y el recuento de trozos de `observeReadingSummaries` usan esa regla, que es `finishedChunk` de `:core:model` escrita en SQL; las dos columnas son excluyentes, así que el `OR` no cuenta nada dos veces. La bandera de «se leyó entero antes de tener trozos» sigue mirando solo `completed`, porque describe las lecturas de la fase 1 y hasta la v11 no hubo continuaciones terminadas. Esto es el **progreso del libro** y no la comprensión: lo que se puede medir sigue siendo solo `completed`.

**El marcador de «Seguir leyendo» no es una columna** (v11). Es lo que ya se guarda: `BlockDao.lastEndWordOfSegment(segmentId)` da la `endWordIndex` del fragmento **más reciente** que leyó ese trozo —por su `endedAt` y, con el mismo instante, por su `orderIndex`—, de cualquier paso de cualquier sesión, también el de una sesión con plan, cuya fila no nombra ningún trozo; los fragmentos sin palabra (`-1`) no cuentan. Va por `session_step(segmentId)` y de ahí por `session_block(sessionId, stepIndex)`, sin índice nuevo. Como sale solo de `lectio.db`, viaja en el respaldo y en el volcado con las sesiones. Desde la v12 cuentan también los fragmentos del lector cómodo (§2.3): lo leído en páginas mueve el marcador igual que lo leído en el RSVP.

**Marcadores y subrayados (v12, fase 11, G594).** Lo que el usuario marca mientras lee en páginas, en dos tablas que nacen vacías con la v12:

```kotlin
@Entity(
    tableName = "bookmark",
    foreignKeys = [ForeignKey(TextEntity::class, ["id"], ["textId"], onDelete = CASCADE)],
    indices = [Index("textId")],
)
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val textId: String,                     // clave ajena, con CASCADE
    val bodyOffset: Int,                    // offset del cuerpo entero; no cambia al repaginar
    val quote: String,                      // la cita de ese sitio, tal como la dio quien marcó
    val createdAt: Instant,
)

@Entity(
    tableName = "highlight",
    foreignKeys = [ForeignKey(TextEntity::class, ["id"], ["textId"], onDelete = CASCADE)],
    indices = [Index("textId")],
)
data class HighlightEntity(
    @PrimaryKey val id: String,
    val textId: String,                     // clave ajena, con CASCADE
    val startOffset: Int,                   // [startOffset, endOffset) sobre el cuerpo entero
    val endOffset: Int,
    val quote: String,                      // la cita del tramo, tal como la dio quien subrayó
    val color: HighlightColor,              // YELLOW | GREEN | BLUE | PINK, por su nombre (§2.2)
    val note: String?,                      // null = sin nota
    val createdAt: Instant,
    val updatedAt: Instant,                 // el último cambio de color o de nota; al crearlo, createdAt
)
```

- **Cuelgan del texto y no de la sesión.** Un marcador dice «aquí» en el libro, no «aquí en la lectura del martes»: se ve en cualquier lectura posterior y en la pestaña «Marcas» de la ficha. Por eso se anclan con **offsets del cuerpo entero** (`texts/{id}.txt`), que no cambian al volver a componer las páginas con otra letra, y no con una página ni con un trozo.
- **`textId` sí es clave ajena, con `CASCADE`**, al revés que en `session` o `book_quiz`, y es deliberado: aquellas guardan lo que se midió o se preguntó aunque el texto se quite, y por eso un texto con sesiones no se borra (arriba). Una marca no es una medida y sin su texto no señala nada: si el texto se borra de verdad, se va con él. Quitarlo de la biblioteca (`removedAt`) no borra la fila del texto, así que tampoco sus marcas.
- **La cita tiene un solo contrato**, el mismo en las dos tablas, en los registros y en el paquete (§5): se guarda **tal como la da quien crea la marca**, sin recortar ni normalizar, y cuánto texto lleva lo decide quien la crea. Nadie la comprueba contra el cuerpo. Sirve para enseñarla en la lista sin leer el fichero, y para poder ver, si algún día el cuerpo cambiara, que el offset ya no apunta a lo mismo.
- **Solo el subrayado cambia después de escribirse**: su color y su nota (`HighlightDao.updateColorAndNote`), y por eso lleva `updatedAt`, que es lo que la copia diaria mira para saber que hubo actividad (§5.1). El tramo y la cita no se reescriben: un subrayado en otro sitio es otro subrayado. Quitar una marca **borra la fila** sin dejar rastro.
- **No miden nada**, y ninguna consulta de lo que mide las lee. Viajan enteras en el volcado y en el paquete de investigación (P4, §5).

### 2.2 Enumeraciones de género y modo

```kotlin
enum class TextGenre {
    NARRATIVA_SENCILLA, DIVULGACION, ENSAYO, ACADEMICO,
    TECNICO, JURIDICO, FILOSOFIA, LITERATURA, NOTICIAS, CIENTIFICO
}

enum class SegmentKind {
    CHAPTER,             // sale de un título (doc. 10 §65b); no se lee como tal
    CHUNK,               // trozo de entrenamiento: la unidad de una sesión (doc. 10 §68d)
}

enum class ReadingMode {
    CONVENTIONAL,        // modo 1 — control experimental
    RSVP,                // modo 2
    RSVP_ORP,            // modo 3
    CHUNKED,             // modo 4, lleve ORP o no: guardado como RSVP, el experimento D no se separaría (G72)
    GUIDED_FIXATIONS,    // modo 5
    PERIPHERAL_DRILL,    // modo 6
    SPEED_TEST,          // modo 7: lectura convencional cronometrada con 10 preguntas (doc. 07 §3)
    COMPREHENSION_TEST,  // modo 8
    ADAPTIVE,            // modo 9
    SKIMMING,            // modo 10: exploración declarada (doc. 01 §3)
    CONVENTIONAL_PACED,  // modo 1 con marcapasos (fase 4): otra condición, no un ajuste (doc. 10 §54d)
    COMFORT,             // la lectura en páginas del lector cómodo (fase 11, G576): fuera de la medida (§2.3)
}

enum class HighlightColor { YELLOW, GREEN, BLUE, PINK }   // el color de un subrayado (v12, §2.1)

enum class BookQuizScope {
    BOOK,                // el libro leído hasta ahí: el cuestionario de la fase 9
    CHAPTER,             // un capítulo (v12, fase 11, G595; §2.11)
}
```

Las tres se guardan **por su nombre** y crecen **por el final**, como todas las del proyecto (G433): renombrar o reordenar invalida lo ya escrito. `COMFORT` va detrás de `CONVENTIONAL_PACED` por eso, y no necesitó columna ni migración: `mode` ya era texto. No tiene familia del adaptativo (`ModeFamily.of` devuelve null) y su paso es de texto real (`SessionStepRecord.kindFor`). El color del subrayado dice la intención y no un ARGB: lo que se pinta para cada uno lo decide la interfaz con el tema.

### 2.3 Sesión

```kotlin
@Entity(
    tableName = "session",
    indices = [Index("startedAt"), Index("mode"), Index("textId"), Index("plannedBy")],
)
data class SessionEntity(
    @PrimaryKey val id: String,
    val profileId: String,                  // "local" hasta que exista el perfil, en la fase 5 (G7)
    val startedAt: Instant,
    val endedAt: Instant?,                  // null = abierta: es la que se puede retomar
    val mode: ReadingMode,
    val textId: String?,                    // null en drills puros y en una sesión con plan (v7): el
                                            // texto lo nombra cada paso. No es clave ajena
    val segmentId: String?,                 // el trozo que se leyó; null en el texto entero (fase 1) y en
                                            // una sesión con plan, que lee varios (v7)
    val levelId: Int?,
    val plannedBy: SessionOrigin,           // FREE, LEVEL_PROGRAM, EXPERIMENT, TRANSFER_TEST, BASELINE
    val role: String,                       // STANDARD | PROBE por su nombre (fase 5, v6): el sondeo de doc. 04
                                            // §6.5; "UNKNOWN" en las filas anteriores, como reservedFor
    val planKind: SessionPlanKind,          // READING | FULL | SHORT | BASELINE (fase 6, v7) y EXPERIMENT |
                                            // TRANSFER (fase 8), por su nombre: la v10 ya los admite sin migración;
                                            // READING en las filas anteriores a la v7, que es un hecho: hasta
                                            // entonces toda sesión leía un texto
    val experimentRunId: String?,
    val experimentArm: String?,
    val textGenre: TextGenre,               // el género del texto al empezar: el de `text` puede corregirse
    val textDifficultyScore: Double,        // la dificultad del texto al empezar (doc. 04 §5.3)
    val difficultyFormulaId: String,        // con qué fórmula se midió (v4, fase 3): "DIFFICULTY_1" en
                                            // las filas anteriores, que es la única que ha existido

    // --- resultados agregados (desnormalizados a propósito: el dashboard los lee mil veces) ---
    val wordsPresented: Int,                // palabras distintas que llegaron a verse (G1)
    val charsPresented: Int,                // letras y cifras de esas palabras (doc. 04 §7.3)
    val syllablesPresented: Int,            // métrica estable entre lenguas — doc. 04 §7.3
    val activeMillis: Long,                 // sin contar pausas
    val nominalWpm: Int,                    // el que se pidió: media ponderada por nominalMillis (G19)
    val nominalMillis: Long,                // tiempo nominal de todo lo mostrado, repeticiones incluidas
    val achievedWpm: Double,                // palabras / tiempo activo real
    val comprehension: Double?,             // 0..1 bruta; null = sin medir
    val comprehensionCorrected: Double?,    // corregida por azar — doc. 04 §7
    val effectiveWpm: Double?,
    val scoreFormulaId: String,             // qué fórmula se usó → permite recalcular el histórico;
                                            // "NONE" sin comprensión medida
    val retentionImmediate: Double?,        // COLUMNA MUERTA desde la v7: la retención vive en
                                            // session_step (delayBucket) y en answer (§2.4, §5)
    val backtrackCount: Int,                // veces que se usó ← : proxy de regresión
    val pauseCount: Int,
    val speedAdjustCount: Int,
    val completed: Boolean,                 // solo si se vio el texto entero (G18)
    val timingValid: Boolean,               // false si algún bloque superó el umbral de jitter
    val extractionQualityLow: Boolean,      // texto importado de calidad dudosa (< 0,8) — doc. 05 §7
    val powerSaveActive: Boolean,           // ahorro de batería activo al empezar o al retomar (G5)
    val excludedFromAnalysis: Boolean,      // derivado: abandono, timing inválido, extracción mala, ahorro
                                            // de batería, lectura en páginas o trozo ya empezado en páginas
                                            // (las seis, y nada más; v12)
    val timingJitterP95Nanos: Long,         // el máximo de los de sus bloques
    val displayRefreshHz: Float,
    val deviceModel: String,                // «fabricante modelo» (DeviceModel.of): los experimentos entre
                                            // dispositivos no son comparables
    val appVersionCode: Int,                // versionCode del paquete instalado al ABRIRLA; con otro, no se retoma:
                                            // 1 en toda compilación hasta el 07-10-2026; desde entonces, la N de
                                            // movil-vN (doc. 02 §7, G545, G568, G571)

    // --- configuración congelada ---
    @Embedded(prefix = "cfg_") val config: SessionConfigSnapshot,

    // --- lectura de corrido (v11, fase 9) ---
    val continuedToEnd: Boolean,            // una continuación que terminó su trozo; excluye `completed`.
                                            // false en las filas de la v10, que es un hecho
    val sittingId: String?,                 // la tanda: el id de la primera sesión que abrió; null = no la
                                            // abrió una tanda, también en las filas de la v10. Sin índice
)

enum class SessionOrigin { FREE, LEVEL_PROGRAM, EXPERIMENT, TRANSFER_TEST, BASELINE }
```

**Agregados (G1 y G19, fase 1).** Releer cuesta tiempo, no suma palabras: `wordsPresented` cuenta palabras distintas, y una palabra cuenta cuando se ve el ítem que la empieza, no una pausa ni el trozo que la sigue. `charsPresented` y `syllablesPresented` son los de esas mismas palabras. Desde la fase 2, `charsPresented` cuenta solo las **letras y las cifras** de cada palabra, sin los guiones ni los signos de dentro, que es la misma unidad de `TextMetrics.charCount` y de `text.charCount` (doc. 04 §7.3): «teórico-práctico» suma 15 y no 16, y «3-4» suma 2 y no 3. Así los caracteres por minuto de una sesión y la longitud del texto se pueden dividir. Hasta la fase 2 se sumaba la longitud del núcleo de la palabra, signos internos incluidos; las filas guardadas antes están en la unidad vieja, y una sesión de la fase 1 que se retome tras el cambio mezcla las dos, porque lo guardado se repone tal cual. La base no se ha publicado y el desajuste se acepta hasta la fase 3. `nominalWpm` es la media de los WPM pedidos, ponderada por el tiempo nominal que se mostró con cada uno. Las repeticiones cuentan en el tiempo, no en las palabras, así que releer no rebaja el WPM y el valor no sale del rango pedido. `nominalMillis` es ese peso: al retomar, el WPM guardado entra con él en la media. Los recuentos guardados se reponen tal cual y solo se suma lo nuevo. `timingJitterP95Nanos` es el máximo de los p95 de sus bloques.

**Cierre y exclusión.** Una sesión nace abierta, con los recuentos a cero, `nominalWpm` al WPM inicial, `timingValid = true` y `excludedFromAnalysis = true`. Al cerrarse, `completed` es verdadero solo si se vio el texto entero (G18; en una sesión retomada, con la salvedad de §2.4 sobre las palabras saltadas), y `excludedFromAnalysis` se deriva de nuevo: queda excluida si no se completó, si el timing no es válido, si la extracción es de calidad dudosa, si el ahorro de batería estaba activo (G5) y, desde la v12, si es una lectura en páginas (`mode = COMFORT`) o una lectura medida de un trozo del que ya se habían leído palabras en páginas antes de empezarla (abajo). Una sesión sin cerrar se puede retomar durante 30 minutos desde su **última actividad guardada**: el mayor de su `startedAt`, el `endedAt` de sus fragmentos y el `completedAt` de sus pasos, en reloj de pared (doc. 10 §103, precisado al abrir la fase 6: contando desde el comienzo, una sesión completa de 27 minutos interrumpida en el minuto 25 dejaba cinco para retomarla). Es una subconsulta en `SessionDao.latestOpenSince` y `openBefore`, sin columna nueva, y la que se ofrece es la de actividad más reciente. Las más antiguas se cierran como incompletas al buscar cuál retomar.

**Las causas son seis desde la v12, y «respuestas sospechosas» no es ninguna de ellas.** Hasta la v11 eran cuatro: `!completed || !timingValid || extractionQualityLow || powerSaveActive`. Esta sección daba como quinta las respuestas sospechosas, y el código nunca la tuvo: nada mira los tiempos de respuesta. Corregido en la auditoría del 02-10-2026 (decisión B8c), que es P1 aplicado a la documentación: prometer una exclusión que no ocurre hace leer como limpias unas medias que no lo son. Y queda **sin implementar y sin decidir**, no pendiente de escribir: ningún documento da el umbral de tiempo por ítem, doc. 04 fija el filtro de la curva sin ella, y aplicarla ahora movería observaciones que el adaptativo ya aplicó sin que esté escrito qué se hace con ese historial. Lo único que hay hoy contra responder al azar es la pregunta trampa, que **se avisa en pantalla y no excluye nada** (doc. 06 §9.4).

La fase 11 añadió dos causas de verdad. Las seis viven en **una sola función**, `isExcludedFromAnalysis` (`SessionLifecycle.kt`), que usan el cierre de la sesión (`withExclusion`) y el de cada paso de lectura (`closedIn`): con dos copias, una causa nueva podría llegar a una y no a la otra.

5. **Una lectura en páginas** (`mode = COMFORT`, G577). No depende de cómo fue la lectura sino de qué es: una lectura en páginas completa, con el timing válido y el texto bien extraído **no es una medida** —no tiene WPM pedido ni preguntas, y la letra y los márgenes los elige quien lee—. Ningún plan programa hoy un paso en páginas, así que en los pasos esta causa no aparta nada todavía.
6. **Una lectura medida de un trozo del que ya se habían leído palabras en páginas antes de empezarla** (G676, decisión del usuario del 17-10-2026). Medida es cualquier modo salvo `COMFORT`: una lectura libre, un paso de un plan, la prueba de un nivel, la línea base, un experimento, una transferencia. Cuenta como «leído antes» un fragmento del lector cómodo (`session_block.mode = COMFORT`) con al menos una palabra (`wordsPresented > 0`), del mismo trozo —o del mismo texto, si la lectura medida no tiene trozo, como las de la fase 1—, cuyo `endedAt` no pasa del `startedAt` de la lectura medida (el de su paso; en una sesión de un texto, el de la sesión), de cualquier sesión en páginas, cerrada o abierta. Leída desde la palabra 0 con parte del trozo ya leído a gusto, su velocidad y su comprensión no son las de una primera lectura. Lo que se lea en páginas **después** de empezarla no cuenta.

La sexta es la única que no está en la fila que se cierra: es un hecho de **otras** sesiones. **Se deduce al cerrar** (`PagesReadBefore.kt`) y se guarda donde se guardan las otras cinco, en `excludedFromAnalysis`, sin columna nueva ni migración; así cada puerta que ya leía esa columna —las consultas de SQL que filtran por ella, el adaptativo, el panel, la tarjeta de retención, las estadísticas, el informe de un experimento— la aplica sin tocarla. Solo se consulta la base si ninguna de las otras cinco excluye ya la lectura, y en una sesión con plan basta con que la cumpla uno de sus pasos, como con la mala extracción. El motivo no se guarda: lo vuelve a deducir la exportación (`read_in_pages_before`, §5). Dos límites, dichos: las sesiones cerradas antes de esta regla no se recalculan, y una restauración no vuelve a evaluar las lecturas que trae. Como con las otras cinco, la sesión **sigue siendo entrenamiento** (cuenta en el calendario de transferencia y contamina la línea base), el barrido del adaptativo la sigue recorriendo —entra sin observación— y la ficha la sigue listando.

El KDoc de `SessionEntity.excludedFromAnalysis` nombra las seis, y que las respuestas sospechosas siguen sin implementar.

**Cómo se nombra el móvil, y en todas partes igual.** `deviceModel` es el fabricante, un espacio y el modelo —«Google Pixel 7»—, y lo escribe una sola función, `DeviceModel.of` (`:core:model`, sin Android por la regla 1), a la que llaman los dos únicos sitios que leen `Build.MODEL`: el contexto del dispositivo que comparten el lector, el modo 1 y los ejercicios (`deviceContext`), de donde sale el modelo de cada sesión, cada paso, cada pasada y cada experimento, y el importador, que nombra este móvil al restaurar. Había **dos** formatos —la sesión guardaba fabricante y modelo, el importador recibía `Build.MODEL` a secas— y la restauración compara esas dos cadenas para avisar de un cambio de móvil (§5.1): restaurar en el **mismo** móvil avisaba siempre de otro dispositivo y dejaba una marca de discontinuidad falsa que nada borra, y los tests no lo veían porque usaban el mismo literal en los dos lados. Ahora ningún `src/main` puede leer el modelo a mano: lo vigila `DeviceModelOriginTest` (`:app`), que ignora las líneas de comentario y no reconoce una llamada con paréntesis dentro de sus argumentos, así que ese caso cuenta como lectura suelta y falla. No hubo filas que migrar: es el formato que las sesiones ya tenían.

**Con qué versión de la app se abrió, y desde cuándo lo dice** (07-10-2026, G545, G568, G571). `appVersionCode` es el `versionCode` del paquete instalado **cuando la sesión se abre**: lo lee el mismo `deviceContext` que da `deviceModel` (`PresentationWindow.kt`), se escribe al crear la sesión y retomarla no lo cambia. Por eso **una sesión abierta con otra versión que la instalada no se retoma** (G571): antes de leer una sesión para seguirla, todo camino que retoma la cierra como incompleta, igual que una caducada (`SessionLifecycle.closeExpired`, doc. 10 §103), con la consulta `openWithOtherVersion`, y lo que se lea después va en otra sesión con el número de ahora. Ni `session_step` ni `session_block` llevan el suyo, y no les hace falta: como una sesión no cruza una actualización, su número dice con qué código se leyó entera. Hasta ese arreglo, del mismo 07-10-2026, una sesión abierta con la N y retomada tras actualizar seguía diciendo N aunque sus últimos fragmentos se leyeran con la siguiente, e `instalar.sh` lo avisaba al terminar (G568); al arreglarlo no había ninguna etiqueta `movil-vN`, así que ninguna sesión del móvil llegó a cruzar una actualización. Hasta el 07-10-2026 valía **1 en todas las compilaciones**, de la fase 0 a la auditoría posterior a la fase 9, también en la de depuración de la fase 1 que se instaló en el móvil del usuario (G570): el número no se subió nunca, así que en esas filas no dice ni con qué código ni con qué compilación se abrió la sesión, y lo único que las separa es la fecha (doc. 04 §1.1, G546). Desde entonces es el `releaseNumber` de `app/build.gradle.kts`, que empieza en **2** y sube `scripts/movil/instalar.sh --nueva-version` en un commit propio; la etiqueta `movil-vN` dice de qué commit salió cada N, y un N que ya llegó al móvil no se reutiliza para otro commit, tampoco uno que se instaló y no llegó a etiquetarse, porque el número se decide después de leer el del móvil (doc. 02 §7, G560). La compilación de depuración lleva el mismo N aunque se compile con cambios sin commitear; es otro paquete, `app.lectio.trainer.debug` —«Lectio dev» en el lanzador (G563)—, con su propia base (G550), así que sus sesiones solo se juntan con las del móvil si se restaura allí un volcado suyo, y el volcado no dice de cuál de las dos salió (§5.2). Una fila restaurada conserva su número. `drill_result` y `experiment_run` guardan el suyo por su cuenta (§2.8, §2.9): el de una pasada es el de la app con que se hizo entera, porque una interrumpida no deja nada, y el de un experimento, el del preregistro.

**Clase de sesión (v7).** `planKind` dice qué es la sesión: `READING`, una lectura de un texto —la libre, la del modo 1, la del programa de la fase 5—, con un solo paso, el 0, que es espejo de la sesión (§2.4); `FULL` y `SHORT`, las sesiones completa y corta de doc. 07 §7.1–7.2; `BASELINE`, la línea base de doc. 10 §84d; y, desde la fase 8, `EXPERIMENT`, una plaza de un experimento (doc. 08 §3), y `TRANSFER`, una ronda de pruebas de transferencia (doc. 08 §4.1). Las dos últimas **no son** `READING` aunque lean un trozo cada prueba —una `READING` tiene un solo paso— ni `BASELINE`, que arrastra sus propias reglas. Se guardan por su nombre, así que no hicieron falta ni columna ni migración. Las filas anteriores a la v7 llevan `READING`, y no es un centinela sino un hecho: hasta la v7 toda sesión leía un texto con una configuración (G12). En una sesión con plan, lo que se leyó, con qué configuración y con qué resultado lo dicen sus pasos.

**Qué lleva la fila de una sesión con plan** (v7, fase 6). El modo es **`ADAPTIVE`**: es la sesión compuesta, y el modo de cada lectura está en su paso. `textId` y `segmentId` van **nulos** a propósito: si nombraran los del paso del nivel, la biblioteca —que mira las filas además de los pasos— no dejaría borrar ni volver a trocear ese texto aunque la sesión se abandonara antes de leerlo (doc. 07 §7.1). Lo «principal» de la fila —género, dificultad, configuración congelada, WPM de partida y papel— sale del paso del nivel o, si el plan no tiene ninguno, de su primera lectura (`TrainingPlan.Ready.principal`): en la **línea base** es así, y su fila va con `nominalWpm = 0` —sin velocidad pedida, como una lectura libre del modo 1— y sin comprensión, porque una línea base son dos lecturas y ninguna es «la» de la sesión. Al cerrarse, la fila **suma** las palabras, los caracteres, las sílabas, el tiempo y los retrocesos de todos sus pasos, y toma la velocidad y la comprensión del paso del nivel; `timingValid` es el AND de sus pasos y `timingJitterP95Nanos`, el mayor. Efecto secundario aceptado: en una fila con plan `nominalWpm` ya no es `wordsPresented × 60 000 / nominalMillis`.

**`session.retentionImmediate` es una columna muerta desde la v7.** La retención es un paso (`session_step` con `delayBucket = MIN_10`) y sus respuestas cuelgan de la lectura por la que preguntan (`answer.stepIndex`, §2.5). La columna se queda porque `session` está publicada y ninguna versión de esquema la ha podido recrear todavía; nadie la escribe, y el diccionario del paquete de investigación (§5) **no la ofrece como «retención»**.

**Sesiones de la fase 1.** Son lectura libre RSVP de un texto: `plannedBy = FREE`, `levelId = null` y `segmentId = null` (doc. 10 §168); no cuentan para niveles ni series. `mode` es `RSVP` o `RSVP_ORP` según el ORP del snapshot. Sin preguntas, la comprensión es nula y `scoreFormulaId = "NONE"`.

Desde la **fase 2**, `segmentId` se rellena: cada sesión lee un **trozo** (doc. 10 §68d) y guarda el del segmento `CHUNK` que presentó. Sigue habiendo sesiones sin trozo —un texto de la fase 1 que no se pudo trocear, el bloque de calibración—, y esas cuentan como si no hubiera nada leído a la hora de proponer por dónde seguir (doc. 05 §5.3). La v3 le pone **índice**, y no por velocidad de consulta: `TextDao.hasReadSegments` y `deleteSegmentsOf` filtran por él con una subconsulta y son lo único que impide destruir los trozos a los que apunta una sesión, así que la guarda se ejecuta en cada troceado y en cada borrado.

**Leer de corrido (v11, fase 9).** Un libro propio se lee de principio a fin sin decidir cuánto: al acabar un trozo empieza el siguiente en el mismo lector, sin resumen ni preguntas (doc. 02 §2.2). **Cada trozo sigue siendo su propia sesión** —`planKind = READING`, `plannedBy = FREE`, con su `segmentId`, su snapshot y su cierre—, porque la sesión es la unidad de medida y el trozo la del libro; así nada de lo que lee sesiones tuvo que cambiar para entenderlas. Sin preguntas por trozo, esas sesiones no miden comprensión: la llevan nula y `scoreFormulaId = "NONE"`, como cualquier lectura sin preguntas. Lo nuevo son dos columnas, en la sesión y en su paso 0, que es su espejo (§2.4):

- **`continuedToEnd`**: la sesión es una **continuación** —empezó en la palabra N > 0 de su trozo, siguiendo otra lectura de ese mismo trozo: «Seguir leyendo» otro día, un ajuste congelado (G12) o un cambio de refresco (G18)— y llegó al final con todo visto desde ahí. `completed` **no cambia de significado**, «vio el trozo entero en esta sesión» (G18), así que una continuación nunca es completa: hereda como vistas las palabras de antes sin contarlas. Sin esta columna, cada lectura retomada otro día dejaría un trozo sin leer para siempre. Las dos son **excluyentes**: `SessionLifecycle.finish` rechaza las dos a la vez, y rechaza `continuedToEnd` en una sesión con plan, cuyos pasos nunca continúan otra lectura. Un trozo está **leído** si `completed` o `continuedToEnd` (`finishedChunk`, §2.1); lo que se puede **medir** sigue siendo solo `completed`: una continuación queda fuera del análisis porque no se completó, y no mide comprensión inmediata, que preguntaría por palabras leídas otro día.
- **`sittingId`**: la **tanda**, lo leído de corrido sin parar entre un trozo y el siguiente. Es el id de la **primera sesión que abre** la tanda, el mismo en todas las sesiones de trozo que ella abre, y es nuevo en cada tanda: nunca uno por libro ni el de otro día, y «Retomar» que sigue encadenando abre una tanda nueva. Una sesión que ya estaba abierta al empezar la tanda —la de la ventana de 30 minutos o la de «Retomar»— **conserva el suyo**, vacío o de otra tanda, aunque se lea encadenada con las siguientes: null es «no la abrió una tanda», no «no se leyó encadenada». Sirve para **contar una tanda como una sola sesión de entrenamiento** en el calendario de las pruebas de transferencia y en el eje de doc. 08 §4.1 y §4.3 —`TransferSchedule.trainingSessionsIn` cuenta las sesiones cerradas por `sittingId ?: id`, y la tarjeta del panel lee de ahí—: contadas por filas, una tanda de 150 trozos serían 150 sesiones y dispararía sola la ronda que toca «cada 10». Sin índice: se cuenta en memoria.

En las filas de la v10 las dos son **el hecho y no un centinela**: `continuedToEnd = false`, porque la regla de la v10 no dejaba que ninguna continuación terminara su trozo, y `sittingId` nulo, porque la v10 no leía de corrido (§4). **Ninguna de las dos va a `SessionConfigSnapshot`**, y está pensado (regla 6): leer de corrido no cambia cómo se presenta ninguna sesión. Lo único que la tanda cambia en una sesión es que no sondea —pide la sugerencia con `allowProbe = false`—, y el papel ya lo guarda `role`.

**Leer en páginas (v12, fase 11).** El lector cómodo lee un libro propio en páginas, a gusto, y **cada trozo que lee es su propia sesión**, como de corrido (G580): `mode = COMFORT`, `planKind = READING`, `plannedBy = FREE`, su `segmentId`, su configuración congelada (`asComfort`, abajo) y su cierre; las de una misma apertura del lector comparten `sittingId`. Lo que cambia:

- **La sesión se abre al pasar la primera página que cuenta**, no al abrir el libro (apertura perezosa): un vistazo, o un salto seguido de salir, no abre nada ni mueve el marcador.
- **Qué cuenta.** Una página pasada con al menos el tiempo de leer sus palabras a 1.000 palabras por minuto (🟦, G581); pasarla antes es un salto y no cuenta. El trozo queda `completed` al pasar con tiempo la página de su última palabra si se empezó en la palabra 0, y `continuedToEnd` si se empezó más adelante. Un salto, volver atrás a un trozo anterior, cambiar la presentación en «Aa», entrenar desde ahí o salir cierran la sesión sin completar, y la siguiente página que cuente abre otra.
- **Cada fragmento** es un guardado de esa sesión (`RecordComfortFragment`, G584): `mode = COMFORT`, de texto real y del paso 0, con su rango de palabras, `nominalWpm = 0`, `timingValid = true`, sin muestras de timing ni eventos, y el tiempo **activo** de un cronómetro con `System.nanoTime` que no cuenta el segundo plano, los paneles del propio lector ni la ventana sin foco (G585). Cada visita a una página aporta como mucho 10 minutos. Su `startedAt` es su `endedAt` menos ese tiempo, sin pasar del comienzo de la sesión.
- **Fuera de la medida y del entrenamiento** (G577, G578). Es la quinta causa de exclusión (arriba). No tiene familia del adaptativo, así que no pide sugerencia ni pasa por `ApplySessionOutcome`, y el barrido de pendientes no la recorre (`SessionDao.closedWithoutOutcome` filtra `mode <> 'COMFORT'`). Al cerrarse **no suma** a los totales del perfil (§2.8). No cuenta como sesión de entrenamiento en el calendario de transferencia ni contamina la línea base (`isTraining`). Las estadísticas, el panel y la lista de lecturas de la ficha la dejan fuera, y la ficha da aparte el tiempo leído en páginas, solo de las sesiones ya cerradas (`SessionDao.comfortActiveMillisOf`). **Sí cuenta** para el marcador, los trozos leídos, la biblioteca, la cola del modelo del PC y la exportación entera.
- **No se retoma en el RSVP** (`canResume = false`): `SessionLifecycle.resumable()` la cierra sin completar si se pasa por el inicio o la ficha, y la siguiente página que cuente abre otra.
- **Un curado no se abre en páginas** por ningún camino (G579): el lector lo comprueba con el texto delante y dice por qué.

No hizo falta columna nueva: `COMFORT` es un nombre más en `mode` (§2.2).

**Con qué fórmula se midió la dificultad congelada: decidido en la fase 3** (v4). La sesión congela también `difficultyFormulaId`, con centinela `"DIFFICULTY_1"` en las filas anteriores, que es la única fórmula que ha existido. Se cierra antes de que las sesiones cuenten, que era la condición. Lo que sigue es por qué hacía falta:

~~**Sin decidir: con qué fórmula se midió la dificultad congelada**~~ (auditoría del modelo de datos, 20-09-2026). La sesión congela `textDifficultyScore` pero no el identificador de la fórmula que lo produjo. `text.difficultyFormulaId` (§2.1) describe la última medida **del texto**, no esta copia, y `scoreFormulaId` es la de la comprensión y el WPM efectivo, no la de la dificultad. Como para analizar sesiones mandan los valores congelados y no los de `text` (§6), en cuanto exista `DIFFICULTY_2` esta columna mezclará dos fórmulas, que es justo lo que la procedencia quiere evitar. Las dos salidas son congelar el identificador aquí —columna nueva con su migración, su centinela y su test, como pide la regla 6 de CLAUDE.md— o deducir la fórmula de la fecha de la sesión. Es una decisión, no un arreglo, y no está tomada: mientras solo exista `DIFFICULTY_1` no hay ambigüedad, y hay que resolverla antes de tocar la fórmula.

```kotlin
/** Copia inmutable de TODO lo que influye en la presentación. Si se añade un ajuste nuevo,
 *  se añade aquí y se migra con un centinela explícito para las filas antiguas (§4). */
data class SessionConfigSnapshot(
    // --- temporización (doc. 04 §2.2, todos los campos de NaturalParams) ---
    val timingMode: TimingModeId,           // CONSTANT | NATURAL
    val minWordMillis: Int,
    val maxWordFactor: Double,              // tope relativo: × duración base (doc. 04 §2.2)
    val lengthWeight: Double,
    val referenceChars: Double,
    val syllableWeight: Double,
    val commaExtraMillis: Int,
    val semicolonExtraMillis: Int,
    val periodExtraMillis: Int,
    val paragraphExtraMillis: Int,
    val rareWordExtraMillis: Int,
    val numberExtraMillis: Int,             // cifras: 50 ms por defecto, una conjetura (doc. 10 §46d, G4)
    val sentenceInitialFactor: Double,
    val lexiconId: String,                  // lista que decidió qué palabras eran raras; "NONE" sin lista (P7)

    // --- ORP ---
    val orpEnabled: Boolean,
    val orpStrategyId: String,              // GEOMETRIC | LEFT_OF_CENTER | PROPORTIONAL | CUSTOM | AB
    val orpProportion: Double?,
    val orpCustomOffset: Int?,              // CUSTOM: letras que se suman al índice proporcional (G4)
    val orpCustomMaxIndex: Int?,            // CUSTOM: índice máximo del ancla (G4)
    val orpAbStrategyA: String?,            // AB: las dos estrategias que alternan (G4)
    val orpAbStrategyB: String?,
    val orpAbSeed: Long?,                   // semilla de la alternancia en la estrategia AB (doc. 04 §3.1)

    // --- agrupación ---
    val wordsPerFixation: Int,
    val chunkingStrategyId: String,
    val chunkTimingId: String,              // PROPORTIONAL | FIXED_PLUS_LINEAR (doc. 04 §4.3)
    val chunkFixedCostMillis: Int,          // el `a` de msGrupo = a + b·caracteres
    val fixationsPerLine: Int,              // modo 5: 3 → 2 → 1 (doc. 07 §2.3)
    val guideLevel: Int,                    // 0 = sin guía … 3 = guía máxima

    // --- entrenamiento: umbrales del adaptativo y puntuación (doc. 03 §3, doc. 04 §6, doc. 06 §6) ---
    val comprehensionTarget: Double,
    val comprehensionIncreaseThreshold: Double,
    val comprehensionDecreaseThreshold: Double,
    val increasePercent: Double,
    val decreasePercent: Double,
    val sessionsBeforeIncrease: Int,
    val questionTypeWeights: Map<QuestionType, Double>,   // TypeConverter a JSON

    // --- apariencia ---
    val fontFamily: String,                 // ATKINSON_HYPERLEGIBLE_NEXT | ATKINSON_HYPERLEGIBLE_MONO | SYSTEM
    val fontSizeSp: Float,
    val letterSpacingEm: Float,
    val readerTheme: ReaderTheme,           // DARK | LIGHT | SEPIA | HIGH_CONTRAST (G4)
    val textColorArgb: Int,                 // los cuatro colores salen del tema al congelar
    val backgroundColorArgb: Int,
    val anchorColorArgb: Int,               // marcador ORP: cada tema tiene el suyo (doc. 07 §1.1)
    val guideColorArgb: Int,
    val horizontalMarginDp: Int,
    val centerGuideVisible: Boolean,
    val columnCount: Int,
    val pacerEnabled: Boolean,              // marcapasos en lectura convencional — doc. 07 §2.4
    val pacerWpm: Int?,
    val timingSampleRate: Int,              // 1 de cada N: afecta a qué se puede auditar después

    // --- controles y sesión (doc. 07 §9): condicionan lo que el lector pudo hacer ---
    val maxWpm: Int,
    val wpmStep: Int,
    val hapticsEnabled: Boolean,
    val sessionMinutes: Int,
    val confidenceRatingEnabled: Boolean,

    // --- comprensión (fase 3, v4): sin la k no se recalcula la corregida por azar (doc. 04 §7.1) ---
    val questionsPerBlock: Int,             // 6 (doc. 10 §77d); -1 en las filas anteriores a la v4
    val optionCount: Int,                   // 4 (doc. 10 §75b); -1 en las filas anteriores a la v4

    // --- la página (fase 11, v12): lo que pinta el renglón además de la letra ---
    val lineHeightEm: Float,                // el interlineado pintado, en em; -1 = no se registró (anteriores a la v12)
    val justified: Boolean?,                // texto justificado; null = no se registró
    val hyphenated: Boolean?,               // palabras partidas con guion al final del renglón; null = no se registró
    val pageTurnAnimated: Boolean?,         // paso de página animado; null = no se registró

    // --- cómo se avanza por el texto (v13) ---
    val continuousScroll: Boolean?,         // el texto se desplazó en vez de pasar página; null = no se registró
)
```

**Qué añadió la fase 1 al snapshot.** Todo está desde la primera versión del esquema, sin migración. Del hueco G4: `numberExtraMillis`, `lexiconId`, la estrategia configurable (`orpCustomOffset`, `orpCustomMaxIndex`), el par A/B (`orpAbStrategyA`, `orpAbStrategyB`) y `readerTheme`. Del 18-09-2026: `anchorColorArgb` y `guideColorArgb`. De la auditoría del modelo de datos (19-09-2026): `maxWpm`, `wpmStep`, `hapticsEnabled`, `sessionMinutes` y `confidenceRatingEnabled`. Los parámetros de las estrategias que no están en uso se guardan igual: definen lo que la sesión *habría* hecho con ellas.

**Qué añadió la fase 3** (v4): `questionsPerBlock` y `optionCount`, con centinela `-1` en las filas anteriores, porque una sesión de la v3 no tenía preguntas y por tanto **no** tenía cuatro opciones: escribir un 4 sería afirmar una *k* que nadie usó, y con ella se corrige por azar (§4).

- **Colores.** `textColorArgb` y `backgroundColorArgb` ya no son ajustes: los cuatro colores se copian del tema del lector (`ReaderTheme`) al congelar. Cada tema tiene su ancla, ajustada a su fondo para pasar de 4,5:1; un color único no pasa de ~3,8:1 en el peor fondo.
- **A/B por frase (G4, G20).** Una frase entera se lee con la misma estrategia. Las frases van por pares, cada par tiene una de cada, y el orden dentro del par lo sortea `SplitMix64Random` con `orpAbSeed`. La estrategia de una frase depende de su índice de frase y de la semilla, no del orden de presentación, que un retroceso cambia; cada muestra guarda la suya (§2.4). El generador es del motor, porque la secuencia de `kotlin.random.Random` no está garantizada entre versiones de Kotlin. `orpAbSeed` solo tiene valor con el ORP activo y la estrategia `AB`; si no, es nulo.
- **Fuente.** Por defecto, Atkinson Hyperlegible Next, empaquetada con la app el 19-09-2026. La Mono es la condición de doc. 10 §110b. `SYSTEM` queda como opción y es la que guardaron las sesiones anteriores a esa fecha. Ajustes solo ofrece fuentes que están en el APK: una sin fichero congelaría en la sesión una fuente que no se dibujó.

**Qué añadió la fase 11** (v12, G588): `lineHeightEm`, `justified`, `hyphenated` y `pageTurnAnimated`, al final del snapshot y **sin valor por defecto en Kotlin**, como los demás: quien congela una sesión dice lo que se pintó. Hasta la v12 eran constantes del código que nadie guardaba; el lector cómodo deja elegirlos, y la regla 6 pide entonces que viajen con cada sesión. Van en `session` y en `session_step`, con el prefijo `cfg_`. Las filas anteriores llevan **centinela** y no el valor de entonces: `cfg_lineHeightEm = -1` (`LINE_HEIGHT_NOT_RECORDED`), como `cfg_questionsPerBlock` en la v4, y los tres booleanos nulos, «no se registró», que un booleano no puede decir de otro modo. Aquellas pantallas pintaron con 1,3 o 1,55 y sin justificar, pero escribirlo ahora sería afirmar una medida que nadie tomó. Lo que escribe cada constructor desde la v12:

| Quién congela | `lineHeightEm` | `justified`, `hyphenated`, `pageTurnAnimated` |
|---|---|---|
| `SessionConfigSnapshot.of`, el RSVP | 1,3 (`RsvpText.LINE_HEIGHT_EM`) | los tres falsos: una palabra sola no se justifica, no se parte y no pasa página |
| `asPaged`, la página de los modos 1 y 5 | 1,55 (`PagedText.LINE_HEIGHT_EM`) | los tres falsos: `pagedTextStyle` no justifica ni parte, y la página del modo 1 no anima su paso |
| `asComfort(comfort, marginDp)`, el lector cómodo | el elegido en «Aa» (1,4, 1,6 o 1,8) | los elegidos en «Aa» |

**`asComfort`** (`:core:model`, G586) es el paralelo de `asPaged` para la página cómoda, y existe por lo mismo: sin él la sesión guardaría la letra a 34 sp y el tema oscuro del RSVP de una página pintada a 19 sp en sepia. Congela el tema con sus cuatro colores, la letra, el tamaño, el interlineado, el justificado, los guiones, la animación y el **margen ya resuelto** por el lector (`marginDp`), que no siempre es el del ajuste: en una pantalla ancha el renglón lo limita el tope de unos 65 caracteres. Lo que la página cómoda no tiene se congela apagado —ni guía central ni ORP, guía de zonas 0, una palabra por fijación, una columna, sin marcapasos ni espaciado entre letras—, y la temporización y los umbrales se quedan como los dejó `of`. **Las teclas de volumen no van**: no cambian lo que se ve. Que la sesión cómoda esté fuera de la medida no la exime: lo congelado es lo pintado. «Aa» aplica los cambios en vivo mientras está abierto, y al cerrarlo, si algo cambió y había sesión, guarda el fragmento, la cierra sin completar y la siguiente página que cuente abre otra en la misma palabra, sin avisar (G12 sin diálogo).

**Qué añadió la v13**: `continuousScroll`, al final y sin valor por defecto, con centinela nulo en las filas anteriores, y por lo mismo que los cuatro de la v12: las sesiones cómodas de antes pasaban página, porque no había otra forma, pero un `false` sería deducirlo. Lo congelan `of` y `asPaged` a `false` —el RSVP y la página de los modos 1 y 5 no desplazan nada— y `asComfort` según `ComfortPreferences.pageTurn` (`PAGES` o `SCROLL`). Con el desplazamiento, además, **`pageTurnAnimated` se congela `false`** aunque el interruptor de la animación siga encendido: no hay ningún paso de página que animar, y lo congelado es lo pintado (`ComfortPreferences.animatesPageTurns`). Por lo mismo, ese interruptor no reabre la sesión mientras se desplaza (`ComfortPresentation.differsFrom`).

Los cuatro de la v12 **no entran en las columnas `cfg_*` del paquete** (§5): son apariencia, y viajan en `lectio-full.json`. El de la v13 sí entra, como `cfg_continuous_scroll`, detrás de `cfg_column_count`: no dice cómo se ve el texto sino cómo se recorre, y dos lecturas en páginas con el mismo `nominal_wpm`, una pasando página y otra desplazando, son lecturas distintas que nada más en el paquete separa. Y al comparar la configuración de dos lecturas de un experimento (`sameConditionAs`, `:domain`), un campo de estos que uno de los dos lados no registró no cuenta, para que una lectura de la v11 no parezca de otra condición por un centinela; la semilla del ORP tampoco cuenta.

**Lo que congela una lectura sobre página (fase 4, G79 y G83 de doc. 09 §11).** El snapshot describe lo que se presentó, no lo que dicen los ajustes. En los modos 1 y 5, `asPaged` congela la letra de la página —Atkinson Hyperlegible Next a 18 sp, con su espaciado— y no la del RSVP, la guía central apagada y una palabra por fijación, que sobre una página no se usa. En el modo 1, además, una fijación por renglón, guía 0 —o `ZONE`, el renglón resaltado, con marcapasos— y el marcapasos activado con su velocidad, o desactivado. El ORP se congela como está: sobre una página solo dice dónde iría un punto, y el nivel de guía ya dice si se pintó. Al volver de Ajustes, los dos snapshots se comparan ya pasados por `asPaged`, así que cambiar algo que no se ve no cierra la sesión. La letra del lector no sigue la escala del sistema (doc. 07 §10, G94): lo congelado es lo pintado.

**Una sesión, una configuración (G12 y G18, fase 1).** El lector presenta a partir del snapshot, nunca de los ajustes en vivo: lo que se guarda es, por construcción, lo que se presentó.

- **G12.** Cambiar un ajuste que el snapshot congela (ORP, temporización, fuente, tema, tope, paso, vibración…) cierra la sesión como incompleta y abre otra en la misma palabra y a la misma velocidad. Da igual que el cambio se haga desde el panel o en Ajustes: al volver al lector pasa por aquí. Cambiar el WPM no abre sesión, solo un segmento (§2.4). En vivo solo se aplican `minWpm` y las teclas de volumen, que no se congelan.
- **G18.** Una sesión retomada se presenta con **su** snapshot congelado, no con los ajustes de ahora, y arranca al WPM de su último segmento guardado. Si la tasa de refresco cambió, la sesión ya no describe el dispositivo: se cierra como incompleta y otra empieza en la misma palabra, a la misma velocidad y con el mismo snapshot. Si ahora está activo el ahorro de batería, se marca `powerSaveActive`.

### 2.4 Bloques y timing

Una sesión completa de 27 minutos son once **pasos** distintos (doc. 07 §7.1: los nueve bloques de su tabla, con el par y sus preguntas desdoblados; la fatiga y el resumen quedan fuera del plan). Cada uno con su propio modo y resultado. El bloque es la unidad del plan; cambiar el WPM no abre otro bloque, sino un segmento dentro de él (G1, fase 1).

En la fase 1 una sesión es la lectura RSVP de un texto. Un bloque se cierra al terminar el texto, al salir, al cambiar de sesión por G12 y al pasar a segundo plano (también al abrir Ajustes desde el lector); si no llegó a mostrar nada, no se guarda. Pasar a segundo plano es un punto de guardado (G17): cierra el bloque con la sesión abierta y otro sigue en el mismo ítem al volver, así que la sesión se puede retomar aunque el sistema mate la app. Un bloque nunca se guarda dos veces.

**Pasos y fragmentos (v7, fase 6).** Doc. 07 §7.1 quiere bloques con distinta configuración y distinto texto dentro de una sesión. Desde la v7 eso es un **paso** (`session_step`): el calentamiento, una lectura, un ejercicio, unas preguntas, cada uno con su texto, su trozo, su configuración congelada, su modo, su WPM, su papel, su estado y su resultado. Lo que esta sección llamaba bloque es desde entonces un **fragmento** de un paso: lo leído entre dos puntos de guardado (G17), con el paso en `stepIndex`; un paso de lectura interrumpido deja varios. Doc. 07 llama «bloque» a lo que aquí es un paso; en el código, `SessionStep*` es el paso y `*Block*` sigue siendo el fragmento.

**Toda sesión tiene pasos.** Una sesión `READING` tiene uno, el 0, y el repositorio lo mantiene como **espejo** de la sesión: `create` lo inserta, `update` lo pone al día, `close` lo cierra con ella —la misma transacción que suma la sesión a los totales del perfil (§2.8)— y `saveBlock` guarda el fragmento con `stepIndex = 0`, siempre en la misma transacción que la sesión (`SessionDao.insertWithSteps`, `updateMirrored`, `closeMirrored` y `saveBlockMirrored`). Del espejo salen de la sesión el modo, el estado —`DONE` si está cerrada, `PENDING` si no—, `forLevel` —si la planificó el programa de niveles—, el papel, el texto con su género y su dificultad, la configuración, `startedAt`, `completedAt` —su `endedAt`— y todos los resultados. Lo que la sesión no tiene —el tipo, los minutos, el WPM del plan, el ejercicio, las preguntas y los aciertos— se conserva del paso 0 que hubiera; si no había ninguno, el tipo sale del modo (`SessionStepRecord.kindFor`: el modo 2, el 3 y el 4, el suyo; el 6, `VISUAL_FIELD`; el 8, `TEST`; los demás, `REAL_TEXT`, que es como el lector etiqueta sus fragmentos) y lo demás queda vacío. Así el código que escribe una sesión de un texto no cambia, y las consultas que leen pasos —la biblioteca (§2.1), la ventana de retomar (§2.3), las guardas de los textos— ven igual esas sesiones que las que tienen plan.

Las sesiones con plan (`FULL`, `SHORT`, `BASELINE`) nacen con **todos** sus pasos, `PENDING`, en una transacción (`createWithSteps`), y no tienen espejo: sus pasos los escribe el dominio. `updateStep` y `updateSteps` sustituyen uno o varios, todos o ninguno (preparar las preguntas del paso 4 escribe a la vez las guardadas del paso de retención); `saveStepBlock` guarda un fragmento con su paso al día, en una transacción, como `saveBlock`, y con la sesión, si se le pasa, en la misma (`SessionDao.saveStepBlockAndSession`), y falla sin escribir nada si, releídos dentro de la transacción, el paso ya no está pendiente o la sesión ya se cerró —las dos filas se leen antes y se escriben enteras, y un guardado que llega tarde reabriría lo cerrado—: así suma `RecordStepBlock` cada fragmento a los agregados de su paso —los de su texto— y a los de su sesión, que son la suma de lo que añadió a sus pasos más sus pausas y cambios de velocidad, que el paso no guarda —la velocidad de la sesión no: con modos distintos, una media de WPM no describe ninguno (G90), así que el nominal se queda en el de partida y el conseguido en cero hasta que el cierre pone los del paso del nivel—; y `completeQuestionStep` escribe las respuestas, el paso de preguntas, el de lectura con su comprensión y, si lo hay, el de retención, todo o nada, y no escribe nada si el paso ya no estaba pendiente, para que completar dos veces no puntúe dos veces las mismas preguntas.

**`completeQuestionStep` es la única puerta de un paso de preguntas.** `ScoreAnswers` —el cuestionario de una lectura de un texto— guarda por su cuenta (`saveAnswers`) y **sin `stepIndex`**, que por defecto vale 0: quien lo reutilice para puntuar un paso no puede dejar que guarde, o las respuestas quedarían escritas dos veces y colgadas del paso 0 en lugar del paso de lectura por el que preguntan. El camino de los pasos es `PrepareStepQuestions` + `ScoreStepQuestions`, que llaman a `completeQuestionStep`; las reglas de escritura (`SessionWriteRules`, en Room y en los dobles) exigen que cada respuesta lleve el `stepIndex` de la lectura, su `delayBucket` y una de sus `questionIds`, y que el paso de preguntas llegue `DONE`.

```kotlin
@Entity(
    tableName = "session_step",
    primaryKeys = ["sessionId", "stepIndex"],
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = CASCADE)],
    indices = [Index("textId"), Index("segmentId"), Index("sessionId", "status")],
)
data class SessionStepEntity(
    val sessionId: String,
    val stepIndex: Int,
    // --- identidad y plan ---
    val kind: BlockKind,                    // WARMUP, FIXATION, VISUAL_FIELD, RSVP, RSVP_ORP, CHUNKED, REAL_TEXT…
    val mode: ReadingMode,
    val status: StepStatus,                 // PENDING | DONE | SKIPPED
    val skipReason: StepSkipReason?,        // por qué un SKIPPED no se hizo: SKIPPED_BY_READER | NOT_ENOUGH_ITEMS |
                                            // NO_QUESTIONS | SOURCE_NOT_DONE; null en los demás y en los migrados
    val plannedMillis: Long,                // los minutos orientativos de doc. 07 §7.1; 0 en los migrados
    val forLevel: Boolean,                  // su comprensión cuenta para el nivel; en los migrados, plannedBy = LEVEL_PROGRAM
    val role: String,                       // SessionRole por su nombre, o "UNKNOWN" como su sesión
    // --- lectura: nulos en los pasos que no leen; texto y trozo no son claves ajenas ---
    val textId: String?,
    val segmentId: String?,
    val textGenre: TextGenre?,
    val textDifficultyScore: Double?,       // la del TEXTO entero, como en session
    val segmentDifficultyScore: Double?,    // la del TROZO que lee, que es con la que se equiparan dos
                                            // lecturas: un libro no es homogéneo (§2.1). null = no se
                                            // congeló y lo que hay es la del texto (migrados y espejos)
    val difficultyFormulaId: String?,       // la misma fórmula para las dos dificultades
    val targetWpm: Int?,                    // el WPM que fijó el plan; null sin ritmo impuesto y en los migrados
    // --- ejercicio y preguntas ---
    val drillType: DrillType?,
    val aboutStepIndex: Int?,               // el paso de lectura del que pregunta
    val delayBucket: DelayBucket?,
    val questionCount: Int?,                // cuántas enseña
    val questionSetId: String?,             // el de la primera de questionIds, que es la referencia: la línea
                                            // base junta dos variantes y cada pregunta dice la suya
    val questionIds: List<String>,          // JSON; vacío hasta que se preparan
    // --- resultado: se escribe al terminar; en los migrados, copia de la sesión ---
    val startedAt: Instant?,
    val completedAt: Instant?,              // cuenta como actividad para retomar (§2.3)
    val completed: Boolean,
    val wordsPresented: Int,
    val charsPresented: Int,
    val syllablesPresented: Int,
    val activeMillis: Long,
    val nominalMillis: Long,
    val nominalWpm: Int,
    val achievedWpm: Double,
    val backtrackCount: Int,
    val timingValid: Boolean,
    val timingJitterP95Nanos: Long,
    val extractionQualityLow: Boolean,
    val excludedFromAnalysis: Boolean,
    val displayRefreshHz: Float?,           // con qué se presentó ESTE paso; null = no se anotó (los
    val powerSaveActive: Boolean?,          // migrados y los que no presentan)
    val comprehension: Double?,             // en un paso de lectura, la de sus preguntas (§2.5)
    val comprehensionCorrected: Double?,
    val effectiveWpm: Double?,
    val scoreFormulaId: String,
    val accuracy: Double?,                  // ejercicios
    // --- configuración congelada: en los pasos que no leen, copia de la de la sesión ---
    @Embedded(prefix = "cfg_") val config: SessionConfigSnapshot,
    // --- lectura de corrido (v11, fase 9): en el paso 0 de una sesión de un texto, espejo de la sesión ---
    val continuedToEnd: Boolean,            // la continuación que terminó su trozo (§2.3); false en la v10
    val sittingId: String?,                 // la tanda de corrido (§2.3); null si no la abrió una tanda
)
```

**`continuedToEnd` y `sittingId` en el paso (v11).** Van también aquí porque desde la v7 el progreso del libro se lee de los pasos (§2.1): las consultas que dicen qué trozos están leídos miran `completed = 1 OR continuedToEnd = 1` en `session_step`, no en `session`. En el paso 0 de una sesión de un texto las dos son espejo de la sesión (`SessionStepRecord.mirrorOf`), como todo lo demás. En los pasos de una sesión con plan no las escribe nadie: un paso no continúa otra lectura ni se lee de corrido.

El paso **no** repite `pauseCount` ni `speedAdjustCount` de la sesión: se cuentan en `interaction_event`, por fragmento. Una sesión con plan conserva sus pasos aunque se abandone a mitad, y **un paso lleva `textId` o `segmentId` solo si lee ese texto**: el calentamiento, los ejercicios y las preguntas los dejan nulos, porque las consultas de la biblioteca cuentan como lectura todo paso que nombre un texto (§2.1).

**`activeMillis` de un paso es lo que ese paso midió**, en los cuatro tipos: el tiempo de lectura, el de la pasada de un ejercicio, el del calentamiento y el de responder unas preguntas. Contar solo lo presentado habría dejado fuera el ejercicio, que es lo único que hoy se mide entero, y los totales del perfil se comerían media sesión sin decirlo.

**Con qué se presentó cada paso** (`displayRefreshHz`, `powerSaveActive`). La fila de la sesión guarda el refresco de su **primera** lectura, no el de «Entrenar», que abrió la sesión sin pedir el modo de más refresco; una pantalla de refresco adaptativo puede cambiar de tasa entre dos pasos, y por eso el dato va también en el paso. Nulos significan «no se anotó»: los pasos migrados y los que no presentan nada. En el paso 0 de la migración los dos se **copian de la sesión**, que es un hecho y no un centinela —hasta la v7 la sesión era el paso—, mientras que `segmentDifficultyScore` se queda **nulo**, porque deducirlo hoy de `text_segment` sería inventar lo que entonces no se congeló.

**Y una lectura de un texto sí congela la dificultad de su trozo** (auditoría del 02-10-2026). Una sesión de un texto —la lectura libre, la del modo 1 y la del programa, todas por `SessionLifecycle.start`— es una sesión de un paso, y la fila de la sesión no tiene dónde guardar la dificultad del trozo: solo tiene la del texto entero. Ahora la escribe su **paso 0**, en una segunda escritura justo detrás de crear la sesión, y las escrituras siguientes la conservan al rehacer el espejo (`SessionStepRecord.mirrorOf(session, previous)`). Importa porque es la dificultad con la que se equiparan dos lecturas, en «Comparación de modos» (doc. 07 §8.2) y en la consulta de §6: con `segmentDifficultyScore` nulo se cae al respaldo, la del libro entero, que en un libro no describe el trozo que se leyó, y las lecturas libres son la mayoría. **Las filas anteriores siguen con nulo**, como los pasos migrados y por el mismo motivo, así que lo que se compara con dificultad del trozo son las lecturas de aquí en adelante. Dos casos en los que sigue siendo nulo a propósito: el texto entero de la fase 1, que no tiene trozo, y una sesión cuyo proceso muere entre las dos escrituras, donde el nulo dice «no se congeló» y no falsea nada.

**Un paso saltado dice por qué** (`skipReason`, revisión de la tarea B de la fase 6): el reparto de doc. 06 §7 promete «`SKIPPED` con su motivo» y el resumen tiene que poder decir por qué no hay retención. `SKIPPED_BY_READER` es el calentamiento saltado; `NOT_ENOUGH_ITEMS`, un conjunto de cuatro ítems, que da 3 + 1 y ninguna retención; `NO_QUESTIONS`, un trozo para el que `PrepareQuestions` no devolvió ninguna (texto reservado, o ninguna pasó la puerta de calidad de doc. 06 §3.3), y `SOURCE_NOT_DONE`, unas preguntas sobre una lectura que no se completó. Nace con la v7, que no está publicada, así que no lleva centinela: los pasos migrados no se saltaron y quedan en null.

```kotlin
@Entity(
    tableName = "session_block",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = CASCADE)],
    indices = [Index("sessionId")],
)
data class SessionBlockEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val orderIndex: Int,
    val kind: BlockKind,                    // WARMUP, FIXATION, VISUAL_FIELD, RSVP, RSVP_ORP,
                                            // CHUNKED, REAL_TEXT, COLUMNS, DRILL, TEST
    val mode: ReadingMode,
    val startedAt: Instant,                 // reloj de pared: cuándo empezó y cuándo se cerró
    val endedAt: Instant,
    val nominalWpm: Int,                    // media ponderada de sus segmentos (G19)
    val achievedWpm: Double,
    val wordsPresented: Int,                // palabras distintas del bloque
    val charsPresented: Int,                // letras y cifras de esas palabras (doc. 04 §7.3)
    val syllablesPresented: Int,
    val itemsPresented: Int,                // ítems distintos que se vieron: palabras en RSVP, grupos en
                                            // modo agrupado; también pausas y trozos de palabra (G2, G3)
    val activeMillis: Long,
    val nominalMillis: Long,                // tiempo nominal de todo lo mostrado, repeticiones incluidas
    val backtrackCount: Int,
    val timingErrorMeanNanos: Long,         // media de |real − nominal|, sobre instantes absolutos (doc. 02 §2.3)
    val timingJitterP95Nanos: Long,         // p95 de |instante real − instante nominal|, sobre todos los segmentos
    val timingValid: Boolean,               // el p95 no pasó de 1,5 fotogramas (doc. 02 §2.3)
    val timingErrorSignedNanos: Long,       // media de real − nominal, con signo: un sesgo que el absoluto esconde
    val timingEventCount: Int,              // apariciones medidas: todas menos la primera de cada tramo
    val framePeriodNanos: Long?,            // el periodo de fotograma MEDIDO (v7): la mediana de los
                                            // intervalos, para compararla con el declarado. NO entra en
                                            // timingValid. null = no se midió (doc. 02 §2.3)
    val comprehension: Double?,             // bloques de lectura con preguntas propias: 0..1 bruta
    val comprehensionCorrected: Double?,    // corregida por azar; alimenta la escalera (doc. 04 §6.1)
    val accuracy: Double?,                  // solo en bloques de tipo drill/test
    val startWordIndex: Int,                // primera palabra del texto que cubrió el bloque (G13); -1 si ninguna
    val endWordIndex: Int,                  // última a la que llegó; -1 si ninguna
    val stepIndex: Int,                     // el paso del que es fragmento (v7); 0 en las filas anteriores, que es
                                            // un hecho: tenían un solo paso. Índice (sessionId, stepIndex)
)
```

**Por qué la comprensión también va por paso.** Una sesión completa tiene dos lecturas RSVP idénticas salvo por el ORP (doc. 07 §7.1) y el resumen muestra la comprensión de cada una. Con la comprensión solo a nivel de sesión, ese par no se podía guardar, y la escalera de la capa micro (doc. 04 §6.1) no tenía de dónde leer. Desde la v7 va en el **paso** de lectura (`session_step.comprehension`); las columnas de comprensión del fragmento existen desde la v1 y no las escribe nadie.

**Agregados del bloque (G13 y G19, fase 1).** `nominalWpm` es el WPM de cada segmento ponderado por el tiempo nominal que se mostró con él (`nominalMillis`), como en la sesión. `startWordIndex` y `endWordIndex` son la menor y la mayor de las palabras cuyo ítem inicial se vio: dicen qué pasaje se leyó y por dónde seguir al retomar, en la palabra siguiente a la mayor `endWordIndex` de la sesión (doc. 10 §103d). Un bloque que no empezó ninguna palabra (por ejemplo, porque solo mostró una pausa) guarda `-1` en los dos. El primer ítem de cada tramo del planificador define su origen y tiene error 0 por construcción: no entra en las estadísticas de timing, porque con muchos retrocesos diluiría el jitter. Un tramo empieza con el bloque, con cada salto y con cada cambio de velocidad: un segmento puede tener varios tramos, uno por salto. Al retomar, cada bloque guardado marca como vistas todas las palabras entre su `startWordIndex` y su `endWordIndex`, también las que se saltaron con →: solo se guardan los extremos.

```kotlin
/** Un segmento del bloque: lo leído a una velocidad (G1, fase 1). Cada cambio de WPM abre uno desde
 *  el ítem en curso. Los instantes de sus muestras y eventos son relativos a su comienzo. */
@Entity(
    tableName = "block_segment",
    primaryKeys = ["blockId", "segmentIndex"],
    foreignKeys = [ForeignKey(SessionBlockEntity::class, ["id"], ["blockId"], onDelete = CASCADE)],
    indices = [Index("blockId")],
)
data class BlockSegmentEntity(
    val blockId: String,
    val segmentIndex: Int,                  // 0, 1, 2… en orden
    val nominalWpm: Int,                    // el WPM pedido en este segmento
    val startItem: Int,                     // ítem del texto con el que empezó
    val wordsPresented: Int,                // palabras distintas cuyo ítem inicial se vio en el segmento
    val activeMillis: Long,                 // hasta que empieza el siguiente; el último, hasta el cierre
    val nominalMillis: Long,                // tiempo nominal de lo mostrado: el peso de nominalWpm
    val timingErrorMeanNanos: Long,
    val timingJitterP95Nanos: Long,
)
```

`speedAdjustCount` y los eventos `SPEED_UP`/`SPEED_DOWN` siguen contando los cambios de velocidad; el segmento dice además cuánto tiempo se leyó a cada una. Su comienzo en tiempo de bloque no se guarda: es la suma de los `activeMillis` de los anteriores, con precisión de milisegundo, y es lo que hace falta para situar en el bloque los instantes de sus muestras y eventos. No confundir con `TextSegment` (§2.1), un trozo del texto, que es a lo que apunta `session.segmentId`.

```kotlin
/** Muestreo del timing real. NO se guarda una fila por palabra: a 500 WPM y 30 min serían
 *  15.000 filas por sesión. Se guardan los ítems cuyo índice en el texto es múltiplo de N
 *  (`timingSampleRate`, por defecto 20), en cada aparición, más el 100 % de las apariciones
 *  cuyo instante real se desvió del nominal más de un fotograma.
 *  Vive en timing.db: blockId no es clave ajena, porque el bloque está en la otra base. */
@Entity(tableName = "presentation_sample", indices = [Index("blockId")])
data class PresentationSampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val blockId: String,                    // session_block.id de lectio.db; borrar el bloque no la borra
    val recordedAt: Instant,                // el endedAt del bloque: la fecha por la que se poda
    val segmentIndex: Int,                  // segmento (velocidad) al que pertenece (G1)
    val itemIndex: Int,                     // índice del ítem en el texto entero
    val wordIndex: Int,                     // palabra a la que pertenece; -1 en un signo anterior a la primera
    val itemChars: Int,
    val itemWords: Int,                     // palabras que empiezan en el ítem: 1 en una palabra, n en un
                                            // grupo o una zona (G69); 0 en pausas, signos y trozos que
                                            // siguen al primero. `itemChars`: en un grupo o una zona,
                                            // sus letras y cifras (§7.3 de doc. 04); en los modos 2 y 3,
                                            // el núcleo con sus signos internos («1.500» = 5), como desde
                                            // la fase 1: unificarlo mezclaría unidades dentro del modo 2
    val nominalDurationNanos: Long,
    val actualDurationNanos: Long?,         // null si no se midió: la cortó un salto o seguía en pantalla
    val nominalOnsetNanos: Long,            // instante nominal sin cuantizar, desde el inicio del segmento
    val onsetOffsetNanos: Long,             // instante real, desde el inicio del segmento y sin pausas
    val orpIndex: Int?,                     // qué letra se ancló, para auditar el algoritmo; null si se centró.
                                            // En un grupo o una zona, la letra dentro de su texto sin los
                                            // signos de apertura; en el modo 5, null si la guía no pinta punto
    val orpStrategyId: String?,             // con qué estrategia; con A/B, la de su frase; null si se centró
    val anchorRelaxed: Boolean,             // el ancla se desplazó porque la palabra no cabía — doc. 04 §3.2
)
```

```kotlin
@Entity(
    tableName = "interaction_event",
    foreignKeys = [ForeignKey(SessionBlockEntity::class, ["id"], ["blockId"], onDelete = CASCADE)],
    indices = [Index("blockId")],
)
data class InteractionEventEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val blockId: String,
    val segmentIndex: Int,                  // el segmento en curso; un cambio de WPM va en el que termina
    val atOffsetNanos: Long,                // desde el inicio del segmento
    val type: InteractionType,              // PAUSE, RESUME, BACK, FORWARD, SPEED_UP, SPEED_DOWN, RESTART,
                                            // REREAD_MARK (modo 1, doc. 10 §58c)
    val wordIndex: Int,                     // la palabra en curso al ocurrir
    val valueAfter: Int?,                   // SPEED_UP/DOWN: el WPM resultante; BACK, FORWARD y RESTART:
                                            // la palabra de destino (G19); null en PAUSE y RESUME
)
```

`valueAfter` tiene dos sentidos según el tipo. En un cambio de velocidad es un WPM; en un salto, un índice de palabra. Las pausas que cuentan son las del usuario y las de pasar a segundo plano; el panel y los diálogos paran el reloj, pero no son interacciones (G16, fase 1).

**El modo 1 (fase 4, G84, G85 y G88 de doc. 09 §11).** Guarda un solo bloque `REAL_TEXT` por lectura, para que las marcas de relectura tengan de qué colgar. Sus palabras y su tiempo son los de quien lee hasta «he terminado», sin el tiempo en segundo plano (doc. 10 §104b), con o sin marcapasos. Lo que no se midió no se hace pasar por medido: **sin marcapasos** el bloque y la sesión guardan `nominalWpm = 0` —sin velocidad pedida— y `nominalMillis = 0`, el bloque `itemsPresented = 0` y `timingEventCount = 0`, y los dos `timingValid = true`, porque no hubo presentación que pudiera ir mal; el recuento de eventos a cero es lo que lo distingue de un timing medido y válido. **Con marcapasos** (`CONVENTIONAL_PACED`), el bloque lleva su velocidad, lo que resaltó y su informe de timing, y la sesión hereda la velocidad, el tiempo nominal, el p95 y `timingValid`: un marcapasos a saltos deja la sesión fuera del análisis. El bloque tiene **siempre un segmento, el 0**, que es el que nombran las marcas; con marcapasos lleva además sus muestras de `presentation_sample`, las mismas que el lector, para poder auditar por qué quedó fuera. Los retrocesos, las pausas y los cambios de velocidad no se aplican: el modo no los tiene. Una marca es un `REREAD_MARK` con `wordIndex` = la primera palabra de la página a la vista, que es todo lo que se sabe sin eye tracking, y `valueAfter = null`; no suma a `backtrackCount`, que significaría dos cosas según el modo. Una sesión del modo 1 **no se retoma**: salir sin terminar la cierra como incompleta, y la que quedó abierta al morir la app se cierra en `SessionLifecycle.resumable`.

**El periodo de fotograma medido (v7, fase 6).** `timingValid` compara instantes reales contra una línea temporal cuantizada **con el periodo declarado**, así que un display que va a otro ritmo del que dice puede salir impecable: si la razón es entera, cada instante cuadra y el error es cero, pero los milisegundos de cada ítem no son los que se cree. `framePeriodNanos` guarda la mediana de los intervalos entre fotogramas del fragmento, sin los que cruzan una pausa, precisamente para poder compararla con el declarado de la sesión. **No entra en `timingValid` ni en `excludedFromAnalysis`**, que siguen significando lo mismo que en la fase 1: es evidencia escrita, y quién la usa para excluir lecturas lo decide la fase 8. Es nulo cuando no se midió: las filas anteriores a la v7, el modo 1 sin marcapasos —que no presenta nada— y lo que no dio bastantes intervalos. En los ejercicios la misma comprobación **sí** decide, sobre las fijaciones de la pasada: `drill_result.timingValid` (doc. 04 §8.1).

**Dos bases, escritura no atómica (fase 1).** `presentation_sample` vive en su propia base, `timing.db`, y no en `lectio.db` (§5.1). `RoomSessionRepository.saveBlock` escribe primero, en una transacción de `lectio.db`, la sesión al día, el bloque, sus segmentos y sus eventos. Después escribe las muestras en `timing.db`. Dos bases no comparten transacción: si la app muere entre las dos escrituras, el bloque queda sin muestras, nunca al revés. Perder las muestras no pierde el timing del bloque: el error medio, el jitter y su validez van en `session_block`.

**Poda** (doc. 10 §29b): las filas de `presentation_sample` se borran a los 6 meses, por `recordedAt`, sin cruzar bases (`TimingDao.pruneRecordedBefore`). Son el 90 % del volumen y solo sirven para validar la sesión; los agregados de `session_block`, las respuestas y la fatiga se conservan siempre. **Sin hacer en la fase 1:** ninguna tarea programada llama todavía a la poda.

**Los retrocesos son el dato caro de este proyecto.** Schotter et al. (2014) (doc. 01 §2.4) indican que las regresiones sostienen la comprensión. Sin eye tracking no podemos medir regresiones oculares, pero **sí** podemos medir cuántas veces el usuario pulsa ← porque no ha entendido algo. Es un indicador tosco y voluntario, pero es el único que tenemos y por eso se registra con el índice de palabra exacto: `wordIndex` dice desde dónde y `valueAfter` hasta dónde. Permite saber *qué* pasaje se releyó.

### 2.5 Preguntas y respuestas

```kotlin
@Entity(tableName = "question_set", indices = [Index("segmentId"), Index("segmentHash")])
data class QuestionSetEntity(
    @PrimaryKey val id: String,
    val segmentId: String?,
    val segmentHash: String,                // TextSegment.contentHash: reutiliza preguntas si el texto se
                                            // reimporta. Con el hash del texto entero, la caché devolvería
                                            // preguntas de otro capítulo del mismo libro
    val generatorId: String,                // CURATED | LOCAL_HEURISTIC | REMOTE_LLM (el modelo del PC, fase 9)
                                            // | ONDEVICE_LLM, que no escribe nadie: salió del plan en la fase 9
    val generatorVersion: String,           // en los conjuntos del libro, con su marca: ver abajo
    val qualityTier: QualityTier,           // A (revisado por una persona: el corpus; promover un conjunto
                                            // generado salió del plan en la fase 9) | B (LLM remoto) |
                                            // C (heurístico local) | D (LLM en dispositivo, sin uso)
    val variant: String?,                   // "A" | "B" | "C" en el corpus curado; null en el resto
    val createdAt: Instant,
    val language: String,
)

@Entity(tableName = "question", indices = [Index("questionSetId")])
data class QuestionEntity(
    @PrimaryKey val id: String,
    val questionSetId: String,
    val orderIndex: Int,
    val type: QuestionType,                 // LITERAL, MAIN_IDEA, INFERENCE, CAUSAL, DETAIL, RETENTION
    val stem: String,
    val options: List<String>,              // TypeConverter a JSON. Las de ordenar acontecimientos
                                            // guardan cuatro órdenes candidatos (doc. 06 §3.1)
    val correctIndex: Int,
    val optionCount: Int,                   // para la corrección por azar: 1/k
    val sourceCharStart: Int?,              // dónde está la respuesta en el texto
    val sourceCharEnd: Int?,
    val isTrap: Boolean,                    // pregunta cuya respuesta NO está en el texto
    val discriminationHint: Double?,        // proporción de acierto histórica → calidad del ítem
)

@Entity(tableName = "answer", indices = [Index("sessionId"), Index("blockId"), Index("questionId")])
data class AnswerEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val sessionId: String,
    val blockId: String?,                   // un fragmento, si quien responde lo sabe; null en todas las filas
                                            // hasta la v7: el cuestionario no lo recibía
    val questionId: String,
    val selectedIndex: Int?,                // null = sin responder
    val isCorrect: Boolean,
    val responseMillis: Long,               // responder muy rápido es señal de adivinar
    val confidence: Int?,                   // 1..4, opcional: distingue saber de acertar
    val delayBucket: DelayBucket,           // IMMEDIATE, MIN_10, HOURS_24, DAYS_7
    val stepIndex: Int?,                    // el paso de LECTURA del que pregunta (v7); 0 en las filas anteriores
    val answeredAt: Instant?,               // reloj de pared (v7); null en las filas anteriores: no se registró
)
```

**Las respuestas cuelgan del paso de lectura (v7).** `stepIndex` es el paso de **lectura** del que preguntan, no el paso de preguntas: la inmediata y la de diez minutos sobre la lectura del bloque 4 de doc. 07 §7.1 llevan el mismo, y las distingue `delayBucket`. Las filas anteriores llevan 0, que es un hecho: eran de sesiones de un solo paso. `answeredAt` es nulo en ellas, porque no se registró; desde la v7 ninguna fila nueva queda sin él: si quien guarda no lo da, se pone el instante de guardarla, que es el de entregar el cuestionario. Las respuestas de un paso de preguntas se escriben con el paso en una transacción (`SessionDao.completeQuestionStep`, §2.4).

**Las preguntas de un paso (fase 6).** Un paso `TEST` guarda las que enseña al llegar a él, no al planificar: `questionIds` en su orden, con la trampa si le toca; `questionSetId`, el conjunto de la primera; y `questionCount`, las que puntúan de verdad, que pueden ser menos de las que pidió el plan. Las de la retención a 10 minutos las escribe el paso inmediato, en la misma escritura, con el reparto 3 + 3 de doc. 06 §7. Las respuestas de un paso llevan el `stepIndex` de la lectura, el `delayBucket` del paso y su `answeredAt`, y `blockId` nulo: lo que las ata a una lectura es `stepIndex`. La comprensión de las inmediatas va al paso de lectura, con su velocidad efectiva; la del paso de preguntas, a él, sin velocidad efectiva (`scoreFormulaId = "NONE"`) y **siempre fuera del análisis** (`excludedFromAnalysis = true`): la observación es la lectura (doc. 04 §6.6), y así una consulta de «pasos con comprensión y dentro del análisis» —los máximos del perfil, las estadísticas— no cuenta como lectura una retención ni dos veces las inmediatas. La de 10 minutos no pasa por `retention_probe`: no hay que programarla, porque llega dentro de la sesión; la tabla es de las de 24 h y 7 días (fase 7).

**Los conjuntos del libro (fase 9).** Las preguntas que escribe el modelo del PC se guardan como cualquier conjunto generado, en `question_set` y `question`, y lo que las distingue está en la fila: `generatorId = REMOTE_LLM`, `qualityTier = B`, `variant` nulo, `segmentId` el trozo o el capítulo del que salen —nulo en las del libro entero, que no es ningún segmento, con `segmentHash` igual al `contentHash` del texto— y una `generatorVersion` que lleva **la marca del nivel y el texto**: `"<prompts>/<modelo>@<textId>+book-<nivel>"`, por ejemplo `ollama-p1/qwen3.5:9b@<textId>+book-chunk` (`BookQuestionMarks.versionOf`, en `:qgen:api`). Las dos cosas van en la versión porque el identificador de un conjunto sale de `generatorId:generatorVersion:segmentHash:variant`, y la versión es lo único de ahí que separa lo que el hash no separa: **el nivel**, porque en un texto de un solo trozo el hash del trozo, el del capítulo y el del libro pueden coincidir y serían un solo conjunto; y **el texto** (revisión adversarial de la fase 9), porque dos textos pueden tener un trozo idéntico, y con un solo conjunto `persist` lo reescribiría con el `segmentId` del segundo y el cuestionario del primero perdería esas preguntas para siempre. Acaba guardado dentro del identificador de cada conjunto, así que la forma no cambia. `BookQuizDao` busca la marca `+book-` con un `LIKE`, que es la misma condición que `BookQuestionMarks.isBookSet`: las dos copias las ata un test del repositorio.

La marca es también **lo que las deja fuera de todo lo que mide**. La caché de conjuntos del resolutor descarta los marcados del libro y los de una sonda (`+retention-`) **antes** de quedarse con el primero —filtrar después dejaba que uno que no vale escondiera uno que sí—, así que ninguna pregunta del modelo se sirve como inmediata ni mueve el adaptativo (doc. 10 §145); y como son calidad B, `findUnused`, que solo sirve A, no las da nunca a la línea base, a la transferencia ni a un experimento (regla 8). **Sus respuestas no van a `answer`**, sino a `book_quiz_item` (§2.11). Las de idea principal (`MAIN_IDEA`) no llevan nunca evidencia, y las de capítulo y de libro, escritas sobre resúmenes, tampoco: sus `sourceCharStart` y `sourceCharEnd` van nulos; en las de trozo son offsets sobre el cuerpo del trozo sin `trim` (doc. 06 §2.2).

**Sobre `confidence`.** Es opcional y desactivable, pero cambia lo que se puede medir: un acierto con confianza baja es probablemente azar. Con cuatro opciones, el 25 % de aciertos por azar contamina las comparaciones entre condiciones justo en el rango donde interesa mirar (comprensión del 60–80 %). Registrar la confianza y el tiempo de respuesta permite filtrarlo.

```kotlin
@Entity(tableName = "retention_probe", indices = [Index("originSessionId")])
data class RetentionProbeEntity(
    @PrimaryKey val id: String,
    val originSessionId: String,
    val scheduledFor: Instant,
    val completedAt: Instant?,
    val delayBucket: DelayBucket,
    val score: Double?,
    val questionSetId: String,
    val notifiedAt: Instant?,               // WorkManager
)
```

### 2.6 Fatiga

```kotlin
@Entity(tableName = "fatigue_report")
data class FatigueReportEntity(
    @PrimaryKey val sessionId: String,
    val visualFatigue: Int,                 // 0..10; los deslizadores empiezan vacíos (doc. 10 §136b)
    val mentalFatigue: Int,
    val perceivedDifficulty: Int?,          // null = no se preguntó: la sesión corta pide dos escalas (doc. 07 §7.2)
    val concentration: Int?,
    val subvocalization: Int?,              // 0..10, en los modos de una palabra o un grupo cada vez (palabra a
                                            // palabra y grupos: el modo 4 es RSVP de grupos, G67) — doc. 01 §2.8
    val note: String?,
    val recordedAt: Instant,
    val secondsSinceSessionEnd: Long,       // si se rellena 3 h después, el dato vale menos
)
```

Nace en la **v6** (fase 5), una fila por sesión, con `sessionId` como clave y sin clave ajena, como el resto de tablas que apuntan a `session`. Las dos escalas que la sesión corta no pregunta (doc. 10 §135d) van nulas: con los deslizadores vacíos hasta que se tocan no hay ningún número honesto que escribir ahí. Se decidió mientras la tabla nacía vacía, porque pasar una columna de `NOT NULL` a nula con filas encima obliga a recrear la tabla en otra versión. Guardar dos veces la misma sesión sustituye el informe (`REPLACE`): si la app muere entre guardar y volver, `secondsSinceSessionEnd` dice cuándo se rellenó el que quedó.

### 2.7 Estado adaptativo

```kotlin
/**
 * Un bucket por perfil × familia de modo × familia de género (doc. 10 §92b: 4 × 4 = 16, y no
 * 10 × 10, porque con cien buckets ninguno llegaría a las 8 observaciones que pide la curva).
 * El estado es el que sobrevive entre sesiones.
 */
@Entity(tableName = "adaptive_state", primaryKeys = ["profileId", "modeFamily", "genreFamily"])
data class AdaptiveStateEntity(
    val profileId: String,
    val modeFamily: ModeFamily,             // WORD_BY_WORD | CHUNKED | PACED_PAGE | FREE_PAGE
    val genreFamily: GenreFamily,           // NARRATIVE | INFORMATIVE | ARGUMENTATIVE | SPECIALIZED

    // el prior desde el que se ajusta la curva en cada actualización (doc. 04 §6.2): sin él el
    // estado no es reproducible, porque el prior de un bucket con línea base no es el de la configuración
    val priorAsymptote: Double,
    val priorW50: Double,
    val priorSlope: Double,

    // curva psicométrica ajustada: comprensión ≈ f(wpm) — doc. 04 §6
    val w50: Double,                        // WPM con comprensión = punto medio
    val slope: Double,
    val asymptote: Double,                  // comprensión máxima alcanzable por este usuario/género
    val fitConfidence: Double,              // 0..1, sube con el número de observaciones
    val observationCount: Int,

    val currentTargetWpm: Int,
    val sustainableWpm: Int,                // máx. WPM con comprensión predicha ≥ objetivo
    val sustainableWpmError: Int,           // el «±» de doc. 07 §7.4 (doc. 10 §125b): error típico por el método delta
    val plateauDetected: Boolean,
    val plateauWpm: Int?,
    val lastComprehension: Double?,         // BRUTA, de la última sesión válida del bucket; la lee fallbackAdjust
                                            // (doc. 04 §6.3): los umbrales se comparan en bruta (doc. 10 §175a)
    val consecutiveHighComprehension: Int,
    val consecutiveLowComprehension: Int,
    val sessionsSinceProbe: Int,            // el sondeo es «una de cada cinco sesiones» (doc. 04 §6.5): un contador
    val fatigueCap: Int?,                   // tope impuesto por fatiga alta reiterada (doc. 04 §6.4)
    val updatedAt: Instant,
)

/**
 * Un ajuste del controlador, una fila por sesión y bucket: lo que hace reconstruible cada decisión
 * y de donde sale la serie de la velocidad sostenible (§6). Guardada y no recalculada: el
 * controlador cambia de fórmula con las fases, y sin esta tabla la serie de hace seis meses saldría
 * con la fórmula de hoy. «Una fila por sesión y bucket» lo impone un índice único.
 */
@Entity(
    tableName = "adaptive_update",
    indices = [
        Index(value = ["sessionId", "profileId", "modeFamily", "genreFamily"], unique = true),
        Index("profileId", "modeFamily", "genreFamily", "recordedAt"),
    ],
)
data class AdaptiveUpdateEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val profileId: String,
    val modeFamily: ModeFamily,
    val genreFamily: GenreFamily,

    // lo observado en la sesión; nulo cuando no aportó observación (sin comprensión medida o excluida)
    val observedWpm: Double?,               // en el eje de su familia (§6): nominal con ritmo impuesto, real en FREE_PAGE
    val observedComprehensionRaw: Double?,
    val observedComprehensionCorrected: Double?,
    val observationWeight: Double,          // respuestas que puntúan (sin la trampa, ventana inmediata)

    // la decisión
    val reason: String,                     // el nombre del AdjustmentReason del motor, como scoreFormulaId guarda un id
    val targetBefore: Int,
    val targetAfter: Int,
    val sustainableWpm: Int?,
    val sustainableWpmError: Int?,
    val fitConfidence: Double,
    val observationCount: Int,
    val curveActive: Boolean,               // si mandó la curva o todavía las reglas de doc. 04 §6.3
    val plateauDetected: Boolean,
    val probeNext: Boolean,
    val probeWpm: Int?,                     // a qué WPM va el sondeo que probeNext anuncia; la sesión siguiente lo lee
    val fatigueAdvice: String,              // nombres de enum separados por coma, "" si ninguno (como text.cleanersDisabled)
    val plateauAdvice: String,              // igual; CHANGE_LEVER lleva la palanca y los valores: CHANGE_LEVER:GUIDE_LEVEL:2:1
    val recordedAt: Instant,
)
```

**Qué cambió respecto al esbozo** (fase 5, v6). La clave es el bucket por familias, no el modo y el género. `lastComprehension` guarda la **bruta**: el esbozo decía «corregida», pero es la que `fallbackAdjust` compara con los umbrales, y los umbrales son brutos (doc. 10 §175a). `sessionsSinceProbe` sustituye a `lastProbeAt`, porque el sondeo se decide por contador y no por fecha. Y aparecen el prior, `sustainableWpmError` y `adaptive_update`, que el esbozo no tenía. La racha de fatiga de doc. 10 §137 **no** está en el bucket: la fatiga se declara por sesión y es una sola serie de la persona, así que la racha va en `user_profile.fatigueStreak` (§2.8); guardada por bucket sería un hecho global replicado en dieciséis filas.

Las dos escrituras del cierre de una sesión —el ajuste y el estado— van en una sola transacción (`AdaptiveDao.applyOutcome`), con el ajuste primero: si la app muere entre las dos, el estado no avanza sin la fila que lo protege, y el índice único impide que repetir el cierre encadene dos `targetBefore → targetAfter` que no ocurrieron. El **historial** con el que el controlador reajusta es lo que el controlador vio —las sesiones con fila observada en esta tabla, en orden de `recordedAt`—, no todas las sesiones medidas del bucket: las anteriores a la v6 no entran en la curva por sí solas; entran cuando el barrido de pendientes las aplica, en orden, la primera vez que corre en la v6 (no al arrancar la app: doc. 02 §2.2). `recordedAt` es el instante **del ajuste**, no el de la sesión: las de las fases 1–4 que esa primera pasada aplica llevan todas casi el mismo instante, y para situar un punto en el tiempo se cruza con `session.startedAt`. A igual `recordedAt`, el orden es el de guardado (`rowid`), que es el de aplicación.

### 2.8 Ejercicios, niveles, perfil

```kotlin
@Entity(tableName = "drill_result", indices = [Index("completedAt"), Index("drillType"), Index("sessionId")])
data class DrillResultEntity(
    @PrimaryKey val id: String,
    val sessionId: String?,                 // la sesión con plan de la que es un paso; null en la práctica libre
    val stepIndex: Int?,                    // no son claves ajenas, como en answer
    val drillType: DrillType,               // ODD_ONE_OUT, TARGET_DETECTION, NUMBER_FLASH, LETTER_FLASH,
                                            // COUNTING, WORD_GROUP_FLASH, VISUAL_FIELD, COLUMN_SWITCH
                                            // AGREEMENT, SCATTERED_SERIES (docs/04 §8.2–§8.3, 21-10-2026):
                                            // al final, por su nombre y sin migración
    val level: Int,
    val seed: Long,                         // la de los estímulos: con wordPoolId, los reproduce
    val wordPoolId: String,                 // de qué lista salieron las palabras (P7)
    val configJson: String,                 // el DrillConfig congelado
    val frameNanos: Long,                   // el periodo de fotograma declarado: las exposiciones van en fotogramas
    val displayRefreshHz: Float,
    val deviceModel: String,                // como en session: la práctica libre no tiene sesión (§5.1)
    val appVersionCode: Int,                // la versión que estimó el umbral; solo distingue código desde la 2:
                                            // hasta el 07-10-2026 todas dan 1 (§2.3, G545)
    val fixationFrames: Int,
    val maskFrames: Int,
    val trialCount: Int,                    // TODOS los ensayos, marcados incluidos: las filas de drill_trial
    val correctCount: Int,                  // aciertos de los que cuentan (los no marcados)
    val staircaseTrialCount: Int,           // los que cuentan y MUEVEN la escalera (drill_trial.drivesStaircase;
                                            // en el campo visual, los que no fueron a la izquierda)
    val staircaseCorrectCount: Int,         // sus aciertos: esta tasa es la que lee la regla de parada (doc. 04 §8)
    val flaggedCount: Int,                  // ensayos repetidos porque su exposición no fue la pedida
    val meanResponseMillis: Double,
    val thresholdEstimate: Double?,         // umbral de la escalera al 80 %, en las unidades del parámetro; null = sin umbral
    val thresholdUnit: String,
    val thresholdMillis: Double?,           // si el parámetro es una exposición
    val thresholdCensoring: String,         // NONE | AT_FLOOR («≤ suelo») | AT_CEILING («≥ tope»)
    val censoredAtHardEnd: Boolean,         // censurado en el extremo difícil: lo que la regla de niveles lee
                                            // para subir (para detener lee los dos recuentos de arriba)
    val countedReversals: Int,              // reversiones promediadas; pocas dan «sin umbral»
    val stopReason: String,                 // MAX_TRIALS | MAX_REVERSALS | TOO_MANY_FLAGGED | STOPPED_EARLY
    val accuracy: Double,                   // correctCount / (trialCount − flaggedCount); 0 sin ninguno. Es el
                                            // acierto de la pasada, el que se enseña, NO el que decide la parada
    val timingValid: Boolean,               // el periodo medido en las fijaciones coincide con el declarado
    val powerSaveActive: Boolean,           // el ahorro de batería estaba activo: la práctica libre no
                                            // tiene paso del que sacarlo, como deviceModel y appVersionCode
    val eccentricityDeg: Double?,           // NO es un resultado: campo visual, el tope de la escalera (lo que cabe
                                            // en la pantalla); columnas, su separación; ambos en grados
    val eyeDistanceMethod: EyeDistanceMethod?, // USER_ENTERED | FRONT_CAMERA: no se comparan entre sí (doc. 04 §8)
    val eyeDistanceCm: Double?,
    val startedAt: Instant,
    val completedAt: Instant,
)

@Entity(
    tableName = "drill_trial",
    primaryKeys = ["drillResultId", "trialIndex"],
    foreignKeys = [ForeignKey(DrillResultEntity::class, ["id"], ["drillResultId"], onDelete = CASCADE)],
)
data class DrillTrialEntity(
    val drillResultId: String,
    val trialIndex: Int,
    val parameterValue: Double,             // el valor del parámetro de la escalera en el ensayo
    val stimulus: String,                   // descripción legible y reproducible
    val expected: String,
    val given: String?,                     // null = sin respuesta
    val isCorrect: Boolean,
    val responseMillis: Long,               // medido con nanoTime
    val plannedStimulusFrames: Int,
    val shownStimulusFrames: Int,
    val stimulusNanos: Long,
    val maskNanos: Long,
    val flagged: Boolean,                   // la exposición no fue exactamente la pedida: no cuenta y se repite
    val flagReason: String?,
    val eccentricityDeg: Double?,
    val side: String?,                      // LEFT | RIGHT | CENTER
    // movió la escalera, o la habría movido de no estar marcado: lo que decidió el motor, no lo que se
    // deduzca del lado. staircaseTrialCount son los no marcados con esta marca
    val drivesStaircase: Boolean,
)

@Entity(tableName = "level_progress")
data class LevelProgressEntity(
    @PrimaryKey val levelId: Int,           // 1..9
    val unlockedAt: Instant?,
    val completedAt: Instant?,
    val sessionsCompleted: Int,
    val bestComprehension: Double?,
    val bestSustainableWpm: Int?,
)

@Entity(tableName = "user_profile")
data class UserProfileEntity(
    @PrimaryKey val id: String,
    val createdAt: Instant,
    val displayName: String?,
    val baselineWpm: Int?,                  // medido en lectura convencional, sesión de línea base
    val baselineComprehension: Double?,
    val baselineMeasuredAt: Instant?,
    val currentLevel: Int,
    val maxWpmEverRecorded: Int,
    val bestComprehension: Double?,
    val totalSessions: Int,                 // cerradas, completas o no, salvo las de lectura en páginas (v12)
    val totalActiveMillis: Long,
    val totalWordsProcessed: Long,
    val preferredWordsPerFixation: Int,     // -1 = no se preguntó: así nace la fila; lo del usuario está en los ajustes
    val fatigueStreak: Int,                 // sesiones seguidas con fatiga visual > 7 (doc. 10 §137): de la persona, no del bucket
)
```

**Los ejercicios (v7, fase 6).** `drill_result` y `drill_trial` nacen vacías con la v7 y van en `lectio.db`, no en `timing.db`: son la medida, no una auditoría del timing. `FLASH_RECALL`, que este documento listaba, no correspondía a ningún ejercicio y al «Recuento» de doc. 07 §5 le faltaba el suyo: nace `COUNTING` en su lugar, con su escalera sobre la longitud de la serie y su pantalla, como los otros siete (doc. 04 §8.1, doc. 07 §5). Una pasada se escribe **una vez, entera, al terminar**, con sus ensayos —los marcados también— y, si es un paso de una sesión con plan, su fragmento y el paso `DONE`, en una transacción (`DrillDao.saveRun`); no se escribe nada si el paso ya no estaba pendiente. Un ejercicio interrumpido no deja nada y se repite entero. La distancia ojo-pantalla va en cada resultado, con su método, y no en `SessionConfigSnapshot` (§3).

**Lo que dice cada número de una pasada** (revisión de la tarea B de la fase 6). `trialCount` son **todos** los ensayos, marcados incluidos —tantos como filas en `drill_trial`, que es lo que escribe `:engine:drills`—, y los que cuentan son `trialCount − flaggedCount`; `accuracy` es `correctCount` entre esos, y es el acierto que se **enseña**, no el que decide la parada de la progresión. De los que cuentan, los que además **mueven la escalera** van aparte, en `staircaseTrialCount` y `staircaseCorrectCount` (los ensayos con `drill_trial.drivesStaircase`; en el campo visual, los que no fueron a la izquierda): su tasa es la que lee la regla de parada de niveles, porque el 70 % de doc. 07 §4 está calibrado contra una escalera que converge al 80 % y no contra una media de dos condiciones (doc. 04 §8 y §8.1). Van en recuentos y no en tasa para poder comprobarlos exactos contra las filas y para distinguir «no hay tasa» de un cero: con `staircaseTrialCount = 0` la pasada no detiene nada, y ni el resumen ni la regla fingen un 0 %. El repositorio comprueba los cinco recuentos contra los ensayos antes de guardar (`SessionWriteRules.requireDrillRun`), así que no pueden divergir. Un umbral que toca un extremo de la rejilla **no es una medida**: `thresholdEstimate` es entonces el extremo y `thresholdCensoring` lo dice, como pide doc. 04 §8.1 («el umbral que toca un extremo se devuelve censurado»); `censoredAtHardEnd` es el dato con que la regla de niveles del ejercicio decide subir, y va aparte porque qué extremo es el difícil depende del parámetro (con exposiciones, el suelo; con cantidades y grados, el tope). `eccentricityDeg` tampoco es un resultado: en el campo visual es el tope de la escalera, lo que cabe en la pantalla a esa distancia, y en las columnas la separación entre ellas. `deviceModel` y `appVersionCode` van en cada pasada porque la práctica libre no tiene sesión de la que sacarlos: cambiar de móvil corta la serie de umbrales (§5.1). `appVersionCode` es el de la app con la que se hizo la pasada —una interrumpida no deja nada, así que no puede cruzar una actualización—, y en las pasadas anteriores al 07-10-2026 es 1 sea cual sea el código que las midió (§2.3). Las columnas nacen con la v7, que no está publicada, así que no llevan centinela.

**Las filas que nacen con la v6** (fase 5). `level_progress` nace con sus nueve filas y `user_profile` con la fila `"local"`, que es el `profileId` que todas las sesiones llevan desde la v1 (hueco G7). Las escribe la migración sobre una base que ya existía y `LectioDatabase.seed` —un `RoomDatabase.Callback` en `onCreate`— sobre una base nueva, con la misma consulta. Son **hechos calculados, no conjeturas** (§4): el nivel 1 con `unlockedAt` en el instante de la migración, que es cuando quedó disponible, y los demás cerrados; `createdAt` del perfil, cuándo empezó la primera sesión (abiertas incluidas) o el instante de la migración si no hay ninguna; los totales, sumados en SQL sobre las sesiones **cerradas**; `maxWpmEverRecorded`, el mayor WPM real redondeado **solo** de las sesiones con comprensión medida y dentro del análisis, porque un WPM sin su comprensión no es un resultado (regla 2), y 0 si no hay ninguna; `bestComprehension`, la mejor bruta de esas mismas; `fatigueStreak` a 0, que es un hecho, porque antes de la v6 no había informes de fatiga. La excepción es `preferredWordsPerFixation`, que no se deduce de ninguna sesión y llega con `-1`: el 1 por defecto sería justo «el valor por defecto actual» que §4 prohíbe. `maxWpmEverRecorded` no se enseña en ninguna pantalla: su comprensión es de otra sesión.

**Cómo se escriben** (cierre de la fase 5). El perfil **no se reescribe nunca entero**: cada escritura toca sus columnas en SQL —los totales se suman, los máximos se comparan con `MAX`, el nivel vigente y la racha de fatiga se fijan—, porque el cierre de una sesión, el barrido, `finish` y un cambio de nivel a mano pueden coincidir, y reescribir la fila con lo leído al principio perdía los cambios de los otros. Cerrar una sesión y sumar sus totales van en una transacción (`SessionDao.close`), y solo suman si la fila seguía abierta. Desde la v12, además, solo si quien cierra lo pide (`addToTotals`): una lectura en páginas se cierra **sin sumar** al tiempo, a las palabras ni a las sesiones, porque leer en páginas no es entrenar (G578). Lo decide `SessionLifecycle.finish` por el modo de la sesión, no la consulta, que no nombra ningún modo. Abrir el nivel siguiente, guardar el progreso del actual y subir el vigente van en otra (`LevelDao.commitProgress`): el vigente sube con una comparación en SQL (`WHERE currentLevel = :from`), y así repetir el cierre tras una bajada aceptada a mano no vuelve a subirlo. `level_progress.bestSustainableWpm` solo recoge la sostenible de sesiones que cuentan para el nivel y dejaron observación.

**La racha de fatiga y la lectura de corrido** (fase 9). `fatigueStreak` cuenta sesiones **seguidas** con fatiga visual alta, y el controlador la pone a cero con cada sesión que aplica sin informe de fatiga (`FatigueCap.nextStreak`): una racha tiene que estar medida, no supuesta. De corrido cada trozo es una sesión y ninguna pide la fatiga, así que una tanda deja la racha a cero, y tras ella «Entrenar» deja de ofrecer primero la sesión corta (doc. 10 §137). Se acepta así y el motor no se toca (doc. 04 §6, doc. 07 §7.1).

### 2.9 Experimentos

Tres tablas, las tres de la **v10** (fase 8, capa A), las tres **vacías al nacer**: ninguna columna nueva en ninguna tabla existente y ningún `ALTER TABLE`. Lo que sigue describe el esquema y no una función que se pueda usar: **ninguna pantalla escribe todavía en estas tablas**. El preregistro, el reparto de plazas, el calendario de las pruebas y el informe son las capas B y D de la fase (doc. 08 §8); hasta que lleguen, estas tres tablas existen y no tienen ni una fila.

```kotlin
@Entity(tableName = "experiment_run")   // sin índices: son un puñado de filas y las consultas las recorren
data class ExperimentRunEntity(
    @PrimaryKey val id: String,
    val templateId: ExperimentId,           // cuál de los cinco de doc. 08 §3
    val name: String,
    val hypothesis: String,                 // ★ se escribe ANTES de empezar, y en prosa libre. Ver doc. 08 §2
    val design: ExperimentDesign,           // WITHIN_SUBJECT_COUNTERBALANCED
    val arms: List<String>,                 // nombres de ReadingMode: un brazo es un modo de lectura (§2.2)
    val plannedSessionsPerArm: Int,         // 12 (doc. 10 §130b), sin parada anticipada
    val textAssignmentSeed: Long,           // reproducibilidad del contrapeso y del emparejamiento por dificultad
    val genre: TextGenre,                   // un experimento no mezcla géneros (doc. 08 §2)
    val targetWpm: Int,                     // el WPM de los brazos con marcapasos, congelado aquí
    val chunkWordsPerFixation: Int?,        // la palanca del experimento D; nulo en los que no la mueven
    val deviceModel: String,                // doc. 10 §14a: un experimento vale en un solo móvil
    val appVersionCode: Int,                // la del preregistro, no la de cada sesión, que lleva la suya;
                                            // 1 en todos hasta el 07-10-2026 (§2.3, G545)
    val startedAt: Instant,
    val endedAt: Instant?,
    val conclusion: String?,                // lo escribe el usuario, no la app, y es lo único reescribible
    @Embedded(prefix = "pred_") val prediction: PredictedOutcome,   // la predicción, estructurada: pred_*
)

@Entity(
    tableName = "experiment_slot",
    foreignKeys = [ForeignKey(
        entity = ExperimentRunEntity::class,
        parentColumns = ["id"], childColumns = ["runId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [
        Index(value = ["runId", "sessionIndex"], unique = true),
        Index(value = ["runId", "segmentId"], unique = true),
        Index(value = ["sessionId"], unique = true),
    ],
)
data class ExperimentSlotEntity(
    @PrimaryKey val id: String,
    val runId: String,
    val sessionIndex: Int,                  // su sitio en el orden del contrapeso ABBA (doc. 08 §3.1)
    val arm: String,                        // el modo que le toca a esta plaza
    val textId: String,
    val segmentId: String,                  // el trozo reservado para ella
    val sessionId: String?,                 // nulo hasta que una sesión la cumple
)

@Entity(tableName = "transfer_test", indices = [Index(value = ["sessionId", "stepIndex"], unique = true)])
data class TransferTestEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val stepIndex: Int,                     // el paso de lectura que es la prueba
    val probe: Int,                         // 1..4 de las seis de doc. 08 §4.1: ver abajo
    val textId: String,
    val segmentId: String,
    val referenceSegmentId: String?,        // el trozo de la prueba anterior de ese número, si había
    val difficultyDelta: Double?,           // la diferencia de dificultad de aquel momento
    val lengthRatio: Double?,               // y la razón de longitudes, también de aquel momento
    val matched: Boolean?,                  // nulo = no había con qué equiparar: ver abajo
)
```

**El preregistro nace bloqueado, y no hay borrador.** `hypothesis` y la predicción se escriben en «Empezar», con la fila, y no existe ningún momento en que fueran editables en la base: el DAO no tiene ni un `@Update` ni un `@Insert(REPLACE)`, y ninguna consulta escribe `hypothesis`, `pred_*`, `design`, `arms`, `textAssignmentSeed`, `genre`, `targetWpm`, `chunkWordsPerFixation`, `deviceModel`, `plannedSessionsPerArm` ni `startedAt`. Eso es el bloqueo, y no una pantalla que se niegue a editar. Es un preregistro casero y evita el "ya lo sabía" retrospectivo, que es la forma más fácil de que un experimento N=1 no sirva para nada. Lo único que se reescribe es `conclusion`, que es la interpretación del usuario y no una medida (doc. 10 §132b).

**Un experimento en curso como máximo, garantizado en un solo sitio.** Dos experimentos a la vez intercalarían condiciones y arruinarían los dos. El esquema no lo puede impedir —haría falta un índice parcial, que Room no declara—, así que lo garantiza la transacción que preregistra, mirando cuántas filas tienen `endedAt` nulo antes de escribir, y si ya hay uno **no escribe nada**: ni la fila ni una sola plaza.

**Los tres índices de `experiment_slot` compran invariantes y no velocidad.** Con `runId, sessionIndex` el reparto es idempotente; con `runId, segmentId`, **ningún texto se lee dos veces dentro de un experimento**; y con `sessionId` único —donde SQLite admite varios nulos—, **una sesión no puede cumplir dos plazas**. `runId` sí es clave ajena con `CASCADE`, porque una plaza no significa nada sin su experimento y las dos se escriben en la misma transacción; `textId` y `segmentId` **no lo son**, como en el resto de las tablas que apuntan a un texto: la plaza guarda lo que se planificó aunque el texto se quite después.

**Las plazas sin leer de los experimentos en curso reservan su trozo.** Es la única consulta de estas tablas que tendrá que leer otra cosa (el plan de entrenamiento, capa B): los `segmentId` de las plazas con `sessionId` nulo de los experimentos con `endedAt` nulo, y ni uno más. La plaza ya cumplida se excluye sola, porque su trozo está leído; y un experimento cerrado no reserva nada para siempre.

**Qué guarda y qué no `transfer_test`.** `probe` es **1..4** de las seis pruebas de doc. 08 §4.1, una fila por prueba y por paso de lectura. Las pruebas **5 y 6** —comprensión a 10 min y retención a 24 h— no son lecturas: son **ventanas de retención de estas mismas**, y tienen su sitio desde la fase 7. La de 10 minutos la sirve la propia sesión, como un paso con `delayBucket = MIN_10`, y no pasa por `retention_probe` (§2.4); la de 24 h es una sonda de `retention_probe` (§2.5). Ninguna de las dos necesita fila aquí, y dársela sería contar dos veces la misma prueba. `matched` es **nulable a propósito**: nulo es «no había con qué equiparar», que es lo que pasa con la primera prueba de cada número, y `true`/`false` es el veredicto de las tolerancias de doc. 08 §4.2 **con las de aquel día**. Un `false` no invalida nada; dice que la comparación con la anterior es más débil, y quien la pinte lo tiene que decir. `difficultyDelta` y `lengthRatio` se guardan aunque parezcan derivables de los dos trozos: la dificultad de `text_segment` se puede recalcular después, así que la diferencia **de aquel momento** no se podría reconstruir —el mismo motivo por el que la sesión congela la del texto (§2.3)—. Lo que **no** lleva: ni cuántas sesiones de entrenamiento había —lo cuenta el panel desde `session`, y desde la v11 con una tanda de corrido como una sola (`sittingId`, §2.3); guardarlo sería una segunda casa que puede contradecir a la primera—, ni `createdAt` —la fecha de la prueba es el `startedAt` de su sesión, que es quien la fecha—, ni ninguna comprensión ni ningún WPM: el resultado de la prueba es el de su paso, en `session_step`. Y **no es clave ajena de `session`**, como todas las tablas que apuntan a ella.

**A qué se desvía esta sección de lo que decía, y por qué.** Tres cosas, las tres decididas al escribir la v10 (doc. 09 §15):

1. **La predicción se guarda estructurada (`pred_*`) y no como prosa.** Esta sección tenía un `predictedOutcome: String`, y una predicción en prosa no se puede comprobar: el informe de doc. 08 §3.2 tiene que decir «se cumple» o «no se cumple». Guardar las dos —prosa y estructura— sería el defecto G309 otra vez, dos casas para el mismo hecho que pueden contradecirse; así que la estructura es la que se guarda y la prosa la **redacta** la pantalla desde ella. La **hipótesis** sí sigue siendo prosa libre: es cualitativa y no la comprueba nadie.
2. **No hay tabla `experiment_arm`**, que el mapa de §1 dibujaba. Un brazo **es un modo de lectura** —los cinco experimentos de doc. 08 §3 comparan modos—, así que `arms` es una lista de nombres de `ReadingMode` en la fila del experimento; y lo que una tabla aparte tendría que guardar, qué lee cada sesión de cada brazo, es justo `experiment_slot`, que además reserva los textos.
3. **`experiment_run` no congela un `SessionConfigSnapshot`.** Congela solo lo que **define la condición** (`targetWpm`, `chunkWordsPerFixation`); de que ningún otro ajuste se moviera a mitad del experimento se encarga el informe, **comparando los snapshots de las sesiones del experimento y diciendo cuántas divergen**. Prevención donde define la condición, detección para lo demás: son 56 columnas —60 desde la v12— que no se escriben y un hecho que no se puede contradecir.

### 2.10 Mirada (fase 10)

```kotlin
@Entity(tableName = "gaze_sample", indices = [Index("blockId")])
data class GazeSampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val blockId: String,
    val tNanos: Long,
    val xPx: Float,
    val yPx: Float,
    val confidence: Float,
    val source: GazeSource,                 // WEBCAM_EXPERIMENTAL, EXTERNAL_HARDWARE
    val calibrationId: String,
)
```

Tabla en **una base de datos Room aparte** (`gaze.db`): volumen muy distinto (30–60 Hz), se puede borrar entera sin tocar el histórico, y su ausencia no rompe nada. Las muestras de timing siguen el mismo camino desde la fase 1: `timing.db` (§2.4). Las dos quedan fuera del respaldo en la nube (§5.1); la de `timing.db` está escrita en los dos XML y la de `gaze.db` entra con la base, en esta fase, porque hoy no hay fichero que excluir.

### 2.11 El modelo del PC y el cuestionario del libro (v11, fase 9; el de un capítulo, v12)

Tres tablas de la **v11**, las tres **vacías al nacer** y ninguna colgada de `session`. `text_summary` es la cola del modelo que corre en el PC del usuario con Ollama y, a la vez, lo que devolvió (doc. 10 §145–§148; la arquitectura de la cola, en doc. 02 §2.2). `book_quiz` y `book_quiz_item` son el **cuestionario del libro**: las preguntas que ese modelo escribió sobre lo leído de un texto propio, tal como se enseñaron, y sus respuestas. Ninguna de las tres es una medida, y el esquema lo garantiza por su forma, no por un filtro que alguien pueda olvidar.

```kotlin
@Entity(tableName = "text_summary", indices = [Index(value = ["textId", "level", "orderIndex"], unique = true)])
data class TextSummaryEntity(
    @PrimaryKey val id: String,             // "$textId/$level/$orderIndex" (SummaryPlanner.idOf): determinista
    val textId: String,                     // no es clave ajena
    val level: SummaryLevel,                // CHUNK | CHAPTER | BOOK, por su nombre
    val segmentId: String?,                 // el trozo o el capítulo resumido; null en BOOK
    val orderIndex: Int,                    // el del segmento entre los de su tipo; 0 en BOOK
    val segmentHash: String,                // el contentHash del segmento, o el del texto en BOOK: QUÉ se resumió
    val status: SummaryStatus,              // PENDING | DONE | FAILED, y ningún «en curso»
    val attempts: Int,                      // intentos de CONTENIDO gastados: el transporte no gasta
    val lastError: String?,                 // "CÓDIGO: detalle" de la última escritura, que pisa la anterior,
                                            // o por qué una DONE no dejó preguntas; null en una DONE con ellas
    val summary: String?,                   // el resumen; null hasta DONE
    val model: String?,                     // el modelo que contestó, como lo nombra el servidor; null hasta DONE
    val promptVersion: String?,             // la plantilla de los prompts, "ollama-p1"; null hasta DONE
    val enqueuedAt: Instant,
    val lastAttemptAt: Instant?,            // el último intento, llegara o no al PC, o el cierre FAILED sin
                                            // llamar (ver la tabla); null = ninguno
    val completedAt: Instant?,              // cuándo pasó a DONE; null en PENDING y en FAILED
    val questionSetId: String?,             // el conjunto que dejó (REMOTE_LLM, §2.5); null si no quedó ninguna
)
```

**Es a la vez la cola y el resultado.** Una fila `PENDING` es trabajo por hacer y la misma fila en `DONE` es lo que salió: el resumen, quién lo escribió y el conjunto de preguntas que dejó. No hay una tabla de trabajos aparte que se pudiera desincronizar de la de resultados: encolar es insertar y terminar es actualizar la misma fila. **Una fila por unidad, por partida doble**: el `id` es determinista y además hay un índice único sobre (`textId`, `level`, `orderIndex`), así que encolar y restaurar son idempotentes con un `IGNORE` y sin mirar antes, aunque una copia traiga los ids construidos de otra forma. El orden en que se procesa no vive aquí: lo decide `SummaryQueueOrder`, en `:domain`.

**Tres estados y ningún «en curso».** Un estado `RUNNING` lo dejaría colgado un proceso que muere a mitad de una llamada, y habría que inventar cuándo se da por muerto. La exclusión mutua ya la da el nombre único del trabajo de WorkManager (`lectio-book-questions`, doc. 02 §2.2): una fila que se está procesando sigue `PENDING` y, si el proceso muere, la pasada siguiente la retoma sin que nadie limpie nada.

**Una fila `DONE` no se reescribe nunca**, porque doc. 10 §145 promete que cada trozo se envía al PC una sola vez. Lo garantizan las consultas y no una bandera: las cuatro escrituras de `SummaryDao` —`markDone`, `markAttempt`, `markWaiting` y `markBlocked`— llevan `AND status = PENDING` y devuelven cuántas filas cambiaron, no hay ningún `@Update` y las dos inserciones son `IGNORE`. Releer un trozo no lo reenvía. **Una fila `FAILED` también es final en la fase 9**: ninguna consulta la devuelve a `PENDING`, porque ninguna pantalla ofrece reintentar y una escritura sin quien la use es un camino más por el que reescribir la cola. Sus preguntas no llegan nunca.

**Cuándo nace cada fila** (`SummaryPlanner`). Solo de un texto **propio**, no reservado para una medida y en la biblioteca, y solo de los libros que se leen desde que se encendió la función (`remoteLlmAcceptedAt`, §3), con los trozos que ese libro ya tuviera leídos. Un **trozo**, cuando está leído (§2.1). Un **capítulo** —si el texto tiene dos o más: con uno, capítulo y libro serían lo mismo—, cuando todos sus trozos tienen fila terminal y al menos una `DONE`; se resume solo con los resúmenes de sus trozos. El **libro** —si tiene dos unidades o más—, cuando lo mismo vale para todos sus capítulos, o sus trozos si no hay nivel de capítulo. Dos consecuencias, escritas para que nadie las descubra mirando la tabla: **un trozo que nunca se leyó entero bloquea su capítulo**, y con él el libro —lo leído se puede preguntar igual—; y **un capítulo con todos sus trozos `FAILED` no tiene fila nunca**, y entonces el libro no se resume.

**`attempts` cuenta solo los intentos de contenido**: lo que no es culpa de la fila no gasta ninguno, porque con el PC apagado los trozos esperan y no caducan. `lastError` guarda el motivo del último intento con la forma `"CÓDIGO: detalle"`, y cada escritura pisa el de antes (abajo); los códigos acaban en la fila y en el volcado, así que no cambian, y los lee `ObserveBookGeneration` para decir qué le pasó al último intento del libro:

| Código | Qué pasó | Intento | La fila |
|---|---|---|---|
| `UNREACHABLE` | la conexión con el PC no se abrió: apagado, fuera de la red, sin ruta o el plazo de conexión | no gasta | sigue `PENDING`; la pasada para y WorkManager reintenta con backoff |
| `SERVER_ERROR` | el PC aceptó la conexión y contestó un 5xx, o no terminó en el plazo de lectura | no gasta | sigue `PENDING`; su texto se salta en esta pasada y va detrás en las siguientes |
| `SERVER_INCOMPATIBLE` | lo que contesta no es un Ollama que entienda la petición: un 3xx, un 401, 403 o 405, un 404 que no es de modelo, un 400 que rechaza el esquema JSON, o un 2xx cuyo sobre no es una respuesta de chat | no gasta | sigue `PENDING`; la pasada para sin reintento, y la cola espera a un cambio de ajustes, al arranque o a que se libere la puerta de la presentación |
| `MODEL_MISSING` | el servidor contesta y no tiene el modelo | no gasta | sigue `PENDING`; se reintenta con backoff, así que un `ollama pull` posterior se nota solo |
| `CONTENT_MISSING` | el cuerpo del texto no está en el móvil: una restauración no lo trae (§5.1) | no gasta, **y no anota `lastAttemptAt`**: no salió nada hacia el PC (`markBlocked`); se queda el de un intento anterior, si lo hubo | sigue `PENDING` hasta que se reimporte el original |
| `UNUSABLE` | una respuesta que no sirve: JSON roto, resumen vacío o demasiado largo, salida cortada, contexto desbordado, un 400 u otro 4xx que no es de los de arriba | gasta uno | `FAILED` al tercero |
| `TIMED_OUT` | WorkManager paró la pasada por tiempo con esta unidad en curso | gasta uno | `FAILED` al tercero: si no, una unidad que no cabe en su ventana se pediría para siempre |
| `TOO_LONG` | un trozo que no cabe en el contexto del modelo ni sin los resúmenes anteriores, o un capítulo o el libro que no caben ni tras condensar sus partes (`estimados/presupuesto`, en tokens) | **gasta uno** (`attempts + 1`) y anota `lastAttemptAt`: en un trozo, sin que salga nada hacia el PC —lo decide la estimación, antes de enviar—; en un capítulo o el libro, después de las llamadas de condensar, que sí salieron | `FAILED` a la primera |
| `SEGMENT_MISSING`, `SEGMENT_CHANGED` | el trozo ya no existe, o ya no es el que se encoló | no gasta, **pero anota `lastAttemptAt`** (`markAttempt`) aunque no salió nada hacia el PC | `FAILED` sin llamar al PC |
| `NOTHING_TO_SUMMARIZE` | un capítulo o el libro sin ninguna parte resumida | no gasta, **pero anota `lastAttemptAt`** (`markAttempt`) aunque no salió nada hacia el PC | `FAILED` sin llamar al PC |
| `NO_QUESTIONS` | el modelo contestó y no quedó ninguna pregunta utilizable | — | **`DONE`**, sin conjunto, con los motivos detrás: `NO_QUESTIONS: KEY_MISMATCH=1, …` |

Los motivos de descarte de `NO_QUESTIONS` son los de la puerta de calidad de doc. 06 §3.3 y los del modelo del PC: `DUPLICATE_OPTIONS`, `CORRECT_STANDS_OUT`, `STEM_TOO_SHORT`, `OPTION_TOO_SHORT`, `STEM_CONTAINS_ANSWER`, `MALFORMED`, `UNKNOWN_TYPE`, `NUMERIC_OPTIONS`, `NAME_OPTIONS`, `YES_NO`, `ALL_OR_NONE`, `DUPLICATE_STEM`, `QUOTE_NOT_FOUND`, `KEY_MISMATCH` —la segunda llamada no confirmó la clave— y `VERIFY_UNUSABLE`. «El modelo contestó y no quedó ninguna» no es lo mismo que «no llegó a contestar», y por eso una fila `DONE` sin preguntas lo dice en vez de callar. **Solo esa**: el adaptador cuenta los descartes por motivo en cada respuesta (`ModelDigest.discarded`), pero llegan a la fila únicamente cuando no sobrevive ninguna pregunta. Con una que quede, `markDone` deja `lastError` nulo y los descartes de esa unidad no se guardan en ninguna parte. Recalibrar `QuoteLocator` y `TriviaFilter` con lo que tiran de verdad (doc. 01 §2.16) pediría guardarlos siempre, y eso es una columna nueva, con su versión del esquema: la v12 no la trajo. Los tres intentos (`ProcessSummaryQueue.MAX_ATTEMPTS`) son una cifra 🟦 (doc. 01 §2.16).

**`lastError` es una columna, no un historial.** Cada escritura la pisa: `markAttempt`, `markWaiting` y `markBlocked` con su motivo, y `markDone` con la nota de `NO_QUESTIONS` o con nulo. Así que una fila `FAILED` guarda solo el motivo **del último intento** —dos respuestas con JSON roto y una tercera cortada por WorkManager dejan `TIMED_OUT`—; una `DONE` con preguntas lo deja nulo aunque antes gastara intentos, que `attempts` cuenta y nada explica; y un `CONTENT_MISSING` pisa el motivo del intento anterior. Cuántas unidades acaban `FAILED` se cuenta por `status`; por qué falló cada intento no está en ninguna parte.

**`lastAttemptAt` significa dos cosas.** Es el instante del último intento hacia el PC —`markDone`, `markWaiting` y los intentos de contenido de `markAttempt`, llegara o no la petición—, y **también** el del cierre `FAILED` de una fila por la que no salió nada: `SEGMENT_MISSING`, `SEGMENT_CHANGED` y `NOTHING_TO_SUMMARIZE` pasan por `markAttempt` sin llamar a nadie, y el `TOO_LONG` de un trozo se decide antes de enviar. La ficha cuenta esas filas como el último intento del libro, y es lo que le deja decir «lo último no se envió» (`QueueProblem.NOT_SENDABLE`); pero en el volcado esta columna sola no dice si algo salió hacia el PC: hay que mirar el código de `lastError`, que es el del último intento y nada más. La excepción es `CONTENT_MISSING` (`markBlocked`), que no la toca: la fila conserva el `lastAttemptAt` de un intento anterior con un `lastError` que ya no es el de ese intento, y por eso `BookDigest` salta esas filas al buscar el último intento del libro (`lastProblem` y `attempted`).

**La procedencia está congelada en la fila `DONE`**: `model` es el modelo **que contestó**, tal como lo nombra la respuesta del servidor, y `promptVersion`, la plantilla. Las dos se escriben solo en `markDone` y son **nulas hasta entonces**, así que una fila `FAILED` —o una `PENDING` que espera tras un fallo— no dice con qué modelo ni con qué plantilla falló: si el ajuste del modelo cambió entre medias, desde la fila no se sabe. El ajuste del modelo puede cambiar después y una fila `DONE` sigue diciendo quién escribió el resumen, que es por lo que ese ajuste no va a `SessionConfigSnapshot` (§3). `segmentHash` fija **qué contenido** se resumió, y de él, con el nivel, los intentos y la posición de la pregunta, salen las semillas de cada llamada, así que la aleatoriedad se reconstruye desde la fila sin columna propia. **Sin claves ajenas**, como el resto de tablas que apuntan a un texto: la fila guarda lo que se envió y lo que volvió aunque el texto se quite después, y que un texto quitado no se encole más lo decide `SummaryPlanner.isEligible`, no la base. Va al volcado y **no** al paquete de investigación (§5).

```kotlin
@Entity(tableName = "book_quiz", indices = [Index("textId")])
data class BookQuizEntity(
    @PrimaryKey val id: String,
    val textId: String,                     // no es clave ajena
    val seed: Long,                         // la de SeededDraws: eligió las preguntas y barajó sus opciones
    val selectionId: String,                // el algoritmo: "book_quiz_v1", o "book_quiz_chapter_v1" en uno de
                                            // capítulo (v12); otro orden de sorteos es otro id
    val createdAt: Instant,
    val completedAt: Instant?,              // null = sin entregar, que es un hecho y no un borrador
    // --- el alcance, congelado al crearlo ---
    val bookFinished: Boolean,              // chunksRead == chunkCount > 0 del libro: sin él, nada del libro entero
    val chunksRead: Int,                    // solo se pregunta por lo leído (doc. 07 §5); del capítulo en uno CHAPTER
    val chunkCount: Int,                    // ídem
    val chunksPending: Int,                 // leídos del libro que el PC no había procesado: sus preguntas, al siguiente
    // --- de qué es (v12, fase 11) ---
    val scope: BookQuizScope,               // BOOK | CHAPTER, por su nombre; BOOK en las filas de la v11, que es el hecho
    val chapterSegmentId: String?,          // el capítulo (text_segment CHAPTER) de uno CHAPTER; null en uno BOOK
)

@Entity(
    tableName = "book_quiz_item",
    primaryKeys = ["quizId", "orderIndex"],
    foreignKeys = [ForeignKey(BookQuizEntity::class, ["id"], ["quizId"], onDelete = CASCADE)],
    indices = [Index(value = ["quizId", "questionId"], unique = true), Index("questionId")],
)
data class BookQuizItemEntity(
    val quizId: String,
    val orderIndex: Int,                    // la posición en el orden enseñado: por capítulo, el libro al final
    val questionId: String,                 // no son claves ajenas: trazan la pregunta, y lo enseñado
    val questionSetId: String,              // no depende de que sigan existiendo
    val level: SummaryLevel,                // el mismo enum que text_summary: trozo, capítulo o libro
    val chapterSegmentId: String?,          // el capítulo; null en las del libro y en un texto sin capítulos
    val chapterOrder: Int?,
    val chapterLabel: String,               // su título tal como vino; "" si no tenía
    val evidenceSegmentId: String?,         // el trozo de la evidencia; null en las de capítulo y de libro
    val type: QuestionType,
    val stem: String,
    val options: List<String>,              // EN EL ORDEN ENSEÑADO, en JSON
    val optionOrder: String,                // la permutación, "2,0,3,1": en la posición i, el índice original
    val correctIndex: Int,                  // en el orden enseñado: se corrige contra la que se vio
    val sourceCharStart: Int?,              // sobre el cuerpo del trozo, sin trim (doc. 06 §2.2); null sin pasaje
    val sourceCharEnd: Int?,
    // --- la respuesta: tres estados, y «sin corregir» no es un fallo ---
    val selectedIndex: Int?,                // null = en blanco o sin corregir: lo distingue isCorrect
    val isCorrect: Boolean?,                // null = sin corregir; una en blanco es false
    val responseMillis: Long?,              // System.nanoTime, solo de la última vez que se abrió; 0 si la
                                            // pregunta no llegó en la entrega; null sin corregir
    val answeredAt: Instant?,               // reloj de pared: cuándo se entregó; null sin corregir
)
```

**El cuestionario del libro no es una medida, y la garantía es estructural.** Sus respuestas viven aquí y **no** en `session` ni en `answer`: ninguna media, serie, racha, calendario de transferencia ni el adaptativo pueden contarlas, se olvide quien se olvide de filtrar. Por lo mismo no tiene modo, ni género, ni dificultad, ni configuración congelada: no presenta nada. Lo que lo ata a una lectura es su texto y el alcance que congela al crearse. El resultado se da **en recuento** —`BookQuizDao.observeSummariesOf` devuelve preguntas y aciertos—, nunca en porcentaje: con una a tres preguntas por capítulo, un porcentaje fingiría una resolución que no hay.

**No pide la seguridad**, y es una desviación deliberada de doc. 10 §79b: no hay columna `confidence`. La seguridad está para filtrar el azar en las medidas (§2.5, «Sobre `confidence`»), y esto no lo es.

**Nace entero y lo enseñado se congela.** `BookQuizDao.create` escribe el cuestionario con **todas** sus preguntas en una transacción, o nada: uno a medias no sería el que se eligió con su semilla, y una pregunta repetida —por posición o por (`quizId`, `questionId`)— hace fallar la inserción entera. Lo enseñado **se copia aquí** —enunciado, opciones en el orden en que se enseñaron, la permutación, la correcta reindexada, la evidencia y el capítulo con su título— y no se lee del conjunto de preguntas, porque `persist` reescribe un conjunto que no tenga filas en `answer` y las respuestas del libro, a propósito, no están ahí: sin la copia, lo que se preguntó podría dejar de ser lo que se preguntó. Los **dos únicos `UPDATE`** escriben lo que cambia al entregar: `markCompleted`, la fecha de entrega, una sola vez (`AND completedAt IS NULL`), y `answer`, las cuatro columnas de la respuesta de una pregunta sin corregir (`AND isCorrect IS NULL`). No hay ningún `@Update` ni ningún `REPLACE`, y lo vigila `BookQuizIsolationTest` leyendo el código de los DAO —como la guarda del preregistro de la fase 8—, que comprueba además que `book_quiz` no aparece en ningún otro DAO: un segundo DAO con acceso a estas tablas sería un segundo sitio por donde reescribirlas.

**Entregar** es `BookQuizDao.complete`, en una transacción: devuelve falso sin escribir nada si ya estaba entregado, y cada pregunta tiene que llegar **corregida** —`isCorrect` y `responseMillis` puestos, y una en blanco con `isCorrect = false`—, con su `answeredAt` o, si no lo trae, el de la entrega. Una posición que no existe o repetida deshace la entrega entera: el cuestionario sigue abierto y al volver se ven las mismas preguntas. Por eso las cuatro columnas de la respuesta tienen **tres estados, y «sin corregir» no es un fallo**: sin corregir (las cuatro nulas), en blanco (`selectedIndex` nulo e `isCorrect` falso) y respondida. Contar una sin corregir como fallada sumaría como errores lo que nadie corrigió.

**El tiempo de respuesta sí tiene un cero que no es una medida, y guarda menos de lo que duró.** `CompleteBookQuiz` entrega todas las preguntas del cuestionario, y la que no llega en la entrega se guarda en blanco con `responseMillis = 0`, que no es un tiempo medido y que la fila no distingue de uno (`BookQuizViewModel` rellena igual con `0L` una pregunta sin tiempo). Desde la pantalla de hoy no se llega a ese caso —solo se entrega desde la última pregunta, y a ella se llega pasando por todas—, pero la entrega lo admite. Y lo medido es solo **la última vez que se abrió** el cuestionario: el tiempo se acumula en memoria y no se escribe hasta entregar, así que el de antes de salir y retomar se pierde, igual que lo elegido —el retomado empieza por la primera pregunta y sin nada marcado—.

**`completedAt` nulo es un hecho, no un borrador.** Quien retoma un cuestionario (`openOf`, el más reciente sin entregar) compara su alcance con el de hoy: si se leyó más, crea otro, y el viejo se queda sin entregar para siempre, porque nada se borra (regla 3). La selección (`book_quiz_v1`: unas 15 preguntas, como mucho 2 del libro entero y 2 de nivel de capítulo por capítulo —cifras 🟦 de doc. 01 §2.16—, y dentro de cada clase primero las que menos veces entraron en un cuestionario del texto, entregado o no) y el barajado de las opciones salen de un solo `SeededDraws(seed)` en un orden fijo, que es parte del algoritmo: cambiarlo es otro `selectionId`, porque la semilla guardada dejaría de reproducir lo que se enseñó.

**Las claves.** `textId` no es clave ajena, como en el resto de tablas que apuntan a un texto: el cuestionario dice lo que se preguntó aunque el texto se quite después; su índice es el de todas sus lecturas. En `book_quiz_item`, la clave primaria es la posición en el orden enseñado; el índice **único** (`quizId`, `questionId`) impide preguntar dos veces lo mismo en un cuestionario, y empieza por `quizId`, así que cubre también la clave ajena; y el de `questionId` sirve para contar cuántas veces entró cada pregunta en un cuestionario del texto (`timesAskedIn`), que es lo que pone delante las que no han entrado en ninguno. Cuenta los cuestionarios **entregados o no**: las preguntas de uno abandonado —o del que quedó sin entregar al leer más— cuentan como preguntadas aunque no se llegaran a enseñar, y pasan detrás de las que no salieron nunca. `quizId` **sí** es clave ajena con `CASCADE`: una pregunta no significa nada sin su cuestionario y las dos se escriben en la misma transacción. Las preguntas originales se encuentran por la marca de su conjunto (§2.5); `BookQuizDao.observeRemoteQuestionsOf` las busca por texto, sin trampas, y deja fuera un conjunto cuyo trozo ya no existe.

**El cuestionario de un capítulo (v12, fase 11, G595).** Es un **alcance** del cuestionario del libro y no otra tabla: comparte con él todo lo que lo hace no ser una medida —sus respuestas siguen fuera de `answer`, no mueve el adaptativo (regla 8) y se da en recuento—. Lo que la v12 añade:

- **`scope` y `chapterSegmentId`**, congelados al crearlo como el resto del alcance. `BOOK` y nulo en las filas de la v11, y no son centinelas sino el hecho: hasta la v12 no existía otro alcance. **Sin valor por defecto en Kotlin**, ni en la entidad ni en su traductor: uno que se olvidara de ellos guardaría como del libro un cuestionario de capítulo, y así lo olvidado no compila. `BookQuizDao.create` rechaza un alcance incoherente —`CHAPTER` sin capítulo, o `BOOK` con uno— y ninguna consulta lo reescribe.
- **Los recuentos son los del alcance**: `chunksRead` y `chunkCount` son los del capítulo en uno de capítulo y los del libro en uno del libro. `bookFinished` y `chunksPending` son **siempre del libro**: el primero dice si el libro entero estaba leído, y la cola del PC no lleva la cuenta por capítulos. La app lo ofrece en cuanto el capítulo tiene un trozo leído y alguna pregunta lista, así que una fila `CHAPTER` no dice que el capítulo se terminara: eso lo dice `chunksRead = chunkCount`.
- **Retomar mira el alcance.** `openOf(textId, scope, chapterSegmentId)` busca el abierto de **ese** alcance —el capítulo comparado con `IS`, para que el nulo de uno del libro case—, y uno del capítulo 4 con los mismos recuentos que el del libro no es el del libro. La oferta de la ficha es solo la del libro; las de capítulo se ofrecen desde los lectores (doc. 07).
- **La selección `book_quiz_chapter_v1`** (`ChapterQuizSelection`, `:domain`): las preguntas de los trozos leídos enteros de ese capítulo y las del capítulo si se leyeron todos sus trozos, **nunca** las del libro entero; como mucho 8 preguntas, y de ellas como mucho 3 de nivel de capítulo (cifras 🟦). El algoritmo y el orden de sorteos son los de `book_quiz_v1` con esos topes. `timesAskedIn` cuenta los cuestionarios **de los dos alcances**: una pregunta vista en el del libro ya está vista aquí, y va detrás. No se excluye: una misma pregunta puede salir en los dos.
- **El reenlace de la restauración reescribe `chapterSegmentId`** (§5): es un identificador de trozo de esta instalación, como el texto.

**Qué significa que las tablas estén vacías:** que nunca se empezó ningún cuestionario del libro ni de un capítulo, no que no haya preguntas del libro; esas están en `question_set` y `question`.

---

## 3. Ajustes (Proto DataStore)

Todos los campos son `optional` salvo el mapa de pesos, que en proto3 no puede serlo (una clave ausente toma su peso por defecto): así «no está» se distingue de «vale 0». Un campo ausente toma el valor por defecto de `UserPreferences` (`:core:model`), que es la única fuente de valores por defecto; los de los comentarios son esos. Un ajuste nuevo no exige migrar el Proto. Los números de campo no se reutilizan: uno retirado se reserva.

```protobuf
message UserSettings {
  // velocidad
  optional int32 min_wpm = 1;              // 100
  optional int32 max_wpm = 2;              // 900
  optional int32 wpm_step = 3;             // 25
  optional int32 default_wpm = 4;          // 250, provisional: la especificación no lo fija

  // temporización
  optional TimingMode timing_mode = 10;    // CONSTANT | NATURAL; NATURAL por defecto
  optional int32 min_word_millis = 11;     // 60
  optional double max_word_factor = 12;    // 3.0 → tope = 3 × duración base (doc. 04 §2.2)
  optional NaturalTiming natural = 13;     // parámetros del modo natural

  // ORP
  optional bool orp_enabled = 20;          // false: desactivado al instalar
  optional string orp_strategy_id = 21;    // PROPORTIONAL
  optional double orp_proportion = 22;     // 0.35
  optional bool center_guide_visible = 23; // true
  optional int32 orp_custom_offset = 24;   // 0 — estrategia configurable (G4)
  optional int32 orp_custom_max_index = 25; // 5
  optional string orp_ab_strategy_a = 26;  // PROPORTIONAL — par A/B (G4)
  optional string orp_ab_strategy_b = 27;  // GEOMETRIC

  // agrupación (fase 4; ya se congelan)
  optional int32 words_per_fixation = 30;  // 1
  optional string chunking_strategy_id = 31; // DP_V1; coherent() corrige un id que no conozca (G82)
  optional int32 fixations_per_line = 32;  // 3 → 2 → 1
  optional int32 guide_level = 33;         // 3
  optional string chunk_timing_id = 34;    // FIXED_PLUS_LINEAR | PROPORTIONAL; las filas de antes de
                                           // la fase 4 conservan su NONE, que ya no se admite como ajuste
  optional int32 chunk_fixed_cost_millis = 35; // 80

  // apariencia
  optional string font_family = 40;        // ATKINSON_HYPERLEGIBLE_NEXT
  optional float font_size_sp = 41;        // 34, sin reducción automática
  optional float letter_spacing_em = 42;   // 0
  reserved 43, 44;                         // text_color y background_color: los colores salen del tema
  optional int32 horizontal_margin_dp = 45; // 24
  optional ThemeMode theme_mode = 46;      // SYSTEM | LIGHT | DARK | HIGH_CONTRAST; SYSTEM. La app fuera del lector
  optional ReaderThemeProto reader_theme = 47; // READER_DARK | _LIGHT | _SEPIA | _HIGH_CONTRAST; DARK (G4)
  optional int32 column_count = 48;        // 1
  optional bool pacer_enabled = 49;        // false

  // entrenamiento
  optional int32 session_minutes = 50;     // 27
  optional double comprehension_target = 51;   // 0.85
  optional double comprehension_increase_threshold = 52; // 0.90
  optional double comprehension_decrease_threshold = 53; // 0.80
  optional double increase_percent = 54;   // 0.05
  optional double decrease_percent = 55;   // 0.075
  optional int32 sessions_before_increase = 56; // 3
  optional string score_formula_id = 57;   // chance_corrected_v1 (doc. 10 §122d); la sesión guarda la suya,
                                           // y NONE cuando no midió comprensión
  map<string, double> question_type_weights = 58; // LITERAL 1.0, MAIN_IDEA 1.5… (doc. 06 §6)

  // privacidad / avanzado
  optional bool remote_llm_enabled = 60;   // false: el interruptor del modelo del PC (fase 9, grupo 110)
  optional bool ondevice_llm_enabled = 61; // no lo lee nadie: el LLM en el dispositivo salió del plan (doc. 10 §149c)
  optional bool gaze_tracking_enabled = 62;
  optional int32 timing_sample_rate = 63;  // 20: 1 de cada N
  optional bool confidence_rating_enabled = 64; // true (doc. 10 §79b): distingue saber de acertar

  // comprensión (fase 3): los dos se congelan en la sesión
  optional int32 questions_per_block = 65; // 6 (doc. 10 §77d)
  optional int32 option_count = 66;        // 4 (doc. 10 §75b): la k de la corrección por azar (doc. 04 §7.1)

  // controles
  optional bool volume_keys_adjust_wpm = 70; // false: las teclas de volumen cambian el WPM (doc. 10 §100b)
  optional bool haptics_enabled = 71;      // true: vibración (doc. 10 §101b)
  optional int32 pacer_wpm = 72;           // sin valor por defecto

  // trozos de entrenamiento (doc. 10 §68d): NO se congelan en la sesión
  optional int32 chunk_min_words = 80;     // 400
  optional int32 chunk_max_words = 81;     // 600

  // ejercicios y sesiones de entrenamiento (fase 6): NO se congelan en la sesión
  optional int32 eye_distance_cm = 90;     // 0 = sin introducir; 20–80 (doc. 10 §115)
  optional SessionKindProto default_session_kind = 91; // FULL; solo FULL o SHORT
  optional string training_text_id = 92;   // ausente = sin elegir (22-10-2026, doc. 07 §7)

  // retención diferida (fase 7, doc. 06 §7): NO se congelan en la sesión. Del 104 al 109 quedan
  // libres para el resto de la fase 7; libres, no `reserved` (ver abajo)
  optional bool deferred_retention_enabled = 100;            // true: las cuatro ventanas de doc. 10 §93c
  optional int32 deferred_retention_notification_hour = 101; // ausente = sin aviso (§94b); 0..23, hora local
  optional int64 deferred_retention_auto_disabled_at_millis = 102;   // ausente = no las apagó la app (§96d)
  optional int64 deferred_retention_skips_counted_from_millis = 103; // ausente = se cuentan desde el principio

  // el modelo del PC (fase 9, doc. 10 §145–§148): NO se congelan en la sesión. El interruptor sigue
  // siendo remote_llm_enabled (60). Del 114 al 119 quedan libres
  optional string remote_llm_server_url = 110;         // "" = sin servidor: no hay dirección por defecto
  optional string remote_llm_model = 111;              // ausente o en blanco = qwen3.5:9b
  optional string remote_llm_accepted_host = 112;      // "host:puerto" confirmado en el aviso; "" = ninguno
  optional int64 remote_llm_accepted_at_millis = 113;  // al confirmar partiendo de apagada; ausente = nunca

  // lector cómodo (fase 11, G589): SÍ se congelan en la sesión cómoda (asComfort), salvo las teclas de
  // volumen. Sin sección en Ajustes: el panel «Aa» del lector. El 129, desde la v13
  optional ReaderThemeProto comfort_theme = 120;      // SEPIA
  optional string comfort_font = 121;                 // LITERATA
  optional float comfort_font_size_sp = 122;          // 19; 14–32
  optional float comfort_line_height_em = 123;        // 1.6; 1.4, 1.6 o 1.8
  optional ComfortMarginsProto comfort_margins = 124; // MEDIUM
  optional bool comfort_justified = 125;              // true
  optional bool comfort_hyphenated = 126;             // true
  optional bool comfort_page_animation = 127;         // true
  optional bool comfort_volume_keys = 128;            // false; no se congela: no cambia lo que se ve
  optional ComfortPageTurnProto comfort_page_turn = 129; // PAGES; SCROLL = desplazamiento continuo (v13)

  // carpeta vigilada (fase 11, G615): NO se congela. Del 132 al 139 quedan libres
  optional string watched_folder_uri = 130;           // "" = ninguna
  repeated string watched_folder_seen = 131;          // vacío = nada visto
}

// Los márgenes del lector cómodo, con correspondencia escrita a mano en PreferencesMapper (nunca por ordinal)
enum ComfortMarginsProto {
  COMFORT_MARGINS_UNSPECIFIED = 0;
  COMFORT_MARGINS_NARROW = 1;                         // 16 dp
  COMFORT_MARGINS_MEDIUM = 2;                         // 26 dp
  COMFORT_MARGINS_WIDE = 3;                           // 40 dp
}

message NaturalTiming {
  optional double length_weight = 1;         // 0.35 — peso adimensional del término de longitud
  optional double reference_chars = 2;       // 5.0 — longitud media de palabra en español
  optional double syllable_weight = 3;       // 0.15
  optional int32 comma_extra_millis = 4;     // 30
  optional int32 semicolon_extra_millis = 5; // 60
  optional int32 period_extra_millis = 6;    // 100
  optional int32 paragraph_extra_millis = 7; // 200
  optional int32 rare_word_extra_millis = 8; // 25
  optional double sentence_initial_factor = 9; // 1.05
  optional int32 number_extra_millis = 10;   // 50, una conjetura (doc. 10 §46d, G4)
}
```

**Todos los umbrales del punto 10 y 26 del encargo son ajustables desde aquí**, y todos viajan congelados dentro de `SessionConfigSnapshot`: temporización completa, agrupación, umbrales del adaptativo y pesos de las preguntas. Cambiar un umbral hoy no reescribe la historia. No se congelan `min_wpm`, `default_wpm`, `theme_mode`, las teclas de volumen, `score_formula_id` (que va en la sesión) ni los tres de privacidad (`remote_llm_enabled`, `ondevice_llm_enabled`, `gaze_tracking_enabled`), ni, desde la fase 9, los cuatro del modelo del PC (el grupo 110, abajo). De estos, el lector aplica en vivo `min_wpm` y las teclas de volumen (§2.3, G12). Los otros dos del grupo «privacidad / avanzado», `timing_sample_rate` y `confidence_rating_enabled`, sí se congelan, y los dos de la comprensión, `questions_per_block` y `option_count`, también (fase 3).

Tampoco se congelan `chunk_min_words` ni `chunk_max_words` (fase 2), y por una razón distinta de las demás: **no cambian la presentación**. El tamaño del trozo decide dónde se corta el texto, no cómo se muestra, y cada segmento guarda ya sus propias palabras (`text_segment.wordCount`), que es lo que el análisis compara. Además, un libro conserva el tamaño con que se troceó mientras tenga trozos leídos (§2.1), así que la sesión no podría prometer que el suyo es el de sus ajustes. Por eso la pantalla de Ajustes tampoco les pone el aviso de comparabilidad (doc. 07 §9).

Ni `eye_distance_cm` ni `default_session_kind` (fase 6) se congelan en la sesión, y por lo mismo: no cambian cómo se presenta un texto. La distancia se guarda en cada resultado de campo visual (`drill_result.eyeDistanceCm`, §2.8) y la sesión guarda su propio `planKind`. `SessionKindProto` sigue el orden de `SessionPlanKind` desplazado por el 0 sin especificar, como los otros enums. `coherent()` deja la distancia en 0 o entre 20 y 80 cm —una negativa no se ha introducido; una fuera del intervalo se acota— y la sesión por defecto en `FULL` o `SHORT`: cualquier otra clase, que «Entrenar» no sabe ofrecer, vuelve a `FULL`. Los límites están en `EyeDistanceLimits` (`:core:model`).

`training_text_id` (22-10-2026) es el libro que se eligió en el menú de «Entrenar» (doc. 07 §7). Tampoco se congela: no cambia la presentación, y cada paso guarda el texto que leyó. **Ausente es «sin elegir»** y no se escribe nunca vacío, porque `""` se leería como un identificador. Un identificador que ya no es candidato no se corrige al leerlo: el plan lo trata como sin elegir, y así un ajuste no cambia por mirar la biblioteca.

**La retención diferida (fase 7, el grupo 100).** Cuatro campos, y ninguno se congela en la sesión, por lo mismo que los dos de arriba: **no cambian cómo se presenta un texto**, y el precedente exacto es el de la fase 6 —la sesión que «Entrenar» ofrece primero y la distancia a la pantalla, en el párrafo anterior y en doc. 07 §9, donde tampoco llevan el aviso de comparabilidad—. Lo que estos cuatro deciden es si **después** se vuelve a medir y a qué hora se avisa, no cómo se leyó; y lo que hace falta para leer una medida de retención dentro de dos años ya está dentro de la medida: cada fila de `retention_probe` (§2.5) guarda su ventana, su `scheduledFor` y su `completedAt`, el retraso sale de esa diferencia y no del nominal (doc. 06 §7), y el plazo nominal de cada ventana vive en `:engine:metrics`, no en un ajuste que se pudiera cambiar. La regla 6 se cumple pensándolo y descartándolo, no callándolo.

- `deferred_retention_enabled` (100): si se programan las sondas de 24 h y 7 días. **Activado al instalar**, porque las cuatro ventanas son el diseño decidido (doc. 10 §93c) y Ajustes tiene que servir sin entrar nunca (doc. 07 §9). No toca la inmediata ni la de 10 minutos, que ocurren dentro de la sesión. Apagarlo no convierte en fallo ninguna sonda pendiente: sin responder queda con `completedAt = null`, que es «sin responder» y no un cero (doc. 10 §96b, P1).
- `deferred_retention_notification_hour` (101): la hora local del aviso (doc. 10 §94b), de 0 a 23. **Ausente es «sin aviso»**, y es el valor de fábrica: entonces la sonda espera a que el usuario abra la app. Es hora de reloj de pared y no un instante, así que cambiar de zona horaria mueve el aviso y **nunca** la cita, que es absoluta. `coherent()` deja en ausente cualquier hora fuera del intervalo —quedarse sin aviso es honesto; una hora inventada avisaría a una hora que nadie eligió—, y los límites están en `DeferredRetentionLimits` (`:core:model`). No hay centinela de «sin aviso»: 0 es una hora válida, la medianoche.
- `deferred_retention_auto_disabled_at_millis` (102): cuándo **la app** las apagó sola, tras tres omisiones seguidas (§96d). Ausente = no lo ha hecho, y entonces, si están apagadas, las apagó el usuario. El campo existe porque §96d pide que la desactivación «deje constancia en Ajustes, para que no desaparezca en silencio», y una constancia que no distingue quién apagó no dice nada: sin él, el resumen diría que fue el usuario. No es una medida ni entra en ninguna cifra; es la fecha de un acto de la app, y `coherent()` la borra si las sondas están encendidas, porque entonces sería falsa.
- `deferred_retention_skips_counted_from_millis` (103): desde qué instante cuentan las omisiones que pueden volver a apagarlas. Se estampa al reactivarlas; ausente es «desde el principio». Sin este dato, reactivarlas no serviría de nada: la racha de tres se deriva de las filas de `retention_probe` que ya están escritas, seguiría valiendo tres y se apagarían otra vez en la sonda siguiente. **No hace falta ninguna columna nueva en la base**: las omisiones se siguen contando de esas filas, y esto solo dice desde dónde se miran.

Las dos marcas de tiempo son epoch millis, como los `Instant` de la base (`Converters`), y **ausente no es 0**: 0 es el 1 de enero de 1970 y ausente es «no ha pasado». Sobre los números: **una decena por fase** —80 la fase 2, 90 la fase 6, 100 la fase 7, 110 la fase 9, y 120 y 130 la fase 11; la 8 no añadió ninguno—, y del **104 al 109 quedan libres** para lo que falte de la fase 7 (la exportación diaria de doc. 10 §23b y el recordatorio diario de §140b), sin abrir otra decena; del 114 al 119, igual. Libres, **no `reserved`**: un número `reserved` no se puede volver a usar jamás y es para uno retirado, como el 43 y el 44, no para uno que se guarda.

**El modelo del PC (fase 9, el grupo 110).** El interruptor es el de siempre, `remote_llm_enabled` (60), **apagado al instalar**; estos cuatro dicen a qué servidor se envía, con qué modelo y qué confirmó el lector en el aviso de doc. 10 §147b. **Ninguno se congela en la sesión, y está pensado** (regla 6): no cambian cómo se presenta ninguna sesión, solo quién escribe las preguntas del libro, y la procedencia ya queda congelada donde se usa: el modelo que contestó y la plantilla en cada fila `DONE` de `text_summary` (§2.11) —una fila que falla no guarda ninguno de los dos—, y la plantilla y el modelo en el `generatorVersion` de cada conjunto (§2.5).

- `remote_llm_server_url` (110): la dirección del Ollama del PC. `""` = sin servidor, y es el valor de fábrica: no hay una dirección por defecto que no sea inventada, y `10.0.2.2` solo sirve desde el emulador. `coherent()` la guarda como `RemoteEndpoint.baseUrl` si se entiende —esquema y host en minúsculas y el puerto siempre explícito, 11434 si no se escribe— y, si no, recortada y sin completar nada, para que Ajustes enseñe lo que se escribió y diga por qué no vale: completarla a medias guardaría una dirección que nadie escribió. Un nombre con tildes no se entiende (sin IDN): se escribe la IP o un nombre ASCII.
- `remote_llm_model` (111): el nombre del modelo en Ollama. Ausente o en blanco, `coherent()` lo devuelve a **`qwen3.5:9b`** (`RemoteModelDefaults.MODEL`), elegido con una prueba real (doc. 10 §146).
- `remote_llm_accepted_host` (112): el servidor al que se **confirmó** el envío, como `RemoteEndpoint.authority` (`192.168.1.20:11434`); `""` = ninguno. Si no coincide con el de la dirección no se envía nada: el aviso se confirma al encender la función y cada vez que cambia la dirección, así que un consentimiento vale para **un** servidor y no para cualquiera. Se guarda en minúsculas y se compara letra a letra, porque las dos formas salen normalizadas.
- `remote_llm_accepted_at_millis` (113): desde cuándo está encendida la función, el instante en que se confirmó el aviso **partiendo de apagada** (`withRemoteModelConfirmed`); cambiar de dirección con la función encendida vuelve a pedir el aviso y no lo mueve, porque moverlo dejaría fuera de la cola lo leído entre medias. Es lo que decide **qué libros se envían**: los que se leen desde ahí, con los trozos que ya tuvieran leídos, y no los leídos antes y no tocados después; sin él, encender la función mandaría al PC de golpe todo lo leído en meses. **Ausente no es 0**, como en el grupo 100: un «nunca» leído como 0 enviaría todo lo leído desde 1970, y por eso sin instante no se envía nada hacia atrás.

`coherent()` borra el servidor aceptado y el instante **al apagar** la función: doc. 10 §147b pide confirmar al activar, y un consentimiento que sobreviviera al apagado se reutilizaría sin aviso al volver a encender. Confirmar el aviso guarda además el modelo escrito, para que la pantalla no enseñe un modelo mientras la cola usa otro. Del interruptor, la dirección y el servidor aceptado sale el acceso (`RemoteModelAccess`, en `:domain`, siempre sobre los ajustes ya pasados por `coherent()`), y **solo uno de sus cinco estados envía**: `OFF` (apagada), `NO_SERVER` (sin dirección, o una que no se entiende), `CLEARTEXT_REFUSED` (una dirección `http` fuera de la red local, doc. 02 §3), `NOT_CONFIRMED` (el aviso sin confirmar para esa dirección) y `READY`.

**El lector cómodo (fase 11, el grupo 120).** Nueve campos —diez desde la v13— que dicen cómo se ve un libro leído en páginas (G589), **independientes de los del RSVP**: la letra, el tamaño y el tema de arriba siguen siendo los de entrenar. No tienen sección en Ajustes: se cambian en el panel «Aa» del lector. En `UserPreferences` son un solo valor, `comfort` (`ComfortPreferences`, `:core:model`), con los valores de fábrica de los comentarios. **Al revés que los grupos 100 y 110, sí se congelan**, porque deciden lo que se pinta: la sesión cómoda los copia todos con `asComfort` (§2.3), con el margen ya resuelto por el lector, **salvo las teclas de volumen** (128), que no cambian lo que se ve sino cómo se pasa la página. El tema reutiliza `ReaderThemeProto`; los márgenes van en su propio enum, `ComfortMarginsProto`, con una correspondencia **explícita** en las dos direcciones (`PreferencesMapper`), nunca por ordinal (G433): reordenar o intercalar un valor no puede cambiar lo que dice un ajuste ya guardado. `coherent()` acota el tamaño de 14 a 32 sp en pasos de 1, lleva el interlineado al ofrecido más cercano (1,4, 1,6 o 1,8) y devuelve a `LITERATA` una letra que el lector cómodo no ofrece; las que ofrece son Literata, Atkinson Hyperlegible Next y la del sistema (`ComfortLimits`). El 129, desde la v13, dice si se pasa página o se desplaza el texto (`ComfortPageTurnProto`, con su correspondencia escrita a mano como la de los márgenes), y se congela como `continuousScroll` (§2.3).

**La carpeta vigilada (fase 11, el 130 y el 131).** `watched_folder_uri` es el URI del árbol tal como lo dio el selector del sistema (`ACTION_OPEN_DOCUMENT_TREE`), y `""` es «ninguna»; `watched_folder_seen`, los `documentId` de los ficheros de esa carpeta que ya se importaron o se descartaron (doc. 05 §2.4). **No se congelan**: no cambian cómo se presenta nada. Elegir **otra** carpeta vacía lo visto, porque los `documentId` de otro árbol no se repiten, y volver a elegir la misma lo conserva; «Dejar de vigilar» vacía las dos cosas. Lo visto se añade en una sola escritura, también con «Descartar todos». **El permiso de leer la carpeta no está aquí**: lo guarda el sistema, como permiso persistente de la app, y no viaja en ninguna copia (§5.1), así que un URI en este campo no dice que se pueda leer. Del 132 al 139 quedan libres.

**Coherencia (G22, fase 1).** `UserPreferences.coherent()` impone `minWpm < maxWpm`, el WPM inicial entre los dos, paso y suelo positivos, y `minWordMillis < 60 000 / maxWpm`. Esa última es la condición para que la renormalización de doc. 04 §2.2 tenga solución; si no se cumple, baja `maxWpm`. Ajustes la aplica al guardar y el lector al leer, así que también se corrige un ajuste que dejó de ser coherente al cambiar otro. Los ajustes decimales avanzan por pasos y se cuantizan a dos decimales.

Desde la fase 2, `coherent()` mantiene también el **tamaño del trozo**. El mínimo va de 100 a 2.000 palabras: por debajo de 100 (15 s a 400 WPM) no hay trozo para las preguntas ni para medir la velocidad. El máximo va de mínimo + 100 a 4.000 (16 min a 250 WPM), y la separación de 100 deja sitio a que el corte en fin de párrafo caiga dentro del intervalo (doc. 05 §5.2). Manda el mínimo: si el máximo no cabe por encima, sube el máximo. Los cuatro límites están en `ChunkSizeLimits` (`:core:model`), para que Ajustes construya sus controles con los mismos números.

---

## 4. Migraciones

- Esquemas exportados a `core/database/schemas/`, versionados en git. Hay dos bases, cada una con su esquema, su versión y su lista de migraciones: `LectioDatabase` (`lectio.db`) y `TimingDatabase` (`timing.db`). Desde la fase 12 hay una tercera, `StrengthDatabase` (`strength.db`), con lo suyo en §7.4.
- La v1 cambió durante la fase 1 sin subir de versión ni migrar: no se había publicado y no había datos que conservar. A partir de la primera publicación, cada cambio sube la versión, y **la primera publicación fue el 09-10-2026**: la primera instalación en el móvil del usuario (`movil-v2`, sobre `3bfc60bc`). Lo que hay allí es el APK, con la **v11** de `lectio.db` y la versión de `timing.db` de ese commit dentro; las bases **todavía no existen** en ese móvil, porque Room las crea en el primer arranque y la app no se ha abierto. En cuanto se abra quedarán creadas con esas versiones, así que desde ese día cada cambio de esquema lleva su `Migration` y su test, sin excepción.
- **La primera publicación, para la regla 3, es la primera instalación en el móvil del usuario** con `scripts/movil/instalar.sh` (doc. 02 §7), no la de Google Play. Desde ella, una versión de esquema que ha llegado al móvil queda **congelada**: cambiarla sin subir de número deja allí una base que el código nuevo cree conocer y no conoce, que es la base «rancia» de G431 —Room la rechaza al abrir, y lo único que la recupera es borrar los datos—. Por eso lo que instala `instalar.sh` es un commit y nada más. Exige los ficheros versionados sin cambios y, **antes de compilar, se para si hay ficheros sin seguimiento en lo que se compila** —rutas con `src/`, los `*.gradle.kts`, `gradle/`, `build-logic/`, `schemas/` y `gradle.properties`—, que es lo que detiene el caso normal: un esquema de `core/database/schemas` que ya escribió una compilación de depuración y no está commiteado (G561). **Después de compilar, se para si compilar cambió o añadió algo que git ve**, ficheros sin seguimiento incluidos, que es el esquema cuando lo escribe la propia compilación (G548). Hasta la revisión del 07-10-2026 lo que no estaba en git solo lo miraba esa segunda guarda, y no veía el primer caso, porque el esquema ya estaba antes de compilar y el antes y el después coincidían: G561 corrige G548. También se para si el commit o la rama cambian mientras compila —otra sesión en el mismo checkout—, porque lo compilado no sería el commit que se etiqueta (G561). Y el mismo riesgo tiene otras dos guardas: no instala encima el mismo `versionCode` salido de otro commit, que podría traer otro esquema con el mismo número (G547), ni un commit que **no contenga lo último instalado** (`git merge-base --is-ancestor` con la última etiqueta `movil-vN`), que podría traer un esquema más viejo que la base del móvil: con un número mayor Android lo dejaría entrar, y sin migraciones hacia abajo la app no abriría la base nunca más (G559). Fuera de esas guardas queda lo que no instala el script, como la compilación de depuración que pone Android Studio, que es otro paquete con su propia base (G550): allí una base rancia sigue siendo posible, y se arregla borrando datos de prueba.
- Una clase `Migration` explícita por salto; **prohibido** `fallbackToDestructiveMigration()` en release. Los datos de este usuario son irreemplazables: son meses de entrenamiento.
- `MigrationTest` crea la base real de cada versión anterior desde su esquema exportado (`core/database/schemas/` entra en los assets de las pruebas), la llena, migra y comprueba que las sesiones antiguas siguen leyéndose, con centinela en las columnas nuevas. Cada base lleva su propio `MigrationTestHelper`; los dos van con `AndroidSQLiteDriver`, porque el de `SupportSQLiteDriver` falla en Windows. En la v1 comprueba que cada base se crea desde su esquema y Room la abre sin migrar, y que cada salto de versión de las dos tiene su `Migration`.
- Al añadir un ajuste a `SessionConfigSnapshot`, la migración rellena las filas antiguas con un **centinela explícito** (`-1`, `"UNKNOWN"`), nunca con el valor por defecto actual: hay que poder distinguir "estaba a 0,35" de "no lo sabemos".

**Las migraciones que hay**: las seis de `lectio.db` hasta la fase 6, y las cinco que vinieron detrás (fases 7, 8, 9 y 11), once en total:

| Salto | Qué hace | Centinelas |
|---|---|---|
| `MIGRATION_1_2` | `ALTER TABLE text ADD COLUMN removedAt`, y crea `text_segment` con sus dos índices | ninguno: ver abajo |
| `MIGRATION_2_3` | once columnas de procedencia en `text`, `charCount` en `text_segment`, e `index_session_segmentId` | `"UNKNOWN"` y `-1` (§2.1) |
| `MIGRATION_3_4` | crea `question_set`, `question` y `answer` con sus seis índices; `difficultyFormulaId`, `cfg_questionsPerBlock` y `cfg_optionCount` en `session` | `"DIFFICULTY_1"` y `-1` (§2.3): ver abajo |
| `MIGRATION_4_5` | `text.reservedFor` (§2.1) | `"UNKNOWN"`: ver abajo |
| `migration5To6(clock)` | `session.role`; crea `fatigue_report`, `adaptive_state`, `adaptive_update`, `level_progress` y `user_profile`; siembra los nueve niveles y el perfil `local` | `"UNKNOWN"` en `role` y `-1` en `preferredWordsPerFixation` (§2.8); el resto son hechos calculados |
| `MIGRATION_6_7` | `session.planKind`, `session_block.stepIndex` con su índice, `answer.stepIndex` y `answer.answeredAt`; crea `session_step`, `drill_result` y `drill_trial`; escribe el paso 0 de cada sesión | ninguno: `READING`, los `stepIndex` a 0 y el paso 0 copiado de su sesión son hechos (§2.4); `answeredAt` nulo, porque no se registró |
| `MIGRATION_7_8` | crea `retention_probe` con su índice único (fase 7) | ninguno: nace vacía |
| `MIGRATION_8_9` | crea `device_discontinuity` (fase 7) | ninguno: nace vacía, aunque el historial pudiera tener ya un cambio de móvil dentro (§5.1) |
| `MIGRATION_9_10` | crea `experiment_run`, `experiment_slot` y `transfer_test` con sus índices (fase 8) | ninguno: nacen vacías |
| `MIGRATION_10_11` | `text.pageMap`; `continuedToEnd` y `sittingId` en `session` y en `session_step`; crea `text_summary`, `book_quiz` y `book_quiz_item` con sus cuatro índices (fase 9) | `'UNKNOWN'` en `pageMap` **solo en los PDF**; lo demás son hechos: `pageMap` nulo en lo que no tiene páginas, `continuedToEnd = 0` y `sittingId` nulo. Ver abajo |
| `MIGRATION_11_12` | `text.series` y `text.seriesIndex`; `book_quiz.scope` y `book_quiz.chapterSegmentId`; `cfg_lineHeightEm`, `cfg_justified`, `cfg_hyphenated` y `cfg_pageTurnAnimated` en `session` y en `session_step`; crea `bookmark` y `highlight` con su índice de `textId` (fase 11) | `-1` en `cfg_lineHeightEm` y nulo en los tres booleanos; lo demás son hechos: la serie nula, `scope = 'BOOK'` y sin capítulo. Ver abajo |
| `MIGRATION_12_13` | `cfg_continuousScroll` en `session` y en `session_step` (el lector cómodo, desplazar o pasar página) | nulo, «no se registró», como los booleanos de la v12. El volcado de la v12 se sube igual (`FullJsonReader`) |

La v5 → v6 es la primera que escribe filas, y por eso es una función del reloj: `migration5To6(clock)`. `LectioDatabase.migrations(clock)` es la **única** lista de migraciones —`build` registra esa y `MIGRATIONS` es la misma con el reloj del sistema—, porque hubo dos copias a mano y la guarda «cada salto tiene su `Migration`» solo miraba la que no corría en el móvil. En una base nueva, que no pasa por ninguna migración, las mismas filas las escribe `LectioDatabase.seed(clock)` en `onCreate`, con la misma consulta. Los esquemas que `MigrationTest` lee como assets los escribe KSP: `lectio.android.room` ordena la fusión de los assets de test después de KSP (`mustRunAfter`), porque en una misma invocación se copiaba el esquema anterior y el test validaba contra él (G121).

En la v3 → v4, `difficultyFormulaId` llega como `"DIFFICULTY_1"` y no como `"UNKNOWN"`, y es el único caso del proyecto en que eso es correcto: es la única fórmula de dificultad que ha existido nunca, así que en una fila de la v3 no hay nada que no sepamos. `cfg_questionsPerBlock` y `cfg_optionCount` sí llevan centinela de verdad, `-1`: una sesión de la v3 no midió comprensión, no tenía preguntas y por tanto **no** tenía cuatro opciones. En la v4 → v5, `reservedFor` llega como `"UNKNOWN"` aunque se pudiera deducir que ninguna reserva existía —el corpus se carga desde esa misma fase—, porque escribir `"NONE"` sería afirmar algo que la v4 no guardó; para elegir texto los dos valores cuentan como no reservado.

En la v1 → v2 el nulo de `removedAt` **no** es un «no lo sabemos» que pida centinela, y es la excepción que conviene explicar: la v1 no quitaba textos de la biblioteca, así que todos estaban en ella, que es exactamente lo que dice un nulo en esa columna. `text_segment` nace vacía porque los textos de la v1 son pegados y no tienen ni capítulos ni trozos; se trocean al abrirlos (§2.1).

La v6 → v7 escribe el paso 0 de cada sesión con un solo `INSERT … SELECT` desde `session`: copia las 81 columnas que el paso comparte con ella —las 25 de la lectura y el resultado y las 56 de la configuración— y calcula el resto: el tipo, el del primer fragmento de la sesión por `orderIndex` o, sin fragmentos, el de su modo (§2.4); `DONE` si la sesión está cerrada y `PENDING` si no; `completedAt`, su `endedAt`; `forLevel`, `plannedBy = 'LEVEL_PROGRAM'`; minutos 0 y sin WPM del plan, ejercicio ni preguntas. Está pensada para el SQLite de la API 26, el 3.18: nada de `UPDATE … FROM`, que es del 3.33 —y que Robolectric, con su SQLite más nuevo, no detectaría—, y ninguna tabla se recrea, porque `block_segment` e `interaction_event` cuelgan de `session_block` con `CASCADE` y un `DROP` con las claves ajenas activas se los llevaría.

La v7 → v8 estrena `retention_probe` (§2.5) y **no toca nada más**: la tabla nace vacía, así que no hay filas antiguas que rellenar ni centinela que poner, como pasó con las tres tablas de la v4. Lleva **un solo índice**, y único, sobre (`originSessionId`, `delayBucket`): el compuesto empieza por la sesión, así que sirve igual para «las sondas de esta lectura», y el suelto sobre `originSessionId` que dibuja §2.5 solo costaría escrituras (mismo criterio que `adaptive_update` en la v6). Que sea **único** es además lo que hace idempotente programar una sonda: `insert` aborta en vez de reemplazar, y reemplazar borraría el `completedAt` y el `score` de una sonda ya respondida si el cierre de la sesión se repitiera.

La v10 → v11 (fase 9) es **una sola migración para las tres áreas de la fase** —la lectura de corrido, la cola del modelo del PC y el cuestionario del libro—, con un solo dueño: `MIGRATION_10_11` concatena, en este orden, las columnas nuevas de tablas que ya había (`ALTER_V11`, en `LectioDatabase`), la cola (`CREATE_V11_SUMMARY` e `INDEX_V11_SUMMARY`, en `SummarySchema.kt`) y el cuestionario (`CREATE_V11_BOOK_QUIZ` e `INDEX_V11_BOOK_QUIZ`, en `BookQuizSchema.kt`). Cada área escribe el SQL de sus tablas junto a sus entidades, y la migración es el único sitio que lo junta. Lo que llega a las filas que ya había, columna a columna:

- **`text.pageMap` es `'UNKNOWN'` solo en los PDF** (`UPDATE text SET pageMap = 'UNKNOWN' WHERE source = 'PDF'`) **y nulo en todo lo demás**. Un PDF de la v10 tenía páginas y el mapa no se calculó, y ya no se puede calcular porque el original no se guarda (doc. 10 §28a): eso es un «no lo sabemos» y lleva centinela. Un texto pegado, un TXT, un Markdown o uno curado **no tienen páginas**, y el nulo lo dice; marcarlos también diría que tuvieron páginas y se perdieron, que es falso. Por eso se rechazó el `pageMap TEXT NOT NULL DEFAULT 'UNKNOWN'` que marcaba todas las filas.
- **`continuedToEnd` llega a 0** en `session` y en `session_step`, y ese 0 **no es un valor por defecto sino el hecho de la v10**, cuya regla no dejaba que ninguna continuación terminara su trozo.
- **`sittingId` llega nulo** en las dos, y también es el hecho: la v10 no leía de corrido, así que no hubo ninguna tanda.
- Las tres tablas nuevas **nacen vacías**: no hubo resúmenes ni cuestionarios antes de la v11.

Pensada para el SQLite 3.18 de la API 26: solo `ALTER TABLE … ADD COLUMN`, un `UPDATE` simple y `CREATE`, sin recrear ninguna tabla —de `session` cuelgan en `CASCADE` sus pasos y sus fragmentos, y de `text` sus segmentos, y un `DROP` se los llevaría—. `pageMap` y `sittingId` son `TEXT` que admite nulo y se añaden sin `DEFAULT`; el `DEFAULT 0` de `continuedToEnd` está solo para poder añadir un booleano `NOT NULL` a una tabla con filas, y las entidades no declaran `defaultValue`, como en la v2 → v3. **Ningún índice nuevo** en las tablas que ya había: `sittingId` se cuenta en memoria y el progreso del libro ya va por `session_step(textId)`. El `11.json` se comprometió al integrar la primera oleada de la fase, no al final, para que `MigrationTest` validara contra él todo lo que vino detrás: es la lección del `8.json` de la fase 7 (G296).

La v11 → v12 (fase 11, G597) es otra vez **una sola migración para toda la fase**, con un solo dueño: `MIGRATION_11_12` concatena las columnas nuevas de tablas que ya había (`ALTER_V12`, en `LectioDatabase`) y las marcas del lector (`CREATE_V12_ANNOTATIONS` e `INDEX_V12_ANNOTATIONS`, en `AnnotationSchema.kt`). Lo que llega a las filas que ya había:

- **`text.series` y `text.seriesIndex` llegan nulos, y es el hecho** (G592): hasta la v12 ninguna importación leía series, así que de ningún texto se conocía.
- **`book_quiz.scope` llega en `'BOOK'` y `chapterSegmentId` nulo**, y tampoco son centinelas (G595): hasta la v12 no existía el cuestionario de un capítulo.
- **Los cuatro campos nuevos de la configuración congelada sí llevan centinela** (G588), en `session` y en `session_step`, porque ahí sí hay algo que no sabemos: aquellas sesiones pintaron su texto con algún interlineado, justificado o no, con o sin guiones, y no se guardó. `cfg_lineHeightEm` llega a -1, como `cfg_questionsPerBlock` en la v4; los tres booleanos, nulos.
- **`bookmark` y `highlight` nacen vacías**: antes de la v12 no se podía marcar ni subrayar. Cada una cuelga de `text` en `CASCADE` y lleva el índice de `textId`, que es el de su única lectura y el que evita recorrer la tabla entera al borrar un texto.

Pensada para el SQLite 3.18 de la API 26: solo `ALTER TABLE … ADD COLUMN` y `CREATE`, sin ningún `UPDATE` y sin recrear ninguna tabla —de `session` cuelgan en `CASCADE` sus pasos y sus fragmentos, de `text` sus segmentos y desde ahora sus marcas, y de `book_quiz` sus preguntas—. Los dos `DEFAULT` del SQL, `'BOOK'` y `-1`, están solo para poder añadir una columna `NOT NULL` a una tabla con filas, y son el valor que reciben esas filas; las entidades no declaran `defaultValue`. **Ningún índice nuevo** en las tablas que ya había: la única consulta que filtra por una de estas columnas, `BookQuizDao.openOf`, entra por el de `book_quiz.textId`. El `12.json` está en git. **La v12 todavía no ha llegado a ningún móvil por `instalar.sh`**: la única etiqueta es `movil-v2`, con la v11 dentro, así que la primera actualización que la lleve pasará por esta migración sobre la base del móvil, si para entonces existe.

El SQL de cada migración es el que Room genera para la versión de destino, copiado de su `schemas/…/N.json` con los índices incluidos, y va sobre `SQLiteConnection` para servir igual con el driver de las pruebas y con el `SupportSQLite` de la app. Los `DEFAULT` del `ALTER TABLE` de la v2 → v3 están solo para poder añadir columnas `NOT NULL` a una tabla que ya tiene filas: las entidades no declaran `defaultValue`, así que el esquema exportado no lo lleva y la validación cuadra.

**Los tests** (`MigrationTest`, `:core:database`), uno por salto y dos de guarda:

- una base vacía de la v1 migra hasta la última y Room la abre;
- la v1 con un texto pegado y su sesión —las 91 columnas de entonces— migra a la v2 sin perder nada campo a campo, `removedAt` llega nulo, `text_segment` se puede usar con su clave ajena y su `CASCADE`, y ese texto, que tiene una sesión, no se borra: se quita;
- la v2 con un texto, un trozo y una sesión que lo leyó migra a la v3 y cada columna nueva trae **su** centinela, comprobado uno a uno, con `index_session_segmentId` creado y los segmentos de ese texto ya protegidos porque su trozo se leyó;
- la v3 con una sesión migra a la v4: las tres tablas de la comprensión nacen vacías con sus índices, `difficultyFormulaId` llega como `"DIFFICULTY_1"` y `cfg_questionsPerBlock` y `cfg_optionCount` como `-1`;
- la v4 con un texto migra a la v5 con `reservedFor = "UNKNOWN"`, que al elegir texto cuenta como no reservado;
- la v5 con dos textos y tres sesiones —una medida y dentro del análisis, una medida pero excluida y una sin medir y abierta— migra a la v6 con reloj fijo: `role = "UNKNOWN"` en las tres y su lectura por Room, el perfil columna a columna (los totales solo de las cerradas; el mejor WPM y la mejor comprensión solo de la medida no excluida; `fatigueStreak` 0; `preferredWordsPerFixation` -1), nueve niveles con solo el 1 abierto en ese instante, las otras tres tablas vacías, y por `PRAGMA table_info` los tipos y la nulabilidad de las columnas que se añadieron antes de congelar la v6;
- la v6 con tres sesiones —una cerrada y medida del programa con dos fragmentos, una abierta con uno y una cerrada del modo 1 sin ninguno y con el papel sin registrar—, sus trozos, sus tramos, sus eventos y sus respuestas migra a la v7: por SQL, un paso 0 por sesión, igual a ella en cada una de las 81 columnas que comparten (la lista sale del esquema, no de la migración), el tipo, el estado, `forLevel` y el plan vacío de cada una, y nada borrado en cascada, con fragmentos y respuestas en el paso 0; leída con Room, cada paso 0 es su sesión campo a campo, la biblioteca y las guardas dan lo mismo que cuando leían `session`, y la sesión abierta se retoma desde su último fragmento y no desde su comienzo;
- una sesión de la v6 sin fragmentos toma en la v7 el tipo de su modo, y la tabla del SQL es la de `SessionStepRecord.kindFor`, modo a modo;
- la v10 con un texto pegado, un TXT y un PDF, una sesión de un texto completada con su paso 0 y una sesión completa cuyo paso 2 leyó entero un trozo del PDF migra a la v11 (fase 9, un solo caso para las tres áreas): `pageMap` es `'UNKNOWN'` solo en el PDF y nulo en el pegado y en el TXT; `continuedToEnd` a 0 y `sittingId` nulo en cada sesión y en cada paso, con su nulabilidad; **ninguna otra columna cambia**, comparado fila a fila con lo que había; `text_summary` nace vacía con su índice único y sin claves ajenas, y `book_quiz` y `book_quiz_item` vacías con sus tres índices y la pregunta colgando de su cuestionario en `CASCADE`, las tres con la nulabilidad de sus entidades; y leída con Room, el progreso y el marcador salen de lo que ya había —el trozo del PDF está leído y su marcador es la última palabra del fragmento—, la cola está vacía y no hay ningún cuestionario abierto;
- la v11 con el pegado y el PDF —este con su mapa de páginas—, una sesión de un texto de una tanda con su paso 0, la sesión con plan de la v10 con su fragmento y un cuestionario del libro con una pregunta migra a la v12 (fase 11, un solo caso): la serie nula en todos los textos; el alcance `BOOK` y sin capítulo en cada cuestionario; `cfg_lineHeightEm = -1` y los tres booleanos nulos en cada sesión y en cada paso, con su nulabilidad; **ninguna otra columna cambia**, comparado fila a fila con lo que había; `bookmark` y `highlight` vacías, con su índice de `textId`, su clave ajena al texto en `CASCADE` y solo la nota admitiendo nulo; y leída con Room, la configuración de cada sesión y de cada paso dice «no se registró» en los cuatro campos, la tanda y la continuación siguen, y el cuestionario abierto es el del libro y no sale al pedir el de un capítulo;
- una base nueva nace con los nueve niveles y el perfil `local` (vía `seed`), en dos arranques distintos;
- `timing.db` se crea en su v1 desde su esquema y Room la abre sin migrar;
- cada salto de versión de las dos bases tiene su `Migration`, que es la guarda que falla cuando alguien sube `VERSION` y se olvida del resto.

---

## 5. Exportación

Tres formatos, desde Ajustes → Datos:

| Formato | Contenido | Para qué |
|---|---|---|
| `lectio-sessions.csv` | Una fila por sesión, columnas planas | Abrir en una hoja de cálculo |
| `lectio-full.json` | Volcado completo, todas las tablas, con la versión de esquema de cada base (`lectio.db` y `timing.db`) y el `appVersionCode` de la app que lo escribió | Copia de seguridad y restauración |
| `lectio-research-bundle.zip` | `sessions.csv`, `steps.csv` (una fila por paso, desde la v7: el modo, el texto, el resultado y las doce columnas `cfg_*` de la configuración congelada que deciden su condición), `blocks.csv` (cada fragmento con su `stepIndex`), `segments.csv` (los instantes de `timing.csv` y `events.csv` son relativos a su segmento), `events.csv`, `answers.csv` (con el `stepIndex` de la lectura por la que preguntan y su `answeredAt`), `questions.csv`, `timing.csv`, `drills.csv`, `drill_trials.csv` (cada ensayo, marcados incluidos), `fatigue.csv`, `probes.csv` (cada sonda de retención diferida, **respondida o no**), `discontinuities.csv` (una fila por cambio de dispositivo registrado, desde la v9: la línea vertical de §5.1, para dibujarla también fuera de la app), `experiments.csv` (una fila por experimento preregistrado, con la predicción en sus cuatro columnas `pred_*`), `slots.csv` (el reparto de un experimento: qué brazo y qué trozo toca a cada sesión), `transfers.csv` (una fila por prueba de transferencia, con su número, el trozo que leyó y contra qué se equiparó), `book_quizzes.csv` (un cuestionario del libro o de un capítulo por fila, desde la v11: **no es una medida**), `book_quiz_items.csv` (sus preguntas tal como se enseñaron, con su respuesta), `bookmarks.csv` y `highlights.csv` (los marcadores y los subrayados del lector cómodo, desde la v12: tampoco son una medida), `README.md` con el diccionario de variables y `schema.json` | Análisis en R/Python |

**La fuerza (fase 12)** va en el volcado como una sección propia, con la versión de `strength.db`, y en el paquete con cinco ficheros más: §7.6.

**Los tres nombres de la tabla son los de la exportación que se pide a mano**, donde el usuario elige el destino y no hay nada que pisar. La **copia diaria automática** (§5.1 punto 2) escribe el mismo volcado que `lectio-full.json` con el día en el nombre, `lectio-full-AAAA-MM-DD.json`, y el motivo está en §5.2: un nombre fijo en una carpeta que nadie limpia haría que cada copia destruyera la anterior.

El `README.md` del paquete se genera automáticamente e incluye el diccionario de cada columna, las unidades y una advertencia sobre `timingValid`. Sin diccionario, un CSV de 40 columnas es inútil dentro de seis meses.

Lo que fijó la fase 7 al escribir `:data:export` (el módulo 41), por si alguna vez se lee un CSV de estos sin tener el código delante:

- **Separador de campos `,` y separador decimal `.`**, no la coma decimal del español, y todo número formateado con `Locale.ROOT`. Con el móvil en español, `String.format("%.3f", 0,85)` da «0,85» y **parte la columna en dos**; y `,` + `.` es lo que leen `read.csv` y `pandas.read_csv` sin argumentos.
- **Una celda vacía es «no hay dato», nunca un cero.** Es la misma distinción que P1 hace en la interfaz, en el único sitio donde de verdad se puede perder: una `comprehension` vacía significa que esa lectura no tuvo preguntas que puntuaran; un cero significaría que se respondieron y se fallaron todas.
- **La regla 2 en un fichero de datos.** Se exporta **todo**, también las sesiones sin comprensión: quitarlas sesgaría el fichero, porque se irían justo las lecturas libres, que son la mayoría, y quien mirase las que quedan concluiría otra cosa. La regla se cumple donde importa, que es que un WPM no se pueda leer como validado por error: `comprehension_measured` va como columna propia —para que un filtro no dependa de cómo trate los vacíos la herramienta de turno—, `effective_wpm` sale vacío cuando no hay comprensión, y el `README` lo dice con esas palabras.
- **Una fila que no case con su cabecera no se escribe.** Es el fallo más caro de un CSV: no rompe nada al escribirlo, desplaza todas las columnas de la derecha, y quien lo lea analizará una variable creyendo que es otra. Vale más una exportación que no sale que una que miente.
- **El orden de las columnas es contrato** y no cambia: un script que lee por posición se rompería en silencio. Las columnas nuevas van al final, con una excepción escrita desde la v12: en `sessions.csv` y `steps.csv` el bloque de las doce `cfg_*` va **siempre al final**, y lo nuevo entra delante de él (abajo, «Lo que fijó la fase 11»).
- **`experiments.csv`, `slots.csv` y `transfers.csv` ya viajan**, escritos en la capa C de la fase 8 sobre las tablas que trajo la **v10** (§2.9): los tres salen en el paquete con su cabecera y su sección del `README`, y las tres tablas salen en el volcado. Lo que fijaron al escribirse está debajo, en su propio bloque. Salen vacíos mientras no haya experimentos, y hay **dos motivos distintos** para que salgan vacíos que conviene no confundir: que no haya ninguno preregistrado —la pantalla es la capa D— y que la consulta que los lee de la base no esté escrita, que es la otra mitad de la capa C. Cuál de los dos está resuelto lo dice doc. 08 §8, que es donde vive el estado; lo que no cambia es la lista de ficheros. `drills.csv` viaja desde que la fase 6 trajo `drill_result`.
- **`probes.csv` lo añadió la fase 7** y no estaba en esta lista, porque la lista se escribió antes que la tabla. Va porque **la sonda que nunca se respondió no está en ningún otro sitio**: sus respuestas están en `answers.csv`, pero una fila con `completedAt` vacío es una cita a la que el lector no acudió, y es justo la que desaparece si solo se exportan las respuestas. Una curva de retención dibujada sin ellas sale mejor de lo que fue.
- **`discontinuities.csv` lo añadió también la fase 7**, tampoco estaba en esta lista y entra por la misma razón que `probes.csv`: **el hecho no está en ningún otro fichero del paquete**. `sessions.csv` lleva un `device_model` por sesión, y de ahí no se deduce —no distingue «cambié de móvil y traje mi historial» de «leí una sesión en la tablet», no dice de dónde vino la copia, y no existe hasta que hay una sesión nueva después de restaurar—. Quien dibuje `achieved_wpm` contra el tiempo en R o en Python necesita la línea vertical de §5.1 **igual que la necesitaría** el panel de la app, donde hoy no la dibuja nadie: sin ella, el salto entre dos meses se lee como progreso cuando lo que cambió fue la pantalla y el reloj de fotogramas. Lo que el fichero **no** dice va en el `README`: cero filas es «no se registró ningún cambio de dispositivo», **no** «no hubo ninguno» —una base que viene de la v8 no tenía dónde anotarlo, y un cambio de móvil hecho con el respaldo del sistema no pasa por la restauración de un volcado y no deja marca (doc. 00 P1)—.
- **Las tablas vacías viajan con su cabecera y sin filas**, que no es lo mismo que no viajar: un fichero ausente se lee como «esta versión no exportaba eso» y uno de cero filas, como «no hubo ninguno». **Desde la fase 8 no queda ninguna fuera**: las tres que eran la excepción —`experiments.csv`, `slots.csv` y `transfers.csv`— viajan con su cabecera mientras no haya experimentos, que es justo lo que hay que poder distinguir de un fichero que falta.
- **El `schema.json` se genera de las cabeceras de verdad**, no de una lista escrita aparte, y un test compara fichero a fichero lo que declara con la primera línea de cada CSV.
- **El paquete es reproducible byte a byte** —la marca de tiempo de cada entrada es la de la exportación, no la del reloj al escribir— y el `README.md` va el primero dentro del `.zip`, antes del esquema y de los datos.
- **Las opciones de un ítem van en cinco columnas fijas** (`option_0..option_4`): son prosa española y cualquier separador puede aparecer dentro de una opción. Cinco es el máximo que el doc. 10 §75 llegó a proponer; un ítem con más falla la exportación en vez de perder opciones en silencio.
- **`questions.csv` lleva las respuestas correctas**, porque sin ellas no se recalcula ninguna comprensión, y el `README` dice lo que eso implica con N = 1: **leer tu propia exportación gasta el corpus**.
- **El volcado y el paquete llevan tablas distintas, y el volcado lleva más.** La fase 7 descubrió que `lectio-full.json` **no era completo**: le faltaban `text`, `text_segment`, `adaptive_state`, `adaptive_update`, `level_progress` y `user_profile`. Sin las dos primeras, una restauración deja cada sesión apuntando a un `textId` que no existe; sin las otras cuatro se pierde la curva, la velocidad sostenible y la meseta, que es lo más irreemplazable que hay después de las sesiones. Ahora van, y **no** al paquete de investigación, cuya lista de ficheros la fija esta misma sección: son dos ficheros con dos propósitos.
- **La consulta de exportación de `text` incluye las filas retiradas** (`removedAt` no nulo), al contrario que la de la biblioteca: si no fueran, restaurar resucitaría un texto que se había quitado.
- **El volcado no lleva los cuerpos de los textos**, que viven en `filesDir/texts/` y **tampoco viajan en el respaldo de la nube** (§5.1): el único camino automático que se los lleva es la transferencia directa entre dispositivos de Android 12 en adelante. Restaurar solo con el JSON —o desde la nube— deja filas de `text` cuyo `contentPath` apunta a un fichero que no está: quien restaure tiene que comprobarlo y decirlo, y lo que lo arregla es reimportar el mismo documento (§5.1). Desde la fase 11 tampoco lleva sus estilos, que van con el cuerpo, ni sus portadas, que sí viajan en el respaldo del sistema; reimportar repone las dos cosas (§2.1).

**Lo que fijó la fase 8 al escribir los tres ficheros de los experimentos** (capa C), por el mismo motivo que la lista de arriba: sin el código delante, estos tres se leen igual de mal.

- **La predicción viaja en cuatro columnas y no en prosa**: `pred_metric`, `pred_direction`, `pred_favored_arm` y `pred_minimum_difference`. Es la razón de ser de `experiments.csv`: el informe de doc. 08 §3.2 tiene que decir «se cumple» o «no se cumple», y para comprobar ese veredicto **fuera de la app** hacen falta las cuatro piezas por separado. La diferencia mínima va **sin signo** —la dirección la pone su columna— y en las unidades de `pred_metric`: con `COMPREHENSION_RAW` es 0..1 y no puntos porcentuales. Con `pred_direction = NO_DIFFERENCE` el brazo favorecido va vacío y la diferencia mínima **no sobra**: es lo que hace comprobable la predicción negativa, porque sin ella «sin diferencia» solo se cumpliría con dos números idénticos. `hypothesis` y `conclusion` sí son prosa, y una `conclusion` vacía significa que el usuario no la ha escrito: la app no escribe nunca ahí (doc. 10 §132b).
- **Los tres ficheros no llevan ninguna columna de resultado**, y así la regla 2 se cumple por «ninguna de las dos» y no por «las dos», que era la otra mitad elegible. Ni un WPM medido ni una comprensión: el resultado de una sesión está en `sessions.csv` y el de una prueba de transferencia, en el paso de `steps.csv` que la leyó, unido por `(session_id, step_index)`. `target_wpm` sí va, porque es un WPM **pedido** que congeló el preregistro y un WPM pedido se puede mirar solo (doc. 10 §179a). Hay un test que lo vigila sobre las tres cabeceras.
- **Los brazos van en columnas fijas** `arm_count`, `arm_0` y `arm_1`, como las cinco opciones de un ítem, aunque el motivo aquí es otro: el orden que congeló el preregistro —el que rotula las dos columnas del informe— se lee en el nombre de la columna, y `pred_favored_arm` se comprueba contra ellas sin partir ninguna cadena. Un experimento con más brazos **falla la exportación** en vez de perder el tercero, y `arm_count` distingue «un solo brazo» de «el segundo no se escribió».
- **Un `matched` vacío no es un `0`** en `transfers.csv`, y es la columna donde la nulabilidad del paquete se gana el sueldo: vacío es «no había con qué equiparar» —la primera prueba de ese número, y entonces `reference_segment_id`, `difficulty_delta` y `length_ratio` van vacíos también—, `0` es que los dos trozos no cumplieron las tolerancias de aquel día y `1` que sí. Un `0` no invalida la prueba: dice que la comparación con la anterior es más débil (doc. 08 §4.2, decisión 12 de la fase).
- **`experiment_run_id` es la columna por la que se une**, y por eso se llama así y no `experiment_id`: es exactamente la que ya trae `sessions.csv`. Con `slots.csv` solo se comprueba **el contrapeso** —`arm` ordenado por `session_index` es la secuencia ABBA, y con `text_assignment_seed` se puede volver a sortear—, y **el emparejamiento por dificultad hay que cruzarlo**: aquí no hay ninguna dificultad y el paquete no trae la tabla de trozos, así que sale de unir el `session_id` de la plaza con `sessions.csv`. Las plazas sin leer no tienen ninguna dificultad a la que mirar en este paquete, y el `README` lo dice con estas palabras.
- **`ended_at` vacío es «en curso», y hay que contar las filas abiertas en vez de suponer que hay una.** Que haya como mucho una lo garantiza el preregistro dentro de su transacción (§2.9), y **la restauración no atraviesa esa transacción**: una copia restaurada puede traer otra. Decir «como mucho una» en el `README` habría sido afirmar de un fichero lo que solo vale para la base que lo escribió.
- **El `README` no dice cuál de las cuatro pruebas de transferencia es el juez del proyecto**, aunque doc. 08 §4.2 lo diga: es la decisión 6 de la fase (doc. 10 §134c) y un diccionario que lo contara se leería antes de la siguiente prueba, que es exactamente el esfuerzo extra que no se quiere provocar. Lo que sí dice es que `probe` es **1..4** y que contar filas ahí no cuenta las seis pruebas del plan.

**Lo que fijó la fase 9** (la v11), por el mismo motivo:

- **El paquete tiene 18 CSV**, más el `README.md` y el `schema.json`: gana `book_quizzes.csv` y `book_quiz_items.csv`. **No estaban en la lista de esta sección** y entran por la razón de `probes.csv` y `discontinuities.csv`: **el hecho no está en ningún otro fichero**. Las respuestas del cuestionario del libro no van a `answers.csv` —a propósito, para que ninguna media, serie ni el adaptativo puedan contarlas—, y lo que se enseñó no se puede reconstruir de `questions.csv`: el orden de las opciones sale de un sorteo, y el conjunto se puede reescribir mientras nadie lo haya respondido en `answer`. Las dos tablas van **también al volcado**, porque sin ellas restaurar perdería lo respondido y el recuento de la ficha, y una pregunta ya preguntada volvería a salir como nueva.
- **`book_quizzes.csv` no lleva ninguna comprensión ni ningún WPM**, y el diccionario dice antes que nada que **no es una medida**: las preguntas las escribió un modelo en el PC del lector, con calidad B y sin la revisión humana que pide una medida. Ninguna columna de `sessions.csv` ni de `steps.csv` cambia por un cuestionario del libro. Sus cuatro últimas columnas son el alcance congelado al crearlo, y un `completed_at` vacío es «no se entregó», un hecho.
- **`book_quiz_items.csv` lleva las opciones en el orden en que se enseñaron**, en las mismas cinco columnas fijas que `questions.csv`, y con ellas `correct_index` y `selected_index` **en ese orden**: compararlos con el `correct_index` de `questions.csv` daría aciertos que no lo son. La permutación que lleva de uno a otro es `option_order`, en una sola celda separada por `|` —«2|0|3|1», su posición `i` es el índice, en las opciones de la pregunta original, de la que se enseñó en la posición `i`— y no por comas, para no tener que entrecomillarla. En la base es `"2,0,3,1"`: el separador cambia al exportar.
- **Tres estados en las cuatro columnas de la respuesta, y ninguno es un cero** (doc. 00 P1): sin corregir, las cuatro vacías; en blanco, `selected_index` vacío e `is_correct = 0`; respondida, `selected_index` puesto. Un `is_correct` vacío no es un fallo: contarlo como `0` sumaría como falladas las preguntas de un cuestionario abandonado. Y la app da el resultado **en recuento**, nunca en porcentaje, y el diccionario lo dice.
- **`text_summary` va solo al volcado**, y no es un olvido: no es una medida ni un hecho del entrenamiento, es la salida de un modelo y el estado de una cola, y las preguntas que dejó ya viajan en `questions.csv`, con `generator_id = REMOTE_LLM` y una `generator_version` que contiene `+book-`. En el volcado sí, porque es de donde se restaura: sin ella una restauración volvería a encolar y a **enviar al PC** cada trozo ya resumido, que rompe la promesa de doc. 10 §145. El `README` lo cuenta entre lo que el paquete no trae.
- **`sessions.csv` y `steps.csv` acaban en `continued_to_end` y `sitting_id`**, al final, como toda columna nueva, y las dos se leen mal si se leen solas. Un trozo está leído si `completed` o `continued_to_end`, y `completed` sigue siendo lo único que puede medir comprensión. Un `sitting_id` vacío es «no la abrió una tanda», no «no se leyó encadenada» (§2.3). Y **contar filas de `sessions.csv` no cuenta sesiones de entrenamiento**: una tanda de cuarenta trozos son cuarenta filas y una sola sesión, que es como la cuenta la app; para contar como ella, los `sitting_id` distintos y, en las filas sin tanda, cada `session_id`. Desde la v12, solo entre las filas cerradas, con `planned_by` `FREE` o `LEVEL_PROGRAM` y con `mode` distinto de `COMFORT`: las tandas del lector cómodo también llevan `sitting_id`, y sin ese filtro cada una contaría como una sesión de entrenamiento más. Las sesiones de una tanda no miden comprensión (`comprehension_measured = 0`).
- **`text.pageMap` viaja solo en el volcado**, dentro de su registro, como el resto de `text`, que el paquete no lleva. Las tres columnas nuevas de `text`, `session` y `session_step` no piden nada más: sus registros son `@Serializable` y las llevan dentro.

**La configuración congelada en el paquete: las once columnas `cfg_*`.** Lo encontró la auditoría de datos al cerrar la fase 9, **fuera de su alcance**: esta misma sección y el KDoc de `StepCsv` decían que `steps.csv` llevaba «la configuración» de cada paso, y no la llevaba ninguna columna. El snapshot solo viajaba en `lectio-full.json`, y el `README` del paquete no lo advertía. Se resolvió **añadiendo las columnas**, no corrigiendo la frase, porque debajo había un defecto de medida y no una promesa de más:

- **El texto continuo en dos columnas no se podía separar de la condición de control.** Se guarda con `mode = CONVENTIONAL` (doc. 10 §119c) y lo único que lo distingue es `columnCount`; la app los trata aparte —ni los promedia juntos ni alimenta la curva con el segundo (`readsInColumns`, `:domain`)—, y quien analizara el paquete en R los habría mezclado **sin enterarse**. Es exactamente la razón por la que el marcapasos sí es un modo propio y no un ajuste (doc. 10 §54d): una sesión de control que no es de control tiene que poder separarse. La lectura en columnas nunca llegó a tener modo, así que se separa por su configuración, y su configuración tenía que viajar.
- **La regla de qué entra**, que es lo que impide que esto crezca hasta las 56 columnas del snapshot —60 desde la v12—: entra un campo si **dos filas con el mismo `mode` y el mismo `nominal_wpm`** serían condiciones distintas por su culpa, y no se deduce de ninguna columna que ya viaje. Son once: `cfg_timing_mode`, `cfg_column_count`, `cfg_words_per_fixation`, `cfg_fixations_per_line`, `cfg_guide_level`, `cfg_orp_strategy_id`, `cfg_orp_proportion`, `cfg_chunk_timing_id`, `cfg_chunk_fixed_cost_millis`, `cfg_questions_per_block` y `cfg_option_count`. Las dos últimas no son condiciones de presentación sino **de la medida**: `cfg_option_count` es la *k* sin la cual `comprehension_corrected` no se recalcula.
- **Las dos de la agrupación entran aunque parezcan parámetros**, y es la excepción que conviene explicar: el reparto del tiempo de un bloque agrupado (`ChunkFit`) **no está guardado en ninguna tabla porque se recalcula desde el snapshot** (doc. 09 G93), y de ese recálculo sale la precondición `fit.exact` con la que el experimento D decide si una lectura cuadró (G63). Sin `cfg_chunk_timing_id` y su `cfg_chunk_fixed_cost_millis`, ese filtro no se puede repetir fuera de la app, que es justo para lo que existe el paquete.
- **Qué queda fuera y por qué.** Lo que el modo ya dice —el ORP encendido, los grupos, la página y el marcapasos, cuyo `pacerWpm` va además en `nominal_wpm`—; los parámetros de la temporización natural, que modelan la duración **dentro** de un bloque y no la condición del bloque, con `cfg_timing_mode` diciendo ya si se aplicaron; y la apariencia, que es un confusor longitudinal y no una condición. Todo eso sigue en `lectio-full.json`, y ahora el `README` lo dice **nombrando los campos**, que es la diferencia entre una advertencia y una lista de la compra.
- **Van al final de las dos cabeceras y en el mismo orden en las dos**, detrás de `continued_to_end` y `sitting_id`: el orden es contrato y las columnas nuevas no mueven ninguna de las que ya se leen por posición. Viven en un solo sitio (`ConfigCsv`) y las dos cabeceras lo concatenan, así que no pueden desincronizarse, y el `schema.json` sale de las cabeceras de verdad.

**Lo que fijó la fase 11** (la v12), por el mismo motivo:

- **El paquete tiene 20 CSV**: gana `bookmarks.csv` (`bookmark_id`, `text_id`, `body_offset`, `quote`, `created_at`) y `highlights.csv` (`highlight_id`, `text_id`, `start_offset`, `end_offset`, `quote`, `color`, `note`, `created_at`, `updated_at`). No son una medida y no cambian ninguna otra columna; viajan porque son del lector, no se pueden rehacer y no están en ningún otro fichero (P4). Los offsets son del **cuerpo entero** del texto, no de un trozo, así que no se cruzan con los de la evidencia de `questions.csv`; y como el cuerpo no viaja en el paquete, cada fila trae su `quote`, guardada tal cual (§2.1), que no sirve para saber dónde acaba una marca: eso lo dicen los offsets. `color` va por su nombre. Una `note` vacía es «sin nota», y una nota que se escribió y se dejó vacía sale igual: solo `lectio-full.json` distingue las dos.
- **`book_quizzes.csv` acaba en `scope` y `chapter_segment_id`**, al final y con su entrada del diccionario: `BOOK` o `CHAPTER`, y el capítulo, vacío en uno del libro. `chunks_read` y `chunk_count` son los del alcance; `book_finished` y `chunks_pending`, siempre del libro (§2.11). Una fila `CHAPTER` no dice que el capítulo se terminara.
- **`probes.csv` acaba en `reread_in_pages`** (G596): `1` si entre el final de la lectura medida y la respuesta se releyó **ese mismo trozo en páginas**. La tarjeta de retención de la app deja esas sondas fuera de la curva y lo dice —y las sigue contando entre las pedidas, para que una ventana no pase a «nunca pedida»—, y la regla es una sola, `rereadInPages` (`:domain`), que el paquete aplica al exportar. Para comprobarla con `steps.csv` y `blocks.csv`:
  1. la **lectura medida** es el paso del fragmento `origin_block_id` o, si la sonda no nombra fragmento, el paso 0 de `origin_session_id`; si no se encuentra, `0`;
  2. **su final** es `scheduled_for` menos el plazo de su ventana, 24 horas o 7 días;
  3. **la relectura** es un paso `COMFORT`, abierto o cerrado, del mismo trozo —o del mismo texto, si la lectura medida no tenía trozo— cuyo `started_at` es **posterior** a ese final y **anterior** al `completed_at` de la sonda;
  4. y tiene que haber **dejado palabras antes de la respuesta**: algún fragmento suyo `COMFORT` con `words_presented > 0` y un `ended_at` que no pase del `completed_at` de la sonda, que es lo mismo que cuenta como leído en `read_in_pages_before`. Un paso en páginas que quedó abierto sin ningún fragmento no leyó nada y no la marca.

  Una sonda sin responder da `0`: no hay respuesta que una relectura pudiera tocar. No se guarda en ninguna tabla.
- **`sessions.csv` y `steps.csv` ganan `read_in_pages_before`** (G676), detrás de `sitting_id` y **delante del bloque `cfg_*`**, que sigue al final porque se lee por posición. Vale `1` en una lectura medida —de cualquier modo salvo `COMFORT`— de un trozo del que ya se habían leído palabras en páginas antes de empezarla, con la regla de la sexta causa (§2.3); en `sessions.csv`, si lo cumple alguno de sus pasos. No se guarda: se deduce al exportar con `readInPagesBeforeAmong`, la misma regla que usa la app al cerrar. Como la app decide al cerrar y el paquete deduce al exportar, una sesión cerrada antes de la regla puede llevar `1` aquí y `0` en `excluded_from_analysis`; y una fila con `1` puede estar fuera además por otra causa. **El precio de ponerla ahí**: respecto de un paquete de la v11, las once `cfg_*` se corren una posición. Un script que las lea por su nombre no lo nota.
- **Las filas `COMFORT`** de `sessions.csv` y `steps.csv`, y sus fragmentos de `blocks.csv`, no son una medida, y el diccionario lo dice antes que nada: `excluded_from_analysis` siempre `1`, `nominal_wpm` `0`, la comprensión vacía y un `achieved_wpm` que no es una velocidad medida en ninguna condición. Sus `cfg_*` son las de una página sin temporización, ni ancla, ni grupos, y la apariencia que congeló cada fila —los cuatro campos nuevos de §2.3 incluidos— viaja solo en `lectio-full.json`.
- **En el volcado**, las dos tablas nuevas van con las claves `bookmarks` y `highlights`, **detrás de** `texts` y `textSegments`, que es el orden en que hay que restaurarlas: su `textId` es clave ajena. La serie va dentro del registro de cada texto, el alcance dentro de cada cuestionario y los cuatro campos nuevos dentro de cada `config`.

**La versión de la app en lo exportado** (07-10-2026, G545), que hay dos y no dicen lo mismo:

- **La del fichero.** En la raíz de `lectio-full.json`, `appVersionCode` es el `versionCode` de la app que **escribió el volcado** —la exportación lo lee del paquete instalado—, y la cabecera del `README.md` del paquete lo da como «app N». `FullJsonReader` lee 0 si falta. No dice nada de cuándo se midió lo que va dentro.
- **La de cada medida.** Cada sesión, cada pasada y cada experimento llevan la suya (§2.3, §2.8, §2.9): en el volcado, dentro de su registro, y en el paquete, en la columna `app_version_code` de `sessions.csv` —la misma cabecera que `lectio-sessions.csv`—, `drills.csv` y `experiments.csv`. La de una sesión es la de cuando se **abrió**: una retomada tras actualizar conserva la de antes (§2.3, G568); la de una pasada, la de la app con que se hizo; y la de un experimento, la de su **preregistro**, mientras cada una de sus sesiones lleva la suya (§2.8, §2.9). Ni `steps.csv` ni `blocks.csv` la llevan: un paso y un fragmento se unen a su sesión por `session_id`. Un volcado escrito por la 5 puede traer sesiones de la 2, y una fila restaurada conserva la suya.
- **Un 1 no dice qué código midió.** Lo llevan todas las compilaciones hasta el 07-10-2026, de la fase 0 a la auditoría posterior a la fase 9, así que esas filas solo se separan por fecha (`started_at`, `completed_at`); un número de 2 en adelante es el N de la etiqueta `movil-vN` que `instalar.sh` deja en el commit que instala (doc. 02 §7). A 07-10-2026 el `README` del paquete da el número en su cabecera y **no explica** la columna ni qué significa un 1.

**Dos cosas que el diccionario tiene que decir bien** (v7, fase 6):

- **`session.retentionImmediate` no es la retención** y no se ofrece como tal: es una columna muerta (§2.3). La retención es un paso con `delayBucket = MIN_10` en `steps.csv`, y sus respuestas están en `answers.csv` con el `stepIndex` de la lectura por la que preguntan.
- **`delayBucket` es una etiqueta de plan, no un retraso medido.** El retraso real es `answer.answeredAt` menos el `completedAt` del paso de lectura: una prueba «de 10 minutos» respondida a los 13 se registra a los 13 (doc. 06 §7), y una «de 24 horas» a las 40 h se agrupa aparte. Analizar el olvido con la etiqueta en vez de con la diferencia es analizar lo que se pidió y no lo que pasó.

Importación: restaurar desde `lectio-full.json` con detección de conflictos por `contentHash` y `sessionId`.

**El mismo texto con otro identificador se enlaza, no se tira** (auditoría del 02-10-2026). Era el defecto más caro de la restauración, y venía de que esta sección solo decía «detección de conflictos por `contentHash`»: cada instalación da a los doce textos curados un identificador nuevo y los carga al arrancar, antes de que se pueda restaurar nada, así que restaurar en un móvil nuevo encontraba **siempre** los doce con el mismo `contentHash` y otro identificador. El texto de la copia se descartaba —correcto, la biblioteca no puede acabar con dos veces el mismo texto— pero nadie reasignaba el identificador, así que se caían en cascada **todas** las sesiones sobre texto curado, que son justo las medidas (regla 8), y encima los conjuntos curados quedaban «sin usar» y los reservados de la línea base, «sin leer». El enlace es por tanto el caso normal y no el raro. Las reglas, que las decide el plan antes que nada:

1. **Candidato** es el texto de la copia cuyo `contentHash` está aquí con **otro** identificador y cuyo propio identificador no está aquí. Con el mismo identificador no hace falta nada —el `IGNORE` ya hace lo correcto— y anunciarlo diría algo falso de la biblioteca en el caso más frecuente, que es restaurar dos veces el mismo fichero.
2. **Todo o nada por texto.** Se enlaza solo si **todos** sus trozos de la copia encuentran aquí uno del mismo tipo, en el mismo orden y con el mismo contenido (`"textId|kind|orderIndex|contentHash"`, una sola función que arman igual el plan y quien lee la base: si las dos formas se separaran, no se enlazaría nada y todo volvería a caerse sin que fallara ningún test). Un curado coincide siempre; un PDF reimportado, solo si se troceó igual. Un texto **sin ningún trozo** en la copia **no se enlaza**, aunque «todos sus trozos coinciden» se cumpliría en vacío: sin trozos no hay con qué comprobarlo, y lo que nombrara un trozo del móvil viejo quedaría apuntando a nada.
3. **Se reasignan los identificadores, y antes de filtrar**, para que la cascada vea ya las referencias apuntando a los textos de aquí. Se reescribe cada columna que nombra un texto o un trozo: `textId` y `segmentId` de las sesiones y de los pasos, el `segmentId` del conjunto de preguntas, el texto y el trozo de una plaza de experimento, los tres de una prueba de transferencia (`textId`, `segmentId` y `referenceSegmentId`), el texto de un cuestionario del libro, su capítulo si es de un capítulo (v12) y el capítulo y la evidencia de sus preguntas, el texto de cada marcador y cada subrayado (v12), y el texto, el trozo **y el identificador** de una fila de la cola del modelo del PC —su `id` lleva el texto dentro (`SummaryPlanner.idOf`), y con el viejo la fila de la copia no chocaría con la que esta instalación ya tuviera—. Las respuestas, las sondas, la fatiga, los fragmentos y el registro del adaptativo no nombran ninguno. Los identificadores de los conjuntos de preguntas **no** cambian: los curados salen de su contenido y los del libro llevan el identificador viejo dentro de su `generatorVersion` como nombre y no como referencia (§2.5). El texto y los trozos de la copia no se escriben, porque ya están aquí.
4. **Enlazar no es fundir**, que es la regla general de esta sección aplicada a la ficha. Del texto enlazado se queda la fila de aquí **entera**, y lo que la copia decía de ella —`lastOpenedAt`, `removedAt`, un género cambiado a mano— no se toma: una restauración no elige entre dos fichas. Lo que sí queda bien es lo que sale de las lecturas, como cuándo se leyó por última vez, porque sale de `session_step` y los pasos sí entran.
5. **Dos avisos, y cada uno cuenta una cosa distinta.** `TextsRelinked` cuenta los enlazados y **no dice que entre nada**: restaurar dos veces el mismo fichero los vuelve a enlazar sin escribir una sola fila —el texto de la copia nunca se escribe aquí, así que su identificador sigue sin estar—, y lo que es verdad en las dos pasadas es que nada de lo que colgaba de ellos se pierde. `DuplicateTexts` cuenta ahora **solo los que no se pudieron enlazar**, y quien lo pinta tiene que dar esa causa, la de los trozos: el mismo contenido con otro identificador lo tienen también los que sí se enlazan, y con los dos avisos juntos el mismo motivo no puede explicar dos resultados opuestos. Lo que no se enlaza sigue el camino de la cascada, como antes, menos sus marcas desde la v12 (abajo, «La restauración en la v12»).
6. **Los huérfanos se cuentan contra la copia ya enlazada**, no contra el fichero. Los trozos de un texto enlazado no se escriben porque ya están aquí, y contarlos como huérfanos afirmaría una pérdida que no hubo.

**La restauración de las tres tablas de la v10** (fase 8, capa C). Vale la regla general —una restauración **no es una fusión**: lo que ya está se queda, lo que falta se añade, y de eso se encarga el `IGNORE` de cada inserción y no el plan—, y encima de ella hay cinco decisiones que no son mecánicas. Las toma el plan de la restauración, que es quien decide qué entra; quién las escribe luego en Room es la otra mitad de la capa C, y su estado lo lleva doc. 08 §8.

1. **`experiment_run` entra entero y sin filtrar**, como el estado del adaptativo, los niveles, el perfil y las marcas de cambio de dispositivo: un experimento no cuelga de ninguna sesión ni de ningún texto, es un hecho del historial del lector. Filtrarlo por sus sesiones sería peor que perderlo, porque dejaría fuera el **preregistro**, que es lo único que distingue una predicción de un comentario escrito después de ver los números (doc. 08 §2). Que no se reescriba el que ya esté lo hace la base.
2. **Y la restauración dice cuántos entran «en curso»** (`endedAt` nulo), con un aviso propio. No es cosmético: mientras haya uno abierto no se puede preregistrar otro, y ese «como mucho uno» lo garantiza la transacción del preregistro, que la restauración **no atraviesa**. Si entra uno abierto, el usuario tiene que enterarse por el informe y no por una negativa que no espera. El aviso cuenta **los que entran** y no los que trae el fichero —uno que ya estuviera con ese mismo identificador no lo escribe esta restauración y ya bloqueaba antes, igual que un texto solo es duplicado si su identificador es otro—, y por eso **no puede prometer que cerrando esos se pueda preregistrar**: esta base puede tener además el suyo abierto, y el plan no lo puede ver.
3. **`experiment_slot` entra solo si su experimento va a estar** —importado ahora o ya presente en la base—, porque `runId` es clave ajena con `CASCADE` (§2.9) y una plaza sin su experimento no significa nada. Las que se quedan fuera se cuentan como **huérfanas**, igual que los pasos sin su sesión; `experiment_run` no aparece en ese recuento porque entra entero y la diferencia es siempre cero. Y de la clave ajena sale el orden: **los experimentos se insertan antes que sus plazas**, que es también el orden en que el volcado escribe las tres tablas. Lo de «ya presente» pide los identificadores que la base tiene, y quien arma el plan los tiene que pasar: si no los pasa, una plaza cuyo experimento solo está en la base se descarta como huérfana y un experimento en curso que ya estaba se cuenta como que entra.
4. **La plaza conserva su `sessionId` aunque esa sesión no se haya importado**, y esta es la decisión que no es mecánica. Ponerlo a null «para que la plaza se pueda volver a leer» **inventaría historia**: diría que la plaza está libre cuando su trozo ya se leyó, y con ello soltaría un texto gastado para que una sesión de entrenamiento lo usara como material nuevo, que es justo lo que la reserva de §2.9 existe para impedir. La plaza se queda **cumplida** y el informe dice **cuántas** quedaron así: su lectura no está en esta base, así que ese experimento no se puede analizar entero aquí. Eso es la verdad, y esconderla sería peor. Lo que su recuento cuenta, porque de ahí depende cómo se pueda redactar: de las plazas que pueden entrar, las que nombran una sesión que no está —incluidas las que la base ya tenía, porque el hecho que describen sigue siendo verdad de esta base—, así que restaurar dos veces el mismo fichero vuelve a decirlo, y es correcto. Una plaza que **no** entra no se cuenta aquí además: ya se contó como huérfana, y contarla dos veces diría dos veces la misma fila. Y quien lo pinte **no puede ofrecer volver a leerlas**: nada en la app libera una plaza cumplida. En `slots.csv` es el mismo hecho visto desde fuera: un `session_id` que no aparece en `sessions.csv` es una plaza cumplida sin su lectura, no una plaza libre.
5. **`transfer_test` entra solo si su sesión va a estar**, como la fatiga y las sondas: el resultado de la prueba es el de un paso de esa sesión (§2.4), así que sin ella la fila no puede decir cómo salió. Una prueba que se cae por su sesión se cuenta como huérfana con las demás.

Y una que es de lectura y no de escritura: **el lector del volcado no comprueba nada del contenido de las tres tablas**, ni que la predicción sea coherente con los brazos. Una fila incoherente de un volcado de otra versión tiene que poder entrar y contarse en vez de hacer estallar la lectura; quien decide qué se escribe es el plan, y quien juzga una predicción incoherente es el informe, que tiene un veredicto para eso (doc. 08 §3.2).

**La restauración en la v11** (fase 9). La regla general no cambia, y encima de ella hay cinco decisiones, que toman `FullJsonReader` (qué se lee) y el plan de la restauración (qué entra):

1. **Un volcado de la v10 se acepta y se sube.** Hasta la fase 9 un volcado de otra versión se rechazaba siempre (`WrongSchema`), y la v11 habría dejado sin restaurar cada `lectio-full.json` escrito antes de actualizar —la copia diaria incluida—, con una sola salida: pedir una exportación nueva nada más instalar. La subida es **explícita y es la misma que la migración de la base**, columna a columna: `pageMap` a `"UNKNOWN"` en los PDF y a nulo en el resto, `continuedToEnd` a falso y `sittingId` a nulo en las sesiones y en sus pasos, y las tres tablas nuevas vacías (§4). No por casualidad: un volcado de la versión N es la base de la versión N en otro formato, y una subida que se apartara de su migración haría que la misma copia valiera distinto restaurada que migrada. `FullJsonReader` tiene escrita esa subida y ninguna más: **cualquier otra versión sigue saliendo por `WrongSchema`**, también una posterior a la app, que no se puede bajar.
2. **Y se lee con las reglas de la v10**, igual de estricto que las demás: un volcado que dice ser de la v10 y trae una columna o una tabla que la v10 no tenía **no es de la v10**, y se rechaza por esa tabla (`BrokenTable`) en vez de pisar lo que trae con los valores de la subida, que sería adivinar. El fichero sigue diciendo la versión que declara (`ParsedBackup.lectioSchemaVersion` vale 10), y el informe de la restauración no dice que se subió.
3. **Las tres tablas de la v11 cuelgan de su texto**, sin excepciones: `text_summary`, como los trozos, porque sin su texto no hay nada que resumir; `book_quiz`, por lo mismo, porque pregunta por lo leído de él; y `book_quiz_item`, **de su cuestionario** —`quizId` es clave ajena con `CASCADE`, y una pregunta escrita sin su cuestionario haría fallar la transacción entera—, que puede entrar ahora o estar ya en la base: los identificadores que la base tiene se los pasa al plan quien lo arma (`ExistingKeys.bookQuizIds`), como con las plazas y sus experimentos, y tampoco hay guarda que obligue a pasarlos. Lo que se cae se cuenta como huérfano, por tabla (`summaries`, `bookQuizzes` y `bookQuizItems`).
4. **`IGNORE` en las tres**, como todo: una fila `DONE` de `text_summary` que ya está no se pisa —releer un trozo no lo reenvía al PC (doc. 10 §145)—, y el índice único (texto, nivel, orden) hace lo mismo con una fila de otro id; y un cuestionario ya entregado aquí no vuelve a estar sin entregar porque la copia sea de antes, y sus respuestas se quedan. El orden lo fijan las claves: la cola detrás de los textos y de los conjuntos de preguntas, cuyo `questionSetId` nombra, y **el cuestionario antes que sus preguntas**.
5. **Los cuerpos no vienen en el volcado** (§5.1), así que las filas `PENDING` de un texto restaurado sin su cuerpo esperan con `CONTENT_MISSING`, sin gastar intento ni anotarlo (§2.11), y con la función lista la ficha y el cuestionario dicen que hay que volver a importar el original, que es lo que repone el cuerpo (§5.1).

**La restauración en la v12** (fase 11). Las mismas reglas, y cuatro decisiones más:

1. **Un volcado de la v11 se acepta y se sube, y uno de la v10 pasa por las dos subidas**, encadenadas. La de la v11 a la v12 es la de `MIGRATION_11_12`, columna a columna: la serie nula, `scope = BOOK` sin capítulo, `bookmarks` y `highlights` vacías, y en la configuración de cada sesión **y de cada paso** `lineHeightEm = -1` y los tres booleanos nulos. Esos cuatro **se escriben en el JSON antes de leerlo**: `SessionConfigSnapshot` no tiene valores por defecto, y sin la clave el lector estricto no podría ni construir el registro. Cada versión se sigue leyendo con sus reglas: un volcado que dice ser de la v11 y trae una columna o una tabla de la v12 —también uno de los cuatro campos de dentro de `config`— no es de la v11, y se rechaza por esa tabla (`BrokenTable`). Cualquier otra versión, también una posterior a la app, sigue saliendo por `WrongSchema`.
2. **Las marcas cuelgan de su texto** en `CASCADE`: una cuyo texto no va a estar haría fallar la transacción entera, así que se queda fuera y se cuenta como huérfana (`bookmarks`, `highlights`). Con un texto **enlazado** se reescribe su `textId` y nada más: sus offsets son del cuerpo entero, y enlazar exige el mismo contenido.
3. **Y con un texto que no se puede enlazar, también**: es la única excepción a la cascada. Lo que exige que coincidan todos los trozos es lo que nombra un trozo, y una marca no nombra ninguno: su ancla es un offset del cuerpo entero, y `contentHash` es la huella del cuerpo, así que con el mismo `contentHash` el offset apunta al mismo sitio aquí, troceado como esté. Su `textId` pasa al texto de aquí con ese contenido, con sus offsets, su cita y su nota intactos, aunque lo demás de ese texto se caiga; no se cuentan como huérfanas, porque no lo son, y el informe las cuenta como escritas. Tirarlas perdería notas que no se pueden rehacer con un ancla que seguía valiendo. El aviso de los textos que no se pudieron enlazar lo dice: se queda fuera lo que colgaba de ellos, menos sus marcadores y subrayados.
4. **Lo que se borró después de la copia vuelve.** No hay lápidas: ni la base ni el volcado guardan qué se quitó, así que para el plan «falta» y «se quitó» son lo mismo. Pasa con lo que el lector borra de verdad —un marcador o un subrayado quitado, con su nota, y un texto sin sesiones borrado de la biblioteca—, y el informe lo cuenta como escrito, igual que una fila que de verdad faltaba. Es un límite conocido y no un descuido: quitarlo pediría guardar cada borrado y llevarlo en el volcado.

### 5.1 Copias de seguridad (doc. 10 §23b+d)

Dos mecanismos, porque el riesgo que cubren es distinto:

1. **Android Auto Backup**, activado en el manifiesto: cubre el cambio de móvil sin que el usuario haga nada. Tiene un límite de 25 MB y, si se pasa, no respalda nada, histórico incluido. Por eso `timing.db` (las muestras de timing) queda fuera del respaldo en la nube: es el volumen y no es irreemplazable, porque los agregados de timing de cada bloque están en `lectio.db`. Auto Backup excluye ficheros, no tablas; por eso las muestras viven en su propia base desde la fase 1. Se excluyen el fichero y sus auxiliares de SQLite (`-wal`, `-shm`, `-journal`), además de `cache/`. La transferencia directa entre dispositivos no tiene ese límite y sí se lleva `timing.db`, salvo en Android 8–11: allí manda `backup_rules.xml`, donde una exclusión vale igual para la nube que para la transferencia. Desde Android 12 manda `data_extraction_rules.xml`, que las separa. `gaze.db` (§2.10) tendrá el mismo trato por el mismo motivo, pero **no aparece en ninguno de los dos XML** porque la base no existe todavía: su exclusión entra con la fase 10, y contarla aquí como excluida sería describir un fichero que no hay.
2. **Exportación automática del volcado completo** a `Documents/Lectio/` del almacenamiento compartido —la de depuración, a `Documents/Lectio-dev/`— (§5.2), **diaria si hubo actividad** (§24c). Es el fichero que el usuario puede copiar a mano a donde quiera. Lleva el mismo contenido que el `lectio-full.json` de la tabla de §5 y **otro nombre: `lectio-full-AAAA-MM-DD.json`**, el del día de la copia; manda §5.2, que es donde se decidieron la carpeta y el nombre, porque con un nombre fijo cada copia diaria destruiría la anterior —y una escritura cortada a medias dejaría el único fichero a medio escribir, que es justo el fallo que esta copia existe para evitar—. El nombre fijo de la tabla es el de la exportación que se pide a mano desde Ajustes → Datos, donde el usuario elige el destino y no hay nada que pisar. Llega con `:data:export`: en la fase 1 todavía no existe. La fase 7 fijó las dos cosas que «diaria si hubo actividad» no decía: **el día es el del calendario local**, no 24 horas rodantes —con 24 h, entrenar a las 21:00 y al día siguiente a las 19:00 dejaría la segunda sesión sin copiar hasta un tercer día, y un día con actividad tiene que acabar copiado—, y **la marca de la última copia se anota solo cuando la escritura termina bien**: anotarla al intentarlo dejaría el día por copiado tras un fallo, y se perdería un día entero de datos creyendo que estaba a salvo. **Qué es «actividad»** lo decide `RoomLastActivity`, y desde la fase 11 cuentan también el cuestionario del libro —responderlo no escribe ninguna sesión, a propósito— y las marcas: crear un marcador, crear un subrayado y cambiarle el color o la nota. Un día en que solo se hizo eso se copia. Lo que no se ve desde ahí es **quitar** una marca, que borra la fila sin dejar fecha: un día en que solo se borraron marcas no se copia.

**`androidx.work.workdb` queda fuera de todo, y no por tamaño.** La excluyen las dos reglas y en los dos destinos —la nube y la transferencia entre dispositivos—, porque la cola de trabajos de otro móvil no significa nada en este: sus filas llevan el instante de disparo y el estado de cada trabajo, y restaurarlas traería sondas de retención programadas contra el reloj de otro dispositivo, o ya disparadas allí. La cita de una sonda vive en `retention_probe` (§2.5), que sí se respalda: `scheduledFor` dice cuándo tocaba y `completedAt` si se respondió, así que la cola se vuelve a poner desde esas filas y no desde una copia, y una sonda cuya hora ya pasó se pregunta al abrir la app con su retraso real (doc. 06 §7, doc. 10 §95b). Las exclusiones se escribieron **antes** de que WorkManager entrara en el proyecto, y eso no las hace prematuras: una base que no existe no se respalda, y así la primera versión que programa sondas no se lleva la cola a la nube porque nadie se acordó de esto.

**Dos exclusiones más por ese mismo argumento, y no por tamaño** (auditoría del 02-10-2026): `files/datastore/export_state.pb`, la marca de la última copia diaria (punto 2), y `files/logs/`, el registro local de fallos (doc. 10 §30b). Las dos quedan fuera de la nube **y** de la transferencia entre dispositivos, en los tres destinos de los dos XML. La marca, porque es un hecho del almacenamiento de otro móvil y en este no significa nada: si viajara con `lectio.db`, el móvil nuevo vería «ya se copió» y no escribiría su copia mientras Ajustes enseñaría la fecha del viejo; sin ella, la primera pasada ve que no se ha copiado nunca y copia, que es la verdad en ese móvil. El registro de fallos, porque lo que le pasó a otro móvil no dice nada de este. Los ajustes (`user_settings.pb`) sí viajan. Lo vigila `BackupRulesTest` (`:app`), que lee los dos XML del disco y comprueba las dos cosas: que esas rutas no se respalden en ningún destino y que `lectio.db` y los ajustes sigan dentro.

**Y unos ajustes que vuelven ilegibles ya no tumban la app.** `user_settings.pb` viaja en el respaldo, así que puede volver truncado o escrito por otra versión del proto, y entonces el serializador lanza: sin manejador, esa excepción sale por `data`, mata el proceso al crear la actividad y lo hace en **cada** arranque, de modo que la única salida sería borrar los datos de la app —y con ellos `lectio.db`, que es lo que la regla 3 protege—. Ahora el DataStore de los ajustes lleva un manejador que **aparta** el fichero a `user_settings.pb.corrupt` y sigue con los valores de fábrica. Lo **mueve**, no lo copia, porque DataStore vuelve a leer el fichero para confirmar que sigue roto antes de escribir encima, y con el fichero ya fuera esa lectura da los valores de fábrica sin escribir nada: así no hay un segundo aviso ni una segunda copia que pise la primera. El aviso va a logcat con el nombre del fichero y la clase del error, **nunca** su contenido ni el mensaje de la excepción, y no sale en pantalla; no se guarda más de un fichero apartado. Unos ajustes de fábrica son molestos; meses de sesiones perdidas no se recuperan.

**Lo mismo vale para la cola del modelo del PC** (fase 9): su verdad son las filas de `text_summary` (§2.11), que están en `lectio.db` y se respaldan, y el trabajo de WorkManager es solo quien las despierta. Tras una restauración, o en un móvil nuevo, la puerta de la cola lo vuelve a poner al arrancar la app si la función está lista, y las filas `PENDING` siguen donde estaban; las `DONE` no se vuelven a enviar.

**Los cuerpos de los textos no viajan en el respaldo de la nube.** Corregido en la fase 7: esta sección afirmaba lo contrario —que `filesDir/texts/` no se excluía de ningún respaldo— y mandan los ficheros, que dicen lo otro desde la fase 2. `backup_rules.xml` y el `<cloud-backup>` de `data_extraction_rules.xml` excluyen `files/texts/`, así que hasta Android 11 el cuerpo de cada texto, sus notas y su bibliografía (§2.1) no salen del móvil por ningún camino automático, y desde Android 12 viajan **solo** en la transferencia directa entre dispositivos, el único destino donde no se excluyen. El motivo es el límite de 25 MB, que no se reparte: si se pasa, no se respalda nada y lo que se pierde es el histórico de sesiones. Un libro de 300 páginas son unos 700 KB, treinta libros se comen el límite, y como `timing.db` ya está fuera no queda nada más que sacrificar antes que el histórico. Dicho al revés: los textos se excluyen **porque se pueden recuperar** y el histórico no.

La consecuencia, escrita para que nadie la descubra restaurando: al volver de la nube, `lectio.db` trae las filas de `text` y `text_segment` con sus sesiones y su progreso, pero `filesDir/texts/` está vacío y abrir el texto falla al leer el fichero —la biblioteca enseña un texto que no se puede leer—. Se arregla **reimportando el mismo documento**: el `contentHash` coincide, así que no se duplica nada, y `TextRepository.restoreContent` repone el cuerpo, las notas y la bibliografía que falten sin tocar la fila ni los trozos —los offsets de `text_segment` siguen valiendo porque el contenido es idéntico— y sin sobrescribir lo que sí esté (`TextImports`, `:domain`). Del original no hay copia (doc. 10 §28a), así que reimportar es la única vía. Si algún día el límite dejara de apretar, lo que habría que reconsiderar es esta exclusión y no la de `timing.db`; cambiar qué entra en el respaldo es la regla 3 y no se toca de paso.

**Las portadas sí viajan, y los estilos no** (fase 11, G591 y G593). `files/covers/` va en el respaldo de la nube y en la transferencia entre dispositivos, en los dos XML, y lo vigila `BackupRulesTest`, que la tiene entre lo que tiene que viajar: la biblioteca restaurada enseña las portadas aunque los cuerpos falten, y por eso viven fuera de `texts/`. **Cuentan en el tope de 25 MB** junto a `lectio.db`: cada una pesa como mucho 40 KB (§2.1), así que hacen falta cientos de libros para notarlo, pero quien vigile ese tope tiene que sumarlas. Los estilos (`texts/{id}.styles`) se quedan fuera con el cuerpo, a propósito: sus offsets son del cuerpo entero y sin él no apuntan a nada. Reimportar el mismo documento repone los dos si la importación los trae, aunque el cuerpo ya estuviera, y rehace los que estén pero no se entiendan. Los temporales de sus escrituras van a `no_backup/`, que Android no respalda nunca, así que el de una escritura cortada no viaja. Los marcadores y los subrayados viven en `lectio.db` y viajan con ella.

**La carpeta vigilada vuelve sin su permiso** (fase 11, G615, G650). `watched_folder_uri` y `watched_folder_seen` están en `user_settings.pb` y viajan con los ajustes, pero el permiso de leer esa carpeta es un permiso persistente que guarda el sistema para esta instalación, y **no viaja** en ningún respaldo. Tras restaurar, o en un móvil nuevo, la biblioteca ve un URI que no puede leer y lo dice —«Lectio ya no puede leer tu carpeta vigilada», con «Elegir»—, que es la misma señal que una carpeta borrada. Volver a elegirla toma el permiso otra vez; si el sistema da el mismo URI, lo visto se conserva, y si da otro, se vacía y sus ficheros vuelven a salir como nuevos (§3).

**Un texto curado no se puede reimportar, y por eso lo repone la recarga del corpus** (auditoría del 02-10-2026). Reimportar vale para los documentos del usuario; los doce curados viajan dentro del APK y no hay ningún fichero que el usuario pueda volver a elegir, así que al volver de la nube se quedaban con su fila y sin cuerpo **para siempre**, y abrirlos decía «Ese texto ya no existe». Ahora la carga del corpus al arrancar, que ya recorre los doce ficheros para recalificar conjuntos, llama a `TextRepository.restoreContent` **antes** de mirarlos, con el texto que lleva el APK: escribe el cuerpo solo si la fila está y el fichero falta, no toca la fila ni los trozos —sus offsets siguen valiendo porque el hash coincide— y un cuerpo que ya está no se reescribe nunca. El registro de la carga lo dice («cuerpo repuesto»), porque es una escritura y tiene que constar, y un texto que solo necesitaba el cuerpo deja de contarse como «no había nada que hacer». Lo que la recarga sigue **sin** refrescar son los metadatos: `reservedFor`, el título, el autor, el género y la atribución se escriben una sola vez, al cargarlo por primera vez.

Al restaurar un volcado en un dispositivo distinto (§25d) se marca una **discontinuidad**: el timing y la pantalla ya no son los mismos, así que las series temporales tienen ahí un corte. La marca se guarda en `device_discontinuity` (v9, fase 7), dentro de la transacción de la restauración —si el historial del otro móvil no entra, la marca tampoco se queda— y sale por los dos caminos de §5: en el volcado, para que una restauración no pierda los cortes anteriores, y en `discontinuities.csv`, para que la línea vertical se pueda dibujar fuera de la app. No toca ninguna sesión ni excluye nada del análisis: §25d dice que el histórico no se descarta, y la marca solo dice dónde está el corte.

**Cuándo se marca, precisado en la auditoría del 02-10-2026**, porque la regla anterior callaba el caso más frecuente:

1. si el volcado no trae sesiones de otro móvil, nada;
2. si **no entró ninguna sesión y la última marca ya apunta a este móvil**, nada: es restaurar dos veces el mismo fichero, las series no han cambiado y una segunda línea vertical diría que el hardware cambió dos veces. No basta con que la clave primaria sea el instante, porque el segundo intento ocurre en otro instante;
3. en cualquier otro caso, se marca con la hora de ahora.

**Que no entre ninguna sesión no basta para no marcar, y antes bastaba.** Tras un cambio de móvil con Auto Backup, `lectio.db` llega entera: las sesiones del móvil viejo ya están y no entra ninguna. Restaurar después el volcado del viejo es entonces el único camino que hoy escribe la marca, y aquella condición la callaba justo ahí. Lo que distingue «restaurar dos veces» es que **ya hay una marca hacia este móvil**, que puede ser la de la restauración anterior o una que traía el propio fichero, escrita un poco antes en esa misma transacción. La comparación es de cadenas con el formato único de §2.3, así que solo tiene sentido si las dos salen de él.

**Y tres cosas que §25d pide y hoy no hace nadie**, porque de la auditoría salió la opción mínima (decisión A4a) y la completa queda pendiente. (a) **Marcar el cambio al arrancar**: el camino más frecuente —cambiar de móvil con el respaldo del sistema, punto 1— no pasa por ninguna restauración de volcado y no deja marca; haría falta comparar el modelo de este móvil con el que se vio por última vez, y no está decidido con qué criterio, porque el modelo de las sesiones no basta para deducirlo (no distingue «cambié de móvil» de «leí una sesión en la tablet»). Por lo mismo, si este móvil ya tiene sesiones propias y ninguna marca, la que se escribe al restaurar después queda **detrás** de esas sesiones y no en el cambio de verdad. (b) **Cortar las series**: nadie dibuja la línea vertical, ni en el panel ni en las estadísticas (doc. 07 §8.2). (c) **Proponer volver a medir la línea base**, la segunda mitad de §25d: pide comparar esa fecha con `user_profile.baselineMeasuredAt` y ofrecerlo, que es una regla de `:domain` y una pantalla. Lo que la fila deja listo es el dato con el que decidirlo. Mientras eso falte, la tabla vacía **no** dice «no hubo cambio de móvil»: dice «no se registró ninguno», y así lo dice el diccionario del paquete (§5).

### 5.2 Dónde escribe la copia diaria (decidido el 25-09-2026)

La copia automática del punto 2 de §5.1 va a **`Documents/Lectio/`** del almacenamiento compartido, escrita por **MediaStore**. Doc. 10 §23b decía «una carpeta del dispositivo» y no decía cuál; esto lo cierra.

**La de depuración escribe en `Documents/Lectio-dev/`** (07-10-2026, G563). Es otra app, `app.lectio.trainer.debug` —«Lectio dev» en el lanzador—, que puede estar en el mismo móvil que la de publicación (doc. 02 §7.3), y hasta entonces las dos dejaban `lectio-full-AAAA-MM-DD.json` en la misma `Documents/Lectio/`. Cada una solo ve por MediaStore lo que ha escrito ella, así que la que escribía después del mismo día salía renombrada a `lectio-full-AAAA-MM-DD (1).json`; el aviso de fecha de `scripts/movil/instalar.sh` tomaba la copia de una por la de la otra; y al restaurar nada decía de cuál era cada fichero, porque el volcado no lleva el paquete que lo escribió, solo su `appVersionCode`, y las dos llevan el mismo (§2.3). La carpeta la decide `MediaStoreDocumentsFolder.folderFor` por el paquete instalado —el sufijo `.debug`— y no por una bandera de compilación, con su test de propiedad (`MediaStoreDocumentsFolderTest`); que la de depuración escriba allí su copia diaria no se ha visto todavía en un dispositivo. Corrige G550, que decía que las dos conviven «cada una con los suyos»: era cierto de la base y de los ajustes, y falso de la copia diaria. `instalar.sh` copia `Documents/Lectio/` y nada más (§5.3), así que lo de `Lectio-dev` no entra ni en su copia ni en su aviso. Un volcado exportado a mano sigue sin decir de cuál de las dos salió: lo dice solo dónde se guardó.

Por qué esa carpeta:

- **Cero configuración.** La primera copia funciona sin que el usuario haga nada, que es la única forma de que exista una copia el día que hace falta. Desde Android 10 escribir en `Documents/` por MediaStore no necesita permiso.
- **Se ve sin la app.** Aparece en Archivos, en el selector de cualquier cliente de nube y por USB, así que copiarla a mano —que es para lo que está— no depende de que Lectio siga instalada ni de que arranque.
- **Sobrevive a desinstalar**, y eso es la mitad del riesgo que la copia cubre: lo que la app deja en almacenamiento compartido no se borra al desinstalarla.

Descartados, con su motivo:

- **SAF** (`ACTION_OPEN_DOCUMENT_TREE`, que el usuario elija carpeta): hasta que la eligiera no habría ninguna copia, y una copia que depende de un paso de configuración que puede no darse nunca es exactamente el riesgo de la regla 3. Se queda como opción futura para quien quiera otra carpeta, no como la de partida.
- **La carpeta privada de la app** (`filesDir`, `getExternalFilesDir`): se borra al desinstalar, y desinstalar por error es uno de los accidentes contra los que la copia existe. Una copia que muere con la app no es una copia.

**Qué implica para el respaldo, que es el motivo de escribirlo aquí:** `Documents/` es almacenamiento compartido y **no entra en Auto Backup** ni en la transferencia entre dispositivos —las reglas de §5.1 solo hablan de los dominios de la app—, así que la copia diaria y el respaldo del sistema **dejan de solaparse**. Son dos caminos con dos fallos distintos, que es lo que doc. 10 §23 b+d buscaba y no dos copias de lo mismo: el respaldo del sistema cubre el móvil roto o cambiado sin que el usuario haga nada, y la copia diaria cubre lo que el respaldo no puede —desinstalar, un límite de 25 MB alcanzado, una restauración que no se quiere hacer entera, o querer los datos en un ordenador—. La contrapartida, dicha en voz alta: al cambiar de móvil la carpeta **no viaja**; hay que copiarla, y la app no puede hacerlo por el usuario.

**No hay rotación con borrado automático.** La app no borra ficheros de una carpeta que no le pertenece, y «borrar» quedó fuera de la fase a propósito (doc. 08 §8) porque es la única operación capaz de destruir los datos de la regla 3 y ningún documento la describe todavía. Mientras no la describa uno, la carpeta crece y la limpia el usuario. Por eso cada copia lleva su día en el nombre (`lectio-full-AAAA-MM-DD.json`) en lugar del nombre fijo de la tabla de §5: con un nombre fijo, cada copia destruiría la anterior y una escritura que se corta a medias dejaría el único fichero a medio escribir, que es el fallo que la copia diaria existe para evitar; y MediaStore, que no sobrescribe, acabaría inventando `lectio-full (1).json` sin que nadie supiera de qué día es cada uno.

**Lo que esto no resuelve:** por debajo de Android 10 (API 26–28, y `minSdk` es 26) no existe `RELATIVE_PATH`, así que escribir en `Documents/` es `Environment.getExternalStoragePublicDirectory` y pide `WRITE_EXTERNAL_STORAGE` con `android:maxSdkVersion="28"`, que el manifiesto **no declara**. Mientras no lo declare, en Android 8 y 9 no hay copia diaria, y la app tiene que **decirlo** en Ajustes → Datos en vez de callarlo: una copia que se cree hecha es peor que ninguna (§5.1, punto 2: la marca del día solo se anota cuando la escritura termina bien).

### 5.3 Qué queda a salvo al actualizar en el móvil (07-10-2026)

Actualizar con `scripts/movil/instalar.sh` es un `adb install -r`: Android cambia el APK y deja los datos de la app —`lectio.db`, `timing.db`, los ajustes y los cuerpos de los textos— donde estaban, siempre que la firma coincida y la versión no baje, y el script se para antes de instalar si alguna de las dos falla (doc. 02 §7, G547). Probado en el emulador con un texto pegado y una sesión leída con la 2, que siguen ahí tras 2 → 3 → 4 → 5 → 6: la 2 → 3, con el script de antes de la revisión adversarial del 07-10-2026, y la 4 → 5 y la 5 → 6, con el de después (G559–G570); qué entró en esa segunda prueba y qué no, en doc. 08 §8, «Instalación en el móvil». **En el móvil real, probada solo la primera instalación** (09-10-2026): la 2 entró en el Pixel 7 del usuario, que no tenía ninguna Lectio, así que allí no se ejercitaron ni la copia previa de `Documents/Lectio` —no había nada que copiar— ni el rescate con `run-as` ni la parada por firma distinta, y **ninguna actualización**. Tampoco se ha visto una copia diaria escrita por la app: `Documents/Lectio` todavía no existe en el móvil. La próxima vez que `instalar.sh` se ejecute en él, **si antes se ha usado la app**, será la primera que este camino pase por encima de datos que no se pueden rehacer; hoy no hay allí ninguna base. Lo que sigue es lo que queda **fuera** de la app por si algo sale mal, con sus límites:

- **La copia de antes de actualizar** (G549, G567). Si Lectio ya está instalada y no se pasa `--sin-copia`, el script copia `/sdcard/Documents/Lectio` entera a `~/lectio-copias/<fecha>-antes-de-la-N/` antes de instalar, y si no puede copiarla no instala. Es **la última copia diaria, no una foto de ahora**: la escribe un trabajo diario, solo los días con actividad y hasta unas 24 horas por detrás, y una vez escrita la de hoy no se rehace hasta mañana (§5.1 punto 2), así que lo leído después no está en ella. Por eso el script dice de cuándo es lo más reciente que hay en la carpeta, con su nombre y su fecha y hora de modificación, **siempre que el móvil las da** (`stat`; si no responde, no lo dice), y la hora sale en la zona horaria del PC, que es donde se le da formato. Antes avisaba solo cuando el `lectio-full-AAAA-MM-DD.json` más reciente no era de hoy, y una copia diaria de hoy escrita antes de leer lo callaba (G567). La copia al minuto es Ajustes → Datos → «Exportar el volcado (.json)», **guardada en `Documents/Lectio`**, que es la carpeta que el script copia y en la que mira la fecha; el consejo de antes no decía dónde guardarla, y llevaba a un fichero que el script ni copiaba ni reconocía. La copia recoge esa carpeta y nada más: la de la compilación de depuración, `Documents/Lectio-dev` (§5.2), queda fuera. En Android 8 y 9 (API 26–28) no hay copia diaria (§5.2), así que no hay nada suyo que copiar; si la carpeta falta o está vacía, el script lo dice y sigue.
- **El APK de cada versión instalada** queda en `~/lectio-copias/apk/lectio-0.N-<commit>.apk`. Sirve si no se puede recompilar: lo instala el usuario a mano con `adb install -r`, nunca con `-d`, que también conserva los datos y que Android solo deja entrar con la misma clave y un `versionCode` igual o mayor que el instalado, así que el de una versión anterior a la instalada no entra (doc. 02 §7).
- **Una sesión a medias no sigue tras actualizar** (G568, G571). `adb install -r` mata el proceso de la app, así que el script se para si Lectio está en primer plano, y lo vuelve a mirar justo antes de instalar, porque compilar tarda minutos y en ese rato se puede haber abierto una lectura (G551, G568). Una sesión dejada a medias antes de actualizar ya no se retoma después: la app la cierra como incompleta, igual que una caducada, porque lo leído en ella con el código nuevo contaría como del viejo (§2.3). Lo que ya guardó se queda —sus fragmentos y, en una sesión con plan, sus pasos hechos, cada uno con su exclusión—, y lo que se lea después va en otra sesión. Hasta G571 se retomaba con la versión de antes, y el script lo avisaba al terminar.
- **La base de la de publicación no sale por cable.** No es depurable, así que `adb run-as` no entra en sus datos y `lectio.db` no se puede sacar por adb. Lo único que sale de ella es el volcado —el de la copia diaria o el que se exporta a mano— y el respaldo del sistema (§5.1 punto 1). De una depurable sí sale, y el script lo hace en el único caso en que la encuentra, el del último punto (G564).
- **Restaurar el volcado no lo devuelve todo** (G555). No trae los cuerpos de los textos propios, que se reponen reimportando el mismo documento (§5.1) —los de los curados los repone la recarga del corpus—, ni los ajustes, que no viajan en él y hay que volver a poner a mano. Y solo se restaura un volcado de la v10, la v11 o la v12 (§5, «La restauración en la v11» y «en la v12»).
- **Cuando la firma no coincide** —la clave se perdió, o en el móvil sigue una compilación firmada con la clave de depuración del PC, como la de la verificación de timing del 19-09-2026, que **no estaba** en el móvil del usuario: el 09-10-2026 no había ninguna Lectio, así que la primera instalación fue limpia y este camino sigue probado solo en el AVD `Pixel_7`—, Android no actualiza, y la única salida es desinstalar, que borra los datos. El script no desinstala nunca y se para, pero no dice lo mismo en los dos casos, que distingue por la marca `DEBUGGABLE` de `dumpsys package` (G547, G564); y lo que se puede llevar a la de publicación depende de qué compilación sea:
  - **Una que no es depurable**: aconseja **no** desinstalarla y remite a doc. 02 §7.6. Si tiene Ajustes → Datos, que llegó el 26-09-2026 (fase 7): exportar el volcado, desinstalar el usuario a mano, instalar y restaurar, con los límites del punto anterior (G555). Esta versión solo restaura volcados de la v10, la v11 y la v12, y la v10 llegó el 27-09-2026 (fase 8).
  - **Una depurable**, como la de la fase 1: antes de pararse, copia sus datos tal cual al PC con `run-as`, en `~/lectio-copias/<fecha>-lectio-depurable-vN.tar`, y si `run-as` no responde, lo dice; y no aconseja conservarla: deja la decisión al usuario —si no tiene nada que conservar, que la desinstale él desde los ajustes del móvil— (G564). Esa copia **conserva** los datos, pero no los lleva a ninguna parte: la de la fase 1 no tiene Ajustes → Datos, y lo que hay en el `.tar` no es un volcado, que es lo único que la restauración lee. **No hay camino escrito** que pase sus sesiones a la de publicación, así que si se conserva o se desinstala lo decide el usuario, y nunca el script. Antes el script mandaba a «Ajustes → Datos», que esa compilación no tiene, y G555 daba el camino por posible para ella: G564 corrige las dos cosas. Probado el 07-10-2026 en el emulador, en el AVD `Pixel_7`, con una Lectio de depuración vieja (`app.lectio.trainer`, versión 1, con datos): un `.tar` de 2 MB y 41 entradas —`databases/lectio.db` y `timing.db` con sus `-wal` y `-shm`, `files/datastore/user_settings.pb`…—, la parada con su mensaje y la app intacta, todavía en la versión 1.

---

## 6. Consultas que el dashboard necesita (y los índices que las sostienen)

| Pregunta del usuario | Consulta | Índice |
|---|---|---|
| ¿Cómo evoluciona mi velocidad sostenible? | `adaptive_update` por bucket, en orden de `recordedAt` y de guardado: la serie se guarda con cada ajuste y no se recalcula (§2.7, fase 5). Para el eje del tiempo, `session.startedAt`: `recordedAt` es el instante del ajuste, y la primera pasada de la v6 aplica juntas las sesiones de antes | `adaptive_update(profileId, modeFamily, genreFamily, recordedAt)` |
| ¿Dónde está mi curva WPM×comprensión? | `SELECT nominalWpm, comprehensionCorrected FROM session_step WHERE mode=? AND excludedFromAnalysis=0 AND comprehension IS NOT NULL` (desde la v7, de los **pasos**: en una sesión completa, el par RSVP y RSVP+ORP y los modos 4 y 5 solo existen en `session_step`, y la fila de la sesión no dice qué modo leyó cada uno) | ninguno por modo (ver abajo) |
| | *Decidido en la fase 5, con la curva:* el eje es función de la familia de modo (doc. 10 §92b) y va en cada fila de `adaptive_update`: el WPM **nominal** en `WORD_BY_WORD`, `CHUNKED` y `PACED_PAGE` —`CONVENTIONAL_PACED` incluido, que guarda el del marcapasos—, y el **real** (`achievedWpm`) en `FREE_PAGE`, donde nadie impone ritmo y el nominal es 0. El filtro es `excludedFromAnalysis`, que ya recoge el timing inválido y lo demás, y no `timingValid` solo, que en el modo 1 es verdadero por construcción (auditoría de la fase 4) | |
| ¿RSVP me funciona mejor que leer normal? | Agregado por `session_step.mode` con textos equiparados por la dificultad congelada **del trozo que leyó el paso** (`session_step.segmentDifficultyScore`, con su `difficultyFormulaId`); `textDifficultyScore` es la del libro entero, que en un texto largo no describe el trozo, y solo sirve de respaldo cuando la del trozo es nula (pasos migrados y espejos) | ninguno por modo (ver abajo) |
| ¿Se me transfiere la mejora? | Sesiones con `plannedBy = TRANSFER_TEST`, serie temporal | `session(plannedBy)` |
| ¿La fatiga me limita? | `JOIN fatigue_report` sobre `nominalWpm` | clave primaria |
| ¿Qué tal por género? | Agregado por el género congelado del paso (`session_step.textGenre`) | ninguno (ver abajo) |

Desde la fase 1 la sesión congela el género y la dificultad de su texto (`textGenre`, `textDifficultyScore`, §2.3), y desde la v7 los congela **cada paso** que lee (§2.4). Para analizar mandan esos: los de `text` pueden haberse corregido o recalculado después, y la fila de una sesión con plan no dice qué texto leyó cada paso. Las consultas de lectura de esta tabla —la curva, la comparación entre modos, el género— leen `session_step`; las de sesión entera —la transferencia, la fatiga— siguen en `session`, porque el tipo de sesión y la fatiga son de la sesión. En una sesión de un texto el paso 0 es espejo de ella, así que para las de antes de la v7 las dos lecturas dan lo mismo.

**Sin índice por modo ni por género en `session_step`** (decidido al poner al día esta tabla, revisión de la tarea B de la fase 6): con un solo usuario son unos pocos miles de pasos al año, y el dashboard los recorre enteros en lo que tarda en pintar. Si la fase 7 mide que hace falta, el índice entra con su migración, como cualquier cambio de esquema.

Todas devuelven `Flow<...>` desde el DAO y se combinan en el ViewModel. Los agregados pesados (curva psicométrica ajustada) se calculan en `:engine:metrics`, no en SQL: son ajustes iterativos, no sumas.

---

## 7. La fuerza: `strength.db` (fase 12)

Escrito con la capa A de la fase 12 (16-10-2026), que es la que crea la base, después de compilarla (doc. 09 G405). Lo que viene en las capas B a E —la grabación, el enlace con el PC, el detector y las pantallas— no está aquí todavía, y lo que esas capas guardarán ya tiene su columna: el estado del enlace, la cola de subida y los clips. Las decisiones, en doc. 09 §20; las reglas que leen estas tablas, en doc. 04 §9.

### 7.1 Por qué una base propia

La fuerza vive en **`strength.db`**, un tercer fichero de Room con su versión, su lista de migraciones y su `MigrationTestHelper`, como `timing.db` (doc. 09 G758). Ninguna de sus tablas nombra una de `lectio.db` —ni un texto, ni una sesión de lectura, ni un trozo—, así que ninguna transacción tiene que cruzar las dos y ninguna clave ajena lo pediría; y separada no choca con la v12 de `lectio.db`, que la fase 11 escribe a la vez en su rama. La diferencia con `timing.db` es el respaldo: `strength.db` **sí** viaja en Auto Backup (§7.7), porque es pequeña y no hay otra copia de ella.

Solo existe en la tableta (doc. 10 §210): el móvil no sabe nada del gimnasio, y el PC no guarda ningún registro, solo los clips. **La abre un solo módulo**, `:data:strength` (doc. 09 G775), con los traductores de entidad a registro, que son los únicos; el volcado y la restauración la leen y la escriben por su puerto, `StrengthBackup`, que vive en `:data:export`.

### 7.2 Las cinco tablas (v1)

Cada tabla es el espejo de un registro de `:core:model` (`StrengthRecords.kt`), con los mismos campos, nombres, tipos y nulos: **lo que significa cada campo está escrito una vez, en su registro**, y aquí va lo que es de la tabla. Los enums se guardan por su nombre (G433), los instantes de pared en milisegundos, y los `…Micros` tal cual.

**Dos relojes, que no se mezclan nunca** (doc. 09 G776). Los `…Micros` son **instantes del vídeo**: el `presentationTimeUs` del fotograma en que ocurrió cada cosa menos el del primero de la grabación, así que el primer fotograma es el 0, y el mismo origen vale en el flujo en vivo, en el fichero que se sube, en la base y en el protocolo. La hora de pared solo fecha el comienzo y el final de la sesión, cuándo se preguntó y se contestó, y los pesos.

| Tabla | Clave | Cuelga de | Qué es |
|---|---|---|---|
| `strength_session` | `id` | — | Una sesión, de «Grabar» a «Parar». Índice en `startedAt` |
| `strength_set` | `id` | la sesión, `CASCADE` | Una serie. **Un solo índice, y único**: (`sessionId`, `orderIndex`) (G784) |
| `strength_rep` | (`setId`, `repIndex`) | la serie, `CASCADE` | Una rep, con sus tres instantes y lo que se midió de ella. Sin índice propio: la clave empieza por `setId` |
| `strength_doubt` | `id` | la sesión, `CASCADE` | Una pregunta sobre una serie. `setId` y `reaskOf` **no** son claves ajenas (G771). Índice en `sessionId` |
| `body_weight` | `id` | — | El peso corporal, apuntado a mano. Índice en `recordedAt` |

**`strength_session`.** Cuándo empezó y acabó (`startedAt`, `endedAt`) y por qué acabó (`endReason`: `USER_STOPPED`, o `INTERRUPTED_` por la batería, el almacenamiento, la cámara o el proceso); **su duración es la del vídeo grabado** (`recordedDurationMicros`), no la resta de dos horas: en una sesión interrumpida, `endedAt` es cuándo se descubrió la interrupción. Cómo se analizó: en directo o por fichero (`linkMode`), cuántos huecos tuvo el directo (`liveGapCount`), si su registro es provisional o definitivo y desde cuándo (`registryState`, `definitiveAt`), con qué análisis salieron las series que hay y con qué umbrales (`analyzerId`, `analyzerThresholdsHash`; nulos solo mientras no hay series, G779) y si pasó del tope de preguntas (`unreliable`). La cola de la subida del vídeo (`uploadState`, `uploadAttempts`, `uploadLastError`, `uploadLastAttemptAt`) y el fichero de vídeo y cuándo se borró (`videoFileName`, `videoDeletedAt`). La máquina (`deviceModel`, `appVersionCode`) y la configuración congelada, embebida con el prefijo `cfg_` (§7.3).

**`strength_set`.** Su puesto en la sesión (`orderIndex`) y su intervalo en el vídeo (`startMicros`, `endMicros`: del inicio de su primera rep al final de la última). **Cada valor que el usuario puede confirmar va con su origen y con lo que se detectó**, por separado: el ejercicio (`exercise`, nulo si no se sabe o no era una serie; `exerciseOrigin`; `exerciseConfidence`), las reps (`detectedRepCount` frente a `repCount`; `repCountOrigin`; `repCountConfidence`) y la carga (`detectedLoadKg` frente a `loadKg`; `loadOrigin`; `loadConfidence`; `discsRead`, los discos leídos de cada lado). Los orígenes: `DETECTED`, `CONFIRMED`, `CORRECTED` y `UNCONFIRMED` —lo dudoso que nadie contestó—; la carga añade `UNMEASURED` —no se pudo leer ni confirmar—, `BODY_WEIGHT` —dominadas: la carga es el peso corporal vigente y no se guarda en la serie— y, desde la capa C2a, `CARRIED` (§7.12). Y su clip, que vive en el PC (`clipName`, `clipSha256`).

**`strength_rep`.** Sus tres instantes —`startMicros`, `turnMicros` (el giro: abajo en banca y sentadilla, arriba en dominadas) y `endMicros`— y su confianza. **Toda rep cuenta**: una parcial o una fallida es una rep con sus marcas en falso. Lo que el plano frontal deja medir, y el detector mide desde la C2 (segunda entrega, doc. 04 §9.11): `topReached` (sentadilla: la cadera de vuelta a su altura de pie; banca: los brazos extendidos; dominadas: la nariz sobre la línea de las muñecas), `bottomReached` (solo en dominadas: los brazos extendidos al final; en sentadilla y banca, nulo, porque la cadera bajo la rodilla y la barra al pecho no se ven de frente), `meanConcentricVelocityCmPerS` y `rangeOfMotionCm`, estos dos con el diámetro del disco de 20 kg en los soportes como escala, y nulos sin él. **Nulo es «sin medir»**, nunca adivinado. Ningún campo cambió con la C2: los cuatro existen desde la v1.

**`strength_doubt`.** Una pregunta sobre una serie: la que hizo el detector, en un descanso o al terminar (`raisedBy`, `moment`), o la que abrió el usuario. De qué (`kind`: reps, carga o ejercicio), con qué confianza, **qué se detectó y qué se respondió en la misma forma canónica** (`detected`, `answer`, G772), cómo acabó (`outcome`: pendiente, confirmada, corregida o sin contestar) y cuándo (`askedAt`, `answeredAt`). **Toda intervención del usuario deja su fila**, también confirmar lo que se le enseñó (G771): con esto se mide cuánto se equivocó el detector sin memoria de nadie, que es el criterio de la fase (doc. 08 §8). Cuelga de la sesión y no de la serie: la pasada definitiva **sustituye** las series (`StrengthDao.replaceSets`), y una clave ajena a la serie se llevaría lo contestado. Por eso guarda `setStartMicros`, con el que vuelve a casarse con la serie nueva (doc. 04 §9), y `reaskOf`, que enlaza una pregunta repetida al terminar con la del descanso, que no se reescribe.

**La forma canónica de una respuesta** (`StrengthDoubtValues`, G772): las reps, un entero sin ceros delante; la carga, en kg sin ceros sobrantes ni notación científica (`100`, `62.5`), o `UNMEASURED`; el ejercicio, el nombre de su valor (`BENCH_PRESS`, `SQUAT`, `PULL_UP`), o `NONE` para «no era una serie».

**`body_weight`.** Una fecha y unos kilos. No cuelga de ninguna sesión: vale para las que empiezan a menos de `cfg_bodyWeightValidityDays` días de él, antes o después (G773).

**Lo que no está, a propósito** (G770): los descansos, el tempo, cuántas reps fueron completas, el tonelaje y el 1RM estimado. Se derivan de las series y de las reps cada vez (doc. 04 §9); guardarlos sería guardar dos veces lo mismo.

### 7.3 La configuración congelada

`StrengthConfigSnapshot`, embebido **tal cual** en `strength_session` con el prefijo `cfg_` (`@Embedded`), como `session` lleva el suyo: sin una segunda clase que lo copie campo a campo (G309). Es lo que la regla 6 pide aquí: cada sesión guarda los números que decidieron su resultado.

| Columna | Qué congela |
|---|---|
| `cfg_setClosingPauseMillis` | La pausa que cierra una serie |
| `cfg_repDefinitionId` | La definición de rep con la que se analiza (`rep_v1`) |
| `cfg_exerciseDoubtThreshold`, `cfg_repDoubtThreshold`, `cfg_loadDoubtThreshold` | Los tres umbrales de duda, uno por detector (G777) |
| `cfg_maxRestDoubts` | El tope de preguntas en los descansos |
| `cfg_reconciliationToleranceMillis` | La tolerancia con que se vuelven a casar las series |
| `cfg_barWeightKg`, `cfg_discs` | La barra y el inventario de discos: peso, cuántos, color (nombre y valor) y sus dos medidas. `cfg_discs` es **una** columna con la lista en JSON, que se lee estricta (G785). Desde la capa C2a la carga se lee con las dos medidas —el diámetro y el grosor— y el color se sigue guardando sin uso (§7.12, doc. 09 G853) |
| `cfg_bodyWeightValidityDays` | Cuántos días vale un peso corporal |
| `cfg_oneRmFormulaId` | La fórmula del 1RM estimado (`epley_v1`) |
| `cfg_cameraLens`, `cfg_videoWidth`, `cfg_videoHeight`, `cfg_videoFps`, `cfg_videoBitrateBps` | **Lo que dio la cámara**, no lo pedido (G778): el fotograma tal como se grabó, de pie |

Un ajuste nuevo del congelado es una columna nueva, y con ella su migración y su centinela para las filas viejas (§4, regla 6).

### 7.4 Migraciones

`strength.db` nace en su **v1**, con su esquema en `core/database/schemas/app.lectio.core.database.StrengthDatabase/1.json`, en git. **Cada cambio posterior lleva su `Migration` y su test con filas dentro, aunque no haya llegado a la de publicación** (G758): Lectio dev graba con esta base sesiones reales del usuario desde la capa B (G762). Es más estricto que la v1 de `lectio.db`, que cambió durante la fase 1 sin migrar.

`StrengthMigrationTest` (G796), con su propio `MigrationTestHelper` y `AndroidSQLiteDriver` como `MigrationTest`: la v1 se crea desde su esquema y Room la abre sin migrar; y cada salto de versión de `strength.db` tiene su `Migration`, que hoy pasa con la lista vacía y se pone en rojo en cuanto alguien suba `StrengthDatabase.VERSION` sin escribir la suya.

### 7.5 Ajustes: `strength_settings.pb`

Los ajustes de la fuerza van en su propio fichero de DataStore, con el mensaje `StrengthSettings`, y no en `UserSettings` (doc. 09 G759): es una excepción a la convención de `CLAUDE.md`, con el mismo par que la convención pide —el ajuste y su congelado (§7.3)—. Sus valores de fábrica están en un solo sitio, `StrengthPreferences`, y llegan a `:domain` por el puerto `StrengthSettingsRepository`. Tiene el trato de `user_settings.pb` (§5.1): viaja en el respaldo y, si vuelve ilegible, se aparta a `strength_settings.pb.corrupt` y se siguen los de fábrica.

| Campo (número) | De fábrica | Límites | |
|---|---|---|---|
| `set_closing_pause_millis` (1) | 15 000 | 5 000–60 000 | 🟦 |
| `exercise_doubt_threshold` (2), `rep_doubt_threshold` (13) | 0,80 | 0,50–0,99 | 🟦 |
| `load_doubt_threshold_v2` (15); el 14 está reservado (§7.12) | 0,95 | 0,50–0,99 | 🟦 |
| `max_rest_doubts` (3) | 3 | 0–10 | 🟦 |
| `reconciliation_tolerance_millis` (4) | 2 000 | 500–10 000 | 🟦 |
| `bar_weight_kg` (5) | 20 | 5–40 | del usuario |
| `discs` (6, `StrengthDisc`: peso, cuántos, nombre y valor del color, diámetro y grosor) | 5, 10, 15 y 20 kg, dos de cada, sin color ni medidas | 0,25–50 kg; hasta 8 de cada; 100–600 y 5–120 mm | del usuario |
| `body_weight_validity_days` (7) | 7 | 1–60 | 🟦 |
| `one_rm_formula_id` (8) | `epley_v1` | las que el motor conoce | 🟦 |
| `video_long_side_px` (9), `video_short_side_px` (10) | 1 920 × 1 080 | 640–3 840 y 360–2 160 | 🟦 |
| `video_fps` (11), `video_bitrate_bps` (12) | 30 y 8 000 000 | 15–60 y 1–40 millones | 🟦 |

Los dos umbrales que faltaban se añadieron al final (13 y 14) y no junto al primero, porque el número de un campo de proto es su identidad. **Las invariantes** (`StrengthPreferences.coherent`, G786): todo número dentro de sus límites —un umbral que no es un número vuelve al de fábrica—; los lados del vídeo cruzados se ordenan; del inventario sale un peso fuera de rango, de dos entradas del mismo peso queda la primera —el detector busca las medidas de cada peso (hasta la C2a, su color)—, una medida imposible pasa a nula, y **un inventario vacío vuelve al de fábrica**. **No hay dirección del PC ni token** (G766): son de la capa B.

### 7.6 Volcado, restauración y paquete

**El volcado** (`lectio-full.json`) lleva una sección raíz `strength`, siempre, también vacía (G767): `{"schemaVersion": N, "tables": {"strengthSessions": […], "strengthSets": […], "strengthReps": […], "strengthDoubts": […], "bodyWeights": […]}}`, con N de la propia base. Esas cinco claves son también las de las tablas de la fuerza en el informe de la restauración —escritas, saltadas, huérfanas y ya presentes—. Al leer: **sin la sección**, el volcado es de antes de la fase y se restaura con la fuerza vacía; con otra versión de `strength.db`, `WrongSchema`; con una tabla de menos o una que no se conoce, `BrokenTable` con su nombre; y un volcado que dice ser de la v10 de `lectio.db` y trae la sección se rechaza, porque no es de la v10. El volcado lleva **todo**, también la cola de la subida.

**La restauración** (`StrengthRestorePlan`; G768, G781, G794):

- **Todo lo de una sesión entra con ella, y solo con ella.** Una sesión que ya está aquí conserva su pasada: sus series, sus reps y sus dudas; las de la copia para esa sesión no se escriben: las que también están aquí se cuentan como **ya presentes**, y las que aquí no están —respuestas, correcciones u otra pasada— tienen su propio aviso, `StrengthRowsNotApplied` (G839). Las que cuelgan de una sesión que no está ni en la copia ni aquí son **huérfanas**. Los pesos corporales entran enteros.
- **Con `IGNORE`, como todo**: una sesión que ya está no se pone al día con la copia aunque la copia sea más nueva —definitiva allí y provisional aquí—, y el informe lo dice.
- **La fuerza se escribe en su transacción, y la de la lectura va dentro**, la última: si una lanza, la otra no queda escrita. Queda la ventana entre los dos `commit`.
- **Las sesiones de fuerza no cuentan para el cambio de dispositivo**: ese aviso marca una discontinuidad de la lectura.

**El paquete de investigación** lleva cinco ficheros más, al final de la lista, con su sección del diccionario y su versión de `strength.db` en la cabecera (G795): `strength_sessions.csv` —con el congelado en columnas `cfg_*` y `cfg_discs` en una celda JSON, igual que la base, y **sin** la cola de subida ni el fichero de vídeo—, `strength_sets.csv`, `strength_reps.csv`, `strength_doubts.csv` (con `reask_of`) y `body_weights.csv`. **Sin columnas derivadas**: el diccionario dice cómo se derivan los descansos, el tempo, las reps completas, qué cuenta en un total y el tonelaje, y que el 1RM estimado no viaja porque no es una medida.

**La copia diaria** (§5.1, punto 2) mira también la fuerza (G769): un día solo de gimnasio tiene su copia. Cuenta como actividad empezar o cerrar una sesión, que su registro se haga definitivo, contestar una duda y apuntar un peso.

### 7.7 Respaldo y grabación

`strength.db`, con sus tres auxiliares de SQLite, y `strength_settings.pb` **viajan en Auto Backup**, a la nube y en la transferencia entre dispositivos (G758). Los dos XML de respaldo no tienen ningún `<include>`, así que lo que no se excluye viaja y no hubo que tocarlos; `StrengthBackupRulesTest`, en `:app` (G796), lee los dos y exige que la fuerza viaje entera a los tres destinos, para que mañana una exclusión demasiado ancha no la deje fuera sin que nada falle.

**La grabación no viaja**: irá a `noBackupFilesDir/strength/` (G782), que Android deja fuera del respaldo —son gigas, y pasar de 25 MB tumba el respaldo entero— y que no purga como `cacheDir` antes de que el registro sea definitivo. Cuando lo es, el vídeo entero se borra en la tableta y en el PC, y quedan los clips en el PC (doc. 10 §212). La escribe la capa B.

### 7.8 Lo que escribe la grabación (capa B, 17-10-2026)

La capa B **no cambia el esquema**: `strength.db` sigue en la v1, y lo que añade son consultas y dos ficheros fuera de la base.

- **Consultas nuevas en `StrengthDao`**, todas puntuales —cada una toca solo sus columnas—, porque la grabación y la subida escriben la misma fila a la vez y una actualización de la fila entera desde dos sitios pisaría lo del otro: las sesiones **abiertas** (`endedAt` nulo), las **recientes**, el recuento de **huecos** del directo (se guarda en el acto, en cada hueco, para que sobreviva a la muerte del proceso), **cerrar** una sesión (`endedAt`, `endReason`, `recordedDurationMicros`, `uploadState`) y el estado de la **subida** (`uploadState`, `uploadAttempts`, `uploadLastError`, `uploadLastAttemptAt`).
- **La grabación**, `noBackupFilesDir/strength/<sesión>.lfz`, en el formato `LFZ1` (doc. 02 §8.2, G798); su nombre va en `videoFileName`. Fuera del respaldo (G782) y nunca borrada en esta capa.
- **El emparejamiento**, `noBackupFilesDir/strength/pc.bin`: la dirección del PC y el token, este cifrado con AES-GCM y una clave del Android Keystore (`lectio_strength_pc`). Fuera del respaldo a propósito: la clave no viaja, y un token restaurado en otra tableta no se podría descifrar (G805). Un fichero que no se lee es «sin emparejar».

**Cómo queda `uploadState`** (G803):

| Cómo acabó | `uploadState` |
|---|---|
| Parada a mano, una sola conexión, ningún hueco y el `ack` final con el SHA-256 del fichero | `NOT_NEEDED`: el PC tiene una copia exacta |
| Parada a mano sin ningún fotograma grabado | `NOT_NEEDED`: no hay nada que subir |
| Parada a mano en cualquier otro caso (sin directo, con cortes, sin `ack` a tiempo) | `PENDING` |
| Interrumpida, con un fichero que tiene algún fotograma | `PENDING` |
| Interrumpida, con un fichero que se lee y no tiene ninguno | `NOT_NEEDED` |
| Interrumpida, sin fichero o con la cabecera rota | `LOST` |
| Subida y comprobada por el PC (tamaño y SHA-256) | `DONE` |

`registryState` sigue en `PROVISIONAL` en todas: sin detector no hay análisis, y `analyzerId` es nulo. Lo que esta capa no escribe nunca son series, reps ni dudas; eso llega con la D (§7.9).

### 7.9 Lo que escribe la sesión en vivo (capa D, 17-10-2026)

La capa D **tampoco cambia el esquema**: `strength.db` sigue en la v1. Lo que añade son consultas puntuales de `StrengthDao` detrás de un puerto propio, `StrengthLiveStore` (`RoomStrengthLiveStore`), y quien escribe es **uno solo**: el actor de la sesión en vivo (`LiveSession`, G816), que ordena los eventos del PC y las respuestas del usuario.

- **Una serie, en una transacción** (`closeSet`): la fila de `strength_set`, sus reps (`repIndex` 0, 1…) y **todas** las dudas que el detector abre sobre ella, y el analizador de la sesión **solo si todavía no tiene** (`UPDATE … WHERE analyzerId IS NULL`): es el de la primera serie, que dio todas las que hay (G779). Una serie dudosa entra ya como dudosa —ejercicio o reps `UNCONFIRMED`, carga `UNMEASURED` con lo que se leyó en `detectedLoadKg` y `discsRead`— y una respuesta la reescribe entera con el origen nuevo (`updateSet`).
- **Las dudas** (`strength_doubt`): nacen `PENDING`, con `askedAt` nulo hasta que la pantalla las enseña, y con su `moment`: `REST` mientras quepan en el tope de la sesión, `END` las demás y las de la última serie; al parar, las `REST` sin contestar pasan a `END`. Acaban `CONFIRMED` o `CORRECTED` —comparando la respuesta con lo detectado, en su forma canónica—, `MOOT` si otra respuesta sobre la misma serie las volvió inútiles, o `UNANSWERED` cuando ya no se pueden contestar: al salir de «Sesión terminada», o porque nadie va a preguntarlas (`closePendingDoubts`). Las que abre el usuario al corregir una serie llevan `raisedBy = USER` y nacen contestadas.
- **La sesión**: `unreliable` en cuanto las dudas del detector, todas, pasan del tope (`setUnreliable`), y **`DEFINITIVE`** con su `definitiveAt` cuando el directo fue completo (`markDefinitive`, que pone el analizador si la sesión no tenía, para que una definitiva sin series diga qué análisis dijo que no había ninguna).

**Cuándo queda definitiva** (G816): solo al parar en orden, y solo si **no hace falta subir** (`uploadState = NOT_NEEDED` con fotogramas grabados, §7.8) **y** el directo fue completo: un solo analizador y que no sea el del PC de pega (`replay/…`, G814), ninguna rep ni lectura que rompa la promesa del PC, ningún mensaje malformado, una sola conexión sin huecos, nada que no se pudiera escribir y el último `progress` hasta el final del vídeo. En cualquier otro caso sigue `PROVISIONAL`, y la hará definitiva la pasada del fichero (capas C y E), que es la que sustituye las series (`replaceSets`). Sin detector —el PC de la capa B— no hay ninguna serie y la sesión queda provisional, como en §7.8.

### 7.10 Lo que escribe lo que queda de una sesión (capa E, 17-10-2026)

**Tampoco cambia el esquema**: todo lo que necesita la E ya estaba en la v1.

- **Los clips**: `strength_set.clipName` y `clipSha256`, los que dio el corte del PC (`setClip`, una actualización por id que no hace nada si la serie ya no está). Una respuesta no los toca nunca: escribe solo sus nueve columnas (`answerSet`, G833).
- **El borrado de la grabación de la tableta**: `strength_session.videoDeletedAt`, solo la primera vez. `videoFileName` **se queda**, como el nombre de lo que hubo: lo que dice si la grabación sigue en la tableta es `videoDeletedAt`.
- **El peso corporal**: una fila nueva de `body_weight` por cada uno que se apunta, nunca una reescrita, y solo entre 30 y 250 kg 🟦: fuera de ahí no se apunta nada.
- **Los discos**: su nombre, su color (`colorArgb`, de una foto), su diámetro y su grosor, en `StrengthPreferences.discs`, que la próxima sesión congela; las anteriores conservan el suyo. Desde la capa C2a la pantalla ya no hace fotos ni enseña colores: enseña la cuenta de cada peso y escribe solo el diámetro —con «El mismo en todos»— y el grosor; la cuenta, el nombre y el color guardados se quedan como estaban (§7.12).

Lo que se lee para el registro y el panel sale en **una sola consulta por emisión**, con `@Relation` anidadas —la sesión, sus series, sus reps y, en el registro, sus dudas— dentro de una transacción (`StrengthRelations`), para que una sustitución de las series no junte series nuevas con reps viejas.

### 7.11 La pasada del fichero (capa C1, 21-10-2026)

**Sin cambio de esquema.** `StrengthDao.applyFilePass` escribe en una transacción lo que da una pasada del fichero (G850): borra las series de la sesión y sus reps y escribe las nuevas (`replaceSets`), y una serie nueva que casa con una vieja **hereda su id**, así que sus dudas siguen enlazadas sin reescribirlas; las dudas que seguían pendientes de series que ya no están pasan a `MOOT` (solo las que siguen pendientes, para no pisar una respuesta que llegue a la vez); las que no casan se vuelven a preguntar con `reaskOf`; y apunta el analizador y, si toca, el registro definitivo. `CloseInterruptedStrengthSessions` ya no cierra las dudas pendientes de una sesión con la subida `DONE`: son las de su pasada, que se contestan en el registro.

### 7.12 La carga por el grosor (capa C2a, 21-10-2026)

**Sin cambio de esquema**: `strength.db` sigue en la v1, y su `1.json` no cambia.

- **`load_origin = CARRIED`**: los mismos discos que la serie de barra anterior, según el PC (doc. 04 §9.9). Un valor más al final de `LoadOrigin` (G433), guardado por su nombre en una columna de texto sin restricción: ni la tabla ni el hash cambian, y una fila `CARRIED` sale igual del DAO, del CSV, del volcado y de la restauración. `loadKg` es la carga de la serie de la que sale y **cambia con ella**; nulo mientras esa está por confirmar o si quedó sin medir. `detectedLoadKg` es lo que propuso la lectura propia, y `loadConfidence`, no la de la lectura sino **la probabilidad de que esa carga sea la buena**: la de la carga de la raíz del tramo —la de su lectura si la leyó el detector; 1 si es del usuario o todavía no tiene— por el camino de «los mismos discos» desde la lectura propia hasta antes de la raíz (doc. 09 G875). Sigue `CARRIED` aunque el usuario la confirme: lo dice su duda del usuario `CONFIRMED`. **Corregida o «sin medir», sale del tramo con `loadConfidence` vacío** —la que tenía era la del arrastre, y la de su lectura no se guardó— y con su `detectedLoadKg` (G879). Un volcado con `CARRIED` no se restaura en una app anterior: falla al leerlo y lo dice (y la regla 9 ya impide bajar de versión).
- **`StrengthDao.answerSets`**: una respuesta y las series que cambian con ella —su tramo arrastrado, y con las lecturas en memoria las de detrás que vuelve a juzgar (G876)—, `answerSet` de cada serie **en una transacción** (`StrengthLiveStore.updateSets`), para que la carga de una serie y la de las que llevan sus mismos discos no se separen. **Sin las lecturas** —en el registro, o tras morir el proceso— lo que leyó el PC de cada serie (`discsRead`, `detectedLoadKg`) no se toca: una serie que se queda sin la raíz de la que arrastraba pasa a «sin medir» con lo leído tal como estaba (G880).
- **La pasada del fichero aplica lo contestado en el orden de `answeredAt` de toda la sesión**, cada respuesta en cuanto su serie está cerrada (G877): una respuesta de la carga llega a las series de detrás, y aplicarlas serie a serie deshacía la corrección de una raíz contestada después de confirmar su tramo.
- **El umbral de la carga, en el campo 15** de `strength_settings.pb` (`load_doubt_threshold_v2`), 0,95 🟦 de fábrica. El 14 guardaba el de la lectura por color, otra escala (G777), y casi todas las tabletas lo tienen escrito porque `toProto` escribe todos los campos: queda `reserved`, y con un número nuevo todas toman el de fábrica en la sesión siguiente. Ninguna pantalla lo cambia.
- **Nada nuevo se congela** (regla 6): `StrengthConfigSnapshot` no cambia —el umbral de «los mismos discos» es el de la carga, y una sesión abierta antes guarda su 0,80—, `DiscSpec` tampoco —`cfg_discs` se lee con JSON estricto—, y las alternativas del PC y las pistas de una pregunta viven solo en memoria. **Las reglas de juicio de la carga no se congelan** (G862): el juicio de una serie es el de la app que la escribió. Si la C2 lo pide, irían juntos en la misma `Migration(1, 2)`: un umbral propio para «los mismos discos» (`cfg_sameDoubtThreshold`, relleno con el `cfg_loadDoubtThreshold` de cada fila vieja), `cfg_loadRulesId` (con un centinela «sin congelar» en las filas viejas) y las alternativas del PC en la fila.
