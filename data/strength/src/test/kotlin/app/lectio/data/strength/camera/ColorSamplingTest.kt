package app.lectio.data.strength.camera

import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.nio.ByteBuffer
import org.junit.Test

/**
 * El color de un disco sin CameraX (capa E, G769): dónde cae el recuadro —centrado, una fracción del lado corto, y
 * nunca mayor que lo que enseña el encuadre—, su media sobre los planos YUV tal como los da una cámara —con relleno al
 * final de las filas, y con el croma aparte o entrelazado— y qué fotogramas cuentan. El pegamento —enlazar la lectura
 * y darle sus fotogramas— no se ve aquí: se prueba en la tableta.
 */
class ColorSamplingTest {
    @Test
    fun elRecuadroEstaCentradoYEsUnaFraccionDelLadoCorto() {
        withClue("a 640 × 360 con el encuadre a 16:9, un cuadrado de 0,15 × 360 = 54 en el centro") {
            colorBox(640, 360, 1920, 1080) shouldBe PixelBox(left = 293, top = 153, right = 347, bottom = 207)
        }
        withClue("de pie es el mismo cuadrado: un cuarto de vuelta no lo mueve") {
            colorBox(360, 640, 1080, 1920) shouldBe PixelBox(left = 153, top = 293, right = 207, bottom = 347)
        }
        withClue("una lectura a 4:3 con el encuadre a 16:9: el lado sale de su parte a 16:9, que es lo que se ve") {
            colorBox(640, 480, 1920, 1080) shouldBe PixelBox(left = 293, top = 213, right = 347, bottom = 267)
        }
        withClue("un encuadre a 4:3 con la lectura a 16:9: lo que se ve de más no está en la lectura, y no crece") {
            colorBox(640, 360, 1440, 1080) shouldBe PixelBox(left = 293, top = 153, right = 347, bottom = 207)
        }
        withClue("nunca vacío") { colorBox(4, 2, 4, 2) shouldBe PixelBox(left = 1, top = 0, right = 2, bottom = 1) }
    }

    @Test
    fun laMediaEsLaDelRecuadroConElCromaAparteOEntrelazado() {
        val inside = Yuv(y = 100, u = 90, v = 160)
        val outside = Yuv(y = 10, u = 200, v = 30)

        listOf(false, true).forEach { interleaved ->
            withClue(if (interleaved) "croma entrelazado (NV12)" else "croma en dos planos (I420)") {
                val mean = YuvBoxMean()
                val (y, u, v) = planes(inside, outside, interleaved)
                mean.add(y, u, v, BOX)
                // R = 100 + 1,402 · 32; G = 100 + 0,344136 · 38 − 0,714136 · 32; B = 100 − 1,772 · 38.
                mean.argb() shouldBe 0xFF915A21.toInt()
            }
        }
        withClue("sin ninguna muestra no hay color") { YuvBoxMean().argb().shouldBeNull() }
        withClue("el gris de JFIF es gris, y lo que se sale de 0–255 se acota") {
            jfifToArgb(128.0, 128.0, 128.0) shouldBe 0xFF808080.toInt()
            jfifToArgb(255.0, 128.0, 255.0) shouldBe 0xFFFFA4FF.toInt()
        }
    }

    @Test
    fun cuentanLosFotogramasDeDespuesDelArranqueYSuMediaEsElColor() {
        val frames = ColorFrames(settleNanos = 100, frames = 2)
        val first = planes(Yuv(y = 100, u = 128, v = 128), Yuv(y = 0, u = 0, v = 0), interleaved = false)
        val second = planes(Yuv(y = 120, u = 128, v = 128), Yuv(y = 0, u = 0, v = 0), interleaved = false)

        withClue("los del arranque no cuentan") {
            frames.wants(1_000) shouldBe false
            frames.wants(1_099) shouldBe false
        }
        frames.wants(1_100) shouldBe true
        frames.add(first[0], first[1], first[2], BOX).shouldBeNull()
        frames.wants(1_133) shouldBe true
        withClue("el color, con el último: la media de los dos, 110") {
            frames.add(second[0], second[1], second[2], BOX) shouldBe 0xFF6E6E6E.toInt()
        }
        withClue("con el color ya dado, ninguno más") { frames.wants(1_166) shouldBe false }
    }
}

private data class Yuv(
    val y: Int,
    val u: Int,
    val v: Int,
)

/** Un fotograma de 8 × 6 con el recuadro de 4 × 2 en el medio; su croma es de 4 × 3, y le tocan dos muestras. */
private const val WIDTH = 8
private const val HEIGHT = 6
private val BOX = PixelBox(left = 2, top = 2, right = 6, bottom = 4)

/**
 * Los tres planos de un fotograma con [inside] en el recuadro y [outside] fuera. La luminancia lleva dos bytes de
 * relleno al final de cada fila, como dan muchas cámaras. El croma va en dos planos o entrelazado: entonces U y V
 * comparten búfer —UVUV…— y el plano V empieza un byte después.
 */
private fun planes(
    inside: Yuv,
    outside: Yuv,
    interleaved: Boolean,
): List<YuvPlane> {
    val lumaStride = WIDTH + 2
    val luma = ByteArray(lumaStride * HEIGHT) { 0x7F }
    for (row in 0 until HEIGHT) {
        for (column in 0 until WIDTH) {
            val inBox = column in BOX.left until BOX.right && row in BOX.top until BOX.bottom
            luma[row * lumaStride + column] = (if (inBox) inside.y else outside.y).toByte()
        }
    }
    val pixelStride = if (interleaved) 2 else 1
    val chromaStride = WIDTH / 2 * pixelStride
    val us = ByteArray(chromaStride * HEIGHT / 2 + 1)
    val vs = if (interleaved) us else ByteArray(us.size)
    val vOffset = if (interleaved) 1 else 0
    for (row in 0 until HEIGHT / 2) {
        for (column in 0 until WIDTH / 2) {
            // Las dos muestras de croma que caen en el recuadro: las columnas 1 y 2 de la fila 1.
            val inBox = column in 1 until 3 && row == 1
            val at = row * chromaStride + column * pixelStride
            us[at] = (if (inBox) inside.u else outside.u).toByte()
            vs[at + vOffset] = (if (inBox) inside.v else outside.v).toByte()
        }
    }
    return listOf(
        YuvPlane(ByteBuffer.wrap(luma), lumaStride, 1),
        YuvPlane(ByteBuffer.wrap(us), chromaStride, pixelStride),
        YuvPlane(ByteBuffer.wrap(vs, vOffset, vs.size - vOffset).slice(), chromaStride, pixelStride),
    )
}
