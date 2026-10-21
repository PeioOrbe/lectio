package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.shouldBeBetween
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

/**
 * Los ajustes de la fuerza (G759): lo que hace [StrengthPreferences.coherent] —acotar sin inventar— y que el
 * congelado de una sesión sale de los ajustes ya coherentes.
 */
class StrengthPreferencesTest : StringSpec({

    "de fábrica, los valores del encargo y el inventario del usuario sin colores" {
        val prefs = StrengthPreferences()
        prefs.setClosingPauseMillis shouldBe 15_000
        prefs.maxRestDoubts shouldBe 3
        prefs.reconciliationToleranceMillis shouldBe 2_000
        prefs.barWeightKg shouldBe 20.0
        prefs.bodyWeightValidityDays shouldBe 7
        prefs.oneRmFormulaId shouldBe StrengthDefinitions.EPLEY_V1
        prefs.discs.map { it.weightKg } shouldContainExactly listOf(20.0, 15.0, 10.0, 5.0)
        prefs.discs.forEach { disc ->
            disc.count shouldBe 2
            disc.colorArgb shouldBe null
            disc.diameterMm shouldBe null
        }
        prefs.coherent() shouldBe prefs
    }

    "coherent deja cada número dentro de su límite y es idempotente" {
        val arb = Arb.bind(
            Arb.int(-100_000..200_000),
            Arb.double(-5.0..5.0),
            Arb.double(-5.0..5.0),
            Arb.int(-5..50),
            Arb.int(-10_000..50_000),
            Arb.double(-10.0..100.0),
            Arb.int(-10..200),
            Arb.int(0..10_000),
            Arb.int(0..10_000),
            Arb.int(-5..200),
        ) { pause, repThreshold, loadThreshold, doubts, tolerance, bar, days, longSide, shortSide, fps ->
            StrengthPreferences(
                setClosingPauseMillis = pause,
                repDoubtThreshold = repThreshold,
                loadDoubtThreshold = loadThreshold,
                maxRestDoubts = doubts,
                reconciliationToleranceMillis = tolerance,
                barWeightKg = bar,
                bodyWeightValidityDays = days,
                videoLongSidePx = longSide,
                videoShortSidePx = shortSide,
                videoFps = fps,
            )
        }
        checkAll(arb) { prefs ->
            val coherent = prefs.coherent()
            coherent.setClosingPauseMillis shouldBeInRange StrengthLimits.SET_PAUSE_MILLIS
            coherent.exerciseDoubtThreshold.shouldBeBetween(0.50, 0.99, 0.0)
            coherent.repDoubtThreshold.shouldBeBetween(0.50, 0.99, 0.0)
            coherent.loadDoubtThreshold.shouldBeBetween(0.50, 0.99, 0.0)
            coherent.maxRestDoubts shouldBeInRange StrengthLimits.MAX_REST_DOUBTS
            coherent.reconciliationToleranceMillis shouldBeInRange StrengthLimits.RECONCILIATION_MILLIS
            coherent.barWeightKg.shouldBeBetween(5.0, 40.0, 0.0)
            coherent.bodyWeightValidityDays shouldBeInRange StrengthLimits.BODY_WEIGHT_VALIDITY_DAYS
            coherent.videoLongSidePx shouldBeInRange StrengthLimits.VIDEO_LONG_SIDE_PX
            coherent.videoShortSidePx shouldBeInRange StrengthLimits.VIDEO_SHORT_SIDE_PX
            withClue("el lado corto no puede ser mayor que el largo") {
                (coherent.videoShortSidePx <= coherent.videoLongSidePx) shouldBe true
            }
            coherent.videoFps shouldBeInRange StrengthLimits.VIDEO_FPS
            coherent.coherent() shouldBe coherent
        }
    }

    "dos lados del vídeo cruzados se ordenan y no se pierden" {
        val coherent = StrengthPreferences(videoLongSidePx = 1080, videoShortSidePx = 1920).coherent()
        coherent.videoLongSidePx shouldBe 1920
        coherent.videoShortSidePx shouldBe 1080
    }

    "un número que no es finito vuelve al de fábrica en vez de acotarse" {
        val coherent = StrengthPreferences(
            exerciseDoubtThreshold = Double.NaN,
            loadDoubtThreshold = Double.NEGATIVE_INFINITY,
            barWeightKg = Double.POSITIVE_INFINITY,
        ).coherent()
        coherent.exerciseDoubtThreshold shouldBe 0.80
        coherent.loadDoubtThreshold shouldBe 0.95
        coherent.barWeightKg shouldBe 20.0
    }

    "una medida de disco imposible pasa a null y no a la más cercana, y un inventario vacío vuelve al de fábrica" {
        val disc = DiscSpec(
            weightKg = 20.0,
            count = 2,
            colorName = "  azul ",
            colorArgb = 0x2B4C9B,
            diameterMm = 900,
            thicknessMm = 50,
        )
        val coherent = StrengthPreferences(discs = listOf(disc)).coherent()
        coherent.discs.single().let {
            it.diameterMm shouldBe null
            it.thicknessMm shouldBe 50
            it.colorName shouldBe "azul"
        }
        StrengthPreferences(discs = emptyList()).coherent().discs shouldBe StrengthPreferences.DEFAULT_DISCS
        StrengthPreferences(discs = listOf(disc.copy(weightKg = 0.0))).coherent().discs shouldBe
            StrengthPreferences.DEFAULT_DISCS
    }

    "dos discos del mismo peso se quedan en el primero" {
        val first = DiscSpec(20.0, 2, "azul", 1, null, null)
        val second = DiscSpec(20.0, 2, "rojo", 2, null, null)
        StrengthPreferences(discs = listOf(first, second)).coherent().discs shouldContainExactly listOf(first)
    }

    "las cuentas de discos se acotan de 0 a 8" {
        checkAll(Arb.list(Arb.int(-5..50), 1..4), Arb.string(0..6).orNull()) { counts, name ->
            val discs = counts.mapIndexed { i, count -> DiscSpec(5.0 * (i + 1), count, name ?: "", null, null, null) }
            StrengthPreferences(discs = discs).coherent().discs.forEach { disc ->
                withClue(disc) { disc.count shouldBeInRange 0..StrengthLimits.MAX_DISC_COUNT }
            }
        }
    }

    "una fórmula de 1RM desconocida vuelve a Epley" {
        StrengthPreferences(oneRmFormulaId = "brzycki_v9").coherent().oneRmFormulaId shouldBe
            StrengthDefinitions.EPLEY_V1
    }

    "el congelado sale de los ajustes ya coherentes y del vídeo que de verdad dio la cámara" {
        val capture = CaptureFormat(widthPx = 1080, heightPx = 1440, fps = 24, bitrateBps = 6_000_000, lens = "FRONT")
        val snapshot = StrengthPreferences(setClosingPauseMillis = 1, maxRestDoubts = 99).snapshot(capture)
        snapshot.setClosingPauseMillis shouldBe StrengthLimits.SET_PAUSE_MILLIS.first
        snapshot.maxRestDoubts shouldBe StrengthLimits.MAX_REST_DOUBTS.last
        snapshot.repDefinitionId shouldBe StrengthDefinitions.REP_V1
        snapshot.discs shouldBe StrengthPreferences.DEFAULT_DISCS
        // Lo pedido era 1920 × 1080 a 30 f/s; lo congelado es lo que dio la captura, de pie.
        snapshot.videoWidth shouldBe 1080
        snapshot.videoHeight shouldBe 1440
        snapshot.videoFps shouldBe 24
        snapshot.videoBitrateBps shouldBe 6_000_000
        snapshot.cameraLens shouldBe "FRONT"
    }
})
