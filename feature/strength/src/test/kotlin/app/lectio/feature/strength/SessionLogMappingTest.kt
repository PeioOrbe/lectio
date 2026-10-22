package app.lectio.feature.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.SessionLog
import app.lectio.engine.strength.SessionRecords
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * La velocidad en cm/s del registro solo con escala (L2-5, que decide el motor): la sesión tiene que haber congelado el
 * disco de 20 kg con su diámetro. Las capturas de la maqueta la enseñan porque sus fixtures lo congelan
 * ([MEASURED_CONFIG]); con el inventario de fábrica, sin ningún diámetro, ninguna serie dice cm/s.
 *
 * Y «Las cargas de hoy» (capa C2a, [LoadReviews]), en lo que una captura no ve: una arrastrada confirmada por el
 * usuario sigue arrastrada, y lo dice solo mientras lleve la carga que confirmó; y «Están bien» no confirma las que
 * tienen la pregunta pendiente ni las que ya confirmó.
 */
class SessionLogMappingTest : StringSpec({

    "con el diámetro del disco de 20 kg congelado, la velocidad sale; sin él, en ninguna serie" {
        val measured = logView(mockupLog()).groups.flatMap { it.sets }.map { it.velocityCmPerS }
        withClue("la maqueta, con sus discos medidos: hay series con velocidad") {
            measured.filterNotNull().shouldNotBeEmpty()
        }

        val unscaled = logView(mockupLog(session = logSession().copy(config = CONFIG)))
        val lines = unscaled.groups.flatMap { it.sets }
        withClue("la misma sesión con el inventario de fábrica: «diámetro sin medir», y ningún cm/s") {
            lines.forEach { it.velocityCmPerS.shouldBeNull() }
            lines.map { it.number } shouldContain 1
        }
    }

    "cada serie lleva sus reps, con lo medido de cada una y «sin medir» en lo demás (la C2, segunda entrega)" {
        val lines = logView(mockupLog()).groups.flatMap { it.sets }
        val squat = lines[1]
        withClue("la segunda de sentadilla: cinco reps medidas, la última sin llegar arriba y abajo sin medir") {
            squat.reps.map { it.number } shouldBe (1..5).toList()
            squat.reps.map { it.velocityCmPerS } shouldBe List(5) { 41.2 }
            squat.reps.map { it.rangeOfMotionCm } shouldBe List(5) { 52.0 }
            squat.reps.map { it.topReached } shouldBe listOf(true, true, true, true, false)
            squat.reps.map { it.bottomReached } shouldBe List(5) { null }
            squat.topReachedCount shouldBe 4
            squat.bottomReachedCount.shouldBeNull()
            squat.fullRange.shouldBeNull()
            squat.rangeOfMotionCm shouldBe 52.0
        }
        val pullUps = lines[6]
        withClue("las dominadas: las dos marcas medidas, sin centímetros") {
            pullUps.fullRange shouldBe 6
            pullUps.topReachedCount shouldBe 6
            pullUps.bottomReachedCount shouldBe 8
            pullUps.reps.forEach {
                it.velocityCmPerS.shouldBeNull()
                it.rangeOfMotionCm.shouldBeNull()
            }
        }
        withClue("sin la escala congelada, ninguna rep dice centímetros, y las marcas siguen") {
            val unscaled = logView(mockupLog(session = logSession().copy(config = CONFIG))).groups.flatMap {
                it.sets
            }[1]
            unscaled.reps.forEach { it.rangeOfMotionCm.shouldBeNull() }
            unscaled.rangeOfMotionCm.shouldBeNull()
            unscaled.topReachedCount shouldBe 4
        }
    }

    "las cargas de hoy: la arrastrada confirmada lo dice mientras lleve esa carga; «Están bien», solo las que faltan" {
        val root = bar("raiz", 0, 80.0, LoadOrigin.CONFIRMED)
        val carried = bar("arrastrada", 1, 80.0, LoadOrigin.CARRIED)
        val read = bar("leida", 2, 100.0, LoadOrigin.DETECTED)
        val doubtful = bar("dudosa", 3, null, LoadOrigin.UNMEASURED)

        val now = review(root, carried, read, doubtful)
        now.rows.map { it.confirmedByYou } shouldContainExactly listOf(true, true, false, false)
        withClue("la de la pregunta pendiente está por confirmar, y lo que vio el PC no se enseña como su carga") {
            now.rows.last().load shouldBe LoadView.ToConfirm(seenKg = null)
        }
        now.confirmable shouldContainExactly listOf(read.id)

        withClue("con la raíz corregida a 90, la arrastrada lleva 90: confirmó 80, y vuelve a poder confirmarse") {
            val corrected = review(
                root.copy(loadKg = 90.0, loadOrigin = LoadOrigin.CORRECTED),
                carried.copy(loadKg = 90.0),
                read,
                doubtful,
            )
            corrected.rows[1].confirmedByYou shouldBe false
            corrected.confirmable shouldContainExactly listOf(carried.id, read.id)
        }
    }
})

/** Una serie de barra de la sesión del registro, la [index], con su carga: cada una en su tramo del vídeo. */
private fun bar(
    id: String,
    index: Int,
    kg: Double?,
    origin: LoadOrigin,
): StrengthSetRecord = setRecord(id = id, orderIndex = index, loadKg = kg, loadOrigin = origin).copy(
    sessionId = REVIEW_SESSION.id,
    startMicros = (BAR_SPACING_SECONDS * index + 1) * SECOND,
    endMicros = (BAR_SPACING_SECONDS * index + BAR_SECONDS) * SECOND,
)

/**
 * «Las cargas de hoy» de [sets], con dos dudas: la carga de la arrastrada, confirmada por el usuario en 80 kg, y la de
 * la dudosa, pendiente.
 */
private fun review(vararg sets: StrengthSetRecord): LoadReview {
    val confirmation = doubtRecord(DoubtKind.LOAD, detected = "80", id = "confirmada", setId = "arrastrada").copy(
        sessionId = REVIEW_SESSION.id,
        raisedBy = DoubtRaisedBy.USER,
        answer = "80",
        outcome = DoubtOutcome.CONFIRMED,
    )
    val pending = doubtRecord(DoubtKind.LOAD, detected = "90", id = "pendiente", setId = "dudosa")
        .copy(sessionId = REVIEW_SESSION.id)
    val records = SessionRecords(REVIEW_SESSION, sets.toList(), emptyList())
    return LoadReviews.of(SessionLog.of(records, listOf(confirmation, pending), emptyList()))
}

private val REVIEW_SESSION = logSession()
private const val BAR_SPACING_SECONDS = 20L
private const val BAR_SECONDS = 13L
