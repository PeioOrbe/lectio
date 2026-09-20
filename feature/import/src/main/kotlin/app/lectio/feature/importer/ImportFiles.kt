package app.lectio.feature.importer

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.lectio.domain.DocumentRef
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Lo que la importación necesita de Android y no del dominio: el nombre y el tipo del fichero, y las
 * miniaturas de las páginas de un PDF (docs/05 §5). Una interfaz para que el ViewModel se pruebe sin
 * `ContentResolver`.
 */
internal interface ImportFiles {
    /** El [DocumentRef] de una URI: el nombre visible y el tipo que da el sistema, si los da. */
    suspend fun describe(uri: String): DocumentRef

    /**
     * Las miniaturas de un PDF, o null si no se pueden dibujar: cifrado (`PdfRenderer` no abre PDF
     * con contraseña), dañado, sin permiso para leerlo, o servido por una tubería y no por un fichero
     * (lo normal en Drive, Dropbox y OneDrive cuando el PDF no está descargado: `PdfRenderer` solo
     * lee descriptores sobre los que puede buscar). Sin miniaturas basta el campo de páginas.
     *
     * No lanza por ninguno de esos motivos: devolver null es la degradación prevista (docs/05 §5). Y
     * si el ámbito se cancela mientras abre, cierra lo que llevara abierto antes de volver: quien
     * llama no llega a verlo y no podría cerrarlo.
     */
    suspend fun openThumbnails(uri: String): PageThumbnails?
}

internal interface PageThumbnails {
    /** La página [pageIndex] (desde 0) a baja resolución; null si no existe, falla o ya se cerró. */
    suspend fun render(pageIndex: Int): ImageBitmap?

    /**
     * Suelta el PDF. No espera a la miniatura que se esté dibujando: se puede llamar desde el hilo
     * principal (lo hace el ViewModel al continuar, al reiniciar y al limpiarse).
     */
    fun close()
}

internal class AndroidImportFiles @Inject constructor(@param:ApplicationContext app: Context) : ImportFiles {
    private val resolver: ContentResolver = app.contentResolver

    override suspend fun describe(uri: String): DocumentRef = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        DocumentRef(uri = uri, displayName = displayName(parsed), mimeType = mimeType(parsed))
    }

    override suspend fun openThumbnails(uri: String): PageThumbnails? = withContext(Dispatchers.IO) {
        val opened = openDescriptor(uri)?.let(::renderer)
        // si el ámbito se canceló mientras se abría, `withContext` tiraría el valor y nadie lo cerraría
        if (opened != null && !isActive) {
            opened.close()
            null
        } else {
            opened
        }
    }

    /**
     * El descriptor del fichero, o null si el proveedor no lo da. `FileNotFoundException` es la
     * documentada (borrado, o permiso caducado), pero los proveedores de la nube añaden las suyas
     * cuando no saben servir el fichero como tal: de ahí `IllegalArgumentException` y
     * `UnsupportedOperationException`.
     */
    private fun openDescriptor(uri: String): ParcelFileDescriptor? = try {
        resolver.openFileDescriptor(Uri.parse(uri), "r")
    } catch (ignored: IOException) {
        null
    } catch (ignored: SecurityException) {
        null
    } catch (ignored: IllegalArgumentException) {
        null
    } catch (ignored: UnsupportedOperationException) {
        null
    }

    /** `PdfRenderer` se queda el descriptor y lo cierra al cerrarse; si no llega a abrir, se cierra aquí. */
    private fun renderer(descriptor: ParcelFileDescriptor): PageThumbnails? = try {
        PdfThumbnails(PdfRenderer(descriptor))
    } catch (ignored: IOException) {
        descriptor.closeQuietly()
        null
    } catch (ignored: SecurityException) {
        // cifrado: PdfRenderer no pide contraseña hasta la API 35
        descriptor.closeQuietly()
        null
    } catch (ignored: IllegalArgumentException) {
        // «file descriptor must be seekable»: el proveedor sirve el fichero por una tubería, no como fichero
        descriptor.closeQuietly()
        null
    }

    /** Cerrar un descriptor que ya no sirve no puede tumbar la importación. */
    private fun ParcelFileDescriptor.closeQuietly() {
        try {
            close()
        } catch (ignored: IOException) {
            // el descriptor se queda como esté: no hay nada mejor que hacer
        }
    }

    private fun displayName(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }
    } catch (ignored: SecurityException) {
        null
    } ?: uri.lastPathSegment

    private fun mimeType(uri: Uri): String? = try {
        resolver.getType(uri)
    } catch (ignored: SecurityException) {
        null
    }
}

/**
 * Un solo hilo para dibujar: `PdfRenderer` no admite dos páginas abiertas a la vez, y en un hilo
 * propio los dibujos se ponen en cola sin bloquear a nadie más, ni al que cierra.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private val PDF_DRAWING: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

/**
 * Miniaturas con el `PdfRenderer` del sistema, de una en una, en el hilo de [PDF_DRAWING]: quien pide
 * una miniatura espera su turno, pero [close] no espera a nada. Rasterizar una página densa cuesta
 * cientos de milisegundos, y el cierre lo pide el hilo principal.
 */
private class PdfThumbnails(private val renderer: PdfRenderer) : PageThumbnails {
    /** Se marca antes de poner el cierre en la cola: lo que empiece después no toca el `PdfRenderer`. */
    private val closed = AtomicBoolean(false)

    override suspend fun render(pageIndex: Int): ImageBitmap? = withContext(PDF_DRAWING) {
        if (closed.get() || pageIndex !in 0 until renderer.pageCount) null else draw(pageIndex)
    }

    private fun draw(pageIndex: Int): ImageBitmap? = try {
        val page = renderer.openPage(pageIndex)
        try {
            val height = (WIDTH_PX * page.height.toFloat() / page.width.coerceAtLeast(1)).roundToInt()
            val bitmap = Bitmap.createBitmap(
                WIDTH_PX,
                height.coerceIn(1, WIDTH_PX * MAX_ASPECT),
                Bitmap.Config.ARGB_8888,
            )
            bitmap.eraseColor(Color.WHITE) // PdfRenderer dibuja sobre transparente
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap.asImageBitmap()
        } finally {
            page.close()
        }
    } catch (ignored: IllegalStateException) {
        null
    } catch (ignored: IllegalArgumentException) {
        null
    }

    /**
     * El cierre va a la cola del hilo de dibujo, detrás de las miniaturas ya empezadas: así el que
     * cierra no espera a ninguna y el `PdfRenderer` se suelta cuando nadie lo está usando.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        PDF_DRAWING.dispatch(EmptyCoroutineContext) {
            try {
                renderer.close()
            } catch (ignored: IllegalStateException) {
                // ya cerrado por el sistema: lo que no puede pasar es que la excepción salga del hilo
            }
        }
    }

    private companion object {
        /** Baja resolución: una miniatura de la rejilla no pasa de unos 100 dp de ancho. */
        const val WIDTH_PX = 160
        const val MAX_ASPECT = 3
    }
}
