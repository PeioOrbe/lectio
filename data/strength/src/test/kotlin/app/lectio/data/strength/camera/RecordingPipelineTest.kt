package app.lectio.data.strength.camera

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.Lfz1Header
import app.lectio.domain.strength.CameraUnavailableException
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.RecordListener
import app.lectio.domain.strength.RecordingOutcome
import app.lectio.domain.strength.lfz.Lfz1
import app.lectio.domain.strength.lfz.Lfz1Reader
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.math.BigInteger
import java.security.MessageDigest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La tubería de la grabación con una fuente de fotogramas falsa (fase 12, contrato de la capa B, §4.1): lo que decide
 * qué se escribe, sin cámara ni códec, que Robolectric no tiene. El pegamento con CameraX y `MediaCodec` se prueba en
 * la tableta.
 *
 * Lo que fija: la cabecera primero; nada antes de empezar ni antes del primer fotograma clave, que es PTS₀; cada
 * registro, los bytes de `Lfz1.encodeRecord`, primero al fichero y después, los mismos, a quien escucha; el SHA-256 y
 * las cuentas de lo escrito; la duración, el `ptsMicros` del último fotograma, y null sin ninguno; y los tres finales
 * malos —el disco, el códec y quien escucha—.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RecordingPipelineTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val source = FakeFrameSource()
    private val listener = HeardRecords()
    private val failures = mutableListOf<CaptureFailure>()
    private val warnings = mutableListOf<String>()
    private lateinit var dir: File
    private lateinit var file: File

    @Before
    fun prepare() {
        dir = File(context.cacheDir, "grabaciones").also { it.deleteRecursively() }
        file = File(dir, "s1.lfz")
    }

    @Test
    fun laCabeceraVaPrimeroYCadaRegistroSonLosBytesDeLfz1DesdeElPrimerFotogramaClave() = runTest {
        val pipeline = started()
        source.config(SPS_PPS)
        source.frame(4_966_667, key = true, payload = frame(0x01))
        pipeline.begin(file, HEADER, listener)
        source.frame(5_000_000, key = false, payload = frame(0x02))
        source.frame(5_033_333, key = true, payload = frame(0x03))
        source.frame(5_066_666, key = false, payload = frame(0x04))
        source.frame(5_100_000, key = false, payload = frame(0x05))

        val outcome = pipeline.finish(END_TIMEOUT_MILLIS)

        val expected = listOf(
            Lfz1.encodeRecord(Lfz1.KIND_CONFIG, 0, 0, SPS_PPS),
            Lfz1.encodeRecord(Lfz1.KIND_FRAME, Lfz1.FLAG_KEY_FRAME, 0, frame(0x03)),
            Lfz1.encodeRecord(Lfz1.KIND_FRAME, 0, 33_333, frame(0x04)),
            Lfz1.encodeRecord(Lfz1.KIND_FRAME, 0, 66_667, frame(0x05)),
        )
        val written = file.readBytes()
        withClue("la cabecera y, detrás, la configuración y los fotogramas desde el clave, que es PTS₀ (G719)") {
            written shouldBe expected.fold(HEADER) { all, record -> all + record }
        }
        withClue("quien escucha recibe los mismos bytes, en el mismo orden, con su clave y su instante") {
            listener.heard.map { it.bytes.toList() } shouldContainExactly expected.map { it.toList() }
            listener.heard.map { it.isKeyFrame to it.ptsMicros } shouldContainExactly
                listOf(false to 0L, true to 0L, false to 33_333L, false to 66_667L)
        }
        withClue("las cuentas son las del fichero: el último fotograma, cuatro registros y todo lo escrito") {
            outcome shouldBe RecordingOutcome(66_667, 4, written.size.toLong(), sha256Hex(written))
        }
        withClue("se pidió un fotograma clave al empezar, se cerró la entrada al parar y se soltó el códec") {
            source.keyFrameRequests shouldBe 1
            source.endSignals shouldBe 1
            source.released shouldBe true
        }
        failures.shouldBeEmpty()
    }

    @Test
    fun loEscritoSeLeeConElLectorDeLfz1ComoLaCabeceraQueSeDioYSusFotogramas() = runTest {
        val pipeline = started()
        source.config(SPS_PPS)
        pipeline.begin(file, HEADER, listener)
        source.frame(1_000_000, key = true, payload = frame(0x06))
        source.frame(1_033_333, key = false, payload = frame(0x07))
        pipeline.finish(END_TIMEOUT_MILLIS)

        file.inputStream().use { input ->
            val reader = Lfz1Reader(input)
            reader.header shouldBe HEADER_FIELDS
            reader.records().map { it.kind to it.ptsMicros }.toList() shouldContainExactly
                listOf(Lfz1.KIND_CONFIG to 0L, Lfz1.KIND_FRAME to 0L, Lfz1.KIND_FRAME to 33_333L)
            reader.tailBytesIgnored shouldBe 0
        }
    }

    @Test
    fun sinNingunFotogramaLaDuracionEsNulaYElFicheroEsSoloLaCabecera() = runTest {
        val pipeline = started()
        source.config(SPS_PPS)
        pipeline.begin(file, HEADER, listener)
        // Nunca llega el fotograma clave: la configuración espera a él, y este se tira.
        source.frame(5_000_000, key = false, payload = frame(0x02))

        val outcome = pipeline.finish(END_TIMEOUT_MILLIS)

        file.readBytes() shouldBe HEADER
        outcome shouldBe RecordingOutcome(null, 0, HEADER.size.toLong(), sha256Hex(HEADER))
        listener.heard.shouldBeEmpty()
    }

    @Test
    fun antesDeEmpezarNoSeEscribeNadaPeroElPrimerFotogramaDiceQueLaCamaraDaImagen() = runTest {
        val pipeline = started()
        source.config(SPS_PPS)
        withClue("una configuración sola no es un fotograma") {
            withTimeoutOrNull(1) { pipeline.awaitFirstFrame() }.shouldBeNull()
        }
        source.frame(0, key = true, payload = frame(0x01))
        pipeline.awaitFirstFrame()

        pipeline.abandon()

        withClue("si el proceso muere entre preparar y empezar, no queda fichero (§4.1)") {
            file.exists() shouldBe false
        }
        listener.heard.shouldBeEmpty()
        source.released shouldBe true
    }

    @Test
    fun unaConfiguracionNuevaVaEnSuSitioYLoQueSaleAlVaciarseSeEscribe() = runTest {
        val pipeline = started()
        pipeline.begin(file, HEADER, listener)
        source.frame(10_000, key = true, payload = frame(0x01))
        source.config(SPS_PPS)
        source.frame(43_333, key = false, payload = ByteArray(0))
        source.frame(76_667, key = true, payload = frame(0x02))
        // Lo que le queda al códec al cerrarle la entrada sale antes de su final, y se escribe.
        source.onEnd = { frame(110_000, key = false, payload = frame(0x03)) }

        val outcome = pipeline.finish(END_TIMEOUT_MILLIS)

        val records = file.inputStream().use { Lfz1Reader(it).records().toList() }
        withClue("sin configuración antes del primero, el clave va solo; la de a mitad, en su sitio; el vacío, no") {
            records.map { it.kind to it.ptsMicros } shouldContainExactly listOf(
                Lfz1.KIND_FRAME to 0L,
                Lfz1.KIND_CONFIG to 0L,
                Lfz1.KIND_FRAME to 66_667L,
                Lfz1.KIND_FRAME to 100_000L,
            )
        }
        outcome.recordedDurationMicros shouldBe 100_000
        outcome.records shouldBe 4
    }

    @Test
    fun unFalloAlEscribirEsCaptureFailureStorageYDesdeAhiNiFicheroNiOyente() = runTest {
        val config = Lfz1.encodeRecord(Lfz1.KIND_CONFIG, 0, 0, SPS_PPS)
        val key = Lfz1.encodeRecord(Lfz1.KIND_FRAME, Lfz1.FLAG_KEY_FRAME, 0, frame(0x01))
        // Cabe la cabecera, la configuración, el clave y cinco bytes del siguiente, que se queda a medias.
        val disk = FullDisk(capacity = HEADER.size + config.size + key.size + 5)
        val pipeline = started(openWriter = { RecordingWriter(disk, truncate = disk::truncate) })
        source.config(SPS_PPS)
        pipeline.begin(file, HEADER, listener)
        source.frame(1_000, key = true, payload = frame(0x01))
        source.frame(34_333, key = false, payload = frame(0x02))
        source.frame(67_667, key = false, payload = frame(0x03))

        val outcome = pipeline.finish(END_TIMEOUT_MILLIS)

        failures shouldContainExactly listOf(CaptureFailure.Storage)
        withClue("lo que no entró entero no llega a quien escucha: el PC no tiene nada que la tableta no tenga") {
            listener.heard shouldHaveSize 2
        }
        withClue("el registro a medias se recorta, y el fichero y sus cuentas dicen lo mismo") {
            disk.bytes() shouldBe HEADER + config + key
            outcome shouldBe RecordingOutcome(0, 2, disk.bytes().size.toLong(), sha256Hex(disk.bytes()))
        }
        warnings.single() shouldBe "no se pudo escribir la grabación: IOException"
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun unFalloDelCodecGrabandoEsCaptureFailureCameraUnaVezYPararNoLoEspera() = runTest {
        val pipeline = started()
        source.endsOnSignal = false
        pipeline.begin(file, HEADER, listener)
        source.frame(0, key = true, payload = frame(0x01))
        source.failCodec()
        source.failCodec()
        source.frame(33_333, key = false, payload = frame(0x02))

        val outcome = pipeline.finish(END_TIMEOUT_MILLIS)

        failures shouldContainExactly listOf(CaptureFailure.Camera)
        outcome.records shouldBe 1
        outcome.recordedDurationMicros shouldBe 0
        withClue("un códec roto no da su final: parar no lo espera") { testScheduler.currentTime shouldBe 0 }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun unCodecQueNoDaSuFinalNoDejaLaParadaColgada() = runTest {
        val pipeline = started()
        source.endsOnSignal = false
        pipeline.begin(file, HEADER, listener)
        source.frame(0, key = true, payload = frame(0x01))

        val outcome = pipeline.finish(END_TIMEOUT_MILLIS)

        testScheduler.currentTime shouldBe END_TIMEOUT_MILLIS
        outcome.records shouldBe 1
        warnings shouldContainExactly
            listOf("el códec no dio su final en $END_TIMEOUT_MILLIS ms: se cierra con lo escrito")
        failures.shouldBeEmpty()
        source.released shouldBe true
    }

    @Test
    fun siElCodecFallaAntesDeEmpezarNiHayPrimerFotogramaNiSeEmpieza() = runTest {
        val pipeline = started()
        source.failCodec()

        shouldThrow<CameraUnavailableException> { pipeline.awaitFirstFrame() }
        shouldThrow<CameraUnavailableException> { pipeline.begin(file, HEADER, listener) }
        file.exists() shouldBe false
        withClue("no había grabación: el fallo lo dice quien empezaba, no el flujo de fallos") {
            failures.shouldBeEmpty()
        }
    }

    @Test
    fun loQueLanzaQuienEscuchaNoParaElFichero() = runTest {
        val pipeline = started()
        pipeline.begin(file, HEADER, RecordListener { _, _, _ -> error("la red se cayó") })
        source.frame(0, key = true, payload = frame(0x01))
        source.frame(33_333, key = false, payload = frame(0x02))

        val outcome = pipeline.finish(END_TIMEOUT_MILLIS)

        outcome.records shouldBe 2
        outcome.recordedDurationMicros shouldBe 33_333
        failures.shouldBeEmpty()
        warnings shouldHaveSize 2
    }

    @Test
    fun beginNoEscribeNuncaEncimaDeOtraGrabacionYSePuedeVolverAIntentar() = runTest {
        val pipeline = started()
        dir.mkdirs()
        file.writeBytes(byteArrayOf(1, 2, 3))

        shouldThrow<IOException> { pipeline.begin(file, HEADER, listener) }

        file.readBytes() shouldBe byteArrayOf(1, 2, 3)
        withClue("la tubería sigue preparada: se puede empezar en otro fichero") {
            val other = File(dir, "s2.lfz")
            pipeline.begin(other, HEADER, listener)
            pipeline.finish(END_TIMEOUT_MILLIS).bytes shouldBe HEADER.size.toLong()
            other.readBytes() shouldBe HEADER
        }
    }

    /** Una tubería sobre [source], que ya le da lo que saque; sin `sync` periódico, salvo con otro escritor. */
    private fun started(openWriter: ((File) -> RecordingWriter)? = null): RecordingPipeline {
        val pipeline = RecordingPipeline(
            source = source,
            report = { failures += it },
            log = { warnings += it },
            openWriter = openWriter ?: { target -> RecordingWriter.create(target) },
        )
        source.start(pipeline)
        return pipeline
    }
}

private const val END_TIMEOUT_MILLIS = 3_000L

private val HEADER_FIELDS = Lfz1Header(
    sessionId = "s1",
    codec = Lfz1Header.CODEC_H264,
    widthPx = 1920,
    heightPx = 1080,
    rotationDegrees = 270,
    mirrored = false,
    fps = 30,
    bitrateBps = 8_000_000,
    lens = "FRONT",
    startedAt = "2026-10-16T18:00:00Z",
)

private val HEADER: ByteArray = Lfz1.encodeHeader(HEADER_FIELDS)

/** Un SPS y un PPS de mentira, en Annex B, como los del ejemplo `sample.lfz`. */
private val SPS_PPS = bytes(0, 0, 0, 1, 0x67, 0x42, 0xC0, 0x1F, 0, 0, 0, 1, 0x68, 0xCE, 0x3C, 0x80)

/** Un fotograma de mentira en Annex B: el código de inicio, un byte de cabecera y 16 bytes [fill]. */
private fun frame(fill: Int): ByteArray = bytes(0, 0, 0, 1, 0x41) + ByteArray(16) { fill.toByte() }

private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

/** El SHA-256 en minúsculas, calculado aparte del código que se prueba. */
private fun sha256Hex(bytes: ByteArray): String =
    BigInteger(1, MessageDigest.getInstance("SHA-256").digest(bytes)).toString(16).padStart(64, '0')

/** Un códec de mentira: saca lo que el test le pide, en el hilo del test. */
private class FakeFrameSource : EncodedFrameSource {
    private lateinit var sink: EncodedFrameSink
    var keyFrameRequests = 0
    var endSignals = 0
    var released = false

    /** Lo que saca al cerrarle la entrada, antes de su final. */
    var onEnd: FakeFrameSource.() -> Unit = {}

    /** false: un códec roto, que no da su final. */
    var endsOnSignal = true

    override fun start(sink: EncodedFrameSink) {
        this.sink = sink
    }

    override fun requestKeyFrame() {
        keyFrameRequests++
    }

    override fun signalEndOfStream() {
        endSignals++
        onEnd()
        if (endsOnSignal) sink.onEndOfStream()
    }

    override fun release() {
        released = true
    }

    fun config(payload: ByteArray) = sink.onConfig(payload)

    fun frame(
        presentationTimeUs: Long,
        key: Boolean,
        payload: ByteArray,
    ) = sink.onFrame(payload, presentationTimeUs, key)

    fun failCodec() = sink.onCodecFailure()
}

/** Lo que oyó quien escucha la grabación, en orden. */
private class HeardRecords : RecordListener {
    val heard = mutableListOf<Heard>()

    override fun onRecord(
        bytes: ByteArray,
        isKeyFrame: Boolean,
        ptsMicros: Long,
    ) {
        heard += Heard(bytes, isKeyFrame, ptsMicros)
    }
}

private class Heard(
    val bytes: ByteArray,
    val isKeyFrame: Boolean,
    val ptsMicros: Long,
)

/** Un disco con [capacity] bytes: lo que no cabe se escribe a medias y lanza, como un disco lleno. */
private class FullDisk(private val capacity: Int) : OutputStream() {
    private var data = ByteArray(0)

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        val taken = minOf(len, capacity - data.size).coerceAtLeast(0)
        data += b.copyOfRange(off, off + taken)
        if (taken < len) throw IOException("no queda sitio")
    }

    fun truncate(size: Long) {
        data = data.copyOf(size.toInt())
    }

    fun bytes(): ByteArray = data.copyOf()
}
