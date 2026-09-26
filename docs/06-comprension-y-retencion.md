# 06 — Comprensión y retención: cuatro generadores de preguntas

> **Esta es la pieza crítica del proyecto.** Todo lo demás —RSVP, ORP, adaptativo, dashboard— depende de una única cosa: que la medida de comprensión sea buena. Si las preguntas son malas, el sistema adaptativo persigue ruido, los experimentos no concluyen nada y la velocidad efectiva es un número inventado. Un cronómetro barato con una regla mala mide mal.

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
- **Fase 5:** ampliar a 30 textos, priorizando los géneros que el usuario más usa.
- **Fase 8:** completar 60 textos, cuando ya se sepa qué géneros importan.

**Qué consume cada medida, y por qué el MVP tiene dos variantes y no una** (doc. 10 §77d, decidido el 20-09-2026). Una sesión de entrenamiento con texto curado gasta **un** conjunto de 6 ítems más su trampa. Una medida comparable —línea base, prueba de transferencia o sesión de experimento— son 10–12 ítems, es decir **dos conjuntos del mismo texto**: gasta la A y la B a la vez. De ahí salen las dos consecuencias que gobiernan el corpus:

- Un texto con el que se ha entrenado **ya no sirve** para una medida comparable, porque le falta un conjunto sin usar. Por eso el fichero puede reservarse (`reservedFor`) y por eso la línea base doble de doc. 10 §84b y §85b se lleva cuatro textos enteros: dos por ronda.
- Con doce textos, el MVP da **doce** medidas comparables posibles, no veinticuatro. Es lo que ya supone la tabla del §2.5.

**Cuántas trampas quedan al juntar dos variantes** (fase 6). Una: la de la **primera**. Dos trampas medirían lo mismo dos veces y darían dos avisos por un solo indicio, que es el argumento con el que `GeneratedQuestionSet` ya prohíbe dos en un conjunto (§3.1, G61); en un cuestionario de doce ítems vale igual. Los ítems se enseñan **variante a variante**, cada uno en el orden de su conjunto, porque el `orderIndex` se repite entre conjuntos distintos y entrelazarlos no tendría un orden definido. El `questionSetId` del paso es el de la primera variante, que es la referencia (doc. 03 §2.4), y `questionCount` queda con los ítems que puntúan de verdad: con el corpus del MVP son **12**, no los «10» de doc. 10 §84b. Lo hace `PrepareStepQuestions` con `CuratedSource.findAllUnused`; el reparto, en §7, y el plan que lo usa, en doc. 07 §6.2.

Las dos ventanas diferidas del §7 —10 minutos y 24 horas— reparten la variante **C**, que la fase 3 no escribe. En los doce textos del MVP la retención diferida se mide con preguntas generadas o no se mide, **y la pantalla lo dice**; la C llega en la fase 7 (doc. 10 §177d).

Se puede usar un LLM como **borrador** para redactar ítems, pero cada uno pasa revisión humana contra los tres filtros antes de entrar en el corpus con etiqueta A. Un ítem generado y no revisado **nunca es calidad A**, aunque lo haya escrito el mejor modelo del mundo: se queda con la etiqueta de quien lo generó (B, C o D, §1).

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

```
"La niebla se forma cuando el aire se ______ de vapor de agua."
  a) satura   b) desprende   c) aleja   d) reduce
```

**2. Verificación de frase alterada** (LITERAL)
Se toma una frase del texto y se generan tres versiones modificadas con una sola operación cada una: invertir una cifra, negar el verbo, cambiar la entidad, invertir un conector causal. El usuario elige la que aparecía tal cual. Es el generador más robusto de todos porque la alteración es controlada y mínima.

**3. Orden de acontecimientos** (CAUSAL)
Se extraen 4 frases con marcadores temporales o causales (`primero`, `después`, `entonces`, `porque`, `así que`) y se pide elegir **cuál de cuatro órdenes es el correcto**: el real y tres permutaciones que intercambian dos frases contiguas. No se pide ordenarlas libremente: así la respuesta cabe en el mismo modelo de opción múltiple que las demás (`options` + `correctIndex`, doc. 03 §2.5), y la corrección por azar sigue siendo 1/4. Ordenar libremente cuatro frases tiene un azar de 1/24, que no encaja en la fórmula. Solo se genera si hay marcadores suficientes; si no, se omite este tipo.

**4. Detección de detalle con señuelo semántico** (DETAIL)
*"¿Cuál de estos aparecía en el texto?"* con una entidad real y tres señuelos del mismo tipo semántico (personas con personas, cifras con cifras del mismo orden de magnitud, lugares con lugares). Un señuelo de tipo distinto lo delata.

**5. Idea principal por centralidad** (MAIN_IDEA)
Se aplica TextRank sobre las frases del segmento (grafo de similitud por solapamiento léxico ponderado por frecuencia inversa). La frase más central es la respuesta; los distractores son frases centrales de **otros** párrafos del mismo texto —plausibles pero no principales— o una frase periférica del mismo párrafo. Es el tipo más frágil de los seis y se marca con menor peso en la puntuación.

**6. Pregunta trampa** (control)
Una pregunta cuya respuesta correcta es *"esto no aparecía en el texto"*, con tres afirmaciones plausibles inventadas a partir del vocabulario del texto. No mide comprensión: **mide si el usuario está adivinando**. Si acierta las de contenido pero falla sistemáticamente la trampa, está reconociendo vocabulario, no entendiendo. Se registra aparte y no cuenta en el porcentaje de comprensión, pero sí aparece como aviso en el resumen.

### 3.2 Lo que NO se intenta generar sin IA

Inferencia genuina y relación causal no explícita. Un generador heurístico que intenta preguntas de inferencia produce preguntas o triviales o sin respuesta correcta. Es preferible no tener el tipo a tenerlo mal: cuando el generador local no puede cubrir la distribución pedida, **rellena con los tipos que sí domina y lo declara** en el resumen (*"sin preguntas de inferencia: generación local"*).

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

## 4. Generador C — LLM remoto con clave del usuario (calidad B, opcional)

Desactivado por defecto. Vive en `:qgen:remote`, **el único módulo que declara el permiso `INTERNET`**.

- La clave se cifra con una clave AES no exportable del Android Keystore y se guarda en DataStore (doc. 02 §1.2). No se usa `EncryptedSharedPreferences`, obsoleta desde 2025.
- Antes de la primera llamada, un diálogo dice sin rodeos: *«El texto que estás leyendo se enviará a [proveedor] para generar preguntas. No lo actives con documentos confidenciales.»* Hay que confirmar explícitamente.
- Se envía el **segmento**, no el documento entero: menos exposición y respuestas mejores.
- Las preguntas se **cachean por el hash del segmento** (`TextSegment.contentHash`): un segmento se envía una sola vez en la vida.
- Salida forzada a JSON con esquema, validada contra el mismo `QuestionQualityGate` que el generador local. Un LLM también escribe distractores absurdos.
- Etiqueta **B**, no A: mejor que lo heurístico, no equivalente a lo revisado a mano. Y aun así, sigue sin usarse en líneas base ni experimentos (§1).
- Función de promoción: el usuario puede revisar un conjunto generado y marcarlo como verificado; entonces pasa a calidad A y se puede usar en medidas comparables. Ese es el camino práctico para ampliar el corpus sin escribirlo todo desde cero.

---

## 5. Generador D — LLM en el dispositivo (calidad D, experimental)

MediaPipe LLM Inference (`com.google.mediapipe:tasks-genai`) con un modelo pequeño cuantizado a int4.

| Aspecto | Realidad |
|---|---|
| Tamaño | Cientos de MB. Módulo de entrega diferida (Play Feature Delivery), nunca en la descarga inicial |
| Requisitos | Va justo en gama media; necesita RAM y aceleración disponibles |
| Calidad en español | Irregular con modelos pequeños. Hay que esperar preguntas mal formuladas con cierta frecuencia |
| Latencia | Segundos por conjunto. Se genera **durante la lectura**, en segundo plano, para que al terminar ya esté listo |
| Etiqueta | **D**. Pasa por `QuestionQualityGate` igual que los demás, con umbrales más estrictos |

Se incluye porque satisface la combinación "sin servidor + mejor que heurístico" que ningún otro generador cubre, y porque el módulo es opcional y aislado: si resulta decepcionante, se retira sin tocar nada más. Antes de invertir tiempo aquí, conviene medir cuánto mejora realmente sobre el generador local en 20 textos reales. Si la mejora es marginal, no vale los megabytes.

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

- **Qué se pide.** Seis que puntúan, como mínimo, en cualquier paso de preguntas: los del par y los de una variante del corpus. El generador local no da menos de cuatro (G51), así que pedir los tres que enseña un paso del par sería «sin medir» siempre. Un trozo generado antes pidiendo menos —la caché va por el hash del trozo y no mira cuántos se pidieron— se vuelve a generar si nadie respondió aquel conjunto; uno ya respondido se queda como está (§2.2), y el reparto sigue con los que tenga. Se vuelve a generar **solo con el generador local**, que es el que lo hizo: pasar por la cadena entera enviaría el trozo al remoto cada vez (§4: una sola vez en la vida). Si falla, se queda lo guardado, que es mejor que «sin medir».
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
