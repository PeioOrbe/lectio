package app.lectio.feature.bookreader.page

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/** Lo que los tipos de la página rica hacen por sí mismos: el mapa de offsets y la medida de un bloque. */
class PageModelTest : StringSpec({

    "la identidad no mueve ningún offset, en ninguno de los dos sentidos" {
        checkAll(PropTestConfig(seed = SEED), Arb.int(0..1_000_000)) { offset ->
            OffsetMap.IDENTITY.toBody(offset) shouldBe offset
            OffsetMap.IDENTITY.toLayout(offset) shouldBe offset
        }
    }

    "una maqueta que empieza en el cuerpo va y vuelve: su 0 es el principio del párrafo" {
        checkAll(PropTestConfig(seed = SEED), Arb.int(0..500_000), Arb.int(0..5_000)) { start, local ->
            val map = OffsetMap.startingAt(start)
            map.toBody(0) shouldBe start
            map.toBody(local) shouldBe start + local
            map.toLayout(map.toBody(local)) shouldBe local
        }
    }

    "un bloque con los renglones descuadrados no se construye" {
        shouldThrow<IllegalArgumentException> {
            BlockMetrics(
                lineTops = floatArrayOf(0f, 10f),
                lineBottoms = floatArrayOf(10f),
                lineStarts = intArrayOf(0, 5),
                spaceBefore = 0f,
                keepWithNext = false,
                breakBefore = false,
                isText = true,
            )
        }
    }

    "el alto de unos renglones va del techo del primero al suelo del último, con lo que haya entre ellos" {
        val block = BlockMetrics(
            lineTops = floatArrayOf(2f, 14f, 30f),
            lineBottoms = floatArrayOf(14f, 28f, 44f),
            lineStarts = intArrayOf(0, 10, 20),
            spaceBefore = 0f,
            keepWithNext = false,
            breakBefore = false,
            isText = true,
        )
        block.lineCount shouldBe 3
        block.heightOf(0, 0) shouldBe 12f
        block.heightOf(1, 2) shouldBe 30f
        block.heightOf(0, 2) shouldBe 42f
    }

    "caben los renglones seguidos cuyo alto no pasa del disponible, y ninguno si el primero no cabe" {
        val block = BlockMetrics(
            lineTops = floatArrayOf(0f, 10f, 20f, 30f),
            lineBottoms = floatArrayOf(10f, 20f, 30f, 40f),
            lineStarts = intArrayOf(0, 1, 2, 3),
            spaceBefore = 0f,
            keepWithNext = false,
            breakBefore = false,
            isText = true,
        )
        block.linesWithin(0, 25f) shouldBe 2
        block.linesWithin(0, 30f) shouldBe 3
        block.linesWithin(1, 30f) shouldBe 3
        block.linesWithin(0, 9f) shouldBe 0
        block.linesWithin(0, -5f) shouldBe 0
        block.linesWithin(2, 1_000f) shouldBe 2
    }
}) {
    private companion object {
        /** Los módulos Android no fijan la semilla de kotest como los motores: va aquí. */
        const val SEED = 20261016L
    }
}
