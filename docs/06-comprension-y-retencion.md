# 06 — Comprensión y retención: cuatro generadores de preguntas

> **Esta es la pieza crítica del proyecto.** Todo lo demás —RSVP, ORP, adaptativo, dashboard— depende de una única cosa: que la medida de comprensión sea buena. Si las preguntas son malas, el sistema adaptativo persigue ruido, los experimentos no concluyen nada y la velocidad efectiva es un número inventado. Un cronómetro barato con una regla mala mide mal.

**Cuatro generadores eran los del diseño, y la app tiene tres** (fase 9, 30-09-2026). El A (corpus curado) y
el B (heurístico local) son los que miden, dentro del `QuestionResolver`. El C ya no es un LLM de pago con la
clave del usuario sino **un modelo local en el PC del usuario, con Ollama**, que escribe las preguntas del
libro y **no entra en el resolutor ni mide nada** (§4). El D, el LLM en el dispositivo, **no se hace** (§5).

---

## 1. La interfaz común

```kotlin
interface QuestionGenerator {
    val id: String
    val version: String
    val qualityTier: QualityTier            // A, B, C, D
    val requiresNetwork: Boolean
    val requiresDownload: Boolean

    suspend fun generate(
        text: String,
        segment: TextSegment,
        spec: QuestionSpec,
    ): Result<QuestionSet>

    fun canHandle(text: String, language: String): Boolean
}

data class QuestionSpec(
    val count: Int,
    val typeDistribution: Map<QuestionType, Int>,   // p. ej. {LITERAL:2, MAIN_IDEA:1, INFERENCE:2, DETAIL:1}
    val optionCount: Int = 4,
    val includeTrapQuestion: Boolean = true,
    val language: String = "es",
)

enum class QualityTier { A, B, C, D }
```

Los cuatro generadores están registrados y se eligen por **política de resolución**, no a mano:

```kotlin
/** Para qué se piden las preguntas. Determina qué generadores son admisibles. */
enum class Purpose { BASELINE, TRANSFER_TEST, EXPERIMENT, TRAINING }

class QuestionResolver(
    private val curated: CuratedGenerator,
    private val local: LocalHeuristicGenerator,
    private val remote: RemoteLlmGenerator?,
    private val onDevice: OnDeviceLlmGenerator?,
    private val cache: QuestionSetCache,
    private val settings: UserSettings,
) {
    suspend fun forSegment(
        text: String,
        seg: TextSegment,
        spec: QuestionSpec,
        purpose: Purpose,
    ): QuestionSet? = when (purpose) {
        // Medidas que hay que poder comparar entre sí: SOLO corpus curado, variante nunca usada
        // (doc. 08 §4.2). Si no queda ninguna, null: la sesión no se puede hacer como medida.
        Purpose.BASELINE, Purpose.TRANSFER_TEST, Purpose.EXPERIMENT -> curated.findUnused(seg)

        // Entrenamiento diario con texto propio: el mejor disponible, por orden de calidad.
        Purpose.TRAINING -> curated.find(seg)
            ?: cache.find(seg.contentHash)
            ?: firstSuccess(
                text, seg, spec,
                remote?.takeIf { settings.remoteLlmEnabled },      // calidad B
                local,                                             // calidad C
                onDevice?.takeIf { settings.onDeviceLlmEnabled },  // calidad D: solo si el local falla
            )
    }

    /** Prueba los generadores en orden. Un fallo (sin red, sin ítems suficientes tras la puerta de
     *  calidad) pasa al siguiente; `?:` sobre un `Result` no lo haría, porque un `Result` fallido no es null. */
    private suspend fun firstSuccess(
        text: String,
        seg: TextSegment,
        spec: QuestionSpec,
        vararg generators: QuestionGenerator?,
    ): QuestionSet? {
        for (g in generators.filterNotNull()) {
            val set = g.generate(text, seg, spec).getOrNull() ?: continue
            cache.store(seg.contentHash, set)
            return set
        }
        return null   // → "comprensión no medida" (§3.3)
    }
}
```

**Por qué el LLM en dispositivo va el último.** Es calidad D, por debajo del heurístico local (C). Mientras la evaluación del §5 no demuestre que mejora al local, solo se usa cuando el local no consigue ítems suficientes. Si la evaluación sale a su favor (doc. 10 §149), se revisan su etiqueta y su posición en la cadena, las dos a la vez.

**Cómo quedó la cadena en la fase 9.** Los dos huecos del esbozo, `remote` y `onDevice`, siguen en la firma de `QuestionResolver` y **nadie los provee**: el de dispositivo porque no hay LLM en el móvil (§5, doc. 10 §149c), y el remoto **a propósito**, porque el modelo del PC no mide (doc. 10 §145, §4 aquí). Un propósito más en el resolutor sería la puerta por la que sus preguntas acabarían sirviéndose como inmediatas y moviendo el adaptativo. Por eso tiene su propia interfaz, `BookQuestionModel`, fuera de `QuestionGenerator`, y nadie tiene que acordarse de filtrarlo.

**La caché** (`StoredQuestionSetCache`) devuelve solo lo **generado para la lectura de ese trozo**, y descarta tres clases de conjunto que comparten su hash **antes** de quedarse con el primero: lo curado (lo busca antes el resolutor), lo del libro (la marca `+book-` de §4.4) y lo de una sonda de retención (la marca `+retention-` de §7). Filtrar después, como hacía el resolutor con las sondas hasta la fase 9, dejaba que un conjunto que no vale escondiera uno que sí: a igual calidad la sonda, guardada más tarde, salía antes, el resolutor la tiraba y el conjunto de la lectura se volvía a generar como si no existiera. Y un conjunto B del libro, sin el filtro, le ganaría por calidad al C del heurístico.

**La regla de oro:** una línea base, un test de transferencia o un experimento **jamás** usan preguntas generadas automáticamente. La comparabilidad entre condiciones exige ítems de dificultad conocida y estable. Mezclar niveles de calidad dentro de una comparación es la forma más rápida de obtener conclusiones falsas.

**De dónde sale el `Purpose` de una medida** (fase 6). De `session.plannedBy` y no de `session.planKind`, con una sola función (`purposeOf`, en `:domain`) que usan igual el paso y la navegación: `plannedBy` dice **por qué** existe la sesión —libre, programa de niveles, línea base, transferencia, experimento—, que es lo que la regla de oro necesita saber, mientras que `planKind` dice solo qué forma tiene. Escrita una vez, una navegación distraída no puede abrir una medida de línea base con preguntas generadas.

**«No hay variante curada de calidad A sin usar» son dos cosas, y no se arreglan igual** (fase 6). Una es que el corpus **no esté firmado**: mientras los ficheros viajen como calidad B (A5 pendiente), `findUnused` no devuelve nada y **las variantes siguen intactas**; lo que falta es la revisión, y al copiarlos a `docs/corpus/aceptados` con su `reviewedBy` y su `textSha256` la medida empieza a funcionar sin tocar código. La otra es que estén **agotadas**: ya se respondieron, y entonces ese texto no sirve para otra medida comparable (§2.4). La pantalla no dice «ya se usaron todas» en el primer caso ni cuando el texto nunca tuvo corpus: imputar un gasto que no hubo es precisamente lo que P1 prohíbe (doc. 07 §7.4).

---

## 2. Generador A — Corpus curado (calidad A)

El cuello de botella real del proyecto, y lo que más valor aporta.

### 2.1 Contenido

**Objetivo v1: 60 textos × 3 variantes × 6 preguntas = 1.080 ítems.** Distribución propuesta:

| Género | Pre | Textos | Palabras por texto | Fuente |
|---|---|---|---|---|
| Narrativa sencilla | `nar` | 8 | 400–600 | Dominio público (Wikisource ES), textos propios |
| Divulgación | `div` | 10 | 500–700 | Dominio público, CC-BY (verificar cada licencia) |
| Ensayo | `ens` | 6 | 600–800 | Dominio público |
| Literatura | `lit` | 8 | 500–700 | Clásicos en dominio público |
| Noticias | `not` | 6 | 300–500 | Redactadas a medida (evita problemas de licencia y de actualidad) |
| Académico | `aca` | 6 | 600–900 | Artículos con licencia abierta |
| Científico | `cie` | 6 | 600–900 | Resúmenes CC-BY |
| Técnico | `tec` | 4 | 500–700 | Documentación con licencia libre |
| Jurídico | `jur` | 3 | 400–600 | BOE (texto legal, reutilizable) |
| Filosofía | `fil` | 3 | 500–700 | Dominio público |

La columna **Pre** es el prefijo del identificador (§2.2). El rango de palabras no es una preferencia de estilo: es lo que hace que un bloque de línea base dure parecido en todos los géneros y lo que `ExperimentRunner` supone al emparejar textos por dificultad dentro de un género (doc. 08 §3.1). Vive en `CorpusSchema.wordRange` y no dentro del validador, porque el cargador también tiene que poder comprobarlo.

Cada texto se acompaña de **tres conjuntos de preguntas paralelos** (A, B, C) de dificultad equiparada. Esto no es un capricho: sin conjuntos paralelos no se puede volver a medir la línea base sin que el usuario recuerde las respuestas de la vez anterior. El punto 36 del encargo (transferencia, retención al día siguiente) es imposible sin ellos.

### 2.2 Formato

**Esquema v1**, cerrado el 20-09-2026 al abrir la fase 3. Las clases que lo describen son `CorpusSchema.kt`, en `:core:model`: viven ahí y no en la herramienta que los valida porque los leen los dos, el validador de `:tools:corpus-authoring` y el cargador de `:data:corpus`, y este último no puede depender de aquel. Escribir las clases dos veces sería escribir dos formatos.

Un fichero JSON por texto, llamado `{id}.json`. Los borradores sin revisar viven en `docs/corpus/borradores/`; los que pasan la revisión, en `docs/corpus/aceptados/`, que es la **única copia** del corpus en el repositorio: `:data:corpus` la empaqueta en sus *assets* con una tarea de Gradle, para que lo que se valida y lo que viaja en el APK sean los mismos bytes.

**Reglas del fichero.** UTF-8 sin BOM, NFC, finales de línea LF, sangría de dos espacios. El lector es **estricto**: una clave desconocida es un error, no un campo que se ignora. Es lo que convierte un `"tramp": true` mal tecleado en un fallo ruidoso en vez de en una trampa que puntúa. «Ausente» y «nulo» tampoco son lo mismo, y por eso una clave nulable se escribe con su `null` a la vista. Prohibidas las claves con `_` delante; para las notas está `notes`.

**Unidad de los offsets: el cuerpo del trozo.** No el del documento. La cadena a la que apuntan `sourceCharStart` y `sourceCharEnd` es `texto.substring(segment.charStart, segment.charEnd)`, **sin `trim`**: es literalmente lo que el generador recibió como fuente, y es lo que la pantalla de corrección recorta para enseñar la evidencia (doc. 07 §7). Los dos orígenes coinciden solo en el **primer** trozo y en un texto curado, que se carga como un trozo único que empieza en 0, y por eso el error de tomar el documento no se vio hasta que la fase 6 leyó trozos que no eran el primero. El mismo trozo tiene hoy dos cadenas —la del lector, con `trim`, y esta— y la convención fija la del generador: elegir la del lector desplazaría los offsets en cuanto un trozo empezara con un salto de línea.

**Índices de `String` de Kotlin**, que es lo que devuelve `Token.start` y lo que consume `substring`. Para que «índice de `String`» y «carácter» no puedan separarse nunca, el corpus **no admite ningún punto de código fuera del BMP**: el validador rechaza el fichero que los traiga en vez de medir dos cosas distintas.

**Fuera del fichero, a propósito:** `wordCount` y `difficultyScore`. Los mide `:engine:difficulty` al cargar y se guardan con su `difficultyFormulaId` (hoy `DIFFICULTY_1`), como cualquier texto importado. En el piloto valían `0` con una nota `_pendiente`, y un 0 no se distingue de una medida real: sacarlos del formato quita el problema en vez de buscarle centinela. El validador los recalcula **para enseñarlos**, nunca para escribirlos.

#### El texto

| Campo | Tipo | Oblig. | Por qué |
|---|---|---|---|
| `schemaVersion` | entero | sí | Vale `1`. Una versión mayor se rechaza entera en vez de leerse a medias. |
| `revision` | entero ≥ 1 | sí | Sube con cualquier cambio de enunciado, opción, `correctIndex`, offset o tipo. Viaja a `question_set.generatorVersion` como `"{schemaVersion}.{revision}"`. **`text` no cambia nunca dentro de un mismo `id`**: los offsets y las sesiones apuntan a él. |
| `id` | cadena | sí | `{pre}-{NNN}`: el prefijo del género (§2.1) y tres cifras. Único, inmutable e igual al nombre del fichero. |
| `title` | cadena no vacía | sí | → `text.title`. |
| `author` | cadena \| `null` | sí | `null` en un texto propio o anónimo. |
| `genre` | nombre de `TextGenre` | sí | Uno de los diez, y tiene que corresponder con el prefijo del `id`. No es etiqueta de biblioteca: el adaptativo mantiene estado por modo × género. |
| `language` | `"es"` | sí | En la v1 solo español: el silabeador, el INFLESZ y la lista de frecuencias lo son. |
| `license` | lista cerrada | sí | `PROPIO` · `DOMINIO-PUBLICO` · `CC0-1.0` · `CC-BY-4.0` · `BOE`. Cerrada porque «verificar cada licencia» (§2.1) solo es verificable si el valor no es texto libre. `CC-BY-SA-4.0` queda fuera de la v1: obliga a compartir igual, y eso afecta a cómo se distribuye el corpus. |
| `attribution` | cadena no vacía | sí | La línea que hay que enseñar. En texto propio, «Escrito para el corpus de Lectio». |
| `sourceUrl` | cadena \| `null` | sí | No nulo cuando `license` no es `PROPIO`: el fichero original no se copia (doc. 10 §28a) y sin la URL la licencia no se puede volver a comprobar. |
| `reservedFor` | `TRANSFER` \| `BASELINE` \| `null` | no | Un texto con el que **no** se puede entrenar. `TRANSFER` es el jurídico, que la prueba de transferencia 3 necesita sin entrenar (doc. 08 §4.1). `BASELINE` son los cuatro textos de la línea base doble (doc. 10 §84b y §85b): si el fichero no lo dijera, `QuestionResolver` se los daría a una sesión de entrenamiento y la segunda ronda se quedaría sin textos vírgenes justo a los siete días. |
| `notes` | cadena | no | Para quien redacta. El cargador la ignora. |
| `text` | cadena | sí | El cuerpo entero, **verbatim**: no pasa por ningún limpiador ni por ninguna normalización, que es lo que mantiene válidos los offsets. Párrafos separados por una línea en blanco —también entre intervenciones de diálogo—, ningún salto suelto, sin espacios al final de línea, tipografía española. Por debajo de 200 palabras es un error; fuera del rango del género (§2.1), un aviso. |
| `questionSets` | lista | sí | `A` y `B` en el MVP, en ese orden y sin repetir. |

#### El conjunto

| Campo | Tipo | Oblig. | Por qué |
|---|---|---|---|
| `variant` | `"A"` \| `"B"` \| `"C"` | sí | Qué consume cada medida está en §2.4: entrenar gasta un conjunto, una medida comparable gasta dos del mismo texto. |
| `reviewedBy` | cadena no vacía | al aceptar | Quién hizo los tres filtros del §2.3. Es lo único que sostiene la etiqueta de calidad A: sin él la etiqueta sería una afirmación sin respaldo (§2.4). Un borrador no lo lleva, y por eso no se carga. |
| `reviewedAt` | `YYYY-MM-DD` | al aceptar | Cuándo. Con `revision` dice si la revisión es posterior al último cambio. |
| `textSha256` | cadena | al aceptar | La huella del cuerpo revisado. Es lo que convierte «el texto no cambia nunca» en algo comprobable: si alguien lo toca, los offsets se desplazan y la revisión hecha «con el texto delante» deja de valer. Con la huella eso es un error del validador; sin ella, un silencio. |
| `questions` | lista de 7 | sí | Seis que puntúan y la trampa, la última. |

#### La pregunta

| Campo | Tipo | Oblig. | Por qué |
|---|---|---|---|
| `id` | cadena | sí | `{textId}-{variant}-{n}`, con `n` de 1 a 7 coincidiendo con la posición. |
| `type` | nombre de `QuestionType` | sí | **Los seis que puntúan son uno de cada tipo**: así Σpesos vale 7,3 en todo el corpus (§6) y la comprensión es comparable entre textos sin renormalizar. La trampa declara el tipo que tendría si puntuara. |
| `trap` | booleano | no (`false`) | La pregunta trampa del §3.1 punto 6 → `QuestionEntity.isTrap`. Exactamente una por conjunto. **Un campo y no un séptimo valor de `QuestionType`** (doc. 10 §78b): así no se tocan ni la tabla de pesos del §6 ni el enum que persiste Room. |
| `stem` | cadena ≥ 15 car. | sí | No puede contener la opción correcta literal (§3.3). |
| `options` | 4 cadenas | sí | Cuatro (doc. 10 §75b): el azar al 25 % es la *k* que descuenta la corrección del doc. 04 §7.1. Distintas entre sí y de al menos dos caracteres. Sin «ninguna de las anteriores» salvo en la trampa. |
| `correctIndex` | entero 0..3 | sí | Su posición se reparte dentro del conjunto. |
| `sourceCharStart` / `sourceCharEnd` | enteros | condicional | El intervalo semiabierto donde está la respuesta, **en el cuerpo del trozo** (abajo). Los dos o ninguno. **Obligatorios** en `LITERAL`, `DETAIL`, `INFERENCE`, `CAUSAL` y `RETENTION`; **opcionales en `MAIN_IDEA`**, que puede apuntar a un tramo largo o no apuntar, porque la idea central no está en ninguna frase suelta; **prohibidos si `trap` es cierto**. En `RETENTION`, el tramo cae entero en el primer tercio. |
| `answerableWithoutText` | booleano | sí | El resultado del filtro 1 del §2.3, y **la firma de una persona**: se rellena tras tapar el texto e intentar responder. Ningún cálculo lo produce. Tiene que ser `false`; un `true` es un ítem descartado y el fichero no se carga con él dentro. |
| `notes` | cadena | no | Por qué este distractor. Ignorada al cargar. |

**Por qué la trampa no lleva offsets.** No es una regla de estilo. Los cuatro ítems trampa del piloto los llevaban, y en `nar-001-A-7` apuntaban **exactamente a la frase que desmentía su propia respuesta correcta**: la opción «el relato no hablaba de su marido» citaba «desde que se quedó viuda». Una trampa con evidencia es una contradicción por construcción, y prohibir el campo la convierte en un error de una línea en vez de en un hallazgo que hay que leer para ver.

```json
{
  "schemaVersion": 1,
  "revision": 1,
  "id": "div-004",
  "title": "Cómo se forma la niebla",
  "author": null,
  "genre": "DIVULGACION",
  "language": "es",
  "license": "PROPIO",
  "attribution": "Escrito para el corpus de Lectio",
  "sourceUrl": null,
  "text": "…",
  "questionSets": [
    {
      "variant": "A",
      "reviewedBy": "Peio",
      "reviewedAt": "2026-09-27",
      "textSha256": "9f2c…",
      "questions": [
        {
          "id": "div-004-A-1",
          "type": "LITERAL",
          "stem": "¿Qué necesita el aire para que se forme niebla?",
          "options": ["Saturarse de vapor de agua", "Calentarse por encima de 30 °C",
                      "Moverse a gran velocidad", "Perder todas sus partículas"],
          "correctIndex": 0,
          "sourceCharStart": 210, "sourceCharEnd": 305,
          "answerableWithoutText": false
        }
      ]
    }
  ]
}
```

### 2.3 Control de calidad de los ítems

Cada ítem pasa tres filtros antes de entrar en el corpus:

1. **Test del conocimiento previo.** ¿Se puede responder sin leer el texto, solo con cultura general? Si sí, el ítem mide conocimiento, no comprensión lectora. Se descarta. (Una pregunta cuya respuesta es "el agua hierve a 100 °C" no sirve, por mucho que el texto lo diga.)
2. **Test de las opciones.** ¿Se puede acertar por la forma de los distractores? Patrones a evitar: la correcta más larga que las demás; distractores absurdos; "todas las anteriores"; opciones con negaciones dobles.
3. **Rendimiento observado.** Tras varios usos, un ítem con proporción de acierto > 0,95 o < 0,30 se marca. El primero no discrimina, el segundo probablemente está mal formulado. Se revisa.

#### El validador y su frontera

`:tools:corpus-authoring` es una aplicación de consola en JVM puro —no entra en el APK— que comprueba **lo que se puede comprobar a máquina**:

```bash
./gradlew validateCorpus                                   # todo docs/corpus
./gradlew validateCorpus -Pcorpus=docs/corpus/borradores/div-001.json
```

Los umbrales están calibrados sobre el piloto de dos textos del 20-09-2026 y sus 28 hallazgos (`docs/corpus/borradores/validacion.md`), que revisó una persona. Son conjeturas de la app (`docs/01` 🟦) con dos textos detrás: **al llegar al cuarto hay que volver a imprimir las medidas antes de darlos por fijados.** Cada número vive en `Thresholds.kt` con de dónde sale, y los que se midieron llevan además la meseta en la que se pueden mover sin cambiar el veredicto sobre el piloto.

**Lo que da error** —y por tanto impide cargar el fichero— es lo demostrable: `SCHEMA` (el lector es estricto: una clave desconocida falla), `TEXT_UNITS` (UTF-8 sin BOM, LF, NFC, nada fuera del BMP), `IDS` (identificadores, licencia, atribución y la firma de la revisión con su `textSha256`), `SET` (siete ítems, uno de cada tipo entre los seis que puntúan, cuatro opciones, el enunciado que no contiene su respuesta), `SET_VARIANTS`, `TRAP_EVIDENCE` (una trampa no cita el texto), `TRAP_LEXICON` (una trampa no nombra lo que dice que no está), `TEXT_PARAGRAPHS`, `OFFSET_FORM` (ningún tramo parte una palabra), `OFFSET_COVERAGE` (cero cobertura en un tipo explícito), `RETENTION_THIRD`, `RANGE_OVERLAP` cuando dos evidencias se pisan, `MAIN_IDEA_RANGE` cuando son idénticas y `OPTION_NONE_OF` fuera de la trampa.

**Lo que avisa** es lo heurístico, que es lo que el filtro 2 pide: `OPTION_LENGTH` (la correcta como extremo de longitud, en los dos sentidos), `LITERAL_QUOTE` (cuánto copia la respuesta del texto), `ECHO` (dos respuestas que miden la misma cláusula, y el enunciado que regala la respuesta de otro ítem), `TEMPLATE` (el mismo enunciado en las dos variantes) y `RETENTION_RECENCY` (el dato que vuelve a salir al final y convierte la retención en recencia).

**Lo que solo imprime**: `TEXT_MEASURE`, con las cifras que guardará la app —palabras, frases, párrafos, INFLESZ, dificultad y léxico—, y `RANGE_SPREAD`, con dónde caen las evidencias de cada variante. Se imprimen **disparen o no**: un umbral con los números delante se puede recalibrar, y uno que solo habla cuando falla es un umbral que nadie revisa.

**Y lo que el validador no hace, por diseño y vigilado por un test:** no arregla ítems, no dice nunca «apto», «válido» ni «calidad A», y no calcula `answerableWithoutText`. De los cinco ítems que el piloto mandó descartar, **la máquina decide uno**: la trampa que afirmaba que el relato no hablaba de un sobrino del que el relato sí hablaba. Los otros cuatro son del filtro 1, y ese no se automatiza: la pregunta «¿se puede responder sin leer?» no es una propiedad del ítem sino **de este lector**, N = 1. Un modelo tiene otro conocimiento previo y otro perfil de fallo, y lo que él acierte a ciegas no predice lo que aciertas tú, en ninguna de las dos direcciones.

Para el trabajo que sí es humano, la herramienta prepara dos hojas sin decidir nada:

- `--hoja-tapado --semilla N` imprime enunciados y opciones **sin el texto, sin marcar la correcta y en otro orden**, que es la única manera de hacer el filtro 1 de verdad: el JSON enseña `correctIndex` tres líneas más abajo. Con `--claves` y la misma semilla sale después la corrección.
- `--evidencia` imprime cada ítem junto al tramo que cita, verbatim, para que los filtros 2 y 3 sean una lectura seguida y no catorce saltos entre los offsets y el cuerpo.

### 2.4 Realismo

1.080 ítems bien escritos son **muchas horas de trabajo**. (Versiones anteriores de este documento decían 360: contaban 6 preguntas por texto y olvidaban las tres variantes.) Estrategia realista por fases:

- **Fase 3 (MVP):** 12 textos × 2 variantes × (6 preguntas + 1 trampa) = **168 ítems escritos, de los que 144 puntúan**. Las 24 trampas hay que escribirlas y revisarlas como las demás —en el piloto de dos textos, cinco de los veintiocho hallazgos fueron suyos, y dos de ellos para descartar el ítem entero—, así que el plan de la fase las cuenta. Suficiente para la línea base y las primeras sesiones.
- **Ampliación, 25-10-2026 (doc. 09 G932):** los trece textos de divulgación escritos a partir de Wikipedia con `docs/corpus/encargo-redaccion.md` —`div-006` a `div-018`; de `div-007` a `div-016` con la variante C— entran en el APK como borradores, **calidad B**, para entrenar con ellos: **25 textos y 60 conjuntos** empaquetados, y el 25-10-2026 se suman los diez de informática, redes y ciberseguridad (`div-019` a `div-028`, G935): **35 y 80**, y los cincuenta de la oleada 3 (`div-029` a `div-078`, G936): **85 y 180**. Sin la firma de A5 no valen para una medida comparable, y un texto con el que se entrene ya no valdrá aunque la tenga (abajo): los que se lean al entrenar salen de la reserva de los experimentos.
- **Fase 5:** ampliar a 30 textos, priorizando los géneros que el usuario más usa.
- **Fase 8:** completar 60 textos, cuando ya se sepa qué géneros importan.

**Qué consume cada medida, y por qué el MVP tiene dos variantes y no una** (doc. 10 §77d, decidido el 20-09-2026). Una sesión de entrenamiento con texto curado gasta **un** conjunto de 6 ítems más su trampa. Una medida comparable —línea base, prueba de transferencia o sesión de experimento— son 10–12 ítems, es decir **dos conjuntos del mismo texto**: gasta la A y la B a la vez. De ahí salen las dos consecuencias que gobiernan el corpus:

- Un texto con el que se ha entrenado **ya no sirve** para una medida comparable, porque le falta un conjunto sin usar. Por eso el fichero puede reservarse (`reservedFor`) y por eso la línea base doble de doc. 10 §84b y §85b se lleva cuatro textos enteros: dos por ronda.
- Con doce textos, el MVP da **doce** medidas comparables posibles, no veinticuatro. Es lo que ya supone la tabla del §2.5.

**Cuántas trampas quedan al juntar dos variantes** (fase 6). Una: la de la **primera**. Dos trampas medirían lo mismo dos veces y darían dos avisos por un solo indicio, que es el argumento con el que `GeneratedQuestionSet` ya prohíbe dos en un conjunto (§3.1, G61); en un cuestionario de doce ítems vale igual. Los ítems se enseñan **variante a variante**, cada uno en el orden de su conjunto, porque el `orderIndex` se repite entre conjuntos distintos y entrelazarlos no tendría un orden definido. El `questionSetId` del paso es el de la primera variante, que es la referencia (doc. 03 §2.4), y `questionCount` queda con los ítems que puntúan de verdad: con el corpus del MVP son **12**, no los «10» de doc. 10 §84b. Lo hace `PrepareStepQuestions` con `CuratedSource.findAllUnused`; el reparto, en §7, y el plan que lo usa, en doc. 07 §6.2.

Las dos ventanas diferidas del §7 —10 minutos y 24 horas— reparten la variante **C**, que la fase 3 no escribe. En los doce textos del MVP la retención diferida se mide con preguntas generadas o no se mide, **y la pantalla lo dice**; la C llega en la fase 7 (doc. 10 §177d).

Se puede usar un LLM como **borrador** para redactar ítems, pero cada uno pasa revisión humana contra los tres filtros antes de entrar en el corpus con etiqueta A. Un ítem generado y no revisado **nunca es calidad A**, aunque lo haya escrito el mejor modelo del mundo: se queda con la etiqueta de quien lo generó (B, C o D, §1).

Ese borrador se escribe **fuera de la app**, como un fichero más de `docs/corpus/borradores/` que sigue el camino de cualquier otro (`docs/corpus/encargo-redaccion.md`). **Dentro de la app ninguna pregunta generada sube a calidad A**: la promoción que el §4 describía salió del plan en la fase 9 (§2.5), y las preguntas que escribe el modelo del PC se quedan en B para siempre.

### 2.5 Presupuesto: cuántos conjuntos consume el uso real

El tamaño del corpus no se decide por cuántos ítems da tiempo a escribir, sino por cuántos **conjuntos nunca usados** piden las medidas comparables. Cálculo con las recomendaciones del doc. 10 (supuestos: 10–12 ítems por medida, es decir, dos conjuntos de 6; texto nuevo en cada prueba de transferencia y en cada sesión de experimento; un conjunto más por prueba para las preguntas a 10 min y 24 h):

| Demanda | Textos nuevos | Conjuntos |
|---|---|---|
| Línea base doble (doc. 10 §84d y §85b): 2 textos × 2 rondas | 4 | 8 |
| Transferencia hasta la sesión 20 (pruebas 1–2 cada 10, 3–4 cada 20) | 6 | 18 |
| Transferencia hasta la sesión 60 | 18 | 54 |
| **Línea base + 60 sesiones** | **22** | **62** |
| Un experimento (12 sesiones × 2 condiciones, doc. 08 §3.1) | 24 | 48 |
| Los cuatro experimentos B–E | 96 | 192 |

| Oferta | Textos | Conjuntos | Alcanza para |
|---|---|---|---|
| MVP, fase 3 (12 × 2) | 12 | 24 | Línea base y la ronda de transferencia de la sesión 10; la de la sesión 20 ya no cabe entera |
| v1, fase 8 (60 × 3) | 60 | 180 | Línea base, 60 sesiones de transferencia y **un** experimento |

Y la retención (§7) añade otro límite por texto: cuatro ventanas con variante paralela pedirían **cuatro** variantes, y el corpus prevé tres. Resuelto en doc. 10 §177d: la inmediata usa la A, las dos diferidas parten la C, la B queda para volver a medir, y la ventana de 7 días se mide solo en textos propios.

**Decidido (doc. 10 §176d):** se hacen **dos** de los cuatro experimentos en lugar de los cuatro, y el corpus crece más allá de 60 textos promoviendo a calidad A conjuntos del LLM remoto ya revisados (§4), en vez de escribir cada ítem desde cero. Con eso el presupuesto cuadra: línea base, 60 sesiones de transferencia y dos experimentos piden unos 70 textos y 158 conjuntos.

**Cómo crece el corpus, corregido en la fase 9** (30-09-2026). La mitad de §176d que decía **por dónde** crecer ya no vale: la **promoción** de conjuntos generados a calidad A **sale del plan**, como el proveedor de pago y la clave de API del mismo §4 (doc. 08 §8, decisión del usuario al abrir la fase). El corpus crece **redactando fuera de la app**, en oleadas: temas que el lector tacha antes si ya los conoce —el filtro 1, aplicado pronto y barato—, borradores escritos con ayuda de un modelo si hace falta, comprobación de hechos y la revisión de una persona con los tres filtros del §2.3 (`docs/corpus/encargo-redaccion.md` y `temas-candidatos.md`). Lo que no cambia es la otra mitad y las cuentas: dos experimentos, B y D, y unos 70 textos y 158 conjuntos. El modelo del PC de la fase 9 escribe preguntas para el cuestionario del libro y **no alimenta el corpus**.

Los dos experimentos son **B** (RSVP frente a lectura convencional) y **D** (grupos frente a palabra a palabra), y eso dice qué hay que escribir:

- **La ampliación se concentra en divulgación y narrativa sencilla**, hasta unos 24 textos de cada uno. Son los géneros con los que se pueden emparejar 24 textos por dificultad dentro del mismo género, que es lo que exige `ExperimentRunner` (doc. 08 §3.1). La tabla del §2.1 reparte 60 textos entre diez géneros: sirve para entrenar y para la transferencia, pero no para un experimento.
- **Un género se queda entero fuera del entrenamiento** —el jurídico, que son tres textos y es el más ajeno— reservado para la prueba de transferencia 3, "género no entrenado" (doc. 08 §4.1). Si se entrena con él, esa prueba deja de medir lo que dice medir.
- **El experimento C no consume corpus, y con el corpus del MVP tampoco tiene datos.** La idea era que cada sesión de entrenamiento con texto curado dejara una observación pareada con y sin ORP (doc. 07 §7.1), analizable sin preregistro y sin gastar conjuntos. Con el corpus del MVP **no puede pasar**: el par son dos trozos **seguidos del mismo texto** y cada texto curado es de un solo trozo, así que el par lee siempre un texto **propio**, sus preguntas son de generación automática y la regla de oro de §1 lo deja fuera del experimento. El resumen de la sesión lo dice con esas palabras. **C se retira de la v1** (26-09-2026, al abrir la fase 8): la única salida era que el par admitiera dos textos curados de la misma familia de género y dificultad parecida, y eso cuesta dos conjuntos por sesión que este presupuesto no tiene. Queda descrito y sin poderse empezar, como E (doc. 07 §7.1, doc. 08 §3 y §8).

---

## 3. Generador B — Heurístico local (calidad C)

Sin red, sin descargas, funciona con cualquier texto que el usuario importe. Es el que sostiene el día a día.

Advertencia que la app muestra con sus propias palabras: *«Estas preguntas se generan automáticamente en tu dispositivo. Miden sobre todo reconocimiento y detalle, no comprensión profunda. Para medir tu progreso de verdad, usa los textos con preguntas del corpus.»*

### 3.1 Los seis tipos que sí se pueden generar bien sin IA

**1. Cloze de palabra de contenido** (DETAIL)
Se elige un sustantivo, verbo o adjetivo relevante (no funcional), se oculta y se piden 4 opciones. Los distractores se toman del mismo texto o de la misma clase de frecuencia, con longitud parecida — si no, el distractor "canta" y se responde por la forma.

Y con **la misma forma gramatical y la misma clase de palabra** (23-10-2026, G920–G922; `GrammaticalShape`, `SlotContext`): el usuario encontró huecos de adjetivo con un adjetivo y tres sustantivos que no cabían, que se aciertan sin haber leído. Sin diccionario, la forma se lee en la terminación —plural, *-o*/*-a*, *-mente*, *-ar*/*-er*/*-ir*, *-ado*/*-ida*, *-ción*, *-aba*/*-ía*, *-ó*…, una lista 🟦 (doc. 01 §2.21)—, y la clase, en lo que cada palabra tiene **a su izquierda en el propio trozo**: tras un determinante o una preposición es un nombre; tras «se», «le», «me», un verbo; tras «muy», «más», «tan», un adjetivo o un adverbio; tras otra palabra de contenido, una conjunción o al empezar la frase, no se sabe. La clase de la palabra oculta es la que el trozo deja adivinar de ella o, si no deja nada, la que pide su hueco; con un determinante delante del hueco, los distractores se han visto tras uno que concuerde en género y número («el ___» no recibe «casa»). Se baja por peldaños —misma clase, concordancia y misma rareza; sin la rareza; también las de clase desconocida y las que no se han visto tras ningún determinante; sin la rareza—, nunca a una de otra clase conocida ni a una vista solo tras determinantes que no concuerdan, y **si el trozo no da tres, el hueco no se pregunta**: es preferible un cloze menos que uno que se responde por la forma. Los distractores vienen de fuera de la frase del hueco. Tampoco se pregunta por palabras que son gramática y no contenido —demostrativos, cuantificadores, pronombres, los adverbios de siempre y las formas corrientes de ser, estar, haber, tener, hacer, poder y deber: una lista 🟦— ni por una con mayúscula, que es un nombre propio o la primera de la frase y su mayúscula la delataría. Y se pregunta por lo que importa: las frases **más centrales** del trozo primero (la centralidad del punto 5, `Centrality`, que ahora comparten los tres) y, dentro de cada una, antes las palabras que vuelven en otras frases y las raras; una frase que un ítem literal o de orden del mismo conjunto enseña entera no lleva hueco mientras haya otras, porque la respuesta estaría dos preguntas más arriba. Todo esto cambia lo que el generador escribe, así que su versión es `LOCAL_2`. Los primeros cuestionarios de verdad, sobre los veintitrés textos del corpus y tres fragmentos de EPUB, dejaron tres reglas más (23-10-2026, G924–G927): los **numerales escritos con letras** son una forma propia, porque «de ___ mil millones» con «cuatro», «tipo», «físico» y «embargo» se contesta sin leer, y un hueco numeral solo recibe numerales; **«no», «ya», «nunca» y «siempre»** delatan un verbo igual que «se», y un infinitivo o un gerundio con pronombre pegado («alimentarse», «siéndolo») es el verbo que es; y en un hueco de nombre **no entra una palabra vista dos veces o más sin determinante ni preposición** —un nombre, en prosa, lleva el suyo alguna vez; «dijo» o «recibe», nunca—. La lista de lo que no es hueco creció con «vez», «veces», «bastante», «recién» y los «a pesar», «sin embargo», «al cabo».

```
"La niebla se forma cuando el aire se ______ de vapor de agua."
  a) satura   b) desprende   c) aleja   d) reduce
```

**2. Verificación de frase alterada** (LITERAL)
Se toma una frase del texto y se generan tres versiones modificadas con una sola operación cada una: invertir una cifra, negar el verbo, cambiar la entidad, invertir un conector causal. El usuario elige la que aparecía tal cual. Es el generador más robusto de todos porque la alteración es controlada y mínima. Las frases se prueban de la más central a la menos (G922, 23-10-2026), para que el ítem pregunte por lo que el trozo dice y no por una frase cualquiera. Con solo esas cuatro operaciones el tipo faltaba en la mayoría de los trozos —hacen falta tres distintas en la misma frase, y pocas traen cifra, «no», nombre propio y conector a la vez: cinco de veintiséis textos daban alguno—; desde el 23-10-2026 (G929) hay una **quinta**, cambiar una palabra de contenido por otra del texto con su misma forma y su misma clase —la que el cloze daría como distractor: «los granos se apoyan unos en otros» → «los pozos se apoyan unos en otros»—, hasta dos por frase y detrás de las cuatro, que son mínimas y controladas. Con ella casi cualquier frase da ítem.

**3. Orden de acontecimientos** (CAUSAL)
Se extraen 4 frases con marcadores temporales o causales (`primero`, `después`, `entonces`, `porque`, `así que`) y se pide elegir **cuál de cuatro órdenes es el correcto**: el real y tres permutaciones que intercambian dos frases contiguas. No se pide ordenarlas libremente: así la respuesta cabe en el mismo modelo de opción múltiple que las demás (`options` + `correctIndex`, doc. 03 §2.5), y la corrección por azar sigue siendo 1/4. Ordenar libremente cuatro frases tiene un azar de 1/24, que no encaja en la fórmula. Solo se genera si hay marcadores suficientes; si no, se omite este tipo.

**4. Detección de detalle con señuelo semántico** (DETAIL)
*"¿Cuál de estos aparecía en el texto?"* con una entidad real y tres señuelos del mismo tipo semántico (personas con personas, cifras con cifras del mismo orden de magnitud, lugares con lugares). Un señuelo de tipo distinto lo delata.

**5. Idea principal por centralidad** (MAIN_IDEA)
Se aplica TextRank sobre las frases del segmento (grafo de similitud por solapamiento léxico ponderado por frecuencia inversa). La frase más central es la respuesta; los distractores son frases centrales de **otros** párrafos del mismo texto —plausibles pero no principales— o una frase periférica del mismo párrafo. Es el tipo más frágil de los seis y se marca con menor peso en la puntuación. Desde el 23-10-2026 entra en el conjunto siempre que se genera (G928, §3.2): hasta entonces los demás tipos lo tapaban y no salió nunca.

**6. Pregunta trampa** (control)
Una pregunta cuya respuesta correcta es *"esto no aparecía en el texto"*, con tres afirmaciones plausibles inventadas a partir del vocabulario del texto. No mide comprensión: **mide si el usuario está adivinando**. Si acierta las de contenido pero falla sistemáticamente la trampa, está reconociendo vocabulario, no entendiendo. Se registra aparte y no cuenta en el porcentaje de comprensión, pero sí aparece como aviso en el resumen.

### 3.2 Lo que NO se intenta generar sin IA

Inferencia genuina y relación causal no explícita. Un generador heurístico que intenta preguntas de inferencia produce preguntas o triviales o sin respuesta correcta. Es preferible no tener el tipo a tenerlo mal: cuando el generador local no puede cubrir la distribución pedida, **rellena con los tipos que sí domina y lo declara** en el resumen (*"sin preguntas de inferencia: generación local"*). Cómo rellena (G928, 23-10-2026): primero lo que el reparto pide de cada tipo —antes se tomaban los seis primeros en orden de robustez, y la idea principal, la última de la lista por frágil, no entraba nunca—, y lo que la inferencia deja libre se reparte **de uno en uno** entre el orden, el detalle y lo literal, para que el conjunto no sea cuatro veces la misma pregunta. Sobre el corpus sale, en casi todos los textos, dos frases alteradas, un orden, dos huecos y la idea principal, más la trampa; el orden en que se presentan sigue siendo el de robustez, con la idea principal al final, donde sus cuatro frases enteras no delatan ningún hueco.

### 3.3 Puerta de calidad

Todo ítem generado pasa por `QuestionQualityGate` antes de mostrarse:

```kotlin
object QuestionQualityGate {
    fun accept(q: Question, text: String): Boolean {
        if (q.options.distinct().size != q.options.size) return false          // duplicados
        val lens = q.options.map { it.length }
        if (lens[q.correctIndex] > lens.filterIndexed { i, _ -> i != q.correctIndex }
                .max() * 1.6) return false                                      // la correcta destaca
        if (q.stem.length < 15) return false
        if (q.options.any { it.length < 2 }) return false
        if (stemContainsAnswerVerbatim(q)) return false                         // se responde sola
        return true
    }
}
```

Si tras el filtro no quedan ítems suficientes, el bloque se marca **"comprensión no medida"** en lugar de mostrar preguntas malas. Una sesión sin medida es honesta; una sesión con medida falsa envenena el modelo adaptativo durante semanas.

---

## 4. Generador C — El modelo de tu PC, para las preguntas del libro (calidad B, opcional; fase 9)

**Lo que este apartado decía hasta la fase 9, y ya no vale.** Un LLM de un proveedor externo, con la clave de API del usuario cifrada con una clave AES no exportable del Keystore; que entraba en el resolutor como tercera opción para entrenar con texto propio; y una **función de promoción** que subía a calidad A un conjunto revisado a mano, «el camino práctico para ampliar el corpus». Al abrir la fase 9 (30-09-2026) el usuario la redujo a una sola función —leer un libro de corrido y, al terminarlo, responder preguntas sobre él (doc. 08 §8)— y de aquí salieron **la clave, el proveedor de pago y la promoción**. Lo que queda es otra cosa: **un modelo local que corre en el PC del usuario con Ollama**, en su propia red (doc. 10 §145–§148, cada una con su línea ✅). Lo que sí se conserva del diseño anterior: apagado por defecto, aislado en el único módulo con red, el aviso antes de enviar nada, el segmento y no el documento, la salida forzada a JSON con esquema y la misma puerta de calidad que el local.

### 4.1 Qué es y qué no es

- **Qué hace.** Sobre lo que se ha leído de un texto propio escribe, por **trozo**, un resumen y una o dos preguntas de opción múltiple; por **capítulo**, lo mismo desde los resúmenes de sus trozos; y por el **libro**, desde los de sus capítulos. Con esas preguntas se hace el **cuestionario del libro** (§4.8; la pantalla, doc. 07 §8.5).
- **Apagado de fábrica** (doc. 10 §145c). Se enciende en Ajustes, en «Avanzado / experimental», con la dirección del PC, el modelo y el aviso de doc. 10 §147b (doc. 07 §9). La dirección de fábrica está **vacía**: `10.0.2.2` solo sirve en el emulador, y la IP del PC de cada cual la app no la sabe.
- **No es un `QuestionGenerator` ni entra en el `QuestionResolver`** (§1; doc. 10 §145). Su puerto es `BookQuestionModel`, en `:qgen:api` —así `:qgen:remote` depende solo del contrato, como `:qgen:local`—; lo implementa `OllamaBookQuestionModel` en `:qgen:remote`, y lo orquesta la cola de `:domain`. Las preguntas **inmediatas** de cada trozo siguen siendo las del heurístico local (§3), y por lo mismo ninguna sonda de retención reenvía un trozo al PC.
- **No es una medida.** Sus conjuntos son de **calidad B**, con el generador `REMOTE_LLM`, sin variante y con la marca del libro en su versión (§4.4). La regla de oro los deja fuera de toda medida comparable, porque `findUnused` solo sirve calidad A (regla 8); la caché, fuera de las inmediatas y del adaptativo (§1); y las respuestas del cuestionario del libro no van a `answer` ni a ninguna sesión, sino a sus propias tablas, `book_quiz` y `book_quiz_item` (doc. 03 §2.11), así que ninguna media, serie, racha ni ajuste puede contarlas aunque alguien se olvide de filtrar. **No se promueven nunca** a calidad A.
- **Solo textos propios** (`SummaryPlanner.isEligible`): no los del corpus, que ya tienen preguntas revisadas por una persona; no los reservados para la línea base o la transferencia, que tienen que llegar vírgenes a su medida (§2.2); y no los quitados de la biblioteca.

### 4.2 La red: el único módulo que declara `INTERNET`

- **`:qgen:remote` es el módulo 43** (doc. 02 §3) y el único que declara el permiso `INTERNET` y `android:usesCleartextTraffic`; `:app` depende de él. **La regla 7 tiene guarda automática desde la fase 9**: `NetworkPermissionOriginTest`, en `:app`, lee el **informe** del fusionado del manifiesto —el manifiesto dice qué hay; solo el informe dice quién lo trajo— y exige que los dos lleguen **solo** de `:qgen:remote`; y una guarda de fuentes comprueba que ningún `src/main` fuera de ese módulo abra una conexión con la biblioteca estándar o con las bibliotecas de red más probables. Está probada en negativo con informes y fuentes de mentira, y dice lo que no cubre: a qué host se conecta el módulo, y un cliente de red con otros nombres.
- **`http` solo hacia la red local.** Un `network_security_config` no expresa rangos de direcciones, así que el texto en claro queda permitido en toda la app y la barrera es `RemoteEndpoint` (`:core:model`), que **no resuelve ningún nombre**: con `https`, cualquier host; con `http`, solo literales IPv4 de 10/8, 172.16/12, 192.168/16 y 127/8 escritos en su forma normal, `::1`, `localhost`, `10.0.2.2` y los nombres `*.local`. Un nombre que un DNS público resuelve a una IP privada (`10.0.0.1.nip.io`) **no** es local: comprobar y conectar serían dos consultas, y la segunda podría contestar otra cosa. Los nombres con tildes no se entienden, porque no hay IDN: se escribe la IP o un nombre ASCII. Queda un riesgo aceptado: un `*.local` lo contesta por mDNS cualquiera de la red. La regla la aplican `coherent()`, Ajustes, `RemoteModelAccess` antes de cada pasada de la cola y el transporte **antes de cada conexión**, que no se fía de quien llama.
- **El transporte** es `HttpURLConnection`, sin biblioteca de red nueva. Con `http` abre **sin proxy** (`Proxy.NO_PROXY`): con una Wi-Fi con proxy el socket iría al proxy con el trozo dentro, en claro, y la comprobación del host no lo vería. **No sigue redirecciones**: un 3xx podría llevar el trozo a un host sin comprobar. Conectar tiene 3 s; leer, 180 s por resumen, 60 s por verificación y 5 s en «Probar conexión». Al cancelar la corrutina cierra la conexión, y no registra nada: ni lo que envía, que es el texto de un trozo, ni lo que recibe.

### 4.3 Qué se envía, y cuándo

**Nunca el libro entero** (doc. 10 §148b): el contexto de un modelo local es pequeño, y cada trozo se envía una vez.

| Unidad | Qué recibe el modelo | Qué devuelve |
|---|---|---|
| Trozo | Su cuerpo **sin `trim`** y los resúmenes ya hechos de hasta **3** 🟦 trozos anteriores **de su mismo capítulo**, del más antiguo al más reciente | Un resumen de 80 palabras como mucho y una o dos preguntas, **con cita** |
| Capítulo | Los resúmenes de sus trozos, nunca su texto | Un resumen de 150 palabras y una o dos preguntas sobre el capítulo en su conjunto |
| Libro | Los resúmenes de sus capítulos, o de sus trozos si no hay nivel de capítulo | Un resumen de 200 palabras y una o dos preguntas sobre el libro en su conjunto |

- **Los niveles.** El de capítulo existe con **dos capítulos o más**: con uno, capítulo y libro serían el mismo texto y las preguntas saldrían repetidas. El de libro, con **dos unidades o más**. Un texto sin títulos se resume como libro directamente desde sus trozos, y uno de un solo trozo solo tiene preguntas de trozo.
- **Qué se encola** (`EnqueueBookSummaries` con `SummaryPlanner`): los trozos **leídos** —completos o terminados por una continuación (doc. 05 §5.3)—, da igual que se leyeran sueltos, de corrido, en el programa o en un paso de una sesión con plan. Un capítulo, cuando **todos** sus trozos tienen su resumen cerrado —hecho o fallido— y al menos uno hecho; el libro, igual con sus unidades. Es la regla literal del encargo, «todos sus trozos leídos y resumidos», con su consecuencia decidida al abrir la fase: **un trozo que nunca se leyó entero bloquea su capítulo**, y con él el libro; lo leído se puede preguntar igual, y la ficha y el cuestionario dicen qué falta. Un capítulo en el que fallaron **todos** sus trozos no tiene con qué resumirse y no se encola nunca, y entonces el libro tampoco.
- **Desde cuándo.** Solo lo que se lee con la función encendida y confirmada. Al confirmar el aviso se guarda el instante (`remoteLlmAcceptedAt`, doc. 03 §3), y la cola envía los libros **leídos desde entonces**, con su **relleno**: de un libro que se sigue leyendo van también los trozos que ya estaban leídos, sin los que su primer capítulo no se completaría nunca. Un libro leído antes de encender la función y no tocado después **no se envía**, y en esta fase no hay botón para enviarlo. El aviso de Ajustes dice lo del relleno con esas palabras (doc. 07 §9). Cambiar de dirección con la función encendida no cambia el instante; apagarla lo borra.
- **Las filas retenidas** (`SummaryConsent.sendable`). Encolar no es la única puerta: **cada fila se vuelve a comprobar justo antes de pedirla**, porque apagar la función deja las filas donde estaban y una restauración puede traer filas PENDING de otro móvil. Una fila encolada **antes** del instante confirmado solo sale si su libro se ha leído desde ese instante (la última lectura que empezó, `TextReadingSummary.lastReadAt`; los dos bordes con igualdad cuentan como «desde»); sin instante guardado no se filtra nada. Las retenidas **no se tocan**: ni intento, ni `lastError`, ni cuentan como error del servidor, y si solo quedan ellas la pasada para como si la cola estuviera vacía. Sin esto, volver a encender la función soltaría al PC lo leído antes, que es justo lo que el aviso promete no hacer. Y no esperan al PC, sino a que se vuelva a leer el libro: la ficha y el cuestionario las cuentan aparte (§4.8) y no entre lo que espera. Límite conocido: unas sesiones restauradas de otro móvil cuya última lectura es posterior al instante confirmado en este **sueltan** sus filas, porque el libro cuenta entonces como leído desde entonces.
- **Quién encola.** El lector no sabe que existe una cola. Encola la **puerta de la cola** (`SummaryQueueGate`, en `:data:sessions`) **al arrancar la app y cada vez que se suelta la presentación**: primero lo leído desde el instante confirmado, después los capítulos y el libro que ya se pueden resumir —sin rellenar trozos de libros no tocados— y después despierta el trabajo. Así quedan cubiertos también los pasos de las sesiones con plan y un proceso que murió antes de encolar. Sin instante confirmado —unos ajustes guardados por una versión que no lo tenía— no se envía nada hacia atrás. Con la función encendida y sin poder enviar —sin dirección, con una `http` fuera de la red local o con el aviso sin confirmar— la puerta **no encola ni envía nada**; lo leído mientras tanto lo encuentra la puerta al confirmar el servidor, porque confirmarlo no mueve el instante. Apagada, saca el trabajo de WorkManager, y las filas se quedan como están —quedarse en la cola está bien; lo que no vuelve a salir solo es lo encolado antes de la última confirmación, que queda **retenido** hasta que se vuelva a leer el libro (arriba)—. Un fallo de una pasada de la puerta no la mata: se anota su tipo y la puerta sigue mirando.
- **Nunca mientras se presenta** (regla 4). La cola no empieza ninguna llamada con la **puerta de la presentación** ocupada; si alguien empieza a presentar durante una, **la cancela** —la conexión se cierra, la fila no se toca y no gasta intento—, y vuelve a mirar la puerta antes de guardar una respuesta, porque guardarla también es trabajo. La puerta (`PresentationGate`, en `:domain`) la sostienen las pantallas que presentan desde `PresentationWindowEffects`, que ya llevaban todas las que miden un tiempo —el lector con su calibración y el resumen de la tanda, el modo 1, los ejercicios y el calentamiento—, así que ninguna puede olvidarse de tomarla y ningún ViewModel toma cerrojos. El cuestionario inmediato no presenta y no la toma. Es más estricto que «mientras se presentan palabras»: entre dos trozos de corrido tampoco se llama, y la cola corre al salir del lector.
- **WorkManager**: un solo trabajo global, `lectio-book-questions`, porque un PC con una GPU atiende las peticiones en serie; la red conectada como única restricción; reintentos con backoff exponencial desde 30 s; y pasadas de **6 minutos** 🟦 como mucho, por debajo del límite de WorkManager, que encadenan la siguiente si queda cola.

### 4.4 Cómo se pide, y qué se guarda

- **La API propia de Ollama**, no la compatible con OpenAI (doc. 10 §146d): `POST /api/chat` sin streaming, con `think = false`, que apaga el razonamiento de los modelos que lo tienen, y con **un esquema JSON en `format`**, que Ollama impone con una gramática y que pide **Ollama 0.5 o posterior**. Contexto de 4096 tokens, 1024 de salida (32 en la verificación), temperatura 0,3 (0 en la verificación), semilla y el modelo cargado 10 minutos entre llamadas. «Probar conexión» pide solo `/api/version` y `/api/tags` y **no envía texto**, así que no pasa por el aviso.
- **El modelo de partida es `qwen3.5:9b`**, elegido con una prueba contra un Ollama de verdad el 30-09-2026 sobre tres textos del corpus: cumplió el esquema en todas las llamadas, copió letra por letra once citas de doce y marcó bien las seis claves, a unos 10 s por trozo en una RTX 3070, mientras que `gemma4` marcó mal la respuesta correcta en tres de sus seis preguntas. De esa prueba salen la segunda llamada que comprueba cada clave (§4.7) y la forma de los distractores.
- **Los prompts** (`Prompts`, versión `ollama-p1`): una plantilla por nivel, **en español**, que pide escribir en el idioma del texto —en un texto en inglés, «escribe en inglés»; en cualquier otro, «en el idioma del texto»—. Piden tres tipos, `IDEA_PRINCIPAL`, `INFERENCIA` y `CAUSA`; un enunciado que se entienda sin las opciones y no contenga la respuesta; cuatro opciones de longitud y estilo parecidos, las tres falsas **según el texto** y no solo peores, «errores que cometería quien leyó por encima», nunca absurdas; nada que se sepa por cultura general; y prohíben fechas, cifras, cantidades y nombres propios sueltos, el sí o no y «todas» o «ninguna de las anteriores». En un trozo, cada pregunta trae una **cita** copiada letra por letra, de 20 a 200 caracteres, con «...» si hacen falta dos pasajes. Cambiar una palabra de una plantilla cambia lo que el modelo escribe: va con otra versión, que se guarda en cada conjunto y en cada fila de la cola **que termina `DONE`**. Una fila que falla no guarda ni la versión ni el modelo —los dos son nulos hasta `DONE`, doc. 03 §2.11—, así que no dice con qué plantilla ni con qué modelo falló. El texto del lector se pega tal cual detrás de las partes fijas, sin pasar por `trimMargin`.
- **El presupuesto de contexto**: 4096 − 1024 de salida − 128 de margen = **2944 tokens de entrada**, estimados a **2,8 caracteres por token** 🟦, a la baja, porque el móvil no tiene el tokenizador del modelo y **Ollama no avisa** cuando algo no cabe: recorta la entrada por el principio y contesta sobre otro texto. Si un trozo no cabe, se quitan sus resúmenes anteriores de uno en uno, el más antiguo primero, y el prompt lo dice en vez de afirmar que el trozo abre el capítulo; si ni así cabe, **no cabrá nunca** —pasa a partir de unas mil palabras de prosa, y Ajustes deja trozos de hasta 4.000— y la fila falla a la primera. Un capítulo o un libro cuyas partes no caben se **condensa por lotes**: llamadas intermedias, sin preguntas, que juntan resúmenes consecutivos en uno de 120 palabras, tres rondas como mucho. Lo que se le escape a la estimación lo caza la respuesta: una entrada que llenó el contexto o una salida cortada no sirven.
- **Las semillas** no necesitan columna: FNV-1a sobre el hash del segmento, el nivel, los intentos gastados y la posición de la pregunta, así que se reconstruyen desde la fila. El intento entra para que un reintento no repita la salida mala que lo provocó (CLAUDE.md: nada de aleatoriedad sin semilla).
- **Lo que se guarda.** Un resumen y su estado por unidad en `text_summary` (doc. 03 §2.11), que es a la vez la cola y el resultado; y las preguntas, en `question_set` y `question`, con `generatorVersion` = `ollama-p1/<modelo>@<texto>+book-<nivel>` (`BookQuestionMarks`). La marca `+book-` separa los niveles —en un texto de un solo trozo el hash del trozo, el del capítulo y el del libro pueden coincidir, y el identificador de un conjunto sale del hash y de la versión—, **separa los textos** —dos textos con un trozo idéntico compartirían conjunto, y uno perdería sus preguntas— y es la que reconoce la caché para dejarlos fuera (§1). Cambiar la forma dejaría huérfanos los conjuntos ya escritos. El `segmentId` del conjunto es el del trozo o el del capítulo, y nulo en el libro, cuyo hash es el del texto entero (`text.contentHash`).

### 4.5 La criba de cada pregunta

Cada pregunta pasa, en este orden, y la que cae se cuenta por su motivo en la respuesta del adaptador (`ModelDigest.discarded`). Ese recuento **solo se guarda cuando no sobrevive ninguna**, en el `lastError` de la fila (abajo); con una que quede, los descartes de la unidad se pierden:

1. **un tipo** de los tres (`UNKNOWN_TYPE`);
2. **la forma**: cuatro opciones y la correcta entre 0 y 3 (`MALFORMED`);
3. **las opciones sin la marca de su posición**: la «a) » o el «1) » que el modelo pone a veces delante aunque se le pida que no, quitada solo si es la de su posición;
4. **el filtro de trivialidades** (`TriviaFilter`), lo que el prompt prohíbe y un modelo pequeño escribe igual, que la puerta de calidad no ve porque mira la forma de las opciones y no lo que dicen: dos opciones o más con cifras (`NUMERIC_OPTIONS`), tres o más que parecen nombres propios sueltos (`NAME_OPTIONS`), una de sí o no (`YES_NO`) y «todas» o «ninguna de las anteriores» (`ALL_OR_NONE`). Son heurísticas 🟦 sin medir sobre preguntas de verdad: una opción de una sola palabra con mayúscula cuenta como nombre, y cualquier cifra cuenta;
5. **un enunciado no repetido** en la misma respuesta (`DUPLICATE_STEM`);
6. **la evidencia**, en un trozo (§4.6): la idea principal **no la lleva nunca** (§2.2), y una inferencia o una causa cuya cita no aparece en el trozo **se tira** (`QUOTE_NOT_FOUND`): una inferencia que el modelo no sabe anclar en el texto puede ser inventada, y como el cuestionario no es una medida, perder una pregunta cuesta menos que corregir con una evidencia falsa. Las de capítulo y de libro no llevan evidencia: se escribieron con resúmenes;
7. **la puerta de calidad** del §3.3, la del generador local (`DUPLICATE_OPTIONS`, `CORRECT_STANDS_OUT`, `STEM_TOO_SHORT`, `OPTION_TOO_SHORT`, `STEM_CONTAINS_ANSWER`);
8. **la verificación de la clave** (§4.7: `KEY_MISMATCH`, `VERIFY_UNUSABLE`).

Antes de las preguntas, el resumen: vacío o de más del doble de su límite no es un resumen, y la respuesta no sirve. Una unidad **sin ninguna pregunta** se cierra igual, con su resumen —el capítulo lo necesita para el suyo— y con el porqué en la fila: `NO_QUESTIONS: KEY_MISMATCH=1, QUOTE_NOT_FOUND=2`. «No quedó ninguna» y «no quedó ninguna porque todas marcaban mal la clave» no se arreglan igual. Una unidad que deja alguna pregunta se cierra con `lastError` nulo, y lo que tiró no está en ninguna parte: saber cuántas preguntas tiran de verdad `QuoteLocator` y `TriviaFilter` —lo que haría falta para recalibrarlos (doc. 01 §2.16)— pediría guardar los descartes siempre, que es una columna nueva y la v12.

### 4.6 De la cita a la evidencia

La cita que escribe el modelo se convierte en `[sourceCharStart, sourceCharEnd)` sobre **el cuerpo del trozo sin `trim`**, la unidad de todos los generadores (§2.2), que es la que recorta la pantalla que corrige (`QuoteLocator`). Un modelo de 9 B copia bien, pero no letra por letra —cambia las comillas, junta dos espacios, pone mayúscula a la primera palabra o se salta un trozo con «...»—, así que se compara **carácter a carácter con un mapa de índices** sobre una forma plegada que no cambia la longitud salvo en los blancos: rachas de blancos como un espacio, comillas y rayas tipográficas igualadas, minúsculas, y la cita en NFC, porque el cuerpo ya lo está. De la cita se recortan los extremos, y si trae «...» o «…» se parte por ahí. Cada pieza tiene que tener **20 caracteres o más** 🟦 —menos se encuentra por casualidad en cualquier sitio— y aparecer en orden; la evidencia va del principio de la primera al final de la última, y un tramo de **más de 600 caracteres** 🟦 ya no señala un pasaje, sino medio trozo, y no cuenta. **Cada pieza se ancla en su última aparición antes de la siguiente**: un texto repite frases, y el modelo cita el pasaje donde las dos mitades van juntas; anclar la primera en su primera aparición hacía empezar la evidencia en la frase de antes, y si quedaba a más de 600 caracteres se tiraba una pregunta cuya cita estaba, corta y entera, más adelante.

### 4.7 La verificación de la clave

**Una segunda llamada por pregunta** (doc. 10 §146): con temperatura 0, el modelo responde la pregunta que acaba de escribir, sobre la misma fuente —el cuerpo del trozo, o los resúmenes que se enviaron— y con las opciones **barajadas** con `Random(semilla)`. Barajar importa: sin barajar, un modelo que tiende a una posición confirmaría sus propias claves por la posición y no por el texto. Si elige otra opción, o contesta **−1** —«el texto no respalda ninguna o respalda más de una», la respuesta que salió de la prueba del 30-09-2026—, la pregunta no se guarda (`KEY_MISMATCH`). Si la verificación **no se puede hacer** por algo que no es de la fila —el PC, la red, el modelo o el servidor—, no cae la pregunta sino **la unidad entera**, que espera con ese resultado tal cual: **nunca se guarda una pregunta sin comprobar**.

Es comprobar coherencia y no anclaje: la clave que el modelo acaba de marcar la vuelve a elegir el mismo modelo. Lo que ata la pregunta a este trozo, y no al conocimiento del modelo, es la cita (§4.6).

### 4.8 Qué gasta intentos, y el cuestionario del libro

Lo que **no** es culpa de la fila no le gasta ningún intento: con el PC apagado, los trozos **esperan y no caducan**.

| Lo que pasa | La fila | La pasada |
|---|---|---|
| La conexión no se abrió: el PC apagado o fuera de la red, un host que no existe, el plazo de conexión | Espera, sin gastar intento (`UNREACHABLE`) | Para, y WorkManager reintenta con backoff |
| El PC aceptó la conexión y contestó un 5xx, o no terminó en el plazo de lectura | Espera, sin gastar intento (`SERVER_ERROR`) | **Salta ese texto y sigue con los demás**: puede ser cosa de esa unidad. Al acabar, reintento con backoff, y en las pasadas siguientes ese texto va detrás |
| Lo que contesta no es un Ollama que entienda la petición: un 3xx, un 401, 403 o 405, un 404 que no es de modelo, un 2xx que no es una respuesta de chat, el 400 de un Ollama anterior a la 0.5 (`FORMAT_NOT_SUPPORTED`) o el 400 con que Ollama dice que el modelo no sabe hacer lo que se le pide (`MODEL_UNSUPPORTED`) | Espera, sin gastar intento (`SERVER_INCOMPATIBLE`) | Para **sin reintento**: fallaría igual con todas. Vuelve a arrancar con un cambio de Ajustes, al abrir la app o al salir del lector |
| El PC no tiene el modelo | Espera, sin gastar intento (`MODEL_MISSING`) | Para, y reintenta con backoff: un `ollama pull` posterior se nota solo |
| La respuesta no sirve: JSON roto, resumen vacío o demasiado largo, salida cortada, contexto desbordado, otro 400 | Gasta uno (`UNUSABLE`); a los **3** 🟦, FAILED | Sigue |
| La unidad no cabe en el contexto | Gasta uno y queda FAILED a la primera (`TOO_LONG`) | Sigue |
| WorkManager para la pasada por tiempo con la unidad en curso (lo dice desde Android 12) | Gasta uno (`TIMED_OUT`): si no, una unidad que no cabe en su ventana se pediría para siempre | — |
| Falta el texto del trozo en el móvil (una restauración que no lo trae) | Espera, sin intento y sin instante de intento (`CONTENT_MISSING`) | Salta ese texto |
| El trozo ya no existe o no es el que se encoló, o no hay nada que resumir | FAILED sin llamar al PC | Sigue |

**El 400 de `MODEL_UNSUPPORTED`** es del modelo elegido en Ajustes y no de la fila: Ollama comprueba las capacidades del modelo antes de cargarlo y contesta `"<modelo>" does not support chat` a uno que no conversa, como un modelo de embeddings, y puede decirlo igual de `thinking` o de `tools`. Lo que lo arregla es elegir un modelo de conversación, así que no gasta intento y la pasada para sin reintento. **«Probar conexión» no lo ve**, porque solo mira `/api/version` y `/api/tags`, que no cargan el modelo. Se reconoce por la frase «does not support» del `error` de la respuesta; si Ollama la cambia, vuelve a ser un 400 cualquiera (`UNUSABLE`, gasta intento), que es la conducta de antes.

**Una fila FAILED es final en la fase 9**: no hay «reintentar», porque ninguna pantalla lo ofrecería, y sus preguntas no llegan nunca. Un capítulo se resume con los trozos que sí terminaron. Por qué no avanza la cola lo dicen la ficha y el cuestionario del libro, cada motivo con su frase, porque cada uno se arregla en un sitio distinto (doc. 07 §8.5).

**Las filas retenidas no cuentan como algo que espere al PC** (§4.3). La ficha y el cuestionario llevan sus recuentos aparte: una PENDING retenida no entra en los trozos ni en los capítulos por procesar, y para el libro y sus capítulos vale como una unidad que no se cerrará —un capítulo retenido con todos sus trozos hechos no hará llegar el libro, porque nadie le creará otra fila—. Tampoco entra en el primer trozo pendiente con el que se descubre que falta el cuerpo del texto: la pasada no pide una retenida, así que no puede descubrirlo, y contarla como «espera al texto» callaría que lo que espera es una nueva lectura (P1). Lo que sí sigue contándolas es el último intento —«cómo acabó la última vez» es historia verdadera, haya quedado retenida o no—. Con lo retenido dentro, el cuestionario del libro tiene su propio motivo: lo leído antes de confirmar el aviso no se envía hasta volver a leer el libro, y entonces va junto con lo nuevo (doc. 07 §8.5). **Anotado para cuando haya datos:** un libro retenido que no se vuelve a leer deja sus filas PENDING para siempre, y nada ofrece soltarlas.

**El cuestionario del libro** (`BookQuizSelection`, `book_quiz_v1`) pregunta **solo lo leído**, aunque la cola hubiera generado de más: una pregunta de trozo si su trozo está leído, una de capítulo si lo están todos sus trozos, y una del libro solo con el libro terminado. Como defensa en profundidad —la puerta de verdad está en la cola— solo entran idea principal, inferencia y causa, con cuatro opciones distintas y sin trampa. Elige unas **15** 🟦: primero las del libro, **2** 🟦 como mucho; después los capítulos leídos se reparten las plazas por rondas, cada uno con sus preguntas de capítulo —**2** 🟦 como mucho— y detrás las de sus trozos, alternando trozos; cuando quedan menos plazas que capítulos, capítulos repartidos a lo largo del libro, sin azar. Dentro de cada clase van primero las que menos veces entraron en un cuestionario del texto (`timesAskedIn`), y el empate se sortea. Cuenta los cuestionarios **entregados o no**: las preguntas de uno abandonado —o del que quedó sin entregar porque se leyó más— cuentan como preguntadas aunque no se llegaran a enseñar, y pasan detrás de las que no salieron nunca: el orden es por las veces que se **eligió** cada una, no por las que se enseñó. Todo lo que sortea sale de **una semilla que se guarda** en `book_quiz.seed`, con el identificador del algoritmo: con los dos se reproduce lo que se enseñó, y cambiar el orden de los sorteos es otro identificador. Las opciones se barajan con la misma semilla y la correcta se reindexa; lo enseñado **se congela** en `book_quiz_item`, porque los conjuntos se pueden reescribir y lo que se preguntó tiene que seguir siendo lo que se preguntó. Un cuestionario empezado y sin entregar se **retoma con las mismas preguntas** mientras lo leído no cambie —desde la primera y sin nada marcado: lo elegido y el tiempo de antes de salir viven en memoria y se pierden—; si se leyó más, se crea otro y el viejo queda sin entregar, que es un hecho y no un borrador. Las respuestas se escriben al corregir, de una vez, y un doble toque no corrige dos veces.

**No pide la seguridad 1–4**, a propósito, contra doc. 10 §79b: esa escala existe para separar el azar **dentro de una medida**, y aquí no hay medida que filtrar. El resultado va en **recuento**, en total y por capítulo, nunca en porcentaje ni junto a un WPM: con una a tres preguntas por capítulo un porcentaje fingiría una resolución que no hay (G51) y se leería como la comprensión medida (doc. 00 P1). La evidencia de cada pregunta de trozo se recorta del cuerpo de **su** trozo, que queda congelado con ella: aquí no hay sesión de la que sacarlo.

---

## 5. Generador D — LLM en el dispositivo (descartado en la fase 9)

**Decidido: no hay LLM en el dispositivo** (doc. 10 §149c, 30-09-2026). La combinación que lo justificaba —«sin servidor y mejor que el heurístico»— la cubre ahora, para lo único que la fase 9 pide, un modelo local que corre **en el PC** del usuario (§4): sin servidor ajeno, sin cientos de megabytes en el móvil y con un modelo de 9 B en vez de uno pequeño cuantizado. La biblioteca que se había elegido, MediaPipe LLM Inference (`com.google.mediapipe:tasks-genai`), está además en modo de solo mantenimiento, y Google remite a LiteRT-LM. El hueco `onDevice` del resolutor sigue sin proveer (§1), y la sección «Avanzado / experimental» de Ajustes no tiene fila para él: una fila que no cambia nada sería peor que no tenerla (doc. 07 §9).

Lo que se había previsto, para quien vuelva a plantearlo: un modelo pequeño cuantizado a int4 en un módulo de entrega diferida, que se generaría durante la lectura y en segundo plano, con etiqueta **D** y la puerta de calidad con umbrales más estrictos, y evaluado antes en 20 textos reales contra el generador local.

| Aspecto | Lo que se esperaba |
|---|---|
| Tamaño | Cientos de MB. Módulo de entrega diferida (Play Feature Delivery), nunca en la descarga inicial |
| Requisitos | Va justo en gama media; necesita RAM y aceleración disponibles |
| Calidad en español | Irregular con modelos pequeños. Hay que esperar preguntas mal formuladas con cierta frecuencia |
| Latencia | Segundos por conjunto |
| Etiqueta | **D**. Pasa por `QuestionQualityGate` igual que los demás, con umbrales más estrictos |

Generar **durante la lectura**, como preveía, chocaría hoy con la regla 4 tal como la hace cumplir la fase 9: ningún trabajo de un modelo con una presentación en curso (§4.3).

---

## 6. Los seis tipos de pregunta y su puntuación

| Tipo | Qué mide | Peso por defecto | Generadores que lo cubren |
|---|---|---|---|
| `LITERAL` | Información explícita | 1,0 | A, B, C, D |
| `MAIN_IDEA` | Idea central | 1,5 | A, C, D · B con reservas |
| `INFERENCE` | Deducción no explícita | 1,5 | A, C, D |
| `CAUSAL` | Relación causa-efecto | 1,3 | A, C, D · B parcial |
| `DETAIL` | Detalle concreto | 0,8 | A, B, C, D |
| `RETENTION` | Información de antes en el texto | 1,2 | A, C |

```
comprensión = Σ(peso_i · acierto_i) / Σ(peso_i)
```

Y la versión corregida por azar (doc. 04 §7.1) es la que alimenta el modelo adaptativo.

**Las columnas C y D de la tabla son del diseño, no de la app** (fase 9). El C que existe, el modelo del PC, escribe solo idea principal, inferencia y causa, y solo para el cuestionario del libro, que **no puntúa con esta fórmula**: se cuenta en aciertos, sin pesos, y no es una medida (§4.8). El D no existe (§5). Lo que puntúa con estos pesos sigue siendo el A y el B.

**Lo respondido se guarda una sola vez por sesión, conjunto y ventana.** `ScoreAnswers` mira antes si la sesión ya tiene respuestas de ese conjunto con esa `delayBucket`: si las tiene, **no escribe nada** y devuelve la corrección de las que había, recalculada con los mismos pesos congelados y marcada como no guardada por esta llamada, para que quien escribe la comprensión de la sesión no la reescriba. `answer` no tiene clave natural —su fila es un autoincremento—, así que sin esa comprobación un segundo cuestionario sobre la misma sesión —el que se restaura tras la muerte del proceso, o un segundo ViewModel— duplicaría la tanda, contaría dos veces cada ítem y sobrescribiría la comprensión de la sesión con unas preguntas que el lector ya conocía. Mirar y después guardar **no es atómico**: protege de lo que ocurre uno detrás de otro, que es lo que pasa en la app, no de dos escrituras simultáneas; hacerlo atómico pediría una clave natural en `answer` o un método transaccional en el puerto. Lo que la pantalla hace con esa corrección devuelta, en doc. 07 §7.

**El peso mayor para idea principal e inferencia es deliberado.** Responde a "no reducir la comprensión a reconocimiento de palabras": si literal y detalle pesaran igual, un usuario podría mantener un 90 % reconociendo vocabulario a 700 WPM sin haber entendido el argumento. Los pesos son configurables y se guardan por sesión.

---

## 7. Retención

Cuatro ventanas, con generadores distintos según lo que se pueda permitir cada una:

Reparto de variantes decidido en doc. 10 §177d, **en una sesión de entrenamiento**: la inmediata usa la A, las dos diferidas parten la C en dos mitades de 3 ítems, y la B queda para volver a medir ese mismo texto más adelante. Los 7 días se miden solo en textos propios, donde valen preguntas generadas y no hay que gastar variantes curadas.

**En una medida comparable no hay reparto que hacer**: una línea base, una prueba de transferencia o una sesión de experimento son 10–12 ítems, es decir **la A y la B del mismo texto a la vez** (§2.4 y doc. 10 §77d). La prueba inmediata de esa sesión ya gasta las dos variantes que el MVP escribe, así que sus ventanas diferidas esperan a que exista la C, en la fase 7; hasta entonces, en un texto curado la retención diferida no se mide, y la pantalla lo dice.

| Ventana | Cuándo | Cómo | Notificación |
|---|---|---|---|
| Inmediata | Al terminar el bloque | Conjunto principal, variante A | — |
| 10 minutos | Tras otro bloque de la misma sesión (el 9 de la sesión completa, doc. 07 §7.1) | En el MVP, sin C: las 3 guardadas del conjunto de la inmediata del bloque 4 (reparto 3 + 3, abajo). Con la C, sus primeros 3 ítems | — |
| 24 horas | Al día siguiente | Otros 3 ítems de la variante C | WorkManager + notificación |
| 7 días | Una semana después | Solo en textos propios, con preguntas generadas (3–4 ítems) | WorkManager + notificación |

**La de 10 minutos, dentro de la sesión (fase 6).** La sesión completa la mide ya, sin variante C y sin notificación: sus bloques 4 y 5 generan 6 preguntas, enseñan 3 y guardan 3 para el bloque 9 (doc. 10, decisiones de la fase 6). Es el **reparto de la A**, el conjunto que usa la inmediata: la variante curada si el trozo es del corpus, o el conjunto generado (`PrepareStepQuestions`, en `:domain`):

- **Qué se pide.** Seis que puntúan, como mínimo, en cualquier paso de preguntas: los del par y los de una variante del corpus. El generador local no da menos de cuatro (G51), así que pedir los tres que enseña un paso del par sería «sin medir» siempre. Un trozo generado antes pidiendo menos —la caché va por el hash del trozo y no mira cuántos se pidieron— se vuelve a generar si nadie respondió aquel conjunto; uno ya respondido se queda como está (§2.2), y el reparto sigue con los que tenga. Se vuelve a generar **solo con el generador local**, que es el que lo hizo: pasar por la cadena entera enviaría el trozo al remoto cada vez, si lo hubiera. Desde la fase 9 el hueco del remoto en el resolutor está vacío a propósito (§1 y §4), así que hoy daría lo mismo, pero la regla no depende de eso. Si falla, se queda lo guardado, que es mejor que «sin medir».
- **Cómo se parte.** Las inmediatas son las posiciones pares del conjunto ordenado (0, 2, 4) y las guardadas, las impares (1, 3, 5): el generador ordena por tipo, y tomar las tres primeras daría a la inmediata los literales y a la retención la idea principal. La trampa va con las inmediatas. Con cinco ítems, 3 + 2; con cuatro, 3 + 1 y **sin retención**, porque un ítem no mide nada: el paso de retención queda `SKIPPED` con `NOT_ENOUGH_ITEMS`.
- **Cuándo.** Al llegar al bloque 4, no al planificar, y en la misma escritura que guarda sus preguntas se guardan las de la retención (`session_step.questionIds`, doc. 03 §2.5): retomar enseña las mismas. El segundo del par también enseña tres de seis, las pares, para comparar lo mismo con lo mismo; fuera del par y sin retención, una variante curada se enseña entera, porque medio conjunto se perdería.
- **De qué lectura.** Del **primero** del par, el de retraso mayor; como el orden del par alterna por sesión, la retención alterna sola entre RSVP y RSVP + ORP. Si esa lectura no llegó al final, no se pregunta: el bloque 4 y el 9 quedan `SKIPPED` con `SOURCE_NOT_DONE`. Una que llegó al final pero quedó fuera del análisis (timing, extracción, ahorro de batería: doc. 04 §6.6) se pregunta igual: su resultado es el dato, y su exclusión, que ya está en ella, es la que la deja fuera del adaptativo y de las medias (G57).
- **Qué deja.** Su resultado se queda en su propio paso y **no toca la comprensión inmediata** del bloque 4, que es la observación del adaptativo. Sus respuestas cuelgan de la lectura, como las inmediatas, y las distingue `delayBucket = MIN_10`. El retraso es el real, como pide esta sección: `answer.answeredAt` frente al `completedAt` del paso de lectura, no los diez minutos nominales. **`delayBucket` es una etiqueta de plan y no un retraso medido**: dice qué ventana se pidió, y el retraso sale siempre de esa diferencia. Quien analice el olvido con la etiqueta en vez de con la diferencia estará analizando lo que se pidió y no lo que pasó (doc. 03 §5).

**Tres ítems y el suelo de cuatro (G51).** El suelo es de la **medida**, no del paso: lo cumple el conjunto que devuelve el generador (seis pedidos, cuatro como mínimo) y lo tiene que cumplir lo que se usa para decidir o se enseña como porcentaje. Partir ese conjunto en 3 + 3 no cambia el generador ni baja el suelo. La comprensión de cada paso del par y la de la retención se guardan —son el dato, y la comparación entre los dos pasos del par sale de ahí—, pero con menos de cuatro ítems un resultado **no es una medida por sí solo** (`StepQuestionSplit.measuresAlone`): se enseña como recuento («2 de 3»), no como porcentaje, y en el adaptativo el par es una observación de seis ítems (doc. 04 §6.6). Un paso del par que quede solo, porque el otro no se midió, tiene tres ítems: se guarda, y no llega al suelo.

**El plazo nominal de cada ventana tiene un solo dueño: `RetentionWindows`, en `:engine:metrics`** (fase 7). Ahí está el mapa `nominals` —24 h y 7 días, en orden de plazo—, y ahí está también la resta que deshace ese plazo para dar el retraso efectivo de una respuesta, que es lo que obliga a que sea uno solo: si la cita se pone con una duración escrita a mano y el retraso se deriva con otra, las dos pueden divergir sin que nada falle y ninguna de las dos estaría midiendo la ventana que dice. Quien programa (`ScheduleRetention`, `:domain`) lee el plazo de ahí y escribe la cita ya sumada al fin de la lectura; quien encola solo traslada esa cita al sistema. **Ningún otro sitio escribe «24 h» ni «7 días» como duración.**

De eso sale también qué ventanas se encolan: `nominalOf` devuelve `null` en las dos que no son una cita, así que la guarda no es una lista de casos sino la misma pregunta —«¿esta ventana tiene plazo?»—. **`MIN_10` no se encola**: la sirve la propia sesión con el reparto 3 + 3 de arriba, y la inmediata la responde el lector al terminar el bloque. El esbozo que esta sección traía antes hacía las dos cosas mal —los tres plazos a mano y una cita de WorkManager para los diez minutos—, y es el único código de WorkManager que hay escrito en el proyecto, así que se corrige aquí:

```kotlin
// :data:sessions — implementa el puerto `RetentionScheduler` de `:domain`, que es quien fija el
// contrato: idempotente, con el id de la sonda como nombre único del trabajo.
class WorkManagerRetentionScheduler(private val workManager: WorkManager) : RetentionScheduler {
    override suspend fun schedule(probeId: String, bucket: DelayBucket, at: Instant) {
        // El plazo no se escribe aquí. `nominalOf` devuelve null en las ventanas que no son una cita
        // —IMMEDIATE y MIN_10—, así que esta guarda es también la que impide encolar los diez minutos.
        RetentionWindows.nominalOf(bucket) ?: return
        // `at` es la cita absoluta, con el fin de la lectura ya dentro (`retention_probe.scheduledFor`,
        // doc. 03 §2.5). WorkManager pide un retraso: se obtiene restando el reloj, nunca volviendo a
        // sumar el nominal. Una cita que ya venció se encola con retraso cero y se dispara en cuanto
        // pueda, con su retraso real; no se adelanta la hora para que parezca puntual.
        val delay = Duration.between(Instant.now(), at).coerceAtLeast(Duration.ZERO)
        workManager.enqueueUniqueWork(
            "retention-$probeId",  // el id de la sonda: reprogramar la misma deja una sola cita
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<RetentionProbeWorker>()
                .setInitialDelay(delay)
                .setInputData(workDataOf("probeId" to probeId))
                .build(),
        )
    }
}
```

Lo que el esbozo **no** hace, dicho en voz alta: no decide si la sonda existe —eso es de `ScheduleRetention`, que mira el texto, las preguntas y el interruptor de Ajustes—, no notifica —eso es del trabajador— y no vuelve a poner la cola después de restaurar, que es `RescheduleRetention` sobre las filas de `retention_probe` (doc. 03 §5.1).

Detalles que hacen que esto funcione o no:

- **Las variantes paralelas son obligatorias.** Repetir las mismas preguntas a las 24 h mide memoria de la prueba, no del texto. Por eso el corpus lleva tres conjuntos por texto (§2.1), repartidos como dice la tabla.
- **Ventana de gracia.** Una prueba de 24 h respondida a las 40 h se registra con su retraso real y se agrupa aparte. El retraso efectivo se guarda siempre, no el nominal.
- **Sin castigo por saltarla.** Una prueba no respondida queda `completedAt = null` y no cuenta como fallo. Convertir la retención en una racha que hay que mantener es la forma segura de que el usuario responda sin leer.
- La retención a 7 días es la medida más valiosa del sistema y la que menos apps tienen. Es también la más fácil de ignorar: la app la pide una vez y no insiste.

---

## 8. Ejercicios de retentiva independientes del texto

Además de las pruebas ligadas a la lectura, los ejercicios del punto 13 del encargo:

| Ejercicio | Procedimiento | Qué devuelve |
|---|---|---|
| Frase relámpago | Frase durante X ms → se oculta → *"¿qué ocurrió?"* con 4 opciones | Umbral de ms al 80 % |
| Recuerdo de grupo | `perro gato mesa ventana árbol` durante 200 ms → *"¿qué palabras recuerdas?"* | Nº de palabras recordadas |
| Recuento de repeticiones | Serie de palabras → *"¿cuál apareció tres veces?"* | Aciertos y tiempo |
| Párrafo relámpago | Párrafo breve → literal + inferencial + detalle + idea principal | Perfil por tipo |

El último es el puente entre los ejercicios de memoria y la comprensión lectora, y su perfil por tipo de pregunta es informativo por sí solo: un usuario que acierta el detalle y falla la idea principal tiene un problema distinto del que falla el detalle y acierta la idea principal. El dashboard muestra ese perfil como radar de cuatro ejes.

---

## 9. Riesgo principal y cómo se mitiga

**El riesgo:** que la comprensión medida sea tan ruidosa que el sistema adaptativo persiga fantasmas.

Con 6 ítems, la resolución es del 16,7 % por ítem. Una diferencia real del 5 % entre dos velocidades es invisible.

Mitigaciones, en orden de eficacia:

1. **Agregar entre sesiones, no decidir dentro de una.** El modelo psicométrico (doc. 04 §6.2) usa las últimas 40 observaciones, no la última.
2. **Más ítems cuando importa.** Las sesiones de línea base, transferencia y experimento usan 10–12 ítems, no 6.
3. **Ponderar por calidad del generador.** Una observación de calidad C entra en el ajuste con menos peso que una de calidad A.
4. **Descartar sesiones sospechosas.** Tiempo de respuesta muy bajo, trampa fallada, `timingValid = false` o `extractionQualityLow = true` → la observación no entra en el modelo.
5. **Decir la incertidumbre.** El dashboard muestra la velocidad sostenible con banda de confianza. Cuando la banda es de ±90 WPM, el usuario ve que aún no se sabe, en lugar de creer un número falsamente preciso.

Esa última es la mitigación que más se parece a honestidad: **la app prefiere decir "todavía no lo sé" antes que inventarse una cifra bonita**.
