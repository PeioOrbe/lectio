package app.lectio.core.ui.cover

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Las portadas reales ya descodificadas (G640, G666): la miniatura JPEG de `covers/{contentHash}.jpg` que guardó la
 * importación de un EPUB, leída del disco **fuera del hilo principal** y guardada en una caché por bytes. Una lista
 * que rueda vuelve a pintar las mismas portadas muchas veces; con la caché, cada una se lee una vez mientras quepa.
 *
 * La caché es por ruta: la ruta lleva el `contentHash`, así que dos textos con el mismo contenido comparten
 * portada, como comparten fichero. Una portada que no se deja descodificar da null y no se guarda: quien la pinta
 * pinta la generada, y la próxima vez que se pida se vuelve a intentar.
 */
internal object CoverBitmaps {
    /** El tope de la caché, en bytes 🟦: una miniatura de 240×360 a 4 bytes por píxel son unos 340 KB (G640). */
    private const val CACHE_BYTES = 16 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(
            key: String,
            value: Bitmap,
        ): Int = value.byteCount
    }

    /** La portada de [path] si ya está en la caché, sin tocar el disco: lo que se pinta en el primer fotograma. */
    fun cached(path: String): ImageBitmap? = cache.get(path)?.asImageBitmap()

    /** La portada de [path], de la caché o descodificada en `Dispatchers.IO`; null si no se puede leer. */
    suspend fun load(path: String): ImageBitmap? = withContext(Dispatchers.IO) {
        cache.get(path) ?: decode(path)?.also { cache.put(path, it) }
    }?.asImageBitmap()

    /** Un fichero que falta, cortado o que no es una imagen da null; nada de lo que falle aquí sube a la pantalla. */
    private fun decode(path: String): Bitmap? = runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
}

/**
 * La portada real de [path] para pintar, o null mientras no está (o si no se puede leer): entonces se pinta la
 * generada. Si ya estaba en la caché sale en el primer fotograma, sin parpadeo; si no, se pide una vez por ruta.
 */
@Composable
internal fun rememberCoverBitmap(path: String?): ImageBitmap? {
    val bitmap = remember(path) { mutableStateOf(path?.let(CoverBitmaps::cached)) }
    LaunchedEffect(path) {
        if (path != null && bitmap.value == null) bitmap.value = CoverBitmaps.load(path)
    }
    return bitmap.value
}
