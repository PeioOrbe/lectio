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
import java.io.FileNotFoundException
import java.io.IOException
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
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
     * con contraseña), dañado, o sin permiso para leerlo. Sin miniaturas basta el campo de páginas.
     */
    suspend fun openThumbnails(uri: String): PageThumbnails?
}

internal interface PageThumbnails {
    /** La página [pageIndex] (desde 0) a baja resolución; null si no existe, falla o ya se cerró. */
    suspend fun render(pageIndex: Int): ImageBitmap?

    /** Suelta el PDF; espera a que acabe la miniatura que se esté dibujando. */
    fun close()
}

internal class AndroidImportFiles @Inject constructor(@param:ApplicationContext app: Context) : ImportFiles {
    private val resolver: ContentResolver = app.contentResolver

    override suspend fun describe(uri: String): DocumentRef = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        DocumentRef(uri = uri, displayName = displayName(parsed), mimeType = mimeType(parsed))
    }

    override suspend fun openThumbnails(uri: String): PageThumbnails? = withContext(Dispatchers.IO) {
        val descriptor = try {
            resolver.openFileDescriptor(Uri.parse(uri), "r")
        } catch (ignored: FileNotFoundException) {
            null
        } catch (ignored: SecurityException) {
            null
        }
        descriptor?.let(::renderer)
    }

    /** `PdfRenderer` se queda el descriptor y lo cierra al cerrarse; si no llega a abrir, se cierra aquí. */
    private fun renderer(descriptor: ParcelFileDescriptor): PageThumbnails? = try {
        PdfThumbnails(PdfRenderer(descriptor))
    } catch (ignored: IOException) {
        descriptor.close()
        null
    } catch (ignored: SecurityException) {
        // cifrado: PdfRenderer no pide contraseña hasta la API 35
        descriptor.close()
        null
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
 * Miniaturas con el `PdfRenderer` del sistema, de una en una: no admite dos páginas abiertas a la
 * vez, así que el dibujo y el cierre van bajo el mismo cerrojo.
 */
private class PdfThumbnails(private val renderer: PdfRenderer) : PageThumbnails {
    private val lock = Any()
    private var closed = false

    override suspend fun render(pageIndex: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (closed || pageIndex !in 0 until renderer.pageCount) null else draw(pageIndex)
        }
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

    override fun close() {
        synchronized(lock) {
            if (!closed) {
                closed = true
                renderer.close()
            }
        }
    }

    private companion object {
        /** Baja resolución: una miniatura de la rejilla no pasa de unos 100 dp de ancho. */
        const val WIDTH_PX = 160
        const val MAX_ASPECT = 3
    }
}
