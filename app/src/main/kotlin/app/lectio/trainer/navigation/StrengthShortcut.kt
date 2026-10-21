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
 * **El acceso directo «Fuerza» de Lectio dev** (fase 12, G761): la segunda mitad del camino provisional a la sección,
 * junto al enlace profundo de [strengthGraph]. Sale al mantener pulsado el icono de Lectio dev y se puede fijar en la
 * pantalla de inicio de la tableta, que es con lo que el usuario abre la sección en su gimnasio, sin un PC con `adb` al
 * lado. La entrada de verdad, en el inicio, es de la capa G (G764), que quita esto.
 *
 * Es un acceso **dinámico** (`ShortcutManagerCompat`) que apunta **a la propia actividad** con `ACTION_VIEW` y
 * [STRENGTH_DEEP_LINK]: el manifiesto no gana ningún filtro, y la navegación resuelve el enlace del `Intent` igual que
 * el de `adb`. Y **sin `src/debug`**, porque las guardas de `:app` valen para la de publicación solo porque ningún
 * módulo tiene `src/release` ni `src/debug` (docs/02 §7.8): lo que separa las dos compilaciones es la bandera de
 * depurable.
 *
 * **Lleva `FLAG_ACTIVITY_SINGLE_TOP`** (L6-2): con la tarea de Lectio dev viva, sin ella Android solo traería la tarea
 * al frente —su raíz es este mismo enlace, que la navegación rehízo la primera vez— y se vería lo que hubiera arriba,
 * el inicio de Lectio si se había salido de la sección, sin entregar nada. Con ella, la actividad de arriba recibe el
 * enlace en `onNewIntent`, y `MainActivity` se lo pasa a la navegación ([openStrength]). Nunca `CLEAR_TASK`: abriría
 * Fuerza siempre, pero destruyendo la actividad, y con ella las preguntas abiertas de «Sesión terminada».
 *
 * [sync] lo llama `LectioApplication.onCreate`, en cada arranque y fuera del hilo principal: con la bandera lo publica
 * **solo si no está**, y sin ella lo quita si estaba —una de publicación instalada encima de una dev nunca lo deja—.
 * Es idempotente y barato también cuando el proceso arranca en segundo plano para un trabajo.
 *
 * **Un acceso que ya está se actualiza solo si no lleva `FLAG_ACTIVITY_SINGLE_TOP`**: es el que publicó una Lectio dev
 * de antes de L6-2, y los accesos dinámicos sobreviven a `adb install -r`, así que sin esto el de la tableta seguiría
 * sin la bandera. Una vez actualizado, ya no se toca.
 *
 * **Lo que no hace**: no actualiza un acceso que ya está por nada más, así que su etiqueta se queda en el idioma con
 * que se publicó hasta que se quite (desinstalar Lectio dev). Para un camino provisional de una sola persona, se
 * acepta.
 */
internal object StrengthShortcut {
    /** El identificador del acceso: uno solo, y el mismo siempre. */
    const val ID = "strength"

    /** Con la app depurable, lo publica si no está o lo pone al día; sin ella, lo quita si estaba. */
    fun sync(context: Context) {
        sync(context, debuggable = context.isDebuggable)
    }

    /** [sync] con la bandera dicha: para probar los dos caminos con la misma app. */
    internal fun sync(
        context: Context,
        debuggable: Boolean,
    ) {
        val present = ShortcutManagerCompat.getDynamicShortcuts(context).firstOrNull { it.id == ID }
        when {
            debuggable && present == null ->
                ShortcutManagerCompat.addDynamicShortcuts(context, listOf(shortcut(context)))
            debuggable && present != null && !present.intent.isSingleTop ->
                ShortcutManagerCompat.updateShortcuts(context, listOf(shortcut(context)))
            !debuggable && present != null -> ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(ID))
        }
    }

    /** Si el acceso lleva `FLAG_ACTIVITY_SINGLE_TOP`, que es lo que hace llegar el enlace a la actividad viva. */
    private val Intent.isSingleTop: Boolean
        get() = (flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0

    private fun shortcut(context: Context): ShortcutInfoCompat = ShortcutInfoCompat.Builder(context, ID)
        .setShortLabel(context.getString(StrengthR.string.strength_shortcut_short))
        .setLongLabel(context.getString(StrengthR.string.strength_shortcut_long))
        .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
        .setIntent(
            Intent(Intent.ACTION_VIEW, STRENGTH_DEEP_LINK.toUri(), context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        .build()
}
