package app.lectio.core.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.numericDouble
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.Instant
import kotlinx.serialization.json.Json

/**
 * Los tipos de la fuerza que no son solo datos: la forma canónica de los valores de una duda (G772), que es lo que
 * deja comparar lo detectado con lo respondido con un `==`; la de los discos leídos, que vuelve letra a letra; y que
 * un registro viaja entero por el volcado.
 */
class StrengthRecordsTest : StringSpec({
    // Un lado de la barra: ilegible, sin discos o con hasta cinco, de pesos de verdad —múltiplos de 0,25 kg— o de
    // cualquier número positivo, también los extremos de un Double, para probar la forma y no solo los discos.
    val discWeights = Arb.choice(Arb.int(1..200).map { it / 4.0 }, Arb.numericDouble(min = Double.MIN_VALUE))
    val sides = Arb.list(discWeights, 0..5).orNull(nullProbability = 0.2)

    "las reps se escriben en decimal y se leen igual, y una forma ajena no se lee" {
        checkAll(Arb.int(0..1_000)) { reps ->
            val text = StrengthDoubtValues.encodeReps(reps)
            StrengthDoubtValues.decodeReps(text) shouldBe reps
            StrengthDoubtValues.isCanonical(DoubtKind.REPS, text) shouldBe true
        }
        listOf("", "-1", "05", "5.0", " 5", "cinco").forEach { text ->
            withClue("«$text» no es una forma canónica de reps") {
                StrengthDoubtValues.isCanonical(DoubtKind.REPS, text) shouldBe false
            }
        }
        shouldThrow<IllegalArgumentException> { StrengthDoubtValues.encodeReps(-1) }
    }

    "la carga va sin ceros sobrantes, y la misma carga da siempre el mismo texto" {
        StrengthDoubtValues.encodeLoad(100.0) shouldBe "100"
        StrengthDoubtValues.encodeLoad(62.5) shouldBe "62.5"
        StrengthDoubtValues.encodeLoad(20.0) shouldBe "20"
        StrengthDoubtValues.encodeLoad(0.0) shouldBe "0"
        checkAll(Arb.int(0..2_400)) { quarters ->
            val kg = quarters / 4.0
            val text = StrengthDoubtValues.encodeLoad(kg)
            StrengthDoubtValues.decodeLoad(text) shouldBe kg
            StrengthDoubtValues.isCanonical(DoubtKind.LOAD, text) shouldBe true
        }
        listOf("100.0", "1e2", "62,5", "-5", "", "100 kg").forEach { text ->
            withClue("«$text» no es una forma canónica de carga") {
                StrengthDoubtValues.decodeLoad(text).shouldBeNull()
                StrengthDoubtValues.isCanonical(DoubtKind.LOAD, text) shouldBe false
            }
        }
        StrengthDoubtValues.isCanonical(DoubtKind.LOAD, StrengthDoubtValues.UNMEASURED) shouldBe true
    }

    "una carga de tantas cifras que no cabe en un Double no se lee como infinita, y no es canónica" {
        val huge = "1" + "0".repeat(400)
        StrengthDoubtValues.decodeLoad(huge).shouldBeNull()
        StrengthDoubtValues.isCanonical(DoubtKind.LOAD, huge) shouldBe false
        // la más grande que sí cabe se lee, y es la suya
        val largest = StrengthDoubtValues.encodeLoad(Double.MAX_VALUE)
        StrengthDoubtValues.decodeLoad(largest) shouldBe Double.MAX_VALUE
        StrengthDoubtValues.isCanonical(DoubtKind.LOAD, largest) shouldBe true
    }

    "el ejercicio va por su nombre, y «no era una serie» no se confunde con «no se entiende»" {
        StrengthExercise.entries.forEach { exercise ->
            val text = StrengthDoubtValues.encodeExercise(exercise)
            StrengthDoubtValues.decodeExercise(text) shouldBe ExerciseAnswer.Is(exercise)
        }
        StrengthDoubtValues.encodeExercise(null) shouldBe StrengthDoubtValues.NONE
        StrengthDoubtValues.decodeExercise(StrengthDoubtValues.NONE) shouldBe ExerciseAnswer.NotASet
        StrengthDoubtValues.decodeExercise("squat").shouldBeNull()
        StrengthDoubtValues.decodeExercise("DEADLIFT").shouldBeNull()
    }

    "un texto que no es de su clase nunca es canónico en ella" {
        checkAll(Arb.string(0..12)) { text ->
            val asReps = StrengthDoubtValues.isCanonical(DoubtKind.REPS, text)
            val asExercise = StrengthDoubtValues.isCanonical(DoubtKind.EXERCISE, text)
            withClue("«$text» no puede ser a la vez unas reps y un ejercicio") {
                (asReps && asExercise) shouldBe false
            }
        }
    }

    "«dejó de tener sentido» va al final: ninguna pregunta ya guardada cambia de nombre ni de sitio (G433)" {
        DoubtOutcome.entries.map { it.name } shouldBe
            listOf("PENDING", "CONFIRMED", "CORRECTED", "UNANSWERED", "MOOT")
    }

    "la carga arrastrada va al final: una serie ya guardada no cambia de origen (G433, capa C2a)" {
        LoadOrigin.entries.map { it.name } shouldBe
            listOf("DETECTED", "CONFIRMED", "CORRECTED", "UNMEASURED", "BODY_WEIGHT", "CARRIED")
    }

    "los discos de cada lado de dentro afuera y unidos por +; sin discos, nada; ilegible, ?; y los dos lados por |" {
        val rows = listOf(
            Triple(listOf(20.0, 10.0), listOf(20.0, 10.0), "20+10|20+10"),
            Triple(listOf(20.0), null, "20|?"),
            Triple(null, listOf(15.0, 5.0), "?|15+5"),
            Triple(emptyList(), emptyList(), "|"),
            Triple(null, null, "?|?"),
            Triple(listOf(2.5, 1.25), emptyList(), "2.5+1.25|"),
        )
        rows.forEach { (left, right, text) ->
            StrengthDoubtValues.encodeDiscs(left, right) shouldBe text
            StrengthDoubtValues.decodeDiscs(text) shouldBe DiscsRead(leftKg = left, rightKg = right)
        }
    }

    "un disco que no pesa nada no se escribe: cero, negativo o que no es un número" {
        listOf(0.0, -0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { kg ->
            withClue("un disco de $kg kg") {
                shouldThrow<IllegalArgumentException> { StrengthDoubtValues.encodeDiscs(listOf(20.0, kg), null) }
                shouldThrow<IllegalArgumentException> { StrengthDoubtValues.encodeDiscs(emptyList(), listOf(kg)) }
            }
        }
    }

    "unos discos escritos se leen tal cual, cualquiera que sea el peso de cada uno" {
        checkAll(sides, sides) { left, right ->
            val text = StrengthDoubtValues.encodeDiscs(left, right)
            StrengthDoubtValues.decodeDiscs(text) shouldBe DiscsRead(leftKg = left, rightKg = right)
        }
    }

    "lo que se lee se vuelve a escribir letra a letra, y son discos de verdad" {
        // Una forma buena con hasta tres erratas —una letra de más, de menos o cambiada—: unas siguen siendo una
        // forma buena y otras no, y hay de las dos (lo cuentan las dos últimas líneas).
        val alphabet = "0123456789.+|?-e, "
        val texts = arbitrary { rs ->
            val chars = StrengthDoubtValues.encodeDiscs(sides.bind(), sides.bind()).toMutableList()
            repeat(rs.random.nextInt(0, 4)) {
                val at = rs.random.nextInt(0, chars.size + 1)
                when {
                    at == chars.size || rs.random.nextInt(3) == 0 -> chars.add(at, alphabet.random(rs.random))
                    rs.random.nextBoolean() -> chars.removeAt(at)
                    else -> chars[at] = alphabet.random(rs.random)
                }
            }
            chars.joinToString("")
        }
        var read = 0
        var refused = 0
        checkAll(texts) { text ->
            val discs = StrengthDoubtValues.decodeDiscs(text)
            if (discs == null) {
                refused++
            } else {
                read++
                StrengthDoubtValues.encodeDiscs(discs.leftKg, discs.rightKg) shouldBe text
                val all = discs.leftKg.orEmpty() + discs.rightKg.orEmpty()
                all.all { it.isFinite() && it > 0.0 }.shouldBeTrue()
            }
        }
        read shouldBeGreaterThan 0
        refused shouldBeGreaterThan 0
    }

    "una forma parecida no se lee: ni un lado de más o de menos, ni un peso fuera de su forma, ni un disco de 0" {
        val near = listOf(
            "",
            "20",
            "20|20|20",
            "||",
            "20.0|20",
            "020|20",
            "20+|20",
            "+20|20",
            "20++10|20",
            "0|0",
            "20+0|20+0",
            "-5|-5",
            "1e2|1e2",
            "20,5|20,5",
            "? |?",
            "??|?",
            "?+20|20",
            " 20|20",
            "20|20 ",
            "NaN|NaN",
            "Infinity|?",
            "1" + "0".repeat(400) + "|?",
            // se lee como 0,1, pero no es como se escribe 0,1
            "0.1000000000000000055511151231257827|?",
            "UNMEASURED|UNMEASURED",
        )
        near.forEach { text ->
            withClue("«$text» no es la forma de unos discos") { StrengthDoubtValues.decodeDiscs(text).shouldBeNull() }
        }
    }

    "una sesión entera viaja por JSON sin perder nada, con sus nulos" {
        val capture = CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS)
        val config = StrengthPreferences().snapshot(capture)
        val session = StrengthSessionRecord(
            id = "s1",
            startedAt = Instant.parse("2026-10-16T18:02:00Z"),
            endedAt = null,
            endReason = null,
            recordedDurationMicros = null,
            linkMode = StrengthLinkMode.LIVE,
            liveGapCount = 0,
            registryState = StrengthRegistryState.PROVISIONAL,
            definitiveAt = null,
            analyzerId = null,
            analyzerThresholdsHash = null,
            unreliable = false,
            uploadState = StrengthUploadState.NOT_NEEDED,
            uploadAttempts = 0,
            uploadLastError = null,
            uploadLastAttemptAt = null,
            videoFileName = "s1.mp4",
            videoDeletedAt = null,
            deviceModel = DeviceModel.of("samsung", "SM-X620"),
            appVersionCode = 3,
            config = config,
        )
        val json = Json { encodeDefaults = true }
        val sessionJson = json.encodeToString(StrengthSessionRecord.serializer(), session)
        json.decodeFromString(StrengthSessionRecord.serializer(), sessionJson) shouldBe session
        val doubt = StrengthDoubtRecord(
            id = "d1",
            sessionId = "s1",
            setId = null,
            setStartMicros = 12_000_000,
            kind = DoubtKind.REPS,
            raisedBy = DoubtRaisedBy.DETECTOR,
            moment = DoubtMoment.REST,
            confidence = 0.42,
            detected = "5",
            answer = null,
            outcome = DoubtOutcome.PENDING,
            askedAt = null,
            answeredAt = null,
            reaskOf = null,
        )
        val doubtJson = json.encodeToString(StrengthDoubtRecord.serializer(), doubt)
        json.decodeFromString(StrengthDoubtRecord.serializer(), doubtJson) shouldBe doubt
    }
})
