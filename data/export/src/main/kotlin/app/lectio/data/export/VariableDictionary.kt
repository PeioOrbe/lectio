package app.lectio.data.export

import app.lectio.core.model.StrengthDefinitions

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
@Suppress("LargeClass") // es texto: una sección por tema del paquete, y partirla separaría lo que se lee junto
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
        strengthSchemaVersion: Int,
    ): String = listOf(
        header(exportedAt, lectioSchemaVersion, timingSchemaVersion, appVersionCode, strengthSchemaVersion),
        CONVENTIONS,
        WARNINGS,
        COMPARISONS,
        FROZEN_CONFIG,
        DEFERRED_DELAY,
        CONTINUOUS_READING,
        PAGE_READING,
        EXPERIMENTS,
        BOOK_QUIZ,
        ANNOTATIONS,
        STRENGTH,
        ANSWER_KEY,
        NOT_INCLUDED,
        FILES,
    ).joinToString("\n\n")

    private fun header(
        exportedAt: String,
        lectioSchemaVersion: Int,
        timingSchemaVersion: Int,
        appVersionCode: Int,
        strengthSchemaVersion: Int,
    ): String = """
        |# Paquete de investigación de Lectio
        |
        |Exportado el $exportedAt · app $appVersionCode
        |Esquemas: `lectio.db` v$lectioSchemaVersion · `timing.db` v$timingSchemaVersion ·
        |`strength.db` v$strengthSchemaVersion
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
        |del texto mala, con el ahorro de batería activo, **con el timing fuera de tolerancia**
        |(`timing_valid = 0`), **leídas en páginas** (`mode = COMFORT`, siempre: ver «La lectura en
        |páginas» más abajo) **o medidas sobre un trozo que ya habías empezado a leer en páginas**
        |(`read_in_pages_before = 1`, desde la versión 12: ver ese mismo apartado). Si las incluyes, no
        |estás replicando lo que la app enseña.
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
        |  que midió es `achieved_wpm`. Promediar los seis modos juntos no describe ninguno. Y la lectura
        |  a gusto del lector cómodo (`mode = COMFORT`), que tampoco tiene WPM pedido, no es la del modo 1
        |  ni ninguna condición de entrenamiento: ver «La lectura en páginas».
        |- **Y el modo no siempre basta**: dentro de un mismo `mode` hay condiciones distintas, y las
        |  separan las columnas `cfg_*`. La más importante, `cfg_column_count`: ver «La configuración
        |  congelada» más abajo antes de agrupar por `mode`.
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
        |
        |### `reread_in_pages`: la sonda que ya no mide lo que medía
        |
        |La última columna de `probes.csv`, desde la versión 12 de `lectio.db`. Vale `1` si entre el final
        |de la lectura medida y la respuesta de la sonda **leíste ese mismo trozo en páginas**
        |(`mode = COMFORT`). Esa respuesta ya no dice cuánto recordabas de aquella lectura sino de una
        |relectura más reciente, así que la tarjeta de retención de la app deja fuera esas sondas y lo dice
        |(decisión del 16-10-2026). Para replicarla, quédate con `reread_in_pages = 0`.
        |
        |La regla exacta, para comprobarla con `steps.csv` y `blocks.csv`:
        |
        |- **La lectura medida** es el paso del fragmento `origin_block_id` (su `step_index` en `blocks.csv`,
        |  dentro de `origin_session_id`) o, si la sonda no nombra fragmento, el paso 0 de `origin_session_id`.
        |  Si ese fragmento o ese paso no están, da `0`: no se sabe qué se leyó.
        |- **Su final** es `scheduled_for` menos el plazo de su ventana —24 horas en `HOURS_24`, 7 días en
        |  `DAYS_7`—, que es el instante desde el que se puso la cita.
        |- **La relectura** es un paso de `steps.csv` con `mode = COMFORT`, abierto o cerrado, del mismo trozo
        |  (`segment_id`) —o del mismo texto (`text_id`), si la lectura medida no tenía trozo— cuyo
        |  `started_at` es **posterior** a ese final y **anterior** al `completed_at` de la sonda.
        |- **Y tiene que haber dejado palabras leídas antes de la respuesta**: algún fragmento suyo en
        |  `blocks.csv` (su `session_id` y su `step_index`, `mode = COMFORT`) con `words_presented > 0` y un
        |  `ended_at` que no pase del `completed_at` de la sonda. Es lo mismo que cuenta como leído en páginas
        |  en `read_in_pages_before`: un paso en páginas que quedó abierto sin ningún fragmento —la app se
        |  cerró antes de guardar nada— no leyó ninguna palabra, y no la marca.
        |
        |No es un dato que se guarde: se deduce al exportar de esos pasos y fragmentos, que están en este
        |paquete, así que se puede comprobar. Una sonda sin responder da `0`: no hay respuesta que una
        |relectura pudiera tocar.
    """.trimMargin()

    private val FROZEN_CONFIG = """
        |## La configuración congelada: las columnas `cfg_*`
        |
        |Cada sesión y cada paso guardan una copia inmutable de todo lo que influyó en cómo se presentó
        |el texto, y **no cambia aunque se cambien los ajustes después**. De esa copia van al final de
        |`sessions.csv` y de `steps.csv` doce columnas: las que deciden **a qué condición pertenece la
        |fila** y que no se deducen de ninguna otra. El resto de la copia —la letra, el tema, los
        |colores, los márgenes y los parámetros de la temporización natural— está en
        |`lectio-full.json`, el otro fichero de la exportación.
        |
        |**Empieza por esta, que es la que más se puede equivocar:**
        |
        |- **`cfg_column_count`**: cuántas columnas tenía la página. El **texto continuo en dos
        |  columnas** es un ejercicio de entrenamiento y se guarda con `mode = CONVENTIONAL`, el mismo
        |  de la condición de control, porque nunca llegó a tener modo propio. Lo único que los separa
        |  es esta columna: control es `mode = CONVENTIONAL` **y** `cfg_column_count = 1`. La app los
        |  trata aparte —no promedia los dos juntos ni alimenta la curva con el segundo—, así que una
        |  media del modo 1 calculada aquí sin filtrar **no es la que enseña la app**, y mezcla dos
        |  condiciones. Los demás modos congelan el `column_count` de los ajustes y no maquetan
        |  columnas: ahí la columna no dice nada.
        |
        |El resto, por lo que separan:
        |
        |- **`cfg_continuous_scroll`**: `1` si el texto corrió en desplazamiento continuo, sin páginas, y
        |  `0` si no. Solo puede ser `1` en una fila `mode = COMFORT`, la lectura en páginas, cuando se eligió
        |  desplazar en vez de pasar página; el RSVP y la página de los modos 1 y 5 dan `0`, que es lo que
        |  hacen. Va **vacía** en las filas anteriores a la versión 13 de `lectio.db`, que no lo registraban:
        |  es «no se sabe», no un `0`. Las de `COMFORT` de entonces pasaban página, porque no había otra
        |  forma, pero eso es deducirlo, y aquí no se deduce.
        |- **`cfg_timing_mode`**: `NATURAL` (cada palabra dura según su longitud y su puntuación) o
        |  `CONSTANT` (todas lo mismo), que es una condición de control. Dos filas del mismo modo al
        |  mismo `nominal_wpm` con distinto valor aquí no presentaron lo mismo.
        |- **`cfg_words_per_fixation`**: el tamaño del grupo. `mode = CHUNKED` dice que hubo grupos, no
        |  de cuántas palabras, y la diferencia entre 2 y 3 es la dosis del experimento D.
        |- **`cfg_fixations_per_line`**: las zonas por renglón del modo 5 (3 → 2 → 1). Es su palanca de
        |  nivel, y el modo tampoco la dice.
        |- **`cfg_guide_level`**: cuánta ayuda visual, de `0` (nada) a `3` (zona con fondo, punto de
        |  fijación y resto atenuado). En la sesión completa, el paso del nivel y el de las fijaciones
        |  son el mismo modo con distinta guía.
        |- **`cfg_orp_strategy_id`** (`GEOMETRIC`, `LEFT_OF_CENTER`, `PROPORTIONAL`, `CUSTOM` o `AB`) y
        |  **`cfg_orp_proportion`**, la *p* de la proporcional. `mode = RSVP_ORP` dice que el ancla
        |  estaba puesta, no dónde. `cfg_orp_proportion` va **vacía** cuando la estrategia no es la
        |  proporcional: no hay proporción que mirar, no es una proporción de cero.
        |- **`cfg_chunk_timing_id`** y **`cfg_chunk_fixed_cost_millis`**: cómo se calculó la duración de
        |  un grupo —`FIXED_PLUS_LINEAR`, un coste fijo de tantos milisegundos más uno por carácter, o
        |  `PROPORTIONAL`— y cuánto valía ese coste fijo. Son dos modelos distintos de lo mismo y sus
        |  duraciones no se comparan entre sí. Van aquí, y no en el volcado como el resto de los
        |  parámetros, porque **el reparto del tiempo de un bloque agrupado no está guardado en ninguna
        |  tabla: se recalcula desde estas dos, el texto y el WPM**. De ese recálculo sale la
        |  precondición del experimento D —si el bloque cupo exacto al WPM pedido—, y sin ellas no se
        |  puede repetir fuera de la app.
        |- **`cfg_questions_per_block`** y **`cfg_option_count`**: cuántos ítems puntuaban y con cuántas
        |  opciones cada uno. No son condiciones de presentación sino **de la medida**: `cfg_option_count`
        |  es la *k* de la corrección por azar, y sin ella `comprehension_corrected` no se puede volver a
        |  calcular a partir de `comprehension`.
        |
        |En el paso 0 de una sesión de un solo texto las doce son espejo de las de la sesión, como el
        |resto de ese paso. Y en las filas de una sesión con plan **pueden cambiar de un paso al
        |siguiente**: es justo para lo que está `steps.csv`.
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
        |  falte: entonces no se podía leer de corrido. Las filas `COMFORT` también lo llevan, y allí es
        |  la tanda del lector cómodo: ver «La lectura en páginas».
        |
        |**Contar filas de `sessions.csv` no cuenta sesiones de entrenamiento.** Una tanda de cuarenta
        |trozos son cuarenta filas y una sola sesión, que es como la cuenta la app para el calendario de
        |las pruebas de transferencia. Para contar como ella:
        |
        |1. Quédate con las filas de entrenamiento: cerradas (`ended_at` no vacío), con `planned_by`
        |   `FREE` o `LEVEL_PROGRAM` —ni la línea base, ni los experimentos, ni las pruebas de
        |   transferencia— y con `mode` distinto de `COMFORT`. Leer en páginas no es entrenar, aunque esas
        |   filas sean `FREE`.
        |2. Entre ellas, cuenta los `sitting_id` distintos y, en las filas sin tanda, cada `session_id`.
        |
        |Sin el filtro del modo, cada tanda del lector cómodo —que también lleva `sitting_id`— contaría
        |como una sesión de entrenamiento más.
        |
        |Las sesiones de una tanda **no miden comprensión** (`comprehension_measured = 0`): de corrido
        |no hay preguntas por trozo. Su `achieved_wpm` es una velocidad sin comprensión, con lo que dice
        |el aviso 3 de arriba.
    """.trimMargin()

    private val PAGE_READING = """
        |## La lectura en páginas: `mode = COMFORT`
        |
        |Desde la versión 12 de `lectio.db` hay un modo más, `COMFORT`: la lectura de un texto propio en
        |páginas, a gusto y fuera del entrenamiento. Sus filas de `sessions.csv` y `steps.csv` **no son una
        |medida**, y esto es lo que significan sus columnas:
        |
        |- **`excluded_from_analysis` es siempre `1`.** Es la quinta causa de exclusión, y no depende de
        |  cómo fue la lectura sino de qué es: una fila `COMFORT` completa y con el timing válido sigue
        |  fuera. Filtrando por `excluded_from_analysis = 0`, como pide el aviso 2, no queda ninguna.
        |- **`nominal_wpm` es `0`**: no hay velocidad pedida. **`comprehension` va vacía**
        |  (`comprehension_measured = 0`): estas filas no tienen preguntas.
        |- **Su `achieved_wpm` no es una velocidad medida en ninguna condición**: no tuvo velocidad pedida ni
        |  comprensión al lado (el aviso 3). No la compares con la de los modos de entrenamiento.
        |- **Sus `cfg_*` no describen ninguna presentación palabra a palabra**: su configuración congelada
        |  es la de una página sin temporización, ni ancla, ni grupos (`cfg_column_count = 1`,
        |  `cfg_words_per_fixation = 1`, `cfg_guide_level = 0`), y el resto de esas columnas es lo que había
        |  en los ajustes del entrenamiento, que la página no usa. La única que sí es de la página es
        |  `cfg_continuous_scroll`: `1` si se desplazó el texto en vez de pasar página (desde la versión 13).
        |  La apariencia que congeló cada fila —letra, tamaño, interlineado, márgenes, justificado, guiones y
        |  animación del paso de página— está en `lectio-full.json`.
        |
        |### Qué es cada fila y qué cuenta en ella
        |
        |- **Una fila es un tramo seguido de un solo trozo.** La sesión se abre al pasar la primera página
        |  que cuenta, no al abrir el libro, así que su `started_at` es el instante en que se pasó esa
        |  página. Se cierra al llegar al final del trozo —con `completed = 1` si empezó en su primera
        |  palabra, con `continued_to_end = 1` si empezó más adelante— o, sin completar, cuando la lectura
        |  deja de ir seguida: al saltar una página, al ir a otro sitio del libro o volver atrás a un trozo
        |  anterior, al cambiar la presentación, al entrenar desde ahí o al salir. Un trozo leído en páginas
        |  puede dejar varias filas, y una fila que pasa más de 30 minutos abierta sin guardar nada se cierra
        |  sin completar, como cualquier sesión.
        |- **`sitting_id` es la tanda del lector cómodo**: el mismo valor en todas las filas que abrió una misma
        |  apertura del libro en páginas, que es el id de la primera de ellas. Estas tandas no son
        |  entrenamiento: ver el recuento de «La lectura de corrido».
        |- **Qué palabras cuentan.** Una página cuenta como leída si estuvo a la vista al menos lo que se tarda
        |  en leer sus palabras —al abrir el libro a mitad de página, las que quedan desde ahí— a 1.000 palabras
        |  por minuto. Pasarla antes es un salto: sus palabras no cuentan
        |  y la fila abierta se cierra sin completar. Las páginas que se vuelven a pasar después de volver
        |  atrás no cuentan otra vez. `words_presented` son las palabras de las páginas que contaron.
        |- **Qué tiempo cuenta.** `active_millis` es tiempo activo: sin el segundo plano, sin los paneles del
        |  propio lector y sin la ventana sin foco. Cada visita a una página aporta como mucho 10 minutos, y
        |  el tiempo de la página que está a la vista al cerrar no se aporta. Por eso el `achieved_wpm` de
        |  estas filas —sus palabras entre ese tiempo— no es una velocidad de lectura medida.
        |- **Cada fragmento** de `blocks.csv` con `mode = COMFORT` es un guardado de su fila: palabras
        |  (`words_presented`, siempre al menos una) y tiempo activo. Su `started_at` es su `ended_at` menos
        |  ese tiempo, sin pasar del comienzo de la sesión.
        |
        |### `read_in_pages_before`: la medida de un trozo que ya habías empezado en páginas
        |
        |La columna de `sessions.csv` y de `steps.csv` que va justo delante del bloque `cfg_*`, desde la versión 12.
        |Vale `1` en una lectura **medida** —de cualquier modo salvo `COMFORT`— de un trozo del que ya habías
        |leído alguna palabra en páginas antes de empezarla: algún fragmento `COMFORT` de ese mismo trozo, con
        |al menos una palabra (`blocks.csv`, `words_presented > 0`), terminó no más tarde de lo que empezó la
        |lectura (el `started_at` de su paso). En `sessions.csv` vale `1` si lo vale alguno de sus pasos. Esa
        |lectura empieza en la palabra 0 con parte del trozo ya leído a gusto, así que su velocidad y su
        |comprensión no son las de una primera lectura: la app la deja fuera del análisis y del ajuste de la
        |velocidad (es la sexta causa de `excluded_from_analysis`, decisión del 17-10-2026), y sigue contando
        |como entrenamiento. Para replicarla, quédate con `read_in_pages_before = 0`.
        |
        |No es un dato que se guarde: se deduce al exportar de los pasos y los fragmentos, que están en este
        |paquete, así que se puede comprobar. Dice el hecho y no la causa que pesó: una fila con `1` puede
        |estar fuera además por otra. Lo que se lea en páginas **después** de empezar la lectura medida no la
        |marca. Las sesiones cerradas antes de la versión que trajo esta regla pueden llevar `1` aquí y `0` en
        |`excluded_from_analysis`, porque la exclusión se decide al cerrar.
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
        |- **`scope` dice de qué es el cuestionario** (las dos últimas columnas de `book_quizzes.csv`,
        |  desde la versión 12): `BOOK`, del libro leído hasta ahí, o `CHAPTER`, de lo leído de un
        |  capítulo —entero o no: `chunks_read` de `chunk_count`—, que es `chapter_segment_id` (vacío en
        |  uno del libro). La app lo ofrece en cuanto el capítulo tiene un trozo leído y alguna pregunta
        |  lista, así que una fila `CHAPTER` no dice que el capítulo se terminara. Uno de capítulo pregunta
        |  por los trozos leídos de ese capítulo y, solo si se leyeron todos, por el capítulo entero; nunca
        |  por el libro, y lleva `selection_id = book_quiz_chapter_v1`. Los anteriores a la versión 12 son
        |  todos `BOOK`, y es el hecho: no existía el de capítulo.
        |- **`chunks_read` y `chunk_count` son los del alcance**: los trozos del libro en uno `BOOK`, y los
        |  del capítulo `chapter_segment_id` en uno `CHAPTER`. No sumes los de un capítulo a los del libro.
        |- **`book_finished` y `chunks_pending` son siempre del libro**, también en uno `CHAPTER`:
        |  `book_finished` dice si el libro entero estaba leído, no el capítulo (que está leído entero cuando
        |  `chunks_read = chunk_count`), y en uno de capítulo no cambia lo que se pregunta; `chunks_pending`
        |  cuenta los trozos leídos de todo el libro que tu PC no había procesado, porque la cola no lo
        |  lleva por capítulos.
        |- Una misma pregunta puede salir en el cuestionario de su capítulo y en el del libro: la app pone
        |  antes las que no han salido en ninguno de los dos, pero no las excluye.
        |- La app da el resultado **en recuento** («11 de 15»), nunca en porcentaje: con una a tres
        |  preguntas por capítulo, un porcentaje fingiría una resolución que no hay.
        |
        |Las preguntas originales están también en `questions.csv`, con `generator_id = REMOTE_LLM` y
        |una `generator_version` que contiene `+book-`. Los resúmenes de los que salieron **no** están en
        |este paquete: ver «Lo que este paquete no trae».
    """.trimMargin()

    private val ANNOTATIONS = """
        |## Marcadores y subrayados (no son una medida)
        |
        |`bookmarks.csv` y `highlights.csv` traen lo que marcaste y subrayaste leyendo en páginas, con tus
        |notas (desde la versión 12 de `lectio.db`). Son tuyos y no se pueden rehacer, y por eso viajan;
        |pero **no son una medida** y no cambian ninguna otra columna de este paquete.
        |
        |- **Los offsets son del cuerpo entero del texto**, no de un trozo: `body_offset` en un marcador y
        |  `[start_offset, end_offset)` en un subrayado, en caracteres desde el principio del texto
        |  `text_id`. No se cruzan con los offsets de la evidencia de `questions.csv`, que son del cuerpo
        |  de un trozo. Y el cuerpo no viaja en este paquete: por eso cada fila trae `quote`, la cita que la
        |  app tomó del texto en ese sitio al marcar, guardada tal cual: sin recortar ni normalizar, con sus
        |  espacios y sus saltos de línea. Cuánto texto lleva lo decidió la app al marcar y no es fijo, así
        |  que no la uses para saber dónde acaba una marca: el tramo de un subrayado lo dan `start_offset` y
        |  `end_offset`.
        |- `color` va por su nombre (`YELLOW`, `GREEN`, `BLUE` o `PINK`), no por un color de pantalla, que
        |  depende del tema con que se pinte.
        |- **`note` vacía es «sin nota».** Una nota que se escribió y se dejó vacía sale igual: solo
        |  `lectio-full.json` distingue las dos.
        |- `updated_at` es el último cambio de color o de nota, e igual a `created_at` si no ha cambiado.
        |  **Lo quitado no está**: quitar un marcador o un subrayado lo borra, sin dejar rastro. Por eso
        |  mismo, restaurar un `lectio-full.json` hecho antes de quitarlo lo vuelve a poner: una
        |  restauración añade lo que falta y no puede saber qué se quitó después.
    """.trimMargin()

    /**
     * La fuerza (fase 12): cinco ficheros de otra base, `strength.db`, y otro instrumento con el mismo método. Lo que
     * hay que saber antes de analizarlos es qué sesiones no son una medida —las del modo de prueba—, de dónde salen los
     * instantes, qué significa cada origen y cómo se derivan las cifras que **no** viajan, porque no se guardan
     * (docs/09 G770).
     *
     * **Las reglas de los totales son las del panel de la app** (`StrengthPanel` y `StrengthTotals`, en
     * `:engine:strength`): este texto es el único sitio donde quien analiza el paquete fuera de la app las encuentra, y
     * un total calculado con otras reglas diría otra cosa que la app sobre los mismos datos. El prefijo del modo de
     * prueba sale de [StrengthDefinitions.REPLAY_ANALYZER_PREFIX], el mismo que miran la parada y el panel (G309).
     */
    private val STRENGTH = """
        |## La fuerza: `strength_sessions.csv` y los otros cuatro
        |
        |Son las sesiones de fuerza grabadas con la cámara de la tableta (fase 12), de otra base,
        |`strength.db`, con su propia versión en la cabecera. No comparten ninguna clave con la lectura:
        |una sesión de fuerza no es una fila de `sessions.csv`.
        |
        |### Lo primero: quita las sesiones del modo de prueba
        |
        |Una sesión cuyo `analyzer_id` empieza por `${StrengthDefinitions.REPLAY_ANALYZER_PREFIX}` es del
        |**modo de prueba** del PC: sus series, sus reps y sus preguntas salen de un guion que reproduce
        |el PC, **no de una medida**, aunque lleven orígenes `DETECTED` y confianzas altas. Sirve para
        |probar la tableta sin el detector. La app no las cuenta en nada —ni en el panel ni en ningún
        |total— y no las hace definitivas. **Quítalas antes de calcular**: deja fuera de
        |`strength_sessions.csv` las que tengan ese `analyzer_id`, y de `strength_sets.csv` y
        |`strength_doubts.csv` sus filas por `session_id`, y de `strength_reps.csv` las de esas series
        |por `set_id`.
        |
        |### Qué significa cada columna, y cómo se deriva lo que no viaja
        |
        |- **Los instantes son micros del vídeo desde su primer fotograma** (`*_micros`): el primer
        |  fotograma de la grabación es el 0. La hora de pared está solo en `started_at`, `ended_at`,
        |  `asked_at`, `answered_at` y `recorded_at`. **La duración de una sesión es
        |  `recorded_duration_micros`**, no `ended_at − started_at`: en una sesión interrumpida,
        |  `ended_at` es cuándo se descubrió la interrupción.
        |- **`registry_state`**: `DEFINITIVE` es un registro que salió de una sola pasada del PC de
        |  verdad, entera y sin huecos; `PROVISIONAL`, uno que no llegó a serlo. Lo es, entre otras, la
        |  sesión grabada sin PC o con cortes en el directo, que espera a que el PC analice su grabación;
        |  la que ya no lo será porque su grabación se perdió; la que el PC no analizó hasta el final, o de
        |  la que algo de lo que mandó no se pudo usar; y la del modo de prueba, que no lo será nunca.
        |  `analyzer_id` y `analyzer_thresholds_hash` dicen qué análisis dio sus series.
        |- **Lo detectado y lo final van por separado** (`detected_rep_count` frente a `rep_count`,
        |  `detected_load_kg` frente a `load_kg`), y `strength_doubts.csv` guarda cada pregunta con lo
        |  detectado y lo respondido en la misma forma: con eso se mide cuánto se equivocó el detector,
        |  sin memoria de nadie. `reask_of` enlaza una pregunta repetida al final con la del descanso,
        |  que no se reescribió.
        |- **Cómo acabó cada pregunta** (`outcome`): `PENDING`, todavía se podía contestar cuando se
        |  exportó; `CONFIRMED` y `CORRECTED`, la respuesta igual o distinta de lo detectado; `UNANSWERED`,
        |  se dejó de poder contestar sin que nadie lo hiciera; y `MOOT`, otra respuesta sobre la misma
        |  serie la volvió inútil, como las reps y la carga de lo que «no era una serie».
        |- **De dónde sale la carga** (`load_origin`): `DETECTED`, la leyó el detector y la dio por
        |  segura; `CONFIRMED` y `CORRECTED`, la confirmó o la cambió el usuario; `UNMEASURED`, sin
        |  medir; `BODY_WEIGHT`, las dominadas (abajo); y `CARRIED`, **los mismos discos que la serie de
        |  barra anterior según el PC**, con la carga de esa serie: su lectura propia no era segura, pero
        |  el PC dijo que la pila no había cambiado. Sigue siendo `CARRIED` aunque el usuario la confirme:
        |  eso lo dice su fila de `strength_doubts.csv`, una duda del usuario `CONFIRMED`. En esas filas,
        |  `detected_load_kg` es lo que propuso la lectura propia de esa serie, y `load_confidence` **no
        |  es la de esa lectura sino la del camino de «los mismos discos»** hasta la serie de la que sale
        |  todo su tramo —la primera de barra hacia atrás que no es `CARRIED`—, multiplicada por la de la
        |  carga de aquella: el producto de las confianzas del PC en que la pila no cambió entre cada dos
        |  lecturas, desde la de esta serie hasta una de antes de aquella, por la `load_confidence` que
        |  tenía aquella cuando se juzgó esta si la leyó el detector (`DETECTED`), o por 1 si su carga era
        |  del usuario o todavía no tenía. Es lo que el PC da por probabilidad de que la carga sea la
        |  buena, y se compara con el mismo umbral que una lectura: una racha larga de series arrastradas
        |  acaba preguntándose. Sin `load_kg`, la serie de la que sale está por confirmar o quedó sin
        |  medir. Una que el usuario corrigió o dejó «sin medir» sale del tramo con `load_confidence` vacío
        |  —la que tenía era la del arrastre, y la de su lectura no se guarda—, y su `detected_load_kg`
        |  sigue siendo lo que propuso su lectura.
        |- **La carga de las dominadas no está en la serie** (`load_origin = BODY_WEIGHT`): es el peso
        |  corporal de `body_weights.csv` cuyo `recorded_at` está más cerca de `started_at`, antes o
        |  después, si está a `cfg_body_weight_validity_days` × 24 horas o menos; a igual distancia, el
        |  anterior. Sin ninguno así, esas dominadas no tienen carga.
        |- **Los discos leídos** (`discs_read`): cada lado de dentro afuera, sus pesos en kg unidos por
        |  `+`, y los dos lados unidos por `|`, primero el izquierdo: `20+10|20+10`. Un lado que no se pudo
        |  leer es `?`, y uno sin discos va vacío (`|` es la barra sola).
        |- **El tempo y las reps completas no viajan**, porque no se guardan: el tempo de una rep sale de
        |  sus tres instantes —bajada de `start_micros` a `turn_micros` y subida de `turn_micros` a
        |  `end_micros` en banca y sentadilla, al revés en dominadas—, y una rep es **completa** si
        |  `bottom_reached` y `top_reached` valen 1. Si alguna de las dos está vacía, no se midió, y una
        |  serie con reps sin medir no dice cuántas fueron completas. Desde el 22-10-2026 el detector mide
        |  `top_reached` en los tres ejercicios (sentadilla: la cadera de vuelta a su altura de pie; banca:
        |  los brazos extendidos; dominadas: la nariz sobre la línea de las muñecas) y `bottom_reached`
        |  **solo en dominadas** (los brazos extendidos al final): en banca y sentadilla va siempre vacía,
        |  porque la barra al pecho y la cadera bajo la rodilla no se ven de frente, así que una serie de
        |  esos dos ejercicios nunca tiene reps completas en este sentido. Las filas analizadas antes
        |  llevan las dos vacías.
        |- **La velocidad y el recorrido** (`mean_concentric_velocity_cm_per_s`, `range_of_motion_cm`) los
        |  manda el PC, y su escala es el diámetro del disco de 20 kg en los soportes, en la imagen; sin ese
        |  disco con su diámetro van vacíos, y los centímetros son los del plano de los soportes, no el de
        |  quien se aparta de ellos. La app solo los enseña si la sesión congeló ese diámetro —el
        |  `diameterMm` del disco de `weightKg` 20 en `cfg_discs`—: sin él no hay escala, y el número no
        |  se puede leer como centímetros.
        |
        |### Qué cuenta en un total: las reglas del panel de la app
        |
        |Calcula con estas reglas, que son las de la app; con otras, el mismo paquete daría otros totales
        |que los que enseña el panel. Siempre **sin las sesiones del modo de prueba**. Ninguno de estos
        |totales viaja: se derivan cada vez de las series.
        |
        |- **Qué cuenta.** Una serie **cuenta** si tiene `exercise` y ni `exercise_origin` ni
        |  `rep_count_origin` valen `UNCONFIRMED` («sin confirmar»: lo dudoso que nadie contestó). Una con
        |  `exercise` vacío y `exercise_origin = CORRECTED` es «no era una serie» y no está en ningún sitio:
        |  ni cuenta, ni deja nada incompleto, ni corta un descanso. Una con `exercise` vacío y otro origen
        |  está sin clasificar: es una serie, de ejercicio desconocido.
        |- **En qué sesiones sale un ejercicio.** Una sesión sale en un ejercicio si tiene alguna serie de
        |  ese ejercicio con `exercise_origin` distinto de `UNCONFIRMED`, cuente o no: una sesión dudosa
        |  sale, como «incompleta», y no desaparece.
        |- **El tonelaje**, por sesión y de todas las sesiones, definitivas o no: la suma de
        |  `load_kg × rep_count` de las series del ejercicio y de las que podrían serlo —sin clasificar o
        |  con el ejercicio sin confirmar—, con el peso corporal en las dominadas. Si alguna de ellas no
        |  cuenta o no tiene carga (`load_origin = UNMEASURED`, una `CARRIED` con `load_kg` vacío o unas
        |  dominadas sin peso corporal), el tonelaje es **incompleto**, no un número más pequeño; una
        |  `CARRIED` con `load_kg` cuenta con ella. El de una sesión con
        |  `registry_state = PROVISIONAL` es **siempre incompleto**, aunque no falte nada: su registro
        |  todavía puede cambiar.
        |- **La mejor serie, el 1RM estimado, el descanso y la duración, solo de las sesiones
        |  `DEFINITIVE`.** La mejor serie es la de más carga entre las que cuentan, tienen la carga conocida
        |  y al menos una rep (`rep_count > 0`: una de 0 no levantó nada); con la misma carga, la de más
        |  reps; con las mismas, la de menor `order_index`. Un día con el ejercicio y sin ninguna así está,
        |  sin mejor serie.
        |- **El 1RM estimado** es una cuenta sobre la mejor serie del periodo con la fórmula de
        |  `cfg_one_rm_formula_id` de su sesión (`epley_v1`: la propia carga con una rep,
        |  `carga × (1 + reps / 30)` de 2 a 12, nada fuera), y no una medida: nadie levantó ese peso.
        |- **El descanso** entre dos series es el `start_micros` de la siguiente menos el `end_micros` de
        |  la anterior, **después de quitar las que no eran una serie**, y solo entre dos adyacentes por
        |  `order_index` que cuentan las dos y son del mismo ejercicio: el paso de un ejercicio a otro no es
        |  un descanso, y una sin confirmar en medio corta la pareja, porque podría ser otra serie.
        |- **La duración media** de un ejercicio es la de `recorded_duration_micros` en las sesiones
        |  definitivas en que sale, sin las que no la tienen: de la sesión entera, no del ejercicio.
        |
        |### La cuenta del criterio 1: ninguna carga mal leída entre las que el detector dio por seguras
        |
        |Es la misma cuenta que enseña el registro de cada sesión en la app (`LoadAudit`), escrita sobre
        |estos ficheros para que la rehaga cualquiera. **Qué sesiones entran**: las de
        |`strength_sessions.csv` cuyo `analyzer_id` contiene `+discos-grosor` y no empieza por
        |`${StrengthDefinitions.REPLAY_ANALYZER_PREFIX}`, y con `cfg_load_doubt_threshold` de 0,95 o
        |más: una sesión abierta antes de la lectura por el grosor y analizada después guarda el umbral
        |de antes, y no entra. De cada una, sus filas de `strength_sets.csv` y de `strength_doubts.csv`
        |por `session_id`.
        |
        |- **Las series que cuentan**, las de barra: ni «no era una serie» (`exercise` vacío con
        |  `exercise_origin = CORRECTED`) ni `load_origin = BODY_WEIGHT`.
        |- **Las preguntas de una serie** son las de `strength_doubts.csv` con su `set_id`, o, si lo
        |  tienen vacío, las de su sesión con su `set_start_micros` igual al `start_micros` de la serie;
        |  y de ellas, las de la carga (`kind = LOAD`).
        |- **Lo que afirmó el detector** de una serie: si tiene alguna pregunta de la carga con
        |  `raised_by = USER` y `outcome` `CONFIRMED` o `CORRECTED`, el `detected` de la primera por
        |  `answered_at` —lo que la serie decía cuando el usuario la miró por primera vez—, o nada si
        |  está vacío o vale `UNMEASURED`; si no tiene ninguna, su `load_kg` cuando `load_origin` es
        |  `DETECTED` o `CARRIED`; y si no, nada.
        |- **Segura**: sin ninguna pregunta de la carga con `raised_by = DETECTOR` cuyo `outcome` no sea
        |  `MOOT`, y con algo afirmado. Una `CARRIED` sin `load_kg` no afirma ninguna carga y no cuenta.
        |- **Revisada**: segura, con alguna pregunta de la carga con `raised_by = USER` y `outcome`
        |  `CONFIRMED` o `CORRECTED`, y con `load_kg`: quien contestó «sin medir» al revisarla dijo que
        |  no lo sabía.
        |- **Mal**: revisada, y su `load_kg` de ahora no es lo que afirmó el detector, comparados en
        |  gramos (`round(kg × 1000)`). Confirmar y después corregir la misma serie cuenta como mal.
        |  **Una que acaba con `load_origin = CARRIED`** afirmaba «los discos de la serie de la que sale
        |  su tramo» (la primera de barra hacia atrás que no es `CARRIED`): su `load_kg` se compara con el
        |  de esa serie, no con el `detected` de su pregunta. Lo que le llegó de corregir aquella no la
        |  cuenta como mal —si aquella era segura y estaba mal, el error se cuenta en ella, una vez—, y así
        |  la cuenta no depende del orden en que se tocaron «Están bien» y «Corregir».
        |
        |El criterio pide **ninguna mal** entre las revisadas de las diez primeras sesiones que entran.
        |Las seguras sin revisar no dicen nada, ni a favor ni en contra.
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
        |  De aquí tampoco sale la serie de un libro, que está en `lectio-full.json` con el resto de la
        |  ficha, y su portada no viaja en ninguno de los dos.
        |- **El estado del adaptativo, los niveles y el perfil.** La curva, la velocidad sostenible y
        |  la meseta están en `lectio-full.json`, que es el otro fichero de la exportación y el que se
        |  restaura; aquí no, porque la lista de ficheros de este paquete la fija el documento de
        |  diseño. Las observaciones de las que salieron sí están: son las sesiones.
        |- **La configuración congelada entera.** De ella viajan las doce columnas `cfg_*` de
        |  `sessions.csv` y `steps.csv`, que son las que dicen de qué condición es cada fila. Lo que no
        |  viaja es la apariencia —letra, tamaño, espaciado, interlineado, tema, colores, márgenes, guía
        |  central, justificado, guiones y animación del paso de página— y
        |  los parámetros de la temporización natural: los milisegundos mínimos de una palabra, los
        |  pesos de longitud y de sílabas, las pausas de coma, punto y párrafo, el extra de palabra
        |  rara y el léxico que decidió cuáles lo eran. Están todos en `lectio-full.json`, sesión a
        |  sesión y paso a paso, si hace falta comprobar que una serie de meses no cambió de letra a
        |  la mitad.
        |- **Los resúmenes del modelo del PC y su cola.** Tampoco son una medida ni un hecho del
        |  entrenamiento: son la salida de un modelo y el estado de una cola de trabajo. Van solo en
        |  `lectio-full.json`, para que restaurar no vuelva a enviar al PC lo que ya resumió. Las
        |  preguntas que dejaron sí están, en `questions.csv`.
        |- **Los vídeos y los clips de la fuerza.** No viajan en ninguno de los dos ficheros. El vídeo
        |  entero de una sesión se queda en la tableta mientras su registro no sea definitivo: el de una
        |  provisional sigue allí, si no se perdió, y el de una del modo de prueba no se borra nunca, porque
        |  nunca será definitiva. Cuando el registro lo es, se guarda en el PC un clip de cada serie y
        |  después se borra el vídeo entero, en la tableta y en el PC —salvo el de una sesión sin ninguna
        |  serie, que se queda: es lo único que hay de ella—; los clips viven en el PC, con su nombre y su
        |  huella en `strength_sets.csv`. Tampoco viaja la cola de subida de las grabaciones,
        |  que es el estado de la tableta y no un hecho del entrenamiento: está en `lectio-full.json`.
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
        || `bookmarks.csv` | marcador de la lectura en páginas (no es una medida) | `text_id` |
        || `highlights.csv` | subrayado de la lectura en páginas, con su nota (no es una medida) | `text_id` |
        || `strength_sessions.csv` | sesión de fuerza | — |
        || `strength_sets.csv` | serie de una sesión de fuerza | `session_id` de `strength_sessions.csv` |
        || `strength_reps.csv` | rep de una serie | `set_id` |
        || `strength_doubts.csv` | pregunta sobre una serie, del detector o del usuario | `session_id`, `set_id` |
        || `body_weights.csv` | peso corporal apuntado | por fecha, contra `strength_sessions.csv` |
    """.trimMargin()
}
