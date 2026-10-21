package app.lectio.trainer

import android.content.Intent
import android.net.Uri
import android.os.Build

/**
 * Lo que otra app comparte con Lectio (docs/05 §2.4, docs/10 §67b): un texto seleccionado, que va a
 * la pantalla de pegar texto, o un fichero, que va a la importación con su revisión. Es la vía de
 * entrada que más se usa en el día a día.
 *
 * El texto no viaja como argumento de navegación: un artículo compartido entero puede pasar de lo
 * que cabe en el estado guardado de la navegación. Lo guarda [MainViewModel] y la pantalla lo recibe
 * al abrirse.
 */
sealed interface SharedContent {
    data class Text(val text: String) : SharedContent

    /** Un fichero por su URI de contenido; el permiso de lectura dura lo que dura la Activity. */
    data class Document(val uri: String) : SharedContent

    companion object {
        /**
         * - `ACTION_SEND` con `EXTRA_STREAM` (un PDF, un EPUB, un TXT o un Markdown compartidos como fichero)
         *   → [Document].
         * - `ACTION_SEND` con `EXTRA_TEXT` (texto seleccionado y compartido) → [Text].
         * - `ACTION_PROCESS_TEXT` (el menú de selección de texto del sistema) → [Text].
         * Cualquier otra cosa, o un texto vacío: null.
         */
        fun from(intent: Intent?): SharedContent? = when (intent?.action) {
            Intent.ACTION_SEND -> intent.stream()?.let { Document(it.toString()) }
                ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT).asText()
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT).asText()
            else -> null
        }

        private fun CharSequence?.asText(): Text? = this?.toString()?.takeIf { it.isNotBlank() }?.let(::Text)

        private fun Intent.stream(): Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION") // la forma sin tipo es la única antes de la API 33
            getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }
}
