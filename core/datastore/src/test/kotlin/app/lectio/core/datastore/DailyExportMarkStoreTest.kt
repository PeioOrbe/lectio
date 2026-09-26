package app.lectio.core.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * La marca de la copia diaria sobre un DataStore de verdad, con su fichero (docs/03 §5.1 punto 2).
 *
 * Cada caso usa su propio directorio temporal: un DataStore es dueño de su fichero y dos instancias
 * sobre el mismo se pisan.
 *
 * Lo que se vigila, y lo que rompería si el código estuviera mal:
 * - **Que «nunca» sea `null` y no epoch 0.** Si el campo se leyera sin el has-bit, un fichero recién
 *   creado diría «se copió el 1 de enero de 1970», que es una fecha: `DecideDailyExport` la compararía
 *   con hoy y la decisión seguiría pareciendo correcta, porque 1970 no es hoy. Lo que se rompe es lo de
 *   al lado —Ajustes enseñando una fecha que nadie midió— y eso es justo lo que P1 prohíbe.
 * - **Que lo anotado sobreviva al proceso**, que es lo único que hace que «hoy ya se copió» valga algo
 *   después de reiniciar la app.
 * - **Que un fichero ilegible falle** en vez de devolver una marca vacía.
 */
class DailyExportMarkStoreTest : StringSpec({

    fun markOver(file: File) = DataStoreDailyExportMark(
        DataStoreFactory.create(serializer = ExportStateSerializer, produceFile = { file }),
    )

    fun tempFile(name: String): File = Files.createTempDirectory("lectio-export-state").toFile().resolve(name)

    "sin ninguna copia previa la marca es null, no el 1 de enero de 1970" {
        val mark = markOver(tempFile("nuevo.pb"))

        withClue("un 0 sería una fecha, y una fecha inventada no se distingue de una medida") {
            mark.lastSuccessfulExportAt() shouldBe null
        }
    }

    "lo anotado se lee después, con el milisegundo exacto, y deja fichero" {
        val file = tempFile("anotado.pb")
        val mark = markOver(file)
        val cuando = Instant.parse("2026-09-25T20:14:03.123Z")

        mark.recordSuccessfulExport(cuando)

        mark.lastSuccessfulExportAt() shouldBe cuando
        withClue("la marca no vive solo en memoria") {
            file.exists() shouldBe true
        }
    }

    "una marca nueva sustituye a la anterior" {
        // Sobre un DataStore en memoria y no sobre el fichero, **por una limitación del sistema y no
        // del código**: la escritura atómica de DataStore 1.2.1 escribe un `.tmp` y lo renombra sobre
        // el fichero, y en Windows renombrar sobre un destino que ya existe falla. La primera marca
        // pasa (no hay destino) y la segunda no, así que este caso —el único que escribe dos veces—
        // sería verde en el CI de Linux y rojo en la máquina de desarrollo, que es la peor forma de
        // tener un test. Los otros cinco casos siguen sobre el fichero de verdad y cubren el
        // serializador, el has-bit y que lo anotado sobreviva al proceso; lo que se comprueba aquí es
        // lo nuestro: que `recordSuccessfulExport` **sustituye** y no acumula.
        val mark = DataStoreDailyExportMark(InMemoryExportState())
        mark.recordSuccessfulExport(Instant.parse("2026-09-24T20:00:00Z"))

        mark.recordSuccessfulExport(Instant.parse("2026-09-25T20:00:00Z"))

        mark.lastSuccessfulExportAt() shouldBe Instant.parse("2026-09-25T20:00:00Z")
    }

    "lo que queda en el fichero es la marca con su has-bit puesto, y eso es lo que sobrevive a reiniciar" {
        // Se lee el fichero, no otra instancia del DataStore: dos DataStore sobre el mismo fichero en
        // el mismo proceso es un error de uso, no un caso que probar.
        val file = tempFile("persistente.pb")
        val cuando = Instant.parse("2026-09-25T06:00:00Z")
        markOver(file).recordSuccessfulExport(cuando)

        val enDisco = file.inputStream().use { ExportStateSerializer.readFrom(it) }

        enDisco.hasLastSuccessfulExportAtMillis() shouldBe true
        enDisco.lastSuccessfulExportAtMillis shouldBe cuando.toEpochMilli()
    }

    "un ExportState vacío no tiene el has-bit: es lo que distingue «nunca» de 1970" {
        val vacio = ExportState.getDefaultInstance()

        vacio.hasLastSuccessfulExportAtMillis() shouldBe false
        withClue("y el valor por defecto del campo es 0, que es justo la fecha que no hay que creer") {
            vacio.lastSuccessfulExportAtMillis shouldBe 0L
        }
    }

    "un fichero ilegible es un error explícito, no una marca vacía" {
        // Un tag de campo 0 es imposible en protobuf: el fichero no es un ExportState.
        shouldThrow<CorruptionException> {
            ExportStateSerializer.readFrom(ByteArrayInputStream(byteArrayOf(0)))
        }
    }
})

/**
 * Un [DataStore] de `ExportState` en memoria, para el único caso que no puede ir sobre el fichero.
 *
 * No sustituye a los demás tests: aquí no hay serializador ni disco, así que **no** cubre que la marca
 * sobreviva al proceso —eso lo comprueban los casos que sí escriben el fichero—. Cubre lo que es
 * nuestro: que escribir dos veces deje la segunda y no acumule.
 */
private class InMemoryExportState(
    inicial: ExportState = ExportState.getDefaultInstance(),
) : DataStore<ExportState> {
    private val estado = MutableStateFlow(inicial)

    override val data: Flow<ExportState> get() = estado

    override suspend fun updateData(transform: suspend (t: ExportState) -> ExportState): ExportState {
        val nuevo = transform(estado.value)
        estado.value = nuevo
        return nuevo
    }
}
