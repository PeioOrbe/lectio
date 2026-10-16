package app.lectio.trainer.navigation

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import app.lectio.feature.strength.R as StrengthR
import app.lectio.trainer.MainActivity
import app.lectio.trainer.R

/**
 * **El acceso directo «Fuerza» de Lectio dev** (fase 12, G704): la segunda mitad del camino provisional a la sección,
 * junto al enlace profundo de [strengthGraph]. Sale al mantener pulsado el icono de Lectio dev y se puede fijar en la
 * pantalla de inicio de la tableta, que es con lo que el usuario abre la sección en su gimnasio, sin un PC con `adb` al
 * lado. La entrada de verdad, en el inicio, es de la capa G (G707), que quita esto.
 *
 * Es un acceso **dinámico** (`ShortcutManagerCompat`) que apunta **a la propia actividad** con `ACTION_VIEW` y
 * [STRENGTH_DEEP_LINK]: el manifiesto no gana ningún filtro, y la navegación resuelve el enlace del `Intent` igual que
 * el de `adb`. Y **sin `src/debug`**, porque las guardas de `:app` valen para la de publicación solo porque ningún
 * módulo tiene `src/release` ni `src/debug` (docs/02 §7.8): lo que separa las dos compilaciones es la bandera de
 * depurable.
 *
 * [sync] lo llama `LectioApplication.onCreate`, en cada arranque y fuera del hilo principal: con la bandera lo publica
 * **solo si no está**, y sin ella lo quita si estaba —una de publicación instalada encima de una dev nunca lo deja—.
 * Es idempotente y barato también cuando el proceso arranca en segundo plano para un trabajo.
 *
 * **Lo que no hace**: no actualiza un acceso que ya está, así que su etiqueta se queda en el idioma con que se publicó
 * hasta que se quite (desinstalar Lectio dev). Para un camino provisional de una sola persona, se acepta.
 */
internal object StrengthShortcut {
    /** El identificador del acceso: uno solo, y el mismo siempre. */
    const val ID = "strength"

    /** Con la app depurable, lo publica si no está; sin ella, lo quita si estaba. */
    fun sync(context: Context) {
        sync(context, debuggable = context.isDebuggable)
    }

    /** [sync] con la bandera dicha: para probar los dos caminos con la misma app. */
    internal fun sync(
        context: Context,
        debuggable: Boolean,
    ) {
        val present = ShortcutManagerCompat.getDynamicShortcuts(context).any { it.id == ID }
        when {
            debuggable && !present -> ShortcutManagerCompat.addDynamicShortcuts(context, listOf(shortcut(context)))
            !debuggable && present -> ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(ID))
        }
    }

    private fun shortcut(context: Context): ShortcutInfoCompat = ShortcutInfoCompat.Builder(context, ID)
        .setShortLabel(context.getString(StrengthR.string.strength_shortcut_short))
        .setLongLabel(context.getString(StrengthR.string.strength_shortcut_long))
        .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
        .setIntent(Intent(Intent.ACTION_VIEW, STRENGTH_DEEP_LINK.toUri(), context, MainActivity::class.java))
        .build()
}
