package app.lectio.data.export

/**
 * El `README.md` del paquete de investigación (docs/03 §5).
 *
 * Existe porque **un CSV de cuarenta columnas es inútil dentro de seis meses**, que es lo que dice
 * el documento con esas palabras. Lo que hay aquí no es adorno: son las tres cosas que un análisis
 * hecho más tarde no puede reconstruir —qué significa cada columna, en qué unidad está, y cuáles no
 * se pueden comparar entre sí— más las advertencias que evitan una conclusión falsa.
 *
 * **Este texto no pasa por `ForbiddenClaimsTest`.** El barrido de honestidad recorre los
 * `strings.xml` y el corpus, no el código fuente (`:core:i18n`), así que una afirmación de más aquí
 * no la vería nadie. Queda dicho para que quien lo edite lo sepa: las ocho frases de docs/00 §4
 * valen igual en este fichero.
 */
object VariableDictionary {
    /**
     * Lo que va en `README.md` dentro del `.zip`.
     *
     * Solo la cabecera depende de la exportación concreta; lo demás son secciones fijas, y van
     * aparte para poder leerse y corregirse una a una.
     */
    fun readme(
        exportedAt: String,
        lectioSchemaVersion: Int,
        timingSchemaVersion: Int,
        appVersionCode: Int,
    ): String = listOf(
        header(exportedAt, lectioSchemaVersion, timingSchemaVersion, appVersionCode),
        CONVENTIONS,
        WARNINGS,
        COMPARISONS,
        DEFERRED_DELAY,
        CONTINUOUS_READING,
        EXPERIMENTS,
        BOOK_QUIZ,
        ANSWER_KEY,
        NOT_INCLUDED,
        FILES,
    ).joinToString("\n\n")

    private fun header(
        exportedAt: String,
        lectioSchemaVersion: Int,
        timingSchemaVersion: Int,
        appVersionCode: Int,
    ): String = """
        |# Paquete de investigación de Lectio
        |
        |Exportado el $exportedAt · app $appVersionCode
        |Esquemas: `lectio.db` v$lectioSchemaVersion · `timing.db` v$timingSchemaVersion
        |
        |Estos son los datos de **un solo lector** (N = 1). No hay medias de otras personas con las
        |que comparar, ni las habrá: la app es un instrumento de medida sobre ti.
    """.trimMargin()

    private val CONVENTIONS = """
        |## Convenciones de los ficheros
        |
        |- Separador de campos `,` y separador decimal `.`, no la coma decimal del español. Es lo que
        |  leen `read.csv` y `pandas.read_csv` sin argumentos.
        |- Los instantes van en ISO-8601 con zona UTC (`2026-09-24T18:00:00Z`).
        |- **Una celda vacía es «no hay dato», nunca un cero.** La diferencia importa: una comprensión
        |  vacía significa que esa lectura no tuvo preguntas que puntuaran; un cero significaría que se
        |  respondieron y se fallaron todas. Los dos casos existen.
        |- Los booleanos van como `1` y `0`.
        |- Una tabla sin filas viaja igual, con su cabecera: así se distingue «no hubo ninguno» de
        |  «esta versión no exportaba eso».
    """.trimMargin()

    private val WARNINGS = """
        |## Antes de calcular nada, cuatro avisos
        |
        |### 1. `timing_valid`
        |
        |Una sesión con `timing_valid = 0` presentó las palabras con un desvío mayor del admitido: su
        |WPM nominal no describe lo que se vio en la pantalla. Para cualquier análisis que dependa de
        |la velocidad **de presentación**, filtra por `timing_valid = 1`. Para uno que dependa solo de
        |la comprensión, no hace falta.
        |
        |### 2. `excluded_from_analysis`
        |
        |Marca las sesiones que la app deja fuera de sus propias medias: incompletas, con la extracción
        |del texto mala, con el ahorro de batería activo, **o con el timing fuera de tolerancia**
        |(`timing_valid = 0`). Si las incluyes, no estás replicando lo que la app enseña.
        |
        |### 3. Un WPM sin su comprensión no es un resultado
        |
        |`achieved_wpm` y `nominal_wpm` están en todas las filas, también en las que no midieron
        |comprensión, porque quitarlas sesgaría el fichero. Pero **una velocidad sin comprensión al
        |lado no dice si se entendió lo que se leyó**: usa `comprehension_measured = 1` para quedarte
        |con las que sí lo midieron. `effective_wpm` ya lleva esa cuenta hecha, y por eso está vacío
        |cuando no hay comprensión.
        |
        |### 4. Una serie temporal se corta donde cambió el móvil
        |
        |`discontinuities.csv` trae una fila por cada cambio de dispositivo **registrado**: su
        |`detected_at` es dónde va la línea vertical de un gráfico por tiempo. Lo de antes y lo de
        |después no se midió con la misma pantalla ni con el mismo reloj de fotogramas, así que **no son
        |la misma serie**: un salto de 40 WPM ahí no es progreso. `from_device_models` puede traer
        |varios modelos separados por `${DiscontinuityCsv.MODEL_SEPARATOR}` —una copia de un móvil ya
        |contiene lo que ese móvil trajo del anterior—.
        |
        |**Y un fichero sin filas no dice que no haya habido ningún cambio**, dice que no se registró
        |ninguno. Las dos cosas son indistinguibles: la tabla nació con la versión 9 de `lectio.db`, y
        |un cambio de móvil resuelto con el respaldo del sistema —sin importar un volcado a mano— no
        |deja marca. No se puede concluir «esta serie es continua» de un fichero vacío.
    """.trimMargin()

    private val COMPARISONS = """
        |## Qué comparar y qué no
        |
        |- **Los modos no son intercambiables.** Cada fila lleva su `mode`: la lectura por páginas sin
        |  marcapasos no tiene WPM pedido (`nominal_wpm = 0`), porque nadie le impuso una velocidad; lo
        |  que midió es `achieved_wpm`. Promediar los seis modos juntos no describe ninguno.
        |- **La comprensión viaja en dos escalas.** `comprehension` es la bruta, la que ve el lector;
        |  `comprehension_corrected` descuenta el acierto por azar. La curva se ajusta sobre la
        |  corregida; los umbrales se comparan en la bruta.
        |- **`score_formula_id` dice con qué fórmula se calculó `effective_wpm`.** Si cambia entre
        |  filas, esas velocidades efectivas no son la misma magnitud.
        |- **`text_difficulty` y `text_genre` son los que la sesión congeló**, no los del texto de hoy:
        |  el texto pudo recalcularse después.
        |- **En `drills.csv`, `accuracy` y la tasa de la escalera son números distintos.** `accuracy`
        |  sale de todos los ensayos que cuentan; la escalera la mueven solo algunos
        |  (`drives_staircase` en `drill_trials.csv`), y su tasa es
        |  `staircase_correct_count / staircase_trial_count`. En el campo visual la diferencia es
        |  grande: uno de cada cuatro ensayos va a la izquierda a propósito y se acierta cerca del
        |  azar, así que la pasada ronda el 69 % mientras la escalera va por su 80 %.
        |- **Un `threshold_estimate` censurado no es una medida del lector**, es el extremo del
        |  ejercicio: mira `threshold_censoring` y `censored_at_hard_end` antes de usarlo.
    """.trimMargin()

    private val DEFERRED_DELAY = """
        |## `retention_immediate` está siempre vacía: no la uses
        |
        |La columna existe en `sessions.csv` por historia y **nadie la escribe**. La retención
        |inmediata no vive ahí: es un paso con `delay_bucket = MIN_10` en `steps.csv`, y sus respuestas
        |están en `answers.csv` con el `step_index` de la lectura por la que preguntan. Si la tomas por
        |una medida vacía concluirás que nunca se midió la retención, y no es eso: está en otro sitio.
        |
        |## El retraso de una prueba diferida: la etiqueta no es el dato
        |
        |`delay_bucket` (en `steps.csv`, `answers.csv` y `probes.csv`) es **lo que se pidió**, no lo
        |que pasó. Una prueba «de 24 horas» contestada a las 40 h se registra a las 40 h. El retraso
        |real es `answers.answered_at` menos el `completed_at` del paso de lectura por el que pregunta
        |(`steps.csv`, por `session_id` y el `about_step_index` del paso de preguntas). **Analizar el
        |olvido agrupando por `delay_bucket` es analizar la intención, no la memoria.**
        |
        |Y falta la otra mitad: `probes.csv` trae también las sondas que **nunca se respondieron**
        |(`completed_at` vacío). Sin ellas, una curva de retención se dibuja solo con las citas a las
        |que se acudió, y sale mejor de lo que fue. `notified_at` separa la sonda que avisó y no se
        |contestó de la que nunca llegó a avisar: la primera dice algo del lector, la segunda de la app.
    """.trimMargin()

    private val CONTINUOUS_READING = """
        |## La lectura de corrido: `continued_to_end` y `sitting_id`
        |
        |Las dos columnas están al final de `sessions.csv` y de `steps.csv` desde la versión 11 de
        |`lectio.db`. Leer un libro de corrido deja **una sesión por trozo**, sin preguntas por trozo, y
        |estas dos columnas son las que permiten leer esas filas sin equivocarse.
        |
        |- **`continued_to_end`**: la lectura empezó a mitad de su trozo, continuando otra lectura de
        |  ese mismo trozo, y llegó al final con todas las palabras vistas. **Un trozo está leído si
        |  `completed = 1` o `continued_to_end = 1`**; las dos a la vez no se dan nunca. `completed`
        |  sigue significando «vio el trozo entero en esta sesión», y por eso una continuación no mide
        |  comprensión: preguntaría por palabras leídas otro día. Las filas anteriores a la versión 11
        |  dan `0`, y ese `0` no es un valor por defecto: es la regla de entonces, que no dejaba a
        |  ninguna continuación terminar su trozo.
        |- **`sitting_id`**: la **tanda**, el mismo valor en cada sesión de trozo que **abrió** una misma
        |  lectura de corrido, sin parar entre un trozo y el siguiente. Es el id de la primera sesión que
        |  abrió la tanda. Una sesión que ya estaba abierta al empezarla —la que se retoma con «Retomar» o
        |  dentro de los 30 minutos— conserva el que tenía, vacío o el de otra tanda, aunque se lea
        |  encadenada con las siguientes. Así que vacío es «no la abrió una tanda», no «no se leyó
        |  encadenada». En las filas anteriores a la versión 11 también es un hecho y no un dato que
        |  falte: entonces no se podía leer de corrido.
        |
        |**Contar filas de `sessions.csv` no cuenta sesiones de entrenamiento.** Una tanda de cuarenta
        |trozos son cuarenta filas y una sola sesión, que es como la cuenta la app para el calendario de
        |las pruebas de transferencia. Para contar como ella, cuenta los `sitting_id` distintos y, en
        |las filas sin tanda, cada `session_id`.
        |
        |Las sesiones de una tanda **no miden comprensión** (`comprehension_measured = 0`): de corrido
        |no hay preguntas por trozo. Su `achieved_wpm` es una velocidad sin comprensión, con lo que dice
        |el aviso 3 de arriba.
    """.trimMargin()

    private val EXPERIMENTS = """
        |## Los experimentos y las pruebas de transferencia
        |
        |### La predicción está en cuatro columnas, y por eso el veredicto se puede comprobar aquí
        |
        |`experiments.csv` no trae la predicción redactada: trae `pred_metric`, `pred_direction`,
        |`pred_favored_arm` y `pred_minimum_difference`. Con esas cuatro columnas y las sesiones del
        |experimento —`sessions.csv`, unidas por `experiment_run_id`— se puede decidir si la predicción
        |se cumplió **sin creer a la app**, que es de lo que va un preregistro. La prosa que enseña la
        |pantalla se redacta desde ahí; una predicción escrita en palabras no se podría comparar con
        |ningún número, y guardar las dos serían dos versiones del mismo hecho que pueden discrepar.
        |
        |`pred_minimum_difference` va **sin signo** —la dirección la pone `pred_direction`— y en las
        |unidades de `pred_metric`: con `COMPREHENSION_RAW` es 0..1 y no puntos porcentuales. Con
        |`pred_direction = NO_DIFFERENCE` el brazo favorecido va vacío y la diferencia mínima es lo que
        |hace comprobable la predicción negativa: «no habrá una diferencia de al menos esto **en
        |ninguna dirección**». Sin ella, «sin diferencia» solo se cumpliría con dos números idénticos.
        |
        |`hypothesis` y `conclusion` sí son prosa. Una `conclusion` vacía significa que el lector no la
        |ha escrito, no que el experimento no diera resultado: **la app no declara ganador** y no
        |escribe nunca en esa columna.
        |
        |### `experiments.csv` no trae ningún resultado, y es a propósito
        |
        |Ahí no hay ningún WPM medido ni ninguna comprensión: `target_wpm` es el WPM **pedido** que
        |congeló el preregistro, y `pred_minimum_difference` es una diferencia predicha. Los resultados
        |están en `sessions.csv`, donde cada WPM lleva su comprensión al lado. Lo mismo en
        |`transfers.csv`: el resultado de una prueba es el de **su paso**, en `steps.csv` por
        |`(session_id, step_index)`.
        |
        |`ended_at` vacío es «en curso», no un dato que falte. La app no deja preregistrar uno mientras
        |haya otro en curso, así que lo normal es una fila abierta como mucho; una copia restaurada
        |puede traer otra, y entonces hay dos. Cuéntalas, no las supongas.
        |
        |### `slots.csv`: qué se comprueba con él solo y qué hay que cruzar
        |
        |El reparto de un experimento se comprueba fuera de la app con este fichero, pero sus dos
        |mitades no cuestan lo mismo:
        |
        |- **El contrapeso, con `slots.csv` solo**: `arm` ordenado por `session_index` es la secuencia
        |  ABBA entera, y con `text_assignment_seed` se puede volver a sortear y comparar.
        |- **El emparejamiento por dificultad, cruzando**: aquí no hay ninguna dificultad, y el paquete
        |  no trae la tabla de trozos de texto —`segments.csv` es otra cosa: los tramos de un fragmento
        |  de lectura—. La dificultad de lo que se leyó sale de unir el `session_id` de la plaza con
        |  `sessions.csv` y mirar su `text_difficulty`, que es la que aquella sesión congeló. **Las
        |  plazas todavía sin leer no tienen ninguna dificultad a la que mirar en este paquete.**
        |
        |Un `session_id` vacío es una plaza sin cumplir, y su `segment_id` sigue reservado —ninguna
        |sesión de entrenamiento lo puede gastar— **mientras su experimento siga en curso**, es decir
        |mientras su `ended_at` esté vacío en `experiments.csv`. En un experimento **cerrado**, una
        |plaza sin cumplir no reserva nada: sus textos se sueltan, y el trozo puede haberlo leído
        |después una sesión de entrenamiento. Un `session_id` que **no aparezca** en `sessions.csv`
        |es una plaza cumplida cuya lectura no está en esta base —pasa al restaurar una copia que traía
        |el experimento y no aquella sesión—, no una plaza libre.
        |
        |### `transfers.csv`: un `matched` vacío no es un `0`
        |
        |- **vacío** = no había con qué equiparar: es la primera prueba de ese número y no tiene
        |  anterior. `reference_segment_id`, `difficulty_delta` y `length_ratio` van vacíos también.
        |- **`0`** = los dos trozos no cumplieron las tolerancias de aquel día (±0,05 de dificultad y
        |  ±10 % de longitud). No invalida la prueba: dice que la comparación con la anterior es más
        |  débil, porque cuando ningún texto cumple se usa el más cercano y la fila lo dice.
        |- **`1`** = las cumplieron.
        |
        |`difficulty_delta` y `length_ratio` son los de aquel momento y no se pueden recalcular hoy: la
        |dificultad de un trozo se puede volver a calcular con otra versión de la fórmula.
        |
        |`probe` es **1..4**: 1 RSVP con texto nuevo, 2 texto convencional, 3 género no entrenado, 4
        |texto difícil. Contar filas aquí **no** cuenta las seis pruebas del plan: la 5 y la 6 son
        |ventanas de retención de estas mismas —10 minutos como un paso con `delay_bucket = MIN_10` en
        |`steps.csv`, 24 horas como una sonda en `probes.csv`—.
    """.trimMargin()

    private val BOOK_QUIZ = """
        |## El cuestionario del libro (no es una medida)
        |
        |`book_quizzes.csv` trae un cuestionario por fila y `book_quiz_items.csv` sus preguntas, **tal
        |como se enseñaron**, con su respuesta. Las preguntas las escribió un **modelo de lenguaje en tu
        |PC** a partir de lo que leíste de un texto propio —de cada trozo, de cada capítulo y del libro
        |entero, estas dos últimas sobre resúmenes y no sobre el texto—, con calidad B y sin la revisión
        |humana que pide una medida.
        |
        |- **No entran en ninguna comprensión.** Sus respuestas no están en `answers.csv` y no cambian
        |  ninguna columna de `sessions.csv` ni de `steps.csv`: ninguna media, serie ni velocidad
        |  efectiva las cuenta. No las sumes a las respuestas del cuestionario de siempre.
        |- **En blanco no es lo mismo que sin corregir.** `is_correct` vacío es una pregunta de un
        |  cuestionario que no se entregó (`completed_at` vacío en `book_quizzes.csv`); `selected_index`
        |  vacío con `is_correct = 0` es una pregunta que se dejó en blanco al entregar. Contar las
        |  vacías como falladas sumaría como errores lo que nadie corrigió.
        |- **`correct_index` y `selected_index` están en el orden enseñado**, el de `option_0` a
        |  `option_4` de este fichero, que sale de un sorteo. No los compares con el `correct_index` de
        |  `questions.csv`: `option_order` es la permutación —su posición `i` es el índice, en las opciones
        |  de la pregunta original (`question_id`), de la que se enseñó en la posición `i`—, separada por
        |  `${BookQuizItemCsv.OPTION_ORDER_SEPARATOR}`.
        |- **Lo enseñado manda.** El enunciado y las opciones se copiaron al crear el cuestionario; si
        |  `questions.csv` trae otro texto para ese `question_id`, lo que se preguntó es lo de aquí.
        |- `level` es `CHUNK`, `CHAPTER` o `BOOK`. `chapter_segment_id` vacío es una pregunta del libro
        |  entero o de un texto sin capítulos; con él puesto, un `chapter_label` vacío es un capítulo
        |  sin título, no un dato que falte. Los offsets de la evidencia son sobre el trozo
        |  `evidence_segment_id` y van vacíos en las de capítulo y de libro, y siempre en `MAIN_IDEA`.
        |- La app da el resultado **en recuento** («11 de 15»), nunca en porcentaje: con una a tres
        |  preguntas por capítulo, un porcentaje fingiría una resolución que no hay.
        |
        |Las preguntas originales están también en `questions.csv`, con `generator_id = REMOTE_LLM` y
        |una `generator_version` que contiene `+book-`. Los resúmenes de los que salieron **no** están en
        |este paquete: ver «Lo que este paquete no trae».
    """.trimMargin()

    private val ANSWER_KEY = """
        |## Este paquete lleva las respuestas correctas
        |
        |`questions.csv` incluye `correct_index` y las opciones, porque sin ellos no se puede
        |recalcular ninguna comprensión. Eso tiene una consecuencia: **leer tu propia exportación gasta
        |el corpus.** Con N = 1 no hay otra persona a la que preguntar, así que un ítem que te hayas
        |estudiado ya no mide nada, y la app no tiene forma de saber que lo has visto. Si vas a mirar
        |este fichero, mira antes cuáles son los textos reservados para la línea base.
    """.trimMargin()

    private val NOT_INCLUDED = """
        |## Lo que este paquete no trae
        |
        |Ya no falta ninguna tabla por existir: `experiments.csv`, `slots.csv` y `transfers.csv` eran
        |las tres que no viajaban y viajan desde la fase 8, vacías mientras no haya experimentos. Lo
        |que sigue faltando falta a propósito, y conviene saberlo antes de buscarlo:
        |
        |- **Los textos.** No hay ningún fichero de textos ni de trozos, así que `text_id` y
        |  `segment_id` son identificadores opacos: de aquí no salen ni el título, ni el idioma, ni la
        |  dificultad de un trozo. La dificultad que sí está es la que **cada sesión congeló**
        |  (`text_difficulty`). Los cuerpos no viajan en ninguno de los dos ficheros de la exportación:
        |  viven en el almacenamiento de la app, y un libro de 300 páginas no cabe en una copia diaria.
        |- **El estado del adaptativo, los niveles y el perfil.** La curva, la velocidad sostenible y
        |  la meseta están en `lectio-full.json`, que es el otro fichero de la exportación y el que se
        |  restaura; aquí no, porque la lista de ficheros de este paquete la fija el documento de
        |  diseño. Las observaciones de las que salieron sí están: son las sesiones.
        |- **Los resúmenes del modelo del PC y su cola.** Tampoco son una medida ni un hecho del
        |  entrenamiento: son la salida de un modelo y el estado de una cola de trabajo. Van solo en
        |  `lectio-full.json`, para que restaurar no vuelva a enviar al PC lo que ya resumió. Las
        |  preguntas que dejaron sí están, en `questions.csv`.
    """.trimMargin()

    private val FILES = """
        |## Los ficheros
        |
        || Fichero | Una fila por | Se une con |
        ||---|---|---|
        || `sessions.csv` | sesión | — |
        || `steps.csv` | paso de una sesión con plan | `session_id` |
        || `blocks.csv` | fragmento de lectura | `session_id`, `step_index` |
        || `segments.csv` | tramo de un fragmento (un WPM constante) | `block_id` |
        || `events.csv` | interacción (pausa, retroceso, cambio de velocidad) | `block_id` |
        || `questions.csv` | pregunta | `question_set_id` |
        || `answers.csv` | respuesta | `session_id`, `question_id` |
        || `timing.csv` | muestra de presentación | `block_id`, `segment_index` |
        || `drills.csv` | ejercicio completado | `session_id`, `step_index` |
        || `drill_trials.csv` | ensayo de un ejercicio, marcados incluidos | `drill_result_id` |
        || `fatigue.csv` | informe de fatiga | `session_id` |
        || `probes.csv` | sonda de retención diferida, respondida o no | `origin_session_id` |
        || `discontinuities.csv` | cambio de dispositivo registrado | por fecha, contra cualquier serie |
        || `experiments.csv` | experimento preregistrado | `experiment_run_id`, contra `sessions.csv` |
        || `slots.csv` | plaza del reparto de un experimento | `experiment_run_id`, `session_id` |
        || `transfers.csv` | prueba de transferencia | `session_id`, `step_index` |
        || `book_quizzes.csv` | cuestionario del libro (no es una medida) | `text_id` |
        || `book_quiz_items.csv` | pregunta de un cuestionario del libro | `book_quiz_id`, `question_id` |
    """.trimMargin()
}
