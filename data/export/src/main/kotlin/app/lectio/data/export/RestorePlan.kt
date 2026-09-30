package app.lectio.data.export

import app.lectio.core.model.AnswerRecord
import app.lectio.domain.RestoreNotice

/**
 * Lo que la base ya tiene, que es contra lo que se detectan los conflictos (docs/03 §5).
 *
 * Solo las claves, no las filas: para decidir qué se escribe basta con saber qué existe, y leer las
 * filas enteras de una base con meses de entrenamiento para compararlas sería trabajo por nada.
 */
data class ExistingKeys(
    val textIds: Set<String> = emptySet(),
    /** El otro criterio que pide docs/03 §5: el **mismo contenido** importado dos veces. */
    val textContentHashes: Set<String> = emptySet(),
    val sessionIds: Set<String> = emptySet(),
    val blockIds: Set<String> = emptySet(),
    val drillIds: Set<String> = emptySet(),
    val questionSetIds: Set<String> = emptySet(),
    /**
     * Los experimentos que ya hay. Hacen falta para **dos** cosas que no se pueden decidir sin ellos:
     * una plaza entra si su experimento **va a estar**, y «ya presente» solo se sabe mirando aquí; y un
     * experimento en curso que ya estaba con ese mismo identificador no lo escribe esta restauración,
     * así que no se cuenta como que entra ([RestoreNotice.ExperimentsInProgress]).
     */
    val experimentRunIds: Set<String> = emptySet(),
    /**
     * Los cuestionarios del libro que ya hay (v11). Una pregunta entra si su cuestionario **va a estar**
     * —`book_quiz_item.quizId` es clave ajena con CASCADE—, y «va a estar» incluye «ya estaba», como con
     * las plazas y sus experimentos.
     */
    val bookQuizIds: Set<String> = emptySet(),
    // --- Las tres tablas de clave autogenerada, que no se pueden deduplicar con `IGNORE` ---
    //
    // Antes se daban por escritas si su padre ya estaba, y era falso en el caso que más importa:
    // `presentation_sample` vive en `timing.db`, que la copia en la nube **no** se lleva mientras
    // que sí se lleva `lectio.db` (docs/03 §5.1). Tras un cambio de móvil los fragmentos están y las
    // muestras no, y aquella regla tiraba justo lo que la exportación existe para rescatar.
    /** `"sessionId|questionId|delayBucket|stepIndex"`, con `-1` por un paso nulo. */
    val answerKeys: Set<String> = emptySet(),
    val blockIdsWithEvents: Set<String> = emptySet(),
    val blockIdsWithSamples: Set<String> = emptySet(),
)

/**
 * La clave con la que se reconoce una respuesta ya escrita. **Tiene que coincidir exactamente con la
 * que construye `AnswerDao.answerKeys`**: si las dos formas se separaran, la comparación dejaría de
 * encontrar nada y cada restauración duplicaría todas las respuestas.
 */
internal fun AnswerRecord.key(): String = "$sessionId|$questionId|${delayBucket.name}|${stepIndex ?: -1}"

/**
 * Qué se va a escribir de un volcado y qué no (docs/03 §5).
 *
 * **Una restauración no es una fusión, y esa es la decisión de fondo.** Nunca se reescribe una fila
 * que ya está: los datos del usuario son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3)
 * y una fila que vuelve de una copia **no es más reciente** que la que hay, es más vieja. Así que lo
 * que ya existe se queda como está y lo que falta se añade; nada se pisa.
 *
 * De eso se encarga la base, con `IGNORE` en cada inserción: una clave repetida no se escribe y no
 * es un error. Lo que la base **no** puede decidir sola es lo que hay aquí:
 *
 *  1. **El mismo texto con otro identificador.** `contentHash` no es clave primaria, así que un
 *     `IGNORE` lo dejaría entrar y la biblioteca acabaría con dos veces el mismo texto.
 *  2. **La integridad de lo que cuelga.** Si un texto no entra, sus trozos y las sesiones que lo
 *     leyeron tampoco pueden entrar: apuntarían a algo que no existe.
 *
 * El corte es **en cascada** y por eso va en un solo sitio: un texto que se cae arrastra sus
 * segmentos, sus sesiones, los pasos y fragmentos de esas sesiones, y las respuestas, sondas, partes
 * de fatiga y pruebas de transferencia que colgaban de ellas.
 *
 * **Las tres tablas de la v10 entran por esta misma regla, con una excepción que no es mecánica**
 * (docs/03 §5): `experiment_run` no cuelga de nada y entra entero, como el estado del adaptativo;
 * `experiment_slot` cuelga de **su experimento** —`runId` es clave ajena con CASCADE— y no de su
 * sesión; y `transfer_test` cuelga de su sesión, como la fatiga y las sondas. La excepción es que una
 * plaza cumplida **conserva su `sessionId` aunque esa lectura no entre**: ponerlo a null diría que la
 * plaza está libre y soltaría un texto ya gastado. No se arregla, se cuenta
 * ([RestoreNotice.SlotsWithMissingSession]).
 *
 * **Las tres de la v11 cuelgan de su texto** (fase 9), sin excepciones: `text_summary` porque sin su
 * texto no hay nada que resumir, como sus trozos; `book_quiz` por lo mismo, que pregunta por lo leído de
 * ese texto; y `book_quiz_item` de **su cuestionario** —`quizId` es clave ajena con CASCADE—, así que un
 * texto que se cae arrastra los tres y se cuentan como huérfanos. Un cuestionario ya entregado aquí no se
 * vuelve a abrir con la copia vieja sin entregar: eso lo garantiza el `IGNORE`, como todo lo demás.
 */
object RestorePlan {
    /**
     * @param backup lo que trae el fichero.
     * @param existing lo que la base ya tiene.
     * @param currentDevice el `deviceModel` de este móvil, para detectar el cambio de dispositivo.
     */
    @Suppress("LongMethod") // una línea por tabla, y la cascada de «va a estar» se calcula aquí una sola vez
    fun of(
        backup: ExportData,
        existing: ExistingKeys,
        currentDevice: String,
    ): Planned {
        val texts = backup.texts.filterNot { it.contentHash in existing.textContentHashes }
        // Solo es «el mismo texto con otro identificador» si el identificador es otro. Con el mismo
        // id el `IGNORE` ya hace lo correcto, y anunciarlo como duplicado sería decir algo falso
        // sobre la biblioteca de quien restaura —el caso más frecuente: restaurar dos veces—.
        val duplicates = backup.texts.count {
            it.contentHash in existing.textContentHashes && it.id !in existing.textIds
        }

        // A partir de aquí, «va a estar» significa: o se importa ahora, o ya estaba.
        val textIds = texts.map { it.id }.toSet() + existing.textIds
        val sessions = backup.sessions.filter { it.textId == null || it.textId in textIds }
        val sessionIds = sessions.map { it.id }.toSet() + existing.sessionIds
        val blocks = backup.blocks.filter { it.sessionId in sessionIds }
        val blockIds = blocks.map { it.id }.toSet() + existing.blockIds
        val drills = backup.drills.filter { it.sessionId == null || it.sessionId in sessionIds }
        val drillIds = drills.map { it.id }.toSet() + existing.drillIds
        val sets = backup.questions.map { it.second }.distinctBy { it.id }
        val setIds = sets.map { it.id }.toSet() + existing.questionSetIds
        // Los experimentos entran enteros (más abajo), así que «va a estar» son todos los del fichero
        // más los que ya hubiera. La plaza los necesita: su `runId` es clave ajena.
        val runIds = backup.experiments.map { it.id }.toSet() + existing.experimentRunIds
        val slots = backup.experimentSlots.filter { it.runId in runIds }
        // El cuestionario del libro (v11) cuelga de su texto, y sus preguntas de él: la misma cascada.
        val bookQuizzes = backup.bookQuizzes.filter { it.textId in textIds }
        val bookQuizIds = bookQuizzes.map { it.id }.toSet() + existing.bookQuizIds

        val kept = ExportData(
            sessions = sessions,
            // También por su propio texto: una sesión con plan tiene `textId` nulo —lo nombran sus
            // pasos—, así que sin esto entraría con pasos apuntando a un texto que no se importó, y
            // `session_step` no tiene clave ajena sobre `text` que lo impida.
            steps = backup.steps.filter {
                it.sessionId in sessionIds && (it.textId == null || it.textId in textIds)
            },
            blocks = blocks,
            segments = backup.segments.filter { it.blockId in blockIds },
            events = backup.events.filter { it.blockId in blockIds && it.blockId !in existing.blockIdsWithEvents },
            questions = backup.questions.filter { it.second.id in setIds },
            // Una a una contra las que hay: `answer` tiene clave autogenerada y volver a insertar
            // una duplicaría la respuesta, que es lo que echaría a perder una comprensión recalculada.
            answers = backup.answers.filter { it.sessionId in sessionIds && it.key() !in existing.answerKeys },
            timing = backup.timing.filter { it.blockId in blockIds && it.blockId !in existing.blockIdsWithSamples },
            drills = drills,
            drillTrials = backup.drillTrials.filter { it.drillResultId in drillIds },
            fatigue = backup.fatigue.filter { it.sessionId in sessionIds },
            probes = backup.probes.filter { it.originSessionId in sessionIds },
            texts = texts,
            // Las marcas de cambio de dispositivo entran **enteras y sin filtrar** (docs/10 §25d): no
            // cuelgan de ninguna sesión ni de ningún texto, son hechos del historial del lector. Lo
            // que evita el duplicado que teme docs/03 §5 es la clave primaria —el instante— con el
            // `IGNORE` de la inserción: una marca que ya está no se reescribe y no se cuenta dos
            // veces. Filtrarlas aquí además sería la misma regla en dos sitios.
            discontinuities = backup.discontinuities,
            // Un experimento no cuelga de ninguna sesión ni de ningún texto: es un hecho del historial
            // del lector, como las marcas de arriba y el estado del adaptativo. Entra entero y la base
            // ignora los identificadores que ya tenga. Filtrarlo por sus sesiones sería peor que
            // perderlo: dejaría el preregistro fuera y con él lo único que distingue una predicción de
            // un comentario escrito después (docs/08 §2).
            experiments = backup.experiments,
            // La plaza sí cuelga, de su experimento y solo de él: `runId` es clave ajena con CASCADE y
            // una plaza sin su experimento no significa nada. De su sesión **no** cuelga, y su
            // `sessionId` se conserva aunque esa lectura no entre; ver el KDoc de la clase.
            experimentSlots = slots,
            // Como la fatiga y las sondas: el resultado de la prueba es el de un paso de su sesión
            // (docs/08 §4), así que sin ella la fila no puede decir cómo salió la prueba.
            //
            // Y **también por su propio texto**, como los pasos y por un motivo propio: la fila guarda
            // el trozo que leyó, y la siguiente prueba de ese número se equipara contra él
            // (`PlanTransferSession`, que lo busca con `texts.segment`). Si el trozo no está, esa
            // búsqueda devuelve null y la prueba siguiente se anota con `matched` nulo, que significa
            // «no había con qué equiparar» y sería **falso**: la había, y es su texto el que no entró.
            // Una equiparación que no se hizo no puede quedar registrada como una que no hacía falta.
            transfers = backup.transfers.filter { it.sessionId in sessionIds && it.textId in textIds },
            // Por su texto: pregunta por lo leído de él, y sin él no hay de qué. Un cuestionario que ya
            // estaba y entregado no se reabre con la copia: lo ignora la base, no este plan.
            bookQuizzes = bookQuizzes,
            // Por su cuestionario y solo por él: `quizId` es clave ajena con CASCADE, así que una pregunta
            // sin su cuestionario haría fallar la inserción y con ella la transacción entera.
            bookQuizItems = backup.bookQuizItems.filter { it.quizId in bookQuizIds },
            textSegments = backup.textSegments.filter { it.textId in textIds },
            adaptiveUpdates = backup.adaptiveUpdates.filter { it.sessionId in sessionIds },
            // El estado del adaptativo, los niveles y el perfil no cuelgan de nada: son el estado del
            // lector. Entran enteros y la base ignora las claves que ya tenga.
            adaptiveStates = backup.adaptiveStates,
            levels = backup.levels,
            profiles = backup.profiles,
            // Como los trozos: sin su texto no hay qué resumir. Y una fila DONE que ya está no se pisa
            // —releer un trozo no lo reenvía al PC (docs/10 §145)—, que es cosa del `IGNORE`.
            summaries = backup.summaries.filter { it.textId in textIds },
        )
        val counted = Counted(
            duplicateTexts = duplicates,
            // Los que **entran** en curso, no los que trae el fichero: uno que ya estaba con ese mismo
            // identificador no lo escribe esta restauración y ya bloqueaba antes. Mismo criterio que
            // [duplicates].
            experimentsInProgress = backup.experiments.count {
                it.endedAt == null && it.id !in existing.experimentRunIds
            },
            // Sobre las que entran y no sobre las del fichero: una plaza que no entra ya se cuenta como
            // huérfana, y contarla también aquí diría dos veces la misma fila. Aquí **no** se descuenta
            // la que ya estuviera en la base, al contrario que arriba, y la diferencia tiene motivo: lo
            // que este número describe es un hecho que sigue siendo verdad de esta base —esa lectura no
            // está—, mientras que el de arriba describe lo que esta restauración añade.
            slotsWithMissingSession = slots.count { it.sessionId != null && it.sessionId !in sessionIds },
        )
        return Planned(
            kept,
            notices(backup, kept, counted, existing, currentDevice),
        )
    }

    private fun notices(
        backup: ExportData,
        kept: ExportData,
        counted: Counted,
        existing: ExistingKeys,
        currentDevice: String,
    ): List<RestoreNotice> {
        val deduped = dedupedOf(backup, existing)
        val orphans = orphansOf(backup, kept).mapValues { (tabla, fuera) -> fuera - (deduped[tabla] ?: 0) }
            .filterValues { it > 0 }
        val devices = backup.sessions.map { it.deviceModel }.filter { it.isNotBlank() }.toSet()
        return listOfNotNull(
            RestoreNotice.DuplicateTexts(counted.duplicateTexts).takeIf { counted.duplicateTexts > 0 },
            RestoreNotice.Orphans(orphans).takeIf { orphans.isNotEmpty() },
            RestoreNotice.AlreadyPresent(deduped).takeIf { deduped.isNotEmpty() },
            // El aviso lleva los modelos **ordenados**, no el conjunto tal como salió del volcado: es
            // lo que se va a enseñar y lo que se va a guardar en la marca, y las dos cosas tienen que
            // salir iguales dos veces con los mismos datos.
            RestoreNotice.DifferentDevice(devices.sorted(), currentDevice)
                .takeIf { devices.isNotEmpty() && devices != setOf(currentDevice) },
            // Los dos hechos de la v10 que no son «se dejó algo fuera» y que hay que contar igual: uno
            // porque bloquea el preregistro siguiente y el otro porque una plaza cumplida cuya lectura
            // no está aquí no se puede volver a leer. Los KDoc de los casos dicen lo que cada frase no
            // puede prometer.
            RestoreNotice.ExperimentsInProgress(counted.experimentsInProgress)
                .takeIf { counted.experimentsInProgress > 0 },
            RestoreNotice.SlotsWithMissingSession(counted.slotsWithMissingSession)
                .takeIf { counted.slotsWithMissingSession > 0 },
        )
    }

    /**
     * Las de las tres tablas de clave autogenerada que **ya están en la base**, que no es lo mismo
     * que quedarse huérfanas: ver [RestoreNotice.AlreadyPresent].
     */
    private fun dedupedOf(
        backup: ExportData,
        existing: ExistingKeys,
    ): Map<String, Int> = mapOf(
        "answers" to backup.answers.count { it.key() in existing.answerKeys },
        "events" to backup.events.count { it.blockId in existing.blockIdsWithEvents },
        "timing" to backup.timing.count { it.blockId in existing.blockIdsWithSamples },
    ).filterValues { it > 0 }

    private fun orphansOf(
        backup: ExportData,
        kept: ExportData,
    ): Map<String, Int> = mapOf(
        "sessions" to (backup.sessions.size - kept.sessions.size),
        "steps" to (backup.steps.size - kept.steps.size),
        "blocks" to (backup.blocks.size - kept.blocks.size),
        "segments" to (backup.segments.size - kept.segments.size),
        "events" to (backup.events.size - kept.events.size),
        "answers" to (backup.answers.size - kept.answers.size),
        "timing" to (backup.timing.size - kept.timing.size),
        "drills" to (backup.drills.size - kept.drills.size),
        "drillTrials" to (backup.drillTrials.size - kept.drillTrials.size),
        "fatigue" to (backup.fatigue.size - kept.fatigue.size),
        "probes" to (backup.probes.size - kept.probes.size),
        "textSegments" to (backup.textSegments.size - kept.textSegments.size),
        "adaptiveUpdates" to (backup.adaptiveUpdates.size - kept.adaptiveUpdates.size),
        // `experiments` no está, y no es un olvido: entra entero, así que la diferencia es siempre 0 y
        // una clave con un 0 aquí solo podría confundir. Es el mismo motivo por el que no están las
        // marcas de dispositivo ni las tres tablas del estado del lector.
        "experimentSlots" to (backup.experimentSlots.size - kept.experimentSlots.size),
        "transfers" to (backup.transfers.size - kept.transfers.size),
        // Las tres de la v11, en camelCase como las demás y como los campos de [ExportData]: la pantalla
        // imprime la clave tal cual, así que una clave distinta aquí saldría escrita distinta.
        "bookQuizzes" to (backup.bookQuizzes.size - kept.bookQuizzes.size),
        "bookQuizItems" to (backup.bookQuizItems.size - kept.bookQuizItems.size),
        "summaries" to (backup.summaries.size - kept.summaries.size),
    ).filterValues { it > 0 }

    /**
     * Los recuentos que **no** salen de comparar el tamaño de dos listas y que el informe tiene que
     * decir igual. Van juntos para que se cuenten donde están los conjuntos de «va a estar», que es una
     * sola vez y en [of]: recalcularlos en [notices] sería la misma regla escrita en dos sitios, y en
     * dos sitios se separan.
     */
    private data class Counted(
        val duplicateTexts: Int,
        val experimentsInProgress: Int,
        val slotsWithMissingSession: Int,
    )

    /** Lo que se escribirá, y lo que hay que contar de esta restauración con su motivo. */
    data class Planned(
        val write: ExportData,
        val notices: List<RestoreNotice>,
    )
}
