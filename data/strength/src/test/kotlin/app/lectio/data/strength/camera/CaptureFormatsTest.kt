package app.lectio.data.strength.camera

import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.Lfz1Disc
import app.lectio.core.model.Lfz1Header
import app.lectio.core.model.StrengthPreferences
import app.lectio.domain.strength.BarRig
import app.lectio.domain.strength.lfz.Lfz1
import app.lectio.domain.strength.lfz.Lfz1Reader
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import java.time.Instant
import org.junit.Test

/**
 * Las reglas puras de la captura (contrato de la capa B, §4.1; G721 y G741): qué se congela de lo que dio la cámara,
 * qué va a la cabecera, qué fotogramas por segundo se piden y cuándo lo codificado está en espejo. Lo que CameraX dice
 * de verdad en la tableta —el giro y el espejo de su `TransformationInfo`— no se ve aquí: se comprueba allí.
 */
class CaptureFormatsTest {
    @Test
    fun loQueSeCongelaEsElFotogramaDePieYLaCabeceraLlevaElCodificado() {
        val prepared = PreparedFormat(
            encodedWidthPx = 1920,
            encodedHeightPx = 1080,
            rotationDegrees = 270,
            mirrored = false,
            fps = 30,
            bitrateBps = 8_000_000,
        )

        withClue("con un cuarto de vuelta, el congelado cruza ancho y alto: la tableta en vertical (G721)") {
            prepared.captureFormat() shouldBe CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS)
            prepared.copy(rotationDegrees = 90).captureFormat().widthPx shouldBe 1080
        }
        withClue("de pie o boca abajo, no") {
            prepared.copy(rotationDegrees = 0).captureFormat().widthPx shouldBe 1920
            prepared.copy(rotationDegrees = 180).captureFormat().heightPx shouldBe 1080
        }

        val startedAt = Instant.parse("2026-10-16T18:00:00Z")
        val frozen = StrengthPreferences().snapshot(prepared.captureFormat())
        val header = prepared.copy(mirrored = true).header("sesion-1", startedAt, BarRig.of(frozen))
        header shouldBe Lfz1Header(
            sessionId = "sesion-1",
            codec = "h264",
            widthPx = 1920,
            heightPx = 1080,
            rotationDegrees = 270,
            mirrored = true,
            fps = 30,
            bitrateBps = 8_000_000,
            lens = "FRONT",
            startedAt = "2026-10-16T18:00:00Z",
            barWeightKg = frozen.barWeightKg,
            discs = frozen.discs.map { Lfz1Disc.of(it) },
        )
        withClue("los discos son los del congelado, en su orden, sin el nombre del color (contrato de la capa C1 §1)") {
            header.discs?.map { it.weightKg } shouldBe frozen.discs.map { it.weightKg }
        }
        withClue("y se lee igual con el lector de LFZ1") {
            Lfz1Reader(Lfz1.encodeHeader(header).inputStream()).header shouldBe header
        }
    }

    @Test
    fun losFotogramasPorSegundoSePidenFijosYDeLosQueAdmiteLaCamara() {
        val usual = listOf(15..30, 30..30, 24..24, 7..30)
        withClue("lo pedido, si la cámara lo admite fijo") { targetFrameRate(30, usual) shouldBe 30..30 }
        withClue("si no, el fijo más cerca") {
            targetFrameRate(25, usual) shouldBe 24..24
            targetFrameRate(60, usual) shouldBe 30..30
        }
        withClue("a igual distancia, el más bajo") { targetFrameRate(30, listOf(24..24, 36..36)) shouldBe 24..24 }
        withClue("sin ninguno fijo, o sin saber cuáles, lo pedido: CameraX se acerca lo que puede") {
            targetFrameRate(30, listOf(15..30)) shouldBe 30..30
            targetFrameRate(30, emptyList()) shouldBe 30..30
        }
        withClue("un rango variable que acaba en lo pedido no es fijo: la exposición bajaría de 30") {
            targetFrameRate(30, listOf(15..30, 24..24)) shouldBe 24..24
        }
    }

    @Test
    fun loCodificadoEstaEnEspejoSoloCuandoQuienPintaNoTieneQueVoltearlo() {
        withClue("la cámara directa al códec: hay que voltearlo para verlo como un espejo, así que no lo está") {
            encodedIsMirrored(consumerShouldMirror = true) shouldBe false
        }
        withClue("CameraX ya lo volteó al copiarlo: lo está") {
            encodedIsMirrored(consumerShouldMirror = false) shouldBe true
        }
    }
}
