package app.lectio.core.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import app.lectio.core.model.StrengthLimits
import app.lectio.core.model.StrengthPreferences
import app.lectio.domain.strength.StrengthSettingsRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * Los ajustes de la fuerza sobre un DataStore de verdad, con su fichero (docs/09 G759, docs/03 §5.1), montado con lo
 * mismo que monta `DataStoreStrengthSettings.create`: el serializador y el manejador de fichero roto. Solo falta el
 * `Context`, que este módulo no tiene sin Robolectric.
 *
 * Lo que se vigila, y lo que rompería si estuviera mal:
 * - **Que un `strength_settings.pb` ilegible no tumbe la app.** Viaja en el respaldo como `user_settings.pb`, así que
 *   puede volver truncado; sin el manejador, la excepción saldría en cada arranque y la única salida sería borrar
 *   los datos de la app, con sus bases (CLAUDE.md, regla 3).
 * - **Que lo guardado ya esté acotado**, en el fichero y no solo al leerlo.
 * - **Que quien cambia un ajuste parta de lo mismo que ve Ajustes**: los vigentes, ya coherentes.
 *
 * Cada caso usa su propio directorio temporal —un DataStore es dueño de su fichero— y **escribe como mucho una vez
 * sobre un fichero que no existe**: en Windows, DataStore no renombra su temporal sobre un fichero que ya existe, y
 * un caso que escribiera dos veces sería verde en el CI y rojo en la máquina de desarrollo (lo cuenta
 * `DailyExportMarkStoreTest`). El único caso que necesita un estado de partida antes de escribir va en memoria.
 */
class StrengthSettingsStoreTest : StringSpec({

    fun tempFile(): File = Files.createTempDirectory("lectio-strength-settings").toFile().resolve(FILE)

    fun repositoryOver(
        file: File,
        warnings: MutableList<String> = mutableListOf(),
    ): StrengthSettingsRepository = DataStoreStrengthSettings(
        DataStoreStrengthSettings.dataStoreOver(file = file, warn = { warnings += it }),
    )

    "un fichero ilegible se aparta a strength_settings.pb.corrupt y se leen los valores de fábrica" {
        val file = tempFile().apply { writeBytes(GARBAGE) }
        val warnings = mutableListOf<String>()

        val read = repositoryOver(file, warnings).preferences.first()

        withClue("lo leído son los valores de fábrica, no una excepción que tumbe el proceso en cada arranque") {
            read shouldBe StrengthPreferences()
        }
        withClue("el fichero roto se aparta entero, junto al original y con su sufijo, para poder mirarlo después") {
            val aside = CorruptionSetAside.asideOf(file)
            aside.name shouldBe "$FILE${CorruptionSetAside.SUFFIX}"
            aside.readBytes().toList() shouldBe GARBAGE.toList()
        }
        withClue("y se avisa una vez, diciendo adónde fue") {
            warnings shouldHaveSize 1
            warnings.single() shouldContain "$FILE${CorruptionSetAside.SUFFIX}"
        }
    }

    "tras apartarlo se puede guardar, y el .corrupt sigue siendo el original" {
        val file = tempFile().apply { writeBytes(GARBAGE) }
        val repository = repositoryOver(file)
        repository.preferences.first()

        repository.update { it.copy(barWeightKg = 15.0) }

        storedIn(file).barWeightKg shouldBe 15.0
        withClue("guardar escribe el fichero de los ajustes, no encima del apartado") {
            CorruptionSetAside.asideOf(file).readBytes().toList() shouldBe GARBAGE.toList()
        }
    }

    "update guarda el valor coherente: una pausa de 1 ms queda en el mínimo, en el fichero y no solo al leerla" {
        val file = tempFile()
        val repository = repositoryOver(file)

        repository.update { it.copy(setClosingPauseMillis = 1) }

        withClue("lo que hay en el fichero ya está acotado: nada fuera de StrengthLimits llega a guardarse") {
            storedIn(file).setClosingPauseMillis shouldBe StrengthLimits.SET_PAUSE_MILLIS.first
        }
        repository.preferences.first().setClosingPauseMillis shouldBe StrengthLimits.SET_PAUSE_MILLIS.first
    }

    "un valor fuera de rango que ya estaba en el fichero se lee acotado" {
        // Un fichero que no escribió esta versión: de una copia del sistema, o de otra con otros límites.
        val file = tempFile()
        val outOfRange = strengthSettings {
            setClosingPauseMillis = 1
            videoFps = 1_000
        }
        file.writeBytes(outOfRange.toByteArray())

        val read = repositoryOver(file).preferences.first()

        read.setClosingPauseMillis shouldBe StrengthLimits.SET_PAUSE_MILLIS.first
        read.videoFps shouldBe StrengthLimits.VIDEO_FPS.last
    }

    "transform recibe los ajustes vigentes ya coherentes, y lo que devuelve se guarda acotado" {
        val store = InMemoryStrengthSettings(strengthSettings { setClosingPauseMillis = 1 })
        var seen: StrengthPreferences? = null

        DataStoreStrengthSettings(store).update { current ->
            seen = current
            current.copy(videoFps = 1_000)
        }

        withClue("transform ve lo mismo que emite preferences, no lo que había en el fichero") {
            seen?.setClosingPauseMillis shouldBe StrengthLimits.SET_PAUSE_MILLIS.first
        }
        store.current.setClosingPauseMillis shouldBe StrengthLimits.SET_PAUSE_MILLIS.first
        store.current.videoFps shouldBe StrengthLimits.VIDEO_FPS.last
    }

    "el serializador guarda y lee el mismo Proto" {
        val proto = StrengthSettingsMapper.toProto(StrengthPreferences(barWeightKg = 15.0))
        val bytes = ByteArrayOutputStream().also { StrengthSettingsSerializer.writeTo(proto, it) }.toByteArray()

        StrengthSettingsSerializer.readFrom(ByteArrayInputStream(bytes)) shouldBe proto
    }

    "el serializador sigue lanzando: el fichero roto es un error explícito, no unos ajustes vacíos" {
        shouldThrow<CorruptionException> {
            StrengthSettingsSerializer.readFrom(ByteArrayInputStream(GARBAGE))
        }
    }
})

private const val FILE = DataStoreStrengthSettings.FILE_NAME

/** Un tag de campo 0 es imposible en protobuf: esto no es un `StrengthSettings`. */
private val GARBAGE = byteArrayOf(0, 0x7F, 0x13, 0x37, 0x42)

/** Lo que hay de verdad en el fichero, sin pasar por el almacén ni por `coherent()`. */
private suspend fun storedIn(file: File): StrengthSettings = file.inputStream().use {
    StrengthSettingsSerializer.readFrom(it)
}

/**
 * Un [DataStore] de [StrengthSettings] en memoria, para el único caso que necesita un estado de partida antes de
 * escribir. No cubre el fichero ni el serializador: eso lo cubren los casos que sí escriben en disco.
 */
private class InMemoryStrengthSettings(initial: StrengthSettings) : DataStore<StrengthSettings> {
    private val state = MutableStateFlow(initial)

    val current: StrengthSettings get() = state.value

    override val data: Flow<StrengthSettings> get() = state

    override suspend fun updateData(transform: suspend (t: StrengthSettings) -> StrengthSettings): StrengthSettings {
        val updated = transform(state.value)
        state.value = updated
        return updated
    }
}
