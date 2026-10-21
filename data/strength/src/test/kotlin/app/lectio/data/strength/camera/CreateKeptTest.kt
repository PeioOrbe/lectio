package app.lectio.data.strength.camera

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * Lo que se crea en otro hilo se apunta dentro del bloque que lo crea ([createKept], L3-2), que es como
 * `CaptureStarter` apunta el códec. Si quien espera se cancela mientras se crea —el plazo de preparar la cámara que
 * vence—, `withContext` descarta lo que devuelve su bloque y lanza la cancelación: apuntarlo al volver dejaba el
 * `MediaCodec` y su hilo sin nadie que los soltara. Sin códec, que Robolectric no tiene: lo creado es una cadena, y el
 * bloque no acaba hasta que el test lo deja, después de cancelar a quien espera.
 */
class CreateKeptTest {
    @Test
    fun loCreadoSeApuntaAunqueQuienLoEsperaSeCanceleMientrasSeCrea() = runBlocking<Unit> {
        val creating = CountDownLatch(1)
        val mayFinish = CountDownLatch(1)
        var kept: String? = null
        val waiting = launch(Dispatchers.Default) {
            createKept(Dispatchers.IO, keep = { kept = it }) {
                creating.countDown()
                mayFinish.await()
                "códec"
            }
            kept = "no tendría que llegar aquí: quien espera ya se canceló"
        }

        creating.await()
        waiting.cancel()
        mayFinish.countDown()
        waiting.join()

        waiting.isCancelled shouldBe true
        withClue("lo creado se apuntó, aunque `withContext` lo descartara al volver") { kept shouldBe "códec" }
    }

    @Test
    fun sinCancelarDevuelveLoCreadoYTambienLoApunta() = runBlocking<Unit> {
        var kept: String? = null

        val created = createKept(Dispatchers.IO, keep = { kept = it }) { "códec" }

        created shouldBe "códec"
        kept shouldBe "códec"
    }
}
