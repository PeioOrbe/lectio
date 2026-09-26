package app.lectio.data.library

import app.lectio.domain.TextBodyStore
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [TextBodyStore] sobre `filesDir` (docs/03 §5.1).
 *
 * Existe para una sola pregunta, la que se hace al restaurar una copia: **¿está el cuerpo de este
 * texto?** `lectio-full.json` no lo lleva, y **el respaldo en la nube tampoco**: los dos XML excluyen
 * `texts/`, y solo viajan en la transferencia entre dispositivos (Android 12+). Así que
 * restaurar solo con el JSON deja filas de `text` apuntando a un fichero que no está, y la biblioteca
 * enseñaría textos que no se pueden abrir. Quien restaura lo comprueba y lo dice.
 *
 * No borra ni crea nada: solo mira.
 */
class FileTextBodyStore(
    private val filesDir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : TextBodyStore {
    override suspend fun hasBody(contentPath: String): Boolean = withContext(io) {
        File(filesDir, contentPath).isFile
    }
}
