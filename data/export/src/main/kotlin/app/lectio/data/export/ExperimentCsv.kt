package app.lectio.data.export

import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord

/**
 * `experiments.csv`: una fila por experimento preregistrado (docs/03 §5; la tabla, `experiment_run`
 * de la v10).
 *
 * **La predicción va en cuatro columnas y no en prosa**, y es la razón de ser del fichero. El informe
 * de docs/08 §3.2 tiene que decir «se cumple» o «no se cumple», y para poder comprobar ese veredicto
 * **fuera de la app** hacen falta las cuatro piezas por separado: la medida (`pred_metric`), la
 * dirección (`pred_direction`), el brazo favorecido (`pred_favored_arm`) y el número que hay que
 * superar (`pred_minimum_difference`). Una predicción redactada —«creo que el RSVP irá algo mejor»—
 * no se puede comparar con ningún número. Guardar las dos, prosa y estructura, serían dos casas para
 * el mismo hecho que pueden contradecirse (docs/09 G309), así que la prosa la **redacta** la pantalla
 * desde estas cuatro columnas y no viaja.
 *
 * `pred_minimum_difference` va **sin signo** —la dirección la pone `pred_direction`— y en las unidades
 * de `pred_metric`: con `COMPREHENSION_RAW` es 0..1 y no puntos porcentuales, que es la escala en que
 * se guarda la comprensión. Con `pred_direction = NO_DIFFERENCE` el brazo favorecido va vacío y la
 * diferencia mínima **no sobra**: es lo que hace comprobable la predicción negativa —«no habrá una
 * diferencia de al menos esto en ninguna dirección»—, porque sin ella «sin diferencia» solo se
 * cumpliría con dos números idénticos, que no pasa nunca.
 *
 * `hypothesis` y `conclusion` **sí** son prosa, y no es una incoherencia: la hipótesis es cualitativa
 * y no la comprueba nadie, y la conclusión es la interpretación del lector. Una `conclusion` vacía
 * significa que no la ha escrito, no que el experimento no diera resultado: **la app no escribe nunca
 * ahí** y no declara ganador (docs/10 §132b).
 *
 * **Este fichero no trae ni un resultado, y por eso cumple la regla 2 por la vía limpia**: no lleva
 * ninguna de las dos columnas en vez de llevar una sola. No hay ningún WPM medido ni ninguna
 * comprensión —`target_wpm` es el WPM **pedido** que congeló el preregistro, y un WPM pedido se puede
 * mirar solo (docs/10 §179a); `pred_minimum_difference` es una diferencia predicha, no medida—. Los
 * resultados están en `sessions.csv`, que se une por `experiment_run_id` y lleva la comprensión al
 * lado de cada WPM.
 *
 * `ended_at` vacío es «en curso», no un centinela. Lo normal es que haya **como mucho una** fila así
 * —dos experimentos a la vez intercalarían condiciones y arruinarían los dos, y quien lo garantiza es
 * el preregistro (docs/03 §2.9)—, pero una base restaurada puede traer otra: la restauración no pasa
 * por esa transacción, así que quien analice esto cuenta las filas abiertas y no supone que sea una.
 */
object ExperimentCsv {
    /**
     * Los brazos que caben en columnas fijas.
     *
     * Dos, porque los cinco experimentos de docs/08 §3 comparan **dos** condiciones y el contrapeso
     * ABBA reparte `arms[0]` y `arms[1]`. Van en `arm_0` y `arm_1` y no en una celda con separador por
     * lo mismo que las opciones de `questions.csv` van en cinco columnas: así el orden que congeló el
     * preregistro —el que rotula las dos columnas del informe— se lee en el nombre de la columna, y
     * `pred_favored_arm` se puede comprobar contra ellas sin partir ninguna cadena.
     *
     * Uno con más brazos **falla la exportación** en vez de perder el tercero sin avisar, igual que un
     * ítem con seis opciones. Uno con menos deja `arm_1` vacío, que es lo que pasaría con la línea
     * base de docs/07 §6.2 si alguna vez se preregistrara —tiene un solo brazo—, y por eso viaja
     * `arm_count`: distingue «un brazo» de «el segundo no se escribió».
     */
    const val MAX_ARMS = 2

    val HEADER = listOf(
        "experiment_run_id",
        "template_id",
        "name",
        "hypothesis",
        "pred_metric",
        "pred_direction",
        "pred_favored_arm",
        "pred_minimum_difference",
        "design",
        "arm_count",
        "arm_0",
        "arm_1",
        "planned_sessions_per_arm",
        "text_assignment_seed",
        "genre",
        "target_wpm",
        "chunk_words_per_fixation",
        "device_model",
        "app_version_code",
        "started_at",
        "ended_at",
        "conclusion",
    )

    fun row(run: ExperimentRunRecord): List<String> {
        require(run.arms.size <= MAX_ARMS) {
            "el experimento ${run.id} tiene ${run.arms.size} brazos y solo caben $MAX_ARMS: " +
                "se perderían sin avisar"
        }
        val row = CsvRow()
            .text(run.id)
            .text(run.templateId.name)
            .text(run.name)
            .text(run.hypothesis)
            .text(run.prediction.metric.name)
            .text(run.prediction.direction.name)
            .text(run.prediction.favoredArm)
            .number(run.prediction.minimumDifference)
            .text(run.design.name)
            .int(run.arms.size)
        repeat(MAX_ARMS) { i -> row.text(run.arms.getOrNull(i)) }
        return row
            .int(run.plannedSessionsPerArm)
            .long(run.textAssignmentSeed)
            .text(run.genre.name)
            .int(run.targetWpm)
            .int(run.chunkWordsPerFixation)
            .text(run.deviceModel)
            .int(run.appVersionCode)
            .text(run.startedAt.toString())
            .text(run.endedAt?.toString())
            .text(run.conclusion)
            .build()
    }

    fun file(runs: List<ExperimentRunRecord>): String = Csv.file(HEADER, runs.map { row(it) })
}

/**
 * `slots.csv`: una fila por plaza del reparto (docs/03 §5; `experiment_slot`, la v10).
 *
 * **Es lo que permite comprobar fuera de la app que el reparto hizo lo que dice** (docs/08 §3.1), y
 * conviene saber cuál de sus dos mitades se comprueba con este fichero solo y cuál no:
 *
 *  - **El contrapeso, sí.** `arm` ordenado por `session_index` es la secuencia ABBA entera, y con el
 *    `text_assignment_seed` de `experiments.csv` se puede volver a sortear y comparar.
 *  - **El emparejamiento por dificultad, no del todo.** Aquí no hay ninguna dificultad, y el paquete
 *    no trae la tabla de trozos de texto —`segments.csv` es otra cosa: los tramos de un fragmento de
 *    lectura—. La dificultad de lo que se leyó de verdad sale de cruzar `session_id` con
 *    `sessions.csv` y mirar su `text_difficulty`, que es la que **aquella sesión congeló**; las plazas
 *    todavía sin leer no tienen ninguna dificultad a la que mirar en este paquete. El diccionario lo
 *    dice con estas palabras, porque un fichero que promete más de lo que permite es peor que uno que
 *    promete menos.
 *
 * `session_id` vacío es **una plaza sin cumplir**, y mientras su experimento siga en curso su
 * `segment_id` está **reservado**: ninguna sesión de entrenamiento lo puede gastar, porque una medida
 * comparable necesita el texto virgen (docs/06 §1).
 *
 * Y un `session_id` que **no aparezca** en `sessions.csv` no es un error ni una plaza libre: es una
 * plaza cumplida cuya lectura no está en esta base, que es lo que pasa al restaurar una copia que
 * traía el experimento y no aquella sesión (docs/03 §5). Vaciarlo diría que su trozo está sin leer, y
 * ya se leyó.
 */
object SlotCsv {
    val HEADER = listOf(
        "slot_id",
        "experiment_run_id",
        "session_index",
        "arm",
        "text_id",
        "segment_id",
        "session_id",
    )

    fun row(slot: ExperimentSlotRecord): List<String> = CsvRow()
        .text(slot.id)
        .text(slot.runId)
        .int(slot.sessionIndex)
        .text(slot.arm)
        .text(slot.textId)
        .text(slot.segmentId)
        .text(slot.sessionId)
        .build()

    fun file(slots: List<ExperimentSlotRecord>): String = Csv.file(HEADER, slots.map { row(it) })
}
