package app.lectio.engine.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.StrengthArbs.judgeCases
import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.alternative
import app.lectio.engine.strength.StrengthFixtures.config
import app.lectio.engine.strength.StrengthFixtures.reading
import app.lectio.engine.strength.StrengthFixtures.rep
import app.lectio.engine.strength.StrengthFixtures.set
import app.lectio.engine.strength.StrengthFixtures.thickness
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.checkAll

/**
 * Juzgar una serie al cerrarla (G815), rama a rama: el ejercicio —ganador seguro, dudoso o ninguno—, las reps, la
 * carga por el camino del ejercicio —dominadas sin carga ni duda, la barra leída, dudosa con lectura y sin ella, y una
 * ventana que salta lo que no era una serie— y el orden de las dudas. Y como propiedad, que una serie sin dudas tiene
 * sus campos detectados y una con dudas tiene sin confirmar o sin medir justo los de sus dudas.
 *
 * Las confianzas son fracciones exactas en binario (0,875, 0,9375…), para que la del ejercicio, que es una media,
 * salga tal cual.
 */
class SetJudgeTest : StringSpec({
    val squat = StrengthExercise.SQUAT
    val bench = StrengthExercise.BENCH_PRESS
    val pullUp = StrengthExercise.PULL_UP

    // Cinco reps desde el minuto, una cada 3 s y de 2 s cada una: la serie va de los 60 s a los 74 s.
    fun reps(
        exercise: StrengthExercise? = squat,
        exerciseConfidence: Double = 0.875,
        confidence: Double = 0.9,
    ): List<RepObservation> = List(5) { k ->
        rep(
            startMicros = 60 * SECOND + k * 3 * SECOND,
            exercise = exercise,
            exerciseConfidence = exerciseConfidence,
            confidence = confidence,
        )
    }

    // La serie 1 de la sesión, después de la 0, que acabó a los 30 s.
    val first = set(0, startMicros = 0, endMicros = 30 * SECOND)

    fun judge(
        reps: List<RepObservation>,
        readings: List<LoadReading> = emptyList(),
        previousSets: List<StrengthSetRecord> = listOf(first),
        orderIndex: Int = 1,
        config: StrengthConfigSnapshot = config(),
    ): SetJudgement = SetJudge.judge("s1-$orderIndex", "s1", orderIndex, reps, previousSets, readings, config)

    // 80 kg con la barra de 20, leída en el descanso, a los 45 s, con la tarjeta a la vista.
    val loaded = reading(listOf(20.0, 10.0), confidence = 0.9375, atMicros = 45 * SECOND)

    // Lo que se propone en una duda de la carga de la serie 1: nada del PC, y la serie 0, de 60 kg, como anterior.
    val afterFirst = LoadHints(alternativesKg = emptyList(), previousSetKg = 60.0, previousSetNumber = 1)

    "un ganador seguro, sus reps seguras y la barra leída: todo detectado y ninguna duda" {
        judge(reps(), listOf(loaded)) shouldBe SetJudgement(
            set = StrengthSetRecord(
                id = "s1-1",
                sessionId = "s1",
                orderIndex = 1,
                exercise = squat,
                exerciseOrigin = FieldOrigin.DETECTED,
                exerciseConfidence = 0.875,
                startMicros = 60 * SECOND,
                endMicros = 74 * SECOND,
                detectedRepCount = 5,
                repCount = 5,
                repCountOrigin = FieldOrigin.DETECTED,
                repCountConfidence = 0.9,
                loadKg = 80.0,
                loadOrigin = LoadOrigin.DETECTED,
                detectedLoadKg = 80.0,
                loadConfidence = 0.9375,
                discsRead = "20+10|20+10",
                clipName = null,
                clipSha256 = null,
            ),
            doubts = emptyList(),
        )
    }

    "un ganador dudoso se queda sin confirmar, se pregunta proponiéndolo, y su carga va por su camino" {
        val judged = judge(reps(exercise = bench, exerciseConfidence = 0.5), listOf(loaded))
        judged.set.exercise shouldBe bench
        judged.set.exerciseOrigin shouldBe FieldOrigin.UNCONFIRMED
        judged.set.exerciseConfidence shouldBe 0.5
        judged.doubts shouldBe listOf(DoubtDraft(DoubtKind.EXERCISE, 0.5, "BENCH_PRESS", emptySet()))
        // la banca va por la barra aunque sea dudosa
        judged.set.loadOrigin shouldBe LoadOrigin.DETECTED
        judged.set.loadKg shouldBe 80.0
    }

    "sin ganador no hay ejercicio ni nada que proponer, nunca «no era una serie», y la carga se lee de la barra" {
        val nobody = judge(reps(exercise = null), listOf(loaded))
        nobody.set.exercise.shouldBeNull()
        nobody.set.exerciseOrigin shouldBe FieldOrigin.UNCONFIRMED
        nobody.set.exerciseConfidence shouldBe 0.0
        nobody.doubts shouldBe listOf(DoubtDraft(DoubtKind.EXERCISE, 0.0, null, emptySet()))
        nobody.set.loadOrigin shouldBe LoadOrigin.DETECTED
        // con empate arriba tampoco gana ninguno: la confianza es la de los empatados
        val tie = List(4) { k ->
            rep(60 * SECOND + k * 3 * SECOND, exercise = if (k % 2 == 0) squat else bench, exerciseConfidence = 1.0)
        }
        val tied = judge(tie, listOf(loaded))
        tied.set.exercise.shouldBeNull()
        tied.doubts shouldBe listOf(DoubtDraft(DoubtKind.EXERCISE, 0.5, null, emptySet()))
    }

    "unas reps dudosas se quedan sin confirmar, y se pregunta su número con la confianza de la menos segura" {
        val unsure = reps().mapIndexed { k, rep -> if (k == 2) rep.copy(confidence = 0.546875) else rep }
        val judged = judge(unsure, listOf(loaded))
        judged.set.detectedRepCount shouldBe 5
        judged.set.repCount shouldBe 5
        judged.set.repCountOrigin shouldBe FieldOrigin.UNCONFIRMED
        judged.set.repCountConfidence shouldBe 0.546875
        judged.doubts shouldBe listOf(DoubtDraft(DoubtKind.REPS, 0.546875, "5", emptySet()))
    }

    "unas dominadas llevan el peso corporal: nada leído y ninguna duda de la carga, aunque haya una lectura" {
        val judged = judge(reps(exercise = pullUp, exerciseConfidence = 0.9375), listOf(loaded))
        judged.set.loadOrigin shouldBe LoadOrigin.BODY_WEIGHT
        judged.set.loadKg.shouldBeNull()
        judged.set.detectedLoadKg.shouldBeNull()
        judged.set.loadConfidence.shouldBeNull()
        judged.set.discsRead.shouldBeNull()
        judged.doubts.shouldBeEmpty()
        // también si las dominadas son dudosas: se pregunta el ejercicio, y la carga no
        val unsure = judge(reps(exercise = pullUp, exerciseConfidence = 0.5), emptyList())
        unsure.set.loadOrigin shouldBe LoadOrigin.BODY_WEIGHT
        unsure.doubts.map { it.kind } shouldBe listOf(DoubtKind.EXERCISE)
    }

    "una barra dudosa con lectura: sin medir, con lo leído propuesto, sus discos y por qué" {
        val hidden = loaded.copy(referenceCardVisible = false)
        val judged = judge(reps(), listOf(hidden))
        judged.set.loadKg.shouldBeNull()
        judged.set.loadOrigin shouldBe LoadOrigin.UNMEASURED
        judged.set.detectedLoadKg shouldBe 80.0
        judged.set.loadConfidence shouldBe 0.9375
        judged.set.discsRead shouldBe "20+10|20+10"
        judged.doubts shouldBe
            listOf(DoubtDraft(DoubtKind.LOAD, 0.9375, "80", setOf(LoadDoubt.CARD_NOT_VISIBLE), afterFirst))
    }

    "un lado ilegible se propone con el otro; dos lados distintos no proponen nada; los discos, tal como se leyeron" {
        val oneSide = judge(reps(), listOf(loaded.copy(rightKg = null)))
        oneSide.set.discsRead shouldBe "20+10|?"
        oneSide.set.detectedLoadKg shouldBe 80.0
        oneSide.doubts shouldBe
            listOf(DoubtDraft(DoubtKind.LOAD, 0.9375, "80", setOf(LoadDoubt.SIDE_UNREADABLE), afterFirst))
        val uneven = judge(reps(), listOf(loaded.copy(rightKg = listOf(20.0, 5.0))))
        uneven.set.discsRead shouldBe "20+10|20+5"
        uneven.set.detectedLoadKg.shouldBeNull()
        uneven.doubts shouldBe
            listOf(DoubtDraft(DoubtKind.LOAD, 0.9375, null, setOf(LoadDoubt.ASYMMETRIC), afterFirst))
    }

    "una barra sin lectura en su ventana: sin medir, sin discos y sin nada que proponer" {
        val expected = listOf(DoubtDraft(DoubtKind.LOAD, null, null, setOf(LoadDoubt.NO_READING), afterFirst))
        // ninguna lectura, o solo una de antes del final de la serie anterior
        listOf(emptyList(), listOf(loaded.copy(atMicros = 20 * SECOND))).forEach { readings ->
            withClue(readings) {
                val judged = judge(reps(), readings)
                judged.set.loadKg.shouldBeNull()
                judged.set.loadOrigin shouldBe LoadOrigin.UNMEASURED
                judged.set.detectedLoadKg.shouldBeNull()
                judged.set.loadConfidence.shouldBeNull()
                judged.set.discsRead.shouldBeNull()
                judged.doubts shouldBe expected
            }
        }
    }

    "la ventana de la lectura salta lo que no era una serie: el descanso empezó al acabar la de antes" {
        // la 0 acaba a los 30 s; la 1, de los 40 a los 50, no era una serie; la lectura, a los 35 s
        val notASet = set(
            orderIndex = 1,
            exercise = null,
            exerciseOrigin = FieldOrigin.CORRECTED,
            startMicros = 40 * SECOND,
            endMicros = 50 * SECOND,
        )
        val early = loaded.copy(atMicros = 35 * SECOND)
        val judged = judge(reps(), listOf(early), previousSets = listOf(first, notASet), orderIndex = 2)
        judged.set.loadOrigin shouldBe LoadOrigin.DETECTED
        judged.set.loadKg shouldBe 80.0
        // si la del medio fuera una serie, esa lectura sería de antes de ella: la de esta serie no hay
        val real = notASet.copy(exercise = squat, exerciseOrigin = FieldOrigin.DETECTED)
        val cut = judge(reps(), listOf(early), previousSets = listOf(first, real), orderIndex = 2)
        cut.doubts.single().loadReasons shouldBe setOf(LoadDoubt.NO_READING)
    }

    "solo limitan la ventana las series de antes: ni la propia ni las de después, que pueden venir en la lista" {
        val itself = set(1, startMicros = 60 * SECOND, endMicros = 74 * SECOND)
        val later = set(2, startMicros = 200 * SECOND, endMicros = 230 * SECOND)
        val judged = judge(reps(), listOf(loaded), previousSets = listOf(later, itself, first))
        judged.set.loadKg shouldBe 80.0
        // sin ninguna antes, la ventana no tiene límite por abajo
        judge(reps(), listOf(loaded.copy(atMicros = 0)), previousSets = emptyList(), orderIndex = 0)
            .set.loadKg shouldBe 80.0
    }

    "las dudas van en el orden en que se preguntan: ejercicio, reps y carga" {
        judge(reps(exercise = null, confidence = 0.5)).doubts shouldBe listOf(
            DoubtDraft(DoubtKind.EXERCISE, 0.0, null, emptySet()),
            DoubtDraft(DoubtKind.REPS, 0.5, "5", emptySet()),
            DoubtDraft(DoubtKind.LOAD, null, null, setOf(LoadDoubt.NO_READING), afterFirst),
        )
    }

    "deciden los umbrales congelados: la misma serie, con unos más altos, tiene sus tres campos dudosos" {
        judge(reps(), listOf(loaded), config = config(0.875, 0.875, 0.9375)).doubts.shouldBeEmpty()
        val strict = judge(reps(), listOf(loaded), config = config(0.9, 0.95, 0.96875))
        strict.doubts.map { it.kind } shouldBe listOf(DoubtKind.EXERCISE, DoubtKind.REPS, DoubtKind.LOAD)
        strict.doubts.last().loadReasons shouldBe setOf(LoadDoubt.LOW_CONFIDENCE)
    }

    "una carga que no cabe en un Double no se propone, aunque se guarden sus discos" {
        val absurd = reading(listOf(1e308, 1e308), confidence = 0.9375, atMicros = 45 * SECOND)
        val judged = judge(reps(), listOf(absurd))
        judged.set.detectedLoadKg.shouldBeNull()
        judged.set.discsRead shouldBe StrengthDoubtValues.encodeDiscs(absurd.leftKg, absurd.rightKg)
        judged.doubts shouldBe
            listOf(DoubtDraft(DoubtKind.LOAD, 0.9375, null, setOf(LoadDoubt.NOT_IN_INVENTORY), afterFirst))
    }

    // La tabla de la carga con «los mismos discos» (capa C2a, docs/04 §9.9), con el umbral de 0,95. La serie 0, de
    // barra, va de los 10 a los 30 s y se leyó a los 5 s (R0, 80 kg seguros, con 0,97); la serie 1 empieza al
    // minuto, y su lectura, a los 45 s, dice cuánto confía el PC en que la pila no cambió desde R0.
    val carryConfig = config(loadThreshold = 0.95)
    val r0 = thickness(listOf(20.0, 10.0), atMicros = 5 * SECOND, confidence = 0.97)

    fun barSet(
        loadKg: Double? = 80.0,
        loadOrigin: LoadOrigin = LoadOrigin.DETECTED,
    ): StrengthSetRecord =
        set(0, loadKg = loadKg, loadOrigin = loadOrigin, startMicros = 10 * SECOND, endMicros = 30 * SECOND)
            .copy(loadConfidence = r0.confidence)

    fun carry(
        reading: LoadReading,
        previous: StrengthSetRecord? = barSet(),
    ): SetJudgement = judge(
        reps(),
        readings = listOf(r0, reading),
        previousSets = listOfNotNull(previous),
        orderIndex = if (previous == null) 0 else 1,
        config = carryConfig,
    )

    fun same(confidence: Double): PreviousReading = PreviousReading(atMicros = 5 * SECOND, sameConfidence = confidence)

    fun at45(
        side: List<Double>,
        confidence: Double,
        previous: PreviousReading?,
        alternatives: List<LoadAlternative> = emptyList(),
    ): LoadReading = thickness(side, 45 * SECOND, confidence, previous, alternatives)

    "1: sin serie de barra anterior, lo que diga la lectura, como siempre" {
        val judged = carry(at45(listOf(20.0, 10.0), 0.5, same(0.99)), previous = null)
        judged.set.loadOrigin shouldBe LoadOrigin.UNMEASURED
        judged.doubts.single().loadReasons shouldBe setOf(LoadDoubt.LOW_CONFIDENCE)
        judged.doubts.single().loadHints shouldBe LoadHints(emptyList(), previousSetKg = null, previousSetNumber = null)
    }

    "2: leída y sin arrastre posible, detectada aunque la anterior llevara otra carga" {
        val judged = carry(at45(listOf(20.0, 15.0), 0.97, same(0.40)))
        judged.set.loadOrigin shouldBe LoadOrigin.DETECTED
        judged.set.loadKg shouldBe 90.0
        judged.doubts.shouldBeEmpty()
    }

    "3: leída, con arrastre posible y la anterior con la misma carga o sin ninguna: manda la lectura propia" {
        val equal = carry(at45(listOf(20.0, 10.0), 0.97, same(0.99)))
        equal.set.loadOrigin shouldBe LoadOrigin.DETECTED
        equal.set.loadKg shouldBe 80.0
        equal.set.loadConfidence shouldBe 0.97
        val unknown = carry(at45(listOf(20.0, 15.0), 0.97, same(0.99)), barSet(null, LoadOrigin.UNMEASURED))
        unknown.set.loadOrigin shouldBe LoadOrigin.DETECTED
        unknown.set.loadKg shouldBe 90.0
    }

    "4: leída, con arrastre posible y la anterior con otra carga: las dos afirmaciones chocan, y se pregunta" {
        val judged = carry(at45(listOf(20.0, 15.0), 0.97, same(0.99)))
        judged.set.loadOrigin shouldBe LoadOrigin.UNMEASURED
        judged.set.loadKg.shouldBeNull()
        judged.set.detectedLoadKg shouldBe 90.0
        judged.doubts shouldBe listOf(
            DoubtDraft(
                kind = DoubtKind.LOAD,
                confidence = 0.97,
                detected = "90",
                loadReasons = setOf(LoadDoubt.CONTRADICTS_PREVIOUS),
                loadHints = LoadHints(emptyList(), previousSetKg = 80.0, previousSetNumber = 1),
            ),
        )
    }

    "5: dudosa, con arrastre posible y la puerta abierta: los discos de la anterior, sin preguntar" {
        val judged = carry(at45(listOf(20.0, 10.0), 0.5, same(0.99)))
        judged.doubts.shouldBeEmpty()
        judged.set.loadOrigin shouldBe LoadOrigin.CARRIED
        judged.set.loadKg shouldBe 80.0
        judged.set.detectedLoadKg shouldBe 80.0
        withClue("la confianza es la del arrastre —la de la carga de la anterior por el camino—, no la de la lectura") {
            judged.set.loadConfidence.shouldNotBeNull() shouldBe (0.97 * 0.99 plusOrMinus 1e-9)
        }
        judged.set.discsRead shouldBe "20+10|20+10"
        withClue("con la anterior por confirmar, también arrastrada, y sin número hasta que se conteste") {
            val pending = carry(at45(listOf(20.0, 10.0), 0.5, same(0.99)), barSet(null, LoadOrigin.UNMEASURED))
            pending.set.loadOrigin shouldBe LoadOrigin.CARRIED
            pending.set.loadKg.shouldBeNull()
            pending.doubts.shouldBeEmpty()
        }
    }

    "6: dudosa, con arrastre posible y la puerta cerrada: ni lo leído ni sus alternativas son la anterior" {
        val judged = carry(at45(listOf(20.0, 15.0), 0.5, same(0.99)))
        judged.set.loadOrigin shouldBe LoadOrigin.UNMEASURED
        judged.doubts.single().loadReasons shouldBe setOf(LoadDoubt.LOW_CONFIDENCE, LoadDoubt.CONTRADICTS_PREVIOUS)
        judged.doubts.single().detected shouldBe "90"
    }

    "la puerta en el otro sentido: una alternativa con la carga de la anterior la abre, y sin método no se mira" {
        val possible = carry(at45(listOf(20.0, 15.0), 0.5, same(0.99), listOf(alternative(listOf(20.0, 10.0), 0.3))))
        possible.set.loadOrigin shouldBe LoadOrigin.CARRIED
        possible.set.loadKg shouldBe 80.0
        possible.set.detectedLoadKg shouldBe 90.0
        val byColor = at45(listOf(20.0, 15.0), 0.5, same(0.99)).copy(method = null, referenceCardVisible = true)
        carry(byColor).set.loadOrigin shouldBe LoadOrigin.CARRIED
        withClue("ni sin ningún lado leído: no hay medida propia que lo descarte") {
            carry(at45(listOf(20.0, 15.0), 0.5, same(0.99)).copy(leftKg = null, rightKg = null))
                .set.loadOrigin shouldBe LoadOrigin.CARRIED
        }
    }

    "7: dudosa y sin arrastre posible —un toque, un previous nulo o una lectura que no está—: como siempre" {
        listOf(
            "un toque" to at45(listOf(20.0, 10.0), 0.5, same(0.40)),
            "sin comparar" to at45(listOf(20.0, 10.0), 0.5, previous = null),
            "una lectura que no está" to
                at45(listOf(20.0, 10.0), 0.5, PreviousReading(atMicros = 6 * SECOND, sameConfidence = 0.99)),
        ).forEach { (case, reading) ->
            withClue(case) {
                val judged = carry(reading)
                judged.set.loadOrigin shouldBe LoadOrigin.UNMEASURED
                judged.doubts.single().loadReasons shouldBe setOf(LoadDoubt.LOW_CONFIDENCE)
                judged.doubts.single().loadHints shouldBe
                    LoadHints(emptyList(), previousSetKg = 80.0, previousSetNumber = 1)
            }
        }
    }

    "las pistas de una duda: las alternativas del PC por probabilidad, sin lo que ya se propone, y la anterior" {
        val alternatives = listOf(alternative(listOf(10.0, 5.0), 0.3), alternative(listOf(20.0, 5.0), 0.1))
        val judged = carry(at45(listOf(20.0), 0.5, same(0.40), alternatives))
        judged.doubts.single().detected shouldBe "60"
        judged.doubts.single().loadHints shouldBe
            LoadHints(alternativesKg = listOf(50.0, 70.0), previousSetKg = 80.0, previousSetNumber = 1)
    }

    "una racha de arrastradas cuenta todos sus saltos y la confianza de la raíz: al bajar del umbral, se pregunta" {
        // Un 5×5 con los mismos discos: la 0 leída con 0,96, y cada una de las demás dudosa, con «los mismos discos»
        // de 0,99 con la anterior. Cada salto suelto llega al umbral; la racha entera, no.
        val readings = List(5) { k ->
            thickness(
                side = listOf(20.0, 10.0),
                atMicros = (60L * k + 5) * SECOND,
                confidence = if (k == 0) 0.96 else 0.5,
                previous = if (k == 0) null else PreviousReading((60L * (k - 1) + 5) * SECOND, 0.99),
            )
        }

        fun session(root: (StrengthSetRecord) -> StrengthSetRecord): List<StrengthSetRecord> {
            val sets = ArrayList<StrengthSetRecord>()
            repeat(5) { k ->
                val reps = List(5) { r -> rep((60L * k + 10) * SECOND + r * 3 * SECOND) }
                val judged = SetJudge.judge("s1-$k", "s1", k, reps, sets, readings, carryConfig).set
                sets += if (k == 0) root(judged) else judged
            }
            return sets
        }

        val read = session { it }
        read.map { it.loadOrigin } shouldBe listOf(
            LoadOrigin.DETECTED,
            LoadOrigin.CARRIED,
            LoadOrigin.UNMEASURED,
            LoadOrigin.CARRIED,
            LoadOrigin.CARRIED,
        )
        withClue("la 1: 0,96 × 0,99, en el umbral") {
            read[1].loadKg shouldBe 80.0
            read[1].loadConfidence.shouldNotBeNull() shouldBe (0.96 * 0.99 plusOrMinus 1e-9)
        }
        withClue("la 2: 0,96 × 0,99², por debajo, así que su lectura dudosa se pregunta, como siempre") {
            read[2].loadKg.shouldBeNull()
            read[2].detectedLoadKg shouldBe 80.0
        }
        withClue("y las que siguen arrastran de la 2, que está por confirmar: sin número hasta que se conteste") {
            read.drop(3).map { it.loadKg } shouldBe listOf(null, null)
        }
        withClue("con la raíz confirmada por el usuario, la suya vale 1: el 0,99⁴ de la 4 aún llega") {
            val confirmed = session { it.copy(loadOrigin = LoadOrigin.CONFIRMED) }
            confirmed.drop(1).map { it.loadOrigin }.distinct() shouldBe listOf(LoadOrigin.CARRIED)
            confirmed.drop(1).map { it.loadKg }.distinct() shouldBe listOf(80.0)
            confirmed[4].loadConfidence.shouldNotBeNull() shouldBe (0.99 * 0.99 * 0.99 * 0.99 plusOrMinus 1e-9)
        }
    }

    "unas dominadas o lo que no era una serie en medio se saltan: la anterior de barra es la de antes" {
        listOf(
            set(1, exercise = pullUp, loadKg = null, loadOrigin = LoadOrigin.BODY_WEIGHT),
            set(1, exercise = null, exerciseOrigin = FieldOrigin.CORRECTED),
        ).forEach { between ->
            withClue(between) {
                val middle = between.copy(startMicros = 35 * SECOND, endMicros = 40 * SECOND)
                val reading = thickness(listOf(20.0, 10.0), 50 * SECOND, 0.5, same(0.99))
                val judged = judge(
                    reps(),
                    readings = listOf(r0, reading),
                    previousSets = listOf(barSet(), middle),
                    orderIndex = 2,
                    config = carryConfig,
                )
                judged.set.loadOrigin shouldBe LoadOrigin.CARRIED
                judged.set.loadKg shouldBe 80.0
            }
        }
    }

    "una serie sin reps, con las reps desordenadas o con series de otra sesión, se rechaza" {
        shouldThrow<IllegalArgumentException> { judge(emptyList()) }
        shouldThrow<IllegalArgumentException> { judge(reps().reversed()) }
        shouldThrow<IllegalArgumentException> { judge(reps(), previousSets = listOf(set(0, sessionId = "otra"))) }
    }

    "una duda imposible no se construye" {
        DoubtDraft(DoubtKind.LOAD, null, null, setOf(LoadDoubt.NO_READING)).detected.shouldBeNull()
        DoubtDraft(DoubtKind.EXERCISE, 1.0, "PULL_UP", emptySet()).confidence shouldBe 1.0
        shouldThrow<IllegalArgumentException> { DoubtDraft(DoubtKind.REPS, 1.5, "5", emptySet()) }
        shouldThrow<IllegalArgumentException> { DoubtDraft(DoubtKind.REPS, Double.NaN, "5", emptySet()) }
        // lo detectado, en la forma de su clase: unas reps no son «05» ni un ejercicio
        shouldThrow<IllegalArgumentException> { DoubtDraft(DoubtKind.REPS, 0.5, "05", emptySet()) }
        shouldThrow<IllegalArgumentException> { DoubtDraft(DoubtKind.REPS, 0.5, "SQUAT", emptySet()) }
        shouldThrow<IllegalArgumentException> {
            DoubtDraft(DoubtKind.EXERCISE, 0.5, StrengthDoubtValues.NONE, emptySet())
        }
        // las razones, solo en la carga, y la carga siempre con alguna
        shouldThrow<IllegalArgumentException> {
            DoubtDraft(DoubtKind.REPS, 0.5, "5", setOf(LoadDoubt.LOW_CONFIDENCE))
        }
        shouldThrow<IllegalArgumentException> { DoubtDraft(DoubtKind.LOAD, null, null, emptySet()) }
    }

    "una serie sin dudas tiene sus campos detectados, y con dudas, sin confirmar o sin medir justo los de sus dudas" {
        // y de todas: sin dudas, con cada una de las tres y con el peso corporal (lo cuentan las dos últimas líneas)
        val seen = mutableMapOf<String, Int>()
        checkAll(judgeCases) { case ->
            val judged = case.judge()
            val kinds = judged.doubts.map { it.kind }
            val tags = kinds.map { it.name } + listOfNotNull(
                "NONE".takeIf { kinds.isEmpty() },
                "BODY_WEIGHT".takeIf { judged.set.loadOrigin == LoadOrigin.BODY_WEIGHT },
            )
            tags.forEach { seen[it] = (seen[it] ?: 0) + 1 }
            withClue(judged) {
                kinds shouldBe listOf(DoubtKind.EXERCISE, DoubtKind.REPS, DoubtKind.LOAD).filter { it in kinds }
                judged.set.exerciseOrigin shouldBe
                    if (DoubtKind.EXERCISE in kinds) FieldOrigin.UNCONFIRMED else FieldOrigin.DETECTED
                judged.set.repCountOrigin shouldBe
                    if (DoubtKind.REPS in kinds) FieldOrigin.UNCONFIRMED else FieldOrigin.DETECTED
                judged.set.loadOrigin shouldBe when {
                    DoubtKind.LOAD in kinds -> LoadOrigin.UNMEASURED
                    judged.set.exercise == pullUp -> LoadOrigin.BODY_WEIGHT
                    else -> LoadOrigin.DETECTED
                }
            }
        }
        val expected = DoubtKind.entries.map { it.name } + listOf("NONE", "BODY_WEIGHT")
        expected.forEach { tag -> withClue(tag) { (seen[tag] ?: 0) shouldBeGreaterThan 0 } }
    }

    "las dudas son las de los veredictos del motor, por el camino del ejercicio que salió" {
        checkAll(judgeCases) { case ->
            val judged = case.judge()
            val kinds = judged.doubts.map { it.kind }
            val exercise = ExerciseVerdicts.of(case.reps, case.config.exerciseDoubtThreshold)
            (DoubtKind.EXERCISE in kinds) shouldBe exercise.doubtful
            (DoubtKind.REPS in kinds) shouldBe RepCountVerdicts.of(case.reps, case.config.repDoubtThreshold).doubtful
            val config = case.config
            val previousEnd = case.previousSets.lastOrNull { !StrengthTotals.isNotASet(it) }?.endMicros
            val reading = LoadForSet.readingFor(case.readings, case.reps.first().startMicros, previousEnd)
            val load = LoadRules.verdict(reading, config.discs, config.barWeightKg, config.loadDoubtThreshold)
            (DoubtKind.LOAD in kinds) shouldBe (exercise.exercise != pullUp && load is LoadVerdict.Doubtful)
        }
    }

    "lo que propone cada duda es lo que la fila dice que se detectó, con su misma confianza" {
        checkAll(judgeCases) { case ->
            val (set, doubts) = case.judge()
            for (doubt in doubts) {
                when (doubt.kind) {
                    DoubtKind.EXERCISE -> {
                        doubt.detected shouldBe set.exercise?.name
                        doubt.confidence shouldBe set.exerciseConfidence
                    }
                    DoubtKind.REPS -> {
                        doubt.detected shouldBe StrengthDoubtValues.encodeReps(set.detectedRepCount)
                        doubt.confidence shouldBe set.repCountConfidence
                    }
                    DoubtKind.LOAD -> {
                        doubt.detected shouldBe set.detectedLoadKg?.let(StrengthDoubtValues::encodeLoad)
                        doubt.confidence shouldBe set.loadConfidence
                    }
                }
            }
        }
    }

    "la fila cuenta todas las reps, va de la primera a la última, y solo una carga leída tiene número" {
        checkAll(judgeCases) { case ->
            val set = case.judge().set
            set.detectedRepCount shouldBe case.reps.size
            set.repCount shouldBe case.reps.size
            set.startMicros shouldBe case.reps.first().startMicros
            set.endMicros shouldBe case.reps.last().endMicros
            set.clipName.shouldBeNull()
            set.clipSha256.shouldBeNull()
            when (set.loadOrigin) {
                LoadOrigin.DETECTED -> {
                    set.loadKg.shouldNotBeNull()
                    set.loadKg shouldBe set.detectedLoadKg
                    set.discsRead.shouldNotBeNull()
                }
                LoadOrigin.BODY_WEIGHT -> {
                    listOf(set.loadKg, set.detectedLoadKg, set.loadConfidence).forEach { it.shouldBeNull() }
                    set.discsRead.shouldBeNull()
                }
                else -> set.loadKg.shouldBeNull()
            }
        }
    }
})
