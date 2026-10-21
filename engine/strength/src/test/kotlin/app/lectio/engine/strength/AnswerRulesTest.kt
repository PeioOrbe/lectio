package app.lectio.engine.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.ExerciseAnswer
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.StrengthArbs.judgeCases
import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.config
import app.lectio.engine.strength.StrengthFixtures.reading
import app.lectio.engine.strength.StrengthFixtures.rep
import app.lectio.engine.strength.StrengthFixtures.set
import app.lectio.engine.strength.StrengthFixtures.thickness
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.RandomSource
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll

/**
 * Lo que hace una respuesta con su serie (G758), tipo a tipo: las reps, la carga —un peso, «no lo sé», y nada que
 * contestar en dominadas— y el ejercicio, con la carga siguiendo su camino en los dos sentidos y «no era una serie».
 * Confirmar es responder lo propuesto, y cualquier otra cosa es corregir. Y como propiedades, que una respuesta solo
 * toca lo suyo y que la carga sigue siempre al ejercicio respondido.
 */
class AnswerRulesTest : StringSpec({
    val squat = StrengthExercise.SQUAT
    val bench = StrengthExercise.BENCH_PRESS
    val pullUp = StrengthExercise.PULL_UP

    // La serie 1 de la sesión, de los 60 a los 74 s, después de la 0, que acabó a los 30 s; y su lectura, 80 kg con
    // la barra de 20, a los 45 s. [second] es esa serie 1, con la carga leída de fábrica.
    val first = set(0, startMicros = 0, endMicros = 30 * SECOND)
    val loaded = reading(listOf(20.0, 10.0), confidence = 0.9375, atMicros = 45 * SECOND)

    fun second(
        exercise: StrengthExercise? = squat,
        exerciseOrigin: FieldOrigin = FieldOrigin.DETECTED,
        repCountOrigin: FieldOrigin = FieldOrigin.DETECTED,
        loadKg: Double? = 80.0,
        loadOrigin: LoadOrigin = LoadOrigin.DETECTED,
    ): StrengthSetRecord = set(
        orderIndex = 1,
        exercise = exercise,
        exerciseOrigin = exerciseOrigin,
        repCountOrigin = repCountOrigin,
        loadKg = loadKg,
        loadOrigin = loadOrigin,
        startMicros = 60 * SECOND,
        endMicros = 74 * SECOND,
    ).copy(discsRead = if (loadOrigin == LoadOrigin.BODY_WEIGHT) null else "20+10|20+10")

    // Unas dominadas dudosas: la carga, el peso corporal, sin nada leído.
    val pullUps = second(
        exercise = pullUp,
        exerciseOrigin = FieldOrigin.UNCONFIRMED,
        loadKg = null,
        loadOrigin = LoadOrigin.BODY_WEIGHT,
    ).copy(loadConfidence = null)

    fun answer(
        set: StrengthSetRecord,
        kind: DoubtKind,
        detected: String?,
        answer: String,
        readings: List<LoadReading> = listOf(loaded),
    ): AnswerOutcome = AnswerRules.apply(set, kind, detected, answer, readings, listOf(first), config())

    fun unchanged(
        set: StrengthSetRecord,
        outcome: DoubtOutcome,
    ) = AnswerOutcome(set = set, outcome = outcome, moot = emptySet(), newDoubts = emptyList())

    "unas reps confirmadas no cambian de número y lo dicen; corregidas, son las respondidas y lo detectado se queda" {
        val unsure = second(repCountOrigin = FieldOrigin.UNCONFIRMED)
        answer(unsure, DoubtKind.REPS, "5", "5") shouldBe
            unchanged(unsure.copy(repCountOrigin = FieldOrigin.CONFIRMED), DoubtOutcome.CONFIRMED)
        val corrected = answer(unsure, DoubtKind.REPS, "5", "6")
        corrected shouldBe
            unchanged(unsure.copy(repCount = 6, repCountOrigin = FieldOrigin.CORRECTED), DoubtOutcome.CORRECTED)
        corrected.set.detectedRepCount shouldBe 5
    }

    "una carga respondida es la de la serie: confirmada si es la propuesta, corregida si no o si no había ninguna" {
        val unmeasured = second(loadKg = null, loadOrigin = LoadOrigin.UNMEASURED).copy(detectedLoadKg = 80.0)
        answer(unmeasured, DoubtKind.LOAD, "80", "80") shouldBe
            unchanged(unmeasured.copy(loadKg = 80.0, loadOrigin = LoadOrigin.CONFIRMED), DoubtOutcome.CONFIRMED)
        answer(unmeasured, DoubtKind.LOAD, "80", "90") shouldBe
            unchanged(unmeasured.copy(loadKg = 90.0, loadOrigin = LoadOrigin.CORRECTED), DoubtOutcome.CORRECTED)
        answer(unmeasured, DoubtKind.LOAD, null, "62.5") shouldBe
            unchanged(unmeasured.copy(loadKg = 62.5, loadOrigin = LoadOrigin.CORRECTED), DoubtOutcome.CORRECTED)
        // lo que leyó el detector se queda: es lo que mide cuánto se equivocó
        answer(unmeasured, DoubtKind.LOAD, "80", "90").set.detectedLoadKg shouldBe 80.0
    }

    "«no lo sé» deja la carga sin medir, y no es una confirmación de nada" {
        val read = second()
        answer(read, DoubtKind.LOAD, "80", StrengthDoubtValues.UNMEASURED) shouldBe
            unchanged(read.copy(loadKg = null, loadOrigin = LoadOrigin.UNMEASURED), DoubtOutcome.CORRECTED)
        answer(read, DoubtKind.LOAD, null, StrengthDoubtValues.UNMEASURED).outcome shouldBe DoubtOutcome.CORRECTED
    }

    "en unas dominadas la carga no se contesta: es el peso corporal" {
        shouldThrow<IllegalArgumentException> { answer(pullUps, DoubtKind.LOAD, null, "80") }
        shouldThrow<IllegalArgumentException> { answer(pullUps, DoubtKind.LOAD, null, StrengthDoubtValues.UNMEASURED) }
        // tampoco en lo que no era una serie y fue de dominadas, ni en unas dominadas con otra carga guardada
        val notASet = pullUps.copy(exercise = null, exerciseOrigin = FieldOrigin.CORRECTED)
        shouldThrow<IllegalArgumentException> { answer(notASet, DoubtKind.LOAD, null, "80") }
        val odd = pullUps.copy(loadOrigin = LoadOrigin.UNMEASURED)
        shouldThrow<IllegalArgumentException> { answer(odd, DoubtKind.LOAD, null, "80") }
    }

    "un ejercicio confirmado no cambia nada más que su origen" {
        val unsure = second(exerciseOrigin = FieldOrigin.UNCONFIRMED)
        answer(unsure, DoubtKind.EXERCISE, "SQUAT", "SQUAT") shouldBe
            unchanged(unsure.copy(exerciseOrigin = FieldOrigin.CONFIRMED), DoubtOutcome.CONFIRMED)
        answer(pullUps, DoubtKind.EXERCISE, "PULL_UP", "PULL_UP") shouldBe
            unchanged(pullUps.copy(exerciseOrigin = FieldOrigin.CONFIRMED), DoubtOutcome.CONFIRMED)
    }

    "entre dos barras, o de ningún ejercicio a una barra, la carga no cambia" {
        val unsure = second(exerciseOrigin = FieldOrigin.UNCONFIRMED)
        answer(unsure, DoubtKind.EXERCISE, "SQUAT", "BENCH_PRESS") shouldBe
            unchanged(unsure.copy(exercise = bench, exerciseOrigin = FieldOrigin.CORRECTED), DoubtOutcome.CORRECTED)
        // sin ejercicio la carga ya iba por la barra, y su duda, si la tiene, sigue pendiente
        val unclassified = second(
            exercise = null,
            exerciseOrigin = FieldOrigin.UNCONFIRMED,
            loadKg = null,
            loadOrigin = LoadOrigin.UNMEASURED,
        )
        answer(unclassified, DoubtKind.EXERCISE, null, "SQUAT") shouldBe
            unchanged(
                unclassified.copy(exercise = squat, exerciseOrigin = FieldOrigin.CORRECTED),
                DoubtOutcome.CORRECTED,
            )
    }

    "de una barra a dominadas: el peso corporal, sin nada leído, y la duda de la carga deja de tener sentido" {
        val unsure = second(exerciseOrigin = FieldOrigin.UNCONFIRMED)
        answer(unsure, DoubtKind.EXERCISE, "SQUAT", "PULL_UP") shouldBe AnswerOutcome(
            set = unsure.copy(
                exercise = pullUp,
                exerciseOrigin = FieldOrigin.CORRECTED,
                loadKg = null,
                loadOrigin = LoadOrigin.BODY_WEIGHT,
                detectedLoadKg = null,
                loadConfidence = null,
                discsRead = null,
            ),
            outcome = DoubtOutcome.CORRECTED,
            moot = setOf(DoubtKind.LOAD),
            newDoubts = emptyList(),
        )
    }

    "de dominadas a una barra con una lectura buena: la carga leída, detectada, y nada que preguntar" {
        answer(pullUps, DoubtKind.EXERCISE, "PULL_UP", "SQUAT") shouldBe unchanged(
            pullUps.copy(
                exercise = squat,
                exerciseOrigin = FieldOrigin.CORRECTED,
                loadKg = 80.0,
                loadOrigin = LoadOrigin.DETECTED,
                detectedLoadKg = 80.0,
                loadConfidence = 0.9375,
                discsRead = "20+10|20+10",
            ),
            DoubtOutcome.CORRECTED,
        )
    }

    "de dominadas a una barra con una lectura dudosa, o sin ninguna: sin medir, y una duda de la carga nueva" {
        val hidden = loaded.copy(referenceCardVisible = false)
        val doubtful = answer(pullUps, DoubtKind.EXERCISE, "PULL_UP", "BENCH_PRESS", readings = listOf(hidden))
        doubtful.set.exercise shouldBe bench
        doubtful.set.loadKg.shouldBeNull()
        doubtful.set.loadOrigin shouldBe LoadOrigin.UNMEASURED
        doubtful.set.detectedLoadKg shouldBe 80.0
        doubtful.set.loadConfidence shouldBe 0.9375
        doubtful.set.discsRead shouldBe "20+10|20+10"
        doubtful.moot.shouldBeEmpty()
        // Con sus pistas: la serie 0, de 60 kg, es la de barra anterior.
        val hints = LoadHints(alternativesKg = emptyList(), previousSetKg = 60.0, previousSetNumber = 1)
        doubtful.newDoubts shouldBe
            listOf(DoubtDraft(DoubtKind.LOAD, 0.9375, "80", setOf(LoadDoubt.CARD_NOT_VISIBLE), hints))
        answer(pullUps, DoubtKind.EXERCISE, "PULL_UP", "SQUAT", readings = emptyList()).newDoubts shouldBe
            listOf(DoubtDraft(DoubtKind.LOAD, null, null, setOf(LoadDoubt.NO_READING), hints))
    }

    "la carga que se lee al dejar de ser dominadas es la que habría dado la serie juzgada con esa barra" {
        val reps = List(5) { k -> rep(60 * SECOND + k * 3 * SECOND, exercise = pullUp, exerciseConfidence = 0.5) }
        val readings = listOf(loaded.copy(rightKg = null), loaded.copy(atMicros = 20 * SECOND))
        val judged = SetJudge.judge("s1-1", "s1", 1, reps, listOf(first), readings, config())
        judged.set.loadOrigin shouldBe LoadOrigin.BODY_WEIGHT
        val sure = reps.map { it.copy(exercise = squat, exerciseConfidence = 1.0) }
        val asSquat = SetJudge.judge("s1-1", "s1", 1, sure, listOf(first), readings, config())
        val answered = AnswerRules.apply(
            judged.set,
            DoubtKind.EXERCISE,
            "PULL_UP",
            "SQUAT",
            readings,
            listOf(first),
            config(),
        )
        answered.set shouldBe asSquat.set.copy(exerciseOrigin = FieldOrigin.CORRECTED, exerciseConfidence = 0.5)
        answered.newDoubts shouldBe asSquat.doubts.filter { it.kind == DoubtKind.LOAD }
    }

    "«no era una serie»: sin ejercicio y corregida, con sus reps y su carga sin sentido y como estaban" {
        val unsure = second(exerciseOrigin = FieldOrigin.UNCONFIRMED, repCountOrigin = FieldOrigin.UNCONFIRMED)
        val result = answer(unsure, DoubtKind.EXERCISE, "SQUAT", StrengthDoubtValues.NONE)
        result shouldBe AnswerOutcome(
            set = unsure.copy(exercise = null, exerciseOrigin = FieldOrigin.CORRECTED),
            outcome = DoubtOutcome.CORRECTED,
            moot = setOf(DoubtKind.REPS, DoubtKind.LOAD),
            newDoubts = emptyList(),
        )
        StrengthTotals.isNotASet(result.set).shouldBeTrue()
        // si lo propuesto ya era eso, la duda se confirma, y el ejercicio sigue corregido: es lo que dice que no lo era
        val again = answer(result.set, DoubtKind.EXERCISE, StrengthDoubtValues.NONE, StrengthDoubtValues.NONE)
        again.outcome shouldBe DoubtOutcome.CONFIRMED
        again.set.exerciseOrigin shouldBe FieldOrigin.CORRECTED
        StrengthTotals.isNotASet(again.set).shouldBeTrue()
    }

    "lo que no era una serie y fue de dominadas lleva el peso corporal: si resulta ser de barra, la carga se lee" {
        val notASet = pullUps.copy(exercise = null, exerciseOrigin = FieldOrigin.CORRECTED)
        val back = answer(notASet, DoubtKind.EXERCISE, null, "SQUAT")
        back.set.loadOrigin shouldBe LoadOrigin.DETECTED
        back.set.loadKg shouldBe 80.0
    }

    "una respuesta o lo detectado fuera de su forma se rechazan, y las series de otra sesión también" {
        val read = second()
        val wrong = listOf(
            DoubtKind.REPS to "05",
            DoubtKind.REPS to "5.0",
            DoubtKind.REPS to "-1",
            DoubtKind.REPS to StrengthDoubtValues.NONE,
            DoubtKind.LOAD to "80.0",
            DoubtKind.LOAD to "80 kg",
            DoubtKind.LOAD to "1e2",
            DoubtKind.LOAD to "SQUAT",
            DoubtKind.EXERCISE to "squat",
            DoubtKind.EXERCISE to "DEADLIFT",
            DoubtKind.EXERCISE to "5",
        )
        wrong.forEach { (kind, text) ->
            withClue("$kind «$text»") { shouldThrow<IllegalArgumentException> { answer(read, kind, null, text) } }
        }
        shouldThrow<IllegalArgumentException> { answer(read, DoubtKind.REPS, "5.0", "5") }
        val elsewhere = listOf(set(0, sessionId = "otra"))
        shouldThrow<IllegalArgumentException> {
            AnswerRules.apply(read, DoubtKind.REPS, "5", "5", listOf(loaded), elsewhere, config())
        }
    }

    // El tramo arrastrado (capa C2a). La raíz es la 0, una sentadilla de barra; la 1 y la 2 llevan sus mismos discos
    // (CARRIED); la 3 tiene los suyos, y la 4 arrastra de la 3: no es del tramo de la 0.
    fun session(
        root: StrengthSetRecord = set(0, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED).copy(detectedLoadKg = 80.0),
        carried: Double? = null,
    ): List<StrengthSetRecord> = listOf(
        root,
        set(1, loadKg = carried, loadOrigin = LoadOrigin.CARRIED),
        set(2, loadKg = carried, loadOrigin = LoadOrigin.CARRIED),
        set(3, loadKg = 90.0),
        set(4, loadKg = 90.0, loadOrigin = LoadOrigin.CARRIED),
    )

    @Suppress("LongParameterList") // la sesión, la serie, la duda, su respuesta y las lecturas
    fun answerIn(
        sets: List<StrengthSetRecord>,
        index: Int,
        kind: DoubtKind,
        detected: String?,
        answer: String,
        readings: List<LoadReading> = emptyList(),
    ): AnswerOutcome =
        AnswerRules.apply(sets[index], kind, detected, answer, readings, sets, config(loadThreshold = 0.95))

    "la carga respondida pasa a su tramo, que sigue arrastrado, y se para en la primera de barra que no lo es" {
        val sets = session()
        val answered = answerIn(sets, 0, DoubtKind.LOAD, "80", "80")
        answered.set.loadOrigin shouldBe LoadOrigin.CONFIRMED
        answered.followers shouldBe listOf(sets[1].copy(loadKg = 80.0), sets[2].copy(loadKg = 80.0))
        answered.followers.map { it.loadOrigin }.distinct() shouldBe listOf(LoadOrigin.CARRIED)
        answered.followerDrafts shouldBe emptyMap()
        withClue("«sin medir» deja el tramo sin número") {
            val read = session(set(0, loadKg = 80.0))
            val unknown = answerIn(read, 0, DoubtKind.LOAD, "80", StrengthDoubtValues.UNMEASURED)
            unknown.followers.map { it.loadKg } shouldBe listOf(null, null)
        }
        withClue("las dominadas de en medio no cortan el tramo, y una respuesta de reps no lo toca") {
            val withPullUps = sets.map { if (it.orderIndex == 1) pullUps.copy(id = it.id, orderIndex = 1) else it }
            answerIn(withPullUps, 0, DoubtKind.LOAD, "80", "80").followers.map { it.orderIndex } shouldBe listOf(2)
            answerIn(sets, 0, DoubtKind.REPS, "5", "6").followers.shouldBeEmpty()
        }
    }

    "corregir una arrastrada la deja corregida y pasa a las suyas; confirmarla la deja arrastrada" {
        val sets = session(set(0, loadKg = 80.0), carried = 80.0)
        val corrected = answerIn(sets, 1, DoubtKind.LOAD, "80", "90")
        corrected.set.loadOrigin shouldBe LoadOrigin.CORRECTED
        corrected.set.loadKg shouldBe 90.0
        corrected.followers shouldBe listOf(sets[2].copy(loadKg = 90.0))
        val confirmed = answerIn(sets, 1, DoubtKind.LOAD, "80", "80")
        confirmed.outcome shouldBe DoubtOutcome.CONFIRMED
        withClue("si pasara a confirmada, el tramo se cortaría ahí") {
            confirmed.set.loadOrigin shouldBe LoadOrigin.CARRIED
            confirmed.set.loadKg shouldBe 80.0
        }
    }

    "«Están bien» y después «Corregir» la raíz: la corrección llega al tramo entero" {
        val sets = session(set(0, loadKg = 80.0), carried = 80.0).toMutableList()
        sets[1] = answerIn(sets, 1, DoubtKind.LOAD, "80", "80").set
        sets[2] = answerIn(sets, 2, DoubtKind.LOAD, "80", "80").set
        val root = answerIn(sets, 0, DoubtKind.LOAD, "80", "90")
        root.set.loadKg shouldBe 90.0
        root.followers.map { it.orderIndex to it.loadKg } shouldBe listOf(1 to 90.0, 2 to 90.0)
    }

    // Una sesión con lecturas por el grosor: la A (barra, 80 kg seguros, leída a los 5 s), la raíz (barra, 80 kg
    // seguros, leída a los 30 s) y la que arrastra de ella (leída a los 60 s, dudosa, con los mismos discos que en la
    // raíz). Cada «los mismos discos», con 0,99.
    val ra = thickness(listOf(20.0, 10.0), atMicros = 5 * SECOND, confidence = 0.97)
    val rRoot = thickness(listOf(20.0, 10.0), 30 * SECOND, 0.97, PreviousReading(5 * SECOND, 0.99))
    val rCarried = thickness(listOf(20.0, 10.0), 60 * SECOND, 0.5, PreviousReading(30 * SECOND, 0.99))
    val chained = listOf(
        set(0, loadKg = 80.0, startMicros = 10 * SECOND, endMicros = 20 * SECOND),
        set(1, loadKg = 80.0, startMicros = 40 * SECOND, endMicros = 50 * SECOND),
        set(2, loadKg = 80.0, loadOrigin = LoadOrigin.CARRIED, startMicros = 70 * SECOND, endMicros = 80 * SECOND),
    )

    "una respuesta del ejercicio que saca la raíz de la cadena vuelve a juzgar su tramo con la anterior nueva" {
        listOf("PULL_UP", StrengthDoubtValues.NONE).forEach { exercise ->
            withClue(exercise) {
                val all = listOf(ra, rRoot, rCarried)
                val withReadings = answerIn(chained, 1, DoubtKind.EXERCISE, "SQUAT", exercise, all)
                val follower = withReadings.followers.single()
                withClue("con las lecturas, arrastrada de la A: 0,99 × 0,99") {
                    follower.loadOrigin shouldBe LoadOrigin.CARRIED
                    follower.loadKg shouldBe 80.0
                    follower.loadConfidence.shouldNotBeNull() shouldBe (0.99 * 0.99 plusOrMinus 1e-9)
                }
                withReadings.followerDrafts shouldBe emptyMap()
                val withoutReadings = answerIn(chained, 1, DoubtKind.EXERCISE, "SQUAT", exercise)
                withClue("sin ellas —en el registro—, dudosa, y su duda va aparte") {
                    withoutReadings.followers.single().loadOrigin shouldBe LoadOrigin.UNMEASURED
                    withoutReadings.followerDrafts.getValue(chained[2].id).single().loadReasons shouldBe
                        setOf(LoadDoubt.NO_READING)
                }
            }
        }
        withClue("entre dos barras no se toca el tramo") {
            answerIn(chained, 1, DoubtKind.EXERCISE, "SQUAT", "BENCH_PRESS", listOf(ra, rRoot, rCarried))
                .followers.shouldBeEmpty()
        }
    }

    "pasar unas dominadas de en medio a barra vuelve a juzgar las que la siguen, ahora con ella de anterior" {
        val pulled = chained.toMutableList()
        pulled[1] = pullUps.copy(id = chained[1].id, orderIndex = 1, startMicros = 40 * SECOND, endMicros = 50 * SECOND)
        // La 2 arrastraba de la A, saltándose las dominadas: dos pasos de 0,99.
        pulled[2] = pulled[2].copy(loadConfidence = 0.99 * 0.99)
        val readings = listOf(ra, rRoot.copy(confidence = 0.5), rCarried)
        val outcome = answerIn(pulled, 1, DoubtKind.EXERCISE, "PULL_UP", "SQUAT", readings)
        outcome.set.loadOrigin shouldBe LoadOrigin.CARRIED
        val follower = outcome.followers.single()
        follower.loadOrigin shouldBe LoadOrigin.CARRIED
        withClue("de la que eran dominadas: un solo paso") { follower.loadConfidence shouldBe 0.99 }
    }

    "contestar al cerrar cada serie, como la pasada, o al final, como el directo, da las mismas cargas finales" {
        // En lo que el arrastre decide igual en los dos órdenes (ver CarryScenario).
        val seen = mutableMapOf<String, Int>()
        checkAll(carryScenarios) { scenario ->
            val atClose = scenario.answeredAtClose()
            atClose.forEach { (origin, _) -> seen[origin.name] = (seen[origin.name] ?: 0) + 1 }
            withClue(scenario) { scenario.answeredAtEnd() shouldBe atClose }
        }
        listOf("CARRIED", "CONFIRMED", "CORRECTED", "UNMEASURED", "DETECTED").forEach { tag ->
            withClue(tag) { (seen[tag] ?: 0) shouldBeGreaterThan 0 }
        }
    }

    // Un valor cualquiera de [kind] en su forma canónica: reps de 0 a 12, cargas de 20 a 120 kg o «no lo sé», y los
    // tres ejercicios o «no era una serie».
    fun canonical(
        kind: DoubtKind,
        rs: RandomSource,
    ): String = when (kind) {
        DoubtKind.REPS -> StrengthDoubtValues.encodeReps(rs.random.nextInt(0, 13))
        DoubtKind.LOAD -> if (rs.random.nextInt(5) == 0) {
            StrengthDoubtValues.UNMEASURED
        } else {
            StrengthDoubtValues.encodeLoad(rs.random.nextInt(80, 481) / 4.0)
        }
        DoubtKind.EXERCISE -> (StrengthExercise.entries.map { it.name } + StrengthDoubtValues.NONE).random(rs.random)
    }

    // Una respuesta cualquiera a una serie juzgada, de una de [kinds]: a lo que proponía su duda si la tenía, a nada o
    // a otro valor, y la respuesta unas veces es lo propuesto y otras no.
    fun answers(kinds: List<DoubtKind>) = arbitrary { rs ->
        val case = judgeCases.bind()
        val judged = case.judge()
        val kind = kinds.random(rs.random)
        val proposed = judged.doubts.firstOrNull { it.kind == kind }?.detected
        val detected = when (rs.random.nextInt(3)) {
            0 -> proposed
            1 -> null
            else -> canonical(kind, rs)
        }
        val answer = if (detected != null && rs.random.nextInt(3) == 0) detected else canonical(kind, rs)
        Answered(case, judged.set, kind, detected, answer)
    }

    "confirma justo cuando la respuesta es lo propuesto, y una respuesta solo toca lo suyo" {
        // y hay de todo: confirmaciones, correcciones y cargas de dominadas rechazadas (lo cuenta la última línea)
        val seen = mutableMapOf<String, Int>()
        checkAll(answers(DoubtKind.entries)) { a ->
            val set = a.set
            val onBodyWeight = set.exercise == pullUp || set.loadOrigin == LoadOrigin.BODY_WEIGHT
            if (a.kind == DoubtKind.LOAD && onBodyWeight) {
                seen["REJECTED"] = (seen["REJECTED"] ?: 0) + 1
                shouldThrow<IllegalArgumentException> { a.apply() }
            } else {
                val result = a.apply()
                seen[result.outcome.name] = (seen[result.outcome.name] ?: 0) + 1
                val confirmed = a.answer == a.detected
                result.outcome shouldBe if (confirmed) DoubtOutcome.CONFIRMED else DoubtOutcome.CORRECTED
                val origin = if (confirmed) FieldOrigin.CONFIRMED else FieldOrigin.CORRECTED
                when (a.kind) {
                    DoubtKind.REPS ->
                        result shouldBe
                            unchanged(set.copy(repCount = a.answer.toInt(), repCountOrigin = origin), result.outcome)
                    DoubtKind.LOAD -> {
                        val kg = StrengthDoubtValues.decodeLoad(a.answer)
                        val loadOrigin = when {
                            kg == null -> LoadOrigin.UNMEASURED
                            confirmed -> LoadOrigin.CONFIRMED
                            else -> LoadOrigin.CORRECTED
                        }
                        result shouldBe unchanged(set.copy(loadKg = kg, loadOrigin = loadOrigin), result.outcome)
                    }
                    // fuera del ejercicio y de la carga, nada
                    DoubtKind.EXERCISE -> result.set shouldBe set.copy(
                        exercise = result.set.exercise,
                        exerciseOrigin = result.set.exerciseOrigin,
                        loadKg = result.set.loadKg,
                        loadOrigin = result.set.loadOrigin,
                        detectedLoadKg = result.set.detectedLoadKg,
                        loadConfidence = result.set.loadConfidence,
                        discsRead = result.set.discsRead,
                    )
                }
            }
        }
        listOf("CONFIRMED", "CORRECTED", "REJECTED").forEach { tag ->
            withClue(tag) { (seen[tag] ?: 0) shouldBeGreaterThan 0 }
        }
    }

    "la carga sigue al ejercicio respondido, y deja sin sentido o abre justo lo que cambia de camino" {
        // y pasa por todos los caminos: a dominadas, de dominadas con y sin duda nueva, y «no era una serie»
        val seen = mutableMapOf<String, Int>()
        checkAll(answers(listOf(DoubtKind.EXERCISE))) { a ->
            val set = a.set
            val result = a.apply()
            val tag = when {
                result.set.exercise == null -> "NOT_A_SET"
                DoubtKind.LOAD in result.moot -> "TO_BODY_WEIGHT"
                result.newDoubts.isNotEmpty() -> "FROM_BODY_WEIGHT_DOUBTFUL"
                set.loadOrigin == LoadOrigin.BODY_WEIGHT && result.set.loadOrigin == LoadOrigin.DETECTED ->
                    "FROM_BODY_WEIGHT_READ"
                else -> "SAME_PATH"
            }
            seen[tag] = (seen[tag] ?: 0) + 1
            when (val exercise = StrengthDoubtValues.decodeExercise(a.answer)) {
                ExerciseAnswer.NotASet -> result shouldBe AnswerOutcome(
                    set = set.copy(exercise = null, exerciseOrigin = FieldOrigin.CORRECTED),
                    outcome = result.outcome,
                    moot = setOf(DoubtKind.REPS, DoubtKind.LOAD),
                    newDoubts = emptyList(),
                )
                is ExerciseAnswer.Is -> {
                    val wasBodyWeight = set.loadOrigin == LoadOrigin.BODY_WEIGHT
                    val isBodyWeight = exercise.exercise == pullUp
                    result.set.exercise shouldBe exercise.exercise
                    result.set.exerciseOrigin shouldBe
                        if (a.answer == a.detected) FieldOrigin.CONFIRMED else FieldOrigin.CORRECTED
                    (result.set.loadOrigin == LoadOrigin.BODY_WEIGHT) shouldBe isBodyWeight
                    result.moot shouldBe if (isBodyWeight && !wasBodyWeight) setOf(DoubtKind.LOAD) else emptySet()
                    val reopened = wasBodyWeight && !isBodyWeight && result.set.loadOrigin == LoadOrigin.UNMEASURED
                    result.newDoubts.map { it.kind } shouldBe if (reopened) listOf(DoubtKind.LOAD) else emptyList()
                    if (wasBodyWeight == isBodyWeight) {
                        result.set shouldBe
                            set.copy(exercise = exercise.exercise, exerciseOrigin = result.set.exerciseOrigin)
                    }
                }
                null -> error("«${a.answer}» es un ejercicio canónico")
            }
        }
        val paths =
            listOf("NOT_A_SET", "TO_BODY_WEIGHT", "FROM_BODY_WEIGHT_DOUBTFUL", "FROM_BODY_WEIGHT_READ", "SAME_PATH")
        paths.forEach { tag -> withClue(tag) { (seen[tag] ?: 0) shouldBeGreaterThan 0 } }
    }
})

/**
 * Una sesión de series de barra con sus lecturas por el grosor y lo que se contesta de cada duda de la carga, para
 * comparar contestar al cerrar cada serie (la pasada del fichero) con contestar al final (el directo). Cada serie
 * lee 80 kg; su «los mismos discos» con la anterior es de 0,99, de 0,40 o no está; y se contesta 80, 70 —su
 * alternativa— o «sin medir».
 *
 * **Lo que la generación deja fuera, a propósito**: una lectura segura con «los mismos discos» en el umbral. Con ella,
 * lo que se juzga depende de si la raíz ya se contestó: en el directo, con la raíz por confirmar, la lectura propia
 * manda y sale detectada; en la pasada, con la raíz contestada con otra carga, chocan y se pregunta. Contestar la raíz
 * después no vuelve a juzgar una detectada: solo pasa al tramo arrastrado. Y por lo mismo las respuestas se quedan en
 * lo leído y su alternativa, que la puerta deja pasar en los dos órdenes.
 */
private data class CarryScenario(
    val links: List<Double?>,
    val sure: List<Boolean>,
    val answers: List<String>,
) {
    private val config = StrengthFixtures.config(loadThreshold = 0.95)

    private fun startOf(index: Int): Long = 60 * SECOND * (index + 1)

    private val readings: List<LoadReading> = links.indices.map { index ->
        val link = links[index]
        StrengthFixtures.thickness(
            side = listOf(20.0, 10.0),
            atMicros = startOf(index) - 10 * SECOND,
            confidence = if (sure[index]) 0.97 else 0.5,
            previous = link?.let { PreviousReading(startOf(index - 1) - 10 * SECOND, it) },
            alternatives = listOf(StrengthFixtures.alternative(listOf(20.0, 5.0), 0.02)),
        )
    }

    private fun judge(
        index: Int,
        before: List<StrengthSetRecord>,
    ): SetJudgement {
        val reps = List(3) { k -> StrengthFixtures.rep(startOf(index) + k * 3 * SECOND) }
        return SetJudge.judge("s1-$index", "s1", index, reps, before, readings, config)
    }

    /** Como la pasada: cada serie se juzga con las de antes ya contestadas, y su duda se contesta al cerrarla. */
    fun answeredAtClose(): List<Pair<LoadOrigin, Double?>> {
        val sets = ArrayList<StrengthSetRecord>()
        links.indices.forEach { index ->
            val judged = judge(index, sets)
            val doubt = judged.doubts.firstOrNull { it.kind == DoubtKind.LOAD }
            sets += doubt?.let {
                AnswerRules.apply(judged.set, DoubtKind.LOAD, it.detected, answers[index], readings, sets, config).set
            } ?: judged.set
        }
        return sets.map { it.loadOrigin to it.loadKg }
    }

    /** Como el directo: todas se juzgan sin contestar nada, y después se contestan en orden, con su tramo. */
    fun answeredAtEnd(): List<Pair<LoadOrigin, Double?>> {
        val sets = ArrayList<StrengthSetRecord>()
        val doubts = HashMap<Int, DoubtDraft>()
        links.indices.forEach { index ->
            val judged = judge(index, sets)
            judged.doubts.firstOrNull { it.kind == DoubtKind.LOAD }?.let { doubts[index] = it }
            sets += judged.set
        }
        links.indices.forEach { index ->
            doubts[index]?.let { doubt ->
                val (set, answer) = sets[index] to answers[index]
                val outcome = AnswerRules.apply(set, DoubtKind.LOAD, doubt.detected, answer, readings, sets, config)
                sets[index] = outcome.set
                outcome.followers.forEach { sets[it.orderIndex] = it }
            }
        }
        return sets.map { it.loadOrigin to it.loadKg }
    }
}

/** Sesiones de dos a cinco series de barra, como dice [CarryScenario]. */
private val carryScenarios = arbitrary { rs ->
    val size = rs.random.nextInt(2, 6)
    val links = List(size) { index -> if (index == 0) null else listOf(0.99, 0.40, null).random(rs.random) }
    CarryScenario(
        links = links,
        // Una segura solo donde no se puede arrastrar: ver arriba.
        sure = links.map { it != 0.99 && rs.random.nextBoolean() },
        answers = List(size) { listOf("80", "70", StrengthDoubtValues.UNMEASURED).random(rs.random) },
    )
}

/** Una respuesta generada, con la serie juzgada a la que va y lo que hace falta para aplicarla. */
private data class Answered(
    val case: JudgeCase,
    val set: StrengthSetRecord,
    val kind: DoubtKind,
    val detected: String?,
    val answer: String,
) {
    fun apply(): AnswerOutcome =
        AnswerRules.apply(set, kind, detected, answer, case.readings, case.previousSets, case.config)
}
