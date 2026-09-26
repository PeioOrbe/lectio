package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.metrics.RetentionTiming
import app.lectio.engine.metrics.RetentionWindows
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.Purpose
import app.lectio.qgen.api.QuestionSpec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import java.time.Instant

/**
 * **Abrir y cerrar una sonda de retención diferida** (docs/06 §7): qué se pregunta a las 24 h, qué
 * respuestas deja y qué **no** toca.
 *
 * Lo que se vigila aquí no es que se abra, sino las cuatro cosas que la harían mentir:
 *
 * 1. Que sirva `retention_probe.questionSetId`, que es el conjunto de la prueba **inmediata**: la sonda
 *    preguntaría lo que el lector acababa de responder y mediría memoria del cuestionario (docs/10 §97b).
 * 2. Que las respuestas se guarden con el `stepIndex` por defecto de `AnswerRecord`, que es **0** y en
 *    una sesión con plan es el calentamiento: la fila diría que se preguntó por algo que no se leyó.
 * 3. Que puntúe con los pesos de hoy y no con los congelados en la lectura (docs/10 §81d): la sonda y su
 *    inmediata quedarían en escalas distintas y su diferencia dejaría de significar olvido.
 * 4. Que un «sin medir» se escriba como un cero, o que la comprensión de la sonda acabe en la fila de la
 *    sesión y tape la medida del día de la lectura (docs/00 P1).
 */
class RetentionProbeQuestionsTest : StringSpec({

    /** Fin de la lectura, la cita de las 24 h y el instante en que se abre la sonda: puntual. */
    val readEndedAt = Instant.parse("2026-09-24T18:00:00Z")
    val cita = readEndedAt.plus(Duration.ofHours(24))

    /** El conjunto que gastó la prueba inmediata: la columna que **no** se sirve. */
    val inmediato = "el-conjunto-de-la-inmediata"

    @Suppress("LongParameterList") // los campos de la sonda que el caso de uso lee, cada uno con su nombre
    fun probe(
        id: String = "p1",
        sessionId: String = StepPlans.SESSION,
        blockId: String? = "frag-1",
        bucket: DelayBucket = DelayBucket.HOURS_24,
        completedAt: Instant? = null,
        score: Double? = null,
        questionSetId: String = inmediato,
    ) = RetentionProbeRecord(
        id = id,
        originSessionId = sessionId,
        originBlockId = blockId,
        scheduledFor = readEndedAt.plus(RetentionWindows.nominalOf(bucket) ?: Duration.ZERO),
        completedAt = completedAt,
        delayBucket = bucket,
        score = score,
        questionSetId = questionSetId,
        notifiedAt = null,
    )

    /** Un fragmento del paso [stepIndex]: es lo que ata la sonda a la lectura que midió. */
    fun fragment(
        id: String,
        stepIndex: Int,
        sessionId: String = StepPlans.SESSION,
    ) = BlockRecord(
        id = id, sessionId = sessionId, orderIndex = 0, kind = BlockKind.RSVP,
        mode = ReadingMode.RSVP, startedAt = readEndedAt.minusSeconds(60),
        endedAt = readEndedAt, nominalWpm = 300, achievedWpm = 290.0, wordsPresented = 10, charsPresented = 50,
        syllablesPresented = 20, itemsPresented = 10, activeMillis = 60_000, nominalMillis = 60_000,
        backtrackCount = 0, timingErrorMeanNanos = 0, timingJitterP95Nanos = 0, timingValid = true,
        timingErrorSignedNanos = 0, timingEventCount = 9, comprehension = null, comprehensionCorrected = null,
        accuracy = null, startWordIndex = 0, endWordIndex = 9, stepIndex = stepIndex,
    )

    /**
     * Una sesión con plan ya leída, con la sonda de [bucket] colgada del fragmento de su paso 1 (el
     * primero del par, `StepPlans.RSVP`, que **no** es el paso 0: el 0 es el calentamiento).
     */
    suspend fun world(
        probes: List<RetentionProbeRecord> = listOf(probe()),
        curated: ScriptedCurated = ScriptedCurated(),
        now: Instant = cita,
    ): Triple<StepWorld, FakeRetentionRepository, OpenRetentionProbe> {
        val w = StepWorld(clock = SteppingClock(now), curated = curated)
        w.plan()
        w.finishReading(StepPlans.RSVP)
        w.sessions.blocks += fragment("frag-1", StepPlans.RSVP)
        val repo = FakeRetentionRepository(probes)
        return Triple(w, repo, OpenRetentionProbe(repo, w.sessions, w.texts, w.prepareQuestions, w.clock))
    }

    fun answerProbe(
        w: StepWorld,
        repo: FakeRetentionRepository,
        openProbe: OpenRetentionProbe,
    ) = AnswerRetentionProbe(openProbe, repo, w.questions, w.clock)

    /** Lo respondido: acierta las preguntas de [correct] (por su posición) y falla las demás. */
    fun selections(
        ready: RetentionProbeQuestions.Ready,
        correct: Set<Int>,
    ) = ready.questions.mapIndexed { i, q ->
        Selection(
            questionId = q.id,
            selectedIndex = if (i in correct) q.correctIndex else (q.correctIndex + 1) % q.optionCount,
            responseMillis = 700L,
        )
    }

    /** El corpus curado del trozo a1: lo único que necesita el resolutor para negarse (la variante C). */
    fun curatedA1() = ScriptedCurated(
        mapOf(StepPlans.a1.id to StepPlans.questionSet("hash-a1", 6, GeneratorIds.CURATED)),
    )

    /** El conjunto de la prueba inmediata de ese trozo, guardado como lo guardaría la lectura. */
    suspend fun immediateSet(
        w: StepWorld,
        segment: TextSegmentRecord = StepPlans.a1,
    ): StoredQuestionSet = checkNotNull(
        w.prepareQuestions(
            text = StepPlans.CONTENT_A,
            segment = segment,
            spec = QuestionSpec(seed = segment.contentHash.hashCode().toLong()),
            purpose = Purpose.TRAINING,
        ),
    )

    "la sonda resuelve su propio conjunto y no sirve el de la prueba inmediata" {
        // El defecto que la revisión destapó: `questionSetId` es **procedencia** —el conjunto que gastó
        // la inmediata— y no la tarea de la sonda. Si se sirviera esa columna, la sonda preguntaría a
        // las 24 h lo mismo que el lector acababa de responder (docs/10 §97b).
        val (w, repo, openProbe) = world()
        val ya = immediateSet(w)
        repo.markNotified("p1", cita) // lo que hace el trabajador: no cambia lo que se sirve

        val abierta = openProbe("p1")

        abierta.shouldBeInstanceOf<RetentionProbeQuestions.Ready>()
        withClue("el conjunto de la sonda no es el de la inmediata") {
            abierta.stored.set.id shouldNotBe ya.set.id
            abierta.probe.questionSetId shouldBe inmediato
        }
        withClue("ni una sola pregunta repetida de la inmediata") {
            abierta.questions.map { it.id }.intersect(ya.questions.map { it.id }.toSet()).shouldBeEmpty()
        }
        withClue("la marca de la ventana va en la versión del generador, que es lo que separa las filas") {
            abierta.stored.set.generatorVersion shouldContain "retention-24h"
        }
        withClue("la trampa va con las inmediatas: una sonda no la lleva (docs/06 §7)") {
            abierta.questions.none { it.isTrap } shouldBe true
        }
    }

    "las dos ventanas largas no preguntan lo mismo" {
        // Las variantes paralelas son obligatorias (docs/06 §7): si las dos sondas compartieran semilla
        // y conjunto, la de 7 días mediría lo que preguntó la de 24 h.
        val (w, _, openProbe) = world(
            probes = listOf(probe("p24", bucket = DelayBucket.HOURS_24), probe("p7", bucket = DelayBucket.DAYS_7)),
        )

        val a = openProbe("p24")
        val b = openProbe("p7")

        a.shouldBeInstanceOf<RetentionProbeQuestions.Ready>()
        b.shouldBeInstanceOf<RetentionProbeQuestions.Ready>()
        a.stored.set.id shouldNotBe b.stored.set.id
        withClue("cada ventana pide con su propia semilla, salada sobre la del trozo") {
            val semillas = w.local.specs.map { it.seed }
            semillas.distinct() shouldHaveSize semillas.size
            semillas.none { it == StepPlans.a1.contentHash.hashCode().toLong() } shouldBe true
        }
    }

    "lo que se pide sale de la configuración congelada en la lectura, no de los ajustes de hoy" {
        // Los ajustes de hoy no entran: este caso de uso no recibe `SettingsRepository`. La *k* y los
        // ítems por bloque son los de aquella lectura (regla 6, docs/10 §81d); con otros, la sonda y su
        // inmediata quedarían en escalas distintas.
        val (w, _, openProbe) = world()
        val congelada = w.step(StepPlans.RSVP).config.copy(optionCount = 3, questionsPerBlock = 5)
        w.sessions.updateStep(w.step(StepPlans.RSVP).copy(config = congelada))

        openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Ready>()

        w.local.specs shouldHaveSize 1
        w.local.specs.single().optionCount shouldBe 3
        w.local.specs.single().count shouldBe 5
    }

    "sobre un texto del corpus no hay nada que servir, y el motivo es la variante que no existe" {
        // No es «no quedan variantes sin usar» (G229): a la ventana diferida le tocaría la C, y la C no
        // está escrita. Decir lo otro haría creer que la app gastó un material que sigue intacto.
        val (w, repo, openProbe) = world(curated = curatedA1())
        w.texts.put(TestRecords.text("a", curated = true), StepPlans.CONTENT_A, listOf(StepPlans.a1, StepPlans.a2))

        val abierta = openProbe("p1")

        abierta shouldBe RetentionProbeQuestions.Unmeasured(
            checkNotNull(repo.get("p1")),
            ProbeUnmeasuredReason.NO_PARALLEL_VARIANT,
        )
        withClue("una sonda que no se puede servir se queda pendiente: no se cierra sola") {
            repo.completed.shouldBeEmpty()
            checkNotNull(repo.get("p1")).completedAt shouldBe null
        }
    }

    "un texto reservado para la línea base se dice por su reserva, aunque además sea del corpus" {
        // Una sonda **gasta** las preguntas igual que entrenar, así que `PrepareQuestions` la para antes
        // de llegar al resolutor (docs/06 §2.2). El orden importa: los cuatro textos reservados del MVP
        // son curados, y decir «la variante C no existe» esconde que lo que para a la sonda es la reserva.
        val (w, _, openProbe) = world(curated = curatedA1())
        w.texts.put(
            TestRecords.text("a", curated = true).copy(reservedFor = CorpusReservation.BASELINE.name),
            StepPlans.CONTENT_A,
            listOf(StepPlans.a1, StepPlans.a2),
        )

        openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Unmeasured>().reason shouldBe
            ProbeUnmeasuredReason.RESERVED_TEXT
    }

    "una sonda ya respondida no se reabre ni se reescribe" {
        // La respuesta de una sonda no se pisa con otra: la segunda no mediría el olvido sino la prueba
        // anterior. Y lo que salió se enseña por su tipo, no por un `Double?` que alguien pintaría.
        val (w, repo, openProbe) = world(probes = listOf(probe(completedAt = cita, score = 0.5)))

        val abierta = openProbe("p1")
        val cerrada = answerProbe(w, repo, openProbe)("p1", emptyList())

        abierta shouldBe RetentionProbeQuestions.Answered(
            checkNotNull(repo.get("p1")),
            RetentionCurvePoint.Measured(checkNotNull(repo.get("p1")), 0.5),
        )
        cerrada.shouldBeInstanceOf<RetentionProbeAnswer.NotAnswered>()
            .why.shouldBeInstanceOf<RetentionProbeQuestions.Answered>()
        withClue("no se escribió nada: ni la fila ni una sola respuesta") {
            repo.completed.shouldBeEmpty()
            w.questions.answersOf(StepPlans.SESSION).shouldBeEmpty()
        }
    }

    "en una sesión con plan, sin fragmento no se adivina la lectura: no se abre y no se escribe" {
        // Es la trampa del `stepIndex`: seguir adelante escribiría la respuesta con el 0 por defecto de
        // `AnswerRecord`, que en una sesión con plan es el **calentamiento**. Antes que escribir eso, no
        // escribir. Con el fragmento equivocado, lo mismo.
        val (w, repo, openProbe) = world(
            probes = listOf(probe("sin-fragmento", blockId = null), probe("otro-fragmento", blockId = "frag-9")),
        )

        listOf("sin-fragmento", "otro-fragmento").forEach { id ->
            withClue(id) {
                openProbe(id).shouldBeInstanceOf<RetentionProbeQuestions.Unusable>().reason shouldBe
                    ProbeUnusableReason.NO_READING_STEP
            }
            answerProbe(w, repo, openProbe)(id, emptyList()).shouldBeInstanceOf<RetentionProbeAnswer.NotAnswered>()
        }
        repo.completed.shouldBeEmpty()
        w.questions.answersOf(StepPlans.SESSION).shouldBeEmpty()
    }

    "en una sesión de un texto, la sonda de la sesión entera es su paso 0, que es su espejo" {
        // Una sesión `READING` tiene un solo paso, el 0, que el repositorio escribe desde la sesión
        // (docs/03 §2.4): ahí sí se sabe qué se leyó sin fragmento que lo diga.
        val w = StepWorld(clock = SteppingClock(cita))
        w.sessions.create(TestRecords.session("s-libre", "a", StepPlans.a1.id, startedAtMillis = 0, completed = true))
        val repo = FakeRetentionRepository(listOf(probe(sessionId = "s-libre", blockId = null)))
        val openProbe = OpenRetentionProbe(repo, w.sessions, w.texts, w.prepareQuestions, w.clock)

        val abierta = openProbe("p1")

        abierta.shouldBeInstanceOf<RetentionProbeQuestions.Ready>()
        abierta.reading.stepIndex shouldBe 0
    }

    "cada fila que falta se dice por su nombre" {
        // Cinco motivos y no un «no se pudo»: lo que falta en cada caso se arregla distinto, y ninguno
        // de ellos es «sin medir» —eso dice algo del material, esto dice que a la app le falta un dato
        // que ella misma escribió—.
        val (w, _, openProbe) = world(
            probes = listOf(
                probe(),
                probe("sin-sesion", sessionId = "no-existe"),
                probe("diez-minutos", bucket = DelayBucket.MIN_10),
            ),
        )

        openProbe("no-hay-fila") shouldBe
            RetentionProbeQuestions.Unusable("no-hay-fila", null, ProbeUnusableReason.NO_PROBE)
        openProbe("sin-sesion").shouldBeInstanceOf<RetentionProbeQuestions.Unusable>().reason shouldBe
            ProbeUnusableReason.NO_SESSION
        withClue("la de diez minutos no es una cita: no tiene nominal que deshacer") {
            openProbe("diez-minutos").shouldBeInstanceOf<RetentionProbeQuestions.Unusable>().reason shouldBe
                ProbeUnusableReason.NOT_A_DEFERRED_WINDOW
        }

        // El trozo apunta a un texto cuya fila ya no está: se dice antes de pedir su cuerpo.
        w.texts.put(
            TestRecords.text("a"),
            StepPlans.CONTENT_A,
            listOf(StepPlans.a1.copy(textId = "fantasma"), StepPlans.a2),
        )
        openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Unusable>().reason shouldBe
            ProbeUnusableReason.NO_TEXT

        w.sessions.updateStep(w.step(StepPlans.RSVP).copy(segmentId = null))
        openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Unusable>().reason shouldBe
            ProbeUnusableReason.NO_SEGMENT
    }

    "las respuestas cuelgan de la lectura que midió, con la ventana de la sonda" {
        // Las dos cosas que no puede poner un valor por defecto: el `stepIndex` de la lectura —el 0 por
        // defecto sería el calentamiento— y el `delayBucket`, que es lo único que distingue esta
        // respuesta de la inmediata de la misma lectura.
        val (w, repo, openProbe) = world()
        val abierta = openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Ready>()

        val cerrada = answerProbe(w, repo, openProbe)("p1", selections(abierta, correct = setOf(0, 1, 2, 3)))

        cerrada.shouldBeInstanceOf<RetentionProbeAnswer.Recorded.Measured>()
        val guardadas = w.questions.answersOf(StepPlans.SESSION)
        guardadas shouldHaveSize abierta.questions.size
        withClue("la lectura es el paso 1, no el 0 por defecto de AnswerRecord") {
            guardadas.map { it.stepIndex }.distinct() shouldContainExactly listOf(StepPlans.RSVP)
            StepPlans.RSVP shouldNotBe StepPlans.WARMUP
        }
        guardadas.map { it.delayBucket }.distinct() shouldContainExactly listOf(DelayBucket.HOURS_24)
        guardadas.map { it.answeredAt }.distinct() shouldContainExactly listOf(cita)
        guardadas.map { it.blockId }.distinct() shouldContainExactly listOf("frag-1")
    }

    "se puntúa con los pesos congelados en la lectura, no con los de la tabla" {
        // Con los pesos por defecto de docs/06 §6 —LITERAL 1,0 y MAIN_IDEA 1,5— acertar el primero y el
        // último de seis da 2,5/6,4 = 0,39; con los pesos congelados a 1,0 da 2/6 = 0,33. El número
        // distingue una cosa de la otra: si el código usara los de la tabla, esto saldría 0,39.
        val (w, repo, openProbe) = world()
        val uniformes = QuestionType.entries.associateWith { 1.0 }
        w.sessions.updateStep(
            w.step(StepPlans.RSVP).copy(config = w.step(StepPlans.RSVP).config.copy(questionTypeWeights = uniformes)),
        )
        val abierta = openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Ready>()

        val cerrada = answerProbe(w, repo, openProbe)("p1", selections(abierta, correct = setOf(0, 5)))

        cerrada.shouldBeInstanceOf<RetentionProbeAnswer.Recorded.Measured>()
            .comprehension.raw shouldBe (2.0 / 6.0 plusOrMinus 1e-9)
        withClue("la bruta es lo que se guarda en la sonda (docs/04 §7.1)") {
            repo.completed shouldContainExactly listOf(ProbeCompletion("p1", cita, 2.0 / 6.0))
        }
    }

    "una pregunta sin responder cuenta y se guarda distinto: el denominador no encoge" {
        // Si solo se puntuara lo que llega, la sonda saldría mejor que su inmediata, que sí cuenta los
        // blancos, y su diferencia dejaría de significar olvido. El blanco no es un fallo elegido, así
        // que la fila lo distingue (`selectedIndex` nulo).
        val (w, repo, openProbe) = world()
        val abierta = openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Ready>()
        val tresRespondidas = selections(abierta, correct = setOf(0, 1, 2)).take(3)

        val cerrada = answerProbe(w, repo, openProbe)("p1", tresRespondidas)

        cerrada.shouldBeInstanceOf<RetentionProbeAnswer.Recorded.Measured>()
        cerrada.comprehension.scoredItems shouldBe abierta.questions.size
        cerrada.answers.count { it.selectedIndex == null } shouldBe abierta.questions.size - 3
        cerrada.answers.none { it.selectedIndex == null && it.isCorrect } shouldBe true
    }

    "una sonda respondida sin nada que puntuar se cierra igual, y sin número" {
        // G233 y G303: `score` nulo con `completedAt` puesto es un caso real y es «sin medir», no un
        // cero. La sonda **sí** se respondió, y lo que no midió es la prueba. Los pesos a cero son la
        // única forma de llegar aquí con este generador, y sirven para lo que importa: que se cierre.
        val (w, repo, openProbe) = world()
        val sinPeso = QuestionType.entries.associateWith { 0.0 }
        w.sessions.updateStep(
            w.step(StepPlans.RSVP).copy(config = w.step(StepPlans.RSVP).config.copy(questionTypeWeights = sinPeso)),
        )
        val abierta = openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Ready>()

        val cerrada = answerProbe(w, repo, openProbe)("p1", selections(abierta, correct = setOf(0, 1, 2, 3, 4, 5)))

        cerrada.shouldBeInstanceOf<RetentionProbeAnswer.Recorded.Unscored>()
        repo.completed shouldContainExactly listOf(ProbeCompletion("p1", cita, null))
        checkNotNull(repo.get("p1")).let {
            it.completedAt shouldBe cita
            withClue("ni un cero: lo que no se midió no lleva número") { it.score shouldBe null }
        }
        w.questions.answersOf(StepPlans.SESSION) shouldHaveSize abierta.questions.size
    }

    "la comprensión de la sonda no toca la fila de la sesión ni el paso de lectura" {
        // Es el precedente de `ScoreStepQuestions`: la comprensión diferida se queda en su sitio. Si la
        // sonda escribiera en la sesión o en la lectura, la medida de siete días después taparía la del
        // día en que se leyó, y el adaptativo, los niveles y las medias la leerían como «lo que se
        // entendió al leer» (docs/04 §6.6).
        val (w, repo, openProbe) = world()
        val abierta = openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Ready>()

        answerProbe(w, repo, openProbe)("p1", selections(abierta, correct = setOf(0, 1, 2, 3, 4, 5)))

        val sesion = checkNotNull(w.sessions.get(StepPlans.SESSION))
        sesion.comprehension shouldBe null
        sesion.comprehensionCorrected shouldBe null
        sesion.effectiveWpm shouldBe null
        val lectura = w.step(StepPlans.RSVP)
        lectura.comprehension shouldBe null
        lectura.effectiveWpm shouldBe null
        withClue("sin comprensión medida no hay fórmula: la lectura sigue en NONE") {
            lectura.scoreFormulaId shouldBe SessionStepRecord.NO_SCORE
        }
    }

    "una respuesta fuera de la gracia se acepta igual y se agrupa aparte" {
        // docs/10 §95b: pasada la gracia del 25 % la respuesta no se descarta, se separa. Y el retraso
        // que queda es el efectivo —desde el fin de la lectura—, no el nominal de la ventana.
        val tarde = cita.plus(Duration.ofHours(7)) // la gracia de las 24 h son 6 h
        val (w, repo, openProbe) = world(now = tarde)
        val abierta = openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Ready>()
        abierta.timingIfAnsweredNow.shouldBeInstanceOf<RetentionTiming.Late>()

        val cerrada = answerProbe(w, repo, openProbe)("p1", selections(abierta, correct = setOf(0)))

        cerrada.shouldBeInstanceOf<RetentionProbeAnswer.Recorded>()
        cerrada.timing.shouldBeInstanceOf<RetentionTiming.Late>()
        cerrada.timing.group.late shouldBe true
        cerrada.timing.effectiveDelay shouldBe Duration.ofHours(31)
        withClue("la fila se cierra con el mismo instante del que sale el retraso") {
            cerrada.probe.completedAt shouldBe tarde
        }
    }

    "abrir dos veces sirve las mismas preguntas y no escribe en la sonda" {
        // Retomar tiene que preguntar lo mismo: resolver es determinista y guardar el conjunto es
        // idempotente, así que una pantalla que muera a mitad no pierde nada.
        val (_, repo, openProbe) = world()

        val primera = openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Ready>()
        val segunda = openProbe("p1").shouldBeInstanceOf<RetentionProbeQuestions.Ready>()

        segunda.questions.map { it.id } shouldContainExactly primera.questions.map { it.id }
        segunda.stored.set.id shouldBe primera.stored.set.id
        repo.completed.shouldBeEmpty()
    }
})
