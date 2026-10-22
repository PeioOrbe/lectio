package app.lectio.feature.bookreader.tools

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URLEncoder

/**
 * El significado de lo seleccionado en internet: Google con «define:palabra», en el navegador (lo pidió el usuario el
 * 21-10-2026). Lectio no abre ninguna conexión —la regla 7 sigue igual—: le pasa la dirección al navegador, que es
 * quien se conecta, igual que el diccionario le pasa la palabra a otra app (G610).
 */
internal object WebMeaning {
    /** La búsqueda `define:` de [words], con los blancos seguidos como un espacio. */
    fun urlOf(words: String): String {
        val query = "define:" + words.replace(BLANKS, " ").trim()
        return GOOGLE_SEARCH + URLEncoder.encode(query, Charsets.UTF_8.name())
    }

    /** Abre [urlOf] en el navegador; false si no hay ninguno que la abra. */
    fun open(
        context: Context,
        words: String,
    ): Boolean = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(urlOf(words))))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    private const val GOOGLE_SEARCH = "https://www.google.com/search?q="
    private val BLANKS = Regex("\\s+")
}
