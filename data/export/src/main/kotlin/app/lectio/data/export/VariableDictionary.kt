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
    /** Lo que va en `README.md` dentro del `.zip`. */
    fun readme(
        exportedAt: String,
        lectioSchemaVersion: Int,
        timingSchemaVersion: Int,
        appVersionCode: Int,
    ): String = """
        |# Paquete de investigación de Lectio
        |
        |Exportado el $exportedAt · `lectio.db` v$lectioSchemaVersion · `timing.db` v$timingSchemaVersion · app $appVersionCode
        |
        |Estos son los datos de **un solo lector** (N = 1). No hay medias de otras personas con las
        |que comparar, ni las habrá: la app es un instrumento de medida sobre ti.
        |
        |## Convenciones de los ficheros
        |
        |- Separador de campos `,` y separador decimal `.`, no la coma decimal del español. Es lo que
        |  leen `read.csv` y `pandas.read_csv` sin argumentos.
        |- Los instantes van en ISO-8601 con zona UTC (`2026-09-24T18:00:00Z`).
        |- **Una celda vacía es «no hay dato», nunca un cero.** La diferencia importa: una comprensión
        |  vacía significa que esa lectura no tuvo preguntas que puntuaran; un cero significaría que se
        |  respondieron y se fallaron todas. Los dos casos existen.
        |- Los booleanos van como `1` y `0`.
        |
        |## Antes de calcular nada, tres avisos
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
        |del texto mala, o con el ahorro de batería activo. Si las incluyes, no estás replicando lo que
        |la app enseña.
        |
        |### 3. Un WPM sin su comprensión no es un resultado
        |
        |`achieved_wpm` y `nominal_wpm` están en todas las filas, también en las que no midieron
        |comprensión, porque quitarlas sesgaría el fichero. Pero **una velocidad sin comprensión al
        |lado no dice si se entendió lo que se leyó**: usa `comprehension_measured = 1` para quedarte
        |con las que sí lo midieron. `effective_wpm` ya lleva esa cuenta hecha, y por eso está vacío
        |cuando no hay comprensión.
        |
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
        |
        |## Lo que este paquete todavía no trae
        |
        |- `experiments.csv` **no está**: los experimentos llegan con la fase 8 y su tabla no existe
        |  todavía. No es un fichero vacío a propósito, es que no hay nada que exportar.
        |
        |## Los ficheros
        |
        |$FILE_LIST
    """.trimMargin()

    private val FILE_LIST = """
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
        || `drills.csv` | ejercicio completado | `session_id` |
        || `fatigue.csv` | informe de fatiga | `session_id` |
    """.trimMargin()
}
