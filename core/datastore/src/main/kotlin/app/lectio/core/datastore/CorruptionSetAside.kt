package app.lectio.core.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Qué hace un DataStore cuando su fichero no se puede leer: lo **aparta** a `<nombre>.corrupt` y sigue
 * con los valores de fábrica, en lugar de dejar que la excepción tumbe el proceso.
 *
 * **Por qué existe.** Sin manejador, un `CorruptionException` del serializador sale por `data` y quien lo
 * recoge al crear la actividad muere con él, en cada arranque: la única salida sería borrar los datos de
 * la app, y con ellos `lectio.db`, que es lo que la regla 3 protege (CLAUDE.md). Unos ajustes de fábrica
 * son molestos; meses de sesiones perdidos no se recuperan.
 *
 * **Lo que no cambia.** El serializador sigue lanzando: el fichero roto sigue siendo un error explícito y
 * no un estado vacío. Lo que decide esta ayuda es qué se hace con ese error, y lo que hace es dejarlo
 * a la vista —el fichero entero en `<nombre>.corrupt` y un aviso por el parámetro `warn` de [handler]—
 * en vez de esconderlo debajo de unos valores por defecto.
 *
 * **Por qué mueve y no copia.** DataStore, después de pedir el valor nuevo, vuelve a leer el fichero «para
 * confirmar que sigue roto» y solo entonces escribe encima. Si el fichero ya no está, esa segunda lectura
 * da el `defaultValue` del serializador sin escribir nada, y el siguiente arranque lee lo mismo: no hay
 * un segundo aviso ni una segunda copia que pise la primera. Copiar dejaría el fichero roto en su sitio
 * y obligaría a DataStore a sustituirlo, que en un sistema que no renombra sobre un destino existente
 * falla y vuelve a lanzar el error que se quería apartar.
 *
 * **Lo que no hace**: no avisa en pantalla. El aviso va a quien lo pase en `warn` —en la app, a logcat—,
 * y nunca lleva el contenido del fichero ni el mensaje de la excepción, solo su nombre y el de su clase.
 * No guarda más de un fichero apartado: uno nuevo sustituye al anterior.
 *
 * Es Kotlin sin Android a propósito, y por eso el aviso llega como parámetro: `:core:datastore` no tiene
 * Robolectric y `android.util.Log` lanzaría en sus tests.
 */
object CorruptionSetAside {
    /** Lo que se añade al nombre del fichero apartado: `user_settings.pb` → `user_settings.pb.corrupt`. */
    const val SUFFIX = ".corrupt"

    /** Dónde acaba [file] si no se puede leer: junto a él, con [SUFFIX]. */
    fun asideOf(file: File): File = File(file.parentFile, file.name + SUFFIX)

    /**
     * El manejador para `DataStoreFactory.create(corruptionHandler = …)`.
     *
     * **Lo que se lee después depende de si el fichero se pudo apartar.** DataStore descarta lo que
     * devuelve el manejador si su segunda lectura no falla: con el fichero ya movido, esa lectura no
     * encuentra nada y da el `defaultValue` del serializador. [factoryValue] solo llega a leerse —y a
     * escribirse encima del fichero roto— cuando no se pudo apartar. Por eso **tiene que coincidir con el
     * `defaultValue` del serializador**: si no, lo leído cambiaría según haya salido el movimiento. Para
     * `UserSettings` los dos son `UserSettings.getDefaultInstance()`.
     *
     * @param file el fichero del DataStore, el mismo que su `produceFile`.
     * @param factoryValue los valores de fábrica: el mismo valor que el `defaultValue` del serializador.
     * @param warn recibe una línea que dice qué fichero se apartó y adónde, o que no se pudo apartar.
     */
    fun <T> handler(
        file: File,
        factoryValue: T,
        warn: (String) -> Unit,
    ): ReplaceFileCorruptionHandler<T> = ReplaceFileCorruptionHandler { error ->
        setAside(file, error, warn)
        factoryValue
    }

    /**
     * [handler] para los ajustes, con el `defaultValue` de [UserSettingsSerializer] como valores de fábrica.
     * Vive aquí y no en quien crea el DataStore porque `:app` no ve las clases de protobuf: tocar un miembro
     * de `UserSettings` desde allí no compila.
     */
    fun userSettings(
        file: File,
        warn: (String) -> Unit,
    ): ReplaceFileCorruptionHandler<UserSettings> = handler(file, UserSettingsSerializer.defaultValue, warn)

    private fun setAside(
        file: File,
        error: CorruptionException,
        warn: (String) -> Unit,
    ) {
        val aside = asideOf(file)
        val kind = (error.cause ?: error).javaClass.simpleName
        try {
            Files.move(file.toPath(), aside.toPath(), StandardCopyOption.REPLACE_EXISTING)
            warn("${file.name} ilegible ($kind): apartado a ${aside.name}; se leen los valores de fábrica")
        } catch (e: IOException) {
            // Sin apartarlo, DataStore escribirá los valores de fábrica encima y el fichero roto se
            // pierde. Se acepta: lo contrario es un cierre en cada arranque, que obliga a borrar todo.
            warn(
                "${file.name} ilegible ($kind) y no se pudo apartar (${e.javaClass.simpleName}); " +
                    "se leen los valores de fábrica",
            )
        }
    }
}
