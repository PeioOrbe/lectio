package app.lectio.core.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import com.google.protobuf.InvalidProtocolBufferException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first

/**
 * Un `user_settings.pb` ilegible **no tumba la app**: se aparta entero a `user_settings.pb.corrupt` y se
 * sigue con los valores de fábrica (CLAUDE.md, regla 3: un cierre en cada arranque obliga a borrar los
 * datos, `lectio.db` incluida).
 *
 * Sobre un DataStore de verdad con su fichero, porque lo que se vigila es lo que hace DataStore con el
 * manejador: que lo llame, que lo leído sea lo de fábrica y que **el siguiente arranque no vuelva a
 * apartar** —si el fichero roto se quedara en su sitio, cada arranque pisaría el `.corrupt` con lo mismo
 * o, en un sistema que no renombra sobre un destino existente, volvería a lanzar—.
 *
 * Cada caso usa su propio directorio temporal: un DataStore es dueño de su fichero.
 */
class CorruptionSetAsideTest : StringSpec({

    fun tempFile(): File = Files.createTempDirectory("lectio-corruption").toFile().resolve(FILE)

    fun storeOver(
        file: File,
        warnings: MutableList<String>,
        scope: CoroutineScope = CoroutineScope(Dispatchers.IO + Job()),
        factoryValue: UserSettings = UserSettings.getDefaultInstance(),
    ): DataStore<UserSettings> = DataStoreFactory.create(
        serializer = UserSettingsSerializer,
        corruptionHandler = CorruptionSetAside.handler(
            file = file,
            factoryValue = factoryValue,
            warn = { warnings += it },
        ),
        scope = scope,
        produceFile = { file },
    )

    "unos bytes basura se leen como los ajustes de fábrica, y el .corrupt guarda los originales" {
        val file = tempFile().apply { writeBytes(GARBAGE) }
        val warnings = mutableListOf<String>()

        val read = storeOver(file, warnings).data.first()

        withClue("lo leído son los valores de fábrica, no una excepción que tumbe el proceso") {
            read shouldBe UserSettings.getDefaultInstance()
        }
        withClue("el fichero roto se aparta entero, byte a byte, para poder mirarlo después") {
            CorruptionSetAside.asideOf(file).readBytes().toList() shouldBe GARBAGE.toList()
        }
        withClue("y se avisa una vez, diciendo qué fichero y adónde") {
            warnings shouldHaveSize 1
            warnings.single() shouldContain FILE
            warnings.single() shouldContain "$FILE${CorruptionSetAside.SUFFIX}"
        }
    }

    "el aviso no lleva el contenido del fichero ni el mensaje de la excepción" {
        val file = tempFile().apply { writeBytes(GARBAGE) }
        val warnings = mutableListOf<String>()

        storeOver(file, warnings).data.first()

        withClue("el mensaje de protobuf («…invalid tag (zero)») no se cuela: solo el nombre de su clase") {
            warnings.single() shouldNotContain "invalid tag"
            warnings.single() shouldContain "InvalidProtocolBufferException"
        }
    }

    "el arranque siguiente lee de fábrica sin volver a apartar nada" {
        val file = tempFile().apply { writeBytes(GARBAGE) }
        val warnings = mutableListOf<String>()
        val firstRun = Job()
        storeOver(file, warnings, CoroutineScope(Dispatchers.IO + firstRun)).data.first()
        // Un DataStore por fichero y proceso: el primero se cierra antes de abrir el segundo, que es lo
        // que pasa entre dos arranques.
        firstRun.cancelAndJoin()

        val again = storeOver(file, warnings).data.first()

        again shouldBe UserSettings.getDefaultInstance()
        withClue("un segundo aviso querría decir que el fichero roto se quedó donde estaba") {
            warnings shouldHaveSize 1
        }
        withClue("y el .corrupt sigue siendo el original: nada lo pisó") {
            CorruptionSetAside.asideOf(file).readBytes().toList() shouldBe GARBAGE.toList()
        }
    }

    "un .corrupt de antes se sustituye por el nuevo" {
        val file = tempFile().apply { writeBytes(GARBAGE) }
        CorruptionSetAside.asideOf(file).writeBytes(byteArrayOf(1, 2, 3))

        storeOver(file, mutableListOf()).data.first()

        CorruptionSetAside.asideOf(file).readBytes().toList() shouldBe GARBAGE.toList()
    }

    "un fichero legible se lee tal cual y no se aparta" {
        val file = tempFile()
        val saved = UserSettings.newBuilder().setDefaultWpm(SAVED_WPM).build()
        file.writeBytes(saved.toByteArray())
        val warnings = mutableListOf<String>()

        val read = storeOver(file, warnings).data.first()

        read.defaultWpm shouldBe SAVED_WPM
        warnings.shouldBeEmpty()
        CorruptionSetAside.asideOf(file).exists() shouldBe false
    }

    "si el fichero no se puede apartar, se avisa y se devuelven los de fábrica sin lanzar" {
        val file = tempFile().apply { writeBytes(GARBAGE) }
        // Un directorio con algo dentro donde iría el .corrupt: Files.move no puede sustituirlo. Se llama
        // al manejador directamente para no depender de lo que DataStore haga después con su respuesta.
        CorruptionSetAside.asideOf(file).apply {
            mkdirs()
            resolve("ocupado").writeBytes(byteArrayOf(1))
        }
        val warnings = mutableListOf<String>()
        val factory = UserSettings.newBuilder().setDefaultWpm(OTHER_WPM).build()
        val error = CorruptionException("ilegible", InvalidProtocolBufferException(SENTINEL))

        val produced = CorruptionSetAside.handler(file, factory) { warnings += it }.handleCorruption(error)

        withClue("si el IOException del movimiento saliera, DataStore lanzaría en cada arranque otra vez") {
            produced shouldBe factory
        }
        withClue("el fichero roto sigue donde estaba: no se movió") {
            file.readBytes().toList() shouldBe GARBAGE.toList()
        }
        withClue("un solo aviso, que dice que no se pudo apartar y de qué clase era el error, sin su mensaje") {
            warnings shouldHaveSize 1
            warnings.single() shouldContain "no se pudo apartar"
            warnings.single() shouldContain "InvalidProtocolBufferException"
            warnings.single() shouldNotContain SENTINEL
        }
    }

    "con el fichero apartado se lee el defaultValue del serializador, no lo que devuelva el manejador" {
        // Fija la conducta que obliga a que factoryValue coincida con el defaultValue del serializador
        // (KDoc de CorruptionSetAside.handler): DataStore relee el fichero tras el manejador y, como ya no
        // está, se queda con el defaultValue y descarta el valor devuelto.
        val file = tempFile().apply { writeBytes(GARBAGE) }
        val factory = UserSettings.newBuilder().setDefaultWpm(OTHER_WPM).build()

        val read = storeOver(file, mutableListOf(), factoryValue = factory).data.first()

        read shouldBe UserSettingsSerializer.defaultValue
    }

    "el serializador sigue lanzando: el fichero roto es un error explícito, no unos ajustes vacíos" {
        shouldThrow<CorruptionException> {
            UserSettingsSerializer.readFrom(ByteArrayInputStream(GARBAGE))
        }
    }
})

private const val FILE = DataStoreSettingsRepository.FILE_NAME
private const val SAVED_WPM = 375

/** Un valor de fábrica que se distingue del `defaultValue` del serializador. */
private const val OTHER_WPM = 999

/** El mensaje de la causa, que el aviso no puede llevar. */
private const val SENTINEL = "TEXTO-DEL-FICHERO"

/** Un tag de campo 0 es imposible en protobuf: esto no es un `UserSettings`. */
private val GARBAGE = byteArrayOf(0, 0x7F, 0x13, 0x37, 0x42)
