package app.lectio.engine.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.StrengthFixtures.doubt
import app.lectio.engine.strength.StrengthFixtures.set
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * La cuenta del criterio 1 de la fase (capa C2a), fila a fila: qué afirmó el detector de cada serie de barra, cuáles
 * dio por seguras, cuáles revisó el usuario y cuáles no eran la que dio.
 */
class LoadAuditTest : StringSpec({
    // Las respuestas del usuario, cada una un minuto después de la anterior: la primera es la que cuenta.
    var minute = 0L

    fun byUser(
        setId: String,
        detected: String?,
        answer: String,
        outcome: DoubtOutcome = if (detected == answer) DoubtOutcome.CONFIRMED else DoubtOutcome.CORRECTED,
    ): StrengthDoubtRecord = doubt(
        id = "u-$setId-${minute++}",
        setId = setId,
        kind = DoubtKind.LOAD,
        detected = detected,
        answer = answer,
        outcome = outcome,
        raisedBy = DoubtRaisedBy.USER,
    ).copy(answeredAt = Instant.parse("2026-10-21T18:00:00Z").plusSeconds(60 * minute))

    fun byDetector(
        setId: String,
        outcome: DoubtOutcome,
        answer: String? = null,
    ): StrengthDoubtRecord = doubt(
        id = "d-$setId",
        setId = setId,
        kind = DoubtKind.LOAD,
        detected = "80",
        answer = answer,
        outcome = outcome,
    )

    fun audit(
        vararg sets: StrengthSetRecord,
        doubts: List<StrengthDoubtRecord> = emptyList(),
    ): LoadAuditResult = LoadAudit.of(sets.toList(), doubts)

    "una detectada sin revisar es segura y no dice nada más; revisada y bien, cuenta como bien" {
        val read = set(0, loadKg = 80.0)
        audit(read) shouldBe LoadAuditResult(safe = 1, reviewed = 0, wrong = 0, wrongSetIds = emptyList())
        val confirmed = read.copy(loadOrigin = LoadOrigin.CONFIRMED)
        val result = audit(confirmed, doubts = listOf(byUser(read.id, "80", "80")))
        result shouldBe LoadAuditResult(safe = 1, reviewed = 1, wrong = 0, wrongSetIds = emptyList())
        result.right shouldBe 1
        result.unreviewed shouldBe 0
    }

    "«Están bien» y después «Corregir» en la misma fila cuenta como mal: la carga final no es la que dio" {
        val corrected = set(0, loadKg = 90.0, loadOrigin = LoadOrigin.CORRECTED)
        val doubts = listOf(byUser(corrected.id, "80", "80"), byUser(corrected.id, "80", "90"))
        audit(corrected, doubts = doubts) shouldBe
            LoadAuditResult(safe = 1, reviewed = 1, wrong = 1, wrongSetIds = listOf(corrected.id))
    }

    "una arrastrada sin carga no afirma nada y no es segura; «Poner la carga» en ella no cuenta como mal" {
        val waiting = set(1, loadKg = null, loadOrigin = LoadOrigin.CARRIED)
        audit(waiting) shouldBe LoadAuditResult(safe = 0, reviewed = 0, wrong = 0, wrongSetIds = emptyList())
        val put = waiting.copy(loadKg = 70.0, loadOrigin = LoadOrigin.CORRECTED)
        audit(put, doubts = listOf(byUser(put.id, null, "70"))).safe shouldBe 0
    }

    "una duda de la carga del detector la saca de las seguras, salvo si quedó sin sentido (MOOT)" {
        val asked = set(0, loadKg = 80.0, loadOrigin = LoadOrigin.CONFIRMED)
        audit(asked, doubts = listOf(byDetector(asked.id, DoubtOutcome.CONFIRMED, "80"))).safe shouldBe 0
        val read = asked.copy(loadOrigin = LoadOrigin.DETECTED)
        audit(read, doubts = listOf(byDetector(read.id, DoubtOutcome.PENDING))).safe shouldBe 0
        audit(read, doubts = listOf(byDetector(read.id, DoubtOutcome.MOOT))).safe shouldBe 1
    }

    "contestar «sin medir» al revisarla no la revisa: quien lo dice no sabe la carga" {
        val unknown = set(0, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED).copy(detectedLoadKg = 80.0)
        val doubts = listOf(byUser(unknown.id, "80", StrengthDoubtValues.UNMEASURED))
        audit(unknown, doubts = doubts) shouldBe
            LoadAuditResult(safe = 1, reviewed = 0, wrong = 0, wrongSetIds = emptyList())
    }

    "la corrección de la raíz que llega a una arrastrada ya confirmada cuenta en la raíz, no en la arrastrada" {
        // La 1 llevaba 80 de la 0 y el usuario la confirmó; después corrigió la 0 a 90, y la 1 tomó los 90. El detector
        // leyó mal la 0, que era segura, y eso es un error; de la 1 dijo «los discos de la 0», y era verdad.
        val root = set(0, loadKg = 90.0, loadOrigin = LoadOrigin.CORRECTED)
        val carried = set(1, loadKg = 90.0, loadOrigin = LoadOrigin.CARRIED)
        val doubts = listOf(byUser(carried.id, "80", "80"), byUser(root.id, "80", "90"))
        audit(root, carried, doubts = doubts) shouldBe
            LoadAuditResult(safe = 2, reviewed = 2, wrong = 1, wrongSetIds = listOf(root.id))
    }

    "una arrastrada de una raíz contestada por el usuario cuenta igual en los dos órdenes de los toques" {
        // La 0 era dudosa y el usuario dijo 80 en su descanso, y no lo era: eran 70. La 1 arrastró esos 80 sin duda.
        // Al terminar, «Están bien» y «Corregir» la 0 a 70, en un orden o en el otro: lo mismo hecho, la misma cuenta.
        val root = set(0, loadKg = 70.0, loadOrigin = LoadOrigin.CORRECTED)
        val carried = set(1, loadKg = 70.0, loadOrigin = LoadOrigin.CARRIED)
        val asked = byDetector(root.id, DoubtOutcome.CONFIRMED, "80")
        val confirmFirst = listOf(asked, byUser(carried.id, "80", "80"), byUser(root.id, "80", "70"))
        val correctFirst = listOf(asked, byUser(root.id, "80", "70"), byUser(carried.id, "70", "70"))
        val expected = LoadAuditResult(safe = 1, reviewed = 1, wrong = 0, wrongSetIds = emptyList())
        withClue("«Están bien» y después «Corregir»: los 80 eran del usuario, no una lectura del detector") {
            audit(root, carried, doubts = confirmFirst) shouldBe expected
        }
        withClue("«Corregir» y después «Están bien»") { audit(root, carried, doubts = correctFirst) shouldBe expected }
    }

    "solo las de barra: unas dominadas y lo que no era una serie no cuentan; y una duda sin serie, por su inicio" {
        val pullUps = set(0, exercise = StrengthExercise.PULL_UP, loadKg = null, loadOrigin = LoadOrigin.BODY_WEIGHT)
        val notASet = set(1, exercise = null, exerciseOrigin = FieldOrigin.CORRECTED, loadKg = 80.0)
        val read = set(2, loadKg = 80.0)
        audit(pullUps, notASet, read).safe shouldBe 1
        // Una duda que perdió su serie (setId null) se casa con ella por su inicio, como en la pasada (G714).
        val orphan = byDetector(read.id, DoubtOutcome.PENDING).copy(setId = null, setStartMicros = read.startMicros)
        audit(read, doubts = listOf(orphan)).safe shouldBe 0
    }
})
