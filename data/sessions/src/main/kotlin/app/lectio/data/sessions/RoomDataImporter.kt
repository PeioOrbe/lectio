package app.lectio.data.sessions

import androidx.room.withTransaction
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.StrengthDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.database.entity.DeviceDiscontinuityEntity
import app.lectio.data.export.BackupParse
import app.lectio.data.export.BackupRefusal
import app.lectio.data.export.DeviceDiscontinuityRecord
import app.lectio.data.export.ExistingKeys
import app.lectio.data.export.ExportData
import app.lectio.data.export.FullJsonReader
import app.lectio.data.export.RestorePlan
import app.lectio.data.export.StrengthBackup
import app.lectio.data.export.StrengthTables
import app.lectio.data.export.textSegmentKey
import app.lectio.data.library.toEntity
import app.lectio.domain.DataImporter
import app.lectio.domain.RestoreNotice
import app.lectio.domain.RestoreReport
import app.lectio.domain.TextBodyStore
import java.time.Clock
import java.time.Instant

/**
 * [DataImporter] sobre las dos bases (docs/03 §5): lee un `lectio-full.json` y escribe lo que la base
 * no tenga.
 *
 * **Todo `lectio.db` va en una transacción.** Una restauración a medias deja la base peor que antes:
 * con la mitad de las sesiones y sin sus respuestas, las medias salen mal y nadie sabría por qué. Si
 * algo falla, no se escribe nada.
 *
 * **`strength.db` va en su propia transacción, que envuelve la de `lectio.db`** (fase 12, docs/09 G768): primero se
 * escribe la fuerza y la lectura va la última, dentro. Si la de la lectura lanza, la de la fuerza se deshace; si la de
 * la fuerza lanza, la de la lectura no llega a empezar. Así «no se ha escrito nada» sigue siendo verdad si algo falla.
 * Queda una ventana —entre el `commit` de la lectura y el de la fuerza— que solo cerraría una transacción entre dos
 * ficheros, y se dice.
 *
 * **`timing.db` no puede ir dentro**, y eso hay que decirlo: es otro fichero y Room no abarca las dos
 * en una transacción. Las muestras se escriben después, y si fallaran quedaría `lectio.db` restaurada
 * sin ellas. Es la pérdida menos grave que hay —las muestras son el volumen y no son irreemplazables,
 * porque los agregados de cada fragmento están en `lectio.db` (docs/03 §5.1)— y por eso van últimas.
 *
 * **El orden importa** y no es el de las tablas: lo fijan las claves ajenas. Primero los textos y sus
 * trozos, porque de ellos cuelgan las sesiones y **las marcas del lector cómodo** (v12), que van justo
 * detrás porque su `textId` es clave ajena con CASCADE; luego los conjuntos de preguntas antes que sus ítems
 * y que las respuestas; detrás de ellos la cola del modelo del PC y **los cuestionarios del libro antes
 * que sus preguntas**, porque `book_quiz_item.quizId` es clave ajena con CASCADE; **los experimentos
 * antes que sus plazas**, por lo mismo con `experiment_slot.runId`; y al final el estado del
 * adaptativo, los niveles y el perfil, que no cuelgan de nada.
 *
 * **Un volcado de la v10 o de la v11 también entra** (fases 9 y 11): `FullJsonReader` lo sube, salto a
 * salto, con los mismos valores que las migraciones de la base —`pageMap` a `"UNKNOWN"` en los PDF, ninguna
 * continuación terminada, ninguna tanda, ninguna serie, todos los cuestionarios del libro, la configuración
 * congelada con su centinela de «no se registró» y las tablas nuevas vacías— y aquí llega como uno de la
 * v12. Cualquier otra versión se sigue rechazando.
 *
 * **Y escribe una fila que no viene del volcado**: la marca de discontinuidad por cambio de
 * dispositivo (docs/10 §25d), cuando el volcado trae sesiones de otro móvil. Ver [markDiscontinuity].
 * Las marcas que **sí** vienen del volcado se restauran como cualquier otra tabla, y las dos cosas se
 * cuentan aparte: sin las del fichero, restaurar en un tercer móvil perdería los cortes anteriores.
 *
 * **Nada de lo que informa va en español.** Lo que sale de aquí son casos de [RestoreNotice], que es
 * de `:domain`, y la pantalla pone las cadenas en los dos idiomas. Antes se componían aquí las frases
 * y un móvil con el sistema en inglés las leía en español: la guarda del build que exige las mismas
 * claves en `values/` y `values-en/` no ve una cadena embebida en Kotlin, porque no hay clave que
 * comparar.
 *
 * @param clock de dónde sale la fecha de esa marca. Lleva valor por defecto porque es lo único que
 *  necesita un reloj aquí y así el módulo de Hilt puede seguir construyendo esta clase sin pasarlo;
 *  quien quiera un reloj de pruebas lo inyecta.
 */
class RoomDataImporter(
    private val lectio: LectioDatabase,
    private val timingDb: TimingDatabase,
    /** La fuerza (fase 12), por su puerto: `strength.db` es de `:data:strength` (G775). Sin valor por defecto. */
    private val strength: StrengthBackup,
    private val bodies: TextBodyStore,
    private val currentDevice: String,
    private val clock: Clock = Clock.systemUTC(),
) : DataImporter {

    override suspend fun restore(json: String): RestoreReport {
        val parsed = FullJsonReader.parse(json, LectioDatabase.VERSION, StrengthDatabase.VERSION)
        if (parsed is BackupParse.Failed) throw BackupRefusedException(parsed.refusal)
        val backup = (parsed as BackupParse.Ok).backup.data
        val planned = RestorePlan.of(backup, existingKeys(), currentDevice)
        val deviceChange = planned.notices.filterIsInstance<RestoreNotice.DifferentDevice>().firstOrNull()
        val written = write(planned.write, deviceChange)
        return RestoreReport(
            written = written.counts.filterValues { it > 0 },
            skipped = skipped(planned.write, written.counts).filterValues { it > 0 },
            notices = planned.notices +
                listOfNotNull(
                    missingBodies(planned.write),
                    RestoreNotice.ProfileNotOverwritten.takeIf { written.profileKept },
                    discontinuity(deviceChange, written.discontinuityAt),
                ),
        )
    }

    /** Las claves que ya hay, que es contra lo que el plan detecta los conflictos. */
    private suspend fun existingKeys(): ExistingKeys {
        val texts = lectio.textDao().allForExport()
        return ExistingKeys(
            textIds = texts.map { it.id }.toSet(),
            // De cada contenido, el texto de aquí que lo tiene, y de cada trozo, su identificador por la
            // misma clave que arma el plan: con las dos, un texto de la copia con el mismo contenido y otro
            // identificador —los curados, siempre— se enlaza con el de aquí en vez de caerse con todo lo
            // que colgaba de él (`RestorePlan`). Las retiradas cuentan: su contenido sigue aquí.
            textIdsByContentHash = texts.associate { it.contentHash to it.id },
            segmentIdsByKey = lectio.textDao().allSegmentsForExport().associate {
                textSegmentKey(it.textId, it.kind, it.orderIndex, it.contentHash) to it.id
            },
            sessionIds = lectio.sessionDao().allForExport().map { it.id }.toSet(),
            blockIds = lectio.blockDao().allForExport().map { it.id }.toSet(),
            drillIds = lectio.drillDao().allForExport().map { it.id }.toSet(),
            questionSetIds = lectio.questionDao().allSetsForExport().map { it.id }.toSet(),
            // Las tres tablas de clave autogenerada, comparadas contra lo que hay de verdad. La de
            // timing se lee de `timing.db`, que es otro fichero y otra política de respaldo: por eso
            // no vale mirar si el fragmento existe en `lectio.db`.
            answerKeys = lectio.answerDao().answerKeys().toSet(),
            blockIdsWithEvents = lectio.blockDao().blockIdsWithEvents().toSet(),
            blockIdsWithSamples = timingDb.timingDao().blockIdsWithSamples().toSet(),
            // Los experimentos que ya hay, que el plan necesita para **dos** cosas y no una: una plaza
            // entra si su experimento va a estar, y «ya presente» solo se sabe mirando esto; y un
            // experimento en curso que ya estaba con este mismo identificador no lo escribe esta
            // restauración, así que no se cuenta como que entra. `ExistingKeys` le da valor por defecto
            // vacío para no romper a quien ya la construye, así que **no hay guarda que obligue a pasar
            // esta línea**: sin ella una plaza cuyo experimento solo está en la base se descartaría como
            // huérfana (informe de la capa C).
            experimentRunIds = lectio.experimentDao().allRunsForExport().map { it.id }.toSet(),
            // Lo mismo con el cuestionario del libro (v11): una pregunta entra si su cuestionario va a
            // estar, y «ya estaba» cuenta. Tampoco hay guarda que obligue a pasar esta línea.
            bookQuizIds = lectio.bookQuizDao().allQuizzesForExport().map { it.id }.toSet(),
            // Lo que la fuerza ya tiene (fase 12): sus sesiones, porque todo lo de una sesión entra con ella y solo con
            // ella; y sus series, reps y dudas, porque de una sesión que ya está, lo de la copia que también está aquí
            // es «ya presente» y lo que no, no se escribe y se dice aparte. Sin esta línea lo de una sesión que ya está
            // saldría como huérfano; con solo las sesiones, todo lo suyo como no escrito aunque estuviera. Tampoco hay
            // guarda de compilación: la vigilan dos tests de `RoomDataImporterTest`.
            strength = strength.keys(),
        )
    }

    /**
     * Escribe y cuenta. Cada inserción devuelve un `rowId` por fila y **-1 por cada una que ya
     * estaba**, así que las escritas se cuentan sin leer la tabla antes ni fiarse de nada.
     *
     * Tres bases y tres pasos, en este orden (G768): la fuerza, y dentro de su transacción la de la lectura
     * ([writeLectio]); y después, fuera de las dos, las muestras de `timing.db`.
     */
    private suspend fun write(
        data: ExportData,
        deviceChange: RestoreNotice.DifferentDevice?,
    ): Written {
        var estado = StateWrite(emptyMap(), skippedBecauseInUse = false)
        var marcado: Instant? = null
        var cuentasFuerza: Map<String, Int> = emptyMap()
        // La fuerza primero y la lectura la última, **dentro** de la transacción de la fuerza (G768): si la de la
        // lectura lanza, la de la fuerza se deshace con ella.
        val enBase = strength.withinTransaction {
            cuentasFuerza = strength.write(data.strength)
            writeLectio(data, deviceChange) { stateWrite, marca ->
                estado = stateWrite
                marcado = marca
            }
        }
        // Fuera de la transacción a la fuerza: `timing.db` es otro fichero. Ver el KDoc de la clase.
        // La fecha de poda de cada muestra es el `endedAt` de su fragmento: el volcado no la trae
        // porque no es un dato de la presentación, y así se recupera exacta en vez de inventarse.
        val finDeFragmento = data.blocks.associate { it.id to it.endedAt }
        val timing = timingDb.timingDao()
            .restoreSamples(
                data.timing.mapNotNull { muestra ->
                    finDeFragmento[muestra.blockId]?.let { muestra.toRestoredEntity(it) }
                },
            )
            .inserted()
        return Written(enBase + ("timing" to timing) + cuentasFuerza, estado.skippedBecauseInUse, marcado)
    }

    /**
     * La transacción de `lectio.db`, tal como era antes de la fase 12; ahora la llama [write] dentro de la de la
     * fuerza. Devuelve los recuentos por tabla y le pasa a [report] lo que hay que contar del estado y de la marca.
     */
    @Suppress("LongMethod") // una línea por tabla, y el ORDEN entre ellas es el contrato
    private suspend fun writeLectio(
        data: ExportData,
        deviceChange: RestoreNotice.DifferentDevice?,
        report: (StateWrite, Instant?) -> Unit,
    ): Map<String, Int> {
        var estado = StateWrite(emptyMap(), skippedBecauseInUse = false)
        var marcado: Instant? = null
        val enBase = lectio.withTransaction {
            estado = stateRows(data)
            val texts = lectio.textDao()
            val sessions = lectio.sessionDao()
            val blocks = lectio.blockDao()
            val questions = lectio.questionDao()
            val cuentas = mapOf(
                "texts" to texts.restoreTexts(data.texts.map { it.toEntity() }).inserted(),
                "textSegments" to texts.restoreTextSegments(data.textSegments.map { it.toEntity() }).inserted(),
                // **Detrás de los textos, y este orden es el contrato**: `textId` es clave ajena con CASCADE, y
                // un `IGNORE` no alcanza a las claves ajenas, así que una marca escrita antes que su texto
                // haría fallar la transacción entera. `RestorePlan` ya dejó fuera las que se quedan sin él. Y
                // `IGNORE` en las dos: un color o una nota cambiados aquí no vuelven a como estaban en la copia.
                "bookmarks" to lectio.bookmarkDao().restoreBookmarks(data.bookmarks.map { it.toEntity() }).inserted(),
                "highlights" to lectio.highlightDao()
                    .restoreHighlights(data.highlights.map { it.toEntity() })
                    .inserted(),
                "questionSets" to questions.restoreSets(
                    data.questions.map { it.second }.distinctBy { it.id }.map { it.toEntity() },
                ).inserted(),
                "questions" to questions.restoreQuestions(data.questions.map { it.first.toEntity() }).inserted(),
                // Detrás de los textos y de los conjuntos: su `questionSetId` apunta a un conjunto ya
                // escrito. `IGNORE`: una fila DONE que ya está no se pisa, y releer un trozo no lo reenvía
                // al PC (docs/10 §145); la clave única (texto, nivel, orden) hace lo mismo con otro id.
                "summaries" to lectio.summaryDao()
                    .restoreSummaries(data.summaries.map { it.toEntity() })
                    .inserted(),
                // **El cuestionario antes que sus preguntas, y este orden es el contrato**: `quizId` es clave
                // ajena con CASCADE, así que una pregunta escrita antes que su cuestionario haría fallar la
                // transacción entera. Y `IGNORE` en los dos: un cuestionario ya entregado aquí no vuelve a
                // estar sin entregar porque la copia sea de antes, y sus respuestas se quedan.
                "bookQuizzes" to lectio.bookQuizDao()
                    .restoreQuizzes(data.bookQuizzes.map { it.toEntity() })
                    .inserted(),
                "bookQuizItems" to lectio.bookQuizDao()
                    .restoreItems(data.bookQuizItems.map { it.toEntity() })
                    .inserted(),
                "sessions" to sessions.restoreSessions(data.sessions.map { it.toEntity() }).inserted(),
                "steps" to sessions.restoreSteps(data.steps.map { it.toEntity() }).inserted(),
                "blocks" to blocks.restoreBlocks(data.blocks.map { it.toEntity() }).inserted(),
                "segments" to blocks.restoreBlockSegments(data.segments.map { it.toEntity() }).inserted(),
                "events" to blocks.restoreEvents(data.events.map { it.toEntity() }).inserted(),
                "answers" to lectio.answerDao().restoreAnswers(data.answers.map { it.toRestoredEntity() }).inserted(),
                "drills" to lectio.drillDao().restoreResults(data.drills.map { it.toEntity() }).inserted(),
                "drillTrials" to lectio.drillDao().restoreTrials(data.drillTrials.map { it.toEntity() }).inserted(),
                "fatigue" to lectio.fatigueDao().restoreReports(data.fatigue.map { it.toEntity() }).inserted(),
                "probes" to lectio.retentionDao().restoreProbes(data.probes.map { it.toEntity() }).inserted(),
                // Con las sondas y la fatiga, y detrás de las sesiones por lo mismo: el resultado de una
                // prueba de transferencia es el de un paso de su sesión (docs/08 §4), así que `RestorePlan`
                // ya dejó fuera las que se quedan sin ella. No hay clave ajena que lo obligue —la tabla
                // solo tiene el índice único de `(sessionId, stepIndex)`—, y por eso el filtro del plan es
                // lo único que impide una prueba que no se puede leer.
                "transfers" to lectio.transferDao().restoreTests(data.transfers.map { it.toEntity() }).inserted(),
                // Las marcas de cambio de dispositivo del **fichero**, que no es lo mismo que la que
                // escribe esta restauración (ver [markDiscontinuity]). No cuelgan de nada y su clave
                // primaria es el instante, así que una que ya esté se ignora en vez de duplicar la
                // línea del gráfico. Sin esto, restaurar en un tercer móvil perdería el corte de hace
                // un año y el gráfico dibujaría uno menos de los que hubo (docs/10 §25d).
                "discontinuities" to lectio.discontinuityDao()
                    .restoreMarks(data.discontinuities.map { it.toEntity() })
                    .inserted(),
                // **Los experimentos antes que sus plazas, y este orden es el contrato**: `runId` es clave
                // ajena con CASCADE, así que una plaza escrita antes que su experimento hace fallar la
                // inserción y con ella la transacción entera. Al revés no pasa nada.
                //
                // El experimento no cuelga de nada —es un hecho del historial del lector, como las marcas
                // de arriba—, así que entra entero y el `IGNORE` protege el que ya hubiera con su hipótesis
                // y su predicción: restaurar no es una vía por la que reescribir un preregistro (docs/10
                // §129a). Lo que sí hay que contar es cuántos entran **en curso**, y eso lo dice
                // `RestorePlan` con [RestoreNotice.ExperimentsInProgress].
                "experiments" to lectio.experimentDao().restoreRuns(data.experiments.map { it.toEntity() })
                    .inserted(),
                "experimentSlots" to lectio.experimentDao()
                    .restoreSlots(data.experimentSlots.map { it.toEntity() })
                    .inserted(),
                // Las últimas y sin padre: son el estado del lector, no cuelgan de ninguna sesión.
                "adaptiveStates" to lectio.adaptiveDao().restoreStates(data.adaptiveStates.map { it.toEntity() })
                    .inserted(),
                "adaptiveUpdates" to lectio.adaptiveDao().restoreUpdates(data.adaptiveUpdates.map { it.toEntity() })
                    .inserted(),
            ) + estado.counts
            // Dentro de la transacción: la marca dice «aquí entró el historial de otro móvil», así que
            // no puede quedarse si ese historial no entra.
            marcado = markDiscontinuity(deviceChange, cuentas["sessions"] ?: 0)
            cuentas
        }
        report(estado, marcado)
        return enBase
    }

    /**
     * Marca una discontinuidad por cambio de dispositivo (docs/10 §25d, hueco H5) y devuelve su fecha,
     * o null si no ha habido ninguna que marcar. Va **dentro** de la transacción de la restauración: si
     * algo falla y el historial del otro móvil no entra, la marca tampoco se queda.
     *
     * **La regla** (docs/03 §5.1: «al restaurar en un dispositivo distinto se marca una discontinuidad»):
     * 1. si el volcado no trae sesiones de otro móvil —lo que detecta `RestorePlan`—, nada;
     * 2. si **no entró ninguna sesión y la última marca ya apunta a este móvil**, nada: es restaurar dos
     *    veces el mismo fichero, las series no han cambiado y una segunda línea vertical en el gráfico
     *    diría que el hardware cambió dos veces. No basta con que la clave primaria sea el instante,
     *    porque el segundo intento ocurre en otro instante;
     * 3. en cualquier otro caso, se marca con la hora de ahora.
     *
     * **Que no entre ninguna sesión no basta para no marcar**, y antes bastaba: tras un cambio de móvil
     * con Auto Backup, `lectio.db` llega entera, las sesiones del móvil viejo ya están y no entra ninguna;
     * restaurar después el volcado del móvil viejo es entonces el único camino que hoy escribe la marca, y
     * aquella condición la callaba justo ahí. Lo que distingue «restaurar dos veces» es que **ya hay una
     * marca hacia este dispositivo** (`DiscontinuityDao.latest`), que puede ser la de la restauración
     * anterior o una que traía el propio fichero, escrita un poco antes en esta misma transacción. La
     * comparación es de cadenas con el formato único del modelo (fabricante, espacio y modelo), así que
     * solo tiene sentido si las dos salen de él.
     *
     * **Un caso que la marca deja mal colocada**: si este móvil ya tiene sesiones propias y ninguna marca
     * —un cambio por Auto Backup, leer unos días y restaurar después el volcado—, la marca de ahora queda
     * **detrás** de esas sesiones y no en el cambio de verdad. Lo resolvería marcar el cambio al arrancar,
     * que hoy no hace nadie (abajo).
     *
     * Lo que **no** hace: no toca ninguna sesión ni excluye nada del análisis. §25d dice que el
     * histórico no se descarta; la marca solo dice dónde está el corte, y quien pinte las series por
     * tiempo tendría que dibujar ahí su línea (docs/07 §8.2), que hoy no dibuja nadie: está pendiente.
     *
     * **Y lo que no cubre, que es el camino más frecuente**: un cambio de móvil resuelto con el
     * respaldo del sistema —Auto Backup o la transferencia entre dispositivos (docs/03 §5.1, punto 1)—
     * no pasa por aquí, porque `lectio.db` llega entera y nadie importa ningún volcado. Marcarlo haría
     * falta al arrancar, comparando el modelo de este móvil con el que se vio por última vez, y **está
     * pendiente**: ni lo hace nadie ni está decidido con qué criterio, porque el KDoc de
     * `DeviceDiscontinuityEntity` explica por qué el modelo de las sesiones no basta para deducir un
     * cambio de móvil (no distingue «cambié de móvil» de «leí una sesión en la tablet»). La tabla vacía
     * no dice «no hubo cambio de móvil», dice «no se registró ninguno».
     *
     * La segunda mitad de §25d —**proponer volver a medir la línea base**— no está aquí y **no está en
     * ninguna parte todavía**: hace falta comparar esta fecha con `user_profile.baselineMeasuredAt` y
     * ofrecerlo, que es una regla de `:domain` y una pantalla. Lo que esta fila deja listo es el dato
     * con el que decidirlo (`DiscontinuityDao.latest`).
     */
    private suspend fun markDiscontinuity(
        deviceChange: RestoreNotice.DifferentDevice?,
        sessionsWritten: Int,
    ): Instant? {
        // Restaurar dos veces el mismo fichero: no entra ninguna sesión y la última marca ya es hacia aquí.
        val alreadyMarked = deviceChange != null &&
            sessionsWritten == 0 &&
            lectio.discontinuityDao().latest()?.toDeviceModel == deviceChange.current
        if (deviceChange == null || alreadyMarked) return null
        val at = clock.instant()
        lectio.discontinuityDao().insert(
            DeviceDiscontinuityEntity(
                detectedAt = at,
                // Ya vienen ordenados de `RestorePlan`, que es donde se decide: la fila no puede
                // depender del orden en que salieron del volcado. Pueden ser varios e incluir este
                // mismo móvil (ver el KDoc de la entidad).
                fromDeviceModels = deviceChange.inBackup,
                toDeviceModel = deviceChange.current,
            ),
        )
        return at
    }

    /**
     * Lo escrito por tabla, si el estado del lector se quedó fuera por haber progreso aquí, y cuándo se
     * marcó la discontinuidad, si se marcó.
     *
     * **La marca no está en [counts]**, y no es un descuido: ese mapa es «filas del volcado que la base
     * no tenía», y la marca no viene del volcado —la produce esta restauración—. Contarla ahí haría que
     * un `totalWritten` de 1 significara dos cosas distintas.
     *
     * Ojo con la coincidencia de nombres: `counts["discontinuities"]` sí existe, y son las marcas que
     * **traía el fichero**. Son dos hechos distintos y por eso van por caminos distintos: aquellas son
     * cortes de antes, que viajan con el historial, y [discontinuityAt] es el corte de **ahora**.
     */
    private data class Written(
        val counts: Map<String, Int>,
        val profileKept: Boolean,
        val discontinuityAt: Instant?,
    )

    /** Lo que [stateRows] escribió, y si no escribió por haber progreso propio en este móvil. */
    private data class StateWrite(
        val counts: Map<String, Int>,
        val skippedBecauseInUse: Boolean,
    )

    /**
     * El perfil y los niveles, que **no se pueden restaurar con `IGNORE`**: `LectioDatabase.seed` los
     * escribe al crear la base, así que sus claves existen siempre y un `IGNORE` descartaría las de
     * la copia en toda restauración —perdiendo la línea base, el nivel, los totales y la racha—.
     *
     * Se pisan **solo si lo que hay es lo recién sembrado**: perfil sin línea base y sin sesiones. Si
     * este móvil ya tiene progreso propio no se toca nada y se dice, porque elegir entre dos
     * historiales no es cosa de una restauración (regla 3).
     */
    private suspend fun stateRows(data: ExportData): StateWrite {
        val actual = lectio.profileDao().allForExport().singleOrNull { it.id == LOCAL_PROFILE }
        val recienSembrado = actual == null || (actual.totalSessions == 0 && actual.baselineWpm == null)
        if (!recienSembrado) {
            return StateWrite(mapOf("levels" to 0, "profiles" to 0), skippedBecauseInUse = true)
        }
        lectio.levelDao().replaceLevels(data.levels.map { it.toEntity() })
        lectio.profileDao().replaceProfiles(data.profiles.map { it.toEntity() })
        return StateWrite(
            mapOf("levels" to data.levels.size, "profiles" to data.profiles.size),
            skippedBecauseInUse = false,
        )
    }

    private fun skipped(
        data: ExportData,
        written: Map<String, Int>,
    ): Map<String, Int> = mapOf(
        "texts" to data.texts.size,
        "textSegments" to data.textSegments.size,
        "questionSets" to data.questions.map { it.second }.distinctBy { it.id }.size,
        "questions" to data.questions.size,
        "sessions" to data.sessions.size,
        "steps" to data.steps.size,
        "blocks" to data.blocks.size,
        "segments" to data.segments.size,
        "events" to data.events.size,
        "answers" to data.answers.size,
        "timing" to data.timing.size,
        "drills" to data.drills.size,
        "drillTrials" to data.drillTrials.size,
        "fatigue" to data.fatigue.size,
        "probes" to data.probes.size,
        "discontinuities" to data.discontinuities.size,
        // Las tres claves de la v10, **en camelCase como el resto** y como los campos de `ExportData`
        // y las de `Orphans.byTable`. Tienen que ser las mismas en los tres sitios porque la pantalla
        // **no traduce** el nombre de tabla: `tableCounts` imprime la clave tal cual, así que una clave
        // distinta aquí saldría escrita distinta en la misma frase.
        "experiments" to data.experiments.size,
        "experimentSlots" to data.experimentSlots.size,
        "transfers" to data.transfers.size,
        // Las tres de la v11, con las mismas claves que `write` y que `Orphans.byTable`.
        "summaries" to data.summaries.size,
        "bookQuizzes" to data.bookQuizzes.size,
        "bookQuizItems" to data.bookQuizItems.size,
        // Las dos de la v12, con las mismas claves que `write` y que `Orphans.byTable`.
        "bookmarks" to data.bookmarks.size,
        "highlights" to data.highlights.size,
        "adaptiveStates" to data.adaptiveStates.size,
        "adaptiveUpdates" to data.adaptiveUpdates.size,
        "levels" to data.levels.size,
        "profiles" to data.profiles.size,
        // Las cinco de la fuerza (fase 12), con las claves de `StrengthTables`, que son las mismas en `write`, en
        // `Orphans` y en `AlreadyPresent`.
        StrengthTables.SESSIONS to data.strength.sessions.size,
        StrengthTables.SETS to data.strength.sets.size,
        StrengthTables.REPS to data.strength.reps.size,
        StrengthTables.DOUBTS to data.strength.doubts.size,
        StrengthTables.BODY_WEIGHTS to data.strength.bodyWeights.size,
    ).mapValues { (tabla, traidas) -> traidas - (written[tabla] ?: 0) }

    /**
     * Los textos restaurados cuyo cuerpo **no está en el disco** (docs/03 §5.1, G275). Se comprueba
     * después de escribir porque la fila sí entra: quitarla dejaría las sesiones que la leyeron
     * apuntando a nada. Lo que hace falta es **decirlo**, no esconderlo.
     *
     * **El aviso no dice que el cuerpo viaje en el respaldo del sistema, porque no viaja.** Decía eso, y
     * era falso: `app/src/main/res/xml/backup_rules.xml` lleva `<exclude domain="file" path="texts/" />`
     * —hasta Android 11 eso vale para la nube y para la transferencia entre dispositivos, porque en ese
     * formato no hay `requireFlags`— y `data_extraction_rules.xml` repite la exclusión en
     * `<cloud-backup>`. Está excluido a propósito y por tamaño: un libro de 300 páginas son ~700 KB y
     * Auto Backup, pasados los 25 MB, no respalda **nada**, ni el histórico (docs/03 §5.1). Así que quien
     * restaura de la nube y luego importa su volcado se queda sin los cuerpos, y contarle que están a
     * salvo en un sitio donde no están es exactamente lo que prohíbe P1 (docs/00).
     *
     * Lo que el aviso sí dice es **qué puede hacer**: volver a importar el documento original. El
     * `contentHash` coincide, así que no se duplica nada y `TextRepository.restoreContent` repone el
     * cuerpo sin tocar la fila ni los trozos, cuyos offsets siguen valiendo porque el contenido es el
     * mismo (`docs/05`). Lo que este código **no** hace: no reimporta nada por su cuenta, no sabe de qué
     * fichero salió cada texto —del original no hay copia (docs/10 §28a)— y no distingue por qué falta el
     * cuerpo; solo mira si el fichero está. En `<device-transfer>` de Android 12+ los textos no están
     * excluidos, así que por esa vía sí pasan: por eso el caso habla de la nube y no dice «nunca».
     *
     * **Devuelve el caso y no la frase**: qué hay que contarle a quien restaura lo dice
     * [RestoreNotice.MissingTextBodies] y lo escribe la pantalla, en los dos idiomas.
     */
    private suspend fun missingBodies(data: ExportData): RestoreNotice? {
        val sin = data.texts.count { !bodies.hasBody(it.contentPath) }
        return RestoreNotice.MissingTextBodies(sin).takeIf { sin > 0 }
    }

    /**
     * Qué pasó con la discontinuidad de docs/10 §25d, en las dos direcciones que P1 obliga a decir
     * (docs/00, G315): si se marcó, con su fecha; y si el volcado era de otro móvil pero **no se
     * marcó**, que no se marcó. Callar el segundo caso dejaría creer que hay una línea en el gráfico
     * que no está; y marcar sin decirlo dejaría creer que el histórico no se ha tocado —no se ha
     * tocado, y también eso hay que poder decirlo—.
     *
     * Sin cambio de dispositivo devuelve null: no hay nada que contar.
     */
    private fun discontinuity(
        deviceChange: RestoreNotice.DifferentDevice?,
        at: Instant?,
    ): RestoreNotice? {
        if (deviceChange == null) return null
        // El caso dice lo que la fila **es** y no lo que alguna pantalla hará con ella: el panel que
        // dibuja la línea vertical (docs/07 §8.2) es de otra oleada, y prometerlo aquí sería afirmar de
        // más justo en el aviso que existe para no afirmar de más.
        return at?.let { RestoreNotice.DiscontinuityMarked(it) } ?: RestoreNotice.DiscontinuityNotMarked
    }

    private fun List<Long>.inserted(): Int = count { it != SKIPPED_ROW }

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por cada fila que no escribió. */
        const val SKIPPED_ROW = -1L

        /** El único perfil que existe hasta la fase 5 (hueco G7). */
        const val LOCAL_PROFILE = "local"
    }
}

/** Una copia que no se pudo leer, con el motivo que dio [FullJsonReader]. */
class BackupRefusedException(val refusal: BackupRefusal) : Exception(refusal.toString())

/**
 * La marca de cambio de dispositivo tal como viene del volcado, a su fila.
 *
 * Va aquí y no en `:data:library` —donde están los traductores de `text` y `text_segment`— porque
 * quien la restaura es este fichero y nadie más la traduce en los dos sentidos: el de la exportación
 * lo pone `RoomDataExporter`.
 */
private fun DeviceDiscontinuityRecord.toEntity() = DeviceDiscontinuityEntity(
    detectedAt = detectedAt,
    fromDeviceModels = fromDeviceModels,
    toDeviceModel = toDeviceModel,
)
