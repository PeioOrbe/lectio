package app.lectio.data.sessions

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeSameInstanceAs
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * El registro local de fallos (docs/10 §30b: «los fallos a un fichero local», sin telemetría), en JVM puro:
 * un directorio temporal y un reloj fijo.
 *
 * Lo que se vigila, y qué rompería si el código estuviera mal:
 *
 *  - **Cada entrada dice cuándo, quién y qué tipo de fallo**, con sus marcos: sin el tipo o sin el sitio, el
 *    registro no sirve para arreglar nada.
 *  - **El tope se cumple** y lo que se pierde es lo más viejo: un fallo en bucle no puede llenar el móvil.
 *  - **Nunca lanza**: el manejador global escribe justo antes de que muera el proceso, y un registro que
 *    lanzara se tragaría el fallo original.
 *  - **Ningún mensaje llega al fichero**, tampoco desde una causa: el de un analizador de JSON puede llevar
 *    un trozo de la respuesta del modelo, que habla del texto del lector (el KDoc de `SummaryQueueWorker`).
 *  - **El manejador global encadena siempre** al que había (`chainedUncaughtHandler`), también si el apunte
 *    lanza: sin eso, el proceso no muere y la app sigue viva y rota.
 */
class FailureLogFileTest : StringSpec({

    val clock = Clock.fixed(Instant.parse("2026-10-02T08:30:00Z"), ZoneOffset.UTC)

    fun withDir(body: (File) -> Unit) {
        val dir = Files.createTempDirectory("failure-log").toFile()
        try {
            body(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    "una entrada lleva el instante, la etiqueta, el tipo y los marcos" {
        withDir { dir ->
            val log = FailureLogFile(File(dir, "logs"), clock)

            log.record("uncaught", IllegalStateException())

            val written = log.read().shouldNotBeNull()
            written shouldStartWith "2026-10-02T08:30:00Z · uncaught · java.lang.IllegalStateException"
            withClue("el sitio del fallo: la clase y el método de este test, con su línea") {
                written shouldContain "at app.lectio.data.sessions.FailureLogFileTest"
            }
        }
    }

    "un detalle en texto va tal cual, y las entradas se separan" {
        withDir { dir ->
            val log = FailureLogFile(dir, clock)

            log.record("retention-queue", "la puerta de la cola falló: java.io.IOException")
            log.record("summary-queue", "la puerta de la cola falló: java.lang.IllegalStateException")

            val first = "2026-10-02T08:30:00Z · retention-queue · la puerta de la cola falló: java.io.IOException"
            val second = "2026-10-02T08:30:00Z · summary-queue · la puerta de la cola falló: " +
                "java.lang.IllegalStateException"
            log.read() shouldBe "$first\n\n$second\n\n"
        }
    }

    "al pasar del tope se conserva lo más reciente y desaparece la primera entrada" {
        withDir { dir ->
            val maxBytes = 600
            val log = FailureLogFile(dir, clock, maxBytes = maxBytes)

            (1..30).forEach { log.record("t", "entrada-" + it.toString().padStart(2, '0')) }

            val written = log.read().shouldNotBeNull()
            written shouldNotContain "entrada-01"
            written shouldContain "entrada-30"
            withClue("se corta por el comienzo de una entrada, no a mitad de una") {
                written shouldStartWith "2026-10-02T08:30:00Z · t · entrada-"
            }
            File(dir, FailureLogFile.FILE_NAME).length().toInt() shouldBeLessThanOrEqual maxBytes
        }
    }

    "una sola entrada más grande que la mitad del tope no deja el fichero vacío" {
        // El separador que cierra la última entrada no cuenta como sitio de corte: si contara, lo más
        // reciente sería justo lo que se perdiera.
        withDir { dir ->
            val log = FailureLogFile(dir, clock, maxBytes = 200)

            log.record("t", "x".repeat(300))

            log.read().shouldNotBeNull() shouldContain "xxxx"
        }
    }

    "sin fichero, read da null" {
        withDir { dir ->
            FailureLogFile(File(dir, "logs"), clock).read() shouldBe null
        }
    }

    "un directorio que no se puede crear no lanza" {
        // Portátil a Windows y a Linux: el padre del directorio es un fichero, así que no hay permisos que
        // valgan. Es el caso «no se puede escribir» de docs/10 §30b.
        withDir { dir ->
            val blocker = File(dir, "un-fichero").apply { writeText("no soy un directorio") }
            val log = FailureLogFile(File(blocker, "logs"), clock)

            log.record("uncaught", IllegalStateException())
            log.record("summary-queue", "la puerta de la cola falló")

            log.read() shouldBe null
        }
    }

    "ningún mensaje llega al fichero, tampoco el de una causa" {
        withDir { dir ->
            val log = FailureLogFile(dir, clock)
            val disfrazada = object : RuntimeException("TEXTO-DEL-LIBRO en la tercera") {
                override fun toString(): String = "TEXTO-DEL-LIBRO desde toString"
            }
            val cause = IOException("TEXTO-DEL-LIBRO en la causa", disfrazada)
            val error = IllegalStateException("TEXTO-DEL-LIBRO", cause)

            log.record("summary-queue", error)

            val written = log.read().shouldNotBeNull()
            written shouldNotContain "TEXTO-DEL-LIBRO"
            withClue("el tipo de cada causa sí está: sin él no se sabe qué falló") {
                written shouldContain "java.lang.IllegalStateException"
                written shouldContain "causa: java.io.IOException"
                written shouldContain "causa: app.lectio.data.sessions.FailureLogFileTest"
            }
        }
    }

    "una cadena de causas que vuelve sobre sí misma termina" {
        withDir { dir ->
            val log = FailureLogFile(dir, clock)
            val first = IllegalStateException()
            val second = IOException()
            second.initCause(first)
            first.initCause(second)

            log.record("uncaught", first)

            val written = log.read().shouldNotBeNull()
            written shouldContain "java.lang.IllegalStateException"
            written shouldContain "causa: java.io.IOException"
        }
    }

    "el manejador global apunta el fallo y lo pasa siempre al anterior, con el mismo hilo y la misma excepción" {
        // Sin encadenar, el manejador de Android no mataría el proceso: un fallo en un hilo secundario
        // dejaría la app viva y rota.
        val logged = mutableListOf<Throwable>()
        val passed = mutableListOf<Pair<Thread, Throwable>>()
        val previous = Thread.UncaughtExceptionHandler { thread, error -> passed += thread to error }
        val thread = Thread()
        val error = IllegalStateException()

        chainedUncaughtHandler(log = { logged += it }, previous = previous).uncaughtException(thread, error)

        withClue("apuntado") { logged.single() shouldBeSameInstanceAs error }
        withClue("encadenado") {
            passed.single().first shouldBeSameInstanceAs thread
            passed.single().second shouldBeSameInstanceAs error
        }
    }

    "el manejador global encadena también si el apunte lanza, y no deja subir lo del apunte" {
        // Un apunte que lanzara y subiera se tragaría el fallo original.
        val passed = mutableListOf<Throwable>()
        val previous = Thread.UncaughtExceptionHandler { _, error -> passed += error }
        val error = IllegalStateException()

        chainedUncaughtHandler(log = { throw IOException() }, previous = previous)
            .uncaughtException(Thread(), error)

        passed.single() shouldBeSameInstanceAs error
    }

    "el manejador global sin anterior solo apunta, y no lanza" {
        val logged = mutableListOf<Throwable>()

        chainedUncaughtHandler(log = { logged += it }, previous = null)
            .uncaughtException(Thread(), IllegalStateException())

        logged.size shouldBe 1
    }
})
