package app.lectio.core.datastore

import app.lectio.core.model.DiscSpec
import app.lectio.core.model.StrengthDefinitions
import app.lectio.core.model.StrengthPreferences
import com.google.protobuf.CodedOutputStream
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.io.ByteArrayOutputStream

/**
 * La traducción de `strength_settings.pb` (docs/09 G702). Lo que se vigila, y lo que rompería si estuviera mal:
 * - **Que lo que `update` guarda vuelva igual.** Solo llegan al fichero ajustes coherentes, y para ellos la ida y la
 *   vuelta tienen que ser exactas: si no, el congelado de una sesión saldría de algo distinto de lo que se eligió.
 * - **Que ausente no sea 0.** El has-bit separa «no está» de «vale 0», y en un disco eso es la diferencia entre
 *   «sin medir» y una medida, o entre «sin fotografiar» y un color.
 * - **Que no se invente un disco**: el inventario vacío es el de fábrica, y un disco sin peso o sin cuenta no entra.
 *
 * Las pruebas de propiedad llevan su semilla explícita: en los módulos de Android no la fija el build, como en los de
 * JVM (CLAUDE.md: nada de aleatoriedad sin semilla).
 */
class StrengthSettingsMapperTest : StringSpec({
    "un Proto vacío da los valores de StrengthPreferences()" {
        StrengthSettingsMapper.toPreferences(StrengthSettings.getDefaultInstance()) shouldBe StrengthPreferences()
    }

    "ida y vuelta sin pérdidas de unos ajustes coherentes, con discos con y sin color ni medidas" {
        checkAll(seeded, COHERENT_PREFERENCES) { prefs ->
            StrengthSettingsMapper.toPreferences(StrengthSettingsMapper.toProto(prefs)) shouldBe prefs
        }
    }

    "lo que coherent() arreglaría va y vuelve tal cual: acotar es de quien lee y de quien guarda, no de la traducción" {
        checkAll(seeded, ANY_PREFERENCES) { prefs ->
            StrengthSettingsMapper.toPreferences(StrengthSettingsMapper.toProto(prefs)) shouldBe prefs
        }
    }

    "cada campo ausente toma el valor de StrengthPreferences(), y los demás se quedan como estaban" {
        val full = StrengthSettingsMapper.toProto(CUSTOM)
        val d = StrengthPreferences()

        fun absent(
            expected: StrengthPreferences,
            clear: StrengthSettings.Builder.() -> Unit,
        ) {
            withClue("el caso tiene que cambiar algo: si el campo valiera lo de fábrica, quitarlo no se notaría") {
                (expected == CUSTOM).shouldBeFalse()
            }
            StrengthSettingsMapper.toPreferences(full.toBuilder().apply(clear).build()) shouldBe expected
        }

        absent(CUSTOM.copy(setClosingPauseMillis = d.setClosingPauseMillis)) { clearSetClosingPauseMillis() }
        absent(CUSTOM.copy(exerciseDoubtThreshold = d.exerciseDoubtThreshold)) { clearExerciseDoubtThreshold() }
        absent(CUSTOM.copy(repDoubtThreshold = d.repDoubtThreshold)) { clearRepDoubtThreshold() }
        absent(CUSTOM.copy(loadDoubtThreshold = d.loadDoubtThreshold)) { clearLoadDoubtThresholdV2() }
        absent(CUSTOM.copy(maxRestDoubts = d.maxRestDoubts)) { clearMaxRestDoubts() }
        absent(CUSTOM.copy(reconciliationToleranceMillis = d.reconciliationToleranceMillis)) {
            clearReconciliationToleranceMillis()
        }
        absent(CUSTOM.copy(barWeightKg = d.barWeightKg)) { clearBarWeightKg() }
        absent(CUSTOM.copy(discs = d.discs)) { clearDiscs() }
        absent(CUSTOM.copy(bodyWeightValidityDays = d.bodyWeightValidityDays)) { clearBodyWeightValidityDays() }
        absent(CUSTOM.copy(oneRmFormulaId = d.oneRmFormulaId)) { clearOneRmFormulaId() }
        absent(CUSTOM.copy(videoLongSidePx = d.videoLongSidePx)) { clearVideoLongSidePx() }
        absent(CUSTOM.copy(videoShortSidePx = d.videoShortSidePx)) { clearVideoShortSidePx() }
        absent(CUSTOM.copy(videoFps = d.videoFps)) { clearVideoFps() }
        absent(CUSTOM.copy(videoBitrateBps = d.videoBitrateBps)) { clearVideoBitrateBps() }
    }

    "el umbral de la carga guardado en el 14 —el de la lectura por color— ya no se lee; el del 15, sí (capa C2a)" {
        // Lo que dejó escrito una versión de antes: el 14 a 0,80, como toProto lo escribía siempre. Va a mano, por
        // bytes, porque el 14 está reservado y el mensaje ya no lo nombra.
        val old = ByteArrayOutputStream().also { bytes ->
            CodedOutputStream.newInstance(bytes).apply {
                writeDouble(14, 0.80)
                flush()
            }
        }.toByteArray()

        withClue("sin el 15, el de fábrica: el 0,80 del 14 era otra escala") {
            StrengthSettingsMapper.toPreferences(StrengthSettings.parseFrom(old)).loadDoubtThreshold shouldBe
                StrengthPreferences().loadDoubtThreshold
        }
        withClue("con el 15, el suyo, aunque esté también el 14") {
            val both = StrengthSettings.parseFrom(old).toBuilder().setLoadDoubtThresholdV2(0.9).build()
            StrengthSettingsMapper.toPreferences(both).loadDoubtThreshold shouldBe 0.9
        }
        withClue("y el de fábrica de la lectura por el grosor es 0,95") {
            StrengthSettingsMapper.toPreferences(StrengthSettings.getDefaultInstance()).loadDoubtThreshold shouldBe 0.95
        }
    }

    "un tope de dudas guardado a 0 se lee como 0, y no como el de fábrica: todas se preguntan al terminar" {
        StrengthSettingsMapper.toPreferences(strengthSettings { maxRestDoubts = 0 }).maxRestDoubts shouldBe 0
    }

    "sin discos guardados, el inventario es el de fábrica" {
        val stored = strengthSettings { barWeightKg = 15.0 }

        val prefs = StrengthSettingsMapper.toPreferences(stored)

        prefs.discs shouldBe StrengthPreferences.DEFAULT_DISCS
        prefs.barWeightKg shouldBe 15.0
    }

    "un disco con solo su peso y su cuenta queda sin nombre, sin fotografiar y sin medir: ausente es null, no 0" {
        val stored = strengthSettings {
            discs += strengthDisc {
                weightKg = 20.0
                count = 2
            }
        }

        StrengthSettingsMapper.toPreferences(stored).discs shouldBe listOf(disc(20.0))
    }

    "un color, un diámetro y un grosor guardados a 0 se leen como 0: el has-bit dice que están" {
        // El 0 es el negro transparente, que es un color. Un diámetro de 0 no es una medida posible, pero
        // descartarla es de coherent(), que la pasa a null; la traducción no la juzga.
        val stored = strengthSettings {
            discs += strengthDisc {
                weightKg = 20.0
                count = 2
                colorArgb = 0
                diameterMm = 0
                thicknessMm = 0
            }
        }

        StrengthSettingsMapper.toPreferences(stored).discs shouldBe listOf(
            disc(20.0, argb = 0, diameter = 0, thickness = 0),
        )
    }

    "el color y las medidas de un disco se escriben solo si los hay, cada uno con su has-bit" {
        checkAll(seeded, Arb.int().orNull(), Arb.int().orNull(), Arb.int().orNull()) { argb, diameter, thickness ->
            val one = disc(20.0, argb = argb, diameter = diameter, thickness = thickness)
            val prefs = StrengthPreferences(discs = listOf(one))

            val stored = StrengthSettingsMapper.toProto(prefs).getDiscs(0)

            stored.hasColorArgb() shouldBe (argb != null)
            stored.hasDiameterMm() shouldBe (diameter != null)
            stored.hasThicknessMm() shouldBe (thickness != null)
            StrengthSettingsMapper.toPreferences(StrengthSettingsMapper.toProto(prefs)).discs shouldBe listOf(one)
        }
    }

    "toProto escribe todos los campos, también los de fábrica, y el peso, la cuenta y el nombre de cada disco" {
        val stored = StrengthSettingsMapper.toProto(StrengthPreferences())

        stored.hasSetClosingPauseMillis().shouldBeTrue()
        stored.hasExerciseDoubtThreshold().shouldBeTrue()
        stored.hasRepDoubtThreshold().shouldBeTrue()
        stored.hasLoadDoubtThresholdV2().shouldBeTrue()
        stored.hasMaxRestDoubts().shouldBeTrue()
        stored.hasReconciliationToleranceMillis().shouldBeTrue()
        stored.hasBarWeightKg().shouldBeTrue()
        stored.hasBodyWeightValidityDays().shouldBeTrue()
        stored.hasOneRmFormulaId().shouldBeTrue()
        stored.hasVideoLongSidePx().shouldBeTrue()
        stored.hasVideoShortSidePx().shouldBeTrue()
        stored.hasVideoFps().shouldBeTrue()
        stored.hasVideoBitrateBps().shouldBeTrue()
        withClue("el inventario de fábrica se escribe disco a disco, no como una lista vacía") {
            stored.discsCount shouldBe StrengthPreferences.DEFAULT_DISCS.size
        }
        stored.discsList.forEach { each ->
            each.hasWeightKg().shouldBeTrue()
            each.hasCount().shouldBeTrue()
            each.hasColorName().shouldBeTrue()
            withClue("los de fábrica no tienen color ni medidas, y lo que no hay no se escribe") {
                each.hasColorArgb().shouldBeFalse()
                each.hasDiameterMm().shouldBeFalse()
                each.hasThicknessMm().shouldBeFalse()
            }
        }
    }

    "un disco guardado sin peso o sin cuenta se descarta, y los demás se quedan en su orden" {
        // toProto no escribe nunca un disco así: solo puede llegar en un fichero que no salió de esta app.
        val stored = strengthSettings {
            discs += strengthDisc {
                weightKg = 20.0
                count = 2
                colorName = "azul"
            }
            discs += strengthDisc {
                count = 2
                colorName = "sin peso"
            }
            discs += strengthDisc {
                weightKg = 10.0
                colorName = "sin cuenta"
            }
            discs += strengthDisc {
                weightKg = 5.0
                count = 0
            }
        }

        withClue("una cuenta guardada a 0 está: «no tengo ninguno» es un dato, y el disco se queda") {
            StrengthSettingsMapper.toPreferences(stored).discs shouldBe listOf(
                disc(20.0, name = "azul"),
                disc(5.0, count = 0),
            )
        }
    }

    "si no queda ningún disco que leer, el inventario es el de fábrica, como si estuviera vacío" {
        val stored = strengthSettings {
            discs += strengthDisc { count = 2 }
            discs += strengthDisc { weightKg = 10.0 }
        }

        StrengthSettingsMapper.toPreferences(stored).discs shouldBe StrengthPreferences.DEFAULT_DISCS
    }
})

private val seeded = PropTestConfig(seed = 20_261_016)

private val BLUE = 0xFF1E88E5.toInt()

/**
 * Unos ajustes que difieren de los de fábrica en todos los campos, para que quitar cualquiera se note. Los tres
 * umbrales, además, distintos entre sí: una traducción que cruzara dos daría otro valor.
 */
private val CUSTOM = StrengthPreferences(
    setClosingPauseMillis = 20_000,
    exerciseDoubtThreshold = 0.9,
    repDoubtThreshold = 0.7,
    loadDoubtThreshold = 0.85,
    maxRestDoubts = 5,
    reconciliationToleranceMillis = 1_500,
    barWeightKg = 15.0,
    discs = listOf(
        disc(20.0, name = "azul", argb = BLUE, diameter = 450, thickness = 45),
        disc(2.5, count = 4),
    ),
    bodyWeightValidityDays = 14,
    // Una fórmula que la app no conoce: coherent() la devolvería a Epley, pero la traducción no la juzga.
    oneRmFormulaId = "brzycki_v1",
    videoLongSidePx = 1_280,
    videoShortSidePx = 720,
    videoFps = 60,
    videoBitrateBps = 12_000_000,
)

@Suppress("LongParameterList") // un parámetro por campo de DiscSpec, con nombre y valor por defecto
private fun disc(
    kg: Double,
    count: Int = 2,
    name: String = "",
    argb: Int? = null,
    diameter: Int? = null,
    thickness: Int? = null,
): DiscSpec = DiscSpec(
    weightKg = kg,
    count = count,
    colorName = name,
    colorArgb = argb,
    diameterMm = diameter,
    thicknessMm = thickness,
)

/** Nombres de color: vacíos, con espacios de sobra, con tildes y eñes, y cualquiera. */
private val NAMES: Arb<String> = Arb.choice(
    Arb.of("", "azul", "  rojo ", "verde agua", "ñandú"),
    Arb.string(0..12, "abcxyz ñáéíóú-"),
)

/** Un disco cerca de lo que hay en un gimnasio de casa, con pesos repetidos y fuera de rango a propósito. */
private val DISC: Arb<DiscSpec> = arbitrary {
    DiscSpec(
        weightKg = Arb.of(0.0, 1.25, 2.5, 5.0, 10.0, 15.0, 20.0, 25.0, 60.0).bind(),
        count = Arb.int(-1..10).bind(),
        colorName = NAMES.bind(),
        colorArgb = Arb.int().orNull().bind(),
        diameterMm = Arb.int(50..700).orNull().bind(),
        thicknessMm = Arb.int(0..150).orNull().bind(),
    )
}

/**
 * Unos ajustes coherentes: generados alrededor de sus límites y pasados por `coherent()`, que es lo único que
 * `update` deja llegar al fichero. Sin discos, o con todos fuera de rango, salen los de fábrica; los lados del vídeo
 * salen cruzados la mitad de las veces, y `coherent()` los ordena.
 */
private val COHERENT_PREFERENCES: Arb<StrengthPreferences> = arbitrary {
    StrengthPreferences(
        setClosingPauseMillis = Arb.int(0..70_000).bind(),
        exerciseDoubtThreshold = Arb.double(0.0..1.0).bind(),
        repDoubtThreshold = Arb.double(0.0..1.0).bind(),
        loadDoubtThreshold = Arb.double(0.0..1.0).bind(),
        maxRestDoubts = Arb.int(-1..12).bind(),
        reconciliationToleranceMillis = Arb.int(0..12_000).bind(),
        barWeightKg = Arb.double(0.0..50.0).bind(),
        discs = Arb.list(DISC, 0..6).bind(),
        bodyWeightValidityDays = Arb.int(0..70).bind(),
        oneRmFormulaId = Arb.of(StrengthDefinitions.EPLEY_V1, "brzycki_v1").bind(),
        videoLongSidePx = Arb.int(0..4_000).bind(),
        videoShortSidePx = Arb.int(0..4_000).bind(),
        videoFps = Arb.int(0..70).bind(),
        videoBitrateBps = Arb.int(0..50_000_000).bind(),
    ).coherent()
}

/** Un disco cualquiera, también uno que `coherent()` acotaría o descartaría: negativo, NaN o de cuenta imposible. */
private val ANY_DISC: Arb<DiscSpec> = arbitrary {
    DiscSpec(
        weightKg = Arb.double().bind(),
        count = Arb.int().bind(),
        colorName = NAMES.bind(),
        colorArgb = Arb.int().orNull().bind(),
        diameterMm = Arb.int().orNull().bind(),
        thicknessMm = Arb.int().orNull().bind(),
    )
}

/** Unos ajustes cualquiera, también fuera de `StrengthLimits`, y con algún disco: sin ninguno salen los de fábrica. */
private val ANY_PREFERENCES: Arb<StrengthPreferences> = arbitrary {
    StrengthPreferences(
        setClosingPauseMillis = Arb.int().bind(),
        exerciseDoubtThreshold = Arb.double().bind(),
        repDoubtThreshold = Arb.double().bind(),
        loadDoubtThreshold = Arb.double().bind(),
        maxRestDoubts = Arb.int().bind(),
        reconciliationToleranceMillis = Arb.int().bind(),
        barWeightKg = Arb.double().bind(),
        discs = Arb.list(ANY_DISC, 1..5).bind(),
        bodyWeightValidityDays = Arb.int().bind(),
        oneRmFormulaId = NAMES.bind(),
        videoLongSidePx = Arb.int().bind(),
        videoShortSidePx = Arb.int().bind(),
        videoFps = Arb.int().bind(),
        videoBitrateBps = Arb.int().bind(),
    )
}
