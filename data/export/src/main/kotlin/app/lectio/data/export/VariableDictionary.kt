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
        ANSWER_KEY,
        NOT_YET,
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

    private val ANSWER_KEY = """
        |## Este paquete lleva las respuestas correctas
        |
        |`questions.csv` incluye `correct_index` y las opciones, porque sin ellos no se puede
        |recalcular ninguna comprensión. Eso tiene una consecuencia: **leer tu propia exportación gasta
        |el corpus.** Con N = 1 no hay otra persona a la que preguntar, así que un ítem que te hayas
        |estudiado ya no mide nada, y la app no tiene forma de saber que lo has visto. Si vas a mirar
        |este fichero, mira antes cuáles son los textos reservados para la línea base.
    """.trimMargin()

    private val NOT_YET = """
        |## Lo que este paquete todavía no trae
        |
        |- `experiments.csv` **no está**: los experimentos llegan con la fase 8 y su tabla no existe
        |  todavía. No es un fichero vacío a propósito, es que no hay nada que exportar.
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
    """.trimMargin()
}
