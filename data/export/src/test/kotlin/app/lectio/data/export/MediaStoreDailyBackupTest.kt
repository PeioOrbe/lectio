package app.lectio.data.export

import app.lectio.domain.DailyBackupOutcome
import app.lectio.domain.DailyBackupStore
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.checkAll
import io.kotest.property.exhaustive.exhaustive
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.ConcurrentModificationException
import kotlin.coroutines.cancellation.CancellationException

/**
 * La política de la copia diaria (docs/03 §5.2), con MediaStore doblado: lo que se prueba es lo que
 * decide la app, no lo que hace el proveedor del sistema, que ningún JVM emula.
 *
 * Lo que se vigila, y **qué se rompería** si el código estuviera mal:
 * - **Que en Android 8 y 9 no se escriba y se diga.** Si se devolviera un fallo genérico, o peor, un
 *   «hecho», el lector creería tener una copia diaria que en su móvil no existe: es el caso que docs/03
 *   §5.2 manda decir en voz alta, y el que la regla 3 convierte en el peor de todos.
 * - **Que nada se publique si la escritura falla.** Si se publicara antes de terminar, un corte dejaría
 *   un fichero visible a medio escribir, y la siguiente pasada lo daría por la copia de hoy: se
 *   perdería un día creyéndolo a salvo.
 * - **Que un fichero de hoy no se sobrescriba** y que la fecha que se devuelve sea la suya y no la de
 *   ahora. Devolver «copiado ahora» de algo escrito esta mañana sería inventar una medida (docs/00 P1).
 * - **Que los bytes sean los que pasaron de verdad** por el flujo, porque un 0 se leería como un
 *   fichero vacío.
 * - **Que ninguna excepción de escritura suba**, que es lo que promete `DailyBackupStore.write`. A esto
 *   lo llama un trabajador periódico sin nadie mirando: una excepción que sube se lleva el proceso y el
 *   día se pierde sin que nadie pueda contarlo. Y que sí suban las dos que tienen que subir, la
 *   cancelación de la corrutina y los `Error`.
 */
class MediaStoreDailyBackupTest : StringSpec({

    val ahora = Instant.parse("2026-09-25T20:00:00Z")
    val reloj = Clock.fixed(ahora, ZoneOffset.UTC)
    val dia = LocalDate.of(2026, 9, 25)
    val nombre = "lectio-full-2026-09-25.json"

    // Una familia de fallo por cada sitio del que sale uno de verdad. La lista se recorre ENTERA
    // (exhaustiva, no un sorteo), así que no hay semilla que fijar ni una pasada que falle una vez de
    // cada cien. Las cuatro primeras son las que el código atrapaba una por una; las tres últimas, las
    // que se colaban por el hueco de esa lista, y son las que este test existe para fijar.
    val fallosDeEscritura: List<Exception> = listOf(
        IOException("el flujo se cerró a mitad"),
        SecurityException("el permiso sobre el fichero ya no está"),
        IllegalStateException("el cursor ya estaba cerrado"),
        IllegalArgumentException("una columna que no existe"),
        SqliteLikeException("database disk image is malformed"),
        NullPointerException("una fila sin la columna que se esperaba"),
        ConcurrentModificationException("la base cambió mientras se volcaba"),
    )

    "el nombre del día es el de docs/03 §5, con el año en cuatro cifras" {
        DailyBackupStore.fileNameFor(LocalDate.of(2026, 1, 7)) shouldBe "lectio-full-2026-01-07.json"
    }

    "en Android 9 no hay copia diaria, y se dice con los dos números" {
        val carpeta = FakeFolder()

        val outcome = MediaStoreDailyBackup(carpeta, reloj, sdkInt = 28).write(dia) { it.write(1) }

        outcome shouldBe DailyBackupOutcome.NotSupported(apiLevel = 28, requiredApiLevel = 29)
        withClue("y no se ha intentado escribir en ningún sitio") {
            carpeta.created shouldBe emptyList<String>()
        }
    }

    "en Android 10 se escribe, se publica al final y los bytes son los que pasaron" {
        val carpeta = FakeFolder()

        val outcome = MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) { out ->
            out.write(ByteArray(1_234))
        }

        outcome shouldBe DailyBackupOutcome.Written(nombre, ahora, bytes = 1_234)
        carpeta.published shouldBe listOf(nombre)
        withClue("el flujo se cierra antes de publicar: lo visible está completo") {
            carpeta.closedBeforePublish shouldBe true
        }
    }

    "si el volcado falla a mitad, nada queda visible y la copia se declara fallida" {
        val carpeta = FakeFolder()

        val outcome = MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) { out ->
            out.write(ByteArray(10))
            throw IOException("la base se cerró")
        }

        outcome.shouldBeInstanceOf<DailyBackupOutcome.Failed>().reason shouldContain "la base se cerró"
        withClue("un pendiente tirado NO es un fichero del usuario borrado: nunca fue visible") {
            carpeta.published shouldBe emptyList<String>()
            carpeta.discarded shouldBe listOf(nombre)
        }
    }

    "si MediaStore no da sitio, el fallo se cuenta y no se publica nada" {
        val carpeta = FakeFolder(failCreate = true)

        val outcome = MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) { it.write(1) }

        outcome.shouldBeInstanceOf<DailyBackupOutcome.Failed>().displayName shouldBe nombre
        carpeta.published shouldBe emptyList<String>()
    }

    "si ya hay un fichero de hoy no se toca, y la fecha es la del fichero" {
        val estaManana = Instant.parse("2026-09-25T07:30:00Z")
        val carpeta = FakeFolder(existing = PublishedFile(nombre, estaManana))

        val outcome = MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) { it.write(1) }

        outcome shouldBe DailyBackupOutcome.AlreadyThere(nombre, estaManana)
        withClue("no se trunca una copia buena: morir a mitad de rehacerla es el fallo que se evita") {
            carpeta.created shouldBe emptyList<String>()
        }
    }

    "un fichero de hoy sin fecha legible no se pisa y tampoco se da por copiado" {
        val carpeta = FakeFolder(existing = PublishedFile(nombre, modifiedAt = null))

        val outcome = MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) { it.write(1) }

        withClue("Failed y no AlreadyThere: sin fecha no hay nada honesto que anotar como marca") {
            outcome shouldBe DailyBackupOutcome.Failed(nombre, MediaStoreDailyBackup.UNDATED)
        }
        carpeta.created shouldBe emptyList<String>()
    }

    "ningún fallo de escritura sube: cada familia sale como Failed con su motivo" {
        checkAll(fallosDeEscritura.exhaustive()) { fallo ->
            val carpeta = FakeFolder()

            val outcome = MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) { out ->
                out.write(ByteArray(10))
                throw fallo
            }

            val failed = outcome.shouldBeInstanceOf<DailyBackupOutcome.Failed>()
            failed.displayName shouldBe nombre
            withClue("el motivo lleva el tipo y lo que dijo quien falló") {
                failed.reason shouldContain fallo.javaClass.simpleName
                failed.reason shouldContain checkNotNull(fallo.message)
            }
            withClue("nada visible y lo reservado tirado, sea cual sea la familia del fallo") {
                carpeta.published shouldBe emptyList<String>()
                carpeta.discarded shouldBe listOf(nombre)
            }
        }
    }

    "un fallo sin mensaje se cuenta igual, y se dice que no dijo nada" {
        val carpeta = FakeFolder()

        val outcome = MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) { throw SqliteLikeException() }

        withClue("un motivo vacío dejaría a Ajustes diciendo «no se pudo» y nada más") {
            outcome shouldBe DailyBackupOutcome.Failed(
                nombre,
                "SqliteLikeException: ${MediaStoreDailyBackup.SIN_DETALLE}",
            )
        }
    }

    "si preguntar por la copia de hoy falla, también sale un fallo y no una excepción" {
        val carpeta = FakeFolder(failFind = SqliteLikeException("no se pudo consultar MediaStore"))

        val outcome = MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) { it.write(1) }

        outcome.shouldBeInstanceOf<DailyBackupOutcome.Failed>().reason shouldContain "no se pudo consultar"
        withClue("y no se reservó nada: el fallo llegó antes de intentar escribir") {
            carpeta.created shouldBe emptyList<String>()
        }
    }

    "la cancelación de la corrutina sube: no es un fallo de la copia" {
        val carpeta = FakeFolder()

        shouldThrow<CancellationException> {
            MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) {
                throw CancellationException("el trabajo se canceló")
            }
        }

        withClue("y aun así lo reservado se tira: no queda un pendiente colgando") {
            carpeta.discarded shouldBe listOf(nombre)
            carpeta.published shouldBe emptyList<String>()
        }
    }

    "un Error tampoco se atrapa: no es «un fallo de escritura» y tragarlo mentiría" {
        val carpeta = FakeFolder()

        shouldThrow<OutOfMemoryError> {
            MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) { throw OutOfMemoryError() }
        }

        withClue("el pendiente se queda, y MediaStore caduca solo los que nadie publica") {
            carpeta.published shouldBe emptyList<String>()
        }
    }

    "el nombre que se devuelve es el que quedó, no el que se pidió" {
        // MediaStore no sobrescribe: si hay un fichero invisible para nosotros con ese nombre, renombra.
        val carpeta = FakeFolder(publishedAs = "lectio-full-2026-09-25 (1).json")

        val outcome = MediaStoreDailyBackup(carpeta, reloj, sdkInt = 29).write(dia) { it.write(1) }

        outcome.shouldBeInstanceOf<DailyBackupOutcome.Written>()
            .displayName shouldBe "lectio-full-2026-09-25 (1).json"
    }
})

/**
 * La carpeta doblada. Anota lo que se le pide en el orden en que se le pide, que es lo que permite
 * comprobar que publicar va **después** de cerrar el flujo.
 */
private class FakeFolder(
    private val existing: PublishedFile? = null,
    private val failCreate: Boolean = false,
    private val publishedAs: String? = null,
    /** Lo que lanza la consulta de si ya hay copia, que toca el proveedor igual que escribir. */
    private val failFind: Exception? = null,
) : DocumentsFolder {
    override val displayPath = "Documents/Lectio"

    val created = mutableListOf<String>()
    val published = mutableListOf<String>()
    val discarded = mutableListOf<String>()
    var closedBeforePublish = false
        private set

    override fun findPublished(name: String): PublishedFile? {
        failFind?.let { throw it }
        return existing?.takeIf { it.displayName == name }
    }

    override fun createPending(name: String): PendingFile {
        if (failCreate) throw IOException("sin sitio")
        created += name
        return FakePending(name)
    }

    private inner class FakePending(private val name: String) : PendingFile {
        private var closed = false
        private val sink = object : ByteArrayOutputStream() {
            override fun close() {
                closed = true
                super.close()
            }
        }

        override fun openOutputStream(): OutputStream = sink

        override fun publish(): PublishedFile {
            closedBeforePublish = closed
            val quedo = publishedAs ?: name
            published += quedo
            return PublishedFile(quedo, Instant.EPOCH)
        }

        override fun discard() {
            discarded += name
        }
    }
}

/**
 * Lo que `android.database.sqlite.SQLiteException` es de verdad en la jerarquía: una `RuntimeException`
 * y ninguna de las cuatro excepciones que el código atrapaba de una en una. Eso es lo que este doble
 * fija; la clase de Android no se importa porque el JVM de estos tests no trae `android.database` y
 * quien la lanza —el volcado de `lectio.db`— tampoco está aquí.
 */
private class SqliteLikeException(message: String? = null) : RuntimeException(message)
