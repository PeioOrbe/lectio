package app.lectio.feature.bookreader.tools

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Dónde se pone la barra de la selección ([ToolbarPlacement]), sin Android: **nunca sale de la pantalla**, se pone
 * encima de lo seleccionado si cabe y, si no, debajo con hueco para las asas; si no cabe a ningún lado, abajo del
 * todo. Las selecciones y las pantallas salen de un `Random` con semilla fija.
 */
class ToolbarPlacementTest : StringSpec({

    "la barra nunca sale de la pantalla ni de sus márgenes, si cabe en ella" {
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), Arb.long()) { seed ->
            val case = Case.random(Random(seed))
            val at = case.place()
            withClue(case) {
                at.x shouldBeGreaterThanOrEqual case.spacing.margin
                at.y shouldBeGreaterThanOrEqual case.spacing.margin
                at.x + case.toolbar.width shouldBeLessThanOrEqual case.container.width - case.spacing.margin
                at.y + case.toolbar.height shouldBeLessThanOrEqual case.container.height - case.spacing.margin
            }
        }
    }

    "con sitio encima o debajo no tapa la selección, y si hay sitio encima va encima" {
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), Arb.long()) { seed ->
            val case = Case.random(Random(seed))
            val at = case.place()
            val bottom = at.y + case.toolbar.height
            val aboveLimit = floor(case.anchor.top).toInt() - case.spacing.gapAbove
            val belowLimit = ceil(case.anchor.bottom).toInt() + case.spacing.gapBelow
            withClue(case) {
                when {
                    case.roomAbove -> bottom shouldBeLessThanOrEqual aboveLimit
                    case.roomBelow -> at.y shouldBeGreaterThanOrEqual belowLimit
                    // sin sitio a ningún lado, abajo del todo
                    else -> bottom shouldBe case.container.height - case.spacing.margin
                }
            }
        }
    }

    "se centra sobre la selección cuando eso no la saca de los márgenes" {
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), Arb.long()) { seed ->
            val case = Case.random(Random(seed))
            val centered = (case.anchor.center.x - case.toolbar.width / 2f).roundToInt()
            val fits = centered >= case.spacing.margin &&
                centered + case.toolbar.width <= case.container.width - case.spacing.margin
            if (fits) withClue(case) { abs(case.place().x - centered) shouldBeLessThanOrEqual 1 }
        }
    }

    "una selección en la primera línea de la página deja la barra debajo, con el hueco de las asas" {
        val case = Case(
            anchor = Rect(left = 300f, top = 150f, right = 420f, bottom = 200f),
            toolbar = IntSize(PHONE_WIDTH, 300),
            container = IntSize(1079, 2339),
            spacing = PHONE,
        )
        case.place() shouldBe IntOffset(PHONE.margin, 200 + PHONE.gapBelow)
    }

    "una selección a media página deja la barra encima" {
        val case = Case(
            anchor = Rect(left = 300f, top = 1200f, right = 420f, bottom = 1250f),
            toolbar = IntSize(PHONE_WIDTH, 300),
            container = IntSize(1079, 2339),
            spacing = PHONE,
        )
        case.place() shouldBe IntOffset(PHONE.margin, 1200 - PHONE.gapAbove - 300)
    }

    "una selección de casi toda la página deja la barra abajo del todo" {
        val case = Case(
            anchor = Rect(left = 60f, top = 200f, right = 1000f, bottom = 2200f),
            toolbar = IntSize(PHONE_WIDTH, 300),
            container = IntSize(1079, 2339),
            spacing = PHONE,
        )
        case.place() shouldBe IntOffset(PHONE.margin, 2339 - PHONE.margin - 300)
    }

    "el ancho es el de la pantalla menos sus márgenes, sin pasar del tope de la tableta" {
        ToolbarPlacement.widthIn(containerWidth = 1079, margin = 32, maxWidth = 1260) shouldBe 1079 - 2 * 32
        ToolbarPlacement.widthIn(containerWidth = 1800, margin = 24, maxWidth = 960) shouldBe 960
        ToolbarPlacement.widthIn(containerWidth = 40, margin = 32, maxWidth = 960) shouldBe 0
    }
}) {
    /** Un caso: la selección, el tamaño de la barra, el del contenedor y los huecos, todo en píxeles. */
    private data class Case(
        val anchor: Rect,
        val toolbar: IntSize,
        val container: IntSize,
        val spacing: ToolbarSpacing,
    ) {
        fun place(): IntOffset = ToolbarPlacement.place(anchor, toolbar, container, spacing)

        val roomAbove: Boolean
            get() = floor(anchor.top).toInt() - spacing.gapAbove - toolbar.height >= spacing.margin

        val roomBelow: Boolean
            get() = ceil(anchor.bottom).toInt() + spacing.gapBelow + toolbar.height <=
                container.height - spacing.margin

        companion object {
            /** Una pantalla, unos huecos y una barra que cabe en ella, y una selección cualquiera dentro. */
            fun random(random: Random): Case {
                val container = IntSize(random.nextInt(320, 2400), random.nextInt(480, 3200))
                val spacing = ToolbarSpacing(
                    margin = random.nextInt(0, 48),
                    gapAbove = random.nextInt(0, 48),
                    gapBelow = random.nextInt(0, 120),
                )
                val width = ToolbarPlacement.widthIn(container.width, spacing.margin, random.nextInt(200, 2000))
                val height = random.nextInt(1, container.height - 2 * spacing.margin + 1)
                val left = random.nextDouble(0.0, container.width.toDouble()).toFloat()
                val top = random.nextDouble(0.0, container.height.toDouble()).toFloat()
                val right = random.nextDouble(left.toDouble(), container.width.toDouble() + 1).toFloat()
                val bottom = random.nextDouble(top.toDouble(), container.height.toDouble() + 1).toFloat()
                return Case(Rect(left, top, right, bottom), IntSize(width, height), container, spacing)
            }
        }
    }

    private companion object {
        const val SEED = 20_261_017L
        const val ITERATIONS = 1_000

        /** Los huecos del móvil de las capturas (420 dpi, 2,625 px por dp): 12, 12 y 32 dp. */
        val PHONE = ToolbarSpacing(margin = 32, gapAbove = 32, gapBelow = 84)

        /** El ancho de la barra en ese móvil, de 1.079 px: todo menos los dos márgenes. */
        const val PHONE_WIDTH = 1079 - 2 * 32
    }
}
