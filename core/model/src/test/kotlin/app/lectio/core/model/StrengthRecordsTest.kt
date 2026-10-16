package app.lectio.core.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.Instant
import kotlinx.serialization.json.Json

/**
 * Los tipos de la fuerza que no son solo datos: la forma canónica de los valores de una duda (G715), que es lo que
 * deja comparar lo detectado con lo respondido con un `==`, y que un registro viaja entero por el volcado.
 */
class StrengthRecordsTest : StringSpec({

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
