package app.lectio.feature.strength

import app.lectio.core.model.DiscSpec
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthExercise
import app.lectio.domain.strength.LiveDoubt
import app.lectio.domain.strength.LivePhase
import app.lectio.domain.strength.LiveSignal
import app.lectio.domain.strength.LiveView
import app.lectio.engine.strength.LoadDoubt
import app.lectio.engine.strength.LoadHints
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * Lo que «Grabando» y «Sesión terminada» pintan de la sesión en vivo (contrato de la capa D, §6; G817), sin Compose:
 * ningún número sin su origen, lo dudoso «por confirmar» o «sin confirmar», «N completas» solo de lo medido, el
 * descanso con el reloj de la grabación, las respuestas de la maqueta «La duda», y los pitidos sin ráfagas.
 */
class LivePanelsTest : StringSpec({

    "sin análisis: sin PC, o con un PC enlazado que todavía no cuenta" {
        LivePanels.panel(liveView(LivePhase.NoDetection, linkDown = true), null, null) shouldBe
            LivePanel.NoCount(pcConnected = false)
        LivePanels.panel(liveView(LivePhase.NoDetection), null, null) shouldBe LivePanel.NoCount(pcConnected = true)
        LivePanels.panel(liveView(LivePhase.Waiting), null, null) shouldBe LivePanel.Waiting
    }

    "en serie: el recuento en curso, el ejercicio y la carga leída en los discos" {
        val inSet = LivePhase.InSet(
            orderIndex = 2,
            reps = listOf(rep(0).rep, rep(3 * SECOND).rep),
            provisional = setRecord(),
            loadReasons = emptySet(),
        )

        LivePanels.panel(liveView(inSet), null, null) shouldBe LivePanel.InSet(
            number = 3,
            exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
            reps = 2,
            load = LoadView.Read(100.0),
        )
    }

    "una carga dudosa en serie está por confirmar, con lo que vio el PC si vio algo, y nunca leída" {
        val seen = setRecord(loadKg = null, loadOrigin = LoadOrigin.UNMEASURED, detectedLoadKg = 100.0)
        val nothing = setRecord(loadKg = null, loadOrigin = LoadOrigin.UNMEASURED, detectedLoadKg = null)

        LiveLoads.provisional(seen, null, listOf(seen), emptySet()) shouldBe LoadView.ToConfirm(100.0)
        LiveLoads.provisional(nothing, null, listOf(nothing), emptySet()) shouldBe LoadView.ToConfirm(null)
        withClue("cerrada y sin contestar, sin medir: no un número") {
            LiveLoads.closed(seen, null, listOf(seen), emptySet()) shouldBe LoadView.Unmeasured
        }
    }

    "en dominadas la carga es el peso corporal vigente, o «sin introducir»" {
        val pullUps = setRecord(
            exercise = StrengthExercise.PULL_UP,
            loadKg = null,
            loadOrigin = LoadOrigin.BODY_WEIGHT,
            detectedLoadKg = null,
        )
        val bodyWeight = liveView(LivePhase.Waiting, bodyWeightKg = 72.5).bodyWeight
        LiveLoads.provisional(pullUps, bodyWeight, listOf(pullUps), emptySet()) shouldBe LoadView.BodyWeight(72.5)
        LiveLoads.closed(pullUps, null, listOf(pullUps), emptySet()) shouldBe LoadView.BodyWeight(null)
    }

    "en el descanso: completas solo si se midieron las dos marcas, y nunca de unas reps sin confirmar" {
        val pullUps = setRecord(exercise = StrengthExercise.PULL_UP, reps = 8, loadOrigin = LoadOrigin.BODY_WEIGHT)
        val measured = liveView(rest(pullUps, repRecords(pullUps.id, 8, fullUntil = 6)))
        val squat = setRecord()
        val frontal = liveView(rest(squat, repRecords(squat.id, 5, bottomReached = null)))
        val doubtful = setRecord(repOrigin = FieldOrigin.UNCONFIRMED)
        val unconfirmed = liveView(rest(doubtful))

        (LivePanels.panel(measured, null, null) as LivePanel.Rest).set.fullRange shouldBe 6
        withClue("de frente no se mide la profundidad de la sentadilla: no se dice nada") {
            (LivePanels.panel(frontal, null, null) as LivePanel.Rest).set.fullRange.shouldBeNull()
        }
        val rest = LivePanels.panel(unconfirmed, null, null) as LivePanel.Rest
        rest.set.repsUnconfirmed shouldBe true
        rest.set.fullRange.shouldBeNull()
    }

    "el descanso corre con el reloj de la grabación desde el fin de la última rep, con la pausa congelada" {
        val view = liveView(rest(setRecord()))

        (LivePanels.panel(view, 118 * SECOND, null) as LivePanel.Rest).restMicros shouldBe 102 * SECOND
        (LivePanels.panel(view, null, null) as LivePanel.Rest).restMicros.shouldBeNull()
        withClue("el reloj de la grabación va un poco por detrás del vídeo: nunca un descanso negativo") {
            (LivePanels.panel(view, 15 * SECOND, null) as LivePanel.Rest).restMicros shouldBe 0
        }
        val paused = view.copy(config = CONFIG.copy(setClosingPauseMillis = 12_500))
        (LivePanels.panel(paused, null, null) as LivePanel.Rest).pauseMillis shouldBe 12_500
    }

    "la duda de las reps: una menos, lo que contó el PC y una más, y «Otra»" {
        val doubt = liveDoubt(doubtRecord(DoubtKind.REPS, "5"))
        val question = rested(doubt)

        question.seen shouldBe Seen.Reps(5)
        question.options.map { it.answer } shouldContainExactly listOf("4", "5", "6", null)
        question.options.map { it.mark } shouldContainExactly listOf(null, OptionMark.COUNTED, null, null)
        question.ordinal shouldBe 1
        question.maxRestDoubts shouldBe CONFIG.maxRestDoubts
        withClue("el rótulo lleva el ejercicio de la serie: no es lo que se pregunta") {
            question.exercise shouldBe ExerciseView(StrengthExercise.SQUAT, unconfirmed = false)
        }
    }

    "la duda de la carga: lo que vio el PC, las posibles de al lado con los discos congelados y «Otra»" {
        val reasons = setOf(LoadDoubt.SIDE_UNREADABLE)
        val seen = rested(liveDoubt(doubtRecord(DoubtKind.LOAD, "100"), reasons))
        val top = rested(liveDoubt(doubtRecord(DoubtKind.LOAD, "120")))
        val nothing = rested(liveDoubt(doubtRecord(DoubtKind.LOAD, null)))

        seen.options.map { it.answer } shouldContainExactly listOf("100", "90", "110", null)
        seen.options.first().mark shouldBe OptionMark.SEEN
        seen.options.last().label shouldBe OptionLabel.Other(withUnmeasured = true)
        seen.loadReasons shouldBe reasons
        withClue("con los discos del usuario no se llega a 130: no se propone") {
            top.options.map { it.answer } shouldContainExactly listOf("120", "110", null)
        }
        withClue("sin nada que proponer, elegirla entre las posibles o «sin medir»") {
            nothing.seen shouldBe Seen.Nothing
            nothing.options.map { it.answer } shouldContainExactly listOf(null, StrengthDoubtValues.UNMEASURED)
            nothing.options.first().label shouldBe OptionLabel.Choose
        }
    }

    "la carga con pistas: lo visto, «también posible» y «como en la serie N», por kg; sin pistas, las de antes" {
        val doubt = doubtRecord(DoubtKind.LOAD, "60")
        val hints = LoadHints(alternativesKg = listOf(50.0, 70.0), previousSetKg = 80.0, previousSetNumber = 2)
        val hinted = rested(liveDoubt(doubt, setOf(LoadDoubt.LOW_CONFIDENCE), hints = hints))

        withClue("la primera alternativa y la de la serie anterior ganan a la segunda y a las vecinas; van por kg") {
            hinted.options.map { it.answer } shouldContainExactly listOf("60", "50", "80", null)
            hinted.options.map { it.mark } shouldContainExactly
                listOf(OptionMark.SEEN, OptionMark.ALTERNATIVE, OptionMark.PREVIOUS, null)
        }
        hinted.loadHints shouldBe hints
        withClue("sin pistas —tras la pasada del fichero o leída de la base—, lo visto y las vecinas, como antes") {
            rested(liveDoubt(doubt)).options.map { it.answer } shouldContainExactly listOf("60", "50", "70", null)
        }
        withClue("sin nada visto: la de la serie anterior, «Elegir» y «Sin medir»") {
            val nothing = rested(liveDoubt(doubtRecord(DoubtKind.LOAD, null), hints = hints))
            nothing.options.map { it.answer } shouldContainExactly listOf("80", null, StrengthDoubtValues.UNMEASURED)
            nothing.options.first().mark shouldBe OptionMark.PREVIOUS
        }
    }

    "una arrastrada dice de qué serie viene; sin carga, «por confirmar» o «sin medir» según la duda de esa serie" {
        val root = setRecord(id = "raiz", orderIndex = 0, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED)
        val pullUps = setRecord(
            id = "dominadas",
            orderIndex = 1,
            exercise = StrengthExercise.PULL_UP,
            loadKg = null,
            loadOrigin = LoadOrigin.BODY_WEIGHT,
        )
        val carried = setRecord(id = "arrastrada", orderIndex = 2, loadKg = null, loadOrigin = LoadOrigin.CARRIED)
        val sets = listOf(root, pullUps, carried)

        LiveLoads.closed(carried, null, sets, pendingLoadSetIds = setOf(root.id)) shouldBe
            LoadView.CarriedWithoutLoad(fromSetNumber = 1, final = false)
        withClue("la raíz sin pregunta pendiente quedó sin medir: lo dice su duda, igual en serie que cerrada") {
            LiveLoads.closed(carried, null, sets, emptySet()) shouldBe LoadView.CarriedWithoutLoad(1, final = true)
            LiveLoads.provisional(carried, null, sets, emptySet()) shouldBe LoadView.CarriedWithoutLoad(1, final = true)
        }
        val known = carried.copy(loadKg = 80.0)
        LiveLoads.closed(known, null, sets, emptySet()) shouldBe LoadView.Carried(80.0, fromSetNumber = 1)
        withClue("sin las demás series, como mientras se graba, no se dice de qué número viene") {
            LiveLoads.closed(known, null, listOf(known), emptySet()) shouldBe LoadView.Carried(80.0, null)
        }
        withClue("al corregir la carga de la raíz, la pregunta dice qué series cambian con ella") {
            val open = Overlay.Correction(root.id, DoubtKind.LOAD, reps = 5)
            LivePanels.correction(root, open, CONFIG, sets).carriedNumbers shouldContainExactly listOf(3)
        }
    }

    "en el descanso, la duda de la raíz que se vuelve a preguntar: con su número, y las series que cuelgan de ella" {
        val carried = setRecord(orderIndex = 2, loadKg = null, loadOrigin = LoadOrigin.CARRIED)
        val rootDoubt = liveDoubt(doubtRecord(DoubtKind.LOAD, "60", setId = "raiz"), alsoFor = listOf(3))
            .copy(setNumber = 2)

        val question = (LivePanels.panel(liveView(rest(carried, doubt = rootDoubt)), null, null) as LivePanel.Rest)
            .question.shouldBeInstanceOf<Question.Doubt>()
        withClue("la raíz no es la serie del descanso: su número lo trae la duda, no el del descanso (3)") {
            question.number shouldBe 2
        }
        question.exercise shouldBe ExerciseView(StrengthExercise.SQUAT, unconfirmed = false)
        question.alsoForSetNumbers shouldContainExactly listOf(3)
    }

    "las listas de números: «2», «2 y 3», «2, 3, 4 y 5», con la pareja al final y la coma delante" {
        val pair = { first: String, second: String -> "$first y $second" }
        val more = { item: String, rest: String -> "$item, $rest" }

        joinedList(listOf("2"), pair, more) shouldBe "2"
        joinedList(listOf("2", "3"), pair, more) shouldBe "2 y 3"
        joinedList(listOf("2", "3", "4", "5"), pair, more) shouldBe "2, 3, 4 y 5"
    }

    "la duda del ejercicio: los tres y «Ninguno: no era una serie», con lo que vio el PC señalado" {
        val seen = rested(liveDoubt(doubtRecord(DoubtKind.EXERCISE, "PULL_UP")))
        val nothing = rested(liveDoubt(doubtRecord(DoubtKind.EXERCISE, null)))

        seen.options.map { it.answer } shouldContainExactly listOf("BENCH_PRESS", "SQUAT", "PULL_UP", "NONE")
        seen.options.map { it.mark } shouldContainExactly listOf(null, null, OptionMark.SEEN, null)
        nothing.options.map { it.mark } shouldContainExactly listOf(null, null, null, null)
        withClue("el rótulo no lleva el ejercicio: es lo que se pregunta") { seen.exercise.shouldBeNull() }
    }

    "«Otra» abre el selector de su duda: las reps en lo que contó el PC, las cargas que permite el inventario" {
        val reps = liveDoubt(doubtRecord(DoubtKind.REPS, "5"))
        val loads = liveDoubt(doubtRecord(DoubtKind.LOAD, "100"))

        rested(reps, LivePanels.other(rested(reps))).picker shouldBe Picker.Reps(5)
        val picker = rested(loads, LivePanels.other(rested(loads))).picker.shouldBeInstanceOf<Picker.Loads>()
        picker.loads shouldContainExactly (2..12).map { it * 10.0 }
        picker.marked shouldBe 100.0
        withClue("el de otra duda no se abre en esta") {
            rested(reps, Overlay.Other("otra", 3)).picker.shouldBeNull()
        }
    }

    "el selector de reps no baja de 0 ni pasa de 99, y «Volver» deshace un paso" {
        Overlays.step(Overlay.Other("d", 0), -1) shouldBe Overlay.Other("d", 0)
        Overlays.step(Overlay.Other("d", MAX_REPS), 1) shouldBe Overlay.Other("d", MAX_REPS)
        Overlays.back(Overlay.Correction("s", DoubtKind.REPS, 5)) shouldBe Overlay.Correction("s", null, 5)
        Overlays.back(Overlay.Correction("s", null, 5)).shouldBeNull()
        Overlays.back(Overlay.Other("d", 5)).shouldBeNull()
    }

    "«Corregir esta serie»: solo sin duda delante, y sin la carga en dominadas" {
        val pullUps = setRecord(exercise = StrengthExercise.PULL_UP, loadKg = null, loadOrigin = LoadOrigin.BODY_WEIGHT)
        val open = Overlays.correcting(liveView(rest(pullUps))).shouldBeInstanceOf<Overlay.Correction>()
        val asking = liveView(rest(setRecord(), doubt = liveDoubt(doubtRecord(DoubtKind.REPS, "5"))))

        val question = (LivePanels.panel(liveView(rest(pullUps)), null, open) as LivePanel.Rest).question
        question.shouldBeInstanceOf<Question.Correction>().kinds shouldContainExactly
            listOf(DoubtKind.EXERCISE, DoubtKind.REPS)
        withClue("con una duda delante, se contesta la duda") { Overlays.correcting(asking).shouldBeNull() }
    }

    "al corregir, el ejercicio de ahora va señalado, las reps empiezan en las de la serie y la carga en la suya" {
        val view = liveView(rest(setRecord()))
        val open = Overlays.correcting(view).shouldBeInstanceOf<Overlay.Correction>()

        val exercise = corrected(view, Overlays.choose(open, DoubtKind.EXERCISE))
        exercise.options.map { it.mark } shouldContainExactly listOf(null, OptionMark.CURRENT, null, null)
        corrected(view, Overlays.choose(open, DoubtKind.REPS)).picker shouldBe Picker.Reps(5)
        corrected(view, Overlays.choose(open, DoubtKind.LOAD)).picker.shouldBeInstanceOf<Picker.Loads>()
            .marked shouldBe 100.0
    }

    "lo abierto se cierra cuando su duda ya no se pregunta o empieza la serie siguiente" {
        val doubt = liveDoubt(doubtRecord(DoubtKind.REPS, "5"))
        val asking = liveView(rest(setRecord(), doubt = doubt))
        val answered = liveView(rest(setRecord()))
        val next = liveView(LivePhase.InSet(3, listOf(rep(40 * SECOND).rep), setRecord(orderIndex = 3), emptySet()))
        val other = Overlay.Other(doubt.doubt.id, 5)
        val correcting = Overlay.Correction("serie", null, 5)

        LivePanels.keep(other, asking) shouldBe other
        LivePanels.keep(other, answered).shouldBeNull()
        LivePanels.keep(correcting, answered) shouldBe correcting
        LivePanels.keep(correcting, asking).shouldBeNull()
        LivePanels.keep(correcting, next).shouldBeNull()
    }

    "las cargas posibles: la barra más dos veces lo de un lado, con cada peso como mucho la mitad de veces" {
        LoadChoices.achievable(CONFIG) shouldContainExactly (2..12).map { it * 10.0 }
        val odd = listOf(DiscSpec(1.25, 3, colorName = "", colorArgb = null, diameterMm = null, thicknessMm = null))
        withClue("tres discos de 1,25 dan uno por lado: la carga es simétrica") {
            LoadChoices.achievable(20.0, odd) shouldContainExactly listOf(20.0, 22.5)
        }
        LoadChoices.around(85.0, LoadChoices.achievable(CONFIG)) shouldBe (80.0 to 90.0)
        LoadChoices.around(20.0, LoadChoices.achievable(CONFIG)) shouldBe (null to 30.0)
    }

    "un pitido corto por rep y uno doble por serie, y ninguno a más de 3 s del vídeo" {
        BeepRule.beepFor(LiveSignal.RepCounted(10 * SECOND), 12 * SECOND) shouldBe Beep.REP
        BeepRule.beepFor(LiveSignal.SetClosed(30 * SECOND), 30 * SECOND) shouldBe Beep.SET_CLOSED
        withClue("lo que trae una reconexión o el vaciado del final ya es tarde") {
            BeepRule.beepFor(LiveSignal.RepCounted(10 * SECOND), 13 * SECOND + 1).shouldBeNull()
        }
        BeepRule.beepFor(LiveSignal.RepCounted(10 * SECOND), 13 * SECOND) shouldBe Beep.REP
        withClue("sin vídeo empezado no hay con qué comparar") {
            BeepRule.beepFor(LiveSignal.RepCounted(0), null).shouldBeNull()
        }
    }
})

/** La pregunta del descanso de la serie de fábrica con [doubt] delante, y [overlay] abierto. */
private fun rested(
    doubt: LiveDoubt,
    overlay: Overlay? = null,
): Question.Doubt {
    val view = liveView(rest(setRecord(), doubt = doubt))
    return (LivePanels.panel(view, null, overlay) as LivePanel.Rest).question.shouldBeInstanceOf<Question.Doubt>()
}

/** La pregunta de «Corregir esta serie» con [overlay] abierto en [view]. */
private fun corrected(
    view: LiveView,
    overlay: Overlay?,
): Question.Correction =
    (LivePanels.panel(view, null, overlay) as LivePanel.Rest).question.shouldBeInstanceOf<Question.Correction>()
