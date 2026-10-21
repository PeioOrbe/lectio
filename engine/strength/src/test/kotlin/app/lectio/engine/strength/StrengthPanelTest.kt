package app.lectio.engine.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.config
import app.lectio.engine.strength.StrengthFixtures.session
import app.lectio.engine.strength.StrengthFixtures.set
import app.lectio.engine.strength.StrengthFixtures.weight
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * El panel de la fuerza, fila a fila (G823): las sesiones del PC de pega fuera siempre, las provisionales solo en el
 * tonelaje, qué sesiones salen en cada ejercicio —también las que no cuentan—, la mejor serie sin las de 0 reps, los
 * días en la zona del panel, el peso corporal de cada sesión, los bordes del periodo y el 1RM.
 */
class StrengthPanelTest : StringSpec({
    val squat = StrengthExercise.SQUAT
    val bench = StrengthExercise.BENCH_PRESS
    val pullUp = StrengthExercise.PULL_UP
    val now = Instant.parse("2026-10-17T12:00:00Z")
    val minute = 60 * SECOND

    fun records(
        session: StrengthSessionRecord,
        vararg sets: StrengthSetRecord,
    ) = SessionRecords(session, sets.toList(), emptyList())

    fun panel(
        vararg sessions: SessionRecords,
        weights: List<BodyWeightRecord> = emptyList(),
        zone: ZoneId = ZoneOffset.UTC,
        weeks: Int = 8,
    ) = StrengthPanel.of(sessions.toList(), weights, zone, now, weeks)

    // unas dominadas, la serie 0 de su sesión: con el peso corporal, que no está en la fila
    fun pullUps(
        sessionId: String,
        repCount: Int = 5,
    ) = set(
        0,
        exercise = pullUp,
        loadKg = null,
        loadOrigin = LoadOrigin.BODY_WEIGHT,
        repCount = repCount,
        sessionId = sessionId,
    )

    "una arrastrada con número es una carga sabida en el panel: tonelaje completo y candidata a la mejor (capa C2a)" {
        val real = session("a", startedAt = Instant.parse("2026-10-14T18:00:00Z"))
        val result = panel(
            records(
                real,
                set(0, loadKg = 80.0, sessionId = "a"),
                set(1, loadKg = 100.0, loadOrigin = LoadOrigin.CARRIED, sessionId = "a"),
            ),
        )
        result[squat].bestByDay.map { it.best?.set?.id } shouldBe listOf("a-1")
        result[squat].tonnageBySession.single().tonnage shouldBe Tonnage.Complete(kg = 900.0)
    }

    "las sesiones del PC de pega no entran nunca, ni siendo definitivas" {
        val replay = session("r", startedAt = Instant.parse("2026-10-15T18:00:00Z"), analyzerId = "replay/guion-1")
        val real = session("a", startedAt = Instant.parse("2026-10-14T18:00:00Z"))
        val result = panel(
            records(replay, set(0, loadKg = 100.0, sessionId = "r")),
            records(real, set(0, loadKg = 80.0, sessionId = "a")),
        )
        result.definitiveSessions shouldBe 1
        result[squat].bestByDay.map { it.best?.set?.id } shouldBe listOf("a-0")
        result[squat].tonnageBySession.map { it.sessionId } shouldBe listOf("a")
        result[squat].oneRepMax.shouldNotBeNull().from.set.id shouldBe "a-0"
    }

    "una provisional entra solo en el tonelaje, y como incompleto aunque todo cuente" {
        val definitive = session(
            "a",
            startedAt = Instant.parse("2026-10-13T18:00:00Z"),
            recordedDurationMicros = 40 * minute,
        )
        val provisional = session(
            "b",
            registryState = StrengthRegistryState.PROVISIONAL,
            startedAt = Instant.parse("2026-10-15T18:00:00Z"),
            recordedDurationMicros = 60 * minute,
        )
        val result = panel(
            records(
                definitive,
                set(0, loadKg = 80.0, startMicros = 0, sessionId = "a"),
                set(1, loadKg = 80.0, startMicros = 120 * SECOND, sessionId = "a"),
            ),
            records(
                provisional,
                set(0, loadKg = 120.0, startMicros = 0, sessionId = "b"),
                set(1, loadKg = 120.0, startMicros = 60 * SECOND, sessionId = "b"),
            ),
        )
        val day = LocalDate.of(2026, 10, 13)
        val firstOfA = set(0, loadKg = 80.0, startMicros = 0, sessionId = "a")
        result[squat].bestByDay shouldBe listOf(DayBest(day, BestSet(firstOfA, loadKg = 80.0, date = day)))
        result[squat].tonnageBySession shouldBe listOf(
            SessionTonnage("a", definitive.startedAt, day, definitive = true, tonnage = Tonnage.Complete(kg = 800.0)),
            SessionTonnage(
                "b",
                provisional.startedAt,
                LocalDate.of(2026, 10, 15),
                definitive = false,
                tonnage = Tonnage.Incomplete(missingSets = 0),
            ),
        )
        result[squat].meanRestMicros shouldBe 90 * SECOND
        result[squat].meanDurationMicros shouldBe 40 * minute
        result[squat].oneRepMax.shouldNotBeNull().kg.shouldNotBeNull() shouldBe (80 * (1 + 5 / 30.0) plusOrMinus 1e-9)
        result.definitiveSessions shouldBe 1
    }

    "el tonelaje de un ejercicio, solo en las sesiones en que salió: con el ejercicio sabido, cuente o no" {
        // La c tiene su sentadilla segura y las reps sin confirmar: no cuenta, pero es de sentadilla, y sale como
        // «incompleta» y con su día sin mejor serie. Antes no salía, y cuanto más dudosa era una sesión más invisible:
        // una barra menos y una línea que unía los días de al lado como si entre ellos no hubiera pasado nada.
        // La d tiene el ejercicio sin confirmar, que no se sabe cuál es: no sale en ninguno. Ni la e, sin clasificar,
        // ni la f, que no era una serie.
        val result = panel(
            records(session("a", startedAt = Instant.parse("2026-10-10T18:00:00Z")), set(0, sessionId = "a")),
            records(
                session("b", startedAt = Instant.parse("2026-10-11T18:00:00Z")),
                set(0, exercise = bench, loadKg = 40.0, repCount = 10, sessionId = "b"),
            ),
            records(
                session("c", startedAt = Instant.parse("2026-10-12T18:00:00Z"), recordedDurationMicros = 50 * minute),
                set(0, repCountOrigin = FieldOrigin.UNCONFIRMED, sessionId = "c"),
            ),
            records(
                session("d", startedAt = Instant.parse("2026-10-13T18:00:00Z")),
                set(0, exercise = bench, exerciseOrigin = FieldOrigin.UNCONFIRMED, sessionId = "d"),
            ),
            records(
                session("e", startedAt = Instant.parse("2026-10-14T18:00:00Z")),
                set(0, exercise = null, sessionId = "e"),
            ),
            records(
                session("f", startedAt = Instant.parse("2026-10-15T18:00:00Z")),
                set(0, exercise = null, exerciseOrigin = FieldOrigin.CORRECTED, sessionId = "f"),
            ),
        )
        result[squat].tonnageBySession.map { it.sessionId to it.tonnage } shouldBe listOf(
            "a" to Tonnage.Complete(kg = 300.0),
            "c" to Tonnage.Incomplete(missingSets = 1),
        )
        result[squat].bestByDay.map { it.date to it.best?.set?.id } shouldBe listOf(
            LocalDate.of(2026, 10, 10) to "a-0",
            LocalDate.of(2026, 10, 12) to null,
        )
        withClue("la duración media es la de las sesiones en que salió, también la que no cuenta") {
            result[squat].meanDurationMicros shouldBe (45 * minute + 50 * minute) / 2
        }
        result[bench].tonnageBySession.map { it.sessionId to it.tonnage } shouldBe
            listOf("b" to Tonnage.Complete(kg = 400.0))
        result[pullUp] shouldBe ExercisePanel(pullUp, emptyList(), emptyList(), null, null, null)
        result.exercises.map { it.exercise } shouldBe StrengthExercise.entries
    }

    "una serie de 0 reps no es la mejor del día ni la del 1RM: no se levantó nada" {
        // 120 kg sacados y sin subir, contestados «0»: la mejor de ese día es el 100 × 5, que sí estima el 1RM. Y un
        // día con solo una de 0 reps está, sin mejor serie.
        val result = panel(
            records(
                session("a", startedAt = Instant.parse("2026-10-12T18:00:00Z")),
                set(0, loadKg = 120.0, repCount = 0, repCountOrigin = FieldOrigin.CORRECTED, sessionId = "a"),
                set(1, loadKg = 100.0, repCount = 5, sessionId = "a"),
            ),
            records(
                session("b", startedAt = Instant.parse("2026-10-14T18:00:00Z")),
                set(0, loadKg = 130.0, repCount = 0, repCountOrigin = FieldOrigin.CONFIRMED, sessionId = "b"),
            ),
        )[squat]
        result.bestByDay.map { it.date to it.best?.set?.id } shouldBe listOf(
            LocalDate.of(2026, 10, 12) to "a-1",
            LocalDate.of(2026, 10, 14) to null,
        )
        val oneRepMax = result.oneRepMax.shouldNotBeNull()
        oneRepMax.from.set.id shouldBe "a-1"
        oneRepMax.kg.shouldNotBeNull() shouldBe (100 * (1 + 5 / 30.0) plusOrMinus 1e-9)
    }

    "los días son los de la zona del panel" {
        // 23:30 y 00:30 en Madrid, que en octubre va dos horas por delante: el mismo día en UTC, dos en Madrid
        val late = session("a", startedAt = Instant.parse("2026-10-14T21:30:00Z"))
        val early = session("b", startedAt = Instant.parse("2026-10-14T22:30:00Z"))
        val sessions = arrayOf(
            records(late, set(0, loadKg = 80.0, sessionId = "a")),
            records(early, set(0, loadKg = 90.0, repCount = 3, sessionId = "b")),
        )
        val inUtc = panel(*sessions)[squat]
        inUtc.bestByDay.map { it.date to it.best?.set?.id } shouldBe listOf(LocalDate.of(2026, 10, 14) to "b-0")
        val inMadrid = panel(*sessions, zone = ZoneId.of("Europe/Madrid"))[squat]
        inMadrid.bestByDay.map { it.date to it.best?.set?.id } shouldBe listOf(
            LocalDate.of(2026, 10, 14) to "a-0",
            LocalDate.of(2026, 10, 15) to "b-0",
        )
        inMadrid.tonnageBySession.map { it.date } shouldBe
            listOf(LocalDate.of(2026, 10, 14), LocalDate.of(2026, 10, 15))
    }

    "las dominadas, con el peso vigente de cada sesión; sin él, el día está y su mejor no" {
        val weights = listOf(
            weight("setenta", Instant.parse("2026-09-28T08:00:00Z"), kg = 70.0),
            weight("ochenta", Instant.parse("2026-10-14T08:00:00Z"), kg = 80.0),
        )
        // la primera solo tiene a tiempo el de 70; la última, el de 80; y la del medio, a ocho días de los dos, ninguno
        val result = panel(
            records(
                session("s1", startedAt = Instant.parse("2026-09-29T18:00:00Z")),
                pullUps("s1", repCount = 8),
            ),
            records(
                session("s3", startedAt = Instant.parse("2026-10-06T08:00:00Z")),
                pullUps("s3", repCount = 6),
            ),
            records(session("s2", startedAt = Instant.parse("2026-10-13T18:00:00Z")), pullUps("s2")),
            weights = weights,
        )[pullUp]
        result.bestByDay.map { it.best?.set?.id to it.best?.loadKg } shouldBe listOf(
            "s1-0" to 70.0,
            null to null,
            "s2-0" to 80.0,
        )
        result.tonnageBySession.map { it.tonnage } shouldBe listOf(
            Tonnage.Complete(kg = 560.0),
            Tonnage.Incomplete(missingSets = 1),
            Tonnage.Complete(kg = 400.0),
        )
        result.oneRepMax.shouldNotBeNull().from.set.id shouldBe "s2-0"
        // un peso apuntado antes del periodo vale igual para una sesión de su principio
        val atStart = session("p", startedAt = Instant.parse("2026-10-10T13:00:00Z"))
        val early = listOf(weight("antes", Instant.parse("2026-10-05T08:00:00Z"), kg = 75.0))
        panel(records(atStart, pullUps("p")), weights = early, weeks = 1)[pullUp]
            .bestByDay.single().best.shouldNotBeNull().loadKg shouldBe 75.0
    }

    "el periodo va de now menos las semanas a now, con los dos bordes dentro" {
        val from = Instant.parse("2026-10-10T12:00:00Z")
        val starts = mapOf(
            "borde" to from,
            "antes" to from.minusSeconds(1),
            "ahora" to now,
            "después" to now.plusSeconds(1),
        )
        val result = panel(
            *starts.map { (id, start) ->
                records(session(id, startedAt = start), set(0, sessionId = id))
            }.toTypedArray(),
            weeks = 1,
        )
        result.from shouldBe from
        result.until shouldBe now
        result[squat].tonnageBySession.map { it.sessionId } shouldBe listOf("borde", "ahora")
        result.definitiveSessions shouldBe 2
        shouldThrow<IllegalArgumentException> { panel(weeks = 0) }
    }

    "el 1RM sale de la mejor serie con la fórmula de su sesión; fuera de 1–12 reps o con otra fórmula, sin número" {
        val epley = panel(records(session("a"), set(0, loadKg = 100.0, sessionId = "a")))[squat].oneRepMax
        epley.shouldNotBeNull().formulaId shouldBe "epley_v1"
        epley.kg.shouldNotBeNull() shouldBe (116.66666666666667 plusOrMinus 1e-9)
        val fifteen = panel(records(session("b"), set(0, loadKg = 60.0, repCount = 15, sessionId = "b")))[squat]
        fifteen.oneRepMax.shouldNotBeNull().from.set.repCount shouldBe 15
        fifteen.oneRepMax.shouldNotBeNull().kg.shouldBeNull()
        val other = session("c", config = config().copy(oneRmFormulaId = "brzycki_v1"))
        val unknown = panel(records(other, set(0, loadKg = 100.0, sessionId = "c")))[squat].oneRepMax.shouldNotBeNull()
        unknown.formulaId shouldBe "brzycki_v1"
        unknown.kg.shouldBeNull()
        panel(records(session("d"), set(0, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED, sessionId = "d")))[squat]
            .oneRepMax.shouldBeNull()
    }

    "el descanso medio es el de las series del ejercicio, y la duración, la de las sesiones enteras en que salió" {
        val first =
            session("a", startedAt = Instant.parse("2026-10-12T18:00:00Z"), recordedDurationMicros = 40 * minute)
        val second = session(
            "b",
            startedAt = Instant.parse("2026-10-13T18:00:00Z"),
            recordedDurationMicros = 50 * minute,
        )
        val third = session("c", startedAt = Instant.parse("2026-10-14T18:00:00Z"), recordedDurationMicros = null)
        val result = panel(
            records(
                first,
                set(0, startMicros = 0, sessionId = "a"),
                set(1, startMicros = 120 * SECOND, sessionId = "a"),
                set(2, exercise = bench, startMicros = 270 * SECOND, sessionId = "a"),
                set(3, exercise = bench, startMicros = 400 * SECOND, sessionId = "a"),
            ),
            records(
                second,
                set(0, startMicros = 0, sessionId = "b"),
                set(1, startMicros = 150 * SECOND, sessionId = "b"),
            ),
            records(
                third,
                set(0, exercise = bench, startMicros = 0, sessionId = "c"),
                set(1, exercise = bench, startMicros = 100 * SECOND, sessionId = "c"),
            ),
        )
        // sentadilla: 90 s en una y 120 en otra; banca: 100 s en una y 70 en otra
        result[squat].meanRestMicros shouldBe 105 * SECOND
        result[squat].meanDurationMicros shouldBe 45 * minute
        result[bench].meanRestMicros shouldBe 85 * SECOND
        // la tercera no tiene duración medida: la media es la de la primera sola
        result[bench].meanDurationMicros shouldBe 40 * minute
    }

    "sin sesiones, todo vacío y las tres pestañas" {
        val empty = panel()
        empty.definitiveSessions shouldBe 0
        empty.exercises.map { it.exercise } shouldBe StrengthExercise.entries
        empty.exercises.forEach { it.bestByDay.shouldBeEmpty() }
    }
})
