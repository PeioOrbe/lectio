package app.lectio.engine.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.config
import app.lectio.engine.strength.StrengthFixtures.disc
import app.lectio.engine.strength.StrengthFixtures.doubt
import app.lectio.engine.strength.StrengthFixtures.repRecord
import app.lectio.engine.strength.StrengthFixtures.scaledConfig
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
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import java.time.Duration
import kotlin.random.Random

/**
 * El registro de una sesión, fila a fila (G823): los grupos por ejercicio seguido, el descanso que sigue a cada serie,
 * el tempo de cada rep, lo que se resume de sus reps, cómo se contestó cada duda y la carga con lo que dicen sus
 * discos.
 */
class SessionLogTest : StringSpec({
    val squat = StrengthExercise.SQUAT
    val bench = StrengthExercise.BENCH_PRESS
    val pullUp = StrengthExercise.PULL_UP
    val owner = session()

    // la misma sesión con el diámetro del disco de 20 kg medido: con él, y solo con él, la velocidad tiene escala
    val scaled = session(config = scaledConfig())

    fun log(
        sets: List<StrengthSetRecord>,
        reps: List<StrengthRepRecord> = emptyList(),
        doubts: List<StrengthDoubtRecord> = emptyList(),
        weights: List<BodyWeightRecord> = emptyList(),
        session: StrengthSessionRecord = owner,
    ) = SessionLog.of(SessionRecords(session, sets, reps), doubts, weights)

    fun notASet(
        orderIndex: Int,
        startMicros: Long,
    ) = set(orderIndex, exercise = null, exerciseOrigin = FieldOrigin.CORRECTED, startMicros = startMicros)

    fun SessionLog.row(id: String): LoggedSet = groups.flatMap { it.sets }.single { it.set.id == id }

    "en su orden y por ejercicio seguido; una que no lo era no parte su grupo, y el descanso salta por encima de ella" {
        val sets = listOf(
            set(0, startMicros = 0),
            set(1, startMicros = 120 * SECOND),
            notASet(2, startMicros = 200 * SECOND),
            set(3, startMicros = 300 * SECOND),
            set(4, exercise = bench, startMicros = 450 * SECOND),
            set(5, exercise = bench, startMicros = 600 * SECOND),
            set(6, exercise = null, exerciseOrigin = FieldOrigin.UNCONFIRMED, startMicros = 700 * SECOND),
            set(7, exercise = pullUp, loadKg = null, loadOrigin = LoadOrigin.BODY_WEIGHT, startMicros = 800 * SECOND),
        )
        val result = log(sets.shuffled(Random(7)))
        result.groups.map { group -> group.exercise to group.sets.map { it.set.orderIndex } } shouldBe listOf(
            squat to listOf(0, 1, 2, 3),
            bench to listOf(4, 5),
            null to listOf(6),
            pullUp to listOf(7),
        )
        // cada serie dura 30 s: del final de una al inicio de la siguiente que sí lo era
        result.groups.flatMap { it.sets }.map { it.restAfterMicros } shouldBe listOf(
            90 * SECOND,
            150 * SECOND,
            null,
            120 * SECOND,
            120 * SECOND,
            70 * SECOND,
            70 * SECOND,
            null,
        )
        result.groups.flatMap { it.sets }.map { it.notASet } shouldBe
            listOf(false, false, true, false, false, false, false, false)
        result.groups.flatMap { it.sets }.map { it.counts } shouldBe
            listOf(true, true, false, true, true, true, false, true)
    }

    "una que no lo era delante de todas va en el grupo de la primera; sin ninguna de verdad, un grupo sin ejercicio" {
        log(listOf(notASet(0, 0), set(1, startMicros = 60 * SECOND))).groups.map { group ->
            group.exercise to group.sets.map { it.set.orderIndex }
        } shouldBe listOf(squat to listOf(0, 1))
        log(listOf(notASet(0, 0), notASet(1, 60 * SECOND))).groups.map { group ->
            group.exercise to group.sets.map { it.set.orderIndex }
        } shouldBe listOf(null to listOf(0, 1))
        log(emptyList()).groups.shouldBeEmpty()
    }

    "las series tienen que empezar en el orden de su orderIndex, y dos que se solapan no son dos series" {
        shouldThrow<IllegalArgumentException> {
            log(listOf(set(0, startMicros = 100 * SECOND), set(1, startMicros = 0)))
        }
        shouldThrow<IllegalArgumentException> {
            log(listOf(set(0, startMicros = 0), set(1, startMicros = 10 * SECOND)))
        }
    }

    "el tempo: en banca y sentadilla se baja hasta el giro; en dominadas, al revés; sin ejercicio seguro, ninguno" {
        val sets = listOf(
            set(0, repCount = 2, startMicros = 0),
            set(
                1,
                exercise = pullUp,
                repCount = 1,
                loadKg = null,
                loadOrigin = LoadOrigin.BODY_WEIGHT,
                startMicros = 100 * SECOND,
            ),
            set(2, repCount = 1, exerciseOrigin = FieldOrigin.UNCONFIRMED, startMicros = 200 * SECOND),
            set(3, exercise = null, repCount = 1, startMicros = 300 * SECOND),
        )
        val reps = listOf(
            repRecord(null, null, setId = "s1-0", startMicros = 0, turnMicros = 1_800_000, endMicros = 2_700_000),
            repRecord(
                null,
                null,
                setId = "s1-0",
                repIndex = 1,
                startMicros = 3 * SECOND,
                turnMicros = 4_900_000,
                endMicros = 6 * SECOND,
            ),
            repRecord(
                null,
                null,
                setId = "s1-1",
                startMicros = 100 * SECOND,
                turnMicros = 101 * SECOND,
                endMicros = 102_500_000,
            ),
            repRecord(null, null, setId = "s1-2", startMicros = 200 * SECOND),
            repRecord(null, null, setId = "s1-3", startMicros = 300 * SECOND),
        )
        val result = log(sets, reps.reversed())
        result.row("s1-0").reps.map { it.tempo } shouldBe listOf(Tempo(1_800_000, 900_000), Tempo(1_900_000, 1_100_000))
        result.row("s1-0").meanTempo shouldBe Tempo(1_850_000, 1_000_000)
        result.row("s1-1").reps.single().tempo shouldBe Tempo(descentMicros = 1_500_000, ascentMicros = SECOND)
        result.row("s1-2").reps.single().tempo.shouldBeNull()
        result.row("s1-2").meanTempo.shouldBeNull()
        result.row("s1-3").reps.single().tempo.shouldBeNull()
    }

    "lo que se resume de las reps, solo si son la serie: ni con una sin medir, ni de más o de menos, ni sin confirmar" {
        fun reps(
            setId: String,
            secondVelocity: Double? = 50.0,
        ) = listOf(
            repRecord(true, true, setId = setId, velocityCmPerS = 40.0),
            repRecord(
                true,
                false,
                setId = setId,
                repIndex = 1,
                startMicros = 3 * SECOND,
                velocityCmPerS = secondVelocity,
            ),
        )
        val sets = listOf(
            set(0, repCount = 2, startMicros = 0),
            set(1, repCount = 2, startMicros = 100 * SECOND),
            set(2, repCount = 3, repCountOrigin = FieldOrigin.CORRECTED, startMicros = 200 * SECOND),
            set(3, repCount = 2, repCountOrigin = FieldOrigin.UNCONFIRMED, startMicros = 300 * SECOND),
            notASet(4, 400 * SECOND).copy(repCount = 2),
        )
        val result = log(
            sets,
            reps("s1-0") + reps("s1-1", secondVelocity = null) + reps("s1-2") + reps("s1-3") + reps("s1-4"),
            session = scaled,
        )
        result.row("s1-0").meanVelocityCmPerS.shouldNotBeNull() shouldBe (45.0 plusOrMinus 1e-9)
        result.row("s1-0").fullRangeCount shouldBe 1
        result.row("s1-0").meanTempo.shouldNotBeNull()
        result.row("s1-1").meanVelocityCmPerS.shouldBeNull()
        result.row("s1-1").fullRangeCount shouldBe 1
        listOf("s1-2", "s1-3", "s1-4").forEach { id ->
            withClue(id) {
                result.row(id).meanVelocityCmPerS.shouldBeNull()
                result.row(id).fullRangeCount.shouldBeNull()
                result.row(id).meanTempo.shouldBeNull()
            }
        }
    }

    "la velocidad en cm/s, solo si la sesión congeló el diámetro del disco de 20 kg: sin él no hay escala" {
        // La escala de la velocidad es el diámetro del disco de 20 kg (encargo §3), y el inventario de fábrica no tiene
        // ninguno: una cifra que llegue con él no está en cm/s, aunque el PC la mande con ese nombre.
        val sets = listOf(set(0, repCount = 2, startMicros = 0))
        val reps = listOf(
            repRecord(true, true, setId = "s1-0", velocityCmPerS = 40.0),
            repRecord(true, true, setId = "s1-0", repIndex = 1, startMicros = 3 * SECOND, velocityCmPerS = 50.0),
        )

        fun velocityWith(discs: List<DiscSpec>) =
            log(sets, reps, session = session(config = config().copy(discs = discs))).row("s1-0").meanVelocityCmPerS

        log(sets, reps, session = scaled).row("s1-0").meanVelocityCmPerS.shouldNotBeNull() shouldBe
            (45.0 plusOrMinus 1e-9)
        withClue("el inventario de fábrica: ningún diámetro") {
            log(sets, reps).row("s1-0").meanVelocityCmPerS.shouldBeNull()
        }
        withClue("con el diámetro de los otros discos y no el del de 20 kg") {
            velocityWith(
                listOf(
                    disc(20.0, 2),
                    disc(15.0, 2).copy(diameterMm = 400),
                    disc(10.0, 2).copy(diameterMm = 340),
                ),
            ).shouldBeNull()
        }
        withClue("sin ningún disco de 20 kg en el inventario") {
            velocityWith(listOf(disc(15.0, 2).copy(diameterMm = 400))).shouldBeNull()
        }
        withClue("y lo demás de sus reps no depende de la escala") {
            log(sets, reps).row("s1-0").meanTempo.shouldNotBeNull()
            log(sets, reps).row("s1-0").fullRangeCount shouldBe 2
        }
    }

    "cada rep lleva su velocidad y su recorrido solo con la escala; la serie, la media del recorrido y sus marcas" {
        // La C2, segunda entrega: de frente, abajo se mide solo en las dominadas, así que una sentadilla no dice nunca
        // «N completas», y sí cuántas llegaron arriba; una rep sin una marca deja esa cuenta sin decir.
        val sets = listOf(
            set(0, repCount = 3, startMicros = 0),
            set(
                1,
                exercise = pullUp,
                repCount = 2,
                loadKg = null,
                loadOrigin = LoadOrigin.BODY_WEIGHT,
                startMicros = 100 * SECOND,
            ),
        )
        val squats = listOf(
            repRecord(null, true, setId = "s1-0", velocityCmPerS = 40.0, rangeCm = 50.0),
            repRecord(
                null,
                true,
                setId = "s1-0",
                repIndex = 1,
                startMicros = 3 * SECOND,
                velocityCmPerS = 42.0,
                rangeCm = 52.0,
            ),
            repRecord(
                null,
                false,
                setId = "s1-0",
                repIndex = 2,
                startMicros = 6 * SECOND,
                velocityCmPerS = 38.0,
                rangeCm = 48.0,
            ),
        )
        val pullUps = listOf(
            repRecord(true, true, setId = "s1-1", startMicros = 100 * SECOND),
            repRecord(true, null, setId = "s1-1", repIndex = 1, startMicros = 103 * SECOND),
        )
        val squat = log(sets, squats + pullUps, session = scaled).row("s1-0")
        squat.reps.map { it.velocityCmPerS } shouldBe listOf(40.0, 42.0, 38.0)
        squat.reps.map { it.rangeOfMotionCm } shouldBe listOf(50.0, 52.0, 48.0)
        squat.meanRangeOfMotionCm.shouldNotBeNull() shouldBe (50.0 plusOrMinus 1e-9)
        squat.topReachedCount shouldBe 2
        squat.bottomReachedCount.shouldBeNull()
        squat.fullRangeCount.shouldBeNull()
        val pull = log(sets, squats + pullUps, session = scaled).row("s1-1")
        pull.bottomReachedCount shouldBe 2
        pull.topReachedCount.shouldBeNull()
        pull.fullRangeCount.shouldBeNull()
        pull.meanRangeOfMotionCm.shouldBeNull()
        pull.reps.map { it.rangeOfMotionCm } shouldBe listOf(null, null)
        withClue("sin la escala congelada, ninguna rep dice centímetros, y las marcas siguen") {
            val unscaled = log(sets, squats + pullUps).row("s1-0")
            unscaled.reps.forEach { rep ->
                rep.velocityCmPerS.shouldBeNull()
                rep.rangeOfMotionCm.shouldBeNull()
            }
            unscaled.meanRangeOfMotionCm.shouldBeNull()
            unscaled.topReachedCount shouldBe 2
        }
        withClue("con una rep sin recorrido, la serie no da media; las demás reps sí dicen el suyo") {
            val holed = squats.map { if (it.repIndex == 1) it.copy(rangeOfMotionCm = null) else it }
            val partial = log(sets, holed + pullUps, session = scaled).row("s1-0")
            partial.meanRangeOfMotionCm.shouldBeNull()
            partial.reps.map { it.rangeOfMotionCm } shouldBe listOf(50.0, null, 48.0)
        }
        withClue("corregida de 3 a 4, las reps no son la serie: nada por serie, y cada rep sigue diciendo lo suyo") {
            val corrected = sets[0].copy(repCount = 4, repCountOrigin = FieldOrigin.CORRECTED)
            val row = log(listOf(corrected), squats, session = scaled).row("s1-0")
            row.topReachedCount.shouldBeNull()
            row.bottomReachedCount.shouldBeNull()
            row.meanRangeOfMotionCm.shouldBeNull()
            row.reps.map { it.rangeOfMotionCm } shouldBe listOf(50.0, 52.0, 48.0)
        }
    }

    "cómo se contestó cada duda, ya leída; las de una serie que no está, aparte; las de otra sesión, fuera" {
        val sets = listOf(set(0, startMicros = 0), set(1, startMicros = 100 * SECOND))
        val corrected =
            doubt("d1", "s1-0", DoubtKind.REPS, detected = "6", answer = "5", outcome = DoubtOutcome.CORRECTED)
        val unknown = doubt(
            "d2",
            "s1-0",
            DoubtKind.LOAD,
            detected = "62.5",
            answer = "UNMEASURED",
            outcome = DoubtOutcome.CORRECTED,
            moment = DoubtMoment.END,
        )
        val notOne = doubt(
            "d3",
            "s1-1",
            DoubtKind.EXERCISE,
            detected = "SQUAT",
            answer = "NONE",
            outcome = DoubtOutcome.CORRECTED,
        )
        val byUser = doubt(
            "d4",
            "s1-1",
            DoubtKind.EXERCISE,
            detected = "SQUAT",
            answer = "BENCH_PRESS",
            outcome = DoubtOutcome.CORRECTED,
            raisedBy = DoubtRaisedBy.USER,
        )
        val pending =
            doubt("d5", "s1-1", DoubtKind.REPS, detected = "05", answer = null, outcome = DoubtOutcome.PENDING)
        val lost = doubt("d6", "s1-9", DoubtKind.REPS, detected = "5", answer = "5", outcome = DoubtOutcome.CONFIRMED)
        val loose = doubt("d7", null, DoubtKind.LOAD, detected = null, answer = "100", outcome = DoubtOutcome.CORRECTED)
        val result = log(sets, doubts = listOf(corrected, unknown, notOne, byUser, pending, lost, loose))
        result.row("s1-0").answers shouldBe listOf(
            LoggedAnswer(corrected, DoubtValue.Reps(6), DoubtValue.Reps(5)),
            LoggedAnswer(unknown, DoubtValue.Load(62.5), DoubtValue.LoadUnmeasured),
        )
        result.row("s1-1").answers shouldBe listOf(
            LoggedAnswer(notOne, DoubtValue.Exercise(squat), DoubtValue.NotASet),
            LoggedAnswer(byUser, DoubtValue.Exercise(squat), DoubtValue.Exercise(bench)),
            // «05» no es la forma canónica de 5: no se lee como si lo fuera
            LoggedAnswer(pending, null, null),
        )
        result.otherAnswers shouldBe listOf(
            LoggedAnswer(lost, DoubtValue.Reps(5), DoubtValue.Reps(5)),
            LoggedAnswer(loose, null, DoubtValue.Load(100.0)),
        )
        val elsewhere = doubt("d8", "s1-0", DoubtKind.REPS, "5", "5", DoubtOutcome.CONFIRMED, sessionId = "otra")
        shouldThrow<IllegalArgumentException> { log(sets, doubts = listOf(elsewhere)) }
    }

    "la carga con su número y su origen; la del peso corporal con su fecha o «sin introducir»; sin medir, sus discos" {
        val pullUps = set(
            1,
            exercise = pullUp,
            loadKg = null,
            loadOrigin = LoadOrigin.BODY_WEIGHT,
            startMicros = 100 * SECOND,
        )
        val sets = listOf(set(0, loadKg = 80.0, loadOrigin = LoadOrigin.CORRECTED, startMicros = 0), pullUps)
        val entry = weight("hace dos días", owner.startedAt.minus(Duration.ofDays(2)), kg = 72.5)
        val withWeight = log(sets, weights = listOf(entry))
        withWeight.row("s1-0").load shouldBe LoggedLoad.Known(kg = 80.0, origin = LoadOrigin.CORRECTED)
        withWeight.row("s1-1").load shouldBe LoggedLoad.BodyWeight(entry)
        withWeight.bodyWeight shouldBe entry
        val stale = weight("hace nueve días", owner.startedAt.minus(Duration.ofDays(9)))
        val withoutWeight = log(sets, weights = listOf(stale))
        withoutWeight.row("s1-1").load shouldBe LoggedLoad.NoBodyWeight
        withoutWeight.bodyWeight.shouldBeNull()

        val notes = mapOf(
            null to DiscsNote.NoReading,
            "20|?" to DiscsNote.OneSideUnread(listOf(20.0)),
            "?|20+10" to DiscsNote.OneSideUnread(listOf(20.0, 10.0)),
            "?|?" to DiscsNote.NoSideRead,
            "20|10" to DiscsNote.SidesDiffer(listOf(20.0), listOf(10.0)),
            "20+10|20+10" to DiscsNote.SidesMatch(listOf(20.0, 10.0)),
            // por las sumas y no por las listas: los dos lados suman 25 (capa C2a)
            "20+5|15+10" to DiscsNote.SidesMatch(listOf(20.0, 5.0)),
            "|" to DiscsNote.SidesMatch(emptyList()),
            "20|20|20" to DiscsNote.Unreadable,
        )
        notes.forEach { (discsRead, note) ->
            withClue(discsRead) {
                val unmeasured = set(0, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED, discsRead = discsRead)
                log(listOf(unmeasured)).row("s1-0").load shouldBe LoggedLoad.Unmeasured(note)
            }
        }
        // una que dice estar leída y no está apuntada tampoco se sabe
        val unwritten = set(0, loadKg = null, loadOrigin = LoadOrigin.DETECTED, discsRead = "20|20")
        log(listOf(unwritten)).row("s1-0").load shouldBe LoggedLoad.Unmeasured(DiscsNote.SidesMatch(listOf(20.0)))
    }

    "una arrastrada dice de qué serie, con su carga o «por confirmar» según la duda de su raíz (capa C2a)" {
        // La 0 es la raíz, la 1 unas dominadas que no cortan el tramo, y la 2 y la 3 llevan los discos de la 0.
        val root = set(0, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED, startMicros = 0)
        val pullUps =
            set(1, exercise = pullUp, loadKg = null, loadOrigin = LoadOrigin.BODY_WEIGHT, startMicros = 100 * SECOND)
        fun carried(
            index: Int,
            kg: Double?,
        ) = set(index, loadKg = kg, loadOrigin = LoadOrigin.CARRIED, startMicros = index * 100 * SECOND)
        val sets = listOf(root, pullUps, carried(2, null), carried(3, null))
        val pending = doubt("raiz", root.id, DoubtKind.LOAD, detected = "80", answer = null, DoubtOutcome.PENDING)

        val waiting = log(sets, doubts = listOf(pending))
        waiting.row("s1-2").load shouldBe LoggedLoad.Carried(kg = null, fromSetNumber = 1, rootPending = true)
        withClue("la siguiente dice la serie de barra de antes, que es otra arrastrada") {
            waiting.row("s1-3").load shouldBe LoggedLoad.Carried(kg = null, fromSetNumber = 3, rootPending = true)
        }
        val unanswered = pending.copy(outcome = DoubtOutcome.UNANSWERED)
        withClue("sin ninguna pendiente, «sin medir»") {
            log(sets, doubts = listOf(unanswered)).row("s1-2").load shouldBe
                LoggedLoad.Carried(kg = null, fromSetNumber = 1, rootPending = false)
        }
        val answered = listOf(root.copy(loadKg = 80.0, loadOrigin = LoadOrigin.CONFIRMED), pullUps, carried(2, 80.0))
        log(answered).row("s1-2").load shouldBe LoggedLoad.Carried(kg = 80.0, fromSetNumber = 1, rootPending = false)
    }

    "el registro lleva la cuenta de las cargas seguras de su sesión (capa C2a)" {
        val read = set(0, loadKg = 90.0, loadOrigin = LoadOrigin.CORRECTED, startMicros = 0)
        val doubts = listOf(
            doubt("u1", read.id, DoubtKind.LOAD, "80", "90", DoubtOutcome.CORRECTED, raisedBy = DoubtRaisedBy.USER),
        )
        log(listOf(read), doubts = doubts).loadAudit shouldBe
            LoadAuditResult(safe = 1, reviewed = 1, wrong = 1, wrongSetIds = listOf(read.id))
        log(listOf(set(0, loadKg = 80.0))).loadAudit shouldBe LoadAudit.of(listOf(set(0, loadKg = 80.0)), emptyList())
    }

    "una sesión con lo de otra no se construye" {
        shouldThrow<IllegalArgumentException> { SessionRecords(owner, listOf(set(0, sessionId = "otra")), emptyList()) }
        shouldThrow<IllegalArgumentException> {
            SessionRecords(owner, listOf(set(0)), listOf(repRecord(true, true, setId = "s1-9")))
        }
    }

    "aplanar los grupos da todas las series en su orden, y en cada grupo las que lo eran son de su ejercicio" {
        val sessions = arbitrary { rs ->
            var cursor = 0L
            List(rs.random.nextInt(0, 12)) { index ->
                val start = cursor + rs.random.nextLong(0, 200 * SECOND)
                cursor = start + rs.random.nextLong(0, 40 * SECOND)
                val dismissed = rs.random.nextInt(5) == 0
                set(
                    orderIndex = index,
                    exercise = if (dismissed) null else (StrengthExercise.entries + listOf(null)).random(rs.random),
                    exerciseOrigin = if (dismissed) FieldOrigin.CORRECTED else FieldOrigin.entries.random(rs.random),
                    startMicros = start,
                    endMicros = cursor,
                )
            }.shuffled(rs.random)
        }
        checkAll(sessions) { sets ->
            val result = log(sets)
            result.groups.flatMap { group -> group.sets.map { it.set } } shouldBe sets.sortedBy { it.orderIndex }
            result.groups.forEach { group ->
                group.sets.filterNot { it.notASet }.forEach { it.set.exercise shouldBe group.exercise }
            }
            result.groups.zipWithNext().forEach { (one, next) -> (one.exercise == next.exercise) shouldBe false }
        }
    }
})
