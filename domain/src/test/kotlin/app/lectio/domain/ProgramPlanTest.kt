package app.lectio.domain

import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.domain.TestRecords.segment
import app.lectio.domain.TestRecords.session
import app.lectio.domain.TestRecords.text
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * Qué texto propone «Entrenar» en cada nivel (docs/07 §6, `PlanProgramSession`): el trozo o el
 * texto entero que pide la tabla, con las exclusiones que no se pueden deshacer y la preferencia
 * de «Seguir leyendo» (docs/10 §70d). Y cómo la presentación del nivel llega al snapshot.
 */
class ProgramPlanTest : StringSpec({

    /** La biblioteca en memoria, con el perfil sembrado en el nivel 1 hasta que [atLevel] lo mueva. */
    class Harness {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        val profiles = FakeProfileRepository()

        // Sin experimentos a propósito: este test mide el plan del nivel, y la reserva de una plaza la
        // miden `ExperimentSessionTest` y el test de `PlanTrainingSession`. Va explícito porque el
        // parámetro ya no tiene valor por defecto (capa C de la fase 8).
        val plan = PlanProgramSession(texts, sessions, profiles, experiments = null)

        suspend fun atLevel(currentLevel: Int): Harness = apply {
            profiles.update(profiles.local().copy(currentLevel = currentLevel))
        }

        /**
         * Un texto troceado en [chunks] trozos de 100 caracteres, `<id>k0`, `<id>k1`…, que se reparten
         * sus [words] palabras a partes iguales.
         */
        @Suppress("LongParameterList") // cada hecho del texto con su nombre; el test pone solo los suyos
        fun chunked(
            id: String,
            chunks: Int = 3,
            genre: TextGenre = TextGenre.DIVULGACION,
            importedAt: Instant = Instant.EPOCH,
            words: Int = 500 * chunks,
            reservedFor: String = ImportProvenance.NO_RESERVATION,
            removedAt: Instant? = null,
            label: String = "",
        ): TextRecord {
            val record = text(id, title = "Texto $id", genre = genre, importedAt = importedAt, removedAt = removedAt)
                .copy(wordCount = words, reservedFor = reservedFor)
            val segments = List(chunks) { i ->
                segment("${id}k$i", id, SegmentKind.CHUNK, i, i * 100, (i + 1) * 100, label)
                    .copy(wordCount = words / chunks)
            }
            texts.put(record, "x".repeat(chunks * 100), segments)
            return record
        }

        /**
         * Un texto completo: su cuerpo entero en un solo trozo, `<id>k0`, con [words] palabras y
         * [difficulty]. [textDifficulty] es la del texto, que por defecto es la misma.
         */
        @Suppress("LongParameterList") // cada hecho del texto con su nombre; el test pone solo los suyos
        fun whole(
            id: String,
            words: Int,
            difficulty: Double = 0.5,
            genre: TextGenre = TextGenre.DIVULGACION,
            importedAt: Instant = Instant.EPOCH,
            reservedFor: String = ImportProvenance.NO_RESERVATION,
            removedAt: Instant? = null,
            textDifficulty: Double = difficulty,
        ): TextRecord {
            val record = text(
                id,
                title = "Texto $id",
                genre = genre,
                difficulty = textDifficulty,
                importedAt = importedAt,
                removedAt = removedAt,
            ).copy(wordCount = words, reservedFor = reservedFor)
            val only = segment("${id}k0", id, SegmentKind.CHUNK, 0, 0, 600)
                .copy(wordCount = words, difficultyScore = difficulty)
            texts.put(record, "x".repeat(600), listOf(only))
            return record
        }

        /** Un texto sin trozos, como los de la fase 1, con [words] palabras. */
        fun unchunked(
            id: String,
            words: Int,
        ): TextRecord {
            val record = text(id, title = "Texto $id").copy(wordCount = words)
            texts.put(record, "x".repeat(600))
            return record
        }

        /** Una sesión completada sobre [segmentId] de [textId], empezada en [at]. */
        suspend fun read(
            textId: String,
            segmentId: String?,
            at: Long,
            completed: Boolean = true,
        ) = sessions.create(session("s$textId$segmentId$at", textId, segmentId, at, completed = completed))

        /** Una sesión del programa del nivel [level], medida en [raw] bruto, de un texto de [genre]. */
        suspend fun program(
            level: Int,
            raw: Double,
            genre: TextGenre,
            at: Long,
            role: SessionRole = SessionRole.STANDARD,
        ) = sessions.create(
            session("p$level$genre$at", "p", null, at, completed = true).copy(
                plannedBy = SessionOrigin.LEVEL_PROGRAM,
                levelId = level,
                comprehension = raw,
                comprehensionCorrected = raw,
                textGenre = genre,
                role = role.name,
            ),
        )
    }

    fun ProgramPlan.ready(): ProgramPlan.Ready = shouldBeInstanceOf<ProgramPlan.Ready>()

    "los niveles 1–5 leen un trozo y del 6 en adelante el texto entero, con el rango de la tabla" {
        val plan = Harness().plan
        val table = LevelTable()
        (1..5).forEach { id ->
            withClue("nivel $id") {
                plan.requirementOf(table[id]) shouldBe TextRequirement(chunk = true, 400, 600, null)
            }
        }
        plan.requirementOf(table[6]) shouldBe TextRequirement(chunk = false, 600, 900, null)
        plan.requirementOf(table[7]) shouldBe TextRequirement(chunk = false, 600, 900, null)
        plan.requirementOf(table[8]) shouldBe TextRequirement(chunk = false, 1_500, null, null)
        plan.requirementOf(table[9]) shouldBe TextRequirement(chunk = false, 1_500, null, 0.65)
    }

    "nivel 1: el trozo que propone la ficha del texto leído más recientemente sin terminar" {
        runTest {
            val h = Harness()
            h.chunked("a", label = "Uno")
            h.chunked("b", label = "Dos")
            h.read("a", "ak0", at = 1_000)
            h.read("b", "bk0", at = 2_000)

            val ready = h.plan().ready()
            ready.level.id shouldBe 1
            ready.textId shouldBe "b"
            ready.title shouldBe "Texto b"
            ready.segmentId shouldBe "bk1"
            ready.chunkPosition shouldBe ChunkPosition(index = 1, total = 3, label = "Dos")
            ready.wordCount shouldBe 500
            ready.mode shouldBe PlanProgramSession.PROGRAM_MODE
            ready.presentation shouldBe LevelTable()[1].presentation
        }
    }

    "un trozo a medias se repite, como en «Seguir leyendo»" {
        runTest {
            val h = Harness()
            h.chunked("a")
            h.read("a", "ak0", at = 1_000)
            h.read("a", "ak1", at = 2_000, completed = false)
            h.plan().ready().segmentId shouldBe "ak1"
        }
    }

    // D12 de la fase 9 (docs/05 §5.3): la regla de seguir es la de la ficha, y el programa la hereda por
    // `nextUnread`. Antes, la relectura a medias de ak0 era «Seguir leyendo» y el nivel seguía tras ella.
    "una relectura a medias de un trozo ya leído no mueve el trozo del nivel: sigue tras el último leído" {
        runTest {
            val h = Harness()
            h.chunked("a", chunks = 5)
            h.read("a", "ak0", at = 1_000)
            h.read("a", "ak3", at = 2_000) // un salto desde la ficha
            h.read("a", "ak0", at = 3_000, completed = false) // releer ak0, a medias
            val ready = h.plan().ready()
            ready.segmentId shouldBe "ak4"
            ready.chunkPosition shouldBe ChunkPosition(index = 4, total = 5, label = "")
        }
    }

    "un trozo que una continuación dejó leído no se vuelve a proponer (fase 9)" {
        runTest {
            val h = Harness()
            h.chunked("a")
            h.read("a", "ak0", at = 1_000)
            h.sessions.create(session("c", "a", "ak1", 2_000, completed = false).copy(continuedToEnd = true))
            h.plan().ready().segmentId shouldBe "ak2"
        }
    }

    "los no empezados van después de los empezados, y entre ellos el importado más recientemente" {
        runTest {
            val h = Harness()
            h.chunked("nuevo", importedAt = Instant.ofEpochMilli(5_000))
            h.chunked("reciente", importedAt = Instant.ofEpochMilli(9_000))
            h.chunked("empezado", importedAt = Instant.ofEpochMilli(1))
            h.read("empezado", "empezadok0", at = 100)

            h.plan().ready().textId shouldBe "empezado"
            h.read("empezado", "empezadok1", at = 200)
            h.read("empezado", "empezadok2", at = 300)
            withClue("terminado: ya no se propone, y de los nuevos va el importado más recientemente") {
                h.plan().ready().textId shouldBe "reciente"
            }
        }
    }

    "se excluyen los reservados para la línea base o la transferencia, los quitados y los sin trozos" {
        runTest {
            val h = Harness()
            h.chunked("base", reservedFor = CorpusReservation.BASELINE.name)
            h.chunked("transfer", reservedFor = CorpusReservation.TRANSFER.name)
            h.chunked("quitado", removedAt = Instant.ofEpochMilli(10))
            h.unchunked("fase1", words = 500)

            val plan = h.plan().shouldBeInstanceOf<ProgramPlan.NoText>()
            plan.level.id shouldBe 1
            plan.requirement shouldBe TextRequirement(chunk = true, 400, 600, null)
        }
    }

    "sin ningún texto, NoText con el requisito del nivel" {
        runTest {
            Harness().plan().shouldBeInstanceOf<ProgramPlan.NoText>().requirement.chunk.shouldBeTrue()
        }
    }

    "nivel 6: un texto de un solo trozo de 700 palabras sirve, y se lee ese trozo" {
        runTest {
            val h = Harness().atLevel(6)
            h.whole("corto", words = 500)
            h.whole("largo", words = 1_000)
            h.whole("justo", words = 700)

            val ready = h.plan().ready()
            ready.level.id shouldBe 6
            ready.textId shouldBe "justo"
            withClue("el trozo único: el lector y el cuestionario trabajan sobre él") {
                ready.segmentId shouldBe "justok0"
            }
            withClue("un texto completo no se enseña como «trozo 1 de 1»") { ready.chunkPosition.shouldBeNull() }
            ready.wordCount shouldBe 700
        }
    }

    "un texto de dos trozos que suman 700 palabras no es un texto completo" {
        runTest {
            val h = Harness().atLevel(6)
            h.chunked("partido", chunks = 2, words = 700)
            val none = h.plan().shouldBeInstanceOf<ProgramPlan.NoText>()
            none.requirement shouldBe TextRequirement(chunk = false, 600, 900, null)
        }
    }

    "texto completo: fuera los sin trozos, los reservados, los quitados y el ya leído; el empezado sigue" {
        runTest {
            val h = Harness().atLevel(6)
            h.unchunked("fase1", words = 700)
            h.whole("base", words = 700, reservedFor = CorpusReservation.BASELINE.name)
            h.whole("transfer", words = 700, reservedFor = CorpusReservation.TRANSFER.name)
            h.whole("quitado", words = 700, removedAt = Instant.ofEpochMilli(10))
            h.whole("leido", words = 700)
            h.read("leido", "leidok0", at = 1_000)
            h.plan().shouldBeInstanceOf<ProgramPlan.NoText>()

            h.whole("empezado", words = 700)
            h.read("empezado", "empezadok0", at = 2_000, completed = false)
            withClue("a medias no está terminado: se vuelve a proponer, como «Seguir leyendo»") {
                h.plan().ready().segmentId shouldBe "empezadok0"
            }
        }
    }

    "nivel 6 prefiere un género que todavía no cuente para el criterio" {
        runTest {
            val h = Harness().atLevel(6)
            h.whole("div", words = 700, genre = TextGenre.DIVULGACION)
            h.whole("nar", words = 700, genre = TextGenre.NARRATIVA_SENCILLA)
            h.read("div", "divk0", at = 5_000, completed = false)

            withClue("sin sesiones que cuenten manda la lectura reciente") { h.plan().ready().textId shouldBe "div" }

            h.program(level = 6, raw = 0.9, genre = TextGenre.DIVULGACION, at = 6_000)
            withClue("la divulgación ya cuenta: va antes la narrativa") { h.plan().ready().textId shouldBe "nar" }

            h.program(level = 6, raw = 0.9, genre = TextGenre.NARRATIVA_SENCILLA, at = 7_000)
            withClue("con los dos contados vuelve a mandar la lectura reciente") {
                h.plan().ready().textId shouldBe "div"
            }
        }
    }

    "una sesión por debajo del umbral, un sondeo o una de otro nivel no cuentan como género" {
        runTest {
            val h = Harness().atLevel(6)
            h.whole("div", words = 700, genre = TextGenre.DIVULGACION)
            h.whole("nar", words = 700, genre = TextGenre.NARRATIVA_SENCILLA)
            h.read("div", "divk0", at = 5_000, completed = false)
            h.program(level = 6, raw = 0.5, genre = TextGenre.DIVULGACION, at = 6_000)
            h.program(level = 6, raw = 0.9, genre = TextGenre.DIVULGACION, at = 6_500, role = SessionRole.PROBE)
            h.program(level = 5, raw = 0.9, genre = TextGenre.DIVULGACION, at = 7_000)
            h.plan().ready().textId shouldBe "div"
        }
    }

    "un texto leído entero en la fase 1 y troceado después en un trozo no se vuelve a proponer entero" {
        runTest {
            val h = Harness().atLevel(6)
            h.whole("leido", words = 700)
            h.read("leido", null, at = 1_000)
            h.plan().shouldBeInstanceOf<ProgramPlan.NoText>()
        }
    }

    "nivel 8: un texto de un solo trozo de 1.600 palabras; uno de 900 no llega" {
        runTest {
            val h = Harness().atLevel(8)
            h.whole("corto", words = 900, importedAt = Instant.ofEpochMilli(2))
            h.whole("largo", words = 1_600, importedAt = Instant.ofEpochMilli(1))
            val ready = h.plan().ready()
            ready.textId shouldBe "largo"
            ready.segmentId shouldBe "largok0"
            ready.wordCount shouldBe 1_600
        }
    }

    "nivel 9: dificultad por encima de 0,65 —0,65 justos no entra, 0,66 sí— y medida sobre el trozo" {
        runTest {
            val h = Harness().atLevel(9)
            h.whole("justo", words = 1_600, difficulty = 0.65, importedAt = Instant.ofEpochMilli(3))
            h.whole(
                "texto",
                words = 1_600,
                difficulty = 0.5,
                textDifficulty = 0.9,
                importedAt = Instant.ofEpochMilli(2),
            )
            h.whole("corto", words = 900, difficulty = 0.9, importedAt = Instant.ofEpochMilli(4))
            val none = h.plan().shouldBeInstanceOf<ProgramPlan.NoText>()
            none.requirement shouldBe TextRequirement(chunk = false, 1_500, null, 0.65)

            h.whole("dificil", words = 1_600, difficulty = 0.66, importedAt = Instant.ofEpochMilli(1))
            h.plan().ready().textId shouldBe "dificil"
            withClue("el 8 no pide dificultad: el importado más recientemente de los que llegan a 1.500") {
                h.plan(levelId = 8).ready().textId shouldBe "justo"
            }
        }
    }

    "por defecto planifica el nivel vigente del perfil, y con nivel explícito ese" {
        runTest {
            val h = Harness().atLevel(3)
            h.chunked("a")
            h.plan().level.id shouldBe 3
            h.plan(levelId = 2).level.id shouldBe 2
        }
    }

    "la presentación del nivel congela la guía y las palabras por fijación, y nada más" {
        val original = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)
        val level4 = LevelTable()[4].presentation
        val frozen = level4.applyTo(original)
        frozen.guideLevel shouldBe 2
        frozen.wordsPerFixation shouldBe 3
        frozen shouldBe original.copy(guideLevel = 2, wordsPerFixation = 3)
        withClue("las fijaciones por renglón son de las preferencias, no del nivel") {
            frozen.fixationsPerLine shouldBe original.fixationsPerLine
        }
    }

    "PrepareReading aplica adjust al snapshot recién congelado y no al de una sesión retomada" {
        runTest {
            val texts = FakeTextRepository()
            texts.put(text("t"), "Uno dos tres. Cuatro cinco seis.")
            val prepare = PrepareReading(texts, FakeSettingsRepository(), SpanishProfile(), CountingSeeds())

            val fresh = prepare("t", adjust = { it.copy(guideLevel = 0, wordsPerFixation = 3) })
            fresh.snapshot.guideLevel shouldBe 0
            fresh.snapshot.wordsPerFixation shouldBe 3

            val frozen = SessionConfigSnapshot.of(UserPreferences(guideLevel = 2), "NONE", orpAbSeed = null)
            val resumed = prepare("t", frozen = frozen, adjust = { it.copy(guideLevel = 0) })
            resumed.snapshot shouldBe frozen
            (resumed.snapshot.guideLevel == 0).shouldBeFalse()
        }
    }
})
