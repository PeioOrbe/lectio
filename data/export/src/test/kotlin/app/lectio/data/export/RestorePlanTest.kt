package app.lectio.data.export

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionSetRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TransferTestRecord
import app.lectio.core.model.UserPreferences
import app.lectio.domain.RestoreNotice
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * Qué se escribe de un volcado y qué no (docs/03 §5).
 *
 * Lo que se vigila son las dos cosas que la base no puede decidir sola: que el **mismo texto con
 * otro identificador** no duplique la biblioteca, y que **nada entre apuntando a algo que no existe**.
 * Lo de «nunca sobrescribir» lo garantiza el `IGNORE` de cada inserción, no este plan.
 */
class RestorePlanTest : StringSpec({

    "un texto que ya está con otro id y los mismos trozos se enlaza: todo lo que colgaba nombra el de aquí" {
        // docs/03 §5, conflictos por `contentHash`, y la regla 3. Es el caso de los doce curados, que reciben
        // un identificador nuevo en cada instalación: antes se tiraba todo lo que colgaba de ellos. Aquí va
        // el volcado entero, con una fila en cada tabla que nombra un texto o un trozo.
        val completo = FullExport.data().let { data ->
            data.copy(transfers = data.transfers.map { it.copy(referenceSegmentId = "t1-c0") })
        }

        val plan = RestorePlan.of(completo, enlazable(), "Pixel 8")

        withClue("ni el texto ni los trozos de la copia se escriben: ya están aquí") {
            plan.write.texts.shouldBeEmpty()
            plan.write.textSegments.shouldBeEmpty()
        }
        val w = plan.write
        w.sessions.single().let { it.textId to it.segmentId } shouldBe ("A" to "A-k0")
        w.steps.single().let { it.textId to it.segmentId } shouldBe ("A" to "A-k0")
        w.questions.single().second.segmentId shouldBe "A-k0"
        w.experimentSlots.single().let { it.textId to it.segmentId } shouldBe ("A" to "A-k0")
        w.transfers.single().let { listOf(it.textId, it.segmentId, it.referenceSegmentId) } shouldBe
            listOf("A", "A-k0", "A-c0")
        withClue("el id de cada fila de la cola se rehace con el texto de aquí, o no chocaría con la suya") {
            w.summaries.map { it.id } shouldContainExactly listOf("A/CHUNK/0", "A/CHAPTER/0")
            w.summaries.map { it.textId }.toSet() shouldBe setOf("A")
            w.summaries.map { it.segmentId } shouldContainExactly listOf("A-k0", "A-c0")
        }
        withClue("el cuestionario del libro y el del capítulo nombran el texto de aquí, y el segundo su capítulo") {
            w.bookQuizzes.map { it.textId to it.chapterSegmentId } shouldContainExactly
                listOf("A" to null, "A" to "A-c0")
        }
        w.bookQuizItems.map { it.chapterSegmentId } shouldContainExactly listOf("A-c0", "A-c0")
        withClue("las marcas nombran el texto de aquí, con los mismos offsets: el contenido es el mismo") {
            w.bookmarks shouldContainExactly completo.bookmarks.map { it.copy(textId = "A") }
            w.highlights shouldContainExactly completo.highlights.map { it.copy(textId = "A") }
        }
        w.bookQuizItems.map { it.evidenceSegmentId } shouldContainExactly listOf("A-k0", null)
        withClue("los conjuntos no cambian de id: los curados salen de su contenido, no del texto") {
            w.questions.single().second.id shouldBe "qs1"
        }
        withClue("lo que no nombra texto ni trozo entra tal cual") {
            w.answers shouldBe completo.answers
            w.probes shouldBe completo.probes
            w.blocks shouldBe completo.blocks
            w.fatigue shouldBe completo.fatigue
        }
        withClue("y se dice que se enlazó, sin huérfanas ni duplicados") {
            plan.notices shouldBe listOf(RestoreNotice.TextsRelinked(1))
        }
    }

    "si sus trozos no coinciden no se enlaza, y cae en cascada como antes" {
        // El caso de G282/G283, ahora solo para el que no se puede enlazar: la misma lectura importada dos
        // veces con otro troceo. Si entrara, la biblioteca tendría dos veces el mismo texto; y su sesión no
        // puede entrar sola, porque apuntaría a un `textId` que no se escribe.
        val backup = ExportData(
            texts = listOf(text(id = "t-nuevo", hash = "h1")),
            textSegments = listOf(segment(textId = "t-nuevo")),
            sessions = listOf(session(id = "s1", textId = "t-nuevo")),
            probes = listOf(probe("s1")),
        )
        val aqui = ExistingKeys(
            textIds = setOf("t-aqui"),
            textIdsByContentHash = mapOf("h1" to "t-aqui"),
            segmentIdsByKey = mapOf(textSegmentKey("t-aqui", SegmentKind.CHUNK, 0, "otro-troceo") to "t-aqui-seg0"),
        )

        val plan = RestorePlan.of(backup, aqui, "Pixel 8")

        plan.write.texts.shouldBeEmpty()
        withClue("y en cascada: el trozo, la sesión y su sonda") {
            plan.write.textSegments.shouldBeEmpty()
            plan.write.sessions.shouldBeEmpty()
            plan.write.probes.shouldBeEmpty()
        }
        plan.notices.filterIsInstance<RestoreNotice.DuplicateTexts>().single().count shouldBe 1
        plan.notices.filterIsInstance<RestoreNotice.TextsRelinked>().shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable shouldBe
            mapOf("textSegments" to 1, "sessions" to 1, "probes" to 1)
    }

    "es todo o nada: con un solo trozo que no coincide no se enlaza ninguno" {
        // Enlazar la mitad dejaría sesiones de un trozo apuntando a uno de aquí y las del otro a uno que no
        // existe: el texto se enlaza entero o no se enlaza.
        val backup = ExportData(
            texts = listOf(text(id = "t-nuevo", hash = "h1")),
            textSegments = listOf(
                segment(textId = "t-nuevo"),
                segment(textId = "t-nuevo").copy(id = "t-nuevo-seg1", orderIndex = 1, contentHash = "hseg1"),
            ),
            sessions = listOf(session(id = "s1", textId = "t-nuevo").copy(segmentId = "t-nuevo-seg0")),
        )

        val plan = RestorePlan.of(backup, curadoAqui(), "Pixel 8")

        plan.write.sessions.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.DuplicateTexts>().single().count shouldBe 1
        plan.notices.filterIsInstance<RestoreNotice.TextsRelinked>().shouldBeEmpty()
    }

    "los trozos de un texto enlazado no se cuentan como huérfanos" {
        // docs/00 P1: no se escriben porque ya están aquí, no porque se pierdan. Contarlos como huérfanos
        // diría que faltaba aquello de lo que colgaban, y no falta nada.
        val backup = ExportData(
            texts = listOf(text(id = "t-nuevo", hash = "h1")),
            textSegments = listOf(segment(textId = "t-nuevo")),
            sessions = listOf(session(id = "s1", textId = "t-nuevo").copy(segmentId = "t-nuevo-seg0")),
        )

        val plan = RestorePlan.of(backup, curadoAqui(), "Pixel 8")

        plan.write.textSegments.shouldBeEmpty()
        plan.write.sessions.single().let { it.textId to it.segmentId } shouldBe ("t-aqui" to "t-aqui-seg0")
        plan.notices.filterIsInstance<RestoreNotice.Orphans>().shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.DuplicateTexts>().shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.TextsRelinked>().single().count shouldBe 1
    }

    "una respuesta a un conjunto curado se conserva, así que el conjunto no vuelve a parecer sin usar" {
        // Regla 8 y docs/06 §1: el conjunto curado ya está sembrado aquí con el mismo id —sale de su
        // contenido—, y lo que dice que está gastado son las respuestas. Si se cayeran con la sesión,
        // `findUnused` lo serviría como virgen.
        val backup = ExportData(
            texts = listOf(text(id = "t-nuevo", hash = "h1")),
            textSegments = listOf(segment(textId = "t-nuevo")),
            sessions = listOf(session(id = "s1", textId = "t-nuevo").copy(segmentId = "t-nuevo-seg0")),
            questions = listOf(preguntaCurada() to conjuntoCurado(segmentId = "t-nuevo-seg0")),
            answers = listOf(answer("s1", questionId = "q-curada")),
        )

        val plan = RestorePlan.of(backup, curadoAqui().copy(questionSetIds = setOf("qs-curado")), "Pixel 8")

        plan.write.answers.single().questionId shouldBe "q-curada"
        plan.write.sessions.single().id shouldBe "s1"
        withClue("el conjunto sigue en el plan apuntando al trozo de aquí; no reescribirlo es cosa del IGNORE") {
            plan.write.questions.single().second.let { it.id to it.segmentId } shouldBe
                ("qs-curado" to "t-aqui-seg0")
        }
        plan.notices.filterIsInstance<RestoreNotice.Orphans>().shouldBeEmpty()
    }

    "una sesión cuyo texto ya estaba CON EL MISMO id sí entra: su texto va a existir" {
        // La diferencia con el caso anterior: aquí el texto ya está en la base con ese identificador,
        // así que la referencia se resuelve y la sesión se puede escribir.
        val backup = ExportData(sessions = listOf(session(id = "s1", textId = "t1")))

        val plan = RestorePlan.of(backup, ExistingKeys(textIds = setOf("t1")), "Pixel 8")

        plan.write.sessions.map { it.id } shouldContainExactly listOf("s1")
    }

    "una fila que ya está en la base sigue en el plan: no reescribirla es cosa del IGNORE" {
        // Este plan no quita lo que ya existe, y es deliberado: quitarlo aquí y que además la base lo
        // ignore sería la misma regla en dos sitios, y en dos sitios se separan.
        val backup = ExportData(sessions = listOf(session(id = "s1", textId = null)))

        val plan = RestorePlan.of(backup, ExistingKeys(sessionIds = setOf("s1")), "Pixel 8")

        plan.write.sessions.map { it.id } shouldContainExactly listOf("s1")
    }

    "lo que cuelga de una sesión que no entra tampoco entra, y se cuenta" {
        val backup = ExportData(
            sessions = listOf(session(id = "s1", textId = "t-que-no-esta")),
            probes = listOf(probe("s1"), probe("s1", id = "p2")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.sessions.shouldBeEmpty()
        plan.write.probes.shouldBeEmpty()
        val huerfanas = plan.notices.filterIsInstance<RestoreNotice.Orphans>().single()
        huerfanas.byTable["sessions"] shouldBe 1
        huerfanas.byTable["probes"] shouldBe 2
    }

    "una sesión sin texto entra igual: no todas lo tienen" {
        val backup = ExportData(sessions = listOf(session(id = "s1", textId = null)))

        RestorePlan.of(backup, ExistingKeys(), "Pixel 8").write.sessions.map { it.id } shouldContainExactly
            listOf("s1")
    }

    "una respuesta que YA está no se reescribe: se duplicaría" {
        // `answer` tiene clave primaria autogenerada y ningún índice único, así que un IGNORE no la
        // distingue. Se compara UNA A UNA contra las que hay, y no contra si su sesión existe: una
        // sesión restaurada antes sin sus respuestas las necesita.
        val backup = ExportData(
            sessions = listOf(session(id = "s1", textId = null)),
            answers = listOf(answer("s1"), answer("s1", questionId = "q2")),
        )
        val yaEstan = backup.answers.map { it.key() }.toSet()

        val plan = RestorePlan.of(
            backup,
            ExistingKeys(sessionIds = setOf("s1"), answerKeys = yaEstan),
            "Pixel 8",
        )

        withClue("la sesión sigue en el plan —la ignora la base— pero sus respuestas no") {
            plan.write.sessions.map { it.id } shouldContainExactly listOf("s1")
            plan.write.answers.shouldBeEmpty()
        }
        val deduped = plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().single()
        deduped.byTable["answers"] shouldBe 2
        withClue("y no se cuentan como huérfanas: su sesión existe, no falta") {
            plan.notices.filterIsInstance<RestoreNotice.Orphans>().shouldBeEmpty()
        }
    }

    "y una respuesta que NO está entra, aunque su sesión ya estuviera" {
        val backup = ExportData(
            sessions = listOf(session(id = "s1", textId = null)),
            answers = listOf(answer("s1")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(sessionIds = setOf("s1")), "Pixel 8")

        plan.write.answers.size shouldBe 1
        plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().shouldBeEmpty()
    }

    "las muestras de timing vuelven aunque su fragmento ya esté: viven en OTRA base" {
        // ESTE es el caso para el que existe la exportación. La copia del sistema se lleva lectio.db
        // y deja fuera timing.db (docs/03 §5.1), así que al cambiar de móvil los fragmentos están y
        // las muestras no. Darlas por escritas porque su fragmento existe tiraba justo lo que se
        // venía a rescatar.
        val backup = ExportData(timing = listOf(muestra("b1"), muestra("b1", item = 1)))

        val plan = RestorePlan.of(backup, ExistingKeys(blockIds = setOf("b1")), "Pixel 8")

        plan.write.timing.size shouldBe 2
        plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().shouldBeEmpty()
    }

    "y no vuelven si ese fragmento YA tiene muestras: se duplicarían" {
        val backup = ExportData(timing = listOf(muestra("b1")))

        val plan = RestorePlan.of(
            backup,
            ExistingKeys(blockIds = setOf("b1"), blockIdsWithSamples = setOf("b1")),
            "Pixel 8",
        )

        plan.write.timing.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().single().byTable["timing"] shouldBe 1
    }

    "un paso cuyo texto no entra tampoco entra, aunque su sesión sí" {
        // Una sesión con plan tiene `textId` nulo —lo nombran sus pasos—, así que pasa el filtro por
        // esa rama y sin esto entraría con pasos apuntando a un texto que no se importó.
        val backup = ExportData(
            sessions = listOf(session(id = "s1", textId = null)),
            steps = listOf(paso("s1", textId = null), paso("s1", indice = 1, textId = "t-que-no-esta")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.sessions.map { it.id } shouldContainExactly listOf("s1")
        plan.write.steps.map { it.stepIndex } shouldContainExactly listOf(0)
    }

    "un volcado de otro móvil avisa: el timing y la pantalla ya no son los mismos" {
        // docs/10 §25d. Sin el aviso, un salto de 40 WPM al cambiar de móvil parecería progreso.
        val backup = ExportData(sessions = listOf(session(id = "s1", textId = null, device = "Pixel 6")))

        val plan = RestorePlan.of(backup, ExistingKeys(), currentDevice = "Pixel 8")

        val aviso = plan.notices.filterIsInstance<RestoreNotice.DifferentDevice>().single()
        aviso.inBackup shouldBe listOf("Pixel 6")
        aviso.current shouldBe "Pixel 8"
    }

    "y restaurar en el mismo móvil no avisa de nada" {
        val backup = ExportData(sessions = listOf(session(id = "s1", textId = null, device = "Pixel 8")))

        RestorePlan.of(backup, ExistingKeys(), currentDevice = "Pixel 8").notices.shouldBeEmpty()
    }

    "el estado del adaptativo entra entero: no cuelga de ninguna sesión" {
        // Es el estado del lector —la curva, la sostenible, la meseta— y es lo más irreemplazable que
        // hay. Si se filtrara por sesiones, restaurar en una base con otras sesiones lo tiraría.
        val nivel = LevelProgressRecord(
            levelId = 1,
            unlockedAt = Instant.parse("2026-09-01T10:00:00Z"),
            completedAt = null,
            sessionsCompleted = 7,
            bestComprehension = 0.8,
            bestSustainableWpm = 380,
        )
        val backup = ExportData(levels = listOf(nivel), sessions = listOf(session(id = "s1", textId = "x")))

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.sessions.shouldBeEmpty()
        withClue("la sesión se cae por su texto, pero eso no arrastra al estado") {
            plan.write.levels shouldContainExactly listOf(nivel)
        }
    }

    "las marcas de cambio de dispositivo entran enteras, aunque su sesión se caiga" {
        // Son hechos del historial y no cuelgan de ninguna sesión (docs/10 §25d). Si se filtraran por
        // sesiones, restaurar en un tercer móvil perdería el corte de hace un año y el gráfico
        // dibujaría uno menos de los que hubo: «un salto de 40 WPM parecería progreso».
        val corteViejo = DeviceDiscontinuityRecord(
            detectedAt = Instant.parse("2026-03-01T10:00:00Z"),
            fromDeviceModels = listOf("Pixel 6"),
            toDeviceModel = "Pixel 7",
        )
        val backup = ExportData(
            discontinuities = listOf(corteViejo),
            sessions = listOf(session(id = "s1", textId = "t-que-no-esta")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.sessions.shouldBeEmpty()
        withClue("la sesión se cae por su texto, y eso no arrastra a la marca") {
            plan.write.discontinuities shouldContainExactly listOf(corteViejo)
        }
        withClue("no se deduplican aquí: lo hace el IGNORE sobre su clave, que es el instante") {
            RestorePlan.of(backup, ExistingKeys(), "Pixel 8").write.discontinuities.size shouldBe 1
        }
    }

    "un experimento entra entero aunque ninguna de sus sesiones entre" {
        // No cuelga de nada: es un hecho del historial del lector, como el estado del adaptativo.
        // Filtrarlo por sus sesiones dejaría fuera el preregistro, que es lo único que distingue una
        // predicción de un comentario escrito después de ver los números (docs/08 §2).
        val cerrado = experimento()
        val backup = ExportData(
            experiments = listOf(cerrado),
            sessions = listOf(session(id = "s1", textId = "t-que-no-esta")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.sessions.shouldBeEmpty()
        withClue("la sesión se cae por su texto, y eso no arrastra al experimento") {
            plan.write.experiments shouldContainExactly listOf(cerrado)
        }
    }

    "y si entra uno EN CURSO se dice: mientras haya uno abierto no se puede preregistrar otro" {
        // Que haya como mucho uno en curso lo garantiza `preregister` dentro de su transacción, y una
        // restauración no la atraviesa: escribe las filas como están. Sin este aviso, el siguiente
        // preregistro fallaría con una negativa que quien restaura no espera.
        val backup = ExportData(experiments = listOf(experimento(endedAt = null)))

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.notices.filterIsInstance<RestoreNotice.ExperimentsInProgress>().single().count shouldBe 1
    }

    "uno cerrado no avisa: no bloquea ningún preregistro" {
        val backup = ExportData(experiments = listOf(experimento()))

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.notices.filterIsInstance<RestoreNotice.ExperimentsInProgress>().shouldBeEmpty()
    }

    "y uno en curso que YA estaba aquí tampoco: no lo escribe esta restauración" {
        // Mismo criterio que el texto duplicado: se cuenta lo que de verdad entra. Ese experimento ya
        // bloqueaba antes de restaurar, y contarlo diría algo falso sobre lo que trae la copia.
        val backup = ExportData(experiments = listOf(experimento(endedAt = null)))

        val plan = RestorePlan.of(backup, ExistingKeys(experimentRunIds = setOf("e1")), "Pixel 8")

        plan.notices.filterIsInstance<RestoreNotice.ExperimentsInProgress>().shouldBeEmpty()
        withClue("sigue en el plan: no reescribirlo es cosa del IGNORE, no de este plan") {
            plan.write.experiments.map { it.id } shouldContainExactly listOf("e1")
        }
    }

    "una plaza sin su experimento no entra, y se cuenta como huérfana" {
        // `experiment_slot.runId` es clave ajena con CASCADE: la inserción la rechazaría. Y una plaza
        // sin su experimento no significa nada: no se sabe qué comparaba ni con qué predicción.
        val backup = ExportData(experimentSlots = listOf(plaza(runId = "e-que-no-esta")))

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.experimentSlots.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable["experimentSlots"] shouldBe 1
    }

    "y con su experimento ya en la base sí entra: su referencia se resuelve" {
        val backup = ExportData(experimentSlots = listOf(plaza()))

        val plan = RestorePlan.of(backup, ExistingKeys(experimentRunIds = setOf("e1")), "Pixel 8")

        plan.write.experimentSlots.map { it.id } shouldContainExactly listOf("sl1")
    }

    "la plaza CONSERVA su sessionId aunque esa sesión no se haya importado, y se cuenta" {
        // La decisión que no es mecánica (docs/03 §5). Ponerlo a null «para que se pueda volver a
        // leer» inventaría historia: diría que la plaza está libre cuando su trozo ya se leyó, y
        // soltaría un texto gastado para que una sesión de entrenamiento lo usara como material nuevo,
        // que es lo que la reserva existe para impedir (docs/06 §1). Se queda cumplida y se cuenta.
        val backup = ExportData(
            experiments = listOf(experimento()),
            experimentSlots = listOf(plaza(sessionId = "s-que-no-esta")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.experimentSlots.single().sessionId shouldBe "s-que-no-esta"
        plan.notices.filterIsInstance<RestoreNotice.SlotsWithMissingSession>().single().count shouldBe 1
    }

    "una plaza cuya sesión sí entra no se cuenta, y una sin cumplir tampoco" {
        // La segunda mitad importa tanto como la primera: `sessionId` nulo es «sin cumplir», que es lo
        // normal al preregistrar, y contarla diría que su lectura se ha perdido.
        val backup = ExportData(
            experiments = listOf(experimento()),
            experimentSlots = listOf(plaza(sessionId = "s1"), plaza(id = "sl2", indice = 1)),
            sessions = listOf(session(id = "s1", textId = null)),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.experimentSlots.size shouldBe 2
        plan.notices.filterIsInstance<RestoreNotice.SlotsWithMissingSession>().shouldBeEmpty()
    }

    "una prueba de transferencia sin su sesión no entra: su resultado es el de un paso de esa sesión" {
        // Como la fatiga y las sondas (docs/08 §4): la fila dice qué se leyó y contra qué se equipara,
        // y cómo salió lo dice su paso. Sin la sesión no hay forma de saber cómo salió la prueba.
        val backup = ExportData(
            sessions = listOf(session(id = "s1", textId = "t-que-no-esta")),
            transfers = listOf(transferencia("s1")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.transfers.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable["transfers"] shouldBe 1
    }

    "y con su sesión y su texto entra tal cual, con su equiparación sin resolver" {
        // `matched` nulo es «no había con qué equiparar» —la primera prueba de ese número— y no un
        // false, que sería «no cumplió las tolerancias». El plan no toca ninguna de las dos cosas.
        val backup = ExportData(
            texts = listOf(text(id = "t1", hash = "h-t1")),
            sessions = listOf(session(id = "s1", textId = null)),
            transfers = listOf(transferencia("s1")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.transfers.single().matched shouldBe null
    }

    "una prueba cuyo texto no entra tampoco entra, aunque su sesión sí" {
        // Lo encontró la revisión de la capa C. La fila guarda el trozo que leyó, y la siguiente prueba
        // de ese número se equipara contra él: si el trozo no está, esa búsqueda devuelve null y la
        // prueba siguiente se anota con `matched` nulo, que significa «no había con qué equiparar» y
        // sería falso. Una equiparación que no se hizo no puede quedar como una que no hacía falta.
        val backup = ExportData(
            sessions = listOf(session(id = "s1", textId = null)),
            transfers = listOf(transferencia("s1")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        withClue("la sesión sí entra: es el texto de la prueba el que falta") {
            plan.write.sessions.single().id shouldBe "s1"
        }
        plan.write.transfers.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable["transfers"] shouldBe 1
    }

    "el plan de un volcado vacío no escribe nada y no avisa de nada" {
        val plan = RestorePlan.of(ExportData(), ExistingKeys(), "Pixel 8")

        plan.write.sessions.shouldBeEmpty()
        plan.notices.shouldBeEmpty()
    }

    "un volcado coherente entra ENTERO: el plan no pierde ninguna lista" {
        // Es la guarda de `kept`, que construye [ExportData] con argumentos con nombre: un campo nuevo
        // que no se pase ahí entra vacío y la restauración TIRA esas filas sin avisar. `FullExport` tiene
        // una fila en cada lista, todas colgando de lo que deben, así que lo que sale tiene que ser igual.
        val completo = FullExport.data()

        val plan = RestorePlan.of(completo, ExistingKeys(), "Pixel 8")

        FullExport.listsOf(plan.write).forEach { (lista, filas) ->
            withClue(lista) { filas shouldBe FullExport.listsOf(completo).getValue(lista) }
        }
        plan.write shouldBe completo
        withClue("y no hay nada que avisar: ni huérfanas, ni otro móvil, ni un experimento en curso") {
            plan.notices.shouldBeEmpty()
        }
    }

    "un texto que se cae arrastra TODO lo que cuelga de él, y cada tabla se cuenta" {
        // La guarda de `orphansOf`: cada lista de [ExportData] o se cuenta como huérfana cuando su padre
        // no entra, o está en la lista de las que entran enteras, escrita aquí a mano y con su motivo.
        // Una lista nueva que no esté en ningún lado pone esto en rojo.
        val completo = FullExport.data()
        // La plaza cuelga de su experimento y no del texto; para que también se caiga, sin experimento.
        val backup = completo.copy(experimentSlots = completo.experimentSlots.map { it.copy(runId = "e-no-esta") })

        // El mismo contenido aquí con otro id y sin ninguno de sus trozos: no se puede enlazar.
        val plan = RestorePlan.of(
            backup,
            ExistingKeys(textIds = setOf("t-otro"), textIdsByContentHash = mapOf("h-t1" to "t-otro")),
            "Pixel 8",
        )

        val huerfanas = plan.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable
        huerfanas.keys shouldBe FullExport.listsOf(completo).keys - ENTRAN_ENTERAS - SIGUEN_AL_CONTENIDO
        withClue("y el texto no es una huérfana: es el mismo contenido con otro id, y se dice así") {
            plan.notices.filterIsInstance<RestoreNotice.DuplicateTexts>().single().count shouldBe 1
        }
        withClue("las de la v11, con su cuenta") {
            huerfanas["summaries"] shouldBe 2
            huerfanas["bookQuizzes"] shouldBe 2
            huerfanas["bookQuizItems"] shouldBe 2
        }
        withClue("y las marcas de la v12 no se caen: su ancla es el cuerpo, y el contenido está aquí como t-otro") {
            plan.write.bookmarks.map { it.textId } shouldContainExactly listOf("t-otro")
            plan.write.highlights.map { it.textId } shouldContainExactly listOf("t-otro")
        }
    }

    "un texto que no se puede enlazar deja sus marcas en el de aquí: se anclan al cuerpo, no a los trozos" {
        // Hallazgo A2 de la revisión de la capa A. El mismo libro importado aquí con otro tamaño de trozo: el
        // mismo `contentHash` y otros trozos. Lo que nombra un trozo de la copia se cae, porque su `segmentId`
        // no significa nada en otro troceo; las marcas no nombran ninguno, y sus offsets son del cuerpo
        // entero, que es el mismo. Antes se tiraban como huérfanas, con sus notas (regla 3).
        val backup = ExportData(
            texts = listOf(FullExport.text()),
            textSegments = FullExport.data().textSegments,
            sessions = listOf(session(id = "s1", textId = "t1")),
            bookmarks = listOf(FullExport.bookmark()),
            highlights = listOf(FullExport.highlight(), FullExport.highlight().copy(id = "h2", note = null)),
        )
        val otroTroceo = ExistingKeys(
            textIds = setOf("A"),
            textIdsByContentHash = mapOf("h-t1" to "A"),
            segmentIdsByKey = mapOf(textSegmentKey("A", SegmentKind.CHUNK, 0, "h-otro-troceo") to "A-k0"),
        )

        val plan = RestorePlan.of(backup, otroTroceo, "Pixel 8")

        withClue("las marcas nombran el texto de aquí, con los mismos offsets, la misma cita y la misma nota") {
            plan.write.bookmarks shouldContainExactly backup.bookmarks.map { it.copy(textId = "A") }
            plan.write.highlights shouldContainExactly backup.highlights.map { it.copy(textId = "A") }
        }
        withClue("lo que nombra un trozo sigue la cascada: ni el texto, ni sus trozos, ni la sesión") {
            plan.write.texts.shouldBeEmpty()
            plan.write.textSegments.shouldBeEmpty()
            plan.write.sessions.shouldBeEmpty()
        }
        withClue("y el aviso no las cuenta como perdidas: el texto no se enlazó, y faltan la sesión y los trozos") {
            plan.notices.filterIsInstance<RestoreNotice.DuplicateTexts>().single().count shouldBe 1
            plan.notices.filterIsInstance<RestoreNotice.TextsRelinked>().shouldBeEmpty()
            plan.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable shouldBe
                mapOf("sessions" to 1, "textSegments" to 2)
        }
    }

    "la cola del modelo cuelga de su texto: sin él no entra, y se cuenta" {
        // Como los trozos: sin su texto no hay qué resumir. Y un texto duplicado por contenido que no se
        // puede enlazar no entra, así que sus filas tampoco (docs/03 §5).
        val backup = ExportData(
            texts = listOf(text(id = "t1", hash = "h1")),
            summaries = listOf(FullExport.pendingSummary(), FullExport.doneSummary()),
        )

        val plan = RestorePlan.of(
            backup,
            ExistingKeys(textIds = setOf("t-otro"), textIdsByContentHash = mapOf("h1" to "t-otro")),
            "Pixel 8",
        )

        plan.write.summaries.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable["summaries"] shouldBe 2
    }

    "y con su texto ya en la base, o entrando ahora, sus filas entran" {
        val filas = listOf(FullExport.pendingSummary(), FullExport.doneSummary())

        val yaEstaba = RestorePlan.of(ExportData(summaries = filas), ExistingKeys(textIds = setOf("t1")), "Pixel 8")
        val entra = RestorePlan.of(
            ExportData(texts = listOf(text(id = "t1", hash = "h1")), summaries = filas),
            ExistingKeys(),
            "Pixel 8",
        )

        yaEstaba.write.summaries shouldContainExactly filas
        entra.write.summaries shouldContainExactly filas
        withClue("una fila DONE que ya estuviera no se pisa, pero eso es del IGNORE y no de este plan") {
            yaEstaba.notices.shouldBeEmpty()
        }
    }

    "un cuestionario del libro cuyo texto no va a estar se queda fuera con sus preguntas, y se cuenta" {
        // Pregunta por lo leído de ese texto: sin él no significa nada. Sus preguntas cuelgan de él por la
        // clave ajena, así que tampoco pueden entrar.
        val backup = ExportData(
            bookQuizzes = listOf(FullExport.bookQuiz()),
            bookQuizItems = listOf(FullExport.answeredItem(), FullExport.blankItem()),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.bookQuizzes.shouldBeEmpty()
        plan.write.bookQuizItems.shouldBeEmpty()
        val huerfanas = plan.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable
        huerfanas["bookQuizzes"] shouldBe 1
        huerfanas["bookQuizItems"] shouldBe 2
    }

    "las preguntas de un cuestionario que entra, entran; y las de uno que ya estaba, también" {
        val entra = RestorePlan.of(
            ExportData(
                texts = listOf(text(id = "t1", hash = "h1")),
                bookQuizzes = listOf(FullExport.bookQuiz()),
                bookQuizItems = listOf(FullExport.answeredItem(), FullExport.blankItem()),
            ),
            ExistingKeys(),
            "Pixel 8",
        )
        // «Va a estar» incluye «ya estaba», como con las plazas y sus experimentos.
        val yaEstaba = RestorePlan.of(
            ExportData(bookQuizItems = listOf(FullExport.answeredItem())),
            ExistingKeys(bookQuizIds = setOf("bq1")),
            "Pixel 8",
        )

        entra.write.bookQuizzes.map { it.id } shouldContainExactly listOf("bq1")
        entra.write.bookQuizItems.map { it.orderIndex } shouldContainExactly listOf(0, 1)
        yaEstaba.write.bookQuizItems.map { it.orderIndex } shouldContainExactly listOf(0)
        withClue("y nada de eso cuenta como huérfano: en las dos, el aviso no trae esas claves") {
            entra.notices.shouldBeEmpty()
            yaEstaba.notices.shouldBeEmpty()
        }
    }

    "una marca cuyo texto no va a estar se queda fuera, y se cuenta: la clave ajena la rechazaría" {
        // `bookmark.textId` y `highlight.textId` son claves ajenas con CASCADE (G594), y un `IGNORE` no
        // alcanza a las claves ajenas: una marca sin su texto haría fallar la transacción entera.
        val backup = ExportData(
            bookmarks = listOf(FullExport.bookmark()),
            highlights = listOf(FullExport.highlight(), FullExport.highlight().copy(id = "h2")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.bookmarks.shouldBeEmpty()
        plan.write.highlights.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable shouldBe
            mapOf("bookmarks" to 1, "highlights" to 2)
    }

    "y con su texto ya en la base, o entrando ahora, las marcas entran tal cual" {
        val marcas = ExportData(bookmarks = listOf(FullExport.bookmark()), highlights = listOf(FullExport.highlight()))

        val yaEstaba = RestorePlan.of(marcas, ExistingKeys(textIds = setOf("t1")), "Pixel 8")
        val entra = RestorePlan.of(marcas.copy(texts = listOf(text(id = "t1", hash = "h1"))), ExistingKeys(), "Pixel 8")

        listOf(yaEstaba, entra).forEach { plan ->
            plan.write.bookmarks shouldContainExactly marcas.bookmarks
            plan.write.highlights shouldContainExactly marcas.highlights
            withClue("una marca que ya estuviera no se pisa, pero eso es del IGNORE y no de este plan") {
                plan.notices.shouldBeEmpty()
            }
        }
    }

    "un texto enlazado lleva sus marcas al de aquí y el capítulo de su cuestionario a su trozo de aquí" {
        // Crítica 7 del contrato de la fase 11: el reenlace reescribía el `textId` del cuestionario y no su
        // capítulo, así que uno de capítulo apuntaría a un trozo que aquí no existe y no se encontraría
        // nunca como el abierto de ese capítulo. Las marcas, solo su texto: enlazar exige el mismo contenido.
        val backup = ExportData(
            texts = listOf(FullExport.text()),
            textSegments = FullExport.data().textSegments,
            bookQuizzes = listOf(FullExport.chapterQuiz()),
            bookmarks = listOf(FullExport.bookmark()),
            highlights = listOf(FullExport.highlight()),
        )

        val plan = RestorePlan.of(backup, enlazable(), "Pixel 8")

        plan.write.bookQuizzes.single().let { it.textId to it.chapterSegmentId } shouldBe ("A" to "A-c0")
        plan.write.bookmarks.single().let { it.textId to it.bodyOffset } shouldBe
            ("A" to FullExport.bookmark().bodyOffset)
        plan.write.highlights.single().let { listOf(it.textId, it.startOffset, it.endOffset) } shouldBe
            listOf("A", FullExport.highlight().startOffset, FullExport.highlight().endOffset)
        plan.notices shouldBe listOf(RestoreNotice.TextsRelinked(1))
    }

    "una pregunta sin su cuestionario en ningún sitio no entra: la clave ajena la rechazaría" {
        val backup = ExportData(bookQuizItems = listOf(FullExport.answeredItem()))

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.bookQuizItems.shouldBeEmpty()
        val huerfanas = plan.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable
        huerfanas["bookQuizItems"] shouldBe 1
        withClue("y el cuestionario, que no venía, no se cuenta: la clave solo aparece con algo que contar") {
            huerfanas.containsKey("bookQuizzes") shouldBe false
        }
    }
})

/**
 * Las listas de [ExportData] que **entran enteras** y nunca se cuentan como huérfanas, cada una por su
 * motivo (KDoc de [RestorePlan]): los textos, que cuando no entran es por duplicados y se dicen como
 * tales; las preguntas, porque sus conjuntos entran todos; y las que no cuelgan de nada —las marcas de
 * cambio de dispositivo, los experimentos, el estado del adaptativo, los niveles y el perfil—.
 */
private val ENTRAN_ENTERAS = setOf(
    "texts",
    "questions",
    "discontinuities",
    "experiments",
    "adaptiveStates",
    "levels",
    "profiles",
)

/**
 * Las listas que, con su texto caído por no poderse enlazar, **siguen a su contenido** en vez de caerse con
 * él: las marcas del lector, que se anclan al cuerpo entero y no a un trozo (KDoc de [RestorePlan]). Sin su
 * contenido aquí sí se caen y se cuentan, y eso lo prueba otro caso de este fichero.
 */
private val SIGUEN_AL_CONTENIDO = setOf(
    "bookmarks",
    "highlights",
)

private val SNAPSHOT = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "lex-1", orpAbSeed = null)

/**
 * Lo que tendría una instalación nueva con el texto `t1` de [FullExport] ya cargado con otro id, `A`, y
 * sus dos trozos con el mismo tipo, orden y contenido: es lo que hace con los curados `ImportCuratedText`.
 */
private fun enlazable() = ExistingKeys(
    textIds = setOf("A"),
    textIdsByContentHash = mapOf("h-t1" to "A"),
    segmentIdsByKey = mapOf(
        textSegmentKey("A", SegmentKind.CHAPTER, 0, "h-c0") to "A-c0",
        textSegmentKey("A", SegmentKind.CHUNK, 0, "h-k0") to "A-k0",
    ),
)

/** El texto de [text] con hash `h1`, ya aquí como `t-aqui` con su único trozo igual que el de [segment]. */
private fun curadoAqui() = ExistingKeys(
    textIds = setOf("t-aqui"),
    textIdsByContentHash = mapOf("h1" to "t-aqui"),
    segmentIdsByKey = mapOf(textSegmentKey("t-aqui", SegmentKind.CHUNK, 0, "hseg") to "t-aqui-seg0"),
)

private fun conjuntoCurado(segmentId: String) = QuestionSetRecord(
    id = "qs-curado",
    segmentId = segmentId,
    segmentHash = "hseg",
    generatorId = "CURATED",
    generatorVersion = "1",
    qualityTier = QualityTier.B,
    variant = "A",
    createdAt = Instant.parse("2026-09-20T10:00:00Z"),
    language = "es",
)

private fun preguntaCurada() = QuestionRecord(
    id = "q-curada",
    questionSetId = "qs-curado",
    orderIndex = 0,
    type = QuestionType.MAIN_IDEA,
    stem = "¿De qué trata?",
    options = listOf("De las mareas", "Del viento", "De la sal", "De los ríos"),
    correctIndex = 0,
    optionCount = 4,
    sourceCharStart = null,
    sourceCharEnd = null,
    isTrap = false,
)

private fun text(
    id: String,
    hash: String,
) = TextRecord(
    id = id,
    title = "Las mareas",
    author = null,
    source = TextSource.PASTED,
    originalUri = null,
    contentPath = "texts/$id.txt",
    contentHash = hash,
    language = "es",
    genre = TextGenre.DIVULGACION,
    genreAssignedBy = AssignedBy.USER,
    wordCount = 400,
    charCount = 2_000,
    syllableCount = 900,
    sentenceCount = 20,
    paragraphCount = 4,
    inflesz = null,
    fernandezHuerta = null,
    meanWordLength = 5.0,
    meanSentenceLength = 20.0,
    rareWordRatio = null,
    lexiconId = "lex-1",
    difficultyScore = 0.5,
    ocrUsed = false,
    extractionQuality = 1.0,
    importedAt = Instant.parse("2026-09-20T10:00:00Z"),
    lastOpenedAt = null,
    isCurated = false,
)

private fun segment(textId: String) = TextSegmentRecord(
    id = "$textId-seg0",
    textId = textId,
    kind = SegmentKind.CHUNK,
    label = "Trozo 1",
    orderIndex = 0,
    charStart = 0,
    charEnd = 2_000,
    contentHash = "hseg",
    wordCount = 400,
    syllableCount = 900,
    difficultyScore = 0.5,
    genreOverride = null,
    hasQuestionSet = false,
)

private fun session(
    id: String,
    textId: String?,
    device: String = "Pixel 8",
) = SessionRecord(
    id = id,
    profileId = "local",
    startedAt = Instant.parse("2026-09-24T17:00:00Z"),
    endedAt = Instant.parse("2026-09-24T17:10:00Z"),
    mode = ReadingMode.RSVP,
    textId = textId,
    segmentId = null,
    levelId = null,
    plannedBy = SessionOrigin.FREE,
    role = SessionRole.STANDARD.name,
    experimentRunId = null,
    experimentArm = null,
    textGenre = TextGenre.DIVULGACION,
    textDifficultyScore = 0.5,
    difficultyFormulaId = "d1",
    wordsPresented = 400,
    charsPresented = 2_000,
    syllablesPresented = 900,
    activeMillis = 60_000,
    nominalWpm = 400,
    nominalMillis = 60_000,
    achievedWpm = 400.0,
    comprehension = null,
    comprehensionCorrected = null,
    effectiveWpm = null,
    scoreFormulaId = "NONE",
    retentionImmediate = null,
    backtrackCount = 0,
    pauseCount = 0,
    speedAdjustCount = 0,
    completed = true,
    timingValid = true,
    extractionQualityLow = false,
    powerSaveActive = false,
    excludedFromAnalysis = false,
    timingJitterP95Nanos = 0,
    displayRefreshHz = 60f,
    deviceModel = device,
    appVersionCode = 42,
    config = SNAPSHOT,
)

private fun answer(
    sessionId: String,
    questionId: String = "q1",
) = AnswerRecord(
    sessionId = sessionId,
    blockId = null,
    questionId = questionId,
    selectedIndex = 0,
    isCorrect = true,
    responseMillis = 3_000,
    confidence = null,
    delayBucket = DelayBucket.IMMEDIATE,
)

private fun muestra(
    blockId: String,
    item: Int = 0,
) = PresentationSampleRecord(
    blockId = blockId,
    segmentIndex = 0,
    itemIndex = item,
    wordIndex = item,
    itemChars = 5,
    itemWords = 1,
    nominalDurationNanos = 150_000_000,
    actualDurationNanos = 150_000_000,
    nominalOnsetNanos = item * 150_000_000L,
    onsetOffsetNanos = 0,
    orpIndex = null,
    orpStrategyId = null,
    anchorRelaxed = false,
)

private fun paso(
    sessionId: String,
    indice: Int = 0,
    textId: String?,
) = SessionStepRecord(
    sessionId = sessionId,
    stepIndex = indice,
    kind = BlockKind.RSVP,
    mode = ReadingMode.RSVP,
    textId = textId,
    config = SNAPSHOT,
)

/** Un experimento **cerrado** por defecto: el que está en curso es el caso especial y se pide. */
private fun experimento(endedAt: Instant? = Instant.parse("2026-09-20T18:00:00Z")) = ExperimentRunRecord(
    id = "e1",
    templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
    name = "¿Me sirve el RSVP?",
    hypothesis = "Leeré más rápido con la misma comprensión.",
    prediction = PredictedOutcome(
        metric = ExperimentMetric.EFFECTIVE_WPM,
        direction = PredictionDirection.NO_DIFFERENCE,
        favoredArm = null,
        minimumDifference = 20.0,
    ),
    design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
    arms = listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name),
    plannedSessionsPerArm = 12,
    textAssignmentSeed = 7L,
    genre = TextGenre.DIVULGACION,
    targetWpm = 400,
    chunkWordsPerFixation = null,
    deviceModel = "Pixel 8",
    appVersionCode = 42,
    startedAt = Instant.parse("2026-09-01T10:00:00Z"),
    endedAt = endedAt,
    conclusion = null,
)

/** Una plaza **sin cumplir** por defecto, que es como nacen las 24 al preregistrar. */
private fun plaza(
    id: String = "sl1",
    runId: String = "e1",
    sessionId: String? = null,
    indice: Int = 0,
) = ExperimentSlotRecord(
    id = id,
    runId = runId,
    sessionIndex = indice,
    arm = ReadingMode.RSVP.name,
    textId = "t1",
    segmentId = "t1-seg$indice",
    sessionId = sessionId,
)

private fun transferencia(
    sessionId: String,
    id: String = "tt1",
) = TransferTestRecord(
    id = id,
    sessionId = sessionId,
    stepIndex = 3,
    probe = 2,
    textId = "t1",
    segmentId = "t1-seg0",
    referenceSegmentId = null,
    difficultyDelta = null,
    lengthRatio = null,
    matched = null,
)

private fun probe(
    sessionId: String,
    id: String = "p1",
) = RetentionProbeRecord(
    id = id,
    originSessionId = sessionId,
    originBlockId = null,
    scheduledFor = Instant.parse("2026-09-25T18:00:00Z"),
    completedAt = null,
    delayBucket = DelayBucket.HOURS_24,
    score = null,
    questionSetId = "qs1",
    notifiedAt = null,
)
