package app.lectio.data.strength.camera

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Test

/**
 * El fichero de una grabación mientras se escribe (contrato de la capa B, §4.1): el `sync` periódico en un hilo propio,
 * que para al cerrar, y el último `sync` al cerrar; lo que nunca se escribe encima de otra grabación. Lo que se escribe
 * y cómo se cuenta lo prueba `RecordingPipelineTest`.
 *
 * El `sync` periódico corre en un hilo de verdad: este test espera a que pase con un tope, no lo temporiza.
 */
class RecordingWriterTest {
    @Test
    fun elSyncPeriodicoCorreEnSuHiloHastaCerrarYCerrarHaceElUltimo() {
        val syncs = ConcurrentLinkedQueue<String>()
        val twice = CountDownLatch(2)
        val writer = RecordingWriter(
            output = ByteArrayOutputStream(),
            syncToDisk = {
                syncs += Thread.currentThread().name
                twice.countDown()
            },
        )
        writer.write(byteArrayOf(1, 2, 3), isRecord = true)
        writer.startPeriodicSync(everyMillis = 5) { }

        withClue("dos sync periódicos en menos de diez segundos") { twice.await(10, TimeUnit.SECONDS) shouldBe true }
        writer.close()
        val afterClose = syncs.toList()
        writer.sync()
        writer.close()

        withClue("los periódicos, en su propio hilo") { afterClose.first() shouldBe "LectioStrengthSync" }
        withClue("el último, al cerrar, en el hilo que cierra") {
            afterClose.last() shouldBe Thread.currentThread().name
        }
        withClue("después de cerrar, ni uno más, y cerrar otra vez no hace nada") { syncs.toList() shouldBe afterClose }
    }

    @Test
    fun crearNoEscribeNuncaEncimaDeOtraGrabacion() {
        val dir = Files.createTempDirectory("grabaciones").toFile()
        try {
            val existing = dir.resolve("s1.lfz").apply { writeBytes(byteArrayOf(9, 9)) }

            shouldThrow<IOException> { RecordingWriter.create(existing) }

            existing.readBytes() shouldBe byteArrayOf(9, 9)
            withClue("uno nuevo, con su carpeta si no estaba") {
                val fresh = dir.resolve("nueva/s2.lfz")
                RecordingWriter.create(fresh).use { it.write(byteArrayOf(4, 5), isRecord = false) }
                fresh.readBytes() shouldBe byteArrayOf(4, 5)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lasCuentasYElShaSonDeLoEscritoEntero() {
        val writer = RecordingWriter(ByteArrayOutputStream())
        writer.write("LFZ1".toByteArray(), isRecord = false)
        writer.write(byteArrayOf(1, 2), isRecord = true)
        writer.write(byteArrayOf(3), isRecord = true)

        writer.bytes shouldBe 7
        writer.records shouldBe 2
        val expected = MessageDigest.getInstance("SHA-256")
            .digest("LFZ1".toByteArray() + byteArrayOf(1, 2, 3))
            .joinToString("") { byte -> (byte.toInt() and 0xFF).toString(16).padStart(2, '0') }
        withClue("el SHA-256 de todo lo escrito, en 64 dígitos en minúscula, y el mismo si se vuelve a pedir") {
            writer.sha256() shouldBe expected
            writer.sha256() shouldBe expected
        }
    }
}
