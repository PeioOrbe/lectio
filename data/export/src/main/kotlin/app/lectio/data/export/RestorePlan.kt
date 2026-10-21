package app.lectio.data.export

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.SegmentKind
import app.lectio.domain.RestoreNotice
import app.lectio.domain.SummaryPlanner

/**
 * Lo que la base ya tiene, que es contra lo que se detectan los conflictos (docs/03 §5).
 *
 * Solo las claves, no las filas: para decidir qué se escribe basta con saber qué existe, y leer las
 * filas enteras de una base con meses de entrenamiento para compararlas sería trabajo por nada.
 *
 * **De los textos y sus trozos no basta con la clave: hace falta saber cuál es el de aquí.** Un texto de
 * la copia con el mismo contenido y otro identificador —siempre los doce curados, que reciben un
 * identificador nuevo en cada instalación— se **enlaza** al de aquí en vez de tirarse, y para reescribir
 * lo que colgaba de él hay que saber a qué identificador apuntar ([textIdsByContentHash] y
 * [segmentIdsByKey]). Ver [RestorePlan].
 */
data class ExistingKeys(
    val textIds: Set<String> = emptySet(),
    /**
     * El otro criterio que pide docs/03 §5: el **mismo contenido** importado dos veces. De cada
     * `contentHash` que hay aquí, el identificador del texto que lo tiene. Es también a dónde van las
     * marcas del lector de un texto de la copia que no se puede enlazar: se anclan al cuerpo, y el mismo
     * `contentHash` es el mismo cuerpo ([RestorePlan]).
     */
    val textIdsByContentHash: Map<String, String> = emptyMap(),
    /**
     * Los trozos que hay aquí, por [textSegmentKey] —texto, tipo, orden y contenido—, con su
     * identificador. Es con lo que se decide si un texto de la copia con el mismo contenido se puede
     * enlazar: solo si **todos** sus trozos tienen aquí uno igual.
     */
    val segmentIdsByKey: Map<String, String> = emptyMap(),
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
    /**
     * Lo que la fuerza ya tiene en `strength.db` (fase 12): sus sesiones, porque todo lo de una sesión entra con ella y
     * solo con ella, así que de ellas depende qué series, reps y dudas de la copia se escriben; y esas series, reps y
     * dudas, porque de una sesión que ya está lo de la copia que también está aquí es «ya presente» y lo que no, no se
     * escribe y se cuenta aparte ([StrengthRestorePlan], [RestoreNotice.StrengthRowsNotApplied]). Lo llena el
     * importador con `StrengthBackup.keys()`; si no lo llenara, lo de una sesión que ya está saldría como huérfano, y
     * con solo las sesiones, todo lo suyo como no escrito. Lo vigilan dos tests del importador.
     */
    val strength: StrengthKeys = StrengthKeys(),
)

/**
 * La clave con la que se reconoce una respuesta ya escrita. **Tiene que coincidir exactamente con la
 * que construye `AnswerDao.answerKeys`**: si las dos formas se separaran, la comparación dejaría de
 * encontrar nada y cada restauración duplicaría todas las respuestas.
 */
internal fun AnswerRecord.key(): String = "$sessionId|$questionId|${delayBucket.name}|${stepIndex ?: -1}"

/**
 * La clave con la que se reconoce un trozo de texto al enlazar un texto de la copia con el de aquí:
 * `"textId|kind|orderIndex|contentHash"`. **La arman igual quien lee la base (`RoomDataImporter`) y el
 * plan**, y por eso es una sola función: si las dos formas se separaran, ningún texto se enlazaría y
 * todo lo de los curados volvería a caerse en cascada sin que nada fallara.
 *
 * El `textId` es el **de aquí**: lo que se pregunta es si el texto de aquí tiene un trozo del mismo tipo,
 * en el mismo orden y con el mismo contenido que uno de la copia.
 */
fun textSegmentKey(
    textId: String,
    kind: SegmentKind,
    orderIndex: Int,
    contentHash: String,
): String = "$textId|${kind.name}|$orderIndex|$contentHash"

/**
 * Qué se va a escribir de un volcado y qué no (docs/03 §5).
 *
 * **Una restauración no es una fusión, y esa es la decisión de fondo.** Nunca se reescribe una fila
 * que ya está: los datos del usuario son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3)
 * y una fila que vuelve de una copia **no es más reciente** que la que hay, es más vieja. Así que lo
 * que ya existe se queda como está y lo que falta se añade; nada se pisa.
 *
 * De eso se encarga la base, con `IGNORE` en cada inserción: una clave repetida no se escribe y no
 * es un error.
 *
 * **Y por lo mismo, lo que se borró aquí después de hacer la copia vuelve.** Ni la base ni el volcado
 * guardan qué se borró —no hay lápidas—, así que para este plan «falta» y «se quitó» son lo mismo: una
 * fila que la copia trae y la base no tiene se añade. Pasa con lo que el lector borra de verdad: un
 * marcador o un subrayado quitado (`bookmark` y `highlight`, que se borran sin dejar rastro) y un texto
 * sin sesiones borrado de la biblioteca. Restaurar una copia de antes los vuelve a poner, con su nota, y
 * el informe los cuenta como escritos igual que a una fila que de verdad faltaba: no los distingue. Es un
 * límite conocido y no un descuido; quitarlo pediría guardar cada borrado y llevarlo en el volcado.
 *
 * Lo que la base **no** puede decidir sola es lo que hay aquí:
 *
 *  1. **El mismo texto con otro identificador.** `contentHash` no es clave primaria, así que un
 *     `IGNORE` lo dejaría entrar y la biblioteca acabaría con dos veces el mismo texto. Ese texto no se
 *     escribe: **se enlaza** al de aquí si se puede, y si no se cae (abajo).
 *  2. **La integridad de lo que cuelga.** Si un texto no entra ni se enlaza, sus trozos y las sesiones
 *     que lo leyeron tampoco pueden entrar: apuntarían a algo que no existe.
 *
 * **El enlace es el caso normal, no el raro.** Los doce textos curados reciben un identificador nuevo en
 * cada instalación y se cargan al arrancar, antes de que se pueda restaurar nada, así que restaurar en un
 * móvil nuevo encuentra **siempre** los doce con el mismo contenido y otro identificador. Tirar lo que
 * colgaba de ellos —sesiones, pasos, pruebas de transferencia, conjuntos, resúmenes y cuestionarios— era
 * perder meses de entrenamiento (CLAUDE.md, regla 3), y además dejaba los conjuntos curados como «sin
 * usar» y los reservados de la línea base como «sin leer» (regla 8). Un texto de la copia se enlaza solo
 * si **todos** sus trozos encuentran aquí uno del mismo tipo, en el mismo orden y con el mismo contenido
 * ([textSegmentKey]): **todo o nada por texto**, y un texto sin ningún trozo en la copia no se enlaza,
 * porque no hay nada con qué comprobarlo. Un curado coincide siempre; un PDF reimportado, si se troceó
 * igual. Entonces cada referencia de la copia a ese texto o a sus trozos se reescribe con los
 * identificadores de aquí **antes de filtrar**, y el texto y los trozos de la copia no se escriben. Los
 * identificadores de los conjuntos de preguntas no cambian: los curados salen de su contenido y no del
 * identificador del texto, y los del libro llevan el identificador viejo dentro de su versión como
 * nombre, no como referencia. El de cada fila de la cola del modelo del PC sí se rehace
 * ([SummaryPlanner.idOf]), porque lleva el texto dentro y es lo que hace chocar dos veces la misma unidad.
 *
 * **Enlazar no es fundir.** De un texto enlazado se queda la fila de aquí entera: lo que la copia decía
 * de **la ficha** —cuándo se abrió por última vez (`lastOpenedAt`), si estaba quitado (`removedAt`), un
 * género cambiado a mano— no se toma, porque una restauración no elige entre dos fichas (ver arriba). Lo
 * que sí queda bien es lo que sale de las lecturas, como cuándo se leyó por última vez, porque sale de
 * los pasos y los pasos sí entran.
 *
 * El corte es **en cascada** y por eso va en un solo sitio: un texto que se cae arrastra sus
 * segmentos, sus sesiones, los pasos y fragmentos de esas sesiones, y las respuestas, sondas, partes
 * de fatiga y pruebas de transferencia que colgaban de ellas. Se cae solo el que tiene aquí el mismo
 * contenido con otro identificador y unos trozos que no coinciden ([RestoreNotice.DuplicateTexts]), y con
 * una excepción: sus marcas del lector no se caen, pasan al texto de aquí (abajo).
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
 *
 * **Las dos de la v12 también cuelgan de su texto** (fase 11, G594): `bookmark` y `highlight`, las marcas
 * del lector cómodo, tienen `textId` como clave ajena con CASCADE, así que una marca cuyo texto no va a
 * estar haría fallar la transacción entera; se queda fuera y se cuenta. Con un texto **enlazado** se
 * reescribe su `textId` y nada más: sus offsets son del cuerpo entero, y enlazar exige el mismo contenido
 * —el mismo `contentHash` y todos los trozos iguales—, así que apuntan al mismo sitio en el texto de aquí.
 * El reenlace reescribe también el capítulo de un cuestionario de capítulo (`book_quiz.chapterSegmentId`,
 * G595), que es un identificador de trozo de esta instalación como los demás.
 *
 * **Y con un texto que no se puede enlazar, también**: es la única excepción a la cascada. Lo que exige que
 * todos los trozos coincidan es lo que nombra un trozo —una sesión, un paso, un conjunto, un cuestionario de
 * capítulo—, porque un `segmentId` de la copia no significa nada en otro troceo. Una marca no nombra ningún
 * trozo: su ancla es un offset del cuerpo entero, y `contentHash` es la huella del cuerpo, así que con el
 * mismo `contentHash` el offset apunta al mismo sitio aquí, troceado como esté. Tirarla perdería notas que
 * no se pueden rehacer (regla 3) con un ancla que seguía valiendo. Así que su `textId` pasa al texto de aquí
 * con ese contenido aunque el resto de lo que colgaba se caiga. No se cuentan como huérfanas porque no lo
 * son, y no hay recuento aparte: entran, y el informe las cuenta como escritas, o como saltadas si ya
 * estaban con el mismo identificador.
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
        // Primero el enlace, y sobre la copia ya reescrita todo lo demás: así la cascada de abajo ve las
        // referencias apuntando a los textos de aquí y no tiene que saber nada del enlace.
        val links = linksOf(backup, existing)
        val source = links.applyTo(backup)
        // Ni los enlazados ni los que se caen por duplicados se escriben: los dos tienen ya su contenido
        // aquí. Con el mismo id tampoco, y el `IGNORE` lo habría ignorado igual.
        val texts = source.texts.filterNot { it.contentHash in existing.textIdsByContentHash }

        // A partir de aquí, «va a estar» significa: o se importa ahora, o ya estaba.
        val textIds = texts.map { it.id }.toSet() + existing.textIds + existing.textIdsByContentHash.values
        val sessions = source.sessions.filter { it.textId == null || it.textId in textIds }
        val sessionIds = sessions.map { it.id }.toSet() + existing.sessionIds
        val blocks = source.blocks.filter { it.sessionId in sessionIds }
        val blockIds = blocks.map { it.id }.toSet() + existing.blockIds
        val drills = source.drills.filter { it.sessionId == null || it.sessionId in sessionIds }
        val drillIds = drills.map { it.id }.toSet() + existing.drillIds
        val sets = source.questions.map { it.second }.distinctBy { it.id }
        val setIds = sets.map { it.id }.toSet() + existing.questionSetIds
        // Los experimentos entran enteros (más abajo), así que «va a estar» son todos los del fichero
        // más los que ya hubiera. La plaza los necesita: su `runId` es clave ajena.
        val runIds = source.experiments.map { it.id }.toSet() + existing.experimentRunIds
        val slots = source.experimentSlots.filter { it.runId in runIds }
        // El cuestionario del libro (v11) cuelga de su texto, y sus preguntas de él: la misma cascada.
        val bookQuizzes = source.bookQuizzes.filter { it.textId in textIds }
        val bookQuizIds = bookQuizzes.map { it.id }.toSet() + existing.bookQuizIds

        // La fuerza (fase 12) tiene su propio plan: no comparte ninguna clave con la lectura.
        val strength = StrengthRestorePlan.of(source.strength, existing.strength)
        val kept = ExportData(
            strength = strength.write,
            sessions = sessions,
            // También por su propio texto: una sesión con plan tiene `textId` nulo —lo nombran sus
            // pasos—, así que sin esto entraría con pasos apuntando a un texto que no se importó, y
            // `session_step` no tiene clave ajena sobre `text` que lo impida.
            steps = source.steps.filter {
                it.sessionId in sessionIds && (it.textId == null || it.textId in textIds)
            },
            blocks = blocks,
            segments = source.segments.filter { it.blockId in blockIds },
            events = source.events.filter { it.blockId in blockIds && it.blockId !in existing.blockIdsWithEvents },
            questions = source.questions.filter { it.second.id in setIds },
            // Una a una contra las que hay: `answer` tiene clave autogenerada y volver a insertar
            // una duplicaría la respuesta, que es lo que echaría a perder una comprensión recalculada.
            answers = source.answers.filter { it.sessionId in sessionIds && it.key() !in existing.answerKeys },
            timing = source.timing.filter { it.blockId in blockIds && it.blockId !in existing.blockIdsWithSamples },
            drills = drills,
            drillTrials = source.drillTrials.filter { it.drillResultId in drillIds },
            fatigue = source.fatigue.filter { it.sessionId in sessionIds },
            probes = source.probes.filter { it.originSessionId in sessionIds },
            texts = texts,
            // Las marcas de cambio de dispositivo entran **enteras y sin filtrar** (docs/10 §25d): no
            // cuelgan de ninguna sesión ni de ningún texto, son hechos del historial del lector. Lo
            // que evita el duplicado que teme docs/03 §5 es la clave primaria —el instante— con el
            // `IGNORE` de la inserción: una marca que ya está no se reescribe y no se cuenta dos
            // veces. Filtrarlas aquí además sería la misma regla en dos sitios.
            discontinuities = source.discontinuities,
            // Un experimento no cuelga de ninguna sesión ni de ningún texto: es un hecho del historial
            // del lector, como las marcas de arriba y el estado del adaptativo. Entra entero y la base
            // ignora los identificadores que ya tenga. Filtrarlo por sus sesiones sería peor que
            // perderlo: dejaría el preregistro fuera y con él lo único que distingue una predicción de
            // un comentario escrito después (docs/08 §2).
            experiments = source.experiments,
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
            transfers = source.transfers.filter { it.sessionId in sessionIds && it.textId in textIds },
            // Por su texto: pregunta por lo leído de él, y sin él no hay de qué. Un cuestionario que ya
            // estaba y entregado no se reabre con la copia: lo ignora la base, no este plan.
            bookQuizzes = bookQuizzes,
            // Por su cuestionario y solo por él: `quizId` es clave ajena con CASCADE, así que una pregunta
            // sin su cuestionario haría fallar la inserción y con ella la transacción entera.
            bookQuizItems = source.bookQuizItems.filter { it.quizId in bookQuizIds },
            textSegments = source.textSegments.filter { it.textId in textIds },
            // Las marcas del lector cómodo (v12), por su texto y solo por él: `textId` es clave ajena con
            // CASCADE, y una marca sin su texto haría fallar la inserción y con ella la transacción entera.
            // No cuelgan de ninguna sesión: un marcador dice «aquí» en el libro, no en una lectura. Las de
            // un texto que no se pudo enlazar ya nombran aquí el de su contenido (`Links.applyTo`).
            bookmarks = source.bookmarks.filter { it.textId in textIds },
            highlights = source.highlights.filter { it.textId in textIds },
            adaptiveUpdates = source.adaptiveUpdates.filter { it.sessionId in sessionIds },
            // El estado del adaptativo, los niveles y el perfil no cuelgan de nada: son el estado del
            // lector. Entran enteros y la base ignora las claves que ya tenga.
            adaptiveStates = source.adaptiveStates,
            levels = source.levels,
            profiles = source.profiles,
            // Como los trozos: sin su texto no hay qué resumir. Y una fila DONE que ya está no se pisa
            // —releer un trozo no lo reenvía al PC (docs/10 §145)—, que es cosa del `IGNORE`.
            summaries = source.summaries.filter { it.textId in textIds },
        )
        val counted = Counted(
            duplicateTexts = links.unlinkable,
            // Los enlazados, entre o no algo de ellos: restaurar dos veces el mismo fichero los vuelve a
            // enlazar sin escribir nada, y por eso el aviso dice que nada se pierde y no que algo entre.
            textsRelinked = links.textRemap.size,
            // Los que **entran** en curso, no los que trae el fichero: uno que ya estaba con ese mismo
            // identificador no lo escribe esta restauración y ya bloqueaba antes. Mismo criterio que los
            // textos duplicados, que tampoco cuentan el que ya estaba con el mismo identificador.
            experimentsInProgress = source.experiments.count {
                it.endedAt == null && it.id !in existing.experimentRunIds
            },
            // Sobre las que entran y no sobre las del fichero: una plaza que no entra ya se cuenta como
            // huérfana, y contarla también aquí diría dos veces la misma fila. Aquí **no** se descuenta
            // la que ya estuviera en la base, al contrario que arriba, y la diferencia tiene motivo: lo
            // que este número describe es un hecho que sigue siendo verdad de esta base —esa lectura no
            // está—, mientras que el de arriba describe lo que esta restauración añade.
            slotsWithMissingSession = slots.count { it.sessionId != null && it.sessionId !in sessionIds },
            // Los de la fuerza los contó su propio plan, con sus claves (`StrengthTables`).
            strengthAlreadyPresent = strength.alreadyPresent,
            strengthOrphans = strength.orphans,
            strengthNotApplied = strength.notApplied,
            strengthNotAppliedSessions = strength.notAppliedSessions,
        )
        return Planned(
            kept,
            // Contra la copia ya enlazada y no contra el fichero: los trozos de un texto enlazado no se
            // escriben porque ya están aquí, y contarlos como huérfanos afirmaría una pérdida que no hubo.
            notices(source, kept, counted, existing, currentDevice),
        )
    }

    private fun notices(
        backup: ExportData,
        kept: ExportData,
        counted: Counted,
        existing: ExistingKeys,
        currentDevice: String,
    ): List<RestoreNotice> {
        // Las de la fuerza se suman con sus propias claves: no comparten ninguna con las de la lectura.
        val deduped = dedupedOf(backup, existing) + counted.strengthAlreadyPresent
        val orphans = orphansOf(backup, kept).mapValues { (tabla, fuera) -> fuera - (deduped[tabla] ?: 0) }
            .filterValues { it > 0 } + counted.strengthOrphans
        // **Solo las sesiones de la lectura**, a propósito (docs/09 G794): este aviso acaba en una marca de
        // discontinuidad de la lectura —el corte en sus series y la propuesta de remedir la línea base—, y unas
        // sesiones de fuerza de otro dispositivo no dicen nada de la pantalla ni del reloj con que se leyó. Cada sesión
        // de fuerza ya guarda su `deviceModel`.
        val devices = backup.sessions.map { it.deviceModel }.filter { it.isNotBlank() }.toSet()
        return listOfNotNull(
            RestoreNotice.DuplicateTexts(counted.duplicateTexts).takeIf { counted.duplicateTexts > 0 },
            RestoreNotice.TextsRelinked(counted.textsRelinked).takeIf { counted.textsRelinked > 0 },
            RestoreNotice.Orphans(orphans).takeIf { orphans.isNotEmpty() },
            RestoreNotice.AlreadyPresent(deduped).takeIf { deduped.isNotEmpty() },
            // Al lado de «ya estaban» y no dentro: de una sesión de fuerza que ya está, lo de la copia que aquí no está
            // tampoco se escribe, y decir de ello que ya estaba sería falso (ver el KDoc del caso).
            RestoreNotice.StrengthRowsNotApplied(counted.strengthNotAppliedSessions, counted.strengthNotApplied)
                .takeIf { counted.strengthNotAppliedSessions > 0 },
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
        // Las dos de la v12, con las mismas claves que los campos de [ExportData].
        "bookmarks" to (backup.bookmarks.size - kept.bookmarks.size),
        "highlights" to (backup.highlights.size - kept.highlights.size),
    ).filterValues { it > 0 }

    /**
     * Qué textos de la copia se enlazan con uno de aquí y con qué identificadores (ver el KDoc de la
     * clase). Candidato es el texto con un `contentHash` que aquí tiene **otro** identificador y cuyo
     * identificador no está aquí: con el mismo id el `IGNORE` ya hace lo correcto, y anunciarlo sería
     * decir algo falso de la biblioteca —el caso más frecuente: restaurar dos veces—.
     *
     * Se enlaza si **todos** sus trozos de la copia encuentran aquí uno con la misma [textSegmentKey], y
     * tiene al menos uno; si no, cuenta en [Links.unlinkable] y sigue el camino de la cascada, menos sus
     * marcas, que van al texto de aquí con su contenido ([Links.unlinkableRemap]).
     */
    private fun linksOf(
        backup: ExportData,
        existing: ExistingKeys,
    ): Links {
        val segmentsByText = backup.textSegments.groupBy { it.textId }
        val textRemap = mutableMapOf<String, String>()
        val segmentRemap = mutableMapOf<String, String>()
        val unlinkableRemap = mutableMapOf<String, String>()
        backup.texts.forEach { text ->
            val here = existing.textIdsByContentHash[text.contentHash]
            if (here == null || here == text.id || text.id in existing.textIds) return@forEach
            val own = segmentsByText[text.id].orEmpty()
            val found = own.mapNotNull { segment ->
                val key = textSegmentKey(here, segment.kind, segment.orderIndex, segment.contentHash)
                existing.segmentIdsByKey[key]?.let { segment.id to it }
            }
            if (own.isNotEmpty() && found.size == own.size) {
                textRemap[text.id] = here
                segmentRemap += found
            } else {
                unlinkableRemap[text.id] = here
            }
        }
        return Links(textRemap, segmentRemap, unlinkableRemap)
    }

    /**
     * Los textos enlazados (de la copia a aquí), sus trozos (ídem) y los que tenían el mismo contenido con
     * otro identificador y no se pudieron enlazar, con el identificador de aquí que tiene ese contenido.
     *
     * @property unlinkableRemap solo lo usan las marcas del lector: se anclan al cuerpo y no a los trozos
     *  (ver el KDoc de [RestorePlan]). Todo lo demás de esos textos sigue la cascada con su id de la copia.
     */
    private data class Links(
        val textRemap: Map<String, String>,
        val segmentRemap: Map<String, String>,
        val unlinkableRemap: Map<String, String>,
    ) {
        /** Cuántos tenían el mismo contenido con otro identificador y no se pudieron enlazar. */
        val unlinkable: Int get() = unlinkableRemap.size

        private fun text(id: String): String = textRemap[id] ?: id

        private fun segment(id: String): String = segmentRemap[id] ?: id

        /**
         * El texto de aquí de una marca: el enlazado, o el que tiene su contenido aunque no se haya podido
         * enlazar. Una marca no nombra ningún trozo, así que no le hace falta que coincidan.
         */
        private fun anchoredText(id: String): String = textRemap[id] ?: unlinkableRemap[id] ?: id

        /**
         * La copia con cada referencia a un texto enlazado o a sus trozos reescrita con los identificadores
         * de aquí, y **sin** el texto ni los trozos de la copia, que ya están aquí. Son todas las columnas
         * que nombran un texto o un trozo (`core/model`): las respuestas, las sondas, la fatiga, los
         * fragmentos y el registro del adaptativo no nombran ninguno.
         *
         * Las marcas son lo único que se reescribe también con un texto que **no** se pudo enlazar
         * ([anchoredText]). Sus offsets no se tocan en ningún caso: son del cuerpo entero, y los dos caminos
         * exigen el mismo contenido, así que el mismo offset es el mismo sitio aquí.
         */
        fun applyTo(backup: ExportData): ExportData {
            if (textRemap.isEmpty() && unlinkableRemap.isEmpty()) return backup
            return backup.copy(
                texts = backup.texts.filterNot { it.id in textRemap },
                textSegments = backup.textSegments.filterNot { it.textId in textRemap },
                sessions = backup.sessions.map {
                    it.copy(textId = it.textId?.let(this::text), segmentId = it.segmentId?.let(this::segment))
                },
                steps = backup.steps.map {
                    it.copy(textId = it.textId?.let(this::text), segmentId = it.segmentId?.let(this::segment))
                },
                questions = backup.questions.map { (question, set) ->
                    question to set.copy(segmentId = set.segmentId?.let(this::segment))
                },
                experimentSlots = backup.experimentSlots.map {
                    it.copy(textId = text(it.textId), segmentId = segment(it.segmentId))
                },
                transfers = backup.transfers.map {
                    it.copy(
                        textId = text(it.textId),
                        segmentId = segment(it.segmentId),
                        referenceSegmentId = it.referenceSegmentId?.let(this::segment),
                    )
                },
                // El id de la fila lleva el texto dentro y es lo que hace chocar dos veces la misma unidad:
                // con el viejo, la fila de la copia no chocaría con la que esta instalación ya tuviera.
                summaries = backup.summaries.map { row ->
                    val here = textRemap[row.textId]
                    row.copy(
                        id = here?.let { SummaryPlanner.idOf(it, row.level, row.orderIndex) } ?: row.id,
                        textId = here ?: row.textId,
                        segmentId = row.segmentId?.let(this::segment),
                    )
                },
                // El capítulo de uno de capítulo (v12) es un trozo de esta instalación como cualquier otro: sin
                // reescribirlo, el cuestionario apuntaría a un capítulo que aquí no existe y no saldría nunca
                // como el abierto de ese capítulo.
                bookQuizzes = backup.bookQuizzes.map {
                    it.copy(textId = text(it.textId), chapterSegmentId = it.chapterSegmentId?.let(this::segment))
                },
                bookQuizItems = backup.bookQuizItems.map {
                    it.copy(
                        chapterSegmentId = it.chapterSegmentId?.let(this::segment),
                        evidenceSegmentId = it.evidenceSegmentId?.let(this::segment),
                    )
                },
                bookmarks = backup.bookmarks.map { it.copy(textId = anchoredText(it.textId)) },
                highlights = backup.highlights.map { it.copy(textId = anchoredText(it.textId)) },
            )
        }
    }

    /**
     * Los recuentos que **no** salen de comparar el tamaño de dos listas y que el informe tiene que
     * decir igual. Van juntos para que se cuenten donde están los conjuntos de «va a estar», que es una
     * sola vez y en [of]: recalcularlos en [notices] sería la misma regla escrita en dos sitios, y en
     * dos sitios se separan.
     */
    private data class Counted(
        val duplicateTexts: Int,
        val textsRelinked: Int,
        val experimentsInProgress: Int,
        val slotsWithMissingSession: Int,
        /**
         * Las series, reps y dudas de la fuerza de una sesión que ya está aquí y que también están aquí, por tabla
         * (`StrengthRestorePlan`).
         */
        val strengthAlreadyPresent: Map<String, Int>,
        /** Las de la fuerza que no tienen dónde colgar, por tabla (`StrengthRestorePlan`). */
        val strengthOrphans: Map<String, Int>,
        /** Las de una sesión de fuerza que ya está y que aquí no están, por tabla: no se escriben. */
        val strengthNotApplied: Map<String, Int>,
        /** Cuántas sesiones de fuerza que ya estaban traían alguna de [strengthNotApplied]. */
        val strengthNotAppliedSessions: Int,
    )

    /** Lo que se escribirá, y lo que hay que contar de esta restauración con su motivo. */
    data class Planned(
        val write: ExportData,
        val notices: List<RestoreNotice>,
    )
}
