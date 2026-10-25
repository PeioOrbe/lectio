package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.PagedText
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.core.model.corpus.CorpusSchema
import app.lectio.engine.adaptive.LevelTable
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * El plan de las sesiones completa y corta (`PlanTrainingSession`, docs/07 §7.1–7.2):
 * los pasos y su orden, qué lee cada uno según lo que haya en la biblioteca, los contadores que ordenan
 * el par y hacen rotar la corta, el WPM y el papel de cada paso, y la configuración congelada de cada uno.
 */
class TrainingPlanTest : StringSpec({

    fun TrainingPlan.Ready.segments(): List<String?> = steps.map { it.reading?.segment?.id }

    "un paso COLUMNS tiene que congelar dos columnas: el tipo y el snapshot no pueden decir cosas distintas" {
        val page = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)
        fun step(
            config: SessionConfigSnapshot,
            kind: BlockKind = BlockKind.COLUMNS,
        ) = PlannedStep(
            index = 0,
            kind = kind,
            mode = ReadingMode.CONVENTIONAL,
            plannedMillis = 0,
            config = config,
        )

        // la pantalla presenta lo que dice el snapshot, así que un paso COLUMNS a una columna se guardaría
        // como columnas habiéndose leído la página entera
        shouldThrow<IllegalArgumentException> { step(page.conventionalPage(null)) }
        step(page.conventionalPage(null, ConventionalColumns.TWO)).kind shouldBe BlockKind.COLUMNS
        withClue("los demás tipos no dicen nada de las columnas: el modo 1 de una columna es REAL_TEXT") {
            step(page.conventionalPage(null), BlockKind.REAL_TEXT).kind shouldBe BlockKind.REAL_TEXT
        }
    }

    "la completa: once pasos, y los de lectura leen trozos seguidos del texto de «Seguir leyendo»" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val plan = h.ready(SessionPlanKind.FULL)

            plan.steps.map { it.kind } shouldContainExactly listOf(
                BlockKind.WARMUP, BlockKind.FIXATION, BlockKind.VISUAL_FIELD, BlockKind.RSVP, BlockKind.TEST,
                BlockKind.RSVP_ORP, BlockKind.TEST, BlockKind.CHUNKED, BlockKind.REAL_TEXT, BlockKind.TEST,
                BlockKind.TEST,
            )
            // en el nivel 1 los grupos son de una palabra: el bloque 6 se presenta palabra a palabra, sin ORP
            // como vienen los ajustes al instalar, y lo dice su modo (su tipo sigue siendo CHUNKED)
            plan.steps.map { it.mode } shouldContainExactly listOf(
                ReadingMode.PERIPHERAL_DRILL, ReadingMode.GUIDED_FIXATIONS, ReadingMode.PERIPHERAL_DRILL,
                ReadingMode.RSVP, ReadingMode.COMPREHENSION_TEST, ReadingMode.RSVP_ORP, ReadingMode.COMPREHENSION_TEST,
                ReadingMode.RSVP, ReadingMode.GUIDED_FIXATIONS, ReadingMode.COMPREHENSION_TEST,
                ReadingMode.COMPREHENSION_TEST,
            )
            withClue("1, 3, 5 y 7 seguidos, y el del nivel, en los niveles 1–5, el siguiente del mismo texto") {
                plan.segments() shouldContainExactly
                    listOf(null, "xk0", null, "xk1", null, "xk2", null, "xk3", "xk4", null, null)
            }
            plan.steps.filter { it.kind == BlockKind.TEST }.map {
                listOf(it.index, it.aboutStepIndex, it.delayBucket, it.questionCount)
            } shouldContainExactly listOf(
                listOf(4, 3, DelayBucket.IMMEDIATE, 3),
                listOf(6, 5, DelayBucket.IMMEDIATE, 3),
                listOf(9, 8, DelayBucket.IMMEDIATE, UserPreferences().questionsPerBlock),
                listOf(10, 3, DelayBucket.MIN_10, 3),
            )
            plan.steps.filter { it.forLevel }.map { it.index } shouldContainExactly listOf(8)
            plan.steps.mapNotNull { it.drillType } shouldContainExactly listOf(DrillType.VISUAL_FIELD)
            withClue("los minutos de docs/07 §7.1 sin la fatiga ni el resumen: 27 − 1") {
                plan.plannedMillis shouldBe Duration.ofMinutes(26).toMillis()
            }
            withClue("sin estado en ningún bucket, los que leen al WPM inicial de Ajustes; los demás sin WPM") {
                plan.steps.map { it.targetWpm } shouldContainExactly
                    listOf(null, 250, null, 250, null, 250, null, 250, 250, null, null)
                plan.steps.all { it.role == SessionRole.STANDARD && !it.wpmFromAdaptive } shouldBe true
            }
        }
    }

    "la corta: calentamiento, el paso que rota, el texto del nivel en el modo 5 y cuatro preguntas" {
        runTest {
            val h = TrainingHarness()
            h.own("x")
            val plan = h.ready(SessionPlanKind.SHORT)

            plan.steps.map { it.kind } shouldContainExactly
                listOf(BlockKind.WARMUP, BlockKind.VISUAL_FIELD, BlockKind.REAL_TEXT, BlockKind.TEST)
            plan.levelStep!!.index shouldBe 2
            plan.levelStep!!.mode shouldBe ReadingMode.GUIDED_FIXATIONS
            plan.segments() shouldContainExactly listOf(null, null, "xk0", null)
            plan.steps[3].aboutStepIndex shouldBe 2
            plan.steps[3].questionCount shouldBe 4
            plan.plannedMillis shouldBe Duration.ofMinutes(15).toMillis() / 2
        }
    }

    "el par alterna su orden con las completas empezadas antes, y la retención es siempre del primero" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 12)
            val orders = List(4) {
                val plan = h.ready(SessionPlanKind.FULL)
                // cada una se cierra antes de la siguiente: dos abiertas con el mismo plan son la misma
                h.abandon(h.start(plan, h.device))
                withClue("la retención pregunta por el primero del par") {
                    plan.steps[10].aboutStepIndex shouldBe 3
                }
                plan.steps[3].mode to plan.steps[5].mode
            }
            orders shouldContainExactly listOf(
                ReadingMode.RSVP to ReadingMode.RSVP_ORP,
                ReadingMode.RSVP_ORP to ReadingMode.RSVP,
                ReadingMode.RSVP to ReadingMode.RSVP_ORP,
                ReadingMode.RSVP_ORP to ReadingMode.RSVP,
            )
            withClue("una corta no mueve el contador de las completas") {
                h.start(h.ready(SessionPlanKind.SHORT), h.device)
                h.ready(SessionPlanKind.FULL).steps[3].mode shouldBe ReadingMode.RSVP
            }
        }
    }

    "la corta rota campo visual, ejercicio y fijaciones, y los ejercicios van uno detrás de otro" {
        ShortRotation.of(0) shouldBe ShortRotation.VisualField
        ShortRotation.of(2) shouldBe ShortRotation.Fixation
        (0 until 26).filter { ShortRotation.of(it) is ShortRotation.Processing }
            .map { (ShortRotation.of(it) as ShortRotation.Processing).drill } shouldContainExactly listOf(
            DrillType.ODD_ONE_OUT,
            DrillType.TARGET_DETECTION,
            DrillType.NUMBER_FLASH,
            DrillType.LETTER_FLASH,
            DrillType.COUNTING,
            DrillType.WORD_GROUP_FLASH,
            DrillType.AGREEMENT,
            DrillType.SCATTERED_SERIES,
            DrillType.ODD_ONE_OUT,
        )
        runTest {
            val h = TrainingHarness()
            h.own("x")
            val firsts = List(4) {
                val plan = h.ready(SessionPlanKind.SHORT)
                h.abandon(h.start(plan, h.device))
                plan.steps[1]
            }
            firsts.map { it.kind } shouldContainExactly
                listOf(BlockKind.VISUAL_FIELD, BlockKind.DRILL, BlockKind.FIXATION, BlockKind.VISUAL_FIELD)
            firsts.map { it.drillType } shouldContainExactly
                listOf(DrillType.VISUAL_FIELD, DrillType.ODD_ONE_OUT, null, DrillType.VISUAL_FIELD)
            withClue("las fijaciones leen un trozo, y el del nivel lee el siguiente del mismo texto") {
                firsts[2].reading?.segment?.id shouldBe "xk0"
                firsts[2].mode shouldBe ReadingMode.GUIDED_FIXATIONS
                firsts[2].config.guideLevel shouldBe GuideLevel.ZONE_AND_DIM.level
            }
        }
    }

    "la configuración congelada de cada paso: el nivel encima de los ajustes y lo que cambia cada paso" {
        runTest {
            val h = TrainingHarness(UserPreferences(orpEnabled = false, fontSizeSp = 34f, centerGuideVisible = true))
            h.atLevel(4) // tres palabras por fijación y guía 2
            h.own("x")
            val plan = h.ready(SessionPlanKind.FULL)
            val steps = plan.steps

            withClue("fijaciones: la página, con la guía al máximo y las palabras por fijación del nivel") {
                val c = steps[1].config
                c.fontSizeSp shouldBe PagedText.FONT_SP.toFloat()
                c.centerGuideVisible shouldBe false
                c.guideLevel shouldBe GuideLevel.ZONE_AND_DIM.level
                c.wordsPerFixation shouldBe 3
            }
            withClue("el par: palabra a palabra con la letra del RSVP, y solo el ORP cambia entre los dos") {
                val rsvp = steps[3].config
                rsvp.orpEnabled shouldBe false
                rsvp.wordsPerFixation shouldBe FixationLimits.MIN_WORDS_PER_FIXATION
                rsvp.fontSizeSp shouldBe 34f
                rsvp.guideLevel shouldBe 2
                steps[5].config shouldBe rsvp.copy(orpEnabled = true)
            }
            withClue("grupos: las palabras por fijación del nivel") {
                steps[7].config.wordsPerFixation shouldBe 3
                steps[7].config.fontSizeSp shouldBe 34f
            }
            withClue("el texto del nivel: la página con la guía del nivel, como la presenta el lector") {
                val c = steps[8].config
                c.fontSizeSp shouldBe PagedText.FONT_SP.toFloat()
                c.guideLevel shouldBe 2
                c.wordsPerFixation shouldBe 3
            }
            withClue("los que no leen llevan la del paso del nivel, que es la de la sesión") {
                steps.filter { it.reading == null }.all { it.config == steps[8].config } shouldBe true
            }
        }
    }

    "el paso de grupos toma su modo de lo que congela: palabra a palabra con una palabra, grupos con más" {
        runTest {
            withClue("nivel 1, una palabra por fijación y ORP en Ajustes: RSVP con ORP, en el bucket del par") {
                val h = TrainingHarness(UserPreferences(orpEnabled = true))
                h.own("x", chunks = 8)
                h.bucketWith(ReadingMode.RSVP, TextGenre.DIVULGACION, target = 320, probeWpm = null)
                val grupos = h.ready(SessionPlanKind.FULL).steps[7]
                grupos.kind shouldBe BlockKind.CHUNKED
                grupos.config.wordsPerFixation shouldBe 1
                grupos.mode shouldBe ReadingMode.RSVP_ORP
                grupos.targetWpm shouldBe 320
            }
            withClue("nivel 2, dos palabras por fijación: grupos, en su propio bucket, que no tiene estado") {
                val h = TrainingHarness()
                h.atLevel(2)
                h.own("x", chunks = 8)
                h.bucketWith(ReadingMode.RSVP, TextGenre.DIVULGACION, target = 320, probeWpm = null)
                val grupos = h.ready(SessionPlanKind.FULL).steps[7]
                grupos.config.wordsPerFixation shouldBe 2
                grupos.mode shouldBe ReadingMode.CHUNKED
                (grupos.targetWpm to grupos.wpmFromAdaptive) shouldBe (250 to false)
            }
        }
    }

    "cada paso que lee lleva el modo en que el lector lo presenta con su configuración, en los niveles 1 a 5" {
        runTest {
            (1..5).forEach { level ->
                listOf(false, true).forEach { orp ->
                    val h = TrainingHarness(UserPreferences(orpEnabled = orp))
                    h.atLevel(level)
                    h.own("x", chunks = 8)
                    val steps = h.ready(SessionPlanKind.FULL).steps + h.ready(SessionPlanKind.SHORT).steps
                    steps.filter { it.reading != null }.forEach { step ->
                        val paged = step.mode == ReadingMode.GUIDED_FIXATIONS
                        withClue("nivel $level, ORP $orp, paso ${step.index} (${step.kind})") {
                            step.mode shouldBe step.config.readerMode(paged)
                        }
                    }
                }
            }
        }
    }

    "con la estrategia A/B, el paso con ORP lleva la semilla de su alternancia, y el que no, ninguna" {
        runTest {
            val h = TrainingHarness(UserPreferences(orpEnabled = false, orpStrategyId = "AB"))
            h.own("x")
            val steps = h.ready(SessionPlanKind.FULL).steps
            steps[5].config.orpEnabled shouldBe true
            steps[5].config.orpAbSeed shouldBe 1L
            steps[3].config.orpAbSeed.shouldBeNull()
            steps[8].config.orpAbSeed.shouldBeNull()
        }
    }

    "sin textos propios la completa no tiene par: los curados son de un trozo, y el plan dice qué falta" {
        runTest {
            val h = TrainingHarness()
            listOf("c1", "c2", "c3", "c4", "c5").forEach { h.single(it) }
            h.single("r1", reservedFor = CorpusReservation.BASELINE.name)

            h.plan(SessionPlanKind.FULL) shouldBe TrainingPlan.Missing(
                SessionPlanKind.FULL,
                LevelTable()[1],
                levelText = null,
                reading = ReadingRequirement(chunks = 4, consecutive = 2),
            )
            withClue("la corta sí: su texto del nivel puede ser un curado no reservado") {
                val short = h.ready(SessionPlanKind.SHORT)
                short.levelStep!!.reading!!.curated shouldBe true
                short.levelStep!!.reading!!.text.id shouldNotBe "r1"
            }
        }
    }

    "un texto propio al que le quedan dos trozos da el par, y los curados los pasos 1 y 7" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 2)
            listOf("c1", "c2", "c3").forEach { h.single(it) }
            val plan = h.ready(SessionPlanKind.FULL)
            plan.segments() shouldContainExactly
                listOf(null, "c1k0", null, "xk0", null, "xk1", null, "c2k0", "c3k0", null, null)
            plan.steps[3].reading!!.curated shouldBe false
            plan.steps[1].reading!!.chunkPosition.shouldBeNull()
            plan.steps[3].reading!!.chunkPosition shouldBe ChunkPosition(0, 2, "")
        }
    }

    "al texto de «Seguir leyendo» le queda uno: lo lee el paso 1, y el par sigue en el siguiente texto" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 3)
            h.own("y", chunks = 6)
            // x leído hasta su último trozo: es el de «Seguir leyendo»
            val now = h.clock.instant().toEpochMilli()
            h.sessions.create(TestRecords.session("antes", "x", "xk1", now, completed = true))
            h.sessions.create(TestRecords.session("antes2", "x", "xk0", 0, completed = true))

            h.ready(SessionPlanKind.FULL).segments() shouldContainExactly
                listOf(null, "xk2", null, "yk0", null, "yk1", null, "yk2", "yk3", null, null)
        }
    }

    "una relectura a medias como última lectura: los pasos y el del nivel leen solo trozos sin leer, en orden" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 12)
            h.sessions.create(TestRecords.session("s1", "x", "xk0", 1_000, completed = true))
            h.sessions.create(TestRecords.session("s2", "x", "xk1", 2_000, completed = true))
            h.sessions.create(TestRecords.session("s3", "x", "xk0", 3_000, completed = false)) // releer xk0, a medias

            h.ready(SessionPlanKind.FULL).segments().filterNotNull() shouldContainExactly
                listOf("xk2", "xk3", "xk4", "xk5", "xk6")
            withClue("la corta tampoco relee xk0 en el paso del nivel") {
                h.ready(SessionPlanKind.SHORT).levelStep!!.reading!!.segment.id shouldBe "xk2"
            }
        }
    }

    "con un trozo leído en medio, los pasos siguen en el mismo texto tras él antes de gastar un curado" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 10)
            listOf("c1", "c2").forEach { h.single(it) }
            val now = h.clock.instant().toEpochMilli()
            // xk3, leído desde la ficha; xk0, a medias después
            h.sessions.create(TestRecords.session("salto", "x", "xk3", now - 120_000, completed = true))
            h.sessions.create(TestRecords.session("medias", "x", "xk0", now, completed = false))

            h.ready(SessionPlanKind.FULL).segments().filterNotNull() shouldContainExactly
                listOf("xk0", "xk1", "xk2", "xk4", "xk5")
        }
    }

    "en los niveles 1–5 el paso del nivel sigue en el texto del paso 7, aunque otro vaya antes en «Seguir leyendo»" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 4)
            h.own("y", chunks = 6)
            val now = h.clock.instant().toEpochMilli()
            h.sessions.create(TestRecords.session("a", "x", "xk0", now - 120_000, completed = true))
            h.sessions.create(TestRecords.session("b", "x", "xk1", now, completed = true))

            h.ready(SessionPlanKind.FULL).segments().filterNotNull() shouldContainExactly
                listOf("xk2", "yk0", "yk1", "yk2", "yk3")
        }
    }

    "el WPM de cada paso sale del bucket del género de su texto, aunque compartan la familia del modo" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 3, genre = TextGenre.NARRATIVA_SENCILLA)
            h.own("y", chunks = 6, genre = TextGenre.DIVULGACION)
            h.bucketWith(ReadingMode.GUIDED_FIXATIONS, TextGenre.DIVULGACION, target = 300, probeWpm = null)
            val now = h.clock.instant().toEpochMilli()
            h.sessions.create(TestRecords.session("a", "x", "xk0", now - 120_000, completed = true))
            h.sessions.create(TestRecords.session("b", "x", "xk1", now, completed = true))
            val steps = h.ready(SessionPlanKind.FULL).steps

            withClue("fijaciones, sobre la narrativa de x: su bucket no tiene estado") {
                steps[1].reading!!.text.id shouldBe "x"
                (steps[1].targetWpm to steps[1].wpmFromAdaptive) shouldBe (250 to false)
            }
            withClue("el texto del nivel, sobre la divulgación de y: el objetivo de su bucket") {
                steps[8].reading!!.text.id shouldBe "y"
                (steps[8].targetWpm to steps[8].wpmFromAdaptive) shouldBe (300 to true)
            }
        }
    }

    "la corta con un texto del corpus en el paso del nivel pide las seis de su variante" {
        runTest {
            val h = TrainingHarness()
            h.single("c1")
            val plan = h.ready(SessionPlanKind.SHORT)
            plan.levelStep!!.reading!!.curated shouldBe true
            withClue("con cuatro, dos ítems del conjunto curado se gastarían sin preguntar (§3.2)") {
                plan.steps[3].questionCount shouldBe CorpusSchema.SCORING_QUESTIONS_PER_SET
                CorpusSchema.SCORING_QUESTIONS_PER_SET shouldBe 6
            }
        }
    }

    "sin nada que leer, el plan dice qué falta al paso del nivel y a los demás" {
        runTest {
            val h = TrainingHarness()
            val requirement = h.program.requirementOf(LevelTable()[1])
            h.plan(SessionPlanKind.FULL) shouldBe TrainingPlan.Missing(
                SessionPlanKind.FULL,
                LevelTable()[1],
                levelText = requirement,
                reading = ReadingRequirement(4, 2),
            )
            h.plan(SessionPlanKind.SHORT) shouldBe
                TrainingPlan.Missing(SessionPlanKind.SHORT, LevelTable()[1], levelText = requirement, reading = null)
            withClue("sin ningún trozo en la biblioteca no es que los demás pasos se lo lleven") {
                (h.plan(SessionPlanKind.FULL) as TrainingPlan.Missing).levelTextAfterOthers.shouldBeNull()
            }
        }
    }

    "un texto de cuatro trozos da los pasos 1 a 7, y al del nivel le falta el quinto" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 4)
            val missing = h.plan(SessionPlanKind.FULL).shouldBeInstanceOf<TrainingPlan.Missing>()
            missing.levelText shouldBe h.program.requirementOf(LevelTable()[1])
            missing.reading.shouldBeNull()
            withClue("hay trozos sin leer: al del nivel le falta uno porque los demás pasos se llevaron cuatro") {
                missing.levelTextAfterOthers shouldBe ReadingRequirement(4, 2)
            }
        }
    }

    "en los niveles 6–9 el nivel elige primero su texto completo, y los demás leen de lo que queda" {
        runTest {
            val h = TrainingHarness()
            h.atLevel(6)
            h.single("w", words = 700, curated = false)
            h.own("x")
            val plan = h.ready(SessionPlanKind.FULL)
            plan.segments() shouldContainExactly
                listOf(null, "xk0", null, "xk1", null, "xk2", null, "xk3", "wk0", null, null)
            plan.levelStep!!.reading!!.chunkPosition.shouldBeNull()
        }
    }

    "en los niveles 6–9 un texto completo propio no lo gastan los demás pasos si el nivel lo necesita" {
        runTest {
            val h = TrainingHarness()
            h.atLevel(6)
            // w es el único texto que cumple el nivel; sin elegirlo primero, el paso 1 se lo llevaría
            h.single("w", words = 700, curated = false, genre = TextGenre.DIVULGACION)
            h.own("x", chunks = 5, importedAt = Instant.EPOCH.minusSeconds(60))
            h.ready(SessionPlanKind.FULL).levelStep!!.reading!!.segment.id shouldBe "wk0"
        }
    }

    "el sondeo solo cae en un paso con preguntas; los demás del bucket van al objetivo" {
        runTest {
            val h = TrainingHarness()
            h.own("x", genre = TextGenre.DIVULGACION)
            h.bucketWith(ReadingMode.GUIDED_FIXATIONS, TextGenre.DIVULGACION, target = 300, probeWpm = 345)
            h.bucketWith(ReadingMode.RSVP, TextGenre.DIVULGACION, target = 320, probeWpm = 368)
            val steps = h.ready(SessionPlanKind.FULL).steps

            withClue("fijaciones y texto del nivel comparten bucket: el sondeo, al del nivel, que tiene preguntas") {
                (steps[1].role to steps[1].targetWpm) shouldBe (SessionRole.STANDARD to 300)
                (steps[8].role to steps[8].targetWpm) shouldBe (SessionRole.PROBE to 345)
            }
            withClue("el par es una observación: los dos al mismo WPM y con el mismo papel") {
                (steps[3].role to steps[3].targetWpm) shouldBe (SessionRole.PROBE to 368)
                (steps[5].role to steps[5].targetWpm) shouldBe (SessionRole.PROBE to 368)
            }
            withClue("los grupos del nivel 1 son de una palabra: el bucket del par, al objetivo, sin sondeo") {
                steps[7].mode shouldBe ReadingMode.RSVP
                (steps[7].role to steps[7].targetWpm) shouldBe (SessionRole.STANDARD to 320)
                steps[7].wpmFromAdaptive shouldBe true
                steps[8].wpmFromAdaptive shouldBe true
            }
        }
    }

    "sin sondeo pedido, la sugerencia con allowProbe = false es la misma" {
        runTest {
            val h = TrainingHarness()
            h.bucketWith(ReadingMode.RSVP, TextGenre.DIVULGACION, target = 320, probeWpm = null)
            h.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP) shouldBe
                h.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP, allowProbe = false)
            h.bucketWith(ReadingMode.RSVP, TextGenre.DIVULGACION, target = 320, probeWpm = 368)
            h.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP, allowProbe = false) shouldBe
                StartSuggestion(320, SessionRole.STANDARD, fromAdaptive = true)
        }
    }

    "los reservados para una medida no los lee ningún paso" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            h.single("r", reservedFor = CorpusReservation.TRANSFER.name)
            h.ready(SessionPlanKind.FULL).steps.mapNotNull { it.reading?.text?.id }.toSet() shouldBe setOf("x")
        }
    }

    "el libro elegido se lee antes que el de «Seguir leyendo»; sin elegir, o con uno que no vale, como siempre" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 6)
            h.own("y", chunks = 6, importedAt = Instant.EPOCH.plusSeconds(60))
            withClue("sin elegir, el importado más recientemente") {
                h.ready(SessionPlanKind.FULL).segments().filterNotNull() shouldContainExactly
                    listOf("yk0", "yk1", "yk2", "yk3", "yk4")
            }
            h.plan(SessionPlanKind.FULL, bookId = "x").shouldBeInstanceOf<TrainingPlan.Ready>()
                .segments().filterNotNull() shouldContainExactly listOf("xk0", "xk1", "xk2", "xk3", "xk4")
            withClue("en la corta sin paso de lectura, el del nivel") {
                h.plan(SessionPlanKind.SHORT, bookId = "x").shouldBeInstanceOf<TrainingPlan.Ready>()
                    .levelStep!!.reading!!.segment.id shouldBe "xk0"
            }
            withClue("un texto que no está no cambia nada") {
                h.plan(SessionPlanKind.FULL, bookId = "nada").shouldBeInstanceOf<TrainingPlan.Ready>()
                    .segments().filterNotNull().first() shouldBe "yk0"
            }
        }
    }

    "lo que el libro elegido no puede dar lo leen los demás textos, y el plan no se queda sin texto" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 2)
            h.own("y", chunks = 6, importedAt = Instant.EPOCH.plusSeconds(60))
            val plan = h.plan(SessionPlanKind.FULL, bookId = "x").shouldBeInstanceOf<TrainingPlan.Ready>()
            plan.segments().filterNotNull().first() shouldBe "xk0"
            plan.steps.mapNotNull { it.reading?.text?.id }.toSet() shouldBe setOf("x", "y")
        }
    }

    "en los niveles 6–9 el texto completo elegido es el del nivel, si cumple" {
        runTest {
            val h = TrainingHarness()
            h.atLevel(6)
            h.own("x")
            h.single("w1", words = 700, curated = false)
            h.single("w2", words = 700, curated = false)
            h.plan(SessionPlanKind.FULL, bookId = "w2").shouldBeInstanceOf<TrainingPlan.Ready>()
                .levelStep!!.reading!!.segment.id shouldBe "w2k0"
            h.plan(SessionPlanKind.FULL, bookId = "w1").shouldBeInstanceOf<TrainingPlan.Ready>()
                .levelStep!!.reading!!.segment.id shouldBe "w1k0"
        }
    }

    "con el corpus primero (G934), las fijaciones, los grupos y el nivel leen del corpus, y el par un propio" {
        runTest {
            val h = TrainingHarness(UserPreferences(trainingCorpusFirst = true))
            h.own("x", chunks = 6)
            listOf("c1", "c2", "c3", "c4").forEach { h.single(it) }
            h.single("r", reservedFor = CorpusReservation.BASELINE.name)

            val plan = h.ready(SessionPlanKind.FULL)
            val corpusSteps = listOf(1, 7, 8).map { plan.steps[it].reading!! }
            corpusSteps.forEach { it.curated shouldBe true }
            corpusSteps.map { it.text.id }.toSet() shouldHaveSize 3
            withClue("los reservados para la línea base, tampoco con el corpus primero") {
                corpusSteps.map { it.text.id } shouldNotContain "r"
            }
            withClue("los textos del corpus son de un trozo: el par sigue en el propio, dos seguidos") {
                listOf(plan.steps[3], plan.steps[5]).map { it.reading!!.segment.id } shouldContainExactly
                    listOf("xk0", "xk1")
            }
            withClue("la corta: su paso del nivel lee del corpus") {
                h.ready(SessionPlanKind.SHORT).levelStep!!.reading!!.curated shouldBe true
            }
        }
    }

    "sin el ajuste, con el mismo material, todo lo lee el propio, como siempre" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 6)
            listOf("c1", "c2", "c3", "c4").forEach { h.single(it) }

            h.ready(SessionPlanKind.FULL).segments() shouldContainExactly
                listOf(null, "xk0", null, "xk1", null, "xk2", null, "xk3", "xk4", null, null)
        }
    }

    "con el corpus primero, los libros que se pueden elegir empiezan por los del corpus" {
        runTest {
            val h = TrainingHarness(UserPreferences(trainingCorpusFirst = true))
            h.single("c")
            h.own("y", chunks = 3)
            h.single("r", reservedFor = CorpusReservation.BASELINE.name)
            h.plan.books().map { it.text.id } shouldContainExactly listOf("c", "y")
        }
    }

    "los libros que se pueden elegir: sin reservados ni terminados, los propios antes que los del corpus" {
        runTest {
            val h = TrainingHarness()
            h.single("c")
            h.own("x", chunks = 1)
            h.own("y", chunks = 3)
            h.single("r", reservedFor = CorpusReservation.BASELINE.name)
            h.sessions.create(TestRecords.session("leído", "x", "xk0", 0, completed = true))
            h.plan.books().map { it.text.id } shouldContainExactly listOf("y", "c")
        }
    }

    "PlanProgramSession con reservas: no propone un trozo reservado, y mira antes el texto preferido" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 4)
            h.own("y", chunks = 4, importedAt = Instant.EPOCH.plusSeconds(60))
            withClue("sin reservas, el importado más recientemente") {
                h.program().shouldBeInstanceOf<ProgramPlan.Ready>().segmentId shouldBe "yk0"
            }
            h.program(reserved = setOf("xk0", "xk1"), preferTextId = "x")
                .shouldBeInstanceOf<ProgramPlan.Ready>().segmentId shouldBe "xk2"
            h.program(reserved = setOf("yk0", "yk1", "yk2", "yk3"))
                .shouldBeInstanceOf<ProgramPlan.Ready>().segmentId shouldBe "xk0"
        }
    }

    "la sesión que se ofrece primero: la de Ajustes, y la corta con la racha de fatiga de §137" {
        preferredSessionKind(UserPreferences(), fatigueStreak = 0) shouldBe SessionPlanKind.FULL
        preferredSessionKind(UserPreferences(), fatigueStreak = 2) shouldBe SessionPlanKind.FULL
        preferredSessionKind(UserPreferences(), fatigueStreak = 3) shouldBe SessionPlanKind.SHORT
        preferredSessionKind(UserPreferences(), fatigueStreak = 6) shouldBe SessionPlanKind.SHORT
        preferredSessionKind(UserPreferences(defaultSessionKind = SessionPlanKind.SHORT), 0) shouldBe
            SessionPlanKind.SHORT
        preferredSessionKind(UserPreferences(defaultSessionKind = SessionPlanKind.BASELINE), 0) shouldBe
            SessionPlanKind.FULL
    }
})
